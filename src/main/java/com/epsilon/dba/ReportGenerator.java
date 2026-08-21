package com.epsilon.dba;

import com.epsilon.dba.cli.Ansi;
import com.epsilon.dba.cli.Printer;
import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;

import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;

/**
 * ReportGenerator — Aggregates all DBA tool outputs into a single dated report.
 *
 * <p>Sections:
 * <ol>
 *   <li>Environment</li>
 *   <li>Database health</li>
 *   <li>Dataset summary</li>
 *   <li>Schema and index summary</li>
 *   <li>Validation results</li>
 *   <li>Benchmark results (latest file)</li>
 *   <li>Monitoring statistics</li>
 *   <li>Recommendations</li>
 * </ol>
 * </p>
 */
public class ReportGenerator {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter FILE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    public static void main(String[] args) throws Exception {
        EnvLoader.load();
        Printer.appHeader("1.0.0");
        generate();
    }

    public static void generate() {
        Printer.running("Generating DBA performance report...");
        StringBuilder r = new StringBuilder();

        try (Connection conn = DbConnection.getConnection()) {
            String now = LocalDateTime.now().format(FMT);
            String dbName = DbConnection.getDatabase();

            r.append("=".repeat(72)).append("\n");
            r.append("  POSTGRESQL DBA PERFORMANCE REPORT\n");
            r.append("  Generated : ").append(now).append("\n");
            r.append("  Database  : ").append(dbName).append("\n");
            r.append("=".repeat(72)).append("\n\n");

            // 1. Environment
            appendSection(r, "1. ENVIRONMENT");
            r.append(String.format("  Java         : %s%n", System.getProperty("java.version")));
            r.append(String.format("  OS           : %s %s%n", System.getProperty("os.name"), System.getProperty("os.version")));
            r.append(String.format("  PG Host      : %s:%s%n", DbConnection.getHost(), DbConnection.getPort()));
            r.append(String.format("  PG Version   : %s%n", HealthChecker.queryString(conn, "SELECT version()").split(" ")[1]));
            r.append(String.format("  PG Uptime    : %s%n", HealthChecker.queryString(conn,
                "SELECT COALESCE(to_char(NOW() - pg_postmaster_start_time(), 'DD\"d\" HH24\"h\" MI\"m\"'), 'N/A')")));
            r.append("\n");

            // 2. Dataset
            appendSection(r, "2. DATASET SUMMARY");
            long totalRows = 0;
            for (String t : new String[]{"categories","customers","products","orders","order_items","payments"}) {
                long cnt = HealthChecker.queryLong(conn, "SELECT COUNT(*) FROM " + t);
                totalRows += cnt;
                r.append(String.format("  %-15s : %,d%n", capitalize(t), cnt));
            }
            r.append(String.format("  %-15s : %,d%n", "TOTAL", totalRows));
            r.append(String.format("  %-15s : %s%n", "DB Size",
                HealthChecker.queryString(conn, "SELECT pg_size_pretty(pg_database_size('" + dbName + "'))")));
            r.append("\n");

            // 3. Schema summary
            appendSection(r, "3. SCHEMA SUMMARY");
            String schemaSql = """
                SELECT table_name,
                       (SELECT COUNT(*) FROM information_schema.columns c
                        WHERE c.table_name = t.table_name AND c.table_schema = 'public') AS col_count
                FROM information_schema.tables t
                WHERE table_schema = 'public' AND table_type = 'BASE TABLE'
                ORDER BY table_name
                """;
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(schemaSql)) {
                while (rs.next()) {
                    r.append(String.format("  %-20s : %d columns%n", rs.getString(1), rs.getInt(2)));
                }
            }
            r.append("\n");

            // 4. Index summary
            appendSection(r, "4. INDEX SUMMARY");
            String idxSql = """
                SELECT i.relname AS idx, t.relname AS tbl,
                       COALESCE(s.idx_scan, 0) AS scans,
                       pg_size_pretty(pg_relation_size(i.oid)) AS sz
                FROM pg_index ix
                JOIN pg_class i ON i.oid = ix.indexrelid
                JOIN pg_class t ON t.oid = ix.indrelid
                LEFT JOIN pg_stat_user_indexes s ON s.indexrelid = ix.indexrelid
                WHERE t.relkind = 'r' AND t.relname NOT LIKE 'pg_%'
                ORDER BY tbl, idx
                """;
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(idxSql)) {
                r.append(String.format("  %-38s  %-14s  %-8s  %s%n", "Index", "Table", "Scans", "Size"));
                r.append("  " + "-".repeat(70)).append("\n");
                while (rs.next()) {
                    r.append(String.format("  %-38s  %-14s  %,-8d  %s%n",
                        rs.getString("idx"), rs.getString("tbl"),
                        rs.getLong("scans"), rs.getString("sz")));
                }
            }
            r.append("\n");

