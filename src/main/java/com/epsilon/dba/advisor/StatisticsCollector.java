package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.model.SchemaMetadata;

import java.sql.*;
import java.util.*;
import java.util.logging.Logger;

/**
 * StatisticsCollector — Step 3 of the Query Advisor pipeline.
 *
 * <p>Collects live PostgreSQL statistics for tables referenced by the query.
 * Used to detect stale statistics, poor cardinality estimates, and high
 * sequential scan counts.</p>
 *
 * <p>All queries are strictly read-only. Gracefully degrades when
 * pg_stat_statements or statistics views are unavailable.</p>
 */
public class StatisticsCollector {

    private static final Logger log = Logger.getLogger(StatisticsCollector.class.getName());

    /** Per-table statistics collected from pg_stat_user_tables + pg_class. */
    public static class TableStats {
        public String tableName;
        public long   estimatedRows;   // pg_class.reltuples
        public long   liveTuples;      // pg_stat_user_tables.n_live_tup
        public long   deadTuples;      // pg_stat_user_tables.n_dead_tup
        public long   seqScans;        // pg_stat_user_tables.seq_scan
        public long   idxScans;        // pg_stat_user_tables.idx_scan
        public String lastAnalyze;     // pg_stat_user_tables.last_analyze / last_autoanalyze
        public boolean stalePossible;  // true if never analyzed or last > 7 days
        public long   modsSinceAnalyze;// pg_stat_user_tables.n_mod_since_analyze
    }

    /** Column statistics from pg_stats for a specific column. */
    public static class ColumnStats {
        public String  tableName;
        public String  columnName;
        public double  nullFraction;    // fraction of NULLs
        public double  nDistinct;       // negative = fraction, positive = count
        public double  correlation;     // physical/logical order correlation (-1 to 1)
        public String  mostCommonVals;  // raw text
        public String  mostCommonFreqs; // raw text
    }

    /** pg_stat_statements match for a query (if available). */
    public static class StatStatementsEntry {
        public long   calls;
        public double totalExecTimeMs;
        public double meanExecTimeMs;
        public long   rows;
        public long   sharedBlksHit;
        public long   sharedBlksRead;
    }

    /**
     * Collects table-level statistics for all tables in the SchemaMetadata.
     *
     * @param conn Active JDBC connection
     * @param meta SchemaMetadata already populated by SchemaInspector
     * @return Map of table name (lowercase) → TableStats
     */
    public static Map<String, TableStats> collectTableStats(Connection conn, SchemaMetadata meta) {
        Map<String, TableStats> result = new LinkedHashMap<>();
        for (String tableName : meta.tables.keySet()) {
            try {
                TableStats stats = collectForTable(conn, tableName);
                result.put(tableName, stats);
            } catch (SQLException e) {
                log.warning("Could not collect stats for table '" + tableName + "': " + e.getMessage());
            }
        }
        return result;
    }

