package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.model.*;
import com.epsilon.dba.advisor.model.OptimizationRecommendation.Classification;
import com.epsilon.dba.advisor.model.OptimizationRecommendation.ConfidenceLevel;
import com.epsilon.dba.advisor.model.OptimizationRecommendation.RecommendationType;
import com.epsilon.dba.config.DatabaseContext;
import com.epsilon.dba.config.DatabaseSafetyMode;
import com.epsilon.dba.config.DatabaseSourceType;
import com.epsilon.dba.util.BenchmarkIndexManager;
import com.epsilon.dba.util.DbConnection;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Scanner;
import java.util.logging.Logger;

/**
 * AdvisorVerifier — Steps 11 & 12 of the Query Advisor pipeline.
 *
 * <p>Verifies query rewrites and optional index experiments by comparing
 * EXPLAIN ANALYZE results before and after the optimization.</p>
 *
 * <p>Classification thresholds mirror QueryBenchmark for consistency:
 * <ul>
 *   <li>OPTIMIZED: ≥ 20% improvement in PG execution time + plan or buffer evidence</li>
 *   <li>NO_MATERIAL_CHANGE: &lt; 20% change in either direction</li>
 *   <li>REGRESSED: &gt; 10% worsening</li>
 *   <li>INCONCLUSIVE: sub-millisecond, no plan change, or insufficient evidence</li>
 * </ul>
 * </p>
 *
 * <p>Index experiments:
 * <ul>
 *   <li>AUTO_GENERATED databases: creates temporary advisor indexes (prefix {@code idx_advisor_}),
 *       tests them, then always drops them in a finally block.</li>
 *   <li>EXISTING_POSTGRESQL / POSTGRES_DUMP in READ_ONLY mode: no index creation.
 *       Recommendations are presented as suggestions only.</li>
 * </ul>
 * </p>
 */
public class AdvisorVerifier {

    private static final Logger log = Logger.getLogger(AdvisorVerifier.class.getName());

    // Thresholds matching QueryBenchmark
    private static final double OPTIMIZED_THRESHOLD    = 20.0;  // % improvement
    private static final double REGRESSED_THRESHOLD    = 10.0;  // % worsening
    private static final double SUBMS_THRESHOLD        = 1.0;   // ms — too small to be reliable

    /**
     * Verifies the rewritten SQL (if any) against the database.
     * Populates classification and confidence on the matching recommendation.
     *
     * @param result    Full analysis result
     * @param conn      Active connection
     */
    public static void verifyRewrite(QueryAnalysisResult result, Connection conn) {
        if (result.rewrittenSql == null || result.rewrittenSql.isBlank()) return;

        // Run EXPLAIN ANALYZE on the rewritten query
        AdvisorPlanAnalysis afterPlan = PlanParser.runExplainAnalyze(conn, result.rewrittenSql);

        AdvisorPlanAnalysis beforePlan = result.explainAnalyzePlan;
        if (beforePlan == null) return;

        double beforeMs = beforePlan.executionTimeMs;
        double afterMs  = afterPlan.executionTimeMs;

        double impPct = beforeMs > 0 ? (beforeMs - afterMs) / beforeMs * 100.0 : 0;

        Classification cls  = classify(beforePlan, afterPlan, beforeMs, afterMs, impPct);
        ConfidenceLevel conf= confidence(beforePlan, afterPlan, beforeMs, afterMs, impPct, cls);

        // Find or create the REWRITE_QUERY recommendation entry
        OptimizationRecommendation rewriteRec = result.recommendations.stream()
            .filter(r -> r.type == RecommendationType.REWRITE_QUERY)
            .findFirst()
            .orElse(null);

        if (rewriteRec == null) {
            rewriteRec = new OptimizationRecommendation(
                RecommendationType.REWRITE_QUERY,
                "Query Rewrite",
                result.rewriteReason,
                result.rewrittenSql,
                conf
            );
            result.recommendations.add(0, rewriteRec);
        }

        rewriteRec.beforePlan       = beforePlan;
        rewriteRec.afterPlan        = afterPlan;
        rewriteRec.improvementPct   = impPct;
        rewriteRec.classification   = cls;
        rewriteRec.confidence       = conf;
        rewriteRec.verified         = true;
        rewriteRec.verificationNote = buildVerificationNote(beforeMs, afterMs, impPct, cls,
            beforePlan.primaryScanType(), afterPlan.primaryScanType());

        // Propagate overall classification
        applyClassification(result, cls, conf);
    }

