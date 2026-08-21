package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.StatisticsCollector.StatStatementsEntry;
import com.epsilon.dba.advisor.model.*;
import com.epsilon.dba.advisor.model.OptimizationRecommendation.Classification;
import com.epsilon.dba.cli.Ansi;
import com.epsilon.dba.cli.Printer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * AdvisorReporter — Steps 15 & 23 of the Query Advisor pipeline.
 *
 * <p>Renders the professional CLI output and writes the file report.
 * Never outputs passwords or credentials.</p>
 */
public class AdvisorReporter {

    private static final int W = 64;
    private static final DateTimeFormatter FILE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final DateTimeFormatter DISPLAY_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static void report(QueryAnalysisResult result) {
        printCliOutput(result);
        String path = writeFileReport(result);
        result.reportFilePath = path;
        if (path != null) {
            Printer.blank();
            Printer.ok("Advisor report saved to: " + path);
        }
    }

    // ─── CLI output ───────────────────────────────────────────────────────

    private static void printCliOutput(QueryAnalysisResult result) {
        Printer.blank();
        Printer.boxTop(W);
        Printer.boxRowCentered(Ansi.bold("QUERY ADVISOR RESULT"), W);
        Printer.boxMid(W);
        Printer.boxRow(Ansi.cyan("Database       : ") + result.databaseName, W);
        Printer.boxRow(Ansi.cyan("Database Size  : ") + result.databaseSize, W);
        Printer.boxRow(Ansi.cyan("PostgreSQL     : ") + shortVersion(result.postgresVersion), W);
        Printer.boxRow(Ansi.cyan("Source         : ") + result.sourceType, W);
        Printer.boxRow(Ansi.cyan("Safety Mode    : ") + result.safetyMode, W);
        Printer.boxRow(Ansi.cyan("SQL Type       : ") + result.sqlType, W);
        Printer.boxRow(Ansi.cyan("Timestamp      : ") + result.timestamp.format(DISPLAY_FMT), W);
        Printer.boxMid(W);

        // Classification
        String classStr = classificationLabel(result.classification);
        String confStr  = confidenceLabel(result.confidence);
        Printer.boxRow(Ansi.cyan("Classification : ") + classStr, W);
        Printer.boxRow(Ansi.cyan("Confidence     : ") + confStr, W);
        Printer.boxBot(W);

        // ── Query ─────────────────────────────────────────────────────────
        Printer.blank();
        Printer.sectionW("QUERY", W);
        printWrapped(result.originalSql, W);

        // ── Database Context ──────────────────────────────────────────────
        if (result.schemaMetadata != null && !result.schemaMetadata.tables.isEmpty()) {
            Printer.blank();
            Printer.sectionW("DATABASE CONTEXT", W);
            for (SchemaMetadata.TableInfo t : result.schemaMetadata.tables.values()) {
                System.out.printf("  Table            : %s%n", t.tableName);
                System.out.printf("  Estimated Rows   : %,d (from pg_class.reltuples)%n", (long) t.estimatedRows);
                System.out.printf("  Table Size       : %s%n", t.sizePretty != null ? t.sizePretty : "N/A");
                System.out.printf("  Columns          : %d%n", t.columns.size());
                if (!t.primaryKey.isEmpty()) {
                    System.out.printf("  Primary Key      : %s%n", String.join(", ", t.primaryKey));
                }
                if (!t.indexes.isEmpty()) {
                    System.out.println("  Indexes:");
                    for (SchemaMetadata.IndexInfo idx : t.indexes) {
                        String cols = idx.isExpression ? "(expression)" : String.join(", ", idx.columns);
                        System.out.printf("    %-36s %s%s%n",
                            idx.indexName,
                            cols,
                            idx.isUnique ? " [UNIQUE]" : "");
                    }
                }
                Printer.blank();
            }
        }

        // ── Current Plan ──────────────────────────────────────────────────
        AdvisorPlanAnalysis plan = result.explainAnalyzePlan != null
            ? result.explainAnalyzePlan : result.explainPlan;
        if (plan != null && plan.rootNode != null) {
            Printer.sectionW("EXECUTION PLAN", W);
            System.out.printf("  Scan Type        : %s%n", plan.primaryScanType());
            System.out.printf("  Planning Time    : %.2f ms%n", plan.planningTimeMs);
            System.out.printf("  Execution Time   : %.2f ms%n", plan.executionTimeMs);
            System.out.printf("  Actual Rows      : %,d%n", (long) plan.totalActualRows());
            System.out.printf("  Shared Hit Blocks: %,d%n", plan.totalSharedHitBlocks);
            System.out.printf("  Shared Read Blks : %,d%n", plan.totalSharedReadBlocks);
            if (plan.containsSortNode()) {
                System.out.printf("  Sort             : detected%n");
                for (AdvisorPlanNode sn : plan.sortNodes()) {
                    if (!sn.sortMethod.isBlank()) {
                        System.out.printf("    Sort Method    : %s%n", sn.sortMethod);
                        if (sn.sortSpaceUsedKb > 0) {
                            System.out.printf("    Sort Space     : %,d kB%n", sn.sortSpaceUsedKb);
                        }
                    }
                }
            }
            if (plan.containsJoin()) {
                System.out.printf("  Join             : detected%n");
            }
            if (plan.containsAggregateNode()) {
                System.out.printf("  Aggregate        : detected%n");
            }
            Printer.blank();
        }

        // ── pg_stat_statements ────────────────────────────────────────────
        if (result.pgStatStatementsAvailable && result.pgStatStatementsMatch != null) {
            Printer.sectionW("WORKLOAD (pg_stat_statements)", W);
            System.out.println(result.pgStatStatementsMatch);
            Printer.blank();
        }

        // ── Issues ────────────────────────────────────────────────────────
        if (!result.issues.isEmpty()) {
            Printer.sectionW("DETECTED ISSUES", W);
            for (int i = 0; i < result.issues.size(); i++) {
                QueryIssue issue = result.issues.get(i);
                String icon = issue.severity == QueryIssue.Severity.HIGH ? Ansi.red("[HIGH]") :
                              issue.severity == QueryIssue.Severity.MEDIUM ? Ansi.yellow("[MED]") :
                              Ansi.cyan("[INFO]");
                System.out.printf("  %d. %s %s%n", i + 1, icon, Ansi.bold(issue.title));
                System.out.printf("     %s%n", wrapText(issue.description, 60));
                System.out.printf("     Evidence: %s%n", issue.evidence);
                Printer.blank();
            }
        } else {
            Printer.sectionW("DETECTED ISSUES", W);
            Printer.ok("No significant performance issues detected.");
            Printer.blank();
        }

        // ── Recommendations ───────────────────────────────────────────────
        if (!result.recommendations.isEmpty()) {
            Printer.sectionW("RECOMMENDATIONS", W);
            for (int i = 0; i < result.recommendations.size(); i++) {
                OptimizationRecommendation rec = result.recommendations.get(i);
                System.out.printf("  %d. %s%n", i + 1, Ansi.bold(rec.title));
                System.out.printf("     %s%n", wrapText(rec.rationale, 60));
                if (rec.suggestedSql != null) {
                    System.out.println();
                    System.out.println("     Suggested SQL:");
                    for (String line : rec.suggestedSql.split("\n")) {
                        System.out.println("       " + line);
                    }
                }
                if (rec.verified) {
                    System.out.println();
                    printVerificationSummary(rec);
                } else if (rec.verificationNote != null) {
                    System.out.printf("     Verification: %s%n", rec.verificationNote);
                }
                Printer.blank();
            }
        }

        // ── Rewritten Query ───────────────────────────────────────────────
        Printer.sectionW("QUERY REWRITE", W);
        if (result.rewrittenSql != null) {
            System.out.println("  Status  : GENERATED");
            System.out.println("  Reason  : " + result.rewriteReason);
            System.out.println();
            System.out.println("  Rewritten SQL:");
            for (String line : result.rewrittenSql.split("\n")) {
                System.out.println("    " + line);
            }
        } else {
            System.out.println("  Status  : NOT GENERATED");
            System.out.println("  Reason  : " + result.rewriteReason);
        }
        Printer.blank();

        // ── DBA Conclusion ────────────────────────────────────────────────
        Printer.sectionW("DBA CONCLUSION", W);
        System.out.println("  " + wrapText(result.dbaConclusion, W - 4));
        Printer.blank();
    }

