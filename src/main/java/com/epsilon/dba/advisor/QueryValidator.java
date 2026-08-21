package com.epsilon.dba.advisor;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * QueryValidator — Step 1 of the Query Advisor pipeline.
 *
 * <p>Validates the user's SQL before any database execution. Never connects to the
 * database itself; all checks are structural.</p>
 *
 * <p>Safety invariant: Only SELECT / WITH / read-only statements are allowed through.
 * Any destructive or modifying statement is immediately rejected.</p>
 */
public class QueryValidator {

    /** Result of validation. */
    public static class ValidationResult {
        public final boolean valid;
        public final String  sqlType;
        public final String  rejectionReason;

        ValidationResult(boolean valid, String sqlType, String rejectionReason) {
            this.valid           = valid;
            this.sqlType         = sqlType;
            this.rejectionReason = rejectionReason;
        }

        public static ValidationResult ok(String sqlType) {
            return new ValidationResult(true, sqlType, null);
        }

        public static ValidationResult rejected(String sqlType, String reason) {
            return new ValidationResult(false, sqlType, reason);
        }
    }

    // ─── Allowed SQL statement types ─────────────────────────────────────
    private static final Set<String> ALLOWED_TYPES = new HashSet<>(Arrays.asList(
        "SELECT", "WITH", "EXPLAIN", "SHOW", "TABLE"
    ));

    // ─── Rejected statement types ─────────────────────────────────────────
    private static final Set<String> DESTRUCTIVE_TYPES = new HashSet<>(Arrays.asList(
        "INSERT", "UPDATE", "DELETE", "DROP", "ALTER", "TRUNCATE",
        "CREATE", "GRANT", "REVOKE", "VACUUM", "COPY", "DO",
        "CALL", "EXECUTE", "PREPARE", "DEALLOCATE", "LOCK",
        "CLUSTER", "REINDEX", "REFRESH", "DISCARD", "SET", "RESET"
    ));

    // ─── Suspicious function patterns within SELECT ───────────────────────
    private static final Pattern UNSAFE_FUNCTION_PATTERN = Pattern.compile(
        "\\b(pg_read_file|pg_ls_dir|pg_stat_file|lo_import|lo_export|dblink|copy)\\s*\\(",
        Pattern.CASE_INSENSITIVE
    );

    /**
     * Validates the provided SQL string.
     *
     * @param sql The raw SQL input from the user.
     * @return A {@link ValidationResult} describing whether the SQL is safe to analyze.
     */
    public static ValidationResult validate(String sql) {
        if (sql == null || sql.isBlank()) {
            return ValidationResult.rejected("EMPTY", "Query is empty. Please enter a SQL statement.");
        }

        String trimmed = sql.trim();

        // Extract the first meaningful keyword
        String firstToken = extractFirstToken(trimmed);
        String sqlType = firstToken.toUpperCase();

        // Reject destructive statements immediately
        if (DESTRUCTIVE_TYPES.contains(sqlType)) {
            return ValidationResult.rejected(sqlType,
                "The Query Advisor does not execute " + sqlType + " statements.\n" +
                "Only read-only queries (SELECT, WITH, EXPLAIN, SHOW) are permitted in analysis mode.");
        }

        // Reject unknown statement types
        if (!ALLOWED_TYPES.contains(sqlType)) {
            return ValidationResult.rejected(sqlType,
                "Unrecognized SQL statement type: '" + sqlType + "'.\n" +
                "Only SELECT, WITH, EXPLAIN, SHOW, TABLE are permitted.");
        }

        // Reject multi-statement SQL (contains embedded destructive commands)
        // after a semicolon (split on ';', check subsequent tokens)
        String[] statements = trimmed.split(";");
        if (statements.length > 1) {
            for (int i = 1; i < statements.length; i++) {
                String nextToken = extractFirstToken(statements[i]);
                if (!nextToken.isBlank()) {
                    return ValidationResult.rejected(sqlType,
                        "Multi-statement SQL detected (semicolon separator found). " +
                        "Only a single query may be analyzed at a time.");
                }
            }
        }

        // Check for suspicious file-access or superuser functions
        if (UNSAFE_FUNCTION_PATTERN.matcher(trimmed).find()) {
            return ValidationResult.rejected(sqlType,
                "Query contains a potentially unsafe function call (e.g., pg_read_file, dblink). " +
                "This query cannot be analyzed in read-only mode.");
        }

        return ValidationResult.ok(sqlType);
    }

    /** Extracts the first non-whitespace, non-comment SQL token. */
    static String extractFirstToken(String sql) {
        if (sql == null) return "";
        // Strip leading block comments /* ... */
        String s = sql.replaceAll("/\\*.*?\\*/", " ").trim();
        // Strip leading line comments -- ...
        s = s.replaceAll("--[^\n]*", " ").trim();
        if (s.isEmpty()) return "";
        // Take the first word
        int end = 0;
        while (end < s.length() && (Character.isLetterOrDigit(s.charAt(end)) || s.charAt(end) == '_')) {
            end++;
        }
        return s.substring(0, end);
    }
}
