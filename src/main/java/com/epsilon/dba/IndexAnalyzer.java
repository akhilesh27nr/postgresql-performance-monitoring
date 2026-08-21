package com.epsilon.dba;

import com.epsilon.dba.cli.Ansi;
import com.epsilon.dba.cli.Printer;
import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;

import java.sql.*;
import java.util.*;

/**
 * IndexAnalyzer — PostgreSQL index usage and size analysis.
 *
 * <p>Reads from pg_stat_user_indexes and pg_indexes to show:</p>
 * <ul>
 *   <li>Each user index with scan count and physical size</li>
 *   <li>Flagged unused indexes (potentially wasteful write overhead)</li>
 *   <li>Bloated indexes (large but rarely used)</li>
 * </ul>
 *
 * <p>Does NOT automatically drop any index. Safe, read-only tool.</p>
 */
public class IndexAnalyzer {

    public static void main(String[] args) throws Exception {
        EnvLoader.load();
        Printer.appHeader("1.0.0");
        run();
    }

    public static void run() {
        try (Connection conn = DbConnection.getConnection()) {
            printIndexAnalysis(conn);
        } catch (SQLException e) {
            Printer.fail("Database error: " + e.getMessage());
        }
    }

    static void printIndexAnalysis(Connection conn) throws SQLException {
        Printer.section("INDEX UTILIZATION");

        String sql = """
            SELECT
                i.relname                                AS index_name,
                t.relname                                AS table_name,
                COALESCE(s.idx_scan, 0)                 AS scans,
                pg_size_pretty(pg_relation_size(i.oid))  AS index_size,
                pg_relation_size(i.oid)                  AS size_bytes
            FROM pg_index ix
            JOIN pg_class  i ON i.oid = ix.indexrelid
            JOIN pg_class  t ON t.oid = ix.indrelid
            LEFT JOIN pg_stat_user_indexes s ON s.indexrelid = ix.indexrelid
            WHERE t.relkind = 'r'
              AND t.relname NOT LIKE 'pg_%'
            ORDER BY table_name, index_name
            """;

        List<String[]> rows = new ArrayList<>();
        List<String[]> warnings = new ArrayList<>();

        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                String idxName  = rs.getString("index_name");
                String tblName  = rs.getString("table_name");
                long   scans    = rs.getLong("scans");
                String sizeStr  = rs.getString("index_size");
                long   sizeB    = rs.getLong("size_bytes");

                String scansStr = Printer.fmtL(scans);
                String flags    = "";

                if (scans == 0) {
                    scansStr = Ansi.yellow("0 (low-usage)");
                    flags = "[!] Low-usage index";
                    warnings.add(new String[]{"UNUSED", tblName + "." + idxName, sizeStr});
                } else if (sizeB > 50L * 1024 * 1024 && scans < 100) {
                    flags = "[!] Large, low-scan";
                    warnings.add(new String[]{"LARGE+LOW_SCAN", tblName + "." + idxName, sizeStr});
                }

                rows.add(new String[]{idxName, tblName, scansStr, sizeStr, flags});
            }
        }

        if (rows.isEmpty()) {
            Printer.info("No user indexes found.");
        } else {
            Printer.table(
                new String[]{"INDEX NAME", "TABLE", "SCANS", "SIZE", "FLAGS"},
                rows.toArray(new String[0][]),
                new int[]{36, 16, 14, 10, 22}
            );
        }

        // ── Summary ───────────────────────────────────────────────────────
        Printer.section("SUMMARY");
        System.out.printf("  %-30s : %,d%n", "Total indexes", rows.size());
        long unusedCount = warnings.stream().filter(w -> "UNUSED".equals(w[0])).count();
        System.out.printf("  %-30s : %,d%n", "Low-usage indexes", unusedCount);

        if (!warnings.isEmpty()) {
            Printer.blank();
            Printer.sectionW("WARNINGS", 60);
            for (String[] w : warnings) {
                if ("UNUSED".equals(w[0])) {
                    Printer.warn(String.format("Potentially unused index: %-38s (size: %s)", w[1], w[2]));
                } else {
                    Printer.warn(String.format("Large index with low scan count: %-30s (size: %s)", w[1], w[2]));
                }
            }
            Printer.blank();
            Printer.info("NOTE: Investigate before removal.");
            Printer.info("      An index may have low usage because the query pattern changed");
            Printer.info("      or data volume is small. Always verify with EXPLAIN ANALYZE.");
        } else {
            Printer.blank();
            Printer.ok("All indexes appear to be in use.");
        }
        Printer.blank();
    }
}
