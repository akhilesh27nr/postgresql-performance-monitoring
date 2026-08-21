package com.epsilon.dba.config;

import java.util.Map;

/**
 * A central model representing the active database session.
 * 
 * IMPORTANT: This class MUST NOT store plaintext passwords. Passwords must be 
 * managed securely by the connection layer (e.g., DbConnection or EnvLoader).
 */
public class DatabaseContext {
    
    private static DatabaseContext activeContext;

    public static DatabaseContext getActiveContext() {
        return activeContext;
    }

    public static void setActiveContext(DatabaseContext context) {
        activeContext = context;
    }

    private final DatabaseSourceType sourceType;
    private final String host;
    private final String port;
    private final String databaseName;
    private final String username;
    
    private String postgresVersion;
    private String databaseSize;
    
    // Store generic profile info (stats, table lists) without tying to a specific schema structure initially
    private Map<String, Object> databaseProfile;
    
    private DatabaseSafetyMode safetyMode;
    private boolean isTemporary;
    
    private DatabaseCapabilities capabilities;

    public DatabaseContext(DatabaseSourceType sourceType, String host, String port, String databaseName, String username) {
        this.sourceType = sourceType;
        this.host = host;
        this.port = port;
        this.databaseName = databaseName;
        this.username = username;
        this.safetyMode = (sourceType == DatabaseSourceType.AUTO_GENERATED) 
                          ? DatabaseSafetyMode.MODIFICATION_ALLOWED 
                          : DatabaseSafetyMode.READ_ONLY;
        this.isTemporary = (sourceType == DatabaseSourceType.POSTGRES_DUMP);
        this.capabilities = new DatabaseCapabilities();
    }

    public DatabaseSourceType getSourceType() { return sourceType; }
    public String getHost() { return host; }
    public String getPort() { return port; }
    public String getDatabaseName() { return databaseName; }
    public String getUsername() { return username; }

    public String getPostgresVersion() { return postgresVersion; }
    public void setPostgresVersion(String postgresVersion) { this.postgresVersion = postgresVersion; }

    public String getDatabaseSize() { return databaseSize; }
    public void setDatabaseSize(String databaseSize) { this.databaseSize = databaseSize; }

    public Map<String, Object> getDatabaseProfile() { return databaseProfile; }
    public void setDatabaseProfile(Map<String, Object> databaseProfile) { this.databaseProfile = databaseProfile; }

    public DatabaseSafetyMode getSafetyMode() { return safetyMode; }
    public void setSafetyMode(DatabaseSafetyMode safetyMode) { this.safetyMode = safetyMode; }

    public boolean isTemporary() { return isTemporary; }
    public void setTemporary(boolean temporary) { isTemporary = temporary; }

    public DatabaseCapabilities getCapabilities() { return capabilities; }
    public void setCapabilities(DatabaseCapabilities capabilities) { this.capabilities = capabilities; }

    public boolean isReadOnly() {
        return this.safetyMode == DatabaseSafetyMode.READ_ONLY;
    }
}
