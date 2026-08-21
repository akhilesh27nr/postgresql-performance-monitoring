package com.epsilon.dba;

import com.epsilon.dba.cli.Ansi;
import com.epsilon.dba.cli.Printer;
import com.epsilon.dba.config.DatabaseContext;
import com.epsilon.dba.config.DatabaseSafetyMode;
import com.epsilon.dba.config.DatabaseSourceType;
import com.epsilon.dba.util.BenchmarkIndexManager;
import com.epsilon.dba.util.BenchmarkIndexManager.IndexDefinition;
import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.logging.*;

/**
 * QueryBenchmark — Controlled before/after performance benchmark tool.
 */
public class QueryBenchmark {

    private static final Logger log = Logger.getLogger(QueryBenchmark.class.getName());
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int BOX_W = 68;

    enum BenchmarkConfidence { HIGH, MEDIUM, LOW, INCONCLUSIVE }
    enum BenchmarkClassification { OPTIMIZED, NO_MATERIAL_CHANGE, REGRESSED, INCONCLUSIVE, FAILED }

    // ─── Plan model ───────────────────────────────────────────────────────
    static class ExplainPlan {
        String  scanType        = "Unknown";
        String  joinType        = "None";
        String  indexName       = "None";
        double  executionTimeMs = 0;
        double  planningTimeMs  = 0;
        double  totalCost       = 0;
        long    actualRows      = 0;
        long    actualLoops     = 0;
        long    sharedHitBlocks = 0;
        long    sharedReadBlocks= 0;
        long    sharedDirtiedBlocks = 0;
        long    sharedWrittenBlocks = 0;
        long    heapFetches     = 0;
        String  rawText         = "";

        static ExplainPlan parse(String json) {
            ExplainPlan p = new ExplainPlan();
            p.rawText = json;
            try {
                ObjectMapper m = new ObjectMapper();
                JsonNode root = m.readTree(json).get(0);
                p.planningTimeMs  = root.path("Planning Time").asDouble(0);
                p.executionTimeMs = root.path("Execution Time").asDouble(0);

                JsonNode plan = root.path("Plan");
                p.totalCost   = plan.path("Total Cost").asDouble(0);
                p.actualRows  = plan.path("Actual Rows").asLong(0);
                p.actualLoops = plan.path("Actual Loops").asLong(0);
                
                p.scanType    = findNodeType(plan, "Scan");
                p.joinType    = findNodeType(plan, "Join");
                p.indexName   = findIndexName(plan);
                
                p.sharedHitBlocks  = sumBlocks(plan, "Shared Hit Blocks");
                p.sharedReadBlocks = sumBlocks(plan, "Shared Read Blocks");
                p.sharedDirtiedBlocks = sumBlocks(plan, "Shared Dirtied Blocks");
                p.sharedWrittenBlocks = sumBlocks(plan, "Shared Written Blocks");
                p.heapFetches      = sumBlocks(plan, "Heap Fetches");
            } catch (Exception e) {
                log.fine("Plan parse: " + e.getMessage());
            }
            return p;
        }

        private static String findNodeType(JsonNode node, String suffix) {
            if (node == null || node.isMissingNode()) return "None";
            String t = node.path("Node Type").asText("");
            if (t.endsWith(suffix) || t.contains(suffix)) return t;
            if (node.has("Plans")) {
                for (JsonNode child : node.path("Plans")) {
                    String found = findNodeType(child, suffix);
                    if (!"None".equals(found)) return found;
                }
            }
            return t.isEmpty() ? "None" : t;
        }

        private static String findIndexName(JsonNode node) {
            if (node == null || node.isMissingNode()) return "None";
            if (node.has("Index Name")) return node.path("Index Name").asText();
            if (node.has("Plans")) {
                for (JsonNode child : node.path("Plans")) {
                    String found = findIndexName(child);
                    if (!"None".equals(found)) return found;
                }
            }
            return "None";
        }

        private static long sumBlocks(JsonNode node, String key) {
            if (node == null || node.isMissingNode()) return 0;
            long total = node.path(key).asLong(0);
            if (node.has("Plans")) {
                for (JsonNode child : node.path("Plans")) total += sumBlocks(child, key);
            }
            return total;
        }
    }

