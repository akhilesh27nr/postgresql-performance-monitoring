package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.StatisticsCollector.TableStats;
import com.epsilon.dba.advisor.model.*;
import com.epsilon.dba.advisor.model.OptimizationRecommendation.ConfidenceLevel;
import com.epsilon.dba.advisor.model.SchemaMetadata.IndexInfo;
import com.epsilon.dba.advisor.model.SchemaMetadata.TableInfo;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * IndexAdvisor — Step 9 of the Query Advisor pipeline.
 *
 * <p>Produces CREATE INDEX recommendations based on evidence from:
 * <ul>
 *   <li>Detected sequential scans on large tables (from QueryAnalyzer)</li>
 *   <li>Join columns lacking index coverage</li>
 *   <li>Function-on-column predicates (suggests functional indexes)</li>
 *   <li>Large OFFSET queries (suggests index-based keyset pagination)</li>
 * </ul>
 * </p>
 *
 * <p>Never recommends an index:
 * <ul>
 *   <li>If a suitable index already exists</li>
 *   <li>If estimated selectivity is low (query returns a large fraction of the table)</li>
 *   <li>Without traceable evidence from the plan or statistics</li>
 * </ul>
 * </p>
 */
public class IndexAdvisor {

    // Threshold: seq scan returning more than this fraction of the table → skip index rec
    private static final double MAX_SELECTIVITY_FOR_INDEX = 0.20;
    // Minimum table size to recommend an index
    private static final long MIN_TABLE_ROWS_FOR_INDEX = 1_000;

    // Patterns to extract WHERE predicate columns
    private static final Pattern WHERE_COL_PATTERN = Pattern.compile(
        "WHERE\\s+.*?([a-zA-Z_][a-zA-Z0-9_]*)\\s*(?:=|<|>|<=|>=|!=|<>|IN|BETWEEN|LIKE)",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );

    // Pattern for JOIN ON conditions: ON t1.col = t2.col
    private static final Pattern JOIN_ON_PATTERN = Pattern.compile(
        "ON\\s+(?:[a-zA-Z_][a-zA-Z0-9_.]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)\\s*=\\s*(?:[a-zA-Z_][a-zA-Z0-9_.]*)\\.([a-zA-Z_][a-zA-Z0-9_]*)",
        Pattern.CASE_INSENSITIVE
    );

    // Pattern for functional column usage: LOWER(col), DATE_TRUNC(..., col)
    private static final Pattern FUNC_COL_EXTRACT = Pattern.compile(
        "\\b(lower|upper|trim|date_trunc|extract|to_char|to_date|length)\\s*\\(\\s*'?[^,']*'?\\s*,?\\s*([a-zA-Z_][a-zA-Z0-9_]*)\\s*\\)",
        Pattern.CASE_INSENSITIVE
    );

