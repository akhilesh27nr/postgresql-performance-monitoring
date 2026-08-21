package com.epsilon.dba.database;

import com.epsilon.dba.config.DatabaseCapabilities;
import com.epsilon.dba.config.DatabaseContext;
import com.epsilon.dba.util.DbConnection;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import java.util.logging.Logger;

/**
 * Runs after connection to gather extensive metadata for DBA features.
 * Must be strictly read-only.
 */
public class DatabaseProfiler {

    private static final Logger log = Logger.getLogger(DatabaseProfiler.class.getName());

    public static void profile(DatabaseContext context) {
        System.out.println("  Profiling database...");
        
        try (Connection conn = DbConnection.getConnection()) {
            DatabaseCapabilities caps = context.getCapabilities();
            caps.setCanConnect(true);

            Map<String, Object> profile = new HashMap<>();

            try (Statement st = conn.createStatement()) {
                // 1. PostgreSQL version
                try (ResultSet rs = st.executeQuery("SELECT version()")) {
                    if (rs.next()) {
                        context.setPostgresVersion(rs.getString(1));
                    }
                }

                // 2. Database size
                try (ResultSet rs = st.executeQuery("SELECT pg_size_pretty(pg_database_size(current_database()))")) {
                    if (rs.next()) {
                        context.setDatabaseSize(rs.getString(1));
                    }
                }

                // 3. Schema Information (Tables and estimated tuples)
                // Do not run exact COUNT(*) to be safe with large DBs
                long totalEstimatedRows = 0;
                int tableCount = 0;
                try (ResultSet rs = st.executeQuery(
                        "SELECT relname, reltuples::bigint FROM pg_class WHERE relkind = 'r' AND relnamespace = 'public'::regnamespace")) {
                    while (rs.next()) {
                        tableCount++;
                        long tuples = rs.getLong(2);
                        if (tuples > 0) totalEstimatedRows += tuples;
                    }
                }
                profile.put("tableCount", tableCount);
                profile.put("totalEstimatedRows", totalEstimatedRows);

                // 4. Capability detection
                caps.setCanExplain(testQuery(st, "EXPLAIN SELECT 1"));
                caps.setCanExplainAnalyze(testQuery(st, "EXPLAIN ANALYZE SELECT 1"));
                
                caps.setCanAccessPgStatActivity(testQuery(st, "SELECT 1 FROM pg_stat_activity LIMIT 1"));
                caps.setCanAccessPgStatDatabase(testQuery(st, "SELECT 1 FROM pg_stat_database LIMIT 1"));
                caps.setCanAccessPgStatUserTables(testQuery(st, "SELECT 1 FROM pg_stat_user_tables LIMIT 1"));
                caps.setCanAccessPgStatUserIndexes(testQuery(st, "SELECT 1 FROM pg_stat_user_indexes LIMIT 1"));
                caps.setCanAccessPgStatStatements(testQuery(st, "SELECT 1 FROM pg_stat_statements LIMIT 1"));
                caps.setCanMonitorLocks(testQuery(st, "SELECT 1 FROM pg_locks LIMIT 1"));

                // canCreateIndex check: does the user have CREATE privilege on public schema?
                try (ResultSet rs = st.executeQuery("SELECT has_schema_privilege(current_user, 'public', 'CREATE')")) {
                    if (rs.next()) {
                        boolean canCreate = rs.getBoolean(1);
                        caps.setCanCreateIndex(canCreate);
                        caps.setCanDropIndex(canCreate);
                    }
                } catch (SQLException e) {
                    caps.setCanCreateIndex(false);
                    caps.setCanDropIndex(false);
                }

                // For simplicity in profiling without modifying, we assume ANALYZE is available 
                // if they can create indexes, or we could test it by actually running ANALYZE on a safe table
                // but we shouldn't run ANALYZE in a read-only profiler on external DBs.
                // We will tie it to CREATE privileges.
                caps.setCanAnalyze(caps.isCanCreateIndex());
                caps.setCanReadSchemaMetadata(true);

            }
            
            context.setDatabaseProfile(profile);
            System.out.println("  ✓ Profiling complete.");

        } catch (SQLException e) {
            log.warning("Database profiling failed: " + e.getMessage());
            System.out.println("  ✗ Profiling encountered errors: " + e.getMessage());
        }
    }

    private static boolean testQuery(Statement st, String query) {
        try {
            st.execute(query);
            return true;
        } catch (SQLException e) {
            return false;
        }
    }
}
