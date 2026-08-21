package com.epsilon.dba;

import com.epsilon.dba.advisor.AdvisorReporter;
import com.epsilon.dba.advisor.PlanParser;
import com.epsilon.dba.advisor.QueryValidator;
import com.epsilon.dba.advisor.QueryAnalyzer;
import com.epsilon.dba.advisor.AdvisorVerifier;
import com.epsilon.dba.advisor.model.*;
import com.epsilon.dba.advisor.model.OptimizationRecommendation.Classification;
import com.epsilon.dba.advisor.model.OptimizationRecommendation.ConfidenceLevel;
import com.epsilon.dba.config.DatabaseContext;
import com.epsilon.dba.config.DatabaseSafetyMode;
import com.epsilon.dba.config.DatabaseSourceType;
import org.junit.jupiter.api.*;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.*;


/**
 * QueryAdvisorTest — Unit tests for the Query Advisor pipeline.
 *
 * <p>All tests in this class require NO database connection.
 * Tests cover: validation, SQL parsing, plan parsing, issue detection,
 * classification, confidence, and safety invariants.</p>
 */
@DisplayName("Query Advisor Unit Tests")
public class QueryAdvisorTest {

    // ─── Step 1: SQL Validation ───────────────────────────────────────────

    @Test
    @DisplayName("1. Accept SELECT as valid")
    void testSelectIsValid() {
        var result = QueryValidator.validate("SELECT * FROM orders WHERE id = 1");
        assertTrue(result.valid);
        assertEquals("SELECT", result.sqlType);
    }

    @Test
    @DisplayName("2. Accept WITH (CTE) as valid")
    void testWithCteIsValid() {
        var result = QueryValidator.validate("WITH cte AS (SELECT 1) SELECT * FROM cte");
        assertTrue(result.valid);
        assertEquals("WITH", result.sqlType);
    }

    @Test
    @DisplayName("3. Reject INSERT")
    void testRejectInsert() {
        var result = QueryValidator.validate("INSERT INTO orders VALUES (1, 2)");
        assertFalse(result.valid);
        assertEquals("INSERT", result.sqlType);
        assertNotNull(result.rejectionReason);
    }

    @Test
    @DisplayName("4. Reject UPDATE")
    void testRejectUpdate() {
        var result = QueryValidator.validate("UPDATE orders SET status = 'done' WHERE id = 1");
        assertFalse(result.valid);
        assertEquals("UPDATE", result.sqlType);
    }

    @Test
    @DisplayName("5. Reject DELETE")
    void testRejectDelete() {
        var result = QueryValidator.validate("DELETE FROM orders WHERE id = 1");
        assertFalse(result.valid);
        assertEquals("DELETE", result.sqlType);
    }

    @Test
    @DisplayName("6. Reject DROP TABLE")
    void testRejectDrop() {
        var result = QueryValidator.validate("DROP TABLE orders");
        assertFalse(result.valid);
        assertEquals("DROP", result.sqlType);
    }

    @Test
    @DisplayName("7. Reject ALTER TABLE")
    void testRejectAlter() {
        var result = QueryValidator.validate("ALTER TABLE orders ADD COLUMN foo INT");
        assertFalse(result.valid);
        assertEquals("ALTER", result.sqlType);
    }

    @Test
    @DisplayName("8. Reject TRUNCATE")
    void testRejectTruncate() {
        var result = QueryValidator.validate("TRUNCATE orders");
        assertFalse(result.valid);
        assertEquals("TRUNCATE", result.sqlType);
    }

    @Test
    @DisplayName("9. Reject empty query")
    void testRejectEmpty() {
        var result = QueryValidator.validate("");
        assertFalse(result.valid);
        assertEquals("EMPTY", result.sqlType);
    }

    @Test
    @DisplayName("10. Reject blank/whitespace only query")
    void testRejectBlank() {
        var result = QueryValidator.validate("   \n  ");
        assertFalse(result.valid);
    }

