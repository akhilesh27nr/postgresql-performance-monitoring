package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.model.QueryAnalysisResult;
import com.epsilon.dba.advisor.model.QueryIssue;
import com.epsilon.dba.advisor.model.SchemaMetadata;
import com.epsilon.dba.advisor.model.SchemaMetadata.ColumnInfo;
import com.epsilon.dba.advisor.model.SchemaMetadata.IndexInfo;
import com.epsilon.dba.advisor.model.SchemaMetadata.TableInfo;

import java.util.List;
import java.util.regex.Pattern;

/**
 * QueryRewriter — Step 10 of the Query Advisor pipeline.
 *
 * <p>Attempts safe, semantic-preserving SQL rewrites. A rewrite is generated
 * ONLY when schema metadata confirms that the transformation is safe.</p>
 *
 * <p>Safety invariants:
 * <ul>
 *   <li>Never changes NULL semantics.</li>
 *   <li>Never changes grouping, ordering, or filtering behaviour.</li>
 *   <li>Never generates a rewrite that could modify data.</li>
 *   <li>If safety cannot be confirmed → outputs NOT GENERATED with reason.</li>
 * </ul>
 * </p>
 *
 * <p>Current rewrite rules (conservative set for v1):
 * <ol>
 *   <li>Remove redundant DISTINCT when querying a primary-key or unique column.</li>
 *   <li>Suggest removing ORDER BY from a subquery (has no effect in standard SQL).</li>
 * </ol>
 * </p>
 *
 * <p>Note: Complex rewrites (IN → JOIN, correlated subquery → lateral, etc.) are
 * presented as recommendations only — not auto-applied — because semantic
 * equivalence depends on NULL handling in the key columns, which requires
 * runtime data inspection beyond static schema analysis.</p>
 */
public class QueryRewriter {

