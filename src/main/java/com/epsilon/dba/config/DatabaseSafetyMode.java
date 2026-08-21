package com.epsilon.dba.config;

/**
 * Defines the safety level of the current database session.
 */
public enum DatabaseSafetyMode {
    /**
     * The database should not be modified. Destructive operations (INSERT, UPDATE, DELETE,
     * DROP, ALTER, TRUNCATE, CREATE TABLE) and benchmark index manipulations are blocked.
     */
    READ_ONLY,

    /**
     * The database is allowed to be modified. Use this for disposable test environments
     * or when the user has explicitly confirmed their understanding of the risks.
     */
    MODIFICATION_ALLOWED
}
