package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.model.AdvisorPlanAnalysis;
import com.epsilon.dba.advisor.model.AdvisorPlanNode;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.sql.*;
import java.util.logging.Logger;

/**
 * PlanParser — Steps 5 & 6 of the Query Advisor pipeline.
 *
 * <p>Executes EXPLAIN (FORMAT JSON) and EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON)
 * and parses the result into an {@link AdvisorPlanAnalysis} tree.</p>
 *
 * <p>Safety invariants:
 * <ul>
 *   <li>EXPLAIN without ANALYZE is always safe — PostgreSQL does not execute the query.</li>
 *   <li>EXPLAIN ANALYZE runs the query; only called for SELECT/WITH/read-only statements.</li>
 *   <li>Never called for INSERT, UPDATE, DELETE, DROP, or any modifying statement.</li>
 * </ul>
 * </p>
 */
public class PlanParser {

    private static final Logger log = Logger.getLogger(PlanParser.class.getName());
    private static final ObjectMapper MAPPER = new ObjectMapper();

    /**
     * Runs EXPLAIN (FORMAT JSON) on the given SQL — does NOT execute the query.
     *
     * @param conn Active JDBC connection
     * @param sql  The SQL to analyze (must already be validated as safe)
     * @return Parsed AdvisorPlanAnalysis (isAnalyze = false)
     */
    public static AdvisorPlanAnalysis runExplain(Connection conn, String sql) {
        String explainSql = "EXPLAIN (FORMAT JSON) " + sql;
        return executeAndParse(conn, explainSql, false);
    }

    /**
     * Runs EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) — EXECUTES the query.
     *
     * <p>MUST only be called for read-only (SELECT/WITH) statements that have
     * already passed QueryValidator.</p>
     *
     * @param conn Active JDBC connection
     * @param sql  The SQL to execute and analyze
     * @return Parsed AdvisorPlanAnalysis (isAnalyze = true)
     */
    public static AdvisorPlanAnalysis runExplainAnalyze(Connection conn, String sql) {
        String explainSql = "EXPLAIN (ANALYZE, BUFFERS, FORMAT JSON) " + sql;
        return executeAndParse(conn, explainSql, true);
    }

    // ─── Core execution and parsing ───────────────────────────────────────

    private static AdvisorPlanAnalysis executeAndParse(Connection conn, String explainSql, boolean isAnalyze) {
        StringBuilder rawJson = new StringBuilder();

        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(explainSql)) {
            while (rs.next()) {
                rawJson.append(rs.getString(1));
            }
        } catch (SQLException e) {
            log.warning("EXPLAIN failed: " + e.getMessage());
            AdvisorPlanAnalysis failed = AdvisorPlanAnalysis.empty();
            failed.rawJson = "EXPLAIN failed: " + e.getMessage();
            return failed;
        }

        return parseJson(rawJson.toString(), isAnalyze);
    }

    /**
     * Parses a raw EXPLAIN JSON string into AdvisorPlanAnalysis.
     * Public for unit testing.
     */
    public static AdvisorPlanAnalysis parseJson(String json, boolean isAnalyze) {
        AdvisorPlanAnalysis analysis = new AdvisorPlanAnalysis();
        analysis.rawJson   = json;
        analysis.isAnalyze = isAnalyze;

        if (json == null || json.isBlank() || json.startsWith("EXPLAIN failed")) {
            analysis.rootNode = new AdvisorPlanNode();
            return analysis;
        }

        try {
            JsonNode root = MAPPER.readTree(json);
            // EXPLAIN JSON returns an array with one element
            JsonNode entry = root.isArray() ? root.get(0) : root;
            if (entry == null) {
                analysis.rootNode = new AdvisorPlanNode();
                return analysis;
            }

            analysis.planningTimeMs  = entry.path("Planning Time").asDouble(0);
            analysis.executionTimeMs = entry.path("Execution Time").asDouble(0);

            JsonNode planNode = entry.path("Plan");
            analysis.rootNode = AdvisorPlanNode.fromJson(planNode);
            analysis.aggregateBuffers();

        } catch (Exception e) {
            log.warning("Plan JSON parse failed: " + e.getMessage());
            analysis.rootNode = new AdvisorPlanNode();
        }

        return analysis;
    }
}
