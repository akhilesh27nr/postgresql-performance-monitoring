package com.epsilon.dba.advisor.model;

/**
 * QueryIssue — One detected performance problem in the query analysis.
 *
 * <p>Every issue must include traceable evidence sourced from the
 * PostgreSQL execution plan, statistics, or schema metadata.
 * No issue is generated without supporting data.</p>
 */
public class QueryIssue {

    public enum IssueType {
        SEQ_SCAN_NO_INDEX,
        LARGE_FILTER_REMOVAL,
        CARDINALITY_MISESTIMATION,
        STALE_STATISTICS,
        POOR_JOIN_STRATEGY,
        SORT_ON_LARGE_SET,
        EXTERNAL_SORT_SPILL,
        LARGE_OFFSET,
        SELECT_STAR,
        CORRELATED_SUBQUERY,
        FUNCTION_ON_INDEXED_COLUMN,
        TYPE_MISMATCH,
        MISSING_JOIN_INDEX,
        INEFFICIENT_DISTINCT,
        EXPENSIVE_AGGREGATE,
        OTHER
    }

    public enum Severity {
        HIGH,
        MEDIUM,
        LOW,
        INFO
    }

    public final IssueType  issueType;
    public final Severity   severity;
    public final String     title;
    public final String     description;
    public final String     evidence;        // Traceable quote from plan/stats
    public final String     affectedTable;
    public final String     affectedColumn;
    public final double     estimatedRows;
    public final double     actualRows;

    public QueryIssue(IssueType issueType, Severity severity, String title,
                      String description, String evidence,
                      String affectedTable, String affectedColumn,
                      double estimatedRows, double actualRows) {
        this.issueType     = issueType;
        this.severity      = severity;
        this.title         = title;
        this.description   = description;
        this.evidence      = evidence;
        this.affectedTable = affectedTable;
        this.affectedColumn= affectedColumn;
        this.estimatedRows = estimatedRows;
        this.actualRows    = actualRows;
    }

    // ─── Convenience constructors ────────────────────────────────────────

    public static QueryIssue seqScanNoIndex(String table, double estimatedRows, double actualRows, String evidence) {
        return new QueryIssue(
            IssueType.SEQ_SCAN_NO_INDEX, Severity.HIGH,
            "Sequential Scan on Large Table",
            "The query performs a sequential scan over " + table +
            " (" + (long) estimatedRows + " estimated rows) while returning only " +
            (long) actualRows + " rows. A suitable index may significantly improve performance.",
            evidence, table, "", estimatedRows, actualRows
        );
    }

    public static QueryIssue largeFilterRemoval(String table, long removedRows, double actualRows) {
        return new QueryIssue(
            IssueType.LARGE_FILTER_REMOVAL, Severity.HIGH,
            "Large Rows Removed by Filter",
            "PostgreSQL removed " + removedRows + " rows after reading them from " + table +
            " but before returning results. This indicates the filter predicate cannot use an index efficiently.",
            "Rows Removed by Filter: " + removedRows + " | Actual Rows: " + (long) actualRows,
            table, "", 0, actualRows
        );
    }

    public static QueryIssue cardinalityMisestimation(String table, double estimated, double actual) {
        double ratio = actual > 0 ? estimated / actual : estimated;
        return new QueryIssue(
            IssueType.CARDINALITY_MISESTIMATION, Severity.MEDIUM,
            "Cardinality Misestimation",
            "PostgreSQL estimated " + (long) estimated + " rows but actually returned " + (long) actual +
            " rows for table " + table + " (ratio: " + String.format("%.1f", ratio) + "×). " +
            "This can cause suboptimal join strategies and plan choices.",
            "Estimated: " + (long) estimated + " | Actual: " + (long) actual,
            table, "", estimated, actual
        );
    }

    public static QueryIssue staleStatistics(String table, String lastAnalyze) {
        return new QueryIssue(
            IssueType.STALE_STATISTICS, Severity.MEDIUM,
            "Potentially Stale Statistics",
            "Table " + table + " has not been analyzed recently (last analyze: " + lastAnalyze + "). " +
            "Stale statistics may cause poor query planning decisions.",
            "Last analyze: " + lastAnalyze,
            table, "", 0, 0
        );
    }

    public static QueryIssue largeOffset(long offset) {
        return new QueryIssue(
            IssueType.LARGE_OFFSET, Severity.MEDIUM,
            "Large OFFSET Pagination",
            "OFFSET " + offset + " forces PostgreSQL to fetch and discard " + offset + " rows before returning results. " +
            "This becomes increasingly expensive as offset grows.",
            "OFFSET value: " + offset,
            "", "", 0, 0
        );
    }

    public static QueryIssue externalSortSpill(String table, long spaceKb) {
        return new QueryIssue(
            IssueType.EXTERNAL_SORT_SPILL, Severity.HIGH,
            "External Sort Spill to Disk",
            "The sort operation spilled to disk using " + spaceKb + " KB. " +
            "Consider increasing work_mem or adding an index to avoid the sort.",
            "Sort Method: external merge | Sort Space Used: " + spaceKb + " kB",
            table, "", 0, 0
        );
    }

    public static QueryIssue selectStar(int tableCount) {
        return new QueryIssue(
            IssueType.SELECT_STAR, Severity.INFO,
            "SELECT * Used",
            "SELECT * retrieves all columns from " + tableCount + " table(s). " +
            "If only a subset of columns is needed, explicit column selection reduces I/O and network overhead.",
            "SELECT * detected in query",
            "", "", 0, 0
        );
    }

    public static QueryIssue functionOnIndexedColumn(String table, String column, String functionName) {
        return new QueryIssue(
            IssueType.FUNCTION_ON_INDEXED_COLUMN, Severity.MEDIUM,
            "Function Applied to Indexed Column",
            "The function " + functionName + "(" + column + ") in the WHERE clause prevents the standard index on " +
            table + "." + column + " from being used. Consider a functional index.",
            "Function: " + functionName + " on column: " + column,
            table, column, 0, 0
        );
    }

    public static QueryIssue poorJoinStrategy(String joinType, double outerRows) {
        return new QueryIssue(
            IssueType.POOR_JOIN_STRATEGY, Severity.MEDIUM,
            "Potentially Inefficient Join Strategy",
            "A " + joinType + " is being used with an estimated " + (long) outerRows +
            " outer rows. This may indicate missing join indexes or suboptimal join ordering.",
            "Join type: " + joinType + " | Outer rows: " + (long) outerRows,
            "", "", outerRows, 0
        );
    }
}