    /**
     * Verifies a CREATE_INDEX recommendation by temporarily creating it (only on AUTO_GENERATED).
     * For external databases, marks the recommendation as NOT_VERIFIED with reason.
     */
    public static void verifyIndexRecommendation(QueryAnalysisResult result,
                                                  OptimizationRecommendation rec,
                                                  Connection conn, Scanner sc) {
        DatabaseContext ctx = DatabaseContext.getActiveContext();

        // Check safety mode for index modification
        boolean canModify = (ctx == null)
            || (ctx.getSourceType() == DatabaseSourceType.AUTO_GENERATED)
            || (ctx.getSafetyMode() == DatabaseSafetyMode.MODIFICATION_ALLOWED);

        if (!canModify) {
            rec.classification   = Classification.NOT_VERIFIED;
            rec.verificationNote = "NOT EXECUTED — Database is in READ_ONLY mode. " +
                                   "This is an external database. The index was not created. " +
                                   "Evaluate the recommendation manually.";
            return;
        }

        if (rec.suggestedSql == null || !rec.suggestedSql.trim().toUpperCase().startsWith("CREATE INDEX")) {
            rec.classification   = Classification.NOT_VERIFIED;
            rec.verificationNote = "NOT EXECUTED — No valid CREATE INDEX statement available.";
            return;
        }

        // Rename temp index with advisor prefix to distinguish from benchmark indexes
        String tempSql = rec.suggestedSql.replaceFirst(
            "(?i)CREATE INDEX\\s+idx_",
            "CREATE INDEX IF NOT EXISTS idx_advisor_"
        );
        String tempIndexName = extractIndexName(tempSql);

        // BEFORE measurement
        AdvisorPlanAnalysis beforePlan = result.explainAnalyzePlan;
        if (beforePlan == null) {
            rec.verificationNote = "NOT EXECUTED — EXPLAIN ANALYZE result unavailable.";
            return;
        }

        try (Statement st = conn.createStatement()) {
            // Clean any leftover advisor indexes
            BenchmarkIndexManager.cleanupBenchmarkIndexes(conn);

            // Create the temporary index
            log.info("Creating temporary advisor index for verification: " + tempIndexName);
            st.execute(tempSql);

            // Analyze the affected table (first table in schema)
            if (result.schemaMetadata != null && !result.schemaMetadata.tables.isEmpty()) {
                String table = result.schemaMetadata.tables.keySet().iterator().next();
                try { st.execute("ANALYZE " + table); } catch (SQLException ignored) {}
            }

            // AFTER measurement
            AdvisorPlanAnalysis afterPlan = PlanParser.runExplainAnalyze(conn, result.originalSql);

            double beforeMs = beforePlan.executionTimeMs;
            double afterMs  = afterPlan.executionTimeMs;
            double impPct   = beforeMs > 0 ? (beforeMs - afterMs) / beforeMs * 100.0 : 0;

            Classification cls  = classify(beforePlan, afterPlan, beforeMs, afterMs, impPct);
            ConfidenceLevel conf= confidence(beforePlan, afterPlan, beforeMs, afterMs, impPct, cls);

            rec.beforePlan       = beforePlan;
            rec.afterPlan        = afterPlan;
            rec.improvementPct   = impPct;
            rec.classification   = cls;
            rec.confidence       = conf;
            rec.verified         = true;
            rec.verificationNote = buildVerificationNote(beforeMs, afterMs, impPct, cls,
                beforePlan.primaryScanType(), afterPlan.primaryScanType());

            applyClassification(result, cls, conf);

        } catch (SQLException e) {
            log.warning("Index verification failed: " + e.getMessage());
            rec.classification   = Classification.NOT_VERIFIED;
            rec.verificationNote = "Verification failed: " + e.getMessage();
        } finally {
            // Always drop the temporary advisor index
            try (Statement st = conn.createStatement()) {
                if (tempIndexName != null && !tempIndexName.isBlank()) {
                    st.execute("DROP INDEX IF EXISTS " + tempIndexName);
                    log.info("Dropped temporary advisor index: " + tempIndexName);
                }
                // Belt-and-suspenders cleanup
                BenchmarkIndexManager.cleanupBenchmarkIndexes(conn);
            } catch (SQLException e) {
                log.warning("Failed to drop temporary advisor index: " + e.getMessage());
            }
        }
    }