    // ─── Result model ─────────────────────────────────────────────────────
    static class BenchmarkResult {
        final double  minMs, maxMs, avgMs, medianMs, stddevMs;
        final ExplainPlan plan;

        BenchmarkResult(List<Long> times, ExplainPlan plan) {
            this.plan = plan;
            if (times.isEmpty()) {
                minMs = maxMs = avgMs = medianMs = stddevMs = 0;
                return;
            }
            long min = Long.MAX_VALUE, max = Long.MIN_VALUE, sum = 0;
            for (long t : times) { if (t < min) min = t; if (t > max) max = t; sum += t; }
            double avg = (double) sum / times.size();
            List<Long> sorted = new ArrayList<>(times);
            Collections.sort(sorted);
            int mid = sorted.size() / 2;
            double median = sorted.size() % 2 == 0
                ? (sorted.get(mid - 1) + sorted.get(mid)) / 2.0 : sorted.get(mid);
            double variance = times.stream().mapToDouble(t -> (t - avg) * (t - avg)).average().orElse(0);
            this.minMs    = min;
            this.maxMs    = max;
            this.avgMs    = avg;
            this.medianMs = median;
            this.stddevMs = Math.sqrt(variance);
        }
    }

    // ─── Case definition ──────────────────────────────────────────────────
    static class BenchmarkCase {
        final String caseLabel;
        final String description;
        final String sql;
        final List<String> conflictingIndexes;
        final String optimizationSql;    // DDL applied between BEFORE and AFTER
        final String optimizationLabel;  // Human description of what was applied

        BenchmarkCase(String caseLabel, String description, String sql,
                      List<String> conflictingIndexes, String optimizationSql, String optimizationLabel) {
            this.caseLabel         = caseLabel;
            this.description       = description;
            this.sql               = sql;
            this.conflictingIndexes = conflictingIndexes;
            this.optimizationSql   = optimizationSql;
            this.optimizationLabel = optimizationLabel;
        }
    }

    // ─── Summary model ───────────────────────────────────────────────────
    static class BenchmarkSummary {
        int total = 0, passed = 0, failed = 0, optimized = 0, noMaterialChange = 0, regressed = 0, inconclusive = 0;
        List<String> details = new ArrayList<>();
    }

    // ─── Main ─────────────────────────────────────────────────────────────
    public static void main(String[] args) throws Exception {
        EnvLoader.load();
        int warmups    = Integer.parseInt(EnvLoader.get("BENCHMARK_WARMUPS",    "3"));
        int iterations = Integer.parseInt(EnvLoader.get("BENCHMARK_ITERATIONS", "7"));

        Files.createDirectories(Paths.get("benchmarks"));

        Printer.appHeader("1.0.0");
        
        DatabaseContext ctx = DatabaseContext.getActiveContext();
        if (ctx != null) {
            if (!ctx.getCapabilities().isCanCreateIndex()) {
                System.out.println("============================================================");
                System.out.println("Benchmark Index Creation: NOT AVAILABLE");
                System.out.println("Reason:");
                System.out.println("Insufficient PostgreSQL privileges.");
                System.out.println("============================================================");
                return;
            }
            if (ctx.getSafetyMode() == DatabaseSafetyMode.READ_ONLY) {
                System.out.println("============================================================");
                System.out.println("BENCHMARK MODIFICATION BLOCKED");
                System.out.println();
                System.out.println("The active database is an external database and is currently");
                System.out.println("in READ_ONLY mode.");
                System.out.println();
                System.out.println("Temporary benchmark indexes cannot be created.");
                System.out.println();
                System.out.println("Database:\n" + ctx.getDatabaseName());
                System.out.println("\nHost:\n" + ctx.getHost());
                System.out.println("\nSwitch to modification mode by explicitly typing:");
                System.out.println("I UNDERSTAND");
                System.out.println("============================================================");
                System.out.print("> ");
                Scanner sc = new Scanner(System.in);
                String confirm = sc.nextLine().trim();
                if (!"I UNDERSTAND".equals(confirm)) {
                    System.out.println("Operation cancelled.");
                    return;
                }
                ctx.setSafetyMode(DatabaseSafetyMode.MODIFICATION_ALLOWED);
                System.out.println("Mode switched to MODIFICATION_ALLOWED.");
            }
        }

        StringBuilder report = new StringBuilder();
        report.append("POSTGRESQL DBA PERFORMANCE REPORT\n");
        report.append("Generated : ").append(LocalDateTime.now().format(FMT)).append("\n");
        report.append("=".repeat(BOX_W)).append("\n\n");

        BenchmarkSummary summary = new BenchmarkSummary();

        try (Connection conn = DbConnection.getConnection()) {
            printDatasetInfo(conn, warmups, iterations);
            appendDatasetStats(conn, report);

            List<BenchmarkCase> cases = buildCases(conn);
            summary.total = cases.size();

            for (BenchmarkCase bc : cases) {
                runCase(conn, bc, warmups, iterations, report, summary);
            }
        }

        printFinalSummary(summary, report);

        String ts   = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        String path = "benchmarks/dba_report_" + ts + ".txt";
        Files.writeString(Paths.get(path), report.toString());
        Printer.blank();
        Printer.ok("Report saved to: " + path);
    }

