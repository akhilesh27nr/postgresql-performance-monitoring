package com.epsilon.dba;

import com.epsilon.dba.cli.Ansi;
import com.epsilon.dba.cli.Printer;
import com.epsilon.dba.util.DbConnection;
import com.epsilon.dba.util.EnvLoader;

import java.sql.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * HealthChecker — PostgreSQL database health dashboard.
 *
 * <p>Queries live PostgreSQL statistics views and displays a formatted
 * health dashboard. Every metric is sourced from the database — nothing
 * is hardcoded or fabricated.</p>
 *
 * <p>Sources:
 * <ul>
 *   <li>pg_stat_database  — cache ratio, transactions, deadlocks</li>
 *   <li>pg_stat_activity  — connections, active/idle, long queries</li>
 *   <li>pg_database       — database size</li>
 *   <li>pg_stat_user_tables — dead tuples</li>
 *   <li>pg_postmaster_start_time — uptime</li>
 * </ul>
 * </p>
 */
public class HealthChecker {

    private static final int BOX_W = 58;
    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static void main(String[] args) throws Exception {
        EnvLoader.load();
        Printer.appHeader("1.0.0");
        run();
    }

    public static void run() {
        try (Connection conn = DbConnection.getConnection()) {
            printHealthDashboard(conn);
        } catch (SQLException e) {
            Printer.blank();
            Printer.fail("DATABASE CONNECTION FAILED");
            Printer.blank();
            System.out.printf("  %-12s : %s%n", "Host",     DbConnection.getHost());
            System.out.printf("  %-12s : %s%n", "Port",     DbConnection.getPort());
            System.out.printf("  %-12s : %s%n", "Database", DbConnection.getDatabase());
            Printer.blank();
            Printer.info("Possible causes:");
            Printer.info("  • PostgreSQL container is not running");
            Printer.info("  • Incorrect credentials in .env");
            Printer.info("  • Network or port issue");
            Printer.blank();
            Printer.info("Run: docker compose ps");
        }
    }