    // ─── File report ──────────────────────────────────────────────────────

    private static String writeFileReport(QueryAnalysisResult result) {
        try {
            Files.createDirectories(Paths.get("query_advisor"));
            String filename = "query_advisor/advisor_report_" +
                              LocalDateTime.now().format(FILE_FMT) + ".txt";

            StringBuilder r = new StringBuilder();
            r.append("=".repeat(72)).append("\n");
            r.append("  POSTGRESQL QUERY ADVISOR REPORT\n");
            r.append("  Generated  : ").append(result.timestamp.format(DISPLAY_FMT)).append("\n");
            r.append("  Database   : ").append(result.databaseName).append("\n");
            r.append("  DB Size    : ").append(result.databaseSize).append("\n");
            r.append("  PostgreSQL : ").append(shortVersion(result.postgresVersion)).append("\n");
            r.append("  Source     : ").append(result.sourceType).append("\n");
            r.append("  Safety Mode: ").append(result.safetyMode).append("\n");
            r.append("=".repeat(72)).append("\n\n");

            appendSection(r, "QUERY");
            r.append(result.originalSql).append("\n\n");

            appendSection(r, "VALIDATION");
            r.append("  SQL Type  : ").append(result.sqlType).append("\n");
            r.append("  Status    : ").append(result.isValid ? "VALID" : "INVALID").append("\n\n");

            if (result.schemaMetadata != null) {
                appendSection(r, "DATABASE CONTEXT");
                for (SchemaMetadata.TableInfo t : result.schemaMetadata.tables.values()) {
                    r.append("  Table       : ").append(t.tableName).append("\n");
                    r.append("  Est. Rows   : ").append(String.format("%,d", (long) t.estimatedRows)).append("\n");
                    r.append("  Size        : ").append(t.sizePretty).append("\n");
                    r.append("  Indexes:\n");
                    for (SchemaMetadata.IndexInfo idx : t.indexes) {
                        r.append("    ").append(idx.indexName).append(" ON (")
                         .append(idx.isExpression ? "expression" : String.join(", ", idx.columns))
                         .append(")").append(idx.isUnique ? " UNIQUE" : "").append("\n");
                    }
                    r.append("\n");
                }
            }

            if (plan(result) != null) {
                appendSection(r, "EXECUTION PLAN");
                r.append("  Scan Type      : ").append(plan(result).primaryScanType()).append("\n");
                r.append("  Planning Time  : ").append(String.format("%.2f ms", plan(result).planningTimeMs)).append("\n");
                r.append("  Execution Time : ").append(String.format("%.2f ms", plan(result).executionTimeMs)).append("\n");
                r.append("  Actual Rows    : ").append(String.format("%,d", (long) plan(result).totalActualRows())).append("\n");
                r.append("  Shared Hit     : ").append(plan(result).totalSharedHitBlocks).append("\n");
                r.append("  Shared Read    : ").append(plan(result).totalSharedReadBlocks).append("\n");
                r.append("\n  EXPLAIN ANALYZE JSON:\n").append(plan(result).rawJson).append("\n\n");
            }

            appendSection(r, "ISSUES");
            if (result.issues.isEmpty()) {
                r.append("  No significant issues detected.\n\n");
            } else {
                for (int i = 0; i < result.issues.size(); i++) {
                    QueryIssue iss = result.issues.get(i);
                    r.append("  ").append(i + 1).append(". [").append(iss.severity).append("] ")
                     .append(iss.title).append("\n");
                    r.append("     ").append(iss.description).append("\n");
                    r.append("     Evidence: ").append(iss.evidence).append("\n\n");
                }
            }

            appendSection(r, "RECOMMENDATIONS");
            if (result.recommendations.isEmpty()) {
                r.append("  No recommendations generated.\n\n");
            } else {
                for (int i = 0; i < result.recommendations.size(); i++) {
                    OptimizationRecommendation rec = result.recommendations.get(i);
                    r.append("  ").append(i + 1).append(". ").append(rec.title).append("\n");
                    r.append("     ").append(rec.rationale).append("\n");
                    if (rec.suggestedSql != null) {
                        r.append("     SQL:\n       ").append(rec.suggestedSql.replace("\n", "\n       ")).append("\n");
                    }
                    if (rec.verified) {
                        r.append("     Before : ").append(String.format("%.2f ms", rec.beforePlan.executionTimeMs)).append("\n");
                        r.append("     After  : ").append(String.format("%.2f ms", rec.afterPlan.executionTimeMs)).append("\n");
                        r.append("     Improvement: ").append(String.format("%.1f%%", rec.improvementPct)).append("\n");
                        r.append("     Classification: ").append(rec.classification).append("\n");
                        r.append("     Confidence: ").append(rec.confidence).append("\n");
                    } else if (rec.verificationNote != null) {
                        r.append("     Verification: ").append(rec.verificationNote).append("\n");
                    }
                    r.append("\n");
                }
            }

            appendSection(r, "QUERY REWRITE");
            if (result.rewrittenSql != null) {
                r.append("  Status : GENERATED\n");
                r.append("  Reason : ").append(result.rewriteReason).append("\n\n");
                r.append("  Rewritten SQL:\n  ").append(result.rewrittenSql).append("\n\n");
            } else {
                r.append("  Status : NOT GENERATED\n");
                r.append("  Reason : ").append(result.rewriteReason).append("\n\n");
            }

            appendSection(r, "CLASSIFICATION");
            r.append("  Result     : ").append(result.classification).append("\n");
            r.append("  Confidence : ").append(result.confidence).append("\n\n");

            appendSection(r, "DBA CONCLUSION");
            r.append("  ").append(result.dbaConclusion).append("\n\n");

            // IMPORTANT: No passwords, no credentials, no .env values.
            r.append("=".repeat(72)).append("\n");
            r.append("  END OF REPORT\n");
            r.append("=".repeat(72)).append("\n");

            Files.writeString(Paths.get(filename), r.toString());
            return filename;

        } catch (IOException e) {
            System.err.println("Could not write advisor report: " + e.getMessage());
            return null;
        }
    }

