package com.epsilon.dba;

import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;

import java.io.*;
import java.nio.file.*;
import java.sql.*;
import java.util.logging.*;

/**
 * Restore — PostgreSQL database restore tool using pg_restore.
 *
 * <p>Restores a database from a pg_dump custom-format backup file.
 * Requires an explicit {@code --confirm} flag to prevent accidental
 * destructive restore operations.</p>
 *
 * <p>SAFETY DESIGN:
 * <ul>
 *   <li>The --confirm flag must be explicitly passed to prevent accidents</li>
 *   <li>Validates backup file exists before attempting restore</li>
 *   <li>Verifies database connectivity after restore</li>
 *   <li>Never automatically destroys data without explicit user intent</li>
 * </ul>
 * </p>
 *
 * <p>Usage:
 * <pre>
 *   mvn exec:java -Dexec.mainClass=com.epsilon.dba.Restore \
 *       -Dexec.args="backups/ecommerce_db_2026-08-20_162500.dump --confirm"
 * </pre>
 * </p>
 *
 * <p>For plain SQL dumps, use psql instead of pg_restore:
 * <pre>
 *   psql -h localhost -U pgadmin -d ecommerce_db -f backup.sql
 * </pre>
 * </p>
 */
public class Restore {

    private static final Logger log = Logger.getLogger(Restore.class.getName());

    public static void main(String[] args) throws Exception {
        EnvLoader.load();
        configureLogging();

        // ─── Parse arguments ──────────────────────────────────────────────
        if (args.length < 1) {
            printUsage();
            System.exit(1);
        }

        String backupFile = args[0];
        boolean confirmed = false;
        for (String arg : args) {
            if ("--confirm".equalsIgnoreCase(arg)) {
                confirmed = true;
                break;
            }
        }

        // ─── Validate backup file ─────────────────────────────────────────
        Path backupPath = Paths.get(backupFile);
        if (!Files.exists(backupPath)) {
            System.err.println("✗ Backup file not found: " + backupPath.toAbsolutePath());
            System.err.println("  Run 'Backup' first to create a backup.");
            System.exit(1);
        }
        if (!Files.isReadable(backupPath)) {
            System.err.println("✗ Backup file is not readable: " + backupPath.toAbsolutePath());
            System.exit(1);
        }

        long fileSize = Files.size(backupPath);
        String host     = DbConnection.getHost();
        String port     = DbConnection.getPort();
        String db       = DbConnection.getDatabase();
        String user     = DbConnection.getUser();
        String password = DbConnection.getPassword();

        // ─── Safety confirmation ──────────────────────────────────────────
        System.out.println("═══════════════════════════════════════════════════");
        System.out.println("  PostgreSQL DBA — Restore Tool");
        System.out.println("═══════════════════════════════════════════════════");
        System.out.printf("  Backup file: %s%n", backupPath.toAbsolutePath());
        System.out.printf("  File size:   %s%n", humanSize(fileSize));
        System.out.printf("  Target DB:   %s@%s:%s/%s%n", user, host, port, db);
        System.out.println("───────────────────────────────────────────────────");
        System.out.println("  ⚠ WARNING: This will DROP and recreate objects in the target database.");
        System.out.println("  ⚠ Existing data in the target database will be replaced.");
        System.out.println("───────────────────────────────────────────────────");

        if (!confirmed) {
            System.out.println();
            System.out.println("  To proceed, re-run with the --confirm flag:");
            System.out.printf("  mvn exec:java -Dexec.mainClass=com.epsilon.dba.Restore \"%n");
            System.out.printf("      -Dexec.args=\"%s --confirm\"%n", backupFile);
            System.out.println();
            System.out.println("  No changes have been made.");
            System.exit(0);
        }

        System.out.println("  Confirmed. Starting restore...");

        // ─── Execute pg_restore ───────────────────────────────────────────
        long start = System.currentTimeMillis();

        ProcessBuilder pb = new ProcessBuilder(
            "pg_restore",
            "--host=" + host,
            "--port=" + port,
            "--username=" + user,
            "--dbname=" + db,
            "--clean",          // Drop objects before creating (idempotent restore)
            "--if-exists",      // Don't error if objects don't exist during clean step
            "--verbose",
            backupPath.toAbsolutePath().toString()
        );
        pb.environment().put("PGPASSWORD", password);
        pb.redirectErrorStream(true);

        Process process = pb.start();

        // Stream pg_restore output
        int restoreErrors = 0;
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                log.info("pg_restore: " + line);
                if (line.toLowerCase().contains("error") || line.toLowerCase().contains("failed")) {
                    System.out.println("  [WARN] " + line);
                    restoreErrors++;
                }
            }
        }

        int exitCode = process.waitFor();
        long elapsed = System.currentTimeMillis() - start;

        System.out.println("───────────────────────────────────────────────────");

        if (exitCode != 0) {
            System.out.printf("  ✗ pg_restore exited with code %d (%d error(s) noted).%n", exitCode, restoreErrors);
            System.out.println("  Review the output above. Some errors during --clean are expected");
            System.out.println("  (e.g., 'does not exist' errors when restoring to a fresh database).");
            System.out.println("  Running post-restore verification...");
        }

        // ─── Post-restore verification ────────────────────────────────────
        System.out.println();
        System.out.println("  RESTORE VERIFICATION");
        System.out.println("  ─────────────────────");
        verifyRestore(db);
        System.out.println();
        System.out.printf("  Duration: %.1f seconds%n", elapsed / 1000.0);
        System.out.println("═══════════════════════════════════════════════════");

        System.exit(exitCode == 0 || restoreErrors == 0 ? 0 : 1);
    }

    // ─── Verify the restored database ────────────────────────────────────
    private static void verifyRestore(String dbName) {
        try (Connection conn = DbConnection.getConnection()) {
            System.out.println("  ✓ Database connection: OK");

            String[] tables = {"categories","customers","products","orders","order_items","payments"};
            for (String t : tables) {
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + t)) {
                    rs.next();
                    System.out.printf("  ✓ %-16s %,d rows%n", t + ":", rs.getLong(1));
                } catch (SQLException e) {
                    System.out.printf("  ✗ %-16s Table not found or inaccessible%n", t + ":");
                }
            }

            // Check indexes exist
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                     "SELECT COUNT(*) FROM pg_indexes WHERE schemaname='public'")) {
                rs.next();
                System.out.printf("  ✓ Indexes:          %d found%n", rs.getLong(1));
            }

        } catch (SQLException e) {
            System.out.println("  ✗ Database connection FAILED after restore: " + e.getMessage());
            System.out.println("    This may indicate a serious restore problem.");
        }
    }

    private static void printUsage() {
        System.out.println("Usage:");
        System.out.println("  mvn exec:java -Dexec.mainClass=com.epsilon.dba.Restore \\");
        System.out.println("      -Dexec.args=\"<backup-file> [--confirm]\"");
        System.out.println();
        System.out.println("  <backup-file>  Path to the .dump file created by Backup.java");
        System.out.println("  --confirm      Required flag to actually perform the restore");
        System.out.println();
        System.out.println("Example:");
        System.out.println("  mvn exec:java -Dexec.mainClass=com.epsilon.dba.Restore \\");
        System.out.println("      -Dexec.args=\"backups/ecommerce_db_2026-08-20_162500.dump --confirm\"");
    }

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
