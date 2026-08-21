package com.epsilon.dba.config;

/**
 * Represents the capabilities of the currently connected PostgreSQL database.
 * Used to conditionally disable features if the active user lacks permissions or
 * if the database is missing required extensions.
 */
public class DatabaseCapabilities {
    
    private boolean canConnect;
    private boolean canExplain;
    private boolean canExplainAnalyze;
    private boolean canAnalyze;
    private boolean canCreateIndex;
    private boolean canDropIndex;
    private boolean canAccessPgStatActivity;
    private boolean canAccessPgStatDatabase;
    private boolean canAccessPgStatUserTables;
    private boolean canAccessPgStatUserIndexes;
    private boolean canAccessPgStatStatements;
    private boolean canMonitorLocks;
    private boolean canReadSchemaMetadata;

    public boolean isCanConnect() { return canConnect; }
    public void setCanConnect(boolean canConnect) { this.canConnect = canConnect; }

    public boolean isCanExplain() { return canExplain; }
    public void setCanExplain(boolean canExplain) { this.canExplain = canExplain; }

    public boolean isCanExplainAnalyze() { return canExplainAnalyze; }
    public void setCanExplainAnalyze(boolean canExplainAnalyze) { this.canExplainAnalyze = canExplainAnalyze; }

    public boolean isCanAnalyze() { return canAnalyze; }
    public void setCanAnalyze(boolean canAnalyze) { this.canAnalyze = canAnalyze; }

    public boolean isCanCreateIndex() { return canCreateIndex; }
    public void setCanCreateIndex(boolean canCreateIndex) { this.canCreateIndex = canCreateIndex; }

    public boolean isCanDropIndex() { return canDropIndex; }
    public void setCanDropIndex(boolean canDropIndex) { this.canDropIndex = canDropIndex; }

    public boolean isCanAccessPgStatActivity() { return canAccessPgStatActivity; }
    public void setCanAccessPgStatActivity(boolean canAccessPgStatActivity) { this.canAccessPgStatActivity = canAccessPgStatActivity; }

    public boolean isCanAccessPgStatDatabase() { return canAccessPgStatDatabase; }
    public void setCanAccessPgStatDatabase(boolean canAccessPgStatDatabase) { this.canAccessPgStatDatabase = canAccessPgStatDatabase; }

    public boolean isCanAccessPgStatUserTables() { return canAccessPgStatUserTables; }
    public void setCanAccessPgStatUserTables(boolean canAccessPgStatUserTables) { this.canAccessPgStatUserTables = canAccessPgStatUserTables; }

    public boolean isCanAccessPgStatUserIndexes() { return canAccessPgStatUserIndexes; }
    public void setCanAccessPgStatUserIndexes(boolean canAccessPgStatUserIndexes) { this.canAccessPgStatUserIndexes = canAccessPgStatUserIndexes; }

    public boolean isCanAccessPgStatStatements() { return canAccessPgStatStatements; }
    public void setCanAccessPgStatStatements(boolean canAccessPgStatStatements) { this.canAccessPgStatStatements = canAccessPgStatStatements; }

    public boolean isCanMonitorLocks() { return canMonitorLocks; }
    public void setCanMonitorLocks(boolean canMonitorLocks) { this.canMonitorLocks = canMonitorLocks; }

    public boolean isCanReadSchemaMetadata() { return canReadSchemaMetadata; }
    public void setCanReadSchemaMetadata(boolean canReadSchemaMetadata) { this.canReadSchemaMetadata = canReadSchemaMetadata; }
}