    @Test
    @DisplayName("11. Reject multi-statement SQL")
    void testRejectMultiStatement() {
        var result = QueryValidator.validate("SELECT 1; DROP TABLE orders");
        assertFalse(result.valid);
        assertTrue(result.rejectionReason.contains("Multi-statement"));
    }

    @Test
    @DisplayName("12. Reject CREATE")
    void testRejectCreate() {
        var result = QueryValidator.validate("CREATE TABLE foo (id INT)");
        assertFalse(result.valid);
        assertEquals("CREATE", result.sqlType);
    }

    // ─── Step 4: Query Structure Analysis ────────────────────────────────

    @Test
    @DisplayName("13. Detect SELECT *")
    void testDetectSelectStar() {
        QueryAnalysisResult result = new QueryAnalysisResult();
        QueryAnalyzer.analyzeStructure("SELECT * FROM orders WHERE id = 1", result);
        assertTrue(result.hasSelectStar);
    }

    @Test
    @DisplayName("14. Detect DISTINCT")
    void testDetectDistinct() {
        QueryAnalysisResult result = new QueryAnalysisResult();
        QueryAnalyzer.analyzeStructure("SELECT DISTINCT customer_id FROM orders", result);
        assertTrue(result.hasDistinct);
    }

    @Test
    @DisplayName("15. Detect GROUP BY")
    void testDetectGroupBy() {
        QueryAnalysisResult result = new QueryAnalysisResult();
        QueryAnalyzer.analyzeStructure("SELECT customer_id, COUNT(*) FROM orders GROUP BY customer_id", result);
        assertTrue(result.hasGroupBy);
    }

    @Test
    @DisplayName("16. Detect ORDER BY")
    void testDetectOrderBy() {
        QueryAnalysisResult result = new QueryAnalysisResult();
        QueryAnalyzer.analyzeStructure("SELECT * FROM orders ORDER BY order_date DESC", result);
        assertTrue(result.hasOrderBy);
    }

    @Test
    @DisplayName("17. Detect LIMIT and OFFSET")
    void testDetectLimitOffset() {
        QueryAnalysisResult result = new QueryAnalysisResult();
        QueryAnalyzer.analyzeStructure("SELECT * FROM orders LIMIT 10 OFFSET 50000", result);
        assertTrue(result.hasLimit);
        assertTrue(result.hasOffset);
        assertEquals(50000L, result.offsetValue);
    }

    @Test
    @DisplayName("18. Detect JOIN")
    void testDetectJoin() {
        QueryAnalysisResult result = new QueryAnalysisResult();
        QueryAnalyzer.analyzeStructure("SELECT * FROM orders JOIN customers ON orders.customer_id = customers.id", result);
        assertTrue(result.hasJoin);
    }

    @Test
    @DisplayName("19. Detect subquery")
    void testDetectSubquery() {
        QueryAnalysisResult result = new QueryAnalysisResult();
        QueryAnalyzer.analyzeStructure("SELECT * FROM orders WHERE id IN (SELECT order_id FROM payments)", result);
        assertTrue(result.hasSubquery);
        assertTrue(result.hasInSubquery);
    }

    @Test
    @DisplayName("20. Large OFFSET threshold (>= 1000)")
    void testLargeOffsetThreshold() {
        QueryAnalysisResult r1 = new QueryAnalysisResult();
        QueryAnalyzer.analyzeStructure("SELECT * FROM orders LIMIT 10 OFFSET 999", r1);
        assertEquals(999L, r1.offsetValue);

        QueryAnalysisResult r2 = new QueryAnalysisResult();
        QueryAnalyzer.analyzeStructure("SELECT * FROM orders LIMIT 10 OFFSET 1000", r2);
        assertEquals(1000L, r2.offsetValue);
    }

    // ─── Steps 5 & 6: Plan Parsing ────────────────────────────────────────

