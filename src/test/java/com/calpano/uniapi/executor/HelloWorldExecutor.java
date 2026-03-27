package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.ModelBuilder2;
import com.calpano.uniapi.model.ParamBuilder;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;

import java.util.Map;

/**
 * Minimal {@link IExecutor} that demonstrates the executor contract.
 *
 * <p>Exposes a single operation {@code "greet"} with one optional {@code name} parameter.
 * Returns {@code "Hello, <name>!"} (defaults to {@code "World"} when {@code name} is absent).
 * Any other operation name yields an {@code UNKNOWN_OPERATION} error.
 */
public class HelloWorldExecutor implements IExecutor {

    public static final String OP_GREET       = "greet";
    public static final String PARAM_NAME     = "name";
    public static final String ERR_UNKNOWN_OP = "UNKNOWN_OPERATION";

    private final ApiDefinition definition;
    private final Operation     greetOperation;

    public HelloWorldExecutor() {
        greetOperation = ModelBuilder2.operation(OP_GREET)
                .description("Returns a personalised greeting")
                .param(ParamBuilder.single(PARAM_NAME, ParamBuilder.stringType().build())
                        .description("Name to greet (defaults to \"World\")")
                        .build())
                .result(ModelBuilder2.result(ParamBuilder.stringType().build())
                        .contentType("text/plain")
                        .build())
                .error(ModelBuilder2.error(ERR_UNKNOWN_OP, "No such operation")
                        .exitCode(1).build())
                .build();

        definition = ModelBuilder2.api("hello-world", "1.0")
                .description("Hello World demo API")
                .operation(greetOperation)
                .build();
    }

    @Override
    public ApiDefinition definition() {
        return definition;
    }

    /** Convenience accessor so tests can retrieve the greet operation without traversing the tree. */
    public Operation greetOperation() {
        return greetOperation;
    }

    @Override
    public ExecutionOutcome execute(Operation operation, Map<String, Object> args) {
        return switch (operation.name()) {
            case OP_GREET -> greet(args);
            default       -> failure("No operation named '" + operation.name() + "'");
        };
    }

    // ── private helpers ───────────────────────────────────────────────────────

    private ExecutionOutcome greet(Map<String, Object> args) {
        String name = args.getOrDefault(PARAM_NAME, "World").toString();
        return new ExecutionOutcome.Success("Hello, " + name + "!");
    }

    private ExecutionOutcome failure(String message) {
        OperationError error = ModelBuilder2.error(ERR_UNKNOWN_OP, message)
                .exitCode(1).build();
        return new ExecutionOutcome.Failure(error);
    }
}