    // ─── Helpers ─────────────────────────────────────────────────────────

    private static AdvisorPlanAnalysis plan(QueryAnalysisResult result) {
        return result.explainAnalyzePlan != null ? result.explainAnalyzePlan : result.explainPlan;
    }

    private static void printVerificationSummary(OptimizationRecommendation rec) {
        if (rec.beforePlan == null || rec.afterPlan == null) return;
        System.out.printf("     Verification  BEFORE : %.2f ms (%s)%n",
            rec.beforePlan.executionTimeMs, rec.beforePlan.primaryScanType());
        System.out.printf("                   AFTER  : %.2f ms (%s)%n",
            rec.afterPlan.executionTimeMs, rec.afterPlan.primaryScanType());
        String impColor = rec.improvementPct > 0 ? Ansi.green(String.format("%.1f%%", rec.improvementPct))
                                                  : Ansi.red(String.format("%.1f%%", rec.improvementPct));
        System.out.printf("                   Impr.  : %s%n", impColor);
        String clsLabel = classificationLabel(toResultClassification(rec.classification));
        System.out.printf("                   Result : %s%n", clsLabel);
    }

    private static QueryAnalysisResult.Classification toResultClassification(Classification c) {
        return switch (c) {
            case OPTIMIZED          -> QueryAnalysisResult.Classification.OPTIMIZED;
            case NO_MATERIAL_CHANGE -> QueryAnalysisResult.Classification.NO_MATERIAL_CHANGE;
            case REGRESSED          -> QueryAnalysisResult.Classification.REGRESSED;
            case INCONCLUSIVE       -> QueryAnalysisResult.Classification.INCONCLUSIVE;
            default -> QueryAnalysisResult.Classification.INCONCLUSIVE;
        };
    }

