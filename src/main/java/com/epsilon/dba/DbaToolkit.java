package com.epsilon.dba;

import com.epsilon.dba.advisor.QueryAdvisor;
import com.epsilon.dba.cli.Ansi;
import com.epsilon.dba.cli.Printer;
import com.epsilon.dba.config.DatabaseContext;
import com.epsilon.dba.database.DatabaseSourceSelector;
import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;

import java.util.*;

/**
 * DbaToolkit — Main CLI entrypoint for the PostgreSQL DBA Performance Toolkit.
 *
 * <p>Supports two modes:</p>
 *
 * <p><b>Interactive menu mode</b> (no arguments):
 * <pre>
 *   .\mvnw.cmd exec:java "-Dexec.mainClass=com.epsilon.dba.DbaToolkit"
 * </pre>
 * </p>
 *
 * <p><b>Direct command mode</b>:
 * <pre>
 *   .\mvnw.cmd exec:java "-Dexec.mainClass=com.epsilon.dba.DbaToolkit" "-Dexec.args=health"
 *   .\mvnw.cmd exec:java "-Dexec.mainClass=com.epsilon.dba.DbaToolkit" "-Dexec.args=benchmark"
 *   .\mvnw.cmd exec:java "-Dexec.mainClass=com.epsilon.dba.DbaToolkit" "-Dexec.args=validate"
 *   .\mvnw.cmd exec:java "-Dexec.mainClass=com.epsilon.dba.DbaToolkit" "-Dexec.args=--help"
 * </pre>
 * </p>
 *
 * <p>Global flags:
 * <ul>
 *   <li>{@code --no-color}   Disable ANSI colors</li>
 *   <li>{@code --version}    Print version and exit</li>
 *   <li>{@code --help / -h}  Print usage and exit</li>
 * </ul>
 * </p>
 */
public class DbaToolkit {

    static final String VERSION = "1.0.0";

    public static void main(String[] args) throws Exception {
        // ── Process global flags before anything else ────────────────────
        List<String> argList = new ArrayList<>(Arrays.asList(args));

        if (argList.contains("--no-color") || argList.contains("--no_color")) {
            System.setProperty("ansi.color", "false");
            argList.removeIf(a -> a.equals("--no-color") || a.equals("--no_color"));
        }

        if (argList.contains("--version") || argList.contains("-v")) {
            System.out.println("PostgreSQL DBA Performance Toolkit v" + VERSION);
            System.exit(0);
        }

        if (argList.contains("--help") || argList.contains("-h") || argList.contains("help")) {
            printHelp();
            System.exit(0);
        }

        // ── Load environment ──────────────────────────────────────────────
        EnvLoader.load();

        // ── Dispatch ──────────────────────────────────────────────────────
        if (!argList.isEmpty()) {
            // Direct command mode
            String cmd = argList.get(0).toLowerCase();
            dispatch(cmd, argList);
        } else {
            // Interactive menu mode
            runInteractiveMenu();
        }
    }

    // ─── Interactive menu ─────────────────────────────────────────────────

