package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.StatisticsCollector.StatStatementsEntry;
import com.epsilon.dba.advisor.StatisticsCollector.TableStats;
import com.epsilon.dba.advisor.model.*;
import com.epsilon.dba.advisor.model.OptimizationRecommendation.RecommendationType;
import com.epsilon.dba.cli.Ansi;
import com.epsilon.dba.cli.Printer;
import com.epsilon.dba.config.DatabaseCapabilities;
import com.epsilon.dba.config.DatabaseContext;
import com.epsilon.dba.config.DatabaseSafetyMode;
import com.epsilon.dba.config.DatabaseSourceType;
import com.epsilon.dba.util.DbConnection;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;
import java.util.logging.Logger;

/**
 * QueryAdvisor — Orchestrator and entry point for the PostgreSQL Query Advisor.
 *
 * <p>Manages the interactive multi-line SQL input loop and coordinates the
 * full analysis pipeline:
 * <ol>
 *   <li>QueryValidator — SQL validation and type detection</li>
 *   <li>SchemaInspector — schema and index metadata</li>
 *   <li>StatisticsCollector — pg_stat_* statistics</li>
 *   <li>PlanParser — EXPLAIN and EXPLAIN ANALYZE</li>
 *   <li>QueryAnalyzer — structure and execution analysis</li>
 *   <li>IndexAdvisor — index recommendations</li>
 *   <li>QueryRewriter — safe SQL rewrites</li>
 *   <li>AdvisorVerifier — verification and classification</li>
 *   <li>AdvisorReporter — CLI output and file report</li>
 * </ol>
 * </p>
 *
 * <p>Called from DbaToolkit via {@code QueryAdvisor.run(scanner)}.</p>
 */
public class QueryAdvisor {

    private static final Logger log = Logger.getLogger(QueryAdvisor.class.getName());

    private final List<QueryHistoryEntry> history = new ArrayList<>();

    /**
     * Entry point called from DbaToolkit.
     * Manages the interactive advisor session.
     */
    public static void run(Scanner sc) {
        new QueryAdvisor().runInteractive(sc);
    }

    private void runInteractive(Scanner sc) {
        DatabaseContext ctx = DatabaseContext.getActiveContext();

        // Print advisor header
        printAdvisorHeader(ctx);

        boolean running = true;
        while (running) {
            StringBuilder sqlBuffer = new StringBuilder();
            printPrompt(ctx);

            // Multi-line input loop
            while (true) {
                String line = sc.nextLine();

                switch (line.trim().toLowerCase()) {
                    case ":exit" -> {
                        Printer.blank();
                        Printer.info("Returning to main menu.");
                        return;
                    }
                    case ":help" -> {
                        printHelp();
                        sqlBuffer.setLength(0);
                        printPrompt(ctx);
                        continue;
                    }
                    case ":clear" -> {
                        sqlBuffer.setLength(0);
                        Printer.info("Buffer cleared.");
                        System.out.print("SQL> ");
                        continue;
                    }
                    case ":history" -> {
                        printHistory();
                        printPrompt(ctx);
                        continue;
                    }
                    case ":analyze" -> {
                        // End of input — proceed with analysis
                        break;
                    }
                    default -> {
                        sqlBuffer.append(line).append("\n");
                        System.out.print("  -> ");
                        continue;
                    }
                }
                break; // :analyze received
            }

            String sql = sqlBuffer.toString().trim();
            if (sql.isEmpty()) {
                Printer.warn("No SQL entered. Type :help for commands.");
                continue;
            }

            // Run the analysis pipeline
            QueryAnalysisResult result = analyze(sql, ctx);
            if (result != null) {
                history.add(new QueryHistoryEntry(result));
                AdvisorReporter.report(result);
            }

            // Prompt to continue
            Printer.blank();
            System.out.print("  Analyze another query? (Y to continue, any other key to exit): ");
            String cont = sc.nextLine().trim();
            if (!cont.equalsIgnoreCase("Y")) {
                Printer.blank();
                Printer.info("Returning to main menu.");
                return;
            }

            printPrompt(ctx);
        }
    }