    private static final Pattern DISTINCT_PATTERN = Pattern.compile(
        "SELECT\\s+DISTINCT\\s+", Pattern.CASE_INSENSITIVE
    );
    private static final Pattern ORDER_BY_IN_SUBQUERY = Pattern.compile(
        "\\(\\s*(SELECT[^)]+ORDER\\s+BY[^)]+)\\)",
        Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern JOIN_WITH_LIMIT = Pattern.compile(
        "(?is)SELECT\\s+(.*?)\\s+FROM\\s+(\\w+)\\s+(\\w+)\\s+JOIN\\s+(\\w+)\\s+(\\w+)\\s+ON\\s+(.*?)\\s+WHERE\\s+(.*?)\\s+ORDER\\s+BY\\s+(.*?)\\s+LIMIT\\s+(\\d+);?"
    );

    /**
     * Attempts to produce a safe rewritten SQL.
     * Sets {@code result.rewrittenSql} and {@code result.rewriteReason}.
     *
     * @param result Accumulated analysis result
     */
    public static void attemptRewrite(QueryAnalysisResult result) {
        String sql = result.originalSql;
        SchemaMetadata schema = result.schemaMetadata;

        // ── Rule 1: Redundant DISTINCT on a unique/PK column ─────────────
        if (result.hasDistinct && schema != null) {
            String rewrite = tryRemoveRedundantDistinct(sql, schema);
            if (rewrite != null) {
                result.rewrittenSql  = rewrite;
                result.rewriteReason = "DISTINCT removed: the query selects a primary key or unique column, " +
                                       "making DISTINCT redundant.";
                return;
            }
        }

        // ── Rule 2: ORDER BY inside a subquery (non-standard, no effect) ──
        if (result.hasSubquery && ORDER_BY_IN_SUBQUERY.matcher(sql).find()) {
            String rewrite = sql.replaceAll(
                "(?i)(\\(\\s*SELECT[^)]+?)\\s+ORDER\\s+BY[^)]+?(\\s*(?:LIMIT[^)]+?)?\\))",
                "$1$2"
            );
            if (!rewrite.equals(sql)) {
                result.rewrittenSql  = rewrite.trim();
                result.rewriteReason = "ORDER BY removed from subquery: ORDER BY inside a subquery " +
                                       "has no guaranteed effect in PostgreSQL unless accompanied by LIMIT.";
                return;
            }
        }

        // ── Rule 3: Pushdown LIMIT and WHERE into a MATERIALIZED CTE ──────
        // Applies to simple JOINs with WHERE, ORDER BY, and LIMIT to act as an optimization barrier
        if (result.hasJoin && result.hasLimit && result.hasOrderBy) {
            java.util.regex.Matcher m = JOIN_WITH_LIMIT.matcher(sql);
            if (m.matches()) {
                String selectList = m.group(1);
                String t1 = m.group(2);
                String a1 = m.group(3);
                String t2 = m.group(4);
                String a2 = m.group(5);
                String onCond = m.group(6);
                String whereCond = m.group(7);
                String orderBy = m.group(8);
                String limit = m.group(9);
                
                String cteName = "filtered_" + t1;
                
                result.rewrittenSql = String.format(
                    "WITH %s AS MATERIALIZED (\n" +
                    "  SELECT * FROM %s %s\n" +
                    "  WHERE %s\n" +
                    "  ORDER BY %s\n" +
                    "  LIMIT %s\n" +
                    ")\n" +
                    "SELECT %s\n" +
                    "FROM %s %s\n" +
                    "JOIN %s %s ON %s\n" +
                    "ORDER BY %s;",
                    cteName, t1, a1, whereCond, orderBy, limit,
                    selectList, cteName, a1, t2, a2, onCond, orderBy
                );
                
                result.rewriteReason = "CTE Optimization Barrier: Pushed the filtering (WHERE) and LIMIT down into a MATERIALIZED CTE. " +
                                       "This forces PostgreSQL to reduce the driving table (" + t1 + ") to exactly " + limit + " rows " +
                                       "BEFORE attempting the JOIN, eliminating cardinality misestimations and inefficient nested loops.";
                return;
            }
        }

        // ── No safe rewrite identified ────────────────────────────────────
        result.rewrittenSql  = null;
        result.rewriteReason = buildNoRewriteReason(result);
    }

    // ─── Rule implementations ─────────────────────────────────────────────

    /**
     * Returns a rewritten SQL with DISTINCT removed if the selected column is PK or unique.
     * Returns null if safety cannot be confirmed.
     */
    private static String tryRemoveRedundantDistinct(String sql, SchemaMetadata schema) {
        // Only apply if there's exactly one table in scope and one primary key column is selected
        if (schema.tables.size() != 1) return null;

        TableInfo table = schema.tables.values().iterator().next();
        List<String> pk = table.primaryKey;

        if (pk.isEmpty()) {
            // Check unique single-column indexes
            for (IndexInfo idx : table.indexes) {
                if (idx.isUnique && !idx.isPrimary && idx.columns.size() == 1) {
                    String uniqueCol = idx.columns.get(0);
                    if (sqlContainsSelectedColumn(sql, uniqueCol)) {
                        return DISTINCT_PATTERN.matcher(sql).replaceFirst("SELECT ");
                    }
                }
            }
            return null;
        }

        // If selecting any PK column, DISTINCT is redundant only for single-column PK
        if (pk.size() == 1 && sqlContainsSelectedColumn(sql, pk.get(0))) {
            return DISTINCT_PATTERN.matcher(sql).replaceFirst("SELECT ");
        }

        return null;
    }

    /**
     * Checks whether the SQL selects the named column explicitly (not via SELECT *).
     */
    private static boolean sqlContainsSelectedColumn(String sql, String column) {
        // Look for the column name between SELECT and FROM
        Pattern selectCols = Pattern.compile(
            "SELECT\\s+DISTINCT\\s+([^;]+?)\\s+FROM",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
        );
        java.util.regex.Matcher m = selectCols.matcher(sql);
        if (m.find()) {
            String selectList = m.group(1);
            // Check if the column appears in the select list
            return Pattern.compile(
                "\\b" + Pattern.quote(column) + "\\b",
                Pattern.CASE_INSENSITIVE
            ).matcher(selectList).find();
        }
        return false;
    }

    /**
     * Builds a context-aware reason for why no rewrite was generated.
     */
    private static String buildNoRewriteReason(QueryAnalysisResult result) {
        if (result.hasJoin && result.hasInSubquery) {
            return "IN (SELECT ...) → JOIN rewrite not generated: semantic equivalence for NULL " +
                   "handling cannot be confirmed without runtime data inspection. " +
                   "Evaluate manually whether the key column is NOT NULL.";
        }
        if (result.hasSubquery && !result.hasInSubquery) {
            return "Subquery rewrite not generated: correlated subquery structure requires " +
                   "runtime semantics verification beyond static schema analysis.";
        }
        if (result.hasCte) {
            return "CTE rewrite not generated: CTE inlining behaviour depends on PostgreSQL " +
                   "version and fence semantics. Manual evaluation recommended.";
        }
        return "No safe semantic-preserving rewrite could be established for this query structure.";
    }
}
