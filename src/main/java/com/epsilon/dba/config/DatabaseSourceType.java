package com.epsilon.dba.config;

/**
 * Defines the possible sources for a PostgreSQL database connection.
 */
public enum DatabaseSourceType {
    /**
     * The built-in disposable Docker PostgreSQL database.
     */
    AUTO_GENERATED,

    /**
     * An existing, external PostgreSQL database (e.g., production, staging).
     */
    EXISTING_POSTGRESQL,

    /**
     * A temporary database restored from a SQL or pg_dump file.
     */
    POSTGRES_DUMP
}
