package com.epsilon.dba.util;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.logging.Logger;

/**
 * EnvLoader — Loads key=value pairs from a .env file into System properties.
 *
 * <p>Reads the .env file from the current working directory (project root).
 * Variables already present in the system environment take precedence,
 * allowing Docker/CI-injected env vars to override .env values.</p>
 *
 * <p>Supported formats:
 * <pre>
 *   KEY=value
 *   KEY="value with spaces"
 *   # Comment lines (ignored)
 *   (blank lines ignored)
 * </pre>
 * </p>
 */
public class EnvLoader {

    private static final Logger log = Logger.getLogger(EnvLoader.class.getName());
    private static boolean loaded = false;

    /**
     * Loads the .env file from the project root directory.
     * Safe to call multiple times — only loads once per JVM process.
     */
    public static synchronized void load() {
        if (loaded) return;

        File envFile = new File(".env");
        if (!envFile.exists()) {
            // Try one directory up (in case run from src/)
            envFile = new File("../.env");
        }

        if (!envFile.exists()) {
            log.warning(".env file not found. Falling back to system environment variables.");
            loaded = true;
            return;
        }

        try (BufferedReader reader = new BufferedReader(new FileReader(envFile))) {
            String line;
            int loaded_count = 0;

            while ((line = reader.readLine()) != null) {
                line = line.trim();

                // Skip blank lines and comments
                if (line.isEmpty() || line.startsWith("#")) continue;

                int equalsIndex = line.indexOf('=');
                if (equalsIndex <= 0) continue;

                String key   = line.substring(0, equalsIndex).trim();
                String value = line.substring(equalsIndex + 1).trim();

                // Strip surrounding quotes if present
                if ((value.startsWith("\"") && value.endsWith("\"")) ||
                    (value.startsWith("'")  && value.endsWith("'"))) {
                    value = value.substring(1, value.length() - 1);
                }

                // System environment variables take precedence over .env
                if (System.getenv(key) == null) {
                    System.setProperty(key, value);
                    loaded_count++;
                }
            }

            log.info(String.format("EnvLoader: loaded %d variables from %s",
                loaded_count, envFile.getAbsolutePath()));

        } catch (IOException e) {
            log.severe("Failed to load .env file: " + e.getMessage());
        }

        loaded = true;
    }

    /**
     * Returns the value of an environment variable, falling back to a default.
     *
     * @param key          The variable name
     * @param defaultValue Fallback value if the variable is not set
     * @return The resolved value
     */
    public static String get(String key, String defaultValue) {
        // Check system environment first (Docker/CI injection)
        String envVal = System.getenv(key);
        if (envVal != null && !envVal.isBlank()) return envVal;

        // Then check system properties (loaded from .env)
        String propVal = System.getProperty(key);
        if (propVal != null && !propVal.isBlank()) return propVal;

        return defaultValue;
    }

    /**
     * Returns the value of an environment variable (required — no default).
     *
     * @param key The variable name
     * @return The resolved value
     * @throws IllegalStateException if the variable is not set
     */
    public static String require(String key) {
        String value = get(key, null);
        if (value == null) {
            throw new IllegalStateException(
                "Required environment variable not set: " + key +
                "\nCopy .env.example to .env and fill in the values.");
        }
        return value;
    }
}
