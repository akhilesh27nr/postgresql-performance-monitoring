package com.epsilon.dba.cli;

import java.util.stream.Collectors;

/**
 * Printer — Professional CLI formatting for the PostgreSQL DBA Toolkit.
 *
 * <p>All console output from DBA tools should go through this class to ensure
 * a consistent, professional visual language across every command.</p>
 *
 * <p>Visual conventions:
 * <ul>
 *   <li>╔/╠/╚ boxes for major sections and results</li>
 *   <li>─── section headers for sub-sections</li>
 *   <li>[✓] SUCCESS  (green)  — operation passed</li>
 *   <li>[✗] ERROR    (red)    — operation failed</li>
 *   <li>[!] WARNING  (yellow) — advisory</li>
 *   <li>[•] INFO     (cyan)   — informational</li>
 *   <li>[→] RUNNING  (blue)   — in progress</li>
 * </ul>
 * </p>
 */
public final class Printer {

    // ─── Box drawing characters ───────────────────────────────────────────
    public static final char TL = '╔', TR = '╗', BL = '╚', BR = '╝';
    public static final char ML = '╠', MR = '╣';
    public static final char H  = '═', V  = '║';
    public static final int  DEFAULT_WIDTH = 60;

    // ─── Status icons ─────────────────────────────────────────────────────
    public static final String OK      = Ansi.green("[✓]");
    public static final String FAIL    = Ansi.red("[✗]");
    public static final String WARN    = Ansi.yellow("[!]");
    public static final String INFO    = Ansi.cyan("[•]");
    public static final String RUNNING = Ansi.blue("[→]");

    // ─── Box drawing ──────────────────────────────────────────────────────

    /** Print a full-width top border. */
    public static void boxTop(int width) {
        System.out.println(TL + repeat(H, width - 2) + TR);
    }

    /** Print a full-width divider row. */
    public static void boxMid(int width) {
        System.out.println(ML + repeat(H, width - 2) + MR);
    }

    /** Print a full-width bottom border. */
    public static void boxBot(int width) {
        System.out.println(BL + repeat(H, width - 2) + BR);
    }

    /**
     * Print a box row with content padded to fit.
     * @param content Text to display inside the row (no colors for padding calculation)
     * @param width   Total width including the side borders
     */
    public static void boxRow(String content, int width) {
        int inner = width - 4; // 2 for borders, 2 for spaces
        // Strip ANSI for length calculation
        String stripped = stripAnsi(content);
        int padding = Math.max(0, inner - stripped.length());
        System.out.println(V + " " + content + " ".repeat(padding) + " " + V);
    }

    /** Print a blank box row. */
    public static void boxBlank(int width) {
        System.out.println(V + " ".repeat(width - 2) + V);
    }

    // ─── Convenience multi-line box ───────────────────────────────────────

    /**
     * Print a complete titled box with lines of content.
     * @param title  Header title (centered)
     * @param lines  Content lines (left-aligned with 1 space indent)
     * @param width  Total box width
     */
    public static void box(String title, String[] lines, int width) {
        boxTop(width);
        boxRowCentered(Ansi.bold(title), width);
        boxMid(width);
        for (String line : lines) {
            boxRow(line, width);
        }
        boxBot(width);
        System.out.println();
    }

    /** Print a centered row inside a box. */
    public static void boxRowCentered(String content, int width) {
        int inner = width - 4;
        String stripped = stripAnsi(content);
        int total = Math.max(0, inner - stripped.length());
        int leftPad  = total / 2;
        int rightPad = total - leftPad;
        System.out.println(V + " " + " ".repeat(leftPad) + content + " ".repeat(rightPad) + " " + V);
    }

    // ─── Section headers ──────────────────────────────────────────────────

    /** Print a plain section header. */
    public static void section(String title) {
        System.out.println();
        System.out.println(Ansi.bold(title));
        System.out.println(Ansi.dim(repeat('─', Math.min(title.length() + 4, DEFAULT_WIDTH))));
    }

    /** Print a section header with a fixed width separator. */
    public static void sectionW(String title, int width) {
        System.out.println();
        System.out.println(Ansi.bold(title));
        System.out.println(Ansi.dim(repeat('─', width)));
    }

    // ─── Status lines ─────────────────────────────────────────────────────

    public static void ok(String message)      { System.out.println(OK      + " " + message); }
    public static void fail(String message)    { System.out.println(FAIL    + " " + Ansi.red(message)); }
    public static void warn(String message)    { System.out.println(WARN    + " " + Ansi.yellow(message)); }
    public static void info(String message)    { System.out.println(INFO    + " " + message); }
    public static void running(String message) { System.out.println(RUNNING + " " + message); }

    /** Print a blank line. */
    public static void blank() { System.out.println(); }

    /** Print a plain key-value line aligned to a column. */
    public static void kv(String key, String value, int keyWidth) {
        System.out.printf("  %-" + keyWidth + "s : %s%n", key, value);
    }

    // ─── Application header ───────────────────────────────────────────────

    public static void appHeader(String version) {
        int w = 56;
        boxTop(w);
        boxRowCentered(Ansi.bold("PostgreSQL DBA Performance Toolkit"), w);
        boxRowCentered(Ansi.dim("v" + version + "  |  Java + JDBC + PostgreSQL 16"), w);
        boxBot(w);
    }

    // ─── Table formatter ──────────────────────────────────────────────────

    /**
     * Print a simple left-aligned table.
     * @param headers  Column header labels
     * @param rows     Array of rows (each row is a String array matching headers)
     * @param widths   Column widths
     */
    public static void table(String[] headers, String[][] rows, int[] widths) {
        // Header
        StringBuilder head = new StringBuilder("  ");
        StringBuilder sep  = new StringBuilder("  ");
        for (int i = 0; i < headers.length; i++) {
            head.append(String.format("%-" + widths[i] + "s  ", Ansi.bold(headers[i])));
            sep.append(repeat('─', widths[i])).append("  ");
        }
        System.out.println(head);
        System.out.println(sep);
        // Rows
        for (String[] row : rows) {
            StringBuilder line = new StringBuilder("  ");
            for (int i = 0; i < row.length && i < widths.length; i++) {
                line.append(String.format("%-" + widths[i] + "s  ", row[i]));
            }
            System.out.println(line);
        }
        System.out.println();
    }

    // ─── Helpers ──────────────────────────────────────────────────────────

    public static String repeat(char c, int n) {
        return String.valueOf(c).repeat(Math.max(0, n));
    }

    public static String repeat(String s, int n) {
        return s.repeat(Math.max(0, n));
    }

    /** Strip ANSI codes for length measurement. */
    public static String stripAnsi(String s) {
        return s == null ? "" : s.replaceAll("\u001B\\[[;\\d]*m", "");
    }

    /** Format a number with commas and 2 decimal places. */
    public static String fmt2(double d) { return String.format("%,.2f", d); }

    /** Format a long with commas. */
    public static String fmtL(long n) { return String.format("%,d", n); }

    /** Format a double with 1 decimal place. */
    public static String fmt1(double d) { return String.format("%,.1f", d); }

    private Printer() {}
}