    // ─── Analysis pipeline ────────────────────────────────────────────────

    /**
     * Runs the complete analysis pipeline for a given SQL string.
     * Returns null if validation fails (error already printed).
     */
    QueryAnalysisResult analyze(String sql, DatabaseContext ctx) {
        // STEP 1: Validation
        QueryValidator.ValidationResult validation = QueryValidator.validate(sql);
        if (!validation.valid) {
            Printer.blank();
            Printer.fail("SQL REJECTED");
            System.out.println("  SQL Type  : " + validation.sqlType);
            System.out.println("  Reason    : " + validation.rejectionReason);
            Printer.blank();
            return null;
        }

        Printer.blank();
        Printer.running("Analyzing query...");
        System.out.println("  SQL Type   : " + Ansi.green(validation.sqlType));
        System.out.println("  Validation : " + Ansi.green("VALID"));
        Printer.blank();

        // Build result object
        QueryAnalysisResult result = new QueryAnalysisResult();
        result.originalSql  = sql;
        result.sqlType      = validation.sqlType;
        result.isValid      = true;

        // Populate context
        if (ctx != null) {
            result.databaseName   = ctx.getDatabaseName();
            result.databaseSize   = ctx.getDatabaseSize() != null ? ctx.getDatabaseSize() : "Unknown";
            result.postgresVersion= ctx.getPostgresVersion() != null ? ctx.getPostgresVersion() : "Unknown";
            result.sourceType     = ctx.getSourceType() != null ? ctx.getSourceType().name() : "UNKNOWN";
            result.safetyMode     = ctx.getSafetyMode() != null ? ctx.getSafetyMode().name() : "UNKNOWN";
        }

        // STEP 4: Structure analysis (no DB needed)
        System.out.print("  [1/6] Analyzing query structure...");
        QueryAnalyzer.analyzeStructure(sql, result);
        System.out.println(" done.");

        // Extract table names from SQL
        Set<String> tableNames = SchemaInspector.extractTableNames(sql);

        try (Connection conn = DbConnection.getConnection()) {

            // STEP 2: Schema inspection
            System.out.print("  [2/6] Inspecting schema metadata...");
            SchemaMetadata schema = SchemaInspector.inspect(conn, tableNames);
            result.schemaMetadata = schema;
            System.out.println(" done. (" + schema.tables.size() + " table(s))");

            // STEP 3: Statistics collection
            System.out.print("  [3/6] Collecting PostgreSQL statistics...");
            Map<String, TableStats> tableStats = StatisticsCollector.collectTableStats(conn, schema);
            System.out.println(" done.");

            // pg_stat_statements
            DatabaseCapabilities caps = ctx != null ? ctx.getCapabilities() : new DatabaseCapabilities();
            if (caps.isCanAccessPgStatStatements()) {
                StatStatementsEntry ssEntry = StatisticsCollector.findStatStatements(conn, sql);
                if (ssEntry != null) {
                    result.pgStatStatementsAvailable = true;
                    result.pgStatStatementsMatch = String.format(
                        "  Calls: %,d | Mean: %.2f ms | Total: %.2f ms | Rows: %,d",
                        ssEntry.calls, ssEntry.meanExecTimeMs, ssEntry.totalExecTimeMs, ssEntry.rows
                    );
                }
            }

            // STEP 5: EXPLAIN (no execution)
            System.out.print("  [4/6] Running EXPLAIN...");
            result.explainPlan = PlanParser.runExplain(conn, sql);
            System.out.println(" done.");

            // STEP 6: EXPLAIN ANALYZE (executes the query)
            if (caps.isCanExplainAnalyze()) {
                System.out.print("  [5/6] Running EXPLAIN ANALYZE...");
                result.explainAnalyzePlan = PlanParser.runExplainAnalyze(conn, sql);
                System.out.println(String.format(" done. (%.2f ms)", result.explainAnalyzePlan.executionTimeMs));
            } else {
                System.out.println("  [5/6] EXPLAIN ANALYZE: skipped (insufficient privileges).");
                result.explainAnalyzePlan = result.explainPlan;
            }

            // STEP 7+8: Execution analysis + issue detection
            System.out.print("  [6/6] Detecting performance issues...");
            QueryAnalyzer.analyzeExecution(result, tableStats);
            System.out.println(" done. (" + result.issues.size() + " issue(s))");

            // Python Engine Integration Test (Side-by-side execution)
            System.out.print("  [EXPERIMENTAL] Running Python Analytical Engine...");
            PythonAdvisorProxy.runPythonAnalysis(result);
            System.out.println(" done.");

            // STEP 9: Index recommendations
            IndexAdvisor.generateRecommendations(result, tableStats);

            // STEP 10: Query rewrite
            QueryRewriter.attemptRewrite(result);

            // STEP 11+12: Verification
            if (result.rewrittenSql != null) {
                Printer.running("Verifying rewritten query...");
                AdvisorVerifier.verifyRewrite(result, conn);
            }

            // Verify index recommendations on AUTO_GENERATED databases
            for (OptimizationRecommendation rec : result.recommendations) {
                if (rec.type == RecommendationType.CREATE_INDEX && !rec.verified) {
                    boolean autoGenerated = ctx != null
                        && ctx.getSourceType() == DatabaseSourceType.AUTO_GENERATED;
                    if (autoGenerated && caps.isCanCreateIndex()) {
                        Printer.running("Testing index recommendation: " + rec.title);
                        AdvisorVerifier.verifyIndexRecommendation(result, rec, conn, null);
                    } else {
                        rec.verificationNote =
                            "NOT EXECUTED — Database is in " + result.safetyMode + " mode. " +
                            "This recommendation was not tested to avoid modifying the database.";
                    }
                }
            }

            // Generate DBA conclusion
            result.dbaConclusion = buildConclusion(result);

            // Set final classification if no verification changed it
            if (result.classification == QueryAnalysisResult.Classification.READ_ONLY_ANALYSIS) {
                if (result.issues.isEmpty() && result.recommendations.isEmpty()) {
                    result.classification = QueryAnalysisResult.Classification.NO_MATERIAL_CHANGE;
                    result.confidence     = QueryAnalysisResult.Confidence.MEDIUM;
                } else if (result.hasHighSeverityIssue()) {
                    result.classification = QueryAnalysisResult.Classification.READ_ONLY_ANALYSIS;
                    result.confidence     = QueryAnalysisResult.Confidence.HIGH;
                }
            }

        } catch (SQLException e) {
            Printer.fail("Database error during analysis: " + e.getMessage());
            log.warning("Analysis failed: " + e.getMessage());
            result.classification = QueryAnalysisResult.Classification.FAILED;
        }

        return result;
    }

