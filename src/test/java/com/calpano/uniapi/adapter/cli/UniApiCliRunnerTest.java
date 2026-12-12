package com.calpano.uniapi.adapter.cli;

import com.calpano.uniapi.demo.KitchenSinkExecutor;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.HelloWorldExecutor;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.ModelBuilder;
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
            return ModelBuilder.api("echo", "1.0")
                    .operation(ModelBuilder.operation("say")
                            .result(ModelBuilder.result(ParamBuilder.stringType().build()).build())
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

    /** Nothing is nothing: an empty result is no line at all, so that {@code cmd | wc -l} counts 0 (round 9). */
    @Test
    void result_thatIsEmpty_printsNothing() {
        assertThat(say("")).isEmpty();
    }

    // ── ListParam binding ─────────────────────────────────────────────────────
    // A multi-value option needs a getter as well as a setter: picocli merges a repeated occurrence
    // with what the getter reports it already has. Without one, `--tag a --tag b` used to yield [b].

    /** Captures the argument map an operation is called with, so the tests can assert on it directly. */
    private static final class CapturingExecutor implements IExecutor {

        private final ApiDefinition definition = ModelBuilder.api("capture", "1.0")
                .operation(ModelBuilder.operation("collect")
                        .param(ParamBuilder.list("tag", ParamBuilder.stringType().build())
                                .shortAlias("t").build())
                        .result(ModelBuilder.result(ParamBuilder.stringType().build()).build())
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

    /**
     * One value per occurrence (round-7 feedback, was {@code 1..*}): the word after the value is the next argument,
     * here one the command does not take, so that a stray or mistyped word is reported as itself.
     */
    @Test
    void listParam_spaceSeparatedValues_areSurplusArguments() {
        CapturingExecutor executor = new CapturingExecutor();
        StringWriter out = new StringWriter(), err = new StringWriter();
        int exitCode = new UniApiCliRunner(executor, new PrintWriter(out), new PrintWriter(err)).run("collect", "--tag", "a", "b");
        assertThat(exitCode).isEqualTo(2);
        assertThat(err.toString()).contains("\"b\": is not expected");
    }

    @Test
    void listParam_mixedSpellings_accumulate() {
        assertThat(collect("collect", "--tag=a", "-t", "b", "--tag", "c").tag())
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
        assertThat(collect("collect", "--tag", "a", "--tag", "b").tag()).isInstanceOf(List.class);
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

    // ── Errors ────────────────────────────────────────────────────────────────

    private int runErrors(String... args) {
        return new UniApiCliRunner(new com.calpano.uniapi.executor.ApiErrorsExecutor(),
                new PrintWriter(out), new PrintWriter(err)).run(args);
    }

    @Test
    void anExecutorThatThrowsExitsWithTheOverriddenInternalErrorExitCode() {
        int exitCode = runErrors("crash");
        assertThat(exitCode).isEqualTo(3);
        assertThat(err.toString()).contains("Error [INTERNAL_ERROR]: crash failed: boom");
        assertThat(err.toString()).doesNotContain("at com.calpano");
    }

    @Test
    void anExecutorThatThrowsExitsWithOneByDefault() {
        IExecutor throwing = new IExecutor() {
            @Override public ApiDefinition definition() { return new HelloWorldExecutor().definition(); }
            @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
                throw new IllegalStateException("boom");
            }
        };
        int exitCode = new UniApiCliRunner(throwing, new PrintWriter(out), new PrintWriter(err)).run("greet");
        assertThat(exitCode).isEqualTo(1);
        assertThat(err.toString()).contains("Error [INTERNAL_ERROR]");
    }

    @Test
    void aReturnedErrorTakesTheExitCodeOfItsDeclaration() {
        assertThat(runErrors("missing", "--name", "x")).isEqualTo(4);
        assertThat(err.toString()).contains("Error [NOT_FOUND]: No thing x");
    }

    @Test
    void anUndeclaredErrorIsAnsweredFromItsOwnFields() {
        assertThat(runErrors("odd")).isEqualTo(9);
        assertThat(err.toString()).contains("Error [ODD]: odd");
    }

    @Test
    void helpListsExitCodes() {
        assertThat(runErrors("missing", "--help")).isEqualTo(0);
        String help = out.toString();
        assertThat(help).contains("Exit codes:");
        // only what this command can end with (decided 2026-12-11): no result, so no RESULT_FORMAT; a local
        // executor, so no UNREACHABLE or BAD_RESPONSE; UNKNOWN_OPERATION belongs to the root, NOT_ACCEPTABLE to REST
        assertThat(help).doesNotContainMatch("(?m)^\\s*1\\s+");
        assertThat(help).containsMatch("(?m)^\\s*2\\s+BAD_ARGUMENT$");
        assertThat(help).containsMatch("(?m)^\\s*3\\s+INTERNAL_ERROR$");
        assertThat(help).containsMatch("(?m)^\\s*4\\s+NOT_FOUND$");
    }

    @Test
    void rootHelpListsTheApisAndTheStandardErrors() {
        assertThat(runErrors("--help")).isEqualTo(0);
        assertThat(out.toString()).containsMatch("(?m)^\\s*4\\s+NOT_FOUND$");
        assertThat(out.toString()).contains("UNKNOWN_OPERATION");
        // the union of the commands' codes: crash has a result
        assertThat(out.toString()).containsMatch("(?m)^\\s*1\\s+RESULT_FORMAT$");
        assertThat(out.toString()).containsMatch("(?m)^\\s*2\\s+BAD_ARGUMENT, UNKNOWN_OPERATION$");
        assertThat(out.toString()).doesNotContain("UNREACHABLE");
    }
}
