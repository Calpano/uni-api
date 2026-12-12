package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;

import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;

/**
 * An API with API-wide errors, for the adapter tests: {@code crash} throws, {@code missing} returns
 * {@code NOT_FOUND} with only a message, {@code odd} a code nothing declares.
 */
public class ApiErrorsExecutor implements IExecutor {

    public static final ApiDefinition DEF = api("errors", "1")
            .error(error("NOT_FOUND", "No such thing").httpStatus(404).exitCode(4).build())
            .error(error(StandardErrors.INTERNAL_ERROR, "Internal error").exitCode(3).build())
            .operation(operation("crash").result(result(stringType().build()).build()).build())
            .operation(operation("missing").param(single("name", stringType().build()).build()).build())
            .operation(operation("odd").build())
            .build();

    @Override
    public ApiDefinition definition() {
        return DEF;
    }

    @Override
    public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
        return switch (op.name()) {
            case "crash" -> throw new IllegalStateException("boom");
            case "missing" -> new ExecutionOutcome.Failure(error("NOT_FOUND", "No thing " + args.get("name")).build());
            default -> new ExecutionOutcome.Failure(error("ODD", "odd").httpStatus(418).exitCode(9).build());
        };
    }
}