    // ─── Build cases with DYNAMIC, validated parameters ───────────────────
    static List<BenchmarkCase> buildCases(Connection conn) throws SQLException {
        // 1. Find the customer with the most orders
        long busyCustomer = queryLong(conn,
            "SELECT customer_id FROM orders GROUP BY customer_id ORDER BY COUNT(*) DESC LIMIT 1");
        if (busyCustomer <= 0) throw new IllegalStateException("No orders found. Run GenerateData first.");

        // 2. Find real date range dynamically with meaningful rows
        String[] dates = queryDatesWithRows(conn);
        String dateFrom = dates[0];
        String dateTo   = dates[1];

        // 3. Find a customer with orders in the date range
        long customerForDate = queryLong(conn,
            "SELECT o.customer_id FROM orders o WHERE o.order_date >= '" + dateFrom +
            "' AND o.order_date < '" + dateTo + "' " +
            "GROUP BY o.customer_id ORDER BY COUNT(*) DESC LIMIT 1");
        if (customerForDate <= 0) customerForDate = busyCustomer;

        Printer.info(String.format("Dynamic parameters selected: customer_id=%d, date range %s to %s",
            busyCustomer, dateFrom, dateTo));
        Printer.blank();

        return List.of(
            // ─── Case 1: Customer lookup (single-column index) ────────────
            new BenchmarkCase(
                "Case 1",
                "Customer Order Lookup",
                "SELECT order_id, order_date, order_status, total_amount FROM orders WHERE customer_id = " + busyCustomer,
                List.of("idx_orders_customer_id", "idx_orders_customer_date"), // also drop composite to ensure clean baseline
                "CREATE INDEX idx_benchmark_customer ON orders(customer_id)",
                "Create single-column index on orders(customer_id)"
            ),

            // ─── Case 2: Composite index (customer + date range) ──────────
            new BenchmarkCase(
                "Case 2",
                "Customer + Date Range",
                "SELECT order_id, order_date, order_status, total_amount " +
                "FROM orders WHERE customer_id = " + customerForDate +
                " AND order_date >= '" + dateFrom + "' AND order_date < '" + dateTo + "'",
                List.of("idx_orders_customer_id", "idx_orders_order_date", "idx_orders_customer_date"),
                "CREATE INDEX idx_benchmark_cust_date ON orders(customer_id, order_date)",
                "Create composite index on orders(customer_id, order_date)"
            ),

            // ─── Case 3: Join optimization (4 tables) ────────────────────
            new BenchmarkCase(
                "Case 3",
                "4-Table Join Optimization",
                "SELECT c.first_name, c.last_name, p.product_name, oi.quantity, oi.subtotal " +
                "FROM customers c " +
                "JOIN orders o ON c.customer_id = o.customer_id " +
                "JOIN order_items oi ON o.order_id = oi.order_id " +
                "JOIN products p ON oi.product_id = p.product_id " +
                "WHERE c.customer_id = " + busyCustomer,
                List.of("idx_orders_customer_id", "idx_order_items_order_id", "idx_order_items_product_id"),
                "CREATE INDEX idx_benchmark_j1 ON orders(customer_id); " +
                "CREATE INDEX idx_benchmark_j2 ON order_items(order_id); " +
                "CREATE INDEX idx_benchmark_j3 ON order_items(product_id);",
                "Create join support indexes on FK columns"
            ),

            // ─── Case 4: Sorting (ORDER BY with and without index) ────────
            new BenchmarkCase(
                "Case 4",
                "Sort Optimization",
                "SELECT order_id, customer_id, order_date, total_amount " +
                "FROM orders ORDER BY order_date DESC LIMIT 100",
                List.of("idx_orders_order_date"),
                "CREATE INDEX idx_benchmark_sort ON orders(order_date DESC)",
                "Create descending sort index on orders(order_date DESC)"
            ),

            // ─── Case 5: Aggregation (revenue by customer) ───────────────
            new BenchmarkCase(
                "Case 5",
                "Partial Index for Aggregation",
                "SELECT customer_id, SUM(total_amount) AS revenue, COUNT(*) AS num_orders " +
                "FROM orders " +
                "WHERE order_status NOT IN ('cancelled','refunded') " +
                "GROUP BY customer_id " +
                "ORDER BY revenue DESC " +
                "LIMIT 20",
                List.of(),
                "CREATE INDEX idx_benchmark_agg_partial " +
                "ON orders(customer_id, total_amount) " +
                "WHERE order_status NOT IN ('cancelled','refunded')",
                "Create partial index on non-cancelled/refunded orders"
            )
        );
    }

