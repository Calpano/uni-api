package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.core.OperationError;

/**
 * Sealed return type of {@link IExecutor#execute}: either a successful value or an error.
 * <p>
 * {@code value} in {@link Success} is the raw Java object produced by the operation
 * (String, Number, Map, List, …). Callers cast or inspect it according to the
 * {@link com.calpano.uniapi.model.core.OperationResult#type()} declared in the definition.
 */
public sealed interface ExecutionOutcome permits ExecutionOutcome.Success, ExecutionOutcome.Failure {

    record Success(Object value) implements ExecutionOutcome {}

    record Failure(OperationError error) implements ExecutionOutcome {}
}
