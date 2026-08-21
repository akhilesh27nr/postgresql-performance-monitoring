package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.StatisticsCollector.TableStats;
import com.epsilon.dba.advisor.model.*;

import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * QueryAnalyzer — Steps 4, 7, 8 of the Query Advisor pipeline.
 *
 * <p>Performs two types of analysis:
 * <ol>
 *   <li><b>Structure analysis</b>: Regex/token-based SQL parsing — no database
 *       needed. Detects SELECT *, DISTINCT, JOIN, GROUP BY, ORDER BY, OFFSET,
 *       subqueries, CTEs, UNION, function-on-column patterns.</li>
 *   <li><b>Execution analysis</b>: Interprets EXPLAIN ANALYZE output contextually.
 *       Uses table sizes and actual/estimated row counts from PostgreSQL to
 *       determine whether each finding is a genuine concern.</li>
 * </ol>
 * </p>
 *
 * <p>Contextual thresholds — not simplistic rules:
 * <ul>
 *   <li>Seq Scan is only flagged when the table is large AND rows returned are small.</li>
 *   <li>High buffer hits are NOT flagged as bad — they indicate warm cache.</li>
 *   <li>Index scans are NOT always recommended — for large-fraction returns, seq scan is faster.</li>
 * </ul>
 * </p>
 */
public class QueryAnalyzer {

    // ─── Structure detection patterns ────────────────────────────────────