    private static TableStats collectForTable(Connection conn, String tableName) throws SQLException {
        TableStats stats = new TableStats();
        stats.tableName = tableName;

        String sql = """
            SELECT
                c.reltuples::bigint                                         AS estimated_rows,
                COALESCE(s.n_live_tup, 0)                                   AS live_tup,
                COALESCE(s.n_dead_tup, 0)                                   AS dead_tup,
                COALESCE(s.seq_scan,   0)                                   AS seq_scan,
                COALESCE(s.idx_scan,   0)                                   AS idx_scan,
                COALESCE(s.n_mod_since_analyze, 0)                          AS mods_since_analyze,
                COALESCE(
                    to_char(GREATEST(s.last_analyze, s.last_autoanalyze), 'YYYY-MM-DD HH24:MI:SS'),
                    'Never'
                )                                                           AS last_analyze
            FROM pg_class c
            JOIN pg_namespace n ON n.oid = c.relnamespace
            LEFT JOIN pg_stat_user_tables s
                ON s.relname = c.relname AND s.schemaname = n.nspname
            WHERE c.relname = ? AND n.nspname = 'public' AND c.relkind = 'r'
            """;

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    stats.estimatedRows     = rs.getLong("estimated_rows");
                    stats.liveTuples        = rs.getLong("live_tup");
                    stats.deadTuples        = rs.getLong("dead_tup");
                    stats.seqScans          = rs.getLong("seq_scan");
                    stats.idxScans          = rs.getLong("idx_scan");
                    stats.modsSinceAnalyze  = rs.getLong("mods_since_analyze");
                    stats.lastAnalyze       = rs.getString("last_analyze");
                    stats.stalePossible     = "Never".equals(stats.lastAnalyze)
                        || isOlderThanDays(conn, tableName, 7);
                }
            }
        }
        return stats;
    }

    /**
     * Collects column-level statistics for specific columns of a table.
     * Used to estimate predicate selectivity.
     */
    public static List<ColumnStats> collectColumnStats(Connection conn, String tableName,
                                                        List<String> columns) {
        List<ColumnStats> result = new ArrayList<>();
        String sql = """
            SELECT attname, null_frac, n_distinct, correlation,
                   most_common_vals::text, most_common_freqs::text
            FROM pg_stats
            WHERE schemaname = 'public' AND tablename = ? AND attname = ANY(?)
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tableName);
            ps.setArray(2, conn.createArrayOf("text", columns.toArray()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ColumnStats cs = new ColumnStats();
                    cs.tableName       = tableName;
                    cs.columnName      = rs.getString("attname");
                    cs.nullFraction    = rs.getDouble("null_frac");
                    cs.nDistinct       = rs.getDouble("n_distinct");
                    cs.correlation     = rs.getDouble("correlation");
                    cs.mostCommonVals  = rs.getString("most_common_vals");
                    cs.mostCommonFreqs = rs.getString("most_common_freqs");
                    result.add(cs);
                }
            }
        } catch (SQLException e) {
            log.fine("Could not collect column stats for " + tableName + ": " + e.getMessage());
        }
        return result;
    }

    /**
     * Attempts to find a matching entry in pg_stat_statements for the given SQL.
     * Returns null if pg_stat_statements is unavailable or no match found.
     */
    public static StatStatementsEntry findStatStatements(Connection conn, String sql) {
        // Normalize query for matching (remove literals, whitespace)
        try {
            String matchSql = """
                SELECT calls, total_exec_time, mean_exec_time, rows,
                       shared_blks_hit, shared_blks_read
                FROM pg_stat_statements
                WHERE query ILIKE ?
                ORDER BY total_exec_time DESC
                LIMIT 1
                """;
            // Use the first 60 chars of the normalized query as a like pattern
            String prefix = sql.replaceAll("\\s+", " ").trim();
            if (prefix.length() > 60) prefix = prefix.substring(0, 60);
            try (PreparedStatement ps = conn.prepareStatement(matchSql)) {
                ps.setString(1, "%" + prefix + "%");
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        StatStatementsEntry entry = new StatStatementsEntry();
                        entry.calls           = rs.getLong("calls");
                        entry.totalExecTimeMs = rs.getDouble("total_exec_time");
                        entry.meanExecTimeMs  = rs.getDouble("mean_exec_time");
                        entry.rows            = rs.getLong("rows");
                        entry.sharedBlksHit   = rs.getLong("shared_blks_hit");
                        entry.sharedBlksRead  = rs.getLong("shared_blks_read");
                        return entry;
                    }
                }
            }
        } catch (SQLException e) {
            log.fine("pg_stat_statements unavailable or query not found: " + e.getMessage());
        }
        return null;
    }

    /** Returns true if last_analyze / last_autoanalyze is older than {@code days} days. */
    private static boolean isOlderThanDays(Connection conn, String tableName, int days) {
        String sql = """
            SELECT GREATEST(last_analyze, last_autoanalyze) < NOW() - INTERVAL '""" + days + """ 
                days'
            FROM pg_stat_user_tables
            WHERE schemaname = 'public' AND relname = ?
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, tableName);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getBoolean(1);
            }
        } catch (SQLException e) {
            log.fine("Could not check last analyze date: " + e.getMessage());
        }
        return false;
    }
}
