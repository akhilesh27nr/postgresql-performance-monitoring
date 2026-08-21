package com.epsilon.dba.util;

import com.epsilon.dba.config.DatabaseContext;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.logging.Logger;

/**
 * DbConnection — PostgreSQL JDBC connection factory.
 *
 * <p>Supports Database Source Manager. Priority:
 * 1. Active DatabaseContext (interactive sessions)
 * 2. EnvLoader (.env configuration for scripts/CLI arguments)
 *
 * <p>Credentials (like passwords) for active sessions are stored transiently
 * here and wiped upon termination.
 */
public class DbConnection {

    private static final Logger log = Logger.getLogger(DbConnection.class.getName());

    // Transient in-memory password for the interactive session
    private static String activeSessionPassword = null;

    static {
        // Load .env before anything else accesses environment variables
        EnvLoader.load();
    }

    /**
     * Sets the transient password used by the active DatabaseContext.
     */
    public static void setActiveSessionPassword(String password) {
        activeSessionPassword = password;
    }

    /**
     * Clears the active session password.
     */
    public static void clearActiveSessionPassword() {
        activeSessionPassword = null;
    }

    /**
     * Opens a new JDBC connection to PostgreSQL using the active context or environment.
     *
     * @return An open {@link Connection} (caller is responsible for closing)
     * @throws SQLException if the connection fails
     */
    public static Connection getConnection() throws SQLException {
        String host     = getHost();
        String port     = getPort();
        String db       = getDatabase();
        String user     = getUser();
        String password = getPassword();

        String url = String.format("jdbc:postgresql://%s:%s/%s", host, port, db);

        log.fine(String.format("Connecting to: jdbc:postgresql://%s:%s/%s as %s",
            host, port, db, user));

        Connection conn = DriverManager.getConnection(url, user, password);
        conn.setAutoCommit(true); // Explicit transactions must call setAutoCommit(false)

        return conn;
    }

    public static String getHost() {
        DatabaseContext ctx = DatabaseContext.getActiveContext();
        return (ctx != null) ? ctx.getHost() : EnvLoader.get("POSTGRES_HOST", "localhost");
    }

    public static String getPort() {
        DatabaseContext ctx = DatabaseContext.getActiveContext();
        return (ctx != null) ? ctx.getPort() : EnvLoader.get("POSTGRES_PORT", "5432");
    }

    public static String getDatabase() {
        DatabaseContext ctx = DatabaseContext.getActiveContext();
        return (ctx != null) ? ctx.getDatabaseName() : EnvLoader.get("POSTGRES_DB", "ecommerce_db");
    }

    public static String getUser() {
        DatabaseContext ctx = DatabaseContext.getActiveContext();
        return (ctx != null) ? ctx.getUsername() : EnvLoader.get("POSTGRES_USER", "pgadmin");
    }

    public static String getPassword() {
        DatabaseContext ctx = DatabaseContext.getActiveContext();
        if (ctx != null && activeSessionPassword != null) {
            return activeSessionPassword;
        }
        return EnvLoader.require("POSTGRES_PASSWORD");
    }

    /**
     * Validates that a database connection can be opened.
     *
     * @return true if connection succeeds; false otherwise
     */
    public static boolean testConnection() {
        try (Connection conn = getConnection()) {
            boolean valid = conn.isValid(5); // 5-second timeout
            if (valid) {
                log.info("Database connection test: SUCCESS");
            } else {
                log.warning("Database connection test: FAILED (connection invalid)");
            }
            return valid;
        } catch (SQLException e) {
            log.severe("Database connection test: FAILED — " + e.getMessage());
            return false;
        }
    }

    /**
     * Quietly closes a connection, logging any exception without re-throwing.
     *
     * @param conn Connection to close (may be null)
     */
    public static void closeQuietly(Connection conn) {
        if (conn != null) {
            try {
                conn.close();
            } catch (SQLException e) {
                log.warning("Failed to close connection: " + e.getMessage());
            }
        }
    }
}
