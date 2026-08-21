package com.epsilon.dba.database;

import com.epsilon.dba.config.DatabaseContext;
import com.epsilon.dba.config.DatabaseSourceType;
import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.sql.Connection;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Scanner;

public class DumpDatabaseLoader {

    public static DatabaseContext load(Scanner sc) {
        System.out.println("============================================================");
        System.out.println("LOAD POSTGRESQL DUMP");
        System.out.println("============================================================");
        System.out.println("Supported:");
        System.out.println("- .sql");
        System.out.println("- .dump");
        System.out.println("- .backup");
        System.out.print("\nEnter dump path:\n> ");
        
        String path = sc.nextLine().trim();
        File dumpFile = new File(path);
        
        if (!dumpFile.exists() || !dumpFile.isFile()) {
            System.out.println("Error: File does not exist or is not a valid file.");
            return null;
        }
        if (!path.endsWith(".sql") && !path.endsWith(".dump") && !path.endsWith(".backup")) {
            System.out.println("Error: Unsupported file extension.");
            return null;
        }

        String tempDbName = "dba_import_" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"));
        System.out.println("  Creating temporary database: " + tempDbName);

        // We use the configured default docker instance to create the temp database
        String host = EnvLoader.get("POSTGRES_HOST", "localhost");
        String port = EnvLoader.get("POSTGRES_PORT", "5432");
        String user = EnvLoader.get("POSTGRES_USER", "pgadmin");
        String password = EnvLoader.get("POSTGRES_PASSWORD", "");
        
        // Connect to default 'postgres' database to create the new one
        DatabaseContext tempCtx = new DatabaseContext(DatabaseSourceType.AUTO_GENERATED, host, port, "postgres", user);
        DbConnection.setActiveSessionPassword(password);
        DatabaseContext.setActiveContext(tempCtx);

        try (Connection conn = DbConnection.getConnection();
             Statement st = conn.createStatement()) {
            st.execute("CREATE DATABASE " + tempDbName);
        } catch (Exception e) {
            System.out.println("  ✗ Failed to create temporary database: " + e.getMessage());
            DbConnection.clearActiveSessionPassword();
            DatabaseContext.setActiveContext(null);
            return null;
        }

        System.out.println("  Restoring dump...");
        
        try {
            ProcessBuilder pb;
            if (path.endsWith(".sql")) {
                pb = new ProcessBuilder(
                    "psql",
                    "-h", host,
                    "-p", port,
                    "-U", user,
                    "-d", tempDbName,
                    "-f", dumpFile.getAbsolutePath()
                );
            } else {
                pb = new ProcessBuilder(
                    "pg_restore",
                    "-h", host,
                    "-p", port,
                    "-U", user,
                    "-d", tempDbName,
                    "--no-owner",
                    dumpFile.getAbsolutePath()
                );
            }
            pb.environment().put("PGPASSWORD", password);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.toLowerCase().contains("error") || line.toLowerCase().contains("fatal")) {
                        System.out.println("    " + line);
                    }
                }
            }
            p.waitFor();
        } catch (Exception e) {
            System.out.println("  ✗ Restore failed: " + e.getMessage());
            // Cleanup db
            try (Connection conn = DbConnection.getConnection();
                 Statement st = conn.createStatement()) {
                st.execute("DROP DATABASE " + tempDbName);
            } catch (Exception ignored) {}
            DbConnection.clearActiveSessionPassword();
            DatabaseContext.setActiveContext(null);
            return null;
        }

        System.out.println("  ✓ Dump restored successfully.");
        
        // Switch context to the new temporary DB
        DatabaseContext newCtx = new DatabaseContext(DatabaseSourceType.POSTGRES_DUMP, host, port, tempDbName, user);
        DatabaseContext.setActiveContext(newCtx);
        
        DatabaseProfiler.profile(newCtx);

        return newCtx;
    }
}