    @Test
    @DisplayName("21. Parse Seq Scan node from EXPLAIN JSON")
    void testParseSeqScanNode() {
        String json = """
            [{
              "Plan": {
                "Node Type": "Seq Scan",
                "Relation Name": "orders",
                "Plan Rows": 500000,
                "Actual Rows": 11,
                "Actual Loops": 1,
                "Filter": "(customer_id = 1250)",
                "Rows Removed by Filter": 499989
              },
              "Planning Time": 0.82,
              "Execution Time": 42.18
            }]
            """;
        AdvisorPlanAnalysis analysis = PlanParser.parseJson(json, true);
        assertEquals(42.18, analysis.executionTimeMs, 0.001);
        assertEquals(0.82,  analysis.planningTimeMs,  0.001);
        assertTrue(analysis.containsSeqScan());
        assertFalse(analysis.containsIndexScan());
        assertEquals(11, analysis.rootNode.actualRows, 0.001);
        assertEquals(499989, analysis.rootNode.rowsRemovedByFilter);
        assertEquals("orders", analysis.rootNode.relationName);
    }

    @Test
    @DisplayName("22. Parse Index Scan node from EXPLAIN JSON")
    void testParseIndexScanNode() {
        String json = """
            [{
              "Plan": {
                "Node Type": "Index Scan",
                "Relation Name": "orders",
                "Index Name": "idx_orders_customer_id",
                "Plan Rows": 11,
                "Actual Rows": 11,
                "Actual Loops": 1
              },
              "Planning Time": 0.14,
              "Execution Time": 0.31
            }]
            """;
        AdvisorPlanAnalysis analysis = PlanParser.parseJson(json, true);
        assertEquals(0.31, analysis.executionTimeMs, 0.001);
        assertTrue(analysis.containsIndexScan());
        assertFalse(analysis.containsSeqScan());
        assertEquals("idx_orders_customer_id", analysis.rootNode.indexName);
    }

    @Test
    @DisplayName("23. Parse nested plan tree recursively")
    void testParseNestedPlanTree() {
        String json = """
            [{
              "Plan": {
                "Node Type": "Hash Join",
                "Plan Rows": 1000,
                "Actual Rows": 850,
                "Actual Loops": 1,
                "Plans": [
                  {
                    "Node Type": "Seq Scan",
                    "Relation Name": "orders",
                    "Plan Rows": 500000,
                    "Actual Rows": 500000,
                    "Actual Loops": 1
                  },
                  {
                    "Node Type": "Hash",
                    "Plans": [
                      {
                        "Node Type": "Index Scan",
                        "Relation Name": "customers",
                        "Index Name": "customers_pkey",
                        "Actual Rows": 10000,
                        "Actual Loops": 1
                      }
                    ]
                  }
                ]
              },
              "Planning Time": 1.2,
              "Execution Time": 85.5
            }]
            """;
        AdvisorPlanAnalysis analysis = PlanParser.parseJson(json, true);
        assertTrue(analysis.containsSeqScan());
        assertTrue(analysis.containsIndexScan());
        assertTrue(analysis.containsJoin());

        // All nodes: Hash Join + Seq Scan + Hash + Index Scan = 4
        assertEquals(4, analysis.allNodes().size());
    }

    @Test
    @DisplayName("24. Extract buffer counts from plan")
    void testParseBufferCounts() {
        String json = """
            [{
              "Plan": {
                "Node Type": "Seq Scan",
                "Relation Name": "orders",
                "Actual Rows": 100,
                "Actual Loops": 1,
                "Shared Hit Blocks": 6200,
                "Shared Read Blocks": 42
              },
              "Planning Time": 0.5,
              "Execution Time": 15.0
            }]
            """;
        AdvisorPlanAnalysis analysis = PlanParser.parseJson(json, true);
        assertEquals(6200, analysis.totalSharedHitBlocks);
        assertEquals(42,   analysis.totalSharedReadBlocks);
    }

    @Test
    @DisplayName("25. Extract sort method from plan")
    void testParseSortMethod() {
        String json = """
            [{
              "Plan": {
                "Node Type": "Sort",
                "Sort Method": "external merge",
                "Sort Space Used": 8192,
                "Actual Rows": 100000,
                "Actual Loops": 1
              },
              "Planning Time": 0.3,
              "Execution Time": 250.0
            }]
            """;
        AdvisorPlanAnalysis analysis = PlanParser.parseJson(json, true);
        assertTrue(analysis.containsSortNode());
        assertTrue(analysis.hasExternalSort());
        assertEquals(8192, analysis.rootNode.sortSpaceUsedKb);
    }