    // ─── DBA conclusion builder ───────────────────────────────────────────

    private static String buildConclusion(QueryAnalysisResult result) {
        if (result.issues.isEmpty() && result.recommendations.isEmpty()) {
            return "The query appears to be well-optimized for the current database and schema. " +
                   "PostgreSQL selected an efficient execution plan and no significant issues were detected. " +
                   "No optimization is recommended at this time.";
        }

        StringBuilder sb = new StringBuilder();

        if (result.hasHighSeverityIssue()) {
            sb.append("The query has ").append(result.issues.size()).append(" performance issue(s) detected, ")
              .append("including at least one HIGH severity concern. ");
        } else {
            sb.append(result.issues.size()).append(" potential improvement area(s) were identified. ");
        }

        long indexRecs = result.recommendations.stream()
            .filter(r -> r.type == RecommendationType.CREATE_INDEX
                      || r.type == RecommendationType.CREATE_FUNCTIONAL_INDEX).count();
        if (indexRecs > 0) {
            sb.append(indexRecs).append(" index recommendation(s) were generated based on " +
                "the execution plan and table statistics. ");
        }

        if (result.rewrittenSql != null) {
            sb.append("A query rewrite was generated. ");
        }

        // Verification outcome
        boolean verified = result.recommendations.stream().anyMatch(r -> r.verified);
        if (verified) {
            if (result.classification == QueryAnalysisResult.Classification.OPTIMIZED) {
                sb.append("Verification confirmed a material improvement in PostgreSQL execution time. " +
                    "The optimization is evidence-based and PostgreSQL-confirmed.");
            } else if (result.classification == QueryAnalysisResult.Classification.REGRESSED) {
                sb.append("WARNING: Verification showed regression. The proposed optimization " +
                    "made performance worse on this database. Do not apply without further investigation.");
            } else {
                sb.append("Verification was inconclusive. Investigate recommendations in context " +
                    "of your full workload before applying.");
            }
        } else {
            sb.append("Recommendations were not verified against this database. " +
                "Evaluate them using EXPLAIN ANALYZE before applying to production.");
        }

        return sb.toString();
    }