    static void runInteractiveMenu() throws Exception {
        Scanner sc = new Scanner(System.in);
        DatabaseContext ctx = DatabaseSourceSelector.selectSource(sc);
        while (true) {
            Printer.blank();
            printMenu(ctx);
            System.out.print("  Select option: ");
            String input = sc.nextLine().trim();
            Printer.blank();

            switch (input) {
                case "1"  -> HealthChecker.run();
                case "2"  -> GenerateData.main(new String[]{});
                case "3"  -> ValidateData.main(new String[]{});
                case "4"  -> QueryBenchmark.main(new String[]{});
                case "5"  -> PerformanceMonitor.main(new String[]{});
                case "6"  -> IndexAnalyzer.run();
                case "7"  -> runLocks();
                case "8"  -> Backup.main(new String[]{});
                case "9"  -> {
                    System.out.print("  Backup file path: ");
                    String file = sc.nextLine().trim();
                    System.out.print("  Type RESTORE to confirm: ");
                    String confirm = sc.nextLine().trim();
                    if ("RESTORE".equals(confirm)) {
                        Restore.main(new String[]{file, "--confirm"});
                    } else {
                        Printer.warn("Restore cancelled — confirmation not given.");
                    }
                }
                case "10" -> runTests();
                case "11" -> ReportGenerator.generate();
                case "12" -> QueryAdvisor.run(sc);
                case "0"  -> {
                    if (ctx != null && ctx.isTemporary()) {
                        System.out.println("============================================================");
                        System.out.println("TEMPORARY DATABASE");
                        System.out.println(ctx.getDatabaseName());
                        System.out.println("This database was created from the imported dump.");
                        System.out.println("Delete temporary database?");
                        System.out.println("[Y] Yes");
                        System.out.println("[N] Keep");
                        System.out.println("============================================================");
                        System.out.print("> ");
                        String del = sc.nextLine().trim();
                        if (del.equalsIgnoreCase("Y")) {
                            System.out.println("Cleaning up temporary database...");
                            try {
                                DbConnection.clearActiveSessionPassword();
                                DatabaseContext.setActiveContext(null);
                                // Connect to default postgres to drop
                                String host = EnvLoader.get("POSTGRES_HOST", "localhost");
                                String port = EnvLoader.get("POSTGRES_PORT", "5432");
                                String user = EnvLoader.get("POSTGRES_USER", "pgadmin");
                                String password = EnvLoader.get("POSTGRES_PASSWORD", "");
                                
                                DatabaseContext tempCtx = new DatabaseContext(com.epsilon.dba.config.DatabaseSourceType.AUTO_GENERATED, host, port, "postgres", user);
                                DbConnection.setActiveSessionPassword(password);
                                DatabaseContext.setActiveContext(tempCtx);

                                try (var conn = DbConnection.getConnection();
                                     var st = conn.createStatement()) {
                                    st.execute("DROP DATABASE " + ctx.getDatabaseName());
                                    System.out.println("Cleanup successful.");
                                }
                            } catch (Exception e) {
                                System.out.println("Failed to clean up: " + e.getMessage());
                            }
                        }
                    }
                    Printer.info("Goodbye.");
                    System.exit(0);
                }
                default -> Printer.warn("Invalid option. Enter 0–12.");
            }
        }
    }

    static void printMenu(DatabaseContext ctx) {
        int w = 56;
        Printer.boxTop(w);
        Printer.boxRowCentered(Ansi.bold("PostgreSQL DBA PERFORMANCE TOOLKIT"), w);
        Printer.boxRowCentered(Ansi.dim("v" + VERSION), w);
        Printer.boxMid(w);
        if (ctx != null) {
            Printer.boxRow("Active Database: " + ctx.getDatabaseName(), w);
            Printer.boxRow("Source: " + ctx.getSourceType(), w);
            Printer.boxRow("Mode: " + ctx.getSafetyMode(), w);
            Printer.boxRow("Database Size: " + (ctx.getDatabaseSize() != null ? ctx.getDatabaseSize() : "Unknown"), w);
            String pgVersion = ctx.getPostgresVersion() != null ? ctx.getPostgresVersion().split(",")[0] : "Unknown";
            Printer.boxRow("PostgreSQL: " + pgVersion, w);
            Printer.boxMid(w);
        }
        Printer.boxRow(Ansi.cyan(" 1.") + "  Database Health",           w);
        Printer.boxRow(Ansi.cyan(" 2.") + "  Generate Test Data",        w);
        Printer.boxRow(Ansi.cyan(" 3.") + "  Validate Database",         w);
        Printer.boxRow(Ansi.cyan(" 4.") + "  Run Query Benchmark",       w);
        Printer.boxRow(Ansi.cyan(" 5.") + "  Monitor Database Activity", w);
        Printer.boxRow(Ansi.cyan(" 6.") + "  Analyze Index Usage",       w);
        Printer.boxRow(Ansi.cyan(" 7.") + "  Inspect Locks & Blocking",  w);
        Printer.boxRow(Ansi.cyan(" 8.") + "  Backup Database",           w);
        Printer.boxRow(Ansi.cyan(" 9.") + "  Restore Database",          w);
        Printer.boxRow(Ansi.cyan("10.") + "  Run Test Suite",            w);
        Printer.boxRow(Ansi.cyan("11.") + "  Generate Performance Report",w);
        Printer.boxRow(Ansi.cyan("12.") + "  Query Advisor",              w);
        Printer.boxRow(Ansi.cyan(" 0.") + "  Exit",                      w);
        Printer.boxBot(w);
    }

