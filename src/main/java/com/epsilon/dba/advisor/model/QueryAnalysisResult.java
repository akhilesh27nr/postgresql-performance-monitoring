package com.epsilon.dba.advisor.model;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * QueryAnalysisResult — The complete result object assembled by the Query Advisor pipeline.
 *
 * <p>Passed through each pipeline stage, accumulated, and then consumed by
 * AdvisorReporter for display and file output.</p>
 */
public class QueryAnalysisResult {

    // ─── Classification & Confidence enums ───────────────────────────────

    public enum Classification {
        OPTIMIZED, NO_MATERIAL_CHANGE, REGRESSED, INCONCLUSIVE, FAILED, READ_ONLY_ANALYSIS
    }

    public enum Confidence {
        HIGH, MEDIUM, LOW, INCONCLUSIVE
    }

    // ─── Query metadata ───────────────────────────────────────────────────
    public String originalSql      = "";
    public String sqlType          = "";   // SELECT, WITH, etc.
    public boolean isValid         = false;
    public String validationMessage= "";

    // ─── Database context ─────────────────────────────────────────────────
    public String databaseName     = "";
    public String databaseSize     = "";
    public String postgresVersion  = "";
    public String sourceType       = "";
    public String safetyMode       = "";

    // ─── Schema and statistics ────────────────────────────────────────────
    public SchemaMetadata schemaMetadata;
    public boolean pgStatStatementsAvailable = false;
    public String pgStatStatementsMatch;   // Raw stat if matched, null otherwise

    // ─── Execution plans ──────────────────────────────────────────────────
    public AdvisorPlanAnalysis explainPlan;
    public AdvisorPlanAnalysis explainAnalyzePlan;

    // ─── Analysis results ─────────────────────────────────────────────────
    public List<QueryIssue> issues                     = new ArrayList<>();
    public List<OptimizationRecommendation> recommendations = new ArrayList<>();

    // ─── Rewrite result ───────────────────────────────────────────────────
    public String rewrittenSql     = null;
    public String rewriteReason    = "No safe semantic-preserving rewrite could be established.";

    // ─── Final classification ─────────────────────────────────────────────
    public Classification classification = Classification.READ_ONLY_ANALYSIS;
    public Confidence     confidence     = Confidence.INCONCLUSIVE;
    public String         dbaConclusion  = "";

    // ─── Report output ────────────────────────────────────────────────────
    public String reportFilePath   = null;

    // ─── Timing ───────────────────────────────────────────────────────────
    public LocalDateTime timestamp = LocalDateTime.now();

    // ─── Query structure flags (populated by QueryAnalyzer) ──────────────
    public boolean hasSelectStar    = false;
    public boolean hasDistinct      = false;
    public boolean hasGroupBy       = false;
    public boolean hasOrderBy       = false;
    public boolean hasLimit         = false;
    public boolean hasOffset        = false;
    public long    offsetValue      = 0;
    public boolean hasJoin          = false;
    public boolean hasSubquery      = false;
    public boolean hasCte           = false;
    public boolean hasUnion         = false;
    public boolean hasFunctionOnCol = false;
    public boolean hasLikePattern   = false;
    public boolean hasOrCondition   = false;
    public boolean hasInSubquery    = false;

    // ─── Helpers ─────────────────────────────────────────────────────────

    public void addIssue(QueryIssue issue) {
        issues.add(issue);
    }

    public void addRecommendation(OptimizationRecommendation rec) {
        recommendations.add(rec);
    }

    public boolean hasHighSeverityIssue() {
        return issues.stream().anyMatch(i -> i.severity == QueryIssue.Severity.HIGH);
    }

    public boolean hasMediumSeverityIssue() {
        return issues.stream().anyMatch(i -> i.severity == QueryIssue.Severity.MEDIUM);
    }
}
