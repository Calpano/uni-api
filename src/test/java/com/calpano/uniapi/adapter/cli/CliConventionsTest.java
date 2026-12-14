package com.calpano.uniapi.adapter.cli;

import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.mcp.McpSession;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.Effects;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.ParamBuilder;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Effect;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.validation.TextArguments;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.google.common.truth.Truth.assertThat;

/**
 * The CLI conventions of spec-cli: global {@code -q}, {@code -y} and {@code --json} on every command, errors as JSON
 * under {@code --json}, confirmation before a command that changes state, and the {@code version} and {@code schema}
 * commands. See {@code doc/features/cli-conventions.adoc}.
 */
class CliConventionsTest {

    static final ParameterType TEXT = ParamBuilder.stringType().build();

    static final Operation GET = ModelBuilder.operation("get").effect(Effect.READ)
            .param(ParamBuilder.single("id", TEXT).required(true).build())
            .result(ModelBuilder.result(TEXT).build()).build();
    static final Operation DELETE = ModelBuilder.operation("delete").effect(Effect.DESTRUCTIVE)
            .param(ParamBuilder.single("id", TEXT).build())
            .param(ParamBuilder.single("query", TEXT).shortAlias("q").build())
            .param(ParamBuilder.single("token", ParamBuilder.secretType().build()).build())
            .build();
    static final Operation PUT = ModelBuilder.operation("put").httpMethod(HttpMethod.PUT)
            .confirmation("Overwrite item {id}?")
            .param(ParamBuilder.single("id", TEXT).build()).build();
    static final Operation TOUCH = ModelBuilder.operation("touch")
            .param(ParamBuilder.single("id", TEXT).build()).build();

    static final ApiDefinition API = ModelBuilder.api("tool", "1.2").operation(GET).operation(TOUCH)
            .group(ModelBuilder.group("item").operation(DELETE).operation(PUT).build()).build();

    /** Records each call; {@code id x} fails with {@code NOT_FOUND}. */
    static final class Recorder implements IExecutor {
        final List<String> ran = new ArrayList<>();
        final List<Map<String, Object>> args = new ArrayList<>();

