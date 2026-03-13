package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.UniApiDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.google.common.truth.Truth.assertThat;

class HelloWorldExecutorTest {

    private HelloWorldExecutor executor;

    @BeforeEach
    void setUp() {
        executor = new HelloWorldExecutor();
    }

    // ── definition ────────────────────────────────────────────────────────────

    @Test void definition_hasExpectedApiName() {
        UniApiDefinition def = executor.definition();
        assertThat(def.name()).isEqualTo("hello-world");
        assertThat(def.version()).isEqualTo("1.0");
    }

    @Test void definition_exposesGreetOperation() {
        UniApiDefinition def = executor.definition();
        assertThat(def.operations()).hasSize(1);
        Operation op = def.operations().get(0);
        assertThat(op.name()).isEqualTo(HelloWorldExecutor.OP_GREET);
        assertThat(op.parameters()).hasSize(1);
        assertThat(op.parameters().get(0).name()).isEqualTo(HelloWorldExecutor.PARAM_NAME);
    }

    // ── greet ─────────────────────────────────────────────────────────────────

    @Test void greet_withName_returnsPersonalisedGreeting() {
        ExecutionOutcome result = executor.execute(executor.greetOperation(), Map.of("name", "Alice"));

        assertThat(result).isInstanceOf(ExecutionOutcome.Success.class);
        assertThat(((ExecutionOutcome.Success) result).value()).isEqualTo("Hello, Alice!");
    }

    @Test void greet_withoutName_defaultsToWorld() {
        ExecutionOutcome result = executor.execute(executor.greetOperation(), Map.of());

        assertThat(result).isInstanceOf(ExecutionOutcome.Success.class);
        assertThat(((ExecutionOutcome.Success) result).value()).isEqualTo("Hello, World!");
    }

    @Test void greet_withNumericName_convertsToString() {
        ExecutionOutcome result = executor.execute(executor.greetOperation(), Map.of("name", 42));

        assertThat(result).isInstanceOf(ExecutionOutcome.Success.class);
        assertThat(((ExecutionOutcome.Success) result).value()).isEqualTo("Hello, 42!");
    }

    // ── unknown operation ─────────────────────────────────────────────────────

    @Test void unknownOperation_returnsFailure() {
        // Build a fake operation not declared in the definition
        Operation unknown = com.calpano.uniapi.model.ModelBuilder.operation("nonexistent").result(
                com.calpano.uniapi.model.ModelBuilder.result(
                        com.calpano.uniapi.model.ModelBuilder.stringType().build()).build()).build();

        ExecutionOutcome result = executor.execute(unknown, Map.of());

        assertThat(result).isInstanceOf(ExecutionOutcome.Failure.class);
        ExecutionOutcome.Failure failure = (ExecutionOutcome.Failure) result;
        assertThat(failure.error().code()).isEqualTo(HelloWorldExecutor.ERR_UNKNOWN_OP);
        assertThat(failure.error().message()).contains("nonexistent");
        assertThat(failure.error().mcpIsError()).isTrue();
        assertThat(failure.error().exitCode()).hasValue(1);
    }

    // ── pattern matching convenience ──────────────────────────────────────────

    @Test void outcomeCanBePatternMatched() {
        ExecutionOutcome outcome = executor.execute(executor.greetOperation(), Map.of("name", "Bob"));

        String display = switch (outcome) {
            case ExecutionOutcome.Success s -> "OK: " + s.value();
            case ExecutionOutcome.Failure f -> "ERR: " + f.error().message();
        };

        assertThat(display).isEqualTo("OK: Hello, Bob!");
    }
}
