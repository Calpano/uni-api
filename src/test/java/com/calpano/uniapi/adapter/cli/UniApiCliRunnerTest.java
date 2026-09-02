package com.calpano.uniapi.adapter.cli;

import com.calpano.uniapi.demo.KitchenSinkExecutor;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.HelloWorldExecutor;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.ModelBuilder2;
import com.calpano.uniapi.model.ParamBuilder;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Map;

import static com.google.common.truth.Truth.assertThat;

class UniApiCliRunnerTest {

    private StringWriter out;
    private StringWriter err;
    private UniApiCliRunner runner;

    @BeforeEach
    void setUp() {
        out = new StringWriter();
        err = new StringWriter();
        runner = new UniApiCliRunner(new HelloWorldExecutor(), new PrintWriter(out), new PrintWriter(err));
    }

    @Test
    void greet_withName() {
        int exitCode = runner.run("greet", "--name", "Alice");
        assertThat(exitCode).isEqualTo(0);
        assertThat(out.toString()).contains("Hello, Alice!");
    }

    @Test
    void greet_withoutName() {
        int exitCode = runner.run("greet");
        assertThat(exitCode).isEqualTo(0);
        assertThat(out.toString()).contains("Hello, World!");
    }

    @Test
    void unknownCommand() {
        int exitCode = runner.run("nonexistent");
        assertThat(exitCode).isNotEqualTo(0);
    }

    @Test
    void generateCompletion_returnsScript() {
        int exitCode = runner.run("--generate-completion");
        assertThat(exitCode).isEqualTo(0);
        String script = out.toString();
        assertThat(script).contains("complete -F");
        assertThat(script).contains("hello-world");
    }

    @Test
    void generateCompletion_includesEnumCandidates() {
        StringWriter enumOut = new StringWriter();
        UniApiCliRunner kitchenRunner = new UniApiCliRunner(
                new KitchenSinkExecutor(), new PrintWriter(enumOut), new PrintWriter(new StringWriter()));
        int exitCode = kitchenRunner.run("--generate-completion");
        assertThat(exitCode).isEqualTo(0);
        String script = enumOut.toString();
        // style enum from 'format' operation
        assertThat(script).contains("plain");
        assertThat(script).contains("markdown");
        assertThat(script).contains("html");
        // algorithm enum from 'hash' operation
        assertThat(script).contains("sha256");
    }

    // ── Result output ─────────────────────────────────────────────────────────
    // The CLI supplies the terminating newline, so a result that already ends with one must not get
    // a second: an operation returning file content is meant to be redirectable to a file.

    /** Returns whatever it was built with, so a test can control the exact result text. */
    private record EchoExecutor(String result) implements IExecutor {

        @Override
        public ApiDefinition definition() {
            return ModelBuilder2.api("echo", "1.0")
                    .operation(ModelBuilder2.operation("say")
                            .result(ModelBuilder2.result(ParamBuilder.stringType().build()).build())
                            .build())
                    .build();
        }

        @Override
        public ExecutionOutcome execute(Operation operation, Map<String, Object> args) {
            return new ExecutionOutcome.Success(result);
        }
    }

    private static String say(String result) {
        StringWriter sink = new StringWriter();
        int exitCode = new UniApiCliRunner(new EchoExecutor(result), new PrintWriter(sink),
                new PrintWriter(new StringWriter())).run("say");
        assertThat(exitCode).isEqualTo(0);
        return sink.toString();
    }

    @Test
    void result_withoutTrailingNewline_getsOne() {
        assertThat(say("hello")).isEqualTo("hello" + System.lineSeparator());
    }

    @Test
    void result_endingWithNewline_isNotDoubled() {
        assertThat(say("hello\n")).isEqualTo("hello\n");
    }

    /** File content is the case this matters for: redirect it and the bytes have to match. */
    @Test
    void result_ofMultilineContent_isWrittenExactly() {
        String document = "= Title\n\nA paragraph.\n\n* one\n* two\n";
        assertThat(say(document)).isEqualTo(document);
    }

