package com.calpano.uniapi.adapter;

import java.io.InputStream;
import java.io.PrintStream;

/**
 * Standard input and output for a program whose output is its result: a CLI command, or an MCP server
 * on stdio. {@link #protect()} keeps the real standard output for the result and points
 * {@code System.out} at standard error, so that a stray print or log line cannot end up in the result
 * or break the MCP channel.
 *
 * <pre>{@code
 * public static void main(String[] args) {
 *     StdStreams std = StdStreams.protect();     // first, before anything can print
 *     IExecutor executor = ...;                   // may print or log: it goes to stderr
 *     System.exit(UniApiCliRunner.forSystem(executor, std).run(args));
 * }
 * }</pre>
 *
 * @param in       standard input
 * @param out      the real standard output, for the result
 * @param err      standard error
 * @param terminal whether standard output is a terminal
 */
public record StdStreams(InputStream in, PrintStream out, PrintStream err, boolean terminal) {

    private static StdStreams protectedStreams;

    /**
     * Keeps the real standard output and points {@code System.out} at standard error from now on.
     * Call it first in {@code main}. A second call returns the same streams.
     */
    public static synchronized StdStreams protect() {
        if (protectedStreams == null) {
            PrintStream out = System.out;
            boolean terminal = consoleIsTerminal();
            System.setOut(System.err);
            protectedStreams = new StdStreams(System.in, out, System.err, terminal);
        }
        return protectedStreams;
    }

    /** The streams as they are, without redirecting anything. */
    public static StdStreams system() {
        return protectedStreams != null ? protectedStreams
                : new StdStreams(System.in, System.out, System.err, consoleIsTerminal());
    }

    /**
     * Whether this JVM's standard input and output are a terminal: {@code System.console()}, and on Java 22 and later,
     * where {@code System.console()} is not null for redirected streams, also {@code Console.isTerminal()}. The CLI
     * refuses a result it cannot write whole where standard output is no terminal, and warns where it is (round-33
     * feedback), so this must not take a file for a terminal.
     */
    private static boolean consoleIsTerminal() {
        java.io.Console console = System.console();
        if (console == null) return false;
        try {
            return (Boolean) java.io.Console.class.getMethod("isTerminal").invoke(console);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return true;   // before Java 22, a console is a terminal
        }
    }
}
