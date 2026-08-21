package com.epsilon.dba;

import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;

import java.io.*;
import java.nio.file.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.logging.*;

/**
 * Backup — PostgreSQL database backup tool using pg_dump.
 *
 * <p>Creates a timestamped logical backup of the database in PostgreSQL custom
 * format (compressed, parallel-restorable). Uses {@code ProcessBuilder} to
 * invoke {@code pg_dump} with credentials from environment variables.</p>
 *
 * <p>Backup characteristics:
 * <ul>
 *   <li>Format: custom (compressed binary — use pg_restore to restore)</li>
 *   <li>Filename: ecommerce_db_YYYY-MM-DD_HHmmss.dump</li>
 *   <li>Directory: configured by BACKUP_DIR env var (default: backups/)</li>
 *   <li>Never overwrites existing files (unique timestamp)</li>
 * </ul>
 * </p>
 *
 * <p>Run: {@code mvn exec:java -Dexec.mainClass=com.epsilon.dba.Backup}</p>
 */
public class Backup {

    private static final Logger log = Logger.getLogger(Backup.class.getName());
    private static final DateTimeFormatter FILE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd_HHmmss");

    public static void main(String[] args) throws Exception {
        EnvLoader.load();
        configureLogging();

        String host     = DbConnection.getHost();
        String port     = DbConnection.getPort();
        String db       = DbConnection.getDatabase();
        String user     = DbConnection.getUser();
        String password = DbConnection.getPassword();
        String backupDir = EnvLoader.get("BACKUP_DIR", "backups");

        // Ensure backup directory exists
        Path backupPath = Paths.get(backupDir);
        Files.createDirectories(backupPath);

        // Generate timestamped filename (never overwrites previous backups)
        String timestamp = LocalDateTime.now().format(FILE_FMT);
        String filename  = db + "_" + timestamp + ".dump";
        Path outputFile  = backupPath.resolve(filename);

        if (Files.exists(outputFile)) {
            System.err.println("✗ Backup file already exists (unlikely with timestamp): " + outputFile);
            System.exit(1);
        }

        System.out.println("═══════════════════════════════════════════════════");
        System.out.println("  PostgreSQL DBA — Backup Tool");
        System.out.println("═══════════════════════════════════════════════════");
        System.out.printf("  Database:  %s%n", db);
        System.out.printf("  Host:      %s:%s%n", host, port);
        System.out.printf("  User:      %s%n", user);
        System.out.printf("  Format:    custom (compressed, pg_restore required)%n");
        System.out.printf("  Output:    %s%n", outputFile.toAbsolutePath());
        System.out.println("───────────────────────────────────────────────────");
        System.out.println("  Starting backup...");

        long start = System.currentTimeMillis();

        boolean isDocker = "localhost".equals(host) || "127.0.0.1".equals(host);
        ProcessBuilder pb;
        
        if (isDocker) {
            System.out.println("  [AUTO] Detected local DB, using Docker for pg_dump...");
            pb = new ProcessBuilder(
                "docker", "exec", "-e", "PGPASSWORD=" + password, "pg_perf_monitor",
                "pg_dump",
                "--username=" + user,
                "--dbname=" + db,
                "--format=custom",
                "--compress=9",
                "--verbose"
            );
            // pg_dump binary output goes to stdout, which we redirect directly to the file
            pb.redirectOutput(outputFile.toFile());
        } else {
            pb = new ProcessBuilder(
                "pg_dump",
                "--host=" + host,
                "--port=" + port,
                "--username=" + user,
                "--dbname=" + db,
                "--format=custom",
                "--compress=9",
                "--verbose",
                "--file=" + outputFile.toAbsolutePath()
            );
            pb.environment().put("PGPASSWORD", password);
            pb.redirectErrorStream(true);  // Merge stderr into stdout (pg_dump logs to stderr)
        }

        Process process = pb.start();

        // Stream pg_dump logs to console
        InputStream streamToRead = isDocker ? process.getErrorStream() : process.getInputStream();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(streamToRead))) {
            String line;
            while ((line = reader.readLine()) != null) {
                log.info("pg_dump: " + line);
                // Print verbose lines (they contain progress info)
                if (line.contains("dumping") || line.contains("saving") || line.contains("reading")) {
                    System.out.println("  " + line);
                }
            }
        }

        int exitCode = process.waitFor();
        long elapsed = System.currentTimeMillis() - start;

        System.out.println("───────────────────────────────────────────────────");

        if (exitCode == 0 && Files.exists(outputFile)) {
            long sizeBytes = Files.size(outputFile);
            System.out.println("  ✓ Backup completed successfully.");
            System.out.printf("  File:     %s%n", outputFile.toAbsolutePath());
            System.out.printf("  Size:     %s%n", humanSize(sizeBytes));
            System.out.printf("  Duration: %.1f seconds%n", elapsed / 1000.0);
            System.out.println("═══════════════════════════════════════════════════");
            System.out.println();
            System.out.println("  To restore this backup:");
            System.out.printf("  mvn exec:java -Dexec.mainClass=com.epsilon.dba.Restore -Dexec.args=\"%s --confirm\"%n",
                outputFile.toAbsolutePath());
            System.out.println("═══════════════════════════════════════════════════");
            System.exit(0);
        } else {
            System.out.printf("  ✗ Backup FAILED (exit code: %d)%n", exitCode);
            System.out.println("  Check pg_dump is installed and accessible in PATH.");
            System.out.println("  Ensure the PostgreSQL container is running.");
            // Clean up partial backup file
            Files.deleteIfExists(outputFile);
            System.exit(1);
        }
    }

    // ─── Human-readable file size ─────────────────────────────────────────
    private static String humanSize(long bytes) {
        if (bytes < 1024)        return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        return String.format("%.1f MB", bytes / (1024.0 * 1024));
    }

    private static void configureLogging() {
        Logger.getLogger("").setLevel(Level.WARNING);
        Logger.getLogger("com.epsilon.dba").setLevel(Level.INFO);
    }
}