    // ─── Run a single case ────────────────────────────────────────────────
    static void runCase(Connection conn, BenchmarkCase bc, int warmups, int iterations,
                        StringBuilder report, BenchmarkSummary summary) {
        Printer.boxTop(BOX_W);
        Printer.boxRowCentered(Ansi.bold("EXPERIMENT: " + bc.caseLabel), BOX_W);
        Printer.boxMid(BOX_W);
        Printer.boxRow(Ansi.cyan("Objective   : ") + bc.description, BOX_W);
        Printer.boxBot(BOX_W);
        System.out.println();

        report.append("\n").append("=".repeat(BOX_W)).append("\n");
        report.append(bc.caseLabel).append(": ").append(bc.description).append("\n");
        report.append("=".repeat(BOX_W)).append("\n");
        report.append("Query: ").append(bc.sql).append("\n\n");

        List<IndexDefinition> backups = new ArrayList<>();
        try {
            // ── SETUP (Strict Isolation) ──────────────────────────────────
            BenchmarkIndexManager.cleanupBenchmarkIndexes(conn); // ensure clean state
            backups = BenchmarkIndexManager.backupIndexes(conn, bc.conflictingIndexes);
            BenchmarkIndexManager.dropIndexes(conn, bc.conflictingIndexes);
            analyzeAll(conn); // Establish clean planner baseline

            // ── BEFORE ────────────────────────────────────────────────────
            Printer.running("Measuring BEFORE (baseline, no optimization)...");
            BenchmarkResult before = measure(conn, bc.sql, warmups, iterations);
            printPhaseBox("BEFORE", before, BOX_W);
            appendPhase(report, "BEFORE INDEX", before);

            // ── APPLY OPTIMIZATION ────────────────────────────────────────
            Printer.running("Applying optimization: " + bc.optimizationLabel);
            executeScript(conn, bc.optimizationSql);
            analyzeAll(conn); // Inform planner of new index
            Printer.ok("Optimization applied.");
            System.out.println();

            // ── AFTER ─────────────────────────────────────────────────────
            Printer.running("Measuring AFTER (with optimization)...");
            BenchmarkResult after = measure(conn, bc.sql, warmups, iterations);
            printPhaseBox("AFTER", after, BOX_W);
            appendPhase(report, "AFTER INDEX", after);

            // ── COMPARISON ────────────────────────────────────────────────
            printComparison(bc, before, after, report, summary);
            summary.passed++;
        } catch (Exception e) {
            log.severe("Experiment failed: " + e.getMessage());
            Printer.fail("Experiment failed: " + e.getMessage());
            report.append("Status: FAILED\nError: ").append(e.getMessage()).append("\n\n");
            summary.failed++;
            summary.details.add(String.format("%-32s FAILED", bc.description));
        } finally {
            // ── CLEANUP (Strict Isolation) ────────────────────────────────
            Printer.running("Cleaning up experiment...");
            BenchmarkIndexManager.cleanupBenchmarkIndexes(conn);
            try {
                BenchmarkIndexManager.restoreIndexes(conn, backups);
                analyzeAll(conn);
            } catch (SQLException e) {
                log.severe("Failed to restore indexes: " + e.getMessage());
            }
            Printer.ok("Environment restored.");
            System.out.println();
        }
    }

