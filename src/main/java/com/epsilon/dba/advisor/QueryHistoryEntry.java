package com.epsilon.dba.advisor;

import com.epsilon.dba.advisor.model.QueryAnalysisResult;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * QueryHistoryEntry — Step 17: In-memory session history entry.
 *
 * <p>Stores a lightweight record of each analyzed query for the
 * current session. Never persists to disk in this implementation
 * to avoid inadvertently storing sensitive SQL.</p>
 */
public class QueryHistoryEntry {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("HH:mm:ss");

    public final String timestamp;
    public final String sqlPreview;    // First 80 chars only
    public final double executionTimeMs;
    public final String classification;
    public final String confidence;

    public QueryHistoryEntry(QueryAnalysisResult result) {
        this.timestamp       = result.timestamp.format(FMT);
        // Truncate SQL to 80 chars for safe in-memory storage
        String sql = result.originalSql == null ? "" : result.originalSql.replaceAll("\\s+", " ").trim();
        this.sqlPreview      = sql.length() > 80 ? sql.substring(0, 77) + "..." : sql;
        this.executionTimeMs = result.explainAnalyzePlan != null
                             ? result.explainAnalyzePlan.executionTimeMs : 0;
        this.classification  = result.classification.name().replace('_', ' ');
        this.confidence      = result.confidence.name();
    }

    @Override
    public String toString() {
        return String.format("  [%s]  %-30s  %5.1f ms  %-22s  %s",
            timestamp, sqlPreview.substring(0, Math.min(30, sqlPreview.length())),
            executionTimeMs, classification, confidence);
    }
}