    private static String classificationLabel(QueryAnalysisResult.Classification cls) {
        return switch (cls) {
            case OPTIMIZED          -> Ansi.green("OPTIMIZED");
            case NO_MATERIAL_CHANGE -> Ansi.yellow("NO MATERIAL CHANGE");
            case REGRESSED          -> Ansi.red("REGRESSED");
            case INCONCLUSIVE       -> Ansi.yellow("INCONCLUSIVE");
            case FAILED             -> Ansi.red("FAILED");
            case READ_ONLY_ANALYSIS -> Ansi.cyan("ANALYSIS COMPLETE");
        };
    }

    private static String confidenceLabel(QueryAnalysisResult.Confidence conf) {
        return switch (conf) {
            case HIGH         -> Ansi.green("HIGH");
            case MEDIUM       -> Ansi.yellow("MEDIUM");
            case LOW          -> Ansi.yellow("LOW");
            case INCONCLUSIVE -> Ansi.cyan("INCONCLUSIVE");
        };
    }

    private static String shortVersion(String pgVersion) {
        if (pgVersion == null) return "Unknown";
        // "PostgreSQL 16.3 on ..." → just take first two parts
        String[] parts = pgVersion.split("\\s+");
        return parts.length >= 2 ? parts[0] + " " + parts[1] : pgVersion;
    }

    private static void appendSection(StringBuilder r, String title) {
        r.append("\n").append("─".repeat(72)).append("\n");
        r.append("  ").append(title).append("\n");
        r.append("─".repeat(72)).append("\n");
    }

    private static void printWrapped(String text, int width) {
        if (text == null) return;
        String[] lines = text.split("\n");
        for (String line : lines) {
            System.out.println("  " + (line.length() > width - 4 ? line.substring(0, width - 7) + "..." : line));
        }
    }

    public static String wrapText(String text, int width) {
        if (text == null || text.length() <= width) return text;
        // Simple wrapping for display
        StringBuilder sb = new StringBuilder();
        int pos = 0;
        while (pos < text.length()) {
            int end = Math.min(pos + width, text.length());
            if (end < text.length()) {
                int space = text.lastIndexOf(' ', end);
                if (space > pos) end = space;
            }
            if (sb.length() > 0) sb.append("\n     ");
            sb.append(text, pos, end);
            pos = end + 1;
        }
        return sb.toString();
    }
}