    private static final Pattern SELECT_STAR     = Pattern.compile("SELECT\\s+\\*", Pattern.CASE_INSENSITIVE);
    private static final Pattern DISTINCT_PATTERN= Pattern.compile("\\bDISTINCT\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern GROUP_BY        = Pattern.compile("\\bGROUP\\s+BY\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern ORDER_BY        = Pattern.compile("\\bORDER\\s+BY\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIMIT_CLAUSE    = Pattern.compile("\\bLIMIT\\s+\\d+", Pattern.CASE_INSENSITIVE);
    private static final Pattern OFFSET_CLAUSE   = Pattern.compile("\\bOFFSET\\s+(\\d+)", Pattern.CASE_INSENSITIVE);
    private static final Pattern JOIN_CLAUSE     = Pattern.compile("\\bJOIN\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern SUBQUERY        = Pattern.compile("\\(\\s*SELECT\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern CTE_PATTERN     = Pattern.compile("^\\s*WITH\\s+", Pattern.CASE_INSENSITIVE);
    private static final Pattern UNION_PATTERN   = Pattern.compile("\\bUNION\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern IN_SUBQUERY     = Pattern.compile("\\bIN\\s*\\(\\s*SELECT\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern OR_CONDITION    = Pattern.compile("\\bOR\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LIKE_PATTERN    = Pattern.compile("\\bLIKE\\s+'%", Pattern.CASE_INSENSITIVE);
    // Detects function(column) patterns: lower(email), date_trunc(...), extract(...) etc.
    private static final Pattern FUNC_ON_COL     = Pattern.compile(
        "\\b(lower|upper|trim|ltrim|rtrim|date_trunc|extract|to_char|to_date|to_timestamp|" +
        "date_part|length|substr|substring|coalesce|nullif|cast)\\s*\\([^)]+\\)\\s*(?:=|<|>|!=|LIKE|IN)",
        Pattern.CASE_INSENSITIVE
    );

    // Threshold: if a table has more than this many estimated rows,
    // a sequential scan with very few rows returned is flagged
    private static final long SEQ_SCAN_TABLE_SIZE_THRESHOLD = 10_000;
    // If actualRows / estimatedRows < this ratio, consider it selective
    private static final double SELECTIVITY_FLAG_RATIO = 0.05;
    // If rowsRemovedByFilter > this multiple of actualRows, flag large filter removal
    private static final double FILTER_REMOVAL_MULTIPLE = 10.0;
    // Cardinality misestimation: if estimated/actual ratio > this, flag it
    private static final double CARDINALITY_RATIO_THRESHOLD = 10.0;
    // Large OFFSET threshold
    private static final long LARGE_OFFSET_THRESHOLD = 1000;

    // ─── Step 4: Structure analysis (no DB needed) ────────────────────────

    public static void analyzeStructure(String sql, QueryAnalysisResult result) {
        result.hasSelectStar    = SELECT_STAR.matcher(sql).find();
        result.hasDistinct      = DISTINCT_PATTERN.matcher(sql).find();
        result.hasGroupBy       = GROUP_BY.matcher(sql).find();
        result.hasOrderBy       = ORDER_BY.matcher(sql).find();
        result.hasLimit         = LIMIT_CLAUSE.matcher(sql).find();
        result.hasJoin          = JOIN_CLAUSE.matcher(sql).find();
        result.hasSubquery      = SUBQUERY.matcher(sql).find();
        result.hasCte           = CTE_PATTERN.matcher(sql).find();
        result.hasUnion         = UNION_PATTERN.matcher(sql).find();
        result.hasInSubquery    = IN_SUBQUERY.matcher(sql).find();
        result.hasOrCondition   = OR_CONDITION.matcher(sql).find();
        result.hasLikePattern   = LIKE_PATTERN.matcher(sql).find();
        result.hasFunctionOnCol = FUNC_ON_COL.matcher(sql).find();

        Matcher offsetMatcher = OFFSET_CLAUSE.matcher(sql);
        if (offsetMatcher.find()) {
            result.hasOffset  = true;
            result.offsetValue = Long.parseLong(offsetMatcher.group(1));
        }
    }

    // ─── Steps 7 & 8: Execution analysis + issue detection ───────────────

    public static void analyzeExecution(QueryAnalysisResult result,
                                         Map<String, TableStats> tableStats) {
        AdvisorPlanAnalysis plan = result.explainAnalyzePlan;
        if (plan == null || plan.rootNode == null) return;

        List<AdvisorPlanNode> allNodes = plan.allNodes();

        // ── Sequential scan checks ────────────────────────────────────────
        for (AdvisorPlanNode node : allNodes) {
            if (!node.isSeqScan() || node.relationName == null || node.relationName.isBlank()) continue;

            String table = node.relationName.toLowerCase();
            double estimatedRows = node.estimatedRows;
            double actualRows    = node.totalActualRows;

            // Use schema metadata for estimated rows if plan estimate is -1 / 0
            if (estimatedRows <= 0 && tableStats.containsKey(table)) {
                estimatedRows = tableStats.get(table).estimatedRows;
            }

            // Only flag if the table is meaningfully large
            if (estimatedRows >= SEQ_SCAN_TABLE_SIZE_THRESHOLD) {
                // Only flag if the query is selective (returns a small fraction)
                double ratio = (estimatedRows > 0) ? (actualRows / estimatedRows) : 1.0;
                if (ratio < SELECTIVITY_FLAG_RATIO) {
                    result.addIssue(QueryIssue.seqScanNoIndex(
                        table, estimatedRows, actualRows,
                        "Seq Scan on " + table + " | Estimated rows: " + (long) estimatedRows +
                        " | Actual rows returned: " + (long) actualRows
                    ));
                }
            }

            // ── Large filter removal ──────────────────────────────────────
            if (node.rowsRemovedByFilter > 0 && actualRows >= 0) {
                double multiple = actualRows > 0
                    ? (double) node.rowsRemovedByFilter / actualRows
                    : node.rowsRemovedByFilter;
                if (multiple >= FILTER_REMOVAL_MULTIPLE) {
                    result.addIssue(QueryIssue.largeFilterRemoval(
                        table, node.rowsRemovedByFilter, actualRows
                    ));
                }
            }

            // ── Stale statistics ──────────────────────────────────────────
            if (tableStats.containsKey(table) && tableStats.get(table).stalePossible) {
                // Only flag stale stats if there's also a cardinality issue
                double planEstimate = node.estimatedRows;
                if (planEstimate > 0 && actualRows > 0) {
                    double cardRatio = Math.max(planEstimate, actualRows) / Math.min(planEstimate, actualRows);
                    if (cardRatio >= CARDINALITY_RATIO_THRESHOLD) {
                        result.addIssue(QueryIssue.staleStatistics(
                            table, tableStats.get(table).lastAnalyze
                        ));
                    }
                }
            }
        }

        // ── Cardinality misestimation (any node, not just seq scans) ─────
        for (AdvisorPlanNode node : allNodes) {
            if (node.relationName == null || node.relationName.isBlank()) continue;
            String table = node.relationName.toLowerCase();
            double est = node.estimatedRows;
            double act = node.totalActualRows;
            if (est > 0 && act > 0) {
                double ratio = Math.max(est, act) / Math.min(est, act);
                if (ratio >= CARDINALITY_RATIO_THRESHOLD && Math.max(est, act) >= 100) {
                    // Avoid duplicate with stale stats
                    boolean alreadyReported = result.issues.stream()
                        .anyMatch(i -> i.issueType == QueryIssue.IssueType.CARDINALITY_MISESTIMATION
                                       && table.equals(i.affectedTable));
                    if (!alreadyReported) {
                        result.addIssue(QueryIssue.cardinalityMisestimation(table, est, act));
                    }
                }
            }
        }

        // ── External sort spill ───────────────────────────────────────────
        for (AdvisorPlanNode node : plan.sortNodes()) {
            if (node.hasExternalSort()) {
                result.addIssue(QueryIssue.externalSortSpill(
                    node.relationName, node.sortSpaceUsedKb
                ));
            }
        }

        // ── Poor join strategy (Nested Loop on large outer side) ─────────
        for (AdvisorPlanNode node : allNodes) {
            if ("Nested Loop".equals(node.nodeType) && node.estimatedRows > 50_000) {
                boolean alreadyReported = result.issues.stream()
                    .anyMatch(i -> i.issueType == QueryIssue.IssueType.POOR_JOIN_STRATEGY);
                if (!alreadyReported) {
                    result.addIssue(QueryIssue.poorJoinStrategy(node.nodeType, node.estimatedRows));
                }
            }
        }

        // ── Structure-based issues (large OFFSET, SELECT *, function on col) ──
        if (result.hasOffset && result.offsetValue >= LARGE_OFFSET_THRESHOLD) {
            result.addIssue(QueryIssue.largeOffset(result.offsetValue));
        }

        if (result.hasSelectStar) {
            int tableCount = result.schemaMetadata != null ? result.schemaMetadata.tables.size() : 1;
            result.addIssue(QueryIssue.selectStar(tableCount));
        }

        if (result.hasFunctionOnCol) {
            // Generic flag; IndexAdvisor will produce specific index suggestion
            result.addIssue(new QueryIssue(
                QueryIssue.IssueType.FUNCTION_ON_INDEXED_COLUMN,
                QueryIssue.Severity.MEDIUM,
                "Function Applied to Column in Predicate",
                "A function is applied to a column in the WHERE clause. This may prevent standard B-tree indexes from being used.",
                "Function-on-column pattern detected in SQL structure",
                "", "", 0, 0
            ));
        }
    }
}
