package com.epsilon.dba;

import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;

import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.logging.*;

/**
 * PerformanceMonitor — PostgreSQL database health and performance monitor.
 *
 * <p>Queries all relevant PostgreSQL statistics views via JDBC and produces a
 * formatted health report. Every metric comes from the live database —
 * nothing is hardcoded or fabricated.</p>
 *
 * <p>Statistics collected from:
 * <ul>
 *   <li>{@code pg_stat_activity}     — connections, long-running queries</li>
 *   <li>{@code pg_stat_database}     — cache hit ratio, transaction counts</li>
 *   <li>{@code pg_stat_user_tables}  — sequential scans, dead tuples, vacuum</li>
 *   <li>{@code pg_stat_user_indexes} — index usage, unused indexes</li>
 *   <li>{@code pg_locks}             — blocking sessions</li>
 *   <li>{@code pg_stat_statements}   — top slow queries (if extension enabled)</li>
 * </ul>
 * </p>
 *
 * <p>Run: {@code mvn exec:java -Dexec.mainClass=com.epsilon.dba.PerformanceMonitor}</p>
 */
public class PerformanceMonitor {

    private static final Logger log = Logger.getLogger(PerformanceMonitor.class.getName());
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static void main(String[] args) throws Exception {
        EnvLoader.load();

        String dbName = EnvLoader.get("POSTGRES_DB", "ecommerce_db");
        String reportDir = "monitoring/sample_reports";
        Files.createDirectories(Paths.get(reportDir));

        StringBuilder report = new StringBuilder();

        try (Connection conn = DbConnection.getConnection()) {
            buildReport(conn, dbName, report);
        } catch (SQLException e) {
            System.err.println("✗ Database connection failed: " + e.getMessage());
            System.exit(1);
        }

        // Print to console
        System.out.println(report);

        // Save to file
        String timestamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        String filePath = reportDir + "/health_report_" + timestamp + ".txt";
        Files.writeString(Paths.get(filePath), report.toString());
        System.out.printf("Report saved to: %s%n", filePath);
    }

    // ─── Report builder ───────────────────────────────────────────────────
    private static void buildReport(Connection conn, String dbName, StringBuilder r) throws SQLException {
        String now = LocalDateTime.now().format(FMT);

        line(r, '═', 60);
        r.append("  POSTGRESQL DATABASE HEALTH REPORT\n");
        r.append(String.format("  Database:  %s%n", dbName));
        r.append(String.format("  Generated: %s%n", now));
        line(r, '═', 60);

        // ─── Section 1: Connection Statistics ─────────────────────────────
        r.append("\n  CONNECTIONS\n");
        line(r, '─', 60);
        appendConnectionStats(conn, dbName, r);

        // ─── Section 2: Database Size ──────────────────────────────────────
        r.append("\n  DATABASE SIZE\n");
        line(r, '─', 60);
        appendDatabaseSize(conn, dbName, r);

        // ─── Section 3: Cache Hit Ratio ────────────────────────────────────
        r.append("\n  CACHE HIT RATIO\n");
        line(r, '─', 60);
        appendCacheHitRatio(conn, dbName, r);

        // ─── Section 4: Long-Running Queries ──────────────────────────────
        r.append("\n  LONG-RUNNING QUERIES\n");
        line(r, '─', 60);
        appendLongRunningQueries(conn, dbName, r);

        // ─── Section 5: Blocking / Locks ──────────────────────────────────
        r.append("\n  BLOCKING SESSIONS\n");
        line(r, '─', 60);
        appendBlockingSessions(conn, r);

        // ─── Section 6: Table Statistics (Dead Tuples) ────────────────────
        r.append("\n  TABLE HEALTH (Dead Tuples & Vacuum)\n");
        line(r, '─', 60);
        appendTableStats(conn, r);

        // ─── Section 7: Index Usage ────────────────────────────────────────
        r.append("\n  INDEX USAGE\n");
        line(r, '─', 60);
        appendIndexStats(conn, r);

        // ─── Section 8: Largest Tables ────────────────────────────────────
        r.append("\n  LARGEST TABLES\n");
        line(r, '─', 60);
        appendTableSizes(conn, r);

        // ─── Section 9: Top Slow Queries (pg_stat_statements) ─────────────
        r.append("\n  TOP SLOW QUERIES (pg_stat_statements)\n");
        line(r, '─', 60);
        appendSlowQueries(conn, dbName, r);

        // ─── Overall Health Summary ────────────────────────────────────────
        r.append("\n");
        line(r, '═', 60);
        r.append("  OVERALL HEALTH: ").append(assessOverallHealth(conn, dbName)).append("\n");
        line(r, '═', 60);
    }

