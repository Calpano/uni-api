package com.calpano.uniapi.validation;

import java.util.Map;

/**
 * Arguments that came from a transport that has only text, the CLI: {@code "5"} for an integer, JSON text
 * for an object. The CLI hands the executor its arguments in this map, so that an executor that sends them
 * on in JSON, as {@link com.calpano.uniapi.executor.RemoteRestExecutor} does, knows to turn the text forms
 * into the JSON values they stand for ({@link TextForms#toJson}). Arguments in any other map are JSON values
 * already and are sent as they are.
 *
 * <p>It is an ordinary {@code Map}; an executor that reads arguments need not know it. A wrapping executor
 * that copies the arguments keeps the mark with {@link #of(Map)}, which also keeps the keys filled in from
 * defaults ({@link ArgumentMap#defaulted()}).
 */
public final class TextArguments extends ArgumentMap {

    /** Whether the caller asked for no informational output ({@code -q}, {@code --quiet}); errors are still shown. */
    private boolean quiet;

    public TextArguments(Map<String, ?> args) {
        super(args);
        if (args instanceof TextArguments text) quiet = text.quiet;
    }

    /** These arguments, marked as given with {@code --quiet} or not. */
    public TextArguments quiet(boolean quiet) {
        this.quiet = quiet;
        return this;
    }

    /**
     * Whether the CLI was given {@code -q} ({@code --quiet}): an executor that writes progress or notes of its own
     * to standard error leaves them out. Errors and the result are written as ever.
     */
    public static boolean isQuiet(Map<String, ?> args) {
        return args instanceof TextArguments text && text.quiet;
    }

    /** A copy of {@code args}, marked as text, with its defaulted keys where it has them. */
    public static TextArguments of(Map<String, ?> args) {
        return new TextArguments(args);
    }

    /** Whether these arguments came from a text transport. */
    public static boolean isText(Map<String, ?> args) {
        return args instanceof TextArguments;
    }
}