            // 5. Database health
            appendSection(r, "5. DATABASE HEALTH");
            appendHealthStats(conn, dbName, r);

            // 6. Latest benchmark results
            appendSection(r, "6. BENCHMARK RESULTS (LATEST)");
            appendLatestBenchmark(r);

            // 7. Monitoring stats
            appendSection(r, "7. MONITORING STATISTICS");
            appendMonitoringStats(conn, dbName, r);

            // 8. Recommendations
            appendSection(r, "8. RECOMMENDATIONS");
            generateRecommendations(conn, dbName, r);

            // 9. Latest Query Advisor report (optional — skipped if none exist)
            appendSection(r, "9. QUERY ADVISOR (LATEST)");
            appendLatestAdvisorReport(r);

            // Write report to file
            Files.createDirectories(Paths.get("monitoring/sample_reports"));
            String filename = "monitoring/sample_reports/dba_full_report_" + LocalDateTime.now().format(FILE_FMT) + ".txt";
            Files.writeString(Paths.get(filename), r.toString());

            Printer.ok("Report generated: " + filename);
            Printer.blank();

        } catch (Exception e) {
            Printer.fail("Report generation failed: " + e.getMessage());
        }
    }

    // ─── Section builders ─────────────────────────────────────────────────

    static void appendSection(StringBuilder r, String title) {
        r.append("\n").append("─".repeat(72)).append("\n");
        r.append("  ").append(title).append("\n");
        r.append("─".repeat(72)).append("\n");
    }

    static void appendHealthStats(Connection conn, String dbName, StringBuilder r) throws SQLException {
        r.append(String.format("  %-30s : %s%n", "Cache Hit Ratio",
            String.format("%.2f%%", HealthChecker.queryDouble(conn,
                "SELECT CASE WHEN (blks_hit+blks_read)=0 THEN 100.0 ELSE ROUND(blks_hit::NUMERIC/(blks_hit+blks_read)*100,2) END " +
                "FROM pg_stat_database WHERE datname='" + dbName + "'"))));
        r.append(String.format("  %-30s : %,d%n", "Active Queries",
            HealthChecker.queryLong(conn, "SELECT COUNT(*) FROM pg_stat_activity WHERE state='active' AND datname='" + dbName + "'")));
        r.append(String.format("  %-30s : %,d%n", "Dead Tuples",
            HealthChecker.queryLong(conn, "SELECT COALESCE(SUM(n_dead_tup),0) FROM pg_stat_user_tables")));
        r.append(String.format("  %-30s : %,d%n", "Deadlocks",
            HealthChecker.queryLong(conn, "SELECT deadlocks FROM pg_stat_database WHERE datname='" + dbName + "'")));
    }

    static void appendLatestBenchmark(StringBuilder r) {
        try {
            Path benchDir = Paths.get("benchmarks");
            if (!Files.exists(benchDir)) { r.append("  No benchmark reports found.\n"); return; }
            Optional<Path> latest = Files.list(benchDir)
                .filter(p -> p.getFileName().toString().startsWith("dba_report_"))
                .sorted(Comparator.reverseOrder()).findFirst();
            if (latest.isPresent()) {
                r.append("  Source: ").append(latest.get().getFileName()).append("\n\n");
                String content = Files.readString(latest.get());
                // Append first 3000 chars of benchmark report
                r.append(content, 0, Math.min(content.length(), 3000));
                if (content.length() > 3000) r.append("\n  [... truncated — see full file]\n");
            } else {
                r.append("  No benchmark reports found. Run: benchmark\n");
            }
        } catch (IOException e) {
            r.append("  Could not read benchmark reports: ").append(e.getMessage()).append("\n");
        }
    }

    static void appendMonitoringStats(Connection conn, String dbName, StringBuilder r) throws SQLException {
        r.append(String.format("  %-30s : %s%n", "Total Transactions",
            String.format("%,d commits / %,d rollbacks",
                HealthChecker.queryLong(conn, "SELECT xact_commit   FROM pg_stat_database WHERE datname='" + dbName + "'"),
                HealthChecker.queryLong(conn, "SELECT xact_rollback FROM pg_stat_database WHERE datname='" + dbName + "'"))));
        r.append(String.format("  %-30s : %,d%n", "Seq Scans (all tables)",
            HealthChecker.queryLong(conn, "SELECT COALESCE(SUM(seq_scan),0) FROM pg_stat_user_tables")));
        r.append(String.format("  %-30s : %,d%n", "Index Scans (all tables)",
            HealthChecker.queryLong(conn, "SELECT COALESCE(SUM(idx_scan),0) FROM pg_stat_user_tables")));
        r.append(String.format("  %-30s : %,d%n", "Rows Fetched via Indexes",
            HealthChecker.queryLong(conn, "SELECT COALESCE(SUM(idx_tup_fetch),0) FROM pg_stat_user_tables")));
    }

    static void generateRecommendations(Connection conn, String dbName, StringBuilder r) throws SQLException {
        List<String> recs = new ArrayList<>();

        double cacheHit = HealthChecker.queryDouble(conn,
            "SELECT CASE WHEN (blks_hit+blks_read)=0 THEN 100.0 ELSE ROUND(blks_hit::NUMERIC/(blks_hit+blks_read)*100,2) END " +
            "FROM pg_stat_database WHERE datname='" + dbName + "'");
        if (cacheHit < 90) recs.add("Cache hit ratio is " + String.format("%.2f%%", cacheHit) +
            " (below 90%). Increase shared_buffers in postgresql.conf.");

        long deadTuples = HealthChecker.queryLong(conn,
            "SELECT COALESCE(SUM(n_dead_tup),0) FROM pg_stat_user_tables");
        if (deadTuples > 50000) recs.add("Dead tuples: " + String.format("%,d", deadTuples) +
            ". Run: VACUUM ANALYZE;");

        long unusedIdx = HealthChecker.queryLong(conn,
            "SELECT COUNT(*) FROM pg_stat_user_indexes WHERE idx_scan = 0");
        if (unusedIdx > 0) recs.add("Found " + unusedIdx + " low-usage index(es). Investigate before removal.");

        long blocked = HealthChecker.queryLong(conn,
            "SELECT COUNT(*) FROM pg_stat_activity WHERE wait_event_type='Lock' AND datname='" + dbName + "'");
        if (blocked > 0) recs.add("Blocked sessions detected (" + blocked + "). Investigate lock contention.");

        if (recs.isEmpty()) {
            r.append("  [✓] No critical recommendations. Database appears healthy.\n");
        } else {
            for (int i = 0; i < recs.size(); i++) {
                r.append(String.format("  %d. %s%n", i + 1, recs.get(i)));
            }
        }
        r.append("\n");
    }

    static void appendLatestAdvisorReport(StringBuilder r) {
        try {
            Path advDir = Paths.get("query_advisor");
            if (!Files.exists(advDir)) {
                r.append("  No Query Advisor reports found. Run the Query Advisor from the main menu.\n");
                return;
            }
            Optional<Path> latest = Files.list(advDir)
                .filter(p -> p.getFileName().toString().startsWith("advisor_report_"))
                .sorted(Comparator.reverseOrder()).findFirst();
            if (latest.isPresent()) {
                r.append("  Source: ").append(latest.get().getFileName()).append("\n\n");
                String content = Files.readString(latest.get());
                r.append(content, 0, Math.min(content.length(), 2000));
                if (content.length() > 2000) r.append("\n  [... truncated — see full file]\n");
            } else {
                r.append("  No Query Advisor reports found.\n");
            }
        } catch (IOException e) {
            r.append("  Could not read Query Advisor reports: ").append(e.getMessage()).append("\n");
        }
    }

    static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