    // ─── Direct command dispatch ──────────────────────────────────────────

    static void dispatch(String cmd, List<String> args) throws Exception {
        switch (cmd) {
            case "health"    -> HealthChecker.run();
            case "generate"  -> GenerateData.main(args.subList(1, args.size()).toArray(new String[0]));
            case "validate"  -> ValidateData.main(new String[]{});
            case "benchmark" -> QueryBenchmark.main(new String[]{});
            case "monitor"   -> PerformanceMonitor.main(new String[]{});
            case "indexes"   -> IndexAnalyzer.run();
            case "locks"     -> runLocks();
            case "backup"    -> Backup.main(new String[]{});
            case "restore"   -> {
                if (args.size() < 2) {
                    Printer.fail("Usage: restore <backup-file>");
                    System.exit(1);
                }
                Printer.warn("DESTRUCTIVE OPERATION: restore will overwrite database state.");
                Printer.warn("Re-run with flag --confirm to proceed:");
                Printer.info("  dba-tool restore " + args.get(1) + " --confirm");
                if (args.contains("--confirm")) {
                    Restore.main(new String[]{args.get(1), "--confirm"});
                }
            }
            case "test"      -> runTests();
            case "report"    -> ReportGenerator.generate();
            case "advisor"   -> QueryAdvisor.run(new Scanner(System.in));
            default -> {
                Printer.fail("Unknown command: " + cmd);
                Printer.blank();
                printHelp();
                System.exit(1);
            }
        }
    }

    // ─── Locks screen ─────────────────────────────────────────────────────

    static void runLocks() {
        try (var conn = DbConnection.getConnection()) {
            Printer.section("LOCKS & BLOCKING SESSIONS");

            String sql = """
                SELECT
                    blocked.pid          AS blocked_pid,
                    blocked.query        AS blocked_query,
                    blocked.state        AS blocked_state,
                    blocking.pid         AS blocking_pid,
                    blocking.query       AS blocking_query,
                    blocking.state       AS blocking_state,
                    now() - blocked.query_start AS wait_duration
                FROM pg_stat_activity blocked
                JOIN pg_stat_activity blocking
                    ON blocking.pid = ANY(pg_blocking_pids(blocked.pid))
                WHERE cardinality(pg_blocking_pids(blocked.pid)) > 0
                ORDER BY wait_duration DESC
                """;

            try (var st = conn.createStatement(); var rs = st.executeQuery(sql)) {
                boolean found = false;
                while (rs.next()) {
                    found = true;
                    System.out.printf("  Blocked PID  : %d%n",   rs.getInt("blocked_pid"));
                    System.out.printf("  Blocked by   : %d%n",   rs.getInt("blocking_pid"));
                    System.out.printf("  Wait Duration: %s%n",   rs.getString("wait_duration"));
                    System.out.printf("  Blocked Query: %.80s%n", rs.getString("blocked_query"));
                    Printer.blank();
                }
                if (!found) {
                    Printer.ok("No blocking sessions detected.");
                } else {
                    Printer.warn("Blocking sessions found! Consider investigating long-running transactions.");
                }
            }

            // Active locks summary
            Printer.section("LOCK SUMMARY (by type)");
            String lockSql = """
                SELECT locktype, mode, COUNT(*) AS cnt
                FROM pg_locks
                WHERE database = (SELECT oid FROM pg_database WHERE datname = current_database())
                GROUP BY locktype, mode
                ORDER BY cnt DESC
                LIMIT 15
                """;
            try (var st = conn.createStatement(); var rs = st.executeQuery(lockSql)) {
                System.out.printf("  %-25s  %-30s  %s%n", "Lock Type", "Mode", "Count");
                System.out.println("  " + "-".repeat(70));
                while (rs.next()) {
                    System.out.printf("  %-25s  %-30s  %,d%n",
                        rs.getString("locktype"), rs.getString("mode"), rs.getLong("cnt"));
                }
            }
            Printer.blank();

        } catch (Exception e) {
            Printer.fail("Lock inspection failed: " + e.getMessage());
        }
    }