    // ─── CLI display helpers ─────────────────────────────────────────────

    private static void printAdvisorHeader(DatabaseContext ctx) {
        int w = 60;
        Printer.blank();
        Printer.boxTop(w);
        Printer.boxRowCentered(Ansi.bold("POSTGRESQL QUERY ADVISOR"), w);
        Printer.boxRowCentered(Ansi.dim("Evidence-Based Performance Analysis"), w);
        Printer.boxMid(w);
        if (ctx != null) {
            Printer.boxRow(Ansi.cyan("Active Database : ") + ctx.getDatabaseName(), w);
            String mode = ctx.getSafetyMode() == DatabaseSafetyMode.READ_ONLY
                        ? Ansi.yellow("READ-ONLY ANALYSIS")
                        : Ansi.green("MODIFICATION ALLOWED");
            Printer.boxRow(Ansi.cyan("Mode            : ") + mode, w);
            if (ctx.getDatabaseSize() != null) {
                Printer.boxRow(Ansi.cyan("Database Size   : ") + ctx.getDatabaseSize(), w);
            }
        }
        Printer.boxBot(w);
        Printer.blank();
    }

    private static void printPrompt(DatabaseContext ctx) {
        Printer.blank();
        System.out.println("  Enter SQL query. Finish with :analyze");
        System.out.println("  Commands: :help  :clear  :history  :analyze  :exit");
        Printer.blank();
        System.out.print("SQL> ");
    }

    private static void printHelp() {
        Printer.blank();
        Printer.sectionW("QUERY ADVISOR HELP", 56);
        System.out.println("  Enter a SQL query across multiple lines.");
        System.out.println("  When done, type :analyze on a new line to run.");
        System.out.println();
        System.out.println("  Commands:");
        System.out.println("    :analyze  — Run analysis on the buffered SQL");
        System.out.println("    :clear    — Clear the current input buffer");
        System.out.println("    :history  — Show session query history");
        System.out.println("    :help     — Show this help message");
        System.out.println("    :exit     — Return to the main menu");
        System.out.println();
        System.out.println("  Allowed SQL types: SELECT, WITH, EXPLAIN, SHOW");
        System.out.println("  Rejected:  INSERT, UPDATE, DELETE, DROP, ALTER, etc.");
        System.out.println();
        System.out.println("  Example:");
        System.out.println("    SQL> SELECT *");
        System.out.println("      -> FROM orders");
        System.out.println("      -> WHERE customer_id = 1250;");
        System.out.println("      -> :analyze");
        Printer.blank();
    }

    private void printHistory() {
        Printer.blank();
        if (history.isEmpty()) {
            Printer.info("No queries analyzed in this session yet.");
        } else {
            Printer.sectionW("SESSION HISTORY", 80);
            System.out.printf("  %-8s  %-30s  %-9s  %-22s  %s%n",
                "Time", "Query Preview", "Exec (ms)", "Classification", "Confidence");
            System.out.println("  " + "─".repeat(80));
            for (QueryHistoryEntry e : history) {
                System.out.println(e);
            }
        }
        Printer.blank();
    }
}
