package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;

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
}