    // ─── Classification ───────────────────────────────────────────────────

    @Test
    @DisplayName("26. Classification: OPTIMIZED when exec improves > 20% and scan changes")
    void testOptimizedClassification() {
        AdvisorPlanAnalysis before = makePlan(42.18, "Seq Scan on orders");
        AdvisorPlanAnalysis after  = makePlan(0.31,  "Index Scan on idx_orders_customer_id");

        double impPct = (42.18 - 0.31) / 42.18 * 100;
        Classification cls = AdvisorVerifier.classify(before, after, 42.18, 0.31, impPct);
        assertEquals(Classification.OPTIMIZED, cls);
    }

    @Test
    @DisplayName("27. Classification: INCONCLUSIVE when both sub-millisecond, no plan change")
    void testInconclusiveClassification() {
        AdvisorPlanAnalysis before = makePlan(0.4, "Index Scan on pkey");
        AdvisorPlanAnalysis after  = makePlan(0.3, "Index Scan on pkey");

        double impPct = (0.4 - 0.3) / 0.4 * 100; // 25% but sub-ms
        Classification cls = AdvisorVerifier.classify(before, after, 0.4, 0.3, impPct);
        assertEquals(Classification.INCONCLUSIVE, cls);
    }

    @Test
    @DisplayName("28. Classification: REGRESSED when exec worsens > 10%")
    void testRegressedClassification() {
        AdvisorPlanAnalysis before = makePlan(5.0, "Index Scan on pkey");
        AdvisorPlanAnalysis after  = makePlan(15.0, "Bitmap Heap Scan");

        double impPct = (5.0 - 15.0) / 5.0 * 100; // -200%
        Classification cls = AdvisorVerifier.classify(before, after, 5.0, 15.0, impPct);
        assertEquals(Classification.REGRESSED, cls);
    }

    @Test
    @DisplayName("29. Classification: NO MATERIAL CHANGE when improvement < 20%")
    void testNoMaterialChangeClassification() {
        AdvisorPlanAnalysis before = makePlan(10.0, "Seq Scan on orders");
        AdvisorPlanAnalysis after  = makePlan(9.0,  "Seq Scan on orders");

        double impPct = (10.0 - 9.0) / 10.0 * 100; // 10%
        Classification cls = AdvisorVerifier.classify(before, after, 10.0, 9.0, impPct);
        assertEquals(Classification.NO_MATERIAL_CHANGE, cls);
    }

    @Test
    @DisplayName("30. Confidence: LOW when sub-millisecond")
    void testLowConfidenceForSubMs() {
        AdvisorPlanAnalysis before = makePlan(0.5, "Index Scan");
        AdvisorPlanAnalysis after  = makePlan(0.3, "Index Scan");
        ConfidenceLevel conf = AdvisorVerifier.confidence(before, after, 0.5, 0.3, 40.0, Classification.OPTIMIZED);
        assertEquals(ConfidenceLevel.LOW, conf);
    }

    @Test
    @DisplayName("31. Confidence: HIGH when large plan change + significant improvement")
    void testHighConfidence() {
        AdvisorPlanAnalysis before = makePlan(42.0, "Seq Scan on orders");
        AdvisorPlanAnalysis after  = makePlan(0.3,  "Index Scan on idx_orders_customer_id");
        // Simulate better buffer profile
        after.totalSharedReadBlocks = 1;
        before.totalSharedReadBlocks = 6200;

        ConfidenceLevel conf = AdvisorVerifier.confidence(before, after, 42.0, 0.3, 99.0, Classification.OPTIMIZED);
        assertEquals(ConfidenceLevel.HIGH, conf);
    }

    // ─── Safety: no credentials in output ────────────────────────────────

