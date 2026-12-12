package com.calpano.uniapi.validation;

import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ErrorCategory;
import com.calpano.uniapi.model.core.OperationError;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.function.Function;

/**
 * The error of a call whose arguments break the declaration: {@link StandardErrors#BAD_ARGUMENT}, category
 * {@link ErrorCategory#CLIENT_INPUT}, with the {@link #violations()}. HTTP status and exit code are left
 * null, so that {@link com.calpano.uniapi.model.core.ApiDefinition#resolveError} takes them from the
 * declaration of {@code BAD_ARGUMENT}: 400 and 2 unless the API says otherwise; {@link #resolvedBy} keeps
 * what it found.
 *
 * <p>The message lists the violations, one per line, after a count when there is more than one:
 * <pre>
 * 2 invalid arguments:
 * quantity: must be at least 1, got 0
 * order.items[2].plan: must be one of basic, pro; got "gold"
 * </pre>
 */
public final class ArgumentErrors implements OperationError {

    private final List<Violation> violations;
    private final String message;
    private final @Nullable Integer httpStatus;
    private final @Nullable Integer exitCode;

    /** The error for these violations, each named by its {@link Violation#path()}. */
    public ArgumentErrors(List<Violation> violations) {
        this(violations, ArgumentErrors::shown);
    }

    /**
     * Where a violation is, as REST and MCP name it: its {@link Violation#path()}; a key the caller sent that is no
     * parameter and no plain word quoted, so that its spaces show: {@code "tenant ": is not a parameter of user} (was
     * {@code tenant : …}). Decided 2026-12-12 (round-24 feedback).
     */
    public static String shown(Violation v) {
        String path = v.path();
        boolean key = v.path().equals(v.parameter()) && (v.rule().equals("unknown") || v.rule().equals("duplicate"));
        return key && !PLAIN.matcher(path).matches() ? ArgumentValidator.showWord(path) : path;
    }

    private static final java.util.regex.Pattern PLAIN = java.util.regex.Pattern.compile("[A-Za-z_$#][A-Za-z0-9_$-]*");

    /**
     * The error for these violations, each named by {@code where}: the CLI names an option
     * ({@code --quantity}) where REST and MCP name the parameter.
     */
    public ArgumentErrors(List<Violation> violations, Function<Violation, String> where) {
        this(violations, message(List.copyOf(violations), where), null, null);
    }

    private ArgumentErrors(List<Violation> violations, String message, @Nullable Integer httpStatus,
                           @Nullable Integer exitCode) {
        if (violations.isEmpty()) throw new IllegalArgumentException("No violations");
        this.violations = List.copyOf(violations);
        this.message = message;
        this.httpStatus = httpStatus;
        this.exitCode = exitCode;
    }

    /**
     * These violations with the HTTP status and exit code of {@code resolved}, what
     * {@link com.calpano.uniapi.model.core.ApiDefinition#resolveError} made of this error: so that the
     * violations stay at hand and the codes are the declared ones.
     */
    public ArgumentErrors resolvedBy(OperationError resolved) {
        return new ArgumentErrors(violations, message, resolved.resolvedHttpStatus(), resolved.resolvedExitCode());
    }

    /** These violations, each named by {@code where}, with the same HTTP status and exit code. */
    public ArgumentErrors namedBy(Function<Violation, String> where) {
        return new ArgumentErrors(violations, message(violations, where), httpStatus, exitCode);
    }

    /** Other violations, each named by its {@link Violation#path()} ({@link #shown}), with the same HTTP status and exit code. */
    public ArgumentErrors withViolations(List<Violation> violations) {
        return new ArgumentErrors(violations, message(List.copyOf(violations), ArgumentErrors::shown), httpStatus, exitCode);
    }

    /** The violations, in the order the validator found them; at most {@link ArgumentValidator#MAX_VIOLATIONS}. */
    public List<Violation> violations() {
        return violations;
    }

    /**
     * One line per violation, {@code where: message}, after a count line when there is more than one; a
     * violation about several parameters names each by {@code where} ({@link Violation#line}).
     */
    public static String message(List<Violation> violations, Function<Violation, String> where) {
        StringBuilder sb = new StringBuilder();
        if (violations.size() > 1) {
            sb.append(violations.size());
            if (violations.size() >= ArgumentValidator.MAX_VIOLATIONS) sb.append(" or more");
            sb.append(" invalid arguments:");
        }
        for (Violation v : violations) {
            if (!sb.isEmpty()) sb.append('\n');
            if (v.aboutSeveral()) sb.append(v.line(p -> where.apply(new Violation(p, p, v.rule(), v.message()))));
            else sb.append(where.apply(v)).append(": ").append(v.message());
        }
        return sb.toString();
    }

    @Override public String code() { return StandardErrors.BAD_ARGUMENT.code(); }
    @Override public String message() { return message; }
    @Override public @Nullable Integer httpStatus() { return httpStatus; }
    @Override public @Nullable Integer exitCode() { return exitCode; }
    @Override public ErrorCategory category() { return ErrorCategory.CLIENT_INPUT; }

    @Override public String toString() {
        return "ArgumentErrors[" + message + "]";
    }
}