    @Test
    void result_thatIsEmpty_stillEndsTheLine() {
        assertThat(say("")).isEqualTo(System.lineSeparator());
    }

    // ── ListParam binding ─────────────────────────────────────────────────────
    // A multi-value option needs a getter as well as a setter: picocli merges a repeated occurrence
    // with what the getter reports it already has. Without one, `--tag a --tag b` used to yield [b].

    /** Captures the argument map an operation is called with, so the tests can assert on it directly. */
    private static final class CapturingExecutor implements IExecutor {

        private final ApiDefinition definition = ModelBuilder2.api("capture", "1.0")
                .operation(ModelBuilder2.operation("collect")
                        .param(ParamBuilder.list("tag", ParamBuilder.stringType().build())
                                .shortAlias("t").build())
                        .result(ModelBuilder2.result(ParamBuilder.stringType().build()).build())
                        .build())
                .build();

        private Map<String, Object> captured;

        @Override
        public ApiDefinition definition() {
            return definition;
        }

        @Override
        public ExecutionOutcome execute(Operation operation, Map<String, Object> args) {
            captured = args;
            return new ExecutionOutcome.Success("ok");
        }

        Object tag() {
            return captured.get("tag");
        }
    }

    private static CapturingExecutor collect(String... args) {
        CapturingExecutor executor = new CapturingExecutor();
        StringWriter sink = new StringWriter();
        int exitCode = new UniApiCliRunner(executor, new PrintWriter(sink), new PrintWriter(sink)).run(args);
        assertThat(exitCode).isEqualTo(0);
        return executor;
    }

    @Test
    void listParam_repeatedOption_accumulates() {
        assertThat(collect("collect", "--tag", "a", "--tag", "b").tag()).isEqualTo(List.of("a", "b"));
    }

    @Test
    void listParam_spaceSeparatedValues_accumulate() {
        assertThat(collect("collect", "--tag", "a", "b").tag()).isEqualTo(List.of("a", "b"));
    }

    @Test
    void listParam_mixedSpellings_accumulate() {
        assertThat(collect("collect", "--tag", "a", "b", "--tag", "c").tag())
                .isEqualTo(List.of("a", "b", "c"));
    }

    @Test
    void listParam_shortAlias_accumulates() {
        assertThat(collect("collect", "-t", "a", "-t", "b").tag()).isEqualTo(List.of("a", "b"));
    }

    @Test
    void listParam_singleValue() {
        assertThat(collect("collect", "--tag", "a").tag()).isEqualTo(List.of("a"));
    }

    @Test
    void listParam_absent_isNotInTheMap() {
        assertThat(collect("collect").tag()).isNull();
    }

    /**
     * The CLI must hand an executor the same type the REST and MCP adapters do — a {@code List}, not
     * the {@code String[]} picocli parses into. An executor is written once for every transport.
     */
    @Test
    void listParam_isDeliveredAsAList() {
        assertThat(collect("collect", "--tag", "a", "b").tag()).isInstanceOf(List.class);
    }

    /**
     * The command uni-api's own README advertises. It used to throw ClassCastException, because
     * KitchenSinkExecutor reads {@code prefixes} as a {@code List} while the CLI stored a
     * {@code String[]}.
     */
    @Test
    void kitchenSink_formatWithPrefixes() {
        StringWriter kitchenOut = new StringWriter();
        UniApiCliRunner kitchenRunner = new UniApiCliRunner(
                new KitchenSinkExecutor(), new PrintWriter(kitchenOut), new PrintWriter(new StringWriter()));
        int exitCode = kitchenRunner.run("text", "format", "-m", "hello", "-p", "a", "-p", "b");
        assertThat(exitCode).isEqualTo(0);
        assertThat(kitchenOut.toString()).contains("a b hello");
    }
}