    /**
     * Generates index recommendations for the query based on detected issues and schema.
     *
     * @param result     The accumulated QueryAnalysisResult (has issues + schema)
     * @param tableStats Live statistics per table
     */
    public static void generateRecommendations(QueryAnalysisResult result,
                                               Map<String, TableStats> tableStats) {
        SchemaMetadata schema = result.schemaMetadata;
        if (schema == null) return;

        String sql = result.originalSql;

        // ── 1. Seq scan on large table with no index on predicate column ──
        for (QueryIssue issue : result.issues) {
            if (issue.issueType != QueryIssue.IssueType.SEQ_SCAN_NO_INDEX) continue;

            String table = issue.affectedTable;
            TableInfo tableInfo = schema.getTable(table);
            if (tableInfo == null) continue;

            double estimatedRows = issue.estimatedRows;
            double actualRows    = issue.actualRows;

            // Skip if table is tiny
            if (estimatedRows < MIN_TABLE_ROWS_FOR_INDEX) continue;

            // Skip if selectivity is too low (returning too much of the table)
            double selectivity = estimatedRows > 0 ? actualRows / estimatedRows : 1.0;
            if (selectivity > MAX_SELECTIVITY_FOR_INDEX) continue;

            // Extract predicate columns for this table from WHERE clause
            List<String> predicateCols = extractPredicateColumns(sql, table, tableInfo);
            if (predicateCols.isEmpty()) continue;

            // Check if a suitable index already exists
            IndexInfo existingIndex = tableInfo.findIndexCoveringPrefix(predicateCols);
            if (existingIndex == null) {
                existingIndex = tableInfo.findIndexCoveringAll(predicateCols);
            }

            if (existingIndex != null) {
                // Index exists but isn't being used — different kind of finding
                // Don't recommend creating a duplicate
                continue;
            }

            // Build recommendation
            String cols    = String.join(", ", predicateCols);
            String idxName = "idx_" + table + "_" + String.join("_", predicateCols);
            // Truncate long names
            if (idxName.length() > 63) idxName = idxName.substring(0, 63);

            ConfidenceLevel confidence = determineIndexConfidence(estimatedRows, actualRows,
                                                                   result.explainAnalyzePlan != null);

            String rationale = "Table " + table + " has " + (long) estimatedRows + " estimated rows." +
                " The query performs a sequential scan and returns only " + (long) actualRows + " rows" +
                " (" + String.format("%.2f%%", selectivity * 100) + " of the table)." +
                " An index on (" + cols + ") would allow PostgreSQL to use an index scan instead.";

            result.addRecommendation(OptimizationRecommendation.createIndex(
                table, cols, idxName, rationale, confidence
            ));
        }

        // ── 2. Functional index for function-on-column predicates ──────────
        if (result.hasFunctionOnCol) {
            Matcher m = FUNC_COL_EXTRACT.matcher(sql);
            Set<String> alreadySuggested = new HashSet<>();
            while (m.find()) {
                String func   = m.group(1).toLowerCase();
                String col    = m.group(2).toLowerCase();
                String key    = func + "_" + col;
                if (alreadySuggested.contains(key)) continue;

                // Find which table this column belongs to
                for (Map.Entry<String, SchemaMetadata.TableInfo> entry : schema.tables.entrySet()) {
                    TableInfo t = entry.getValue();
                    boolean colExists = t.columns.stream()
                        .anyMatch(c -> c.name.equalsIgnoreCase(col));
                    if (!colExists) continue;

                    String table = entry.getKey();
                    String expr  = func + "(" + col + ")";
                    String idxName = "idx_" + table + "_" + func + "_" + col;

                    String rationale = "A function " + func.toUpperCase() + "() is applied to column " + col +
                        " in the WHERE clause of table " + table + ". A standard B-tree index on " + col +
                        " cannot be used. A functional index on " + expr + " would allow index usage.";

                    result.addRecommendation(OptimizationRecommendation.createFunctionalIndex(
                        table, expr, idxName, rationale
                    ));
                    alreadySuggested.add(key);
                    break;
                }
            }
        }

        // ── 3. Stale statistics recommendation ───────────────────────────
        for (QueryIssue issue : result.issues) {
            if (issue.issueType == QueryIssue.IssueType.STALE_STATISTICS ||
                issue.issueType == QueryIssue.IssueType.CARDINALITY_MISESTIMATION) {
                String table = issue.affectedTable;
                if (table != null && !table.isBlank()) {
                    boolean alreadySuggested = result.recommendations.stream()
                        .anyMatch(r -> r.type == OptimizationRecommendation.RecommendationType.RUN_ANALYZE
                                       && r.rationale.contains(table));
                    if (!alreadySuggested) {
                        result.addRecommendation(OptimizationRecommendation.runAnalyze(table));
                    }
                }
            }
        }

        // ── 4. Large OFFSET pagination ────────────────────────────────────
        for (QueryIssue issue : result.issues) {
            if (issue.issueType == QueryIssue.IssueType.LARGE_OFFSET) {
                result.addRecommendation(
                    OptimizationRecommendation.optimizePagination(result.offsetValue)
                );
            }
        }

        // ── 5. SELECT * informational note ────────────────────────────────
        for (QueryIssue issue : result.issues) {
            if (issue.issueType == QueryIssue.IssueType.SELECT_STAR && schema.tables.size() == 1) {
                String table = schema.tables.keySet().iterator().next();
                TableInfo t  = schema.getTable(table);
                if (t != null && t.columns.size() > 8) {
                    // Only surface if the table has many columns
                    result.addRecommendation(OptimizationRecommendation.addExplicitProjection(
                        "-- Suggestion: Replace SELECT * with explicit column list\n" +
                        "-- e.g.: SELECT " + buildColumnHint(t) + "\n--        FROM " + table + " ..."
                    ));
                }
            }
        }
    }

    // ─── Helpers ──────────────────────────────────────────────────────────

    private static List<String> extractPredicateColumns(String sql, String table, TableInfo tableInfo) {
        List<String> found = new ArrayList<>();
        Set<String> tableColNames = new HashSet<>();
        tableInfo.columns.forEach(c -> tableColNames.add(c.name.toLowerCase()));

        // Find tokens after WHERE / AND / OR that match known columns for this table
        Pattern whereTokens = Pattern.compile(
            "(?:WHERE|AND|OR)\\s+(?:[a-zA-Z_][a-zA-Z0-9_.]*\\.)?([a-zA-Z_][a-zA-Z0-9_]*)\\s*(?:=|<|>|<=|>=|!=|<>|BETWEEN|IN|IS)",
            Pattern.CASE_INSENSITIVE
        );
        Matcher m = whereTokens.matcher(sql);
        while (m.find()) {
            String col = m.group(1).toLowerCase();
            if (tableColNames.contains(col) && !found.contains(col)) {
                found.add(col);
            }
        }
        return found;
    }

    private static ConfidenceLevel determineIndexConfidence(double estimatedRows, double actualRows,
                                                             boolean hasAnalyze) {
        if (!hasAnalyze) return ConfidenceLevel.MEDIUM;
        if (estimatedRows > 100_000 && actualRows < 100) return ConfidenceLevel.HIGH;
        if (estimatedRows > 10_000) return ConfidenceLevel.MEDIUM;
        return ConfidenceLevel.LOW;
    }

    private static String buildColumnHint(TableInfo t) {
        // Return first 5 columns as a hint
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(5, t.columns.size());
        for (int i = 0; i < limit; i++) {
            if (i > 0) sb.append(", ");
            sb.append(t.columns.get(i).name);
        }
        if (t.columns.size() > 5) sb.append(", ...");
        return sb.toString();
    }
}