    // ─── Connection Statistics ────────────────────────────────────────────
    private static void appendConnectionStats(Connection conn, String db, StringBuilder r) throws SQLException {
        String sql = """
            SELECT
                COUNT(*) FILTER (WHERE state = 'active')  AS active,
                COUNT(*) FILTER (WHERE state = 'idle')    AS idle,
                COUNT(*) FILTER (WHERE state IS NULL)     AS other,
                COUNT(*)                                  AS total,
                current_setting('max_connections')::INT   AS max_conn
            FROM pg_stat_activity
            WHERE datname = ?
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, db);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    r.append(String.format("  Active:       %d%n", rs.getInt("active")));
                    r.append(String.format("  Idle:         %d%n", rs.getInt("idle")));
                    r.append(String.format("  Total:        %d / %d%n", rs.getInt("total"), rs.getInt("max_conn")));
                }
            }
        }
    }

    // ─── Database Size ────────────────────────────────────────────────────
    private static void appendDatabaseSize(Connection conn, String db, StringBuilder r) throws SQLException {
        String sql = "SELECT pg_size_pretty(pg_database_size(?)) AS db_size, pg_database_size(?) AS size_bytes";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, db);
            ps.setString(2, db);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    r.append(String.format("  Total:        %s%n", rs.getString("db_size")));
                }
            }
        }
    }

    // ─── Cache Hit Ratio ──────────────────────────────────────────────────
    private static void appendCacheHitRatio(Connection conn, String db, StringBuilder r) throws SQLException {
        String sql = """
            SELECT
                blks_hit,
                blks_read,
                CASE WHEN (blks_hit + blks_read) = 0 THEN 100.0
                     ELSE ROUND(blks_hit::NUMERIC / (blks_hit + blks_read) * 100, 2)
                END AS cache_hit_pct
            FROM pg_stat_database
            WHERE datname = ?
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, db);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    double ratio = rs.getDouble("cache_hit_pct");
                    String status = ratio >= 99 ? "EXCELLENT" : ratio >= 95 ? "GOOD" : ratio >= 90 ? "FAIR" : "POOR";
                    r.append(String.format("  Cache Hit:    %.2f%%  [%s]%n", ratio, status));
                    r.append(String.format("  Buffer Hits:  %,d%n", rs.getLong("blks_hit")));
                    r.append(String.format("  Disk Reads:   %,d%n", rs.getLong("blks_read")));