    static void printHealthDashboard(Connection conn) throws SQLException {
        String dbName   = DbConnection.getDatabase();
        String pgVersion= queryString(conn, "SELECT version()").split(" ")[1];
        String uptime   = queryString(conn,
            "SELECT COALESCE(to_char(NOW() - pg_postmaster_start_time(), 'DD\"d\" HH24\"h\" MI\"m\"'), 'N/A')");
        String dbSize   = queryString(conn,
            "SELECT pg_size_pretty(pg_database_size('" + dbName + "'))");

        // Connections
        long totalConns = queryLong(conn,
            "SELECT COUNT(*) FROM pg_stat_activity WHERE datname = '" + dbName + "'");
        long maxConns   = queryLong(conn, "SELECT setting::INT FROM pg_settings WHERE name='max_connections'");
        long activeQ    = queryLong(conn,
            "SELECT COUNT(*) FROM pg_stat_activity WHERE state='active' AND datname='" + dbName + "'");
        long idleInTx   = queryLong(conn,
            "SELECT COUNT(*) FROM pg_stat_activity WHERE state='idle in transaction' AND datname='" + dbName + "'");
        long longQ      = queryLong(conn,
            "SELECT COUNT(*) FROM pg_stat_activity WHERE state='active' AND datname='" + dbName +
            "' AND NOW() - query_start > INTERVAL '5 seconds'");
        long blockedQ   = queryLong(conn,
            "SELECT COUNT(*) FROM pg_stat_activity WHERE wait_event_type='Lock' AND datname='" + dbName + "'");

        // Cache hit ratio
        double cacheHit = queryDouble(conn,
            "SELECT CASE WHEN (blks_hit + blks_read) = 0 THEN 100.0 " +
            "ELSE ROUND(blks_hit::NUMERIC / (blks_hit + blks_read) * 100, 2) END " +
            "FROM pg_stat_database WHERE datname = '" + dbName + "'");

        // Transactions & deadlocks
        long commits    = queryLong(conn,
            "SELECT xact_commit   FROM pg_stat_database WHERE datname='" + dbName + "'");
        long rollbacks  = queryLong(conn,
            "SELECT xact_rollback FROM pg_stat_database WHERE datname='" + dbName + "'");
        long deadlocks  = queryLong(conn,
            "SELECT deadlocks     FROM pg_stat_database WHERE datname='" + dbName + "'");

        // Dead tuples
        long deadTuples = queryLong(conn,
            "SELECT COALESCE(SUM(n_dead_tup), 0) FROM pg_stat_user_tables");

        // Table row counts
        long tableCount = queryLong(conn,
            "SELECT COUNT(*) FROM information_schema.tables WHERE table_schema='public' AND table_type='BASE TABLE'");

        // Determine overall status
        boolean healthy = cacheHit >= 90 && blockedQ == 0 && longQ == 0;
        String overallStatus = healthy ? Ansi.green("HEALTHY") : Ansi.yellow("NEEDS ATTENTION");

        // ── Print dashboard ───────────────────────────────────────────────
        Printer.boxTop(BOX_W);
        Printer.boxRowCentered(Ansi.bold("DATABASE HEALTH"), BOX_W);
        Printer.boxMid(BOX_W);
        Printer.boxRow(Ansi.cyan("PostgreSQL  : ") + pgVersion, BOX_W);
        Printer.boxRow(Ansi.cyan("Database    : ") + dbName, BOX_W);
        Printer.boxRow(Ansi.cyan("Uptime      : ") + uptime, BOX_W);
        Printer.boxRow(Ansi.cyan("DB Size     : ") + dbSize, BOX_W);
        Printer.boxRow(Ansi.cyan("Tables      : ") + tableCount, BOX_W);
        Printer.boxMid(BOX_W);
        Printer.boxRow(Ansi.cyan("Connections : ") + totalConns + " / " + maxConns, BOX_W);
        Printer.boxRow(Ansi.cyan("Active Queries  : ") + activeQ, BOX_W);
        Printer.boxRow(Ansi.cyan("Idle In Txn     : ") + idleInTx, BOX_W);
        Printer.boxRow(Ansi.cyan("Long Queries    : ") + (longQ > 0 ? Ansi.yellow(String.valueOf(longQ)) : "0"), BOX_W);
        Printer.boxRow(Ansi.cyan("Blocked Queries : ") + (blockedQ > 0 ? Ansi.red(String.valueOf(blockedQ)) : "0"), BOX_W);
        Printer.boxMid(BOX_W);
        String cacheColor = cacheHit >= 95 ? Ansi.green(String.format("%.2f%%", cacheHit))
                          : cacheHit >= 80 ? Ansi.yellow(String.format("%.2f%%", cacheHit))
                                           : Ansi.red(String.format("%.2f%%", cacheHit));
        Printer.boxRow(Ansi.cyan("Cache Hit Ratio : ") + cacheColor, BOX_W);
        Printer.boxRow(Ansi.cyan("Commits         : ") + Printer.fmtL(commits), BOX_W);
        Printer.boxRow(Ansi.cyan("Rollbacks       : ") + Printer.fmtL(rollbacks), BOX_W);
        Printer.boxRow(Ansi.cyan("Deadlocks       : ") + (deadlocks > 0 ? Ansi.red(String.valueOf(deadlocks)) : "0"), BOX_W);
        Printer.boxRow(Ansi.cyan("Dead Tuples     : ") + (deadTuples > 10000 ? Ansi.yellow(Printer.fmtL(deadTuples)) : Printer.fmtL(deadTuples)), BOX_W);
        Printer.boxMid(BOX_W);
        Printer.boxRow(Ansi.cyan("Overall Status  : ") + overallStatus, BOX_W);
        Printer.boxBot(BOX_W);
        Printer.blank();

        if (deadTuples > 50000) {
            Printer.warn("High dead tuple count (" + Printer.fmtL(deadTuples) + "). Consider running VACUUM ANALYZE.");
        }
        if (cacheHit < 90) {
            Printer.warn("Cache hit ratio below 90%. Consider increasing shared_buffers.");
        }
        if (blockedQ > 0) {
            Printer.warn("Blocked queries detected! Run 'locks' to investigate.");
        }
    }

    // ─── Helpers ──────────────────────────────────────────────────────────
    static long queryLong(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getLong(1) : 0;
        }
    }

    static double queryDouble(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getDouble(1) : 0;
        }
    }

    static String queryString(Connection conn, String sql) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(sql)) {
            return rs.next() ? rs.getString(1) : "N/A";
        }
    }
}
