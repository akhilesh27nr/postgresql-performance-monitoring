package com.epsilon.dba.advisor.model;

/**
 * OptimizationRecommendation — One concrete recommendation produced by the advisor.
 *
 * <p>Each recommendation is traceable to evidence from the execution plan,
 * schema metadata, or statistics. Verified recommendations include before/after
 * AdvisorPlanAnalysis data.</p>
 */
public class OptimizationRecommendation {

    public enum RecommendationType {
        CREATE_INDEX,
        CREATE_FUNCTIONAL_INDEX,
        CREATE_PARTIAL_INDEX,
        REWRITE_QUERY,
        RUN_ANALYZE,
        REMOVE_REDUNDANT_DISTINCT,
        OPTIMIZE_PAGINATION,
        ADD_EXPLICIT_PROJECTION,
        INCREASE_WORK_MEM,
        OTHER
    }

    public enum ConfidenceLevel {
        HIGH, MEDIUM, LOW, INCONCLUSIVE
    }

    public enum Classification {
        OPTIMIZED, NO_MATERIAL_CHANGE, REGRESSED, INCONCLUSIVE, NOT_VERIFIED
    }

    public final RecommendationType type;
    public final String title;
    public final String rationale;       // Traceable explanation
    public final String suggestedSql;    // DDL or rewritten SQL (may be null)
    public ConfidenceLevel confidence;
    public boolean verified = false;

    // Populated only when verified against the database
    public AdvisorPlanAnalysis beforePlan;
    public AdvisorPlanAnalysis afterPlan;
    public double improvementPct = 0;
    public Classification classification = Classification.NOT_VERIFIED;
    public String verificationNote;      // Short outcome note

    public OptimizationRecommendation(RecommendationType type, String title,
                                      String rationale, String suggestedSql,
                                      ConfidenceLevel confidence) {
        this.type        = type;
        this.title       = title;
        this.rationale   = rationale;
        this.suggestedSql= suggestedSql;
        this.confidence  = confidence;
    }

    // ─── Convenience factory methods ─────────────────────────────────────

    public static OptimizationRecommendation createIndex(String table, String columns,
                                                         String indexName, String rationale,
                                                         ConfidenceLevel confidence) {
        String sql = "CREATE INDEX " + indexName + "\n    ON " + table + "(" + columns + ");";
        return new OptimizationRecommendation(
            RecommendationType.CREATE_INDEX,
            "Create Index on " + table + "(" + columns + ")",
            rationale, sql, confidence
        );
    }

    public static OptimizationRecommendation createFunctionalIndex(String table, String expression,
                                                                    String indexName, String rationale) {
        String sql = "CREATE INDEX " + indexName + "\n    ON " + table + "(" + expression + ");";
        return new OptimizationRecommendation(
            RecommendationType.CREATE_FUNCTIONAL_INDEX,
            "Create Functional Index on " + table,
            rationale, sql, ConfidenceLevel.MEDIUM
        );
    }

    public static OptimizationRecommendation runAnalyze(String table) {
        return new OptimizationRecommendation(
            RecommendationType.RUN_ANALYZE,
            "Update Statistics on " + table,
            "Statistics appear stale. Running ANALYZE will refresh the planner's row estimates.",
            "ANALYZE " + table + ";",
            ConfidenceLevel.MEDIUM
        );
    }

    public static OptimizationRecommendation optimizePagination(long offset) {
        String rationale = "OFFSET " + offset + " causes PostgreSQL to read and discard rows. " +
                           "Keyset pagination avoids this overhead entirely.";
        String suggestion = "-- Replace OFFSET pagination with keyset pagination:\n" +
                            "-- Instead of: SELECT ... ORDER BY id LIMIT n OFFSET " + offset + "\n" +
                            "-- Use:        SELECT ... WHERE id > :last_seen_id ORDER BY id LIMIT n";
        return new OptimizationRecommendation(
            RecommendationType.OPTIMIZE_PAGINATION,
            "Replace OFFSET Pagination with Keyset Pagination",
            rationale, suggestion, ConfidenceLevel.MEDIUM
        );
    }

    public static OptimizationRecommendation addExplicitProjection(String suggestedSelect) {
        return new OptimizationRecommendation(
            RecommendationType.ADD_EXPLICIT_PROJECTION,
            "Replace SELECT * with Explicit Column List",
            "Selecting only required columns reduces I/O, network transfer, and enables index-only scans where possible.",
            suggestedSelect, ConfidenceLevel.LOW
        );
    }
}
