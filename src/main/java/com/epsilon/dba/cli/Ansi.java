package com.epsilon.dba.cli;

/**
 * Ansi — ANSI escape code constants for terminal color output.
 *
 * <p>Respects the {@code --no-color} system property and the {@code NO_COLOR}
 * environment variable (https://no-color.org). When either is set, all color
 * methods return empty strings, making the entire CLI fully usable in plain
 * terminals and CI pipelines.</p>
 *
 * <p>Usage:
 * <pre>
 *   System.out.println(Ansi.green("SUCCESS"));
 *   System.out.println(Ansi.red("ERROR"));
 * </pre>
 * </p>
 */
public final class Ansi {

    // ─── Detect color support ─────────────────────────────────────────────
    public static final boolean ENABLED = detectColor();

    private static boolean detectColor() {
        // Respect --no-color system property
        if ("true".equalsIgnoreCase(System.getProperty("no-color"))) return false;
        if (System.getProperty("no.color") != null) return false;
        // Respect NO_COLOR env var (https://no-color.org)
        if (System.getenv("NO_COLOR") != null) return false;
        // Respect explicit opt-in property
        return !"false".equalsIgnoreCase(System.getProperty("ansi.color", "true"));
    }

    // ─── Raw codes ────────────────────────────────────────────────────────
    private static final String RESET  = "\u001B[0m";
    private static final String BOLD   = "\u001B[1m";
    private static final String DIM    = "\u001B[2m";

    private static final String FG_RED     = "\u001B[31m";
    private static final String FG_GREEN   = "\u001B[32m";
    private static final String FG_YELLOW  = "\u001B[33m";
    private static final String FG_BLUE    = "\u001B[34m";
    private static final String FG_MAGENTA = "\u001B[35m";
    private static final String FG_CYAN    = "\u001B[36m";
    private static final String FG_WHITE   = "\u001B[37m";
    private static final String FG_BRIGHT_WHITE = "\u001B[97m";

    // ─── Public API ───────────────────────────────────────────────────────
    public static String reset()  { return ENABLED ? RESET  : ""; }
    public static String bold()   { return ENABLED ? BOLD   : ""; }
    public static String dim()    { return ENABLED ? DIM    : ""; }

    public static String red(String text)     { return wrap(FG_RED,     text); }
    public static String green(String text)   { return wrap(FG_GREEN,   text); }
    public static String yellow(String text)  { return wrap(FG_YELLOW,  text); }
    public static String blue(String text)    { return wrap(FG_BLUE,    text); }
    public static String magenta(String text) { return wrap(FG_MAGENTA, text); }
    public static String cyan(String text)    { return wrap(FG_CYAN,    text); }
    public static String white(String text)   { return wrap(FG_WHITE,   text); }
    public static String bold(String text)    { return ENABLED ? BOLD + text + RESET : text; }
    public static String dim(String text)     { return ENABLED ? DIM  + text + RESET : text; }

    private static String wrap(String code, String text) {
        return ENABLED ? code + text + RESET : text;
    }

    private Ansi() {}
}