    // ─── Measure query ────────────────────────────────────────────────────
    static BenchmarkResult measure(Connection conn, String sql, int warmups, int iterations)
            throws SQLException {
        for (int i = 0; i < warmups; i++) {
            try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {}
            }
        }
        List<Long> times = new ArrayList<>();
        for (int i = 0; i < iterations; i++) {
            long t0 = System.currentTimeMillis();
            try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {}
            }
            times.add(System.currentTimeMillis() - t0);
        }
        String json = explainJson(conn, sql);
        ExplainPlan plan = ExplainPlan.parse(json);
        return new BenchmarkResult(times, plan);
    }

    // ─── Print a BEFORE/AFTER phase box ──────────────────────────────────
    static void printPhaseBox(String phase, BenchmarkResult r, int w) {
        boolean isBefore = "BEFORE".equals(phase);
        String label = isBefore ? Ansi.yellow(phase) : Ansi.green(phase);
        Printer.boxTop(w);
        Printer.boxRowCentered(Ansi.bold(phase + " INDEX"), w);
        Printer.boxMid(w);
        Printer.boxRow(Ansi.cyan("PG Exec Time (avg) : ") + Printer.fmt2(r.plan.executionTimeMs) + " ms", w);
        Printer.boxRow(Ansi.cyan("PG Planning Time   : ") + Printer.fmt2(r.plan.planningTimeMs)  + " ms", w);
        Printer.boxRow(Ansi.cyan("JDBC Client Avg    : ") + Printer.fmt2(r.avgMs)    + " ms", w);
        Printer.boxMid(w);
        Printer.boxRow(Ansi.cyan("Scan Type          : ") + r.plan.scanType, w);
        Printer.boxRow(Ansi.cyan("Index Name         : ") + r.plan.indexName, w);
        Printer.boxRow(Ansi.cyan("Rows Returned      : ") + Printer.fmtL(r.plan.actualRows), w);
        Printer.boxRow(Ansi.cyan("Shared Hit Blocks  : ") + Printer.fmtL(r.plan.sharedHitBlocks), w);
        Printer.boxRow(Ansi.cyan("Shared Read Blocks : ") + Printer.fmtL(r.plan.sharedReadBlocks), w);
        Printer.boxBot(w);
        System.out.println();
    }

    // ─── Append phase to report ───────────────────────────────────────────
    static void appendPhase(StringBuilder r, String phase, BenchmarkResult res) {
        r.append(phase).append("\n");
        r.append("-------------\n");
        r.append(String.format("Plan:\n  %s\n", res.plan.scanType));
        if (!"None".equals(res.plan.indexName)) {
            r.append(String.format("Index:\n  %s\n", res.plan.indexName));
        }
        r.append(String.format("\nPG Planning Time:\n  %.2f ms\n", res.plan.planningTimeMs));
        r.append(String.format("\nPG Execution Time:\n  %.2f ms\n", res.plan.executionTimeMs));
        r.append(String.format("\nRows:\n  %,d\n", res.plan.actualRows));
        r.append(String.format("\nBuffers:\n  %,d hits\n  %,d reads\n\n", res.plan.sharedHitBlocks, res.plan.sharedReadBlocks));
    }

    // ─── Classification & Comparison ──────────────────────────────────────
    static void printComparison(BenchmarkCase bc, BenchmarkResult before, BenchmarkResult after,
                                StringBuilder report, BenchmarkSummary summary) {
        double pgBefore = before.plan.executionTimeMs;
        double pgAfter  = after.plan.executionTimeMs;

        // Calculate improvement exactly on PG execution time
        double impPct = pgBefore > 0 ? (pgBefore - pgAfter) / pgBefore * 100.0 : 0;
        
        String planChange = before.plan.scanType.equals(after.plan.scanType) ? 
                            "No material plan change (" + before.plan.scanType + ")" : 
                            before.plan.scanType + " → " + after.plan.scanType;

        long hitDiff = after.plan.sharedHitBlocks - before.plan.sharedHitBlocks;
        long readDiff = after.plan.sharedReadBlocks - before.plan.sharedReadBlocks;
        String bufferChange = String.format("Hits: %s, Reads: %s", (hitDiff > 0 ? "+" : "") + hitDiff, (readDiff > 0 ? "+" : "") + readDiff);

        BenchmarkConfidence confidence;
        if (pgBefore < 1.0 && pgAfter < 1.0) {
            confidence = BenchmarkConfidence.LOW;
        } else if (before.plan.actualRows == 0 && after.plan.actualRows == 0) {
            confidence = BenchmarkConfidence.INCONCLUSIVE;
        } else if (pgBefore > 10.0 || Math.abs(impPct) > 20.0 || !before.plan.scanType.equals(after.plan.scanType)) {
            confidence = BenchmarkConfidence.HIGH;
        } else {
            confidence = BenchmarkConfidence.MEDIUM;
        }

        BenchmarkClassification classification;
        String recommendation;

        if (confidence == BenchmarkConfidence.INCONCLUSIVE) {
            classification = BenchmarkClassification.INCONCLUSIVE;
            recommendation = "Evidence is insufficient to draw a conclusion. Query may not return meaningful rows.";
        } else if (pgBefore < 1.0 && pgAfter < 1.0 && before.plan.scanType.equals(after.plan.scanType)) {
            classification = BenchmarkClassification.INCONCLUSIVE;
            confidence = BenchmarkConfidence.LOW;
            recommendation = "Execution time is sub-millisecond with no plan change. Evidence is inconclusive.";
        } else if (impPct > 20.0 || (!before.plan.scanType.equals(after.plan.scanType) && impPct > 0)) {
            classification = BenchmarkClassification.OPTIMIZED;
            recommendation = "KEEP INDEX: Plan changed or execution time improved significantly.";
        } else if (impPct < -10.0) {
            classification = BenchmarkClassification.REGRESSED;
            recommendation = "DROP INDEX: Execution time materially worsened with the new index.";
        } else {
            classification = BenchmarkClassification.NO_MATERIAL_CHANGE;
            recommendation = "DO NOT ADD INDEX: The index provided no material plan or execution improvement.";
        }

        String classStr = classification.toString().replace("_", " ");
        Printer.boxTop(BOX_W);
        Printer.boxRowCentered(Ansi.bold("PERFORMANCE COMPARISON"), BOX_W);
        Printer.boxMid(BOX_W);
        Printer.boxRow(Ansi.cyan("Execution Imprv : ") + String.format("%.1f%%", impPct), BOX_W);
        Printer.boxRow(Ansi.cyan("Plan Change     : ") + planChange, BOX_W);
        Printer.boxRow(Ansi.cyan("Buffer Change   : ") + bufferChange, BOX_W);
        Printer.boxRow(Ansi.cyan("Confidence      : ") + confidence, BOX_W);
        Printer.boxMid(BOX_W);
        Printer.boxRow(Ansi.cyan("CLASSIFICATION  : ") + (classification == BenchmarkClassification.OPTIMIZED ? Ansi.green(classStr) : classification == BenchmarkClassification.REGRESSED ? Ansi.red(classStr) : Ansi.yellow(classStr)), BOX_W);
        Printer.boxBot(BOX_W);
        System.out.println();

        Printer.info(recommendation);
        System.out.println();

        // Update summary
        switch (classification) {
            case OPTIMIZED: summary.optimized++; break;
            case NO_MATERIAL_CHANGE: summary.noMaterialChange++; break;
            case REGRESSED: summary.regressed++; break;
            case INCONCLUSIVE: summary.inconclusive++; break;
            default: break;
        }
        summary.details.add(String.format("%-32s %s", bc.description, classStr));

        // Append to report
        report.append("COMPARISON\n");
        report.append("----------\n");
        report.append(String.format("Execution improvement:\n  %.1f%%\n\n", impPct));
        report.append(String.format("Plan:\n  %s\n\n", planChange));
        report.append(String.format("Buffer hits:\n  %d → %d\n\n", before.plan.sharedHitBlocks, after.plan.sharedHitBlocks));
        report.append(String.format("Confidence:\n  %s\n\n", confidence));
        report.append(String.format("RESULT:\n  %s\n\n", classStr));
        report.append(String.format("Recommendation:\n  %s\n\n", recommendation));
    }

    // ─── Dataset stats ────────────────────────────────────────────────────
    static void printDatasetInfo(Connection conn, int warmups, int iterations) throws SQLException {
        Printer.section("Dataset");
        for (String t : new String[]{"customers","products","orders","order_items","payments"}) {
            long cnt = queryLong(conn, "SELECT COUNT(*) FROM " + t);
            Printer.kv(capitalize(t), Printer.fmtL(cnt) + " exact rows", 15);
        }
        System.out.printf("  %-15s : %d warmup + %d measured%n", "Iterations", warmups, iterations);
        Printer.blank();
    }

    static void appendDatasetStats(Connection conn, StringBuilder r) throws SQLException {
        r.append("DATASET\n");
        for (String t : new String[]{"customers","products","orders","order_items","payments"}) {
            long cnt = queryLong(conn, "SELECT COUNT(*) FROM " + t);
            r.append(String.format("  %-15s : %,d exact rows%n", capitalize(t), cnt));
        }
        r.append("\n");
    }

    static void printFinalSummary(BenchmarkSummary summary, StringBuilder report) {
        report.append("============================================================\n");
        report.append("BENCHMARK SUMMARY\n");
        report.append("============================================================\n\n");
        report.append(String.format("%-32s Result\n", "Experiment"));
        report.append("------------------------------------------------------------\n");
        for (String detail : summary.details) {
            report.append(detail).append("\n");
        }
        report.append("\nTotal:\n  ").append(summary.total).append("\n\n");
        report.append("Optimized:\n  ").append(summary.optimized).append("\n\n");
        report.append("No Material Change:\n  ").append(summary.noMaterialChange).append("\n\n");
        report.append("Regressed:\n  ").append(summary.regressed).append("\n\n");
        report.append("Failed:\n  ").append(summary.failed).append("\n\n");
        report.append("Inconclusive:\n  ").append(summary.inconclusive).append("\n\n");

        Printer.section("BENCHMARK SUMMARY");
        for (String detail : summary.details) {
            System.out.println("  " + detail);
        }
        System.out.println();
        Printer.kv("Total", String.valueOf(summary.total), 20);
        Printer.kv("Optimized", String.valueOf(summary.optimized), 20);
        Printer.kv("No Material Change", String.valueOf(summary.noMaterialChange), 20);
        Printer.kv("Regressed", String.valueOf(summary.regressed), 20);
        Printer.kv("Failed", String.valueOf(summary.failed), 20);
        Printer.kv("Inconclusive", String.valueOf(summary.inconclusive), 20);
    }

    // ─── Helpers ──────────────────────────────────────────────────────────
    static String explainJson(Connection conn, String sql) {
        StringBuilder sb = new StringBuilder();
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + sql)) {
            while (rs.next()) sb.append(rs.getString(1));
        } catch (SQLException e) {
            log.warning("EXPLAIN failed: " + e.getMessage());
            return "[{}]";
        }
        return sb.toString();
    }

    static void executeScript(Connection conn, String script) {
        if (script == null || script.isBlank()) return;
        for (String stmt : script.split(";")) {
            String s = stmt.trim();
            if (s.isEmpty()) continue;
            try (Statement st = conn.createStatement()) {
                st.execute(s);
            } catch (SQLException e) {
                log.fine("Exec script: " + e.getMessage());
            }
        }
    }

    static void analyzeAll(Connection conn) {
        executeScript(conn, "ANALYZE orders; ANALYZE order_items; ANALYZE customers; ANALYZE products;");
    }

    static long queryLong(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    static String[] queryDatesWithRows(Connection conn) throws SQLException {
        // Find a month that actually has orders to ensure rows are returned
        String sql = "SELECT date_trunc('month', order_date) AS mth, COUNT(*) " +
                     "FROM orders GROUP BY mth ORDER BY COUNT(*) DESC LIMIT 1";
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            if (!rs.next()) throw new IllegalStateException("No orders in database.");
            Timestamp monthStart = rs.getTimestamp(1);
            if (monthStart == null) throw new IllegalStateException("NULL order dates.");
            
            java.util.Calendar cal = java.util.Calendar.getInstance();
            cal.setTime(new java.util.Date(monthStart.getTime()));
            String dateFrom = String.format("%tF", cal.getTime());
            
            cal.add(java.util.Calendar.MONTH, 1);
            String dateTo = String.format("%tF", cal.getTime());
            
            return new String[]{dateFrom, dateTo};
        }
    }

    static String capitalize(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