        @Override public ApiDefinition definition() { return API; }

        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> given) {
            ran.add(op.name());
            args.add(given);
            if ("x".equals(given.get("id")))
                return new ExecutionOutcome.Failure(ModelBuilder.error("NOT_FOUND", "no x").build());
            return new ExecutionOutcome.Success(op.name().equals("get") ? "got " + given.get("id") : null);
        }
    }

    record Run(int exit, String out, String err, Recorder recorder) {}

    static Run run(String... args) {
        return answered(null, args);
    }

    /** {@code answer} is what the person types at the question; null for a runner on no terminal. */
    static Run answered(String answer, String... args) {
        StringWriter out = new StringWriter();
        StringWriter err = new StringWriter();
        Recorder recorder = new Recorder();
        UniApiCliRunner runner = new UniApiCliRunner(recorder, new PrintWriter(out), new PrintWriter(err),
                new ByteArrayInputStream((answer == null ? "" : answer).getBytes(StandardCharsets.UTF_8)), false, null);
        if (answer != null) runner.interactive(true);
        int exit = runner.run(args);
        return new Run(exit, out.toString(), err.toString(), recorder);
    }

    // ── Global flags ──────────────────────────────────────────────────────────

    @Nested class GlobalFlags {
        @Test void jsonOnACommandWhoseResultDeclaresTextOnly() {
            Run run = run("get", "--id", "a", "--json");
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).isEqualTo("\"got a\"\n");
        }

        @Test void globalFlagsBeforeTheCommand() {
            assertThat(run("--json", "get", "--id", "a").out()).isEqualTo("\"got a\"\n");
            Run run = run("-y", "--json", "item", "delete", "--id", "a");
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.recorder().ran).containsExactly("delete");
            assertThat(run.out()).isEqualTo("{}\n");
            // between a group and its command
            assertThat(run("item", "-y", "delete", "--id", "a").recorder().ran).containsExactly("delete");
        }

        @Test void jsonOfACommandWithoutAResultIsAnEmptyObject() {
            Run run = run("touch", "--id", "a", "--json");
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).isEqualTo("{}\n");
        }

        @Test void quietReachesTheExecutor() {
            Run run = run("-q", "get", "--id", "a");
            assertThat(run.exit()).isEqualTo(0);
            assertThat(TextArguments.isQuiet(run.recorder().args.get(0))).isTrue();
            assertThat(TextArguments.isQuiet(run("get", "--id", "a").recorder().args.get(0))).isFalse();
        }

        @Test void anOperationsOwnShortAliasWins() {
            // delete has -q for --query: -q after the command is the query, before it --quiet
            Run after = run("item", "delete", "-y", "-q", "text");
            assertThat(after.exit()).isEqualTo(0);
            assertThat(after.recorder().args.get(0)).containsEntry("query", "text");
            assertThat(TextArguments.isQuiet(after.recorder().args.get(0))).isFalse();
            Run before = run("-q", "item", "delete", "-y", "--id", "a");
            assertThat(before.exit()).isEqualTo(0);
            assertThat(TextArguments.isQuiet(before.recorder().args.get(0))).isTrue();
        }

        @Test void flagsWithoutACommandMeanNothing() {
            Run run = run("-q", "nosuch");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).startsWith("Error [UNKNOWN_OPERATION]: Unknown operation \"nosuch\"");
        }

        @Test void rootHelpListsThem() {
            String help = run("--help").out();
            assertThat(help).contains("Global options, on every command:");
            assertThat(help).contains("  -q, --quiet ");
            assertThat(help).contains("  -y, --yes ");
            assertThat(help).contains("      --json ");
            assertThat(help).contains("tool schema <command>");
        }
    }

    // ── Errors under --json ───────────────────────────────────────────────────

    @Nested class JsonErrors {
        @Test void anErrorIsAJsonObjectOnStandardError() {
            Run run = run("get", "--id", "x", "--json");
            assertThat(run.exit()).isEqualTo(1);
            assertThat(run.out()).isEmpty();
            assertThat(run.err()).isEqualTo("{\"error\":{\"code\":\"NOT_FOUND\",\"message\":\"no x\"}}\n");
        }

        @Test void argumentErrorsHaveDetails() throws Exception {
            Run run = run("get", "--json");
            assertThat(run.exit()).isEqualTo(2);
            JsonNode error = new ObjectMapper().readTree(run.err()).path("error");
            assertThat(error.path("code").asText()).isEqualTo("BAD_ARGUMENT");
            assertThat(error.path("details").get(0).path("parameter").asText()).isEqualTo("id");
            assertThat(error.path("details").get(0).path("rule").asText()).isEqualTo("required");
        }

        @Test void usageErrorsToo() {
            Run run = run("--json", "nosuch");
            assertThat(run.err()).isEqualTo("{\"error\":{\"code\":\"UNKNOWN_OPERATION\",\"message\":\"Unknown operation "
                    + "\\\"nosuch\\\"\"}}\n");
            assertThat(run("--json").err()).isEqualTo("{\"error\":{\"code\":\"BAD_ARGUMENT\",\"message\":\"Missing "
                    + "command\"}}\n");
        }

        @Test void withoutJsonAsBefore() {
            assertThat(run("get", "--id", "x").err()).isEqualTo("Error [NOT_FOUND]: no x\n");
        }
    }

    // ── Confirmation ──────────────────────────────────────────────────────────

    @Nested class Confirmation {
        @Test void withoutATerminalItNeedsYes() {
            Run run = run("item", "delete", "--id", "a");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.recorder().ran).isEmpty();
            assertThat(run.err()).startsWith("Error [CONFIRMATION_REQUIRED]: item delete cannot be undone, and it asks "
                    + "first, but standard input is no terminal; to run it without asking, give -y (--yes)\n");
            assertThat(run("item", "delete", "--id", "a", "-y").recorder().ran).containsExactly("delete");
            assertThat(run("item", "delete", "--id", "a", "--yes").recorder().ran).containsExactly("delete");
        }

        @Test void underJsonItNeedsYesEvenOnATerminal() {
            Run run = answered("y\n", "item", "delete", "--id", "a", "--json");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.recorder().ran).isEmpty();
            assertThat(run.err()).contains("\"code\":\"CONFIRMATION_REQUIRED\"");
            assertThat(run.err()).contains("but the output is JSON");
        }

        @Test void askedOnATerminal() {
            Run yes = answered("y\n", "item", "delete", "--id", "a", "-q", "b c", "--token", "s3cret");
            assertThat(yes.exit()).isEqualTo(0);
            assertThat(yes.recorder().ran).containsExactly("delete");
            // the arguments given, a secret never
            assertThat(yes.err()).isEqualTo("Do you want to run \"item delete\" with id \"a\", query \"b c\"? [y/N] ");
            assertThat(answered("YES\n", "item", "delete").recorder().ran).containsExactly("delete");
        }

        @Test void declined() {
            for (String answer : List.of("n\n", "\n", "", "maybe\n")) {
                Run run = answered(answer, "item", "delete", "--id", "a");
                assertThat(run.exit()).isEqualTo(1);
                assertThat(run.recorder().ran).isEmpty();
                assertThat(run.err()).contains("Error [DECLINED]: Not confirmed; item delete did not run\n");
            }
        }

        @Test void theOperationsOwnQuestion() {
            Run run = answered("y\n", "item", "put", "--id", "7");
            assertThat(run.err()).isEqualTo("Overwrite item 7? [y/N] ");
            assertThat(run.recorder().ran).containsExactly("put");
        }

        @Test void aReadingCommandAndOneOfUnknownEffectDoNotAsk() {
            assertThat(run("get", "--id", "a").recorder().ran).containsExactly("get");
            assertThat(run("touch", "--id", "a").recorder().ran).containsExactly("touch");
        }

        @Test void helpShowsYesAndTheExitCodes() {
            String help = run("help", "item", "delete").out();
            assertThat(help).containsMatch("-y, --yes +Runs without asking first; delete cannot be undone\\.");
            assertThat(help).contains("DECLINED");
            assertThat(help).contains("CONFIRMATION_REQUIRED");
            assertThat(run("help", "get").out()).doesNotContain("--yes");
            assertThat(run("help", "get").out()).doesNotContain("DECLINED");
        }
    }

    // ── version and schema ────────────────────────────────────────────────────

    @Nested class BuiltInCommands {
        @Test void version() {
            Run run = run("version");
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).isEqualTo("tool 1.2\n");
            assertThat(run("version", "x").exit()).isEqualTo(2);
            assertThat(run("help", "version").out()).startsWith("Usage: tool version\n");
            assertThat(run("--help").out()).contains("  version  Shows the version, as --version does");
        }

        @Test void anOperationNamedVersionWins() {
            Operation version = ModelBuilder.operation("version").result(ModelBuilder.result(TEXT).build()).build();
            ApiDefinition def = ModelBuilder.api("own", "3").operation(version).build();
            StringWriter out = new StringWriter();
            IExecutor executor = new IExecutor() {
                @Override public ApiDefinition definition() { return def; }
                @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
                    return new ExecutionOutcome.Success("its own");
                }
            };
            new UniApiCliRunner(executor, new PrintWriter(out), new PrintWriter(new StringWriter())).run("version");
            assertThat(out.toString()).isEqualTo("its own\n");
        }

        @Test void schemaOfACommand() throws Exception {
            Run run = run("schema", "get");
            assertThat(run.exit()).isEqualTo(0);
            JsonNode schema = new ObjectMapper().readTree(run.out());
            assertThat(schema.path("type").asText()).isEqualTo("string");
            assertThat(schema.path("$schema").asText()).contains("2020-12");
        }

        @Test void schemaOfTheError() throws Exception {
            JsonNode schema = new ObjectMapper().readTree(run("schema", "--error").out());
            assertThat(schema.path("required").get(0).asText()).isEqualTo("error");
            assertThat(schema.path("properties").path("error").path("properties").has("details")).isTrue();
        }

        @Test void schemaOfEverything() throws Exception {
            JsonNode schema = new ObjectMapper().readTree(run("schema").out());
            assertThat(schema.path("commands").has("get")).isTrue();
            assertThat(schema.path("commands").has("item delete")).isTrue();
            assertThat(schema.has("error")).isTrue();
        }

        @Test void schemaOfAGroupOrNothing() {
            Run group = run("schema", "item");
            assertThat(group.exit()).isEqualTo(2);
            assertThat(group.err()).contains("item is a group; give one of its commands: delete, put");
            assertThat(run("schema", "nosuch").err()).startsWith("Error [UNKNOWN_OPERATION]");
        }
    }

    // ── The model on other transports ─────────────────────────────────────────

    @Nested class Model {
        @Test void effectFromTheHttpMethod() {
            assertThat(Effects.of(PUT)).isEqualTo(Effect.CHANGE);
            assertThat(Effects.of(TOUCH)).isNull();
            assertThat(Effects.of(ModelBuilder.operation("d").httpMethod(HttpMethod.DELETE).build()))
                    .isEqualTo(Effect.DESTRUCTIVE);
            assertThat(Effects.of(ModelBuilder.operation("g").httpMethod(HttpMethod.GET).build())).isEqualTo(Effect.READ);
            // declared wins
            assertThat(Effects.of(ModelBuilder.operation("p").httpMethod(HttpMethod.POST).effect(Effect.READ).build()))
                    .isEqualTo(Effect.READ);
            assertThat(Effects.idempotent(GET)).isTrue();
            assertThat(Effects.idempotent(PUT)).isTrue();
            assertThat(Effects.idempotent(TOUCH)).isNull();
        }

        @Test void mcpAnnotations() throws Exception {
            McpHandler handler = new McpHandler(new Recorder());
            String response = handler.handle("{\"jsonrpc\":\"2.0\",\"method\":\"tools/list\",\"params\":{},\"id\":1}",
                    new McpSession(McpSession.V2025_06_18));
            JsonNode tools = new ObjectMapper().readTree(response).path("result").path("tools");
            JsonNode get = null, delete = null, touch = null;
            for (JsonNode tool : tools) {
                switch (tool.path("name").asText()) {
                    case "get" -> get = tool;
                    case "delete" -> delete = tool;
                    case "touch" -> touch = tool;
                    default -> { }
                }
            }
            assertThat(get.path("annotations").path("readOnlyHint").asBoolean()).isTrue();
            assertThat(delete.path("annotations").path("readOnlyHint").asBoolean()).isFalse();
            assertThat(delete.path("annotations").path("destructiveHint").asBoolean()).isTrue();
            assertThat(touch.has("annotations")).isFalse();
            // not before MCP 2025-03-26
            String old = handler.handle("{\"jsonrpc\":\"2.0\",\"method\":\"tools/list\",\"params\":{},\"id\":1}",
                    new McpSession(McpSession.V2024_11_05));
            assertThat(old).doesNotContain("readOnlyHint");
        }

        @Test void openApiRoundTrip() {
            String yaml = OpenApiExporter.toYaml(API);
            assertThat(yaml).contains("x-uniapi-effect: destructive");
            assertThat(yaml).contains("x-uniapi-confirmation:");
            ApiDefinition back = OpenApiImporter.fromString(yaml);
            List<Operation> ops = new ArrayList<>(back.operations());
            back.groups().forEach(g -> ops.addAll(g.operations()));
            Operation delete = ops.stream().filter(o -> o.name().equals("delete")).findFirst().orElseThrow();
            Operation put = ops.stream().filter(o -> o.name().equals("put")).findFirst().orElseThrow();
            assertThat(delete.effect()).isEqualTo(Effect.DESTRUCTIVE);
            assertThat(put.confirmation()).isEqualTo("Overwrite item {id}?");
        }
    }
}