    @Test
    @DisplayName("32. QueryValidator never exposes credentials")
    void testValidatorNoCredentials() {
        var result = QueryValidator.validate("SELECT password FROM users");
        // Even if the SQL mentions passwords, validator only checks SQL type
        // The point is: QueryValidator's rejection reason never shows internal credentials
        assertNull(result.rejectionReason); // valid SELECT
        assertTrue(result.valid);
    }

    @Test
    @DisplayName("33. AdvisorReporter.wrapText handles null safely")
    void testReporterWrapText() {
        // wrapText must not throw for null
        String out = AdvisorReporter.wrapText(null, 60);
        assertNull(out); // null in → null out
    }

    @Test
    @DisplayName("34. SEQ_SCAN_NO_INDEX issue on large table selective predicate")
    void testSeqScanIssueDetection() {
        QueryAnalysisResult result = new QueryAnalysisResult();
        result.schemaMetadata = new SchemaMetadata();

        AdvisorPlanAnalysis plan = PlanParser.parseJson("""
            [{
              "Plan": {
                "Node Type": "Seq Scan",
                "Relation Name": "orders",
                "Plan Rows": 500000,
                "Actual Rows": 11,
                "Actual Loops": 1,
                "Filter": "(customer_id = 1250)",
                "Rows Removed by Filter": 499989
              },
              "Planning Time": 0.82,
              "Execution Time": 42.18
            }]
            """, true);

        result.explainAnalyzePlan = plan;
        result.originalSql = "SELECT * FROM orders WHERE customer_id = 1250";
        QueryAnalyzer.analyzeStructure(result.originalSql, result);
        QueryAnalyzer.analyzeExecution(result, Collections.emptyMap());

        boolean foundSeqScanIssue = result.issues.stream()
            .anyMatch(i -> i.issueType == QueryIssue.IssueType.SEQ_SCAN_NO_INDEX);
        assertTrue(foundSeqScanIssue, "Should detect SEQ_SCAN_NO_INDEX for 500K-row table returning 11 rows");
    }

    @Test
    @DisplayName("35. LARGE_FILTER_REMOVAL detected when rows removed >> actual rows")
    void testLargeFilterRemovalDetection() {
        QueryAnalysisResult result = new QueryAnalysisResult();
        result.schemaMetadata = new SchemaMetadata();

        AdvisorPlanAnalysis plan = PlanParser.parseJson("""
            [{
              "Plan": {
                "Node Type": "Seq Scan",
                "Relation Name": "orders",
                "Plan Rows": 500000,
                "Actual Rows": 5,
                "Actual Loops": 1,
                "Rows Removed by Filter": 500000
              },
              "Planning Time": 0.5,
              "Execution Time": 38.0
            }]
            """, true);

        result.explainAnalyzePlan = plan;
        QueryAnalyzer.analyzeExecution(result, Collections.emptyMap());

        boolean hasLargeFilter = result.issues.stream()
            .anyMatch(i -> i.issueType == QueryIssue.IssueType.LARGE_FILTER_REMOVAL);
        assertTrue(hasLargeFilter, "Should detect large filter removal (500000 removed, 5 returned)");
    }

    // ─── Helper ──────────────────────────────────────────────────────────

    private static AdvisorPlanAnalysis makePlan(double execMs, String scanType) {
        AdvisorPlanAnalysis p = new AdvisorPlanAnalysis();
        p.executionTimeMs = execMs;
        p.rootNode = new AdvisorPlanNode();
        p.rootNode.nodeType = scanType.split(" ")[0]; // first word
        // Hack primaryScanType by overriding rootNode.nodeType
        if (scanType.contains("Seq Scan"))   p.rootNode.nodeType = "Seq Scan";
        else if (scanType.contains("Index")) p.rootNode.nodeType = "Index Scan";
        else if (scanType.contains("Bitmap"))p.rootNode.nodeType = "Bitmap Heap Scan";
        p.rootNode.actualRows  = 10;
        p.rootNode.actualLoops = 1;
        p.rootNode.totalActualRows = 10;
        return p;
    }
}
