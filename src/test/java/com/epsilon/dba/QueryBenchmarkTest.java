package com.epsilon.dba;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import java.util.Collections;
import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Query Benchmark Unit Tests")
public class QueryBenchmarkTest {

    @Test
    @DisplayName("Parse EXPLAIN ANALYZE JSON correctly")
    void testParseExplainJson() {
        String json = "[{\n" +
            "  \"Plan\": {\n" +
            "    \"Node Type\": \"Bitmap Heap Scan\",\n" +
            "    \"Total Cost\": 1500.50,\n" +
            "    \"Actual Rows\": 1250,\n" +
            "    \"Actual Loops\": 1,\n" +
            "    \"Shared Hit Blocks\": 300,\n" +
            "    \"Shared Read Blocks\": 50,\n" +
            "    \"Plans\": [{\n" +
            "       \"Node Type\": \"Bitmap Index Scan\",\n" +
            "       \"Index Name\": \"idx_benchmark_test\"\n" +
            "    }]\n" +
            "  },\n" +
            "  \"Planning Time\": 0.15,\n" +
            "  \"Execution Time\": 4.25\n" +
            "}]";

        QueryBenchmark.ExplainPlan plan = QueryBenchmark.ExplainPlan.parse(json);
        assertEquals(0.15, plan.planningTimeMs);
        assertEquals(4.25, plan.executionTimeMs);
        assertEquals(1250, plan.actualRows);
        assertEquals(300, plan.sharedHitBlocks);
        assertEquals(50, plan.sharedReadBlocks);
        assertEquals("Bitmap Heap Scan", plan.scanType);
        assertEquals("idx_benchmark_test", plan.indexName);
    }

    @Test
    @DisplayName("Classification: OPTIMIZED when execution improves > 20%")
    void testOptimizedClassification() {
        QueryBenchmark.ExplainPlan beforePlan = new QueryBenchmark.ExplainPlan();
        beforePlan.executionTimeMs = 10.0;
        beforePlan.scanType = "Seq Scan";
        beforePlan.actualRows = 100;
        QueryBenchmark.BenchmarkResult before = new QueryBenchmark.BenchmarkResult(Collections.emptyList(), beforePlan);

        QueryBenchmark.ExplainPlan afterPlan = new QueryBenchmark.ExplainPlan();
        afterPlan.executionTimeMs = 2.0; // 80% improvement
        afterPlan.scanType = "Index Scan";
        afterPlan.actualRows = 100;
        QueryBenchmark.BenchmarkResult after = new QueryBenchmark.BenchmarkResult(Collections.emptyList(), afterPlan);

        QueryBenchmark.BenchmarkSummary summary = new QueryBenchmark.BenchmarkSummary();
        QueryBenchmark.BenchmarkCase bc = new QueryBenchmark.BenchmarkCase("Test", "Test Opt", "", Collections.emptyList(), "", "");

        QueryBenchmark.printComparison(bc, before, after, new StringBuilder(), summary);

        assertEquals(1, summary.optimized);
        assertEquals(0, summary.noMaterialChange);
    }

    @Test
    @DisplayName("Classification: NO MATERIAL CHANGE when sub-ms and no plan change")
    void testNoMaterialChangeClassification() {
        QueryBenchmark.ExplainPlan beforePlan = new QueryBenchmark.ExplainPlan();
        beforePlan.executionTimeMs = 0.5;
        beforePlan.scanType = "Index Scan";
        beforePlan.actualRows = 10;
        QueryBenchmark.BenchmarkResult before = new QueryBenchmark.BenchmarkResult(Collections.emptyList(), beforePlan);

        QueryBenchmark.ExplainPlan afterPlan = new QueryBenchmark.ExplainPlan();
        afterPlan.executionTimeMs = 0.4; 
        afterPlan.scanType = "Index Scan";
        afterPlan.actualRows = 10;
        QueryBenchmark.BenchmarkResult after = new QueryBenchmark.BenchmarkResult(Collections.emptyList(), afterPlan);

        QueryBenchmark.BenchmarkSummary summary = new QueryBenchmark.BenchmarkSummary();
        QueryBenchmark.BenchmarkCase bc = new QueryBenchmark.BenchmarkCase("Test", "Test No Change", "", Collections.emptyList(), "", "");

        QueryBenchmark.printComparison(bc, before, after, new StringBuilder(), summary);

        assertEquals(1, summary.inconclusive); // Because both < 1.0 and no plan change -> INCONCLUSIVE/LOW CONFIDENCE
    }

    @Test
    @DisplayName("Classification: REGRESSED when execution degrades")
    void testRegressedClassification() {
        QueryBenchmark.ExplainPlan beforePlan = new QueryBenchmark.ExplainPlan();
        beforePlan.executionTimeMs = 5.0;
        beforePlan.scanType = "Index Scan";
        beforePlan.actualRows = 100;
        QueryBenchmark.BenchmarkResult before = new QueryBenchmark.BenchmarkResult(Collections.emptyList(), beforePlan);

        QueryBenchmark.ExplainPlan afterPlan = new QueryBenchmark.ExplainPlan();
        afterPlan.executionTimeMs = 15.0; // Worsened
        afterPlan.scanType = "Bitmap Heap Scan";
        afterPlan.actualRows = 100;
        QueryBenchmark.BenchmarkResult after = new QueryBenchmark.BenchmarkResult(Collections.emptyList(), afterPlan);

        QueryBenchmark.BenchmarkSummary summary = new QueryBenchmark.BenchmarkSummary();
        QueryBenchmark.BenchmarkCase bc = new QueryBenchmark.BenchmarkCase("Test", "Test Regress", "", Collections.emptyList(), "", "");

        QueryBenchmark.printComparison(bc, before, after, new StringBuilder(), summary);

        assertEquals(1, summary.regressed);
    }
}
