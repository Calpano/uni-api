package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.validation.ArgumentErrors;
import com.calpano.uniapi.validation.ArgumentValidator;
import com.calpano.uniapi.validation.Arguments;
import com.calpano.uniapi.validation.TextArguments;
import com.calpano.uniapi.validation.Validation;
import com.calpano.uniapi.validation.Violation;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * Helpers around {@link IExecutor}.
 *
 * <p>{@link #validated(IExecutor)} runs an executor as the adapters (REST, CLI, MCP) do, for tests and for
 * Java code that calls an executor directly:
 * <pre>{@code
 * IExecutor shop = Executors.validated(new ShopExecutor());
 * ExecutionOutcome outcome = shop.execute(grant, Map.of("user", "ann", "quantity", 0));
 * // Failure(ArgumentErrors: quantity: must be at least 1, got 0), exit code 2, as the CLI would
 * }</pre>
 */
public final class Executors {

    private Executors() {}

    /**
     * The executor as an adapter runs it: each call's arguments go through {@link Arguments#prepare} and
     * {@link ArgumentValidator#check} in the executor's {@link IExecutor#validation()} mode, then to the
     * executor; an exception it throws becomes {@code INTERNAL_ERROR}; every failure is resolved by
     * {@link IExecutor#resolveError}, so that its HTTP status and exit code are the declared ones. A violation
     * is an {@link ArgumentErrors}, as the adapters raise it, with the resolved status and exit code.
     *
     * <p>Arguments count as JSON values, as from a JSON body or MCP; a {@link TextArguments} map counts as text,
     * as from the CLI ({@code "5"} for an integer). Plain {@link IExecutor#execute} calls are not validated;
     * this is how to get the adapters' verdict without an adapter.
     */
    public static IExecutor validated(IExecutor executor) {
        return executor instanceof Validated ? executor : new Validated(executor);
    }

    /** See {@link #validated(IExecutor)}. */
    private record Validated(IExecutor delegate) implements IExecutor {

        @Override public ApiDefinition definition() { return delegate.definition(); }
        @Override public Validation validation() { return delegate.validation(); }
        @Override public List<OperationError> clientErrors() { return delegate.clientErrors(); }
        @Override public List<String> replacedErrors() { return delegate.replacedErrors(); }
        @Override public OperationError resolveError(@Nullable Operation operation, OperationError raised) {
            return delegate.resolveError(operation, raised);
        }

        @Override
        public ExecutionOutcome execute(Operation operation, Map<String, Object> args) {
            return run(operation, args, null);
        }

        @Override
        public ExecutionOutcome execute(Operation operation, Map<String, Object> args, ResultFormat format) {
            return run(operation, args, format);
        }

        private ExecutionOutcome run(Operation op, Map<String, Object> given, @Nullable ResultFormat format) {
            ApiDefinition def = delegate.definition();
            Validation mode = delegate.validation();
            boolean text = TextArguments.isText(given);
            Map<String, Object> args = Arguments.prepare(def, op, given, mode, key -> text);
            List<Violation> violations = ArgumentValidator.check(def, op, args, mode, key -> text);
            if (!violations.isEmpty()) return failure(op, new ArgumentErrors(violations));
            Map<String, Object> callArgs = text ? TextArguments.of(args) : args;
            ExecutionOutcome outcome;
            try {
                outcome = format != null ? delegate.execute(op, callArgs, format) : delegate.execute(op, callArgs);
            } catch (RuntimeException e) {
                return new ExecutionOutcome.Failure(delegate.resolveError(op, ModelBuilder.error(
                        StandardErrors.INTERNAL_ERROR.code(), op.name() + " failed: "
                                + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName())).build()));
            }
            if (outcome instanceof ExecutionOutcome.Failure(OperationError error))
                return failure(op, Arguments.markDefaults(error, callArgs));
            return outcome;
        }

        /** The error resolved; violations stay an {@link ArgumentErrors}, with the resolved codes. */
        private ExecutionOutcome.Failure failure(Operation op, OperationError error) {
            OperationError resolved = delegate.resolveError(op, error);
            return new ExecutionOutcome.Failure(error instanceof ArgumentErrors errors ? errors.resolvedBy(resolved) : resolved);
        }
    }
}