    // ─── Run tests via Maven ─────────────────────────────────────────────

    static void runTests() throws Exception {
        Printer.running("Launching integration test suite...");
        Printer.info("Run: .\\mvnw.cmd test");
        Printer.blank();

        // Detect OS
        boolean isWindows = System.getProperty("os.name").toLowerCase().contains("win");
        ProcessBuilder pb = isWindows
            ? new ProcessBuilder("cmd", "/c", "mvnw.cmd", "test")
            : new ProcessBuilder("./mvnw", "test");
        pb.directory(new java.io.File("."));
        pb.redirectErrorStream(true);
        Process p = pb.start();

        try (var reader = new java.io.BufferedReader(new java.io.InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = reader.readLine()) != null) {
                // Pass through Maven's test output
                if (line.contains("ERROR") || line.contains("FAILED")) {
                    System.out.println(Ansi.red(line));
                } else if (line.contains("BUILD SUCCESS") || line.contains("Tests run") || line.contains("OK")) {
                    System.out.println(Ansi.green(line));
                } else {
                    System.out.println(line);
                }
            }
        }

        int exitCode = p.waitFor();
        Printer.blank();
        if (exitCode == 0) {
            Printer.ok("All tests passed.");
        } else {
            Printer.fail("Test suite failed (exit code " + exitCode + ").");
            System.exit(1);
        }
    }

    // ─── Help screen ──────────────────────────────────────────────────────

    static void printHelp() {
        System.out.println();
        System.out.println(Ansi.bold("PostgreSQL DBA Performance Toolkit  v" + VERSION));
        System.out.println();
        System.out.println("Usage:");
        System.out.println("  .\\mvnw.cmd exec:java \"-Dexec.mainClass=com.epsilon.dba.DbaToolkit\"");
        System.out.println("  .\\mvnw.cmd exec:java \"-Dexec.mainClass=com.epsilon.dba.DbaToolkit\" \"-Dexec.args=<command>\"");
        System.out.println();
        System.out.println(Ansi.bold("Commands:"));
        String[][] cmds = {
            {"health",    "Show live database health dashboard"},
            {"generate",  "Generate benchmark dataset (uses DATA_SCALE env var)"},
            {"validate",  "Run 18-point database integrity validation"},
            {"benchmark", "Run 5 controlled before/after query benchmarks"},
            {"monitor",   "Show database activity monitor (pg_stat_activity, pg_locks)"},
            {"indexes",   "Analyze index usage and flag unused indexes"},
            {"locks",     "Inspect current locks and blocking sessions"},
            {"backup",    "Create pg_dump backup of the database"},
            {"restore",   "Restore database from backup (requires --confirm)"},
            {"test",      "Run JUnit integration test suite"},
            {"report",    "Generate full DBA performance report (all sections)"},
        };
        for (String[] c : cmds) {
            System.out.printf("  %-12s  %s%n", Ansi.cyan(c[0]), c[1]);
        }
        System.out.println();
        System.out.println(Ansi.bold("Global options:"));
        System.out.println("  --no-color   Disable ANSI color output");
        System.out.println("  --version    Print version");
        System.out.println("  --help       Print this help");
        System.out.println();
        System.out.println(Ansi.bold("Examples:"));
        System.out.println("  .\\mvnw.cmd exec:java \"-Dexec.mainClass=com.epsilon.dba.DbaToolkit\" \"-Dexec.args=health\"");
        System.out.println("  .\\mvnw.cmd exec:java \"-Dexec.mainClass=com.epsilon.dba.DbaToolkit\" \"-Dexec.args=benchmark --no-color\"");
        System.out.println("  .\\mvnw.cmd exec:java \"-Dexec.mainClass=com.epsilon.dba.DbaToolkit\" \"-Dexec.args=report\"");
        System.out.println();
    }
}