    // ─── Classification logic ─────────────────────────────────────────────

    public static Classification classify(AdvisorPlanAnalysis before, AdvisorPlanAnalysis after,
                                   double beforeMs, double afterMs, double impPct) {
        // Inconclusive: both sub-millisecond with no plan change
        if (beforeMs < SUBMS_THRESHOLD && afterMs < SUBMS_THRESHOLD
            && before.primaryScanType().equals(after.primaryScanType())) {
            return Classification.INCONCLUSIVE;
        }
        // Inconclusive: no meaningful rows
        if (before.totalActualRows() == 0 && after.totalActualRows() == 0) {
            return Classification.INCONCLUSIVE;
        }
        // Regressed
        if (impPct < -REGRESSED_THRESHOLD) return Classification.REGRESSED;
        // Optimized: meaningful improvement OR plan changed for the better
        if (impPct >= OPTIMIZED_THRESHOLD
            || (!before.primaryScanType().equals(after.primaryScanType()) && impPct >= 0)) {
            return Classification.OPTIMIZED;
        }
        return Classification.NO_MATERIAL_CHANGE;
    }

    public static ConfidenceLevel confidence(AdvisorPlanAnalysis before, AdvisorPlanAnalysis after,
                                      double beforeMs, double afterMs, double impPct,
                                      Classification cls) {
        if (cls == Classification.INCONCLUSIVE) return ConfidenceLevel.INCONCLUSIVE;
        if (beforeMs < SUBMS_THRESHOLD) return ConfidenceLevel.LOW;

        boolean planChanged    = !before.primaryScanType().equals(after.primaryScanType());
        boolean bufferImproved = (after.totalSharedReadBlocks < before.totalSharedReadBlocks)
                                || (after.totalSharedHitBlocks > before.totalSharedHitBlocks
                                    && after.totalSharedReadBlocks <= before.totalSharedReadBlocks);

        if (Math.abs(impPct) > 50 && (planChanged || bufferImproved)) return ConfidenceLevel.HIGH;
        if (Math.abs(impPct) > 20) return ConfidenceLevel.MEDIUM;
        return ConfidenceLevel.LOW;
    }

    // ─── Overall result classification ────────────────────────────────────

    private static void applyClassification(QueryAnalysisResult result,
                                             Classification cls, ConfidenceLevel conf) {
        switch (cls) {
            case OPTIMIZED          -> result.classification = QueryAnalysisResult.Classification.OPTIMIZED;
            case NO_MATERIAL_CHANGE -> result.classification = QueryAnalysisResult.Classification.NO_MATERIAL_CHANGE;
            case REGRESSED          -> result.classification = QueryAnalysisResult.Classification.REGRESSED;
            case INCONCLUSIVE       -> result.classification = QueryAnalysisResult.Classification.INCONCLUSIVE;
            default -> {} // NOT_VERIFIED — leave as READ_ONLY_ANALYSIS if no better data
        }
        switch (conf) {
            case HIGH          -> result.confidence = QueryAnalysisResult.Confidence.HIGH;
            case MEDIUM        -> result.confidence = QueryAnalysisResult.Confidence.MEDIUM;
            case LOW           -> result.confidence = QueryAnalysisResult.Confidence.LOW;
            case INCONCLUSIVE  -> result.confidence = QueryAnalysisResult.Confidence.INCONCLUSIVE;
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────

    private static String buildVerificationNote(double beforeMs, double afterMs,
                                                 double impPct, Classification cls,
                                                 String beforeScan, String afterScan) {
        return String.format("Before: %.2f ms (%s) → After: %.2f ms (%s) | Improvement: %.1f%% | %s",
            beforeMs, beforeScan, afterMs, afterScan, impPct, cls.name().replace('_', ' '));
    }

    private static String extractIndexName(String createIndexSql) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
            "CREATE INDEX(?:\\s+IF NOT EXISTS)?\\s+(\\S+)", java.util.regex.Pattern.CASE_INSENSITIVE
        ).matcher(createIndexSql);
        return m.find() ? m.group(1) : null;
    }
}
