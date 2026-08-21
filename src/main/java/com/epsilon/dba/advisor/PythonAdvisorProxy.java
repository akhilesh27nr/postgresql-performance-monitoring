package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.model.QueryAnalysisResult;
import com.epsilon.dba.advisor.model.QueryIssue;
import com.epsilon.dba.advisor.model.OptimizationRecommendation;
import com.epsilon.dba.advisor.model.SchemaMetadata;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.ArrayNode;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;

/**
 * Acts as the boundary between the Java Core and the Python Analytical Engine.
 * Serializes the context (Query, Schema, Plan) to JSON, invokes the Python subprocess,
 * and deserializes the analytical results back into the Java model.
 */
public class PythonAdvisorProxy {

    private static final Logger log = Logger.getLogger(PythonAdvisorProxy.class.getName());
    private static final ObjectMapper mapper = new ObjectMapper();

    public static void runPythonAnalysis(QueryAnalysisResult result) {
        try {
            // 1. Build the JSON Payload
            ObjectNode payload = mapper.createObjectNode();
            payload.put("query", result.originalSql);
            payload.put("safetyMode", result.safetyMode);
            
            // Add EXPLAIN JSON safely
            if (result.explainPlan != null && result.explainPlan.rawJson != null && result.explainPlan.rawJson.trim().startsWith("[")) {
                try {
                    payload.set("planJson", mapper.readTree(result.explainPlan.rawJson));
                } catch (Exception e) {
                    log.warning("Could not parse explainPlan JSON");
                }
            } else if (result.explainAnalyzePlan != null && result.explainAnalyzePlan.rawJson != null && result.explainAnalyzePlan.rawJson.trim().startsWith("[")) {
                try {
                    payload.set("planJson", mapper.readTree(result.explainAnalyzePlan.rawJson));
                } catch (Exception e) {
                    log.warning("Could not parse explainAnalyzePlan JSON");
                }
            }
            
            // Add Schema
            if (result.schemaMetadata != null) {
                ObjectNode schemaNode = mapper.createObjectNode();
                ObjectNode tablesNode = mapper.createObjectNode();
                for (String tableName : result.schemaMetadata.tables.keySet()) {
                    SchemaMetadata.TableInfo tInfo = result.schemaMetadata.tables.get(tableName);
                    ObjectNode tNode = mapper.createObjectNode();
                    tNode.put("estimatedRows", tInfo.estimatedRows);
                    // Add columns and indexes if needed by Python
                    tablesNode.set(tableName, tNode);
                }
                schemaNode.set("tables", tablesNode);
                payload.set("schema", schemaNode);
            }

            // 2. Write payload to temporary file
            Path tempInput = Files.createTempFile("advisor_input_", ".json");
            mapper.writeValue(tempInput.toFile(), payload);

            // 3. Invoke Python Subprocess
            String pythonExecutable = getPythonExecutable();
            String scriptPath = "python_engine/main.py"; // Relative to project root
            
            ProcessBuilder pb = new ProcessBuilder(pythonExecutable, scriptPath, tempInput.toString());
            pb.redirectError(ProcessBuilder.Redirect.INHERIT); // Let errors flow to console
            
            Process process = pb.start();
            
            // 4. Read output
            JsonNode outputNode = mapper.readTree(process.getInputStream());
            int exitCode = process.waitFor();
            
            Files.deleteIfExists(tempInput); // Cleanup

            if (exitCode != 0) {
                log.warning("Python engine exited with code: " + exitCode);
                return;
            }

            // 5. Merge results back into QueryAnalysisResult
            if (outputNode.has("issues")) {
                ArrayNode issuesNode = (ArrayNode) outputNode.get("issues");
                for (JsonNode iNode : issuesNode) {
                    QueryIssue.Severity severity = QueryIssue.Severity.valueOf(iNode.path("severity").asText("LOW"));
                    QueryIssue issue = new QueryIssue(
                        QueryIssue.IssueType.OTHER,
                        severity,
                        iNode.path("title").asText(),
                        iNode.path("description").asText(),
                        iNode.path("evidence").asText(""),
                        "", "", 0, 0
                    );
                    result.issues.add(issue);
                }
            }
            
            if (outputNode.has("recommendations")) {
                ArrayNode recsNode = (ArrayNode) outputNode.get("recommendations");
                for (JsonNode rNode : recsNode) {
                    OptimizationRecommendation rec = new OptimizationRecommendation(
                        OptimizationRecommendation.RecommendationType.OTHER,
                        rNode.path("title").asText(),
                        rNode.path("description").asText(),
                        rNode.path("sql").asText(""),
                        OptimizationRecommendation.ConfidenceLevel.MEDIUM
                    );
                    result.recommendations.add(rec);
                }
            }

            if (outputNode.has("rewrittenSql") && !outputNode.get("rewrittenSql").isNull()) {
                result.rewrittenSql = outputNode.get("rewrittenSql").asText();
                result.rewriteReason = outputNode.path("rewriteReason").asText();
            }

        } catch (Exception e) {
            log.warning("Failed to invoke Python Analytical Engine: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    private static String getPythonExecutable() {
        // Simple logic to find the venv python
        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("win")) {
            return "python_engine\\venv\\Scripts\\python.exe";
        }
        return "python_engine/venv/bin/python";
    }
}
