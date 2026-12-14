package com.calpano.uniapi.model;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.ErrorCategory;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.impl.core.OperationErrorImpl;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * uni-api's own error codes, the ones its adapters and {@code RemoteRestExecutor} raise. They apply to
 * every operation without being declared; an API or operation declares one of these codes only to change
 * its exit code or message, never its HTTP status (see {@link ApiDefinition#errorsOf}).
 *
 * <p>Override one with {@link ModelBuilder#error(OperationError, String)}:
 * {@code api(..).error(error(StandardErrors.INTERNAL_ERROR, "Internal error").exitCode(3).build())}.
 * See {@code doc/features/api-wide-errors.adoc}.
 */
public final class StandardErrors {

    private StandardErrors() {}

    /** REST and MCP: no operation of that name. */
    public static final OperationError UNKNOWN_OPERATION =
            of("UNKNOWN_OPERATION", "No operation of that name", 404, 2, ErrorCategory.NOT_FOUND);
    /** An argument is missing, of the wrong type, or invalid. */
    public static final OperationError BAD_ARGUMENT =
            of("BAD_ARGUMENT", "An argument is missing, of the wrong type, or invalid", 400, 2, ErrorCategory.CLIENT_INPUT);
    /** No format the caller accepts. */
    public static final OperationError NOT_ACCEPTABLE =
            of("NOT_ACCEPTABLE", "None of the formats the caller accepts", 406, 2, ErrorCategory.CLIENT_INPUT);
    /** The executor threw. */
    public static final OperationError INTERNAL_ERROR =
            of("INTERNAL_ERROR", "The operation failed unexpectedly", 500, 1, ErrorCategory.SERVER_ERROR);
    /** The result could not be written in the chosen format. */
    public static final OperationError RESULT_FORMAT =
            of("RESULT_FORMAT", "The result could not be written in the chosen format", 500, 1, ErrorCategory.SERVER_ERROR);
    /** {@code RemoteRestExecutor}: no answer from the server. */
    public static final OperationError UNREACHABLE =
            of("UNREACHABLE", "The server could not be reached", 503, 1, ErrorCategory.SERVICE_UNAVAILABLE);
    /** {@code RemoteRestExecutor}: an answer it cannot read. */
    public static final OperationError BAD_RESPONSE =
            of("BAD_RESPONSE", "The server's answer could not be read", 502, 1, ErrorCategory.SERVER_ERROR);

    /** All of them, in the order above: the codes that apply to every operation. */
    public static final List<OperationError> ALL = List.of(
            UNKNOWN_OPERATION, BAD_ARGUMENT, NOT_ACCEPTABLE, INTERNAL_ERROR, RESULT_FORMAT, UNREACHABLE, BAD_RESPONSE);

    /**
     * REST: a path no route takes, outside uni-api's own paths ({@code No route at GET /favicon.ico}). A code of
     * its own, so that it is never taken for a project's {@code NOT_FOUND}, which says "no such item".
     */
    public static final OperationError NO_ROUTE =
            of("NO_ROUTE", "No route at that path", 404, 1, ErrorCategory.NOT_FOUND);
    /** REST: a known path called with another method; the answer has {@code Allow}. */
    public static final OperationError METHOD_NOT_ALLOWED =
            of("METHOD_NOT_ALLOWED", "The path does not take that method", 405, 2, ErrorCategory.CLIENT_INPUT);

    /**
     * REST and MCP over HTTP: a request from a web page of another site ({@code Origin}), refused before any
     * operation runs, so that a page in the user's browser cannot call a server on the user's machine. See
     * {@code com.calpano.uniapi.adapter.CrossSiteGuard}. Decided 2026-12-11 (round-9 feedback).
     */
    public static final OperationError FORBIDDEN_ORIGIN =
            of("FORBIDDEN_ORIGIN", "Requests from a page of that origin are not allowed", 403, 1, ErrorCategory.FORBIDDEN);
    /**
     * REST and MCP over HTTP: a request that reached the server over the loopback interface by a name that is not
     * a loopback name, as a page whose DNS name was rebound to 127.0.0.1 sends it. Decided 2026-12-11 (round-9
     * feedback).
     */
    public static final OperationError FORBIDDEN_HOST =
            of("FORBIDDEN_HOST", "Requests to that host name are not allowed", 403, 1, ErrorCategory.FORBIDDEN);
    /**
     * REST ({@code POST /api/operations/{name}}) and MCP over HTTP: a body that is not declared
     * {@code application/json}; a browser must ask before it sends that type cross-site, a {@code text/plain} body it
     * sends without asking. Decided 2026-12-11 (round-9 feedback).
     */
    public static final OperationError UNSUPPORTED_MEDIA_TYPE =
            of("UNSUPPORTED_MEDIA_TYPE", "The body must be application/json", 415, 2, ErrorCategory.CLIENT_INPUT);

    /**
     * The codes the REST server answers about a route or a request rather than an operation: {@link #NO_ROUTE},
     * {@link #METHOD_NOT_ALLOWED}, and since round 9 {@link #FORBIDDEN_ORIGIN}, {@link #FORBIDDEN_HOST} and
     * {@link #UNSUPPORTED_MEDIA_TYPE}. They are not in {@link #ALL}, since no operation raises them, but they are
     * reserved as those are: {@link #byCode} finds them, and {@code build()} rejects one declared with another
     * HTTP status.
     */
    public static final List<OperationError> ROUTES = List.of(NO_ROUTE, METHOD_NOT_ALLOWED, FORBIDDEN_ORIGIN,
            FORBIDDEN_HOST, UNSUPPORTED_MEDIA_TYPE);

    /**
     * CLI: an operation that changes state, run without {@code -y} ({@code --yes}) where no one can be asked: standard
     * input is no terminal, or the output is {@code --json}. Nothing ran. Decided 2026-12-14 (spec-cli).
     */
    public static final OperationError CONFIRMATION_REQUIRED =
            of("CONFIRMATION_REQUIRED", "The operation changes state; confirm it with -y (--yes)", 428, 2,
                    ErrorCategory.CLIENT_INPUT);
    /** CLI: the person answered no when asked before an operation that changes state. Nothing ran. */
    public static final OperationError DECLINED =
            of("DECLINED", "Not confirmed; nothing was changed", 409, 1, ErrorCategory.CLIENT_INPUT);

    /**
     * The codes only the CLI raises, about confirming an operation that changes state: {@link #CONFIRMATION_REQUIRED}
     * and {@link #DECLINED}. Not in {@link #ALL}; reserved as {@link #ROUTES} are.
     */
    public static final List<OperationError> CONFIRMATION = List.of(CONFIRMATION_REQUIRED, DECLINED);

    /**
     * {@link #BAD_ARGUMENT} with this message, for an executor that finds an argument wrong in a way the
     * declaration cannot say ("from must be before to"): status and exit code come from the declaration of
     * {@code BAD_ARGUMENT}, 400 and 2 unless the API changes them. See {@code ExecutionOutcome.badArgument}.
     */
    public static OperationError badArgument(String message) {
        return new OperationErrorImpl(BAD_ARGUMENT.code(), message, null, null, null);
    }

    /** The standard error with this code, of {@link #ALL}, {@link #ROUTES} or {@link #CONFIRMATION}, or null. */
    public static @Nullable OperationError byCode(String code) {
        for (OperationError e : ALL) if (e.code().equals(code)) return e;
        for (OperationError e : ROUTES) if (e.code().equals(code)) return e;
        for (OperationError e : CONFIRMATION) if (e.code().equals(code)) return e;
        return null;
    }

    /** Whether this is the code of a standard error, of {@link #ALL}, {@link #ROUTES} or {@link #CONFIRMATION}: a reserved code. */
    public static boolean isStandard(String code) {
        return byCode(code) != null;
    }

    private static OperationError of(String code, String message, int status, int exit, ErrorCategory category) {
        return new OperationErrorImpl(code, message, status, exit, category);
    }
}
