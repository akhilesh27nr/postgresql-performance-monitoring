package com.epsilon.dba.util;

import com.epsilon.dba.config.DatabaseContext;
import com.epsilon.dba.config.DatabaseSafetyMode;
import com.epsilon.dba.config.DatabaseSourceType;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/**
 * BenchmarkIndexManager — Safely manages database index state for benchmarking.
 * 
 * Ensures strict baseline isolation by backing up exact index definitions,
 * safely dropping conflicting indexes, and precisely restoring them afterwards.
 */
public class BenchmarkIndexManager {
    private static final Logger log = Logger.getLogger(BenchmarkIndexManager.class.getName());

    public static class IndexDefinition {
        public final String indexName;
        public final String definition;

        public IndexDefinition(String indexName, String definition) {
            this.indexName = indexName;
            this.definition = definition;
        }
    }

    /**
     * Backup specific indexes exactly as they are currently defined.
     */
    public static List<IndexDefinition> backupIndexes(Connection conn, List<String> indexNames) throws SQLException {
        List<IndexDefinition> backedUp = new ArrayList<>();
        if (indexNames == null || indexNames.isEmpty()) {
            return backedUp;
        }

        DatabaseContext ctx = DatabaseContext.getActiveContext();
        if (ctx != null && ctx.getSourceType() != DatabaseSourceType.AUTO_GENERATED) {
            log.warning("Skipping backup of user indexes on external database for safety.");
            return backedUp; // Do not backup/touch user indexes on external DBs
        }

        try (Statement st = conn.createStatement()) {
            for (String idx : indexNames) {
                String sql = "SELECT indexname, indexdef FROM pg_indexes WHERE indexname = '" + idx + "'";
                try (ResultSet rs = st.executeQuery(sql)) {
                    if (rs.next()) {
                        backedUp.add(new IndexDefinition(rs.getString(1), rs.getString(2)));
                    }
                }
            }
        }
        return backedUp;
    }

    /**
     * Drop specific indexes safely.
     */
    public static void dropIndexes(Connection conn, List<String> indexNames) throws SQLException {
        if (indexNames == null || indexNames.isEmpty()) return;
        
        DatabaseContext ctx = DatabaseContext.getActiveContext();
        if (ctx != null && ctx.getSafetyMode() == DatabaseSafetyMode.READ_ONLY) {
            log.warning("Skipping dropIndexes: Database is in READ_ONLY mode.");
            return;
        }
        
        try (Statement st = conn.createStatement()) {
            for (String idx : indexNames) {
                // For external databases, never drop arbitrary user indexes
                if (ctx != null && ctx.getSourceType() != DatabaseSourceType.AUTO_GENERATED) {
                    if (!idx.startsWith("idx_benchmark_")) {
                        log.warning("Refusing to drop user index '" + idx + "' on an external database.");
                        continue;
                    }
                }
                if (ctx != null && !ctx.getCapabilities().isCanDropIndex()) {
                    log.warning("Refusing to drop index '" + idx + "' due to insufficient privileges.");
                    continue;
                }
                log.info("Dropping index (temporarily): " + idx);
                st.execute("DROP INDEX IF EXISTS " + idx + ";");
            }
        }
    }

    /**
     * Restore backed up indexes using their exact original definitions.
     */
    public static void restoreIndexes(Connection conn, List<IndexDefinition> indexes) throws SQLException {
        if (indexes == null || indexes.isEmpty()) return;
        
        DatabaseContext ctx = DatabaseContext.getActiveContext();
        if (ctx != null && ctx.getSafetyMode() == DatabaseSafetyMode.READ_ONLY) {
            log.warning("Skipping restoreIndexes: Database is in READ_ONLY mode.");
            return;
        }
        
        try (Statement st = conn.createStatement()) {
            for (IndexDefinition idx : indexes) {
                if (ctx != null && !ctx.getCapabilities().isCanCreateIndex()) {
                    log.warning("Refusing to restore index '" + idx.indexName + "' due to insufficient privileges.");
                    continue;
                }
                log.info("Restoring index: " + idx.indexName);
                st.execute("DROP INDEX IF EXISTS " + idx.indexName + ";");
                st.execute(idx.definition + ";");
            }
        }
    }

    /**
     * Clean up any benchmark-created indexes to prevent contamination.
     */
    public static void cleanupBenchmarkIndexes(Connection conn) {
        String sql = "SELECT indexname FROM pg_indexes WHERE indexname LIKE 'idx_benchmark_%'";
        List<String> toDrop = new ArrayList<>();
        
        try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                toDrop.add(rs.getString(1));
            }
        } catch (SQLException e) {
            log.warning("Failed to search for benchmark indexes during cleanup: " + e.getMessage());
        }

        if (!toDrop.isEmpty()) {
            DatabaseContext ctx = DatabaseContext.getActiveContext();
            if (ctx != null && ctx.getSafetyMode() == DatabaseSafetyMode.READ_ONLY) {
                return;
            }
            try {
                // Pass directly to dropIndexes which now has safety checks
                dropIndexes(conn, toDrop);
            } catch (SQLException e) {
                log.warning("Failed to drop benchmark indexes during cleanup: " + e.getMessage());
            }
        }
    }
}
