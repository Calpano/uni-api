package com.calpano.uniapi.executor;

import com.calpano.uniapi.validation.Validation;

import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;

import com.calpano.uniapi.model.ErrorLookup;
import com.calpano.uniapi.model.core.OperationError;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Executes operations declared in an {@link ApiDefinition}.
 *
 * <p>An executor owns a single {@link ApiDefinition} that describes the operations it can
 * handle. Callers look up the desired {@link Operation} from the definition and pass it together
 * with a map of resolved argument values to {@link #execute}.
 *
 * <p>Argument values are keyed by parameter name for named parameters, and by {@code "#0"},
 * {@code "#1"}, … for positional parameters.
 */
public interface IExecutor {

    /** Returns the API definition that describes all operations this executor can handle. */
    ApiDefinition definition();

    /**
     * Runs {@code operation} with the supplied arguments.
     *
     * <p>The adapters (REST, CLI, MCP) call it after they have filled in defaults and validated the arguments; a
     * direct call skips both. Call through {@link Executors#validated(IExecutor)} to get what an adapter would do.
     * Which arguments were filled in from defaults: {@link com.calpano.uniapi.validation.Arguments#given(Map)}.
     *
     * @param operation the operation to run (must originate from {@link #definition()})
     * @param args      resolved argument values keyed by parameter name / positional index string
     * @return {@link ExecutionOutcome.Success} with the produced value, or
     *         {@link ExecutionOutcome.Failure} with a structured error
     */
    ExecutionOutcome execute(Operation operation, Map<String, Object> args);

    /**
     * Runs {@code operation} for a caller who asked for its result in {@code format}, one of its
     * result's {@link com.calpano.uniapi.model.core.OperationResult#formats() formats}.
     *
     * <p>For a format uni-api renders ({@link ResultFormat.Producer#RENDERER}) return the value as
     * {@link #execute(Operation, Map)} does; the adapter renders it. For one the operation produces
     * ({@link ResultFormat.Producer#OPERATION}) return a {@code String} for text, or a {@code byte[]} or
     * {@code InputStream}. A {@link Rendered} is passed through as it is, whatever the format.
     *
     * <p>Override this only if the operation produces formats itself; by default the format is ignored.
     */
    default ExecutionOutcome execute(Operation operation, Map<String, Object> args, ResultFormat format) {
        return execute(operation, args);
    }

    /**
     * How the adapters (REST, CLI, MCP) check arguments before they call this executor; by default what
     * the definition says ({@link ApiDefinition#validation()}), else every rule. Return {@link Validation#LENIENT} for an API defined from a spec, whose model may say less
     * than the spec; {@link Validation#OFF} for an executor that checks for itself. See
     * {@link com.calpano.uniapi.validation.ArgumentValidator} and {@code doc/features/argument-validation.adoc}.
     */
    default Validation validation() {
        Validation declared = definition().validation();
        return declared != null ? declared : Validation.STRICT;
    }

    /**
     * Errors this executor raises itself on the client side, beyond what the API declares: backstart-mock's
     * {@code NOT_RUNNING} (exit 5) for a server that is not up, say. They are not part of the API, so they
     * appear in no OpenAPI document and no server's answer; the CLI lists them in help, and the adapters
     * resolve a returned error of such a code by them ({@link #resolveError}). The API's declaration of a
     * code wins over one here; one here wins over a standard error of the code, so that an executor can also
     * give {@code UNREACHABLE} another exit code. Empty by default.
     *
     * <p>A {@link RemoteRestExecutor} subclass or a wrapper around one declares here what it adds.
     * See {@code doc/features/api-wide-errors.adoc}.
     */
    default List<OperationError> clientErrors() {
        return List.of();
    }

    /**
     * Codes of {@link com.calpano.uniapi.model.StandardErrors standard errors} this executor never raises,
     * because it raises others of {@link #clientErrors()} instead: backstart-mock answers {@code NOT_RUNNING}
     * where {@link RemoteRestExecutor} would answer {@code UNREACHABLE}. The CLI's help leaves them out.
     * Empty by default.
     */
    default List<String> replacedErrors() {
        return List.of();
    }

    /**
     * The errors {@code operation} can end with through this executor: those of the definition
     * ({@link ApiDefinition#errorsOf}), with this executor's {@link #clientErrors()} and without its
     * {@link #replacedErrors()}.
     *
     * @param operation the operation, or null for the API as a whole
     */
    default List<OperationError> errorsOf(@Nullable Operation operation) {
        return ErrorLookup.errorsOf(ErrorLookup.levels(definition(), operation, clientErrors(), replacedErrors()));
    }

    /**
     * The raised error, with what it leaves null taken from the declaration of its code: as
     * {@link ApiDefinition#resolveError}, and also from this executor's {@link #clientErrors()}. Every adapter
     * resolves through this.
     *
     * @param operation the operation that raised it, or null when there is none
     */
    default OperationError resolveError(@Nullable Operation operation, OperationError raised) {
        if (clientErrors().isEmpty()) return definition().resolveError(operation, raised);
        return ErrorLookup.resolve(ErrorLookup.levels(definition(), operation, clientErrors(), List.of()), raised);
    }
}