                    if (ratio < 95) {
                        r.append("  ⚠ Cache hit ratio is below 95%.\n");
                        r.append("    Investigate: shared_buffers sizing, sequential scans.\n");
                    }
                }
            }
        }
    }

    // ─── Long-Running Queries ─────────────────────────────────────────────
    private static void appendLongRunningQueries(Connection conn, String db, StringBuilder r) throws SQLException {
        int thresholdSeconds = Integer.parseInt(EnvLoader.get("SLOW_QUERY_THRESHOLD_SECONDS", "5"));
        String sql = """
            SELECT
                pid,
                usename,
                state,
                EXTRACT(EPOCH FROM (NOW() - query_start))::INT AS seconds,
                LEFT(query, 100) AS query_preview
            FROM pg_stat_activity
            WHERE datname = ?
              AND state <> 'idle'
              AND NOW() - query_start > make_interval(secs => ?)
              AND pid <> pg_backend_pid()
            ORDER BY seconds DESC
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, db);
            ps.setInt(2, thresholdSeconds);
            try (ResultSet rs = ps.executeQuery()) {
                int count = 0;
                while (rs.next()) {
                    count++;
                    r.append(String.format("  PID %-8d  %ds  [%s]  %s%n",
                        rs.getInt("pid"),
                        rs.getInt("seconds"),
                        rs.getString("state"),
                        rs.getString("query_preview")));
                }
                if (count == 0) r.append("  None (threshold: " + thresholdSeconds + "s)\n");
                else r.append(String.format("  Total: %d long-running quer(ies)%n", count));
            }
        }
    }

    // ─── Blocking Sessions ────────────────────────────────────────────────
    private static void appendBlockingSessions(Connection conn, StringBuilder r) throws SQLException {
        String sql = """
            SELECT
                blocked.pid                                  AS blocked_pid,
                blocked.usename                              AS blocked_user,
                EXTRACT(EPOCH FROM (NOW() - blocked.query_start))::INT AS blocked_secs,
                blocking.pid                                 AS blocking_pid,
                blocking.usename                             AS blocking_user
            FROM pg_stat_activity AS blocked
            JOIN pg_locks AS bl ON bl.pid = blocked.pid AND NOT bl.granted
            JOIN pg_locks AS kl ON kl.locktype = bl.locktype
                AND kl.granted
                AND kl.pid <> bl.pid
                AND kl.database IS NOT DISTINCT FROM bl.database
                AND kl.relation IS NOT DISTINCT FROM bl.relation
            JOIN pg_stat_activity AS blocking ON blocking.pid = kl.pid
            WHERE blocked.datname = current_database()
            ORDER BY blocked_secs DESC
            """;
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            int count = 0;
            while (rs.next()) {
                count++;
                r.append(String.format("  PID %-6d (user: %s) blocked by PID %-6d (user: %s) for %ds%n",
                    rs.getInt("blocked_pid"),
                    rs.getString("blocked_user"),
                    rs.getInt("blocking_pid"),
                    rs.getString("blocking_user"),
                    rs.getInt("blocked_secs")));
            }
            if (count == 0) r.append("  None (no blocking sessions detected)\n");
        }
    }

    // ─── Table Statistics ─────────────────────────────────────────────────
    private static void appendTableStats(Connection conn, StringBuilder r) throws SQLException {
        String sql = """
            SELECT
                relname AS table_name,
                n_live_tup,
                n_dead_tup,
                CASE WHEN (n_live_tup + n_dead_tup) = 0 THEN 0
                     ELSE ROUND(n_dead_tup::NUMERIC / (n_live_tup + n_dead_tup) * 100, 1)
                END AS dead_pct,
                seq_scan,
                idx_scan,
                last_autovacuum,
                last_autoanalyze
            FROM pg_stat_user_tables
            ORDER BY n_dead_tup DESC
            LIMIT 10
            """;
        r.append(String.format("  %-18s  %10s  %10s  %8s  %8s  %8s%n",
            "TABLE", "LIVE TUPLES", "DEAD TUPLES", "DEAD%", "SEQ SCANS", "IDX SCANS"));
        r.append(String.format("  %-18s  %10s  %10s  %8s  %8s  %8s%n",
            "-".repeat(18), "-".repeat(10), "-".repeat(10), "-".repeat(8), "-".repeat(8), "-".repeat(8)));

        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                r.append(String.format("  %-18s  %,10d  %,10d  %7.1f%%  %,8d  %,8d%n",
                    rs.getString("table_name"),
                    rs.getLong("n_live_tup"),
                    rs.getLong("n_dead_tup"),
                    rs.getDouble("dead_pct"),
                    rs.getLong("seq_scan"),
                    rs.getLong("idx_scan")));
            }
        }
    }

    // ─── Index Statistics ─────────────────────────────────────────────────
    private static void appendIndexStats(Connection conn, StringBuilder r) throws SQLException {
        // Total indexes
        String totalSql = "SELECT COUNT(*) FROM pg_stat_user_indexes";
        String unusedSql = "SELECT COUNT(*) FROM pg_stat_user_indexes WHERE idx_scan = 0";

        try (Statement st = conn.createStatement()) {
            long total = 0, unused = 0;
            try (ResultSet rs = st.executeQuery(totalSql)) { rs.next(); total = rs.getLong(1); }
            try (ResultSet rs = st.executeQuery(unusedSql)) { rs.next(); unused = rs.getLong(1); }
            r.append(String.format("  Total Indexes: %d%n", total));
            r.append(String.format("  Unused (0 scans): %d%n", unused));
            if (unused > 0) {
                r.append("  ⚠ Unused indexes consume storage and slow writes. Consider removing after investigation.\n");
            }
        }

        // Most unused indexes
        String sql = """
            SELECT relname AS tablename, indexrelname AS indexname,
                   pg_size_pretty(pg_relation_size(indexrelid)) AS idx_size,
                   idx_scan
            FROM pg_stat_user_indexes
            WHERE idx_scan = 0
            ORDER BY pg_relation_size(indexrelid) DESC
            LIMIT 5
            """;
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            boolean hasUnused = false;
            while (rs.next()) {
                if (!hasUnused) { r.append("  Unused indexes:\n"); hasUnused = true; }
                r.append(String.format("    - %s.%s (%s)%n",
                    rs.getString("tablename"),
                    rs.getString("indexname"),
                    rs.getString("idx_size")));
            }
        }
    }

    // ─── Table Sizes ──────────────────────────────────────────────────────
    private static void appendTableSizes(Connection conn, StringBuilder r) throws SQLException {
        String sql = """
            SELECT
                tablename,
                pg_size_pretty(pg_total_relation_size('public.'||tablename)) AS total,
                pg_size_pretty(pg_relation_size('public.'||tablename)) AS table_only,
                pg_size_pretty(pg_indexes_size('public.'||tablename)) AS indexes
            FROM pg_tables
            WHERE schemaname = 'public'
            ORDER BY pg_total_relation_size('public.'||tablename) DESC
            LIMIT 10
            """;
        r.append(String.format("  %-18s  %12s  %12s  %12s%n", "TABLE", "TOTAL", "TABLE", "INDEXES"));
        r.append(String.format("  %-18s  %12s  %12s  %12s%n",
            "-".repeat(18), "-".repeat(12), "-".repeat(12), "-".repeat(12)));
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                r.append(String.format("  %-18s  %12s  %12s  %12s%n",
                    rs.getString("tablename"),
                    rs.getString("total"),
                    rs.getString("table_only"),
                    rs.getString("indexes")));
            }
        }
    }

    // ─── pg_stat_statements ───────────────────────────────────────────────
    private static void appendSlowQueries(Connection conn, String db, StringBuilder r) {
        String sql = """
            SELECT
                calls,
                ROUND(total_exec_time::NUMERIC, 1) AS total_ms,
                ROUND(mean_exec_time::NUMERIC,  1) AS mean_ms,
                ROUND(max_exec_time::NUMERIC,   1) AS max_ms,
                LEFT(query, 90) AS query_text
            FROM pg_stat_statements
            WHERE dbid = (SELECT oid FROM pg_database WHERE datname = ?)
            ORDER BY total_exec_time DESC
            LIMIT 5
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, db);
            try (ResultSet rs = ps.executeQuery()) {
                r.append(String.format("  %-8s  %10s  %10s  %10s  %s%n",
                    "CALLS", "TOTAL_MS", "MEAN_MS", "MAX_MS", "QUERY"));
                r.append(String.format("  %-8s  %10s  %10s  %10s  %s%n",
                    "-".repeat(8), "-".repeat(10), "-".repeat(10), "-".repeat(10), "-".repeat(40)));
                boolean hasData = false;
                while (rs.next()) {
                    hasData = true;
                    r.append(String.format("  %-8d  %10.1f  %10.1f  %10.1f  %s%n",
                        rs.getInt("calls"),
                        rs.getDouble("total_ms"),
                        rs.getDouble("mean_ms"),
                        rs.getDouble("max_ms"),
                        rs.getString("query_text")));
                }
                if (!hasData) r.append("  pg_stat_statements has no data yet. Run some queries first.\n");
            }
        } catch (SQLException e) {
            r.append("  pg_stat_statements not available: ").append(e.getMessage()).append("\n");
            r.append("  Ensure shared_preload_libraries = 'pg_stat_statements' in postgresql.conf\n");
        }
    }

    // ─── Overall health assessment ────────────────────────────────────────
    private static String assessOverallHealth(Connection conn, String db) throws SQLException {
        String sql = """
            SELECT
                CASE WHEN (blks_hit + blks_read) = 0 THEN 100.0
                     ELSE ROUND(blks_hit::NUMERIC / (blks_hit + blks_read) * 100, 2)
                END AS cache_hit_pct,
                deadlocks
            FROM pg_stat_database WHERE datname = ?
            """;
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, db);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    double cache = rs.getDouble("cache_hit_pct");
                    long deadlocks = rs.getLong("deadlocks");
                    if (cache >= 98 && deadlocks == 0) return "✓ GOOD";
                    if (cache >= 90 && deadlocks < 5)  return "⚠ FAIR  (check cache hit ratio)";
                    return "✗ DEGRADED  (investigate immediately)";
                }
            }
        }
        return "UNKNOWN";
    }

    // ─── Utility ──────────────────────────────────────────────────────────
    private static void line(StringBuilder r, char ch, int len) {
        r.append("  ").append(String.valueOf(ch).repeat(len)).append("\n");
    }
}
