package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.mcp.McpStreamableServer;
import com.calpano.uniapi.adapter.rest.OpenApiSpecGenerator;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.io.JsonSchemas;
import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.AnyType;
import com.calpano.uniapi.model.param.StringType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The decisions of 2026-12-11 on downstream feedback: one test group per item. See
 * {@code doc/features/argument-validation.adoc}, {@code api-wide-errors.adoc} and {@code cli-customisation.adoc}.
 */
class DownstreamFeedbackTest {

    static final String LOOPBACK = "127.0.0.1";
    static final ObjectMapper JSON = new ObjectMapper();
    static final HttpClient HTTP = HttpClient.newHttpClient();

    static final ApiDefinition DEF = api("shop", "1")
            .error(error("NOT_FOUND", "Not found").httpStatus(404).exitCode(4).build())
            .param(single("call", stringType().build()).description("The caller's id").build())
            .operation(operation("grant")
                    .param(single("user", stringType().build()).required(true).build())
                    .param(single("quantity", integerType().minValue(1L).build()).build())
                    .param(single("plan", stringType().enumValues("basic", "pro").caseInsensitive()
                            .synonym("professional", "pro").build()).build())
                    .param(single("code", stringType().pattern("^[a-z]{3}$", "three lower-case letters").build()).build())
                    .param(single("ref", stringType().pattern("^R\\d+$").build()).description("A reference, R and digits.").build())
                    .param(single("tags", arrayType(stringType().build()).build()).build())
                    .param(single("meta", objectType().property("a", integerType().build()).build()).build())
                    .param(single("anything", anyType()).build())
                    .param(flag("trial").build())
                    .result(result(stringType().build()).build())
                    .build())
            .operation(operation("health").withoutParam("call").withoutError("NOT_FOUND")
                    .result(result(objectType().property("ok", booleanType()).required("ok").build()).build())
                    .build())
            .operation(operation("range")
                    .param(single("from", integerType().build()).build())
                    .param(single("to", integerType().build()).build())
                    .build())
            .build();

    /** Records what gets through; {@code range} answers like an executor checking what the declaration cannot. */
    static final class Recorder implements IExecutor {
        final ApiDefinition def;
        final Validation validation;
        final List<Map<String, Object>> calls = new ArrayList<>();

        Recorder(ApiDefinition def, Validation validation) {
            this.def = def;
            this.validation = validation;
        }

        @Override public ApiDefinition definition() { return def; }
        @Override public Validation validation() { return validation; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            if (op.name().equals("health")) return new ExecutionOutcome.Success(Map.of("ok", true));
            if (op.name().equals("range")) {
                long from = Long.parseLong(String.valueOf(args.get("from"))), to = Long.parseLong(String.valueOf(args.get("to")));
                if (to < from) return ExecutionOutcome.badArgument("to", "must not be before from (" + from + "), got " + to);
                if (to == from) return ExecutionOutcome.badArgument("The range is empty");
            }
            return new ExecutionOutcome.Success("ok");
        }
    }

    record Run(int exit, String out, String err) {}

    static Run cli(IExecutor executor, String... args) {
        StringWriter out = new StringWriter(), err = new StringWriter();
        int exit = new com.calpano.uniapi.adapter.cli.UniApiCliRunner(executor, new PrintWriter(out), new PrintWriter(err)).run(args);
        return new Run(exit, out.toString(), err.toString());
    }

    static JsonNode mcp(IExecutor executor, String method, String params) throws Exception {
        return JSON.readTree(new McpHandler(executor).handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}"));
    }

    static JsonNode call(IExecutor executor, String tool, String arguments) throws Exception {
        return mcp(executor, "tools/call", "{\"name\":\"" + tool + "\",\"arguments\":" + arguments + "}").path("result");
    }

    static String text(JsonNode result) {
        return result.path("content").get(0).path("text").asText();
    }

    static JsonNode tool(JsonNode toolsList, String name) {
        for (JsonNode t : toolsList.path("result").path("tools")) if (t.path("name").asText().equals(name)) return t;
        throw new AssertionError("no tool " + name);
    }

    // ── 1. null means not given ───────────────────────────────────────────────

    @Nested
    class NullMeansNotGiven {
        @Test void mcpDropsNullForAnOptionalParameter() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            JsonNode result = call(r, "grant", "{\"user\":\"max\",\"quantity\":null,\"plan\":null}");
            assertThat(result.path("isError").asBoolean()).isFalse();
            assertThat(r.calls.get(0)).doesNotContainKey("quantity");
            assertThat(r.calls.get(0)).doesNotContainKey("plan");
        }

        @Test void inEveryMode() throws Exception {
            for (Validation mode : Validation.values()) {
                Recorder r = new Recorder(DEF, mode);
                call(r, "grant", "{\"user\":\"max\",\"quantity\":null}");
                assertThat(r.calls.get(0)).doesNotContainKey("quantity");
            }
        }

        @Test void nullForARequiredParameterIsStillAViolation() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            assertThat(text(call(r, "grant", "{\"user\":null}"))).isEqualTo("Error [BAD_ARGUMENT]: user: must not be null");
            assertThat(r.calls).isEmpty();
        }

        @Test void allowNullKeepsIt() {
            Operation op = operation("note").param(single("note", stringType().build()).allowNull(true).build()).build();
            ApiDefinition def = api("t", "1").operation(op).build();
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("note", null);
            assertThat(Arguments.prepare(def, op, args, Validation.STRICT)).containsKey("note");
        }
    }

    // ── 2. MCP passes JSON values ─────────────────────────────────────────────

    @Nested
    class McpPassesJsonValues {
        @Test void arraysAndObjectsArriveAsListAndMap() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            call(r, "grant", "{\"user\":\"max\",\"tags\":[\"a\",\"b\"],\"meta\":{\"a\":1},\"quantity\":3}");
            Map<String, Object> got = r.calls.get(0);
            assertThat(got.get("tags")).isEqualTo(List.of("a", "b"));
            assertThat(got.get("meta")).isEqualTo(Map.of("a", 1));
            assertThat(got.get("quantity")).isEqualTo(3);
        }

        @Test void theSameValuesAsTheRestJsonRoute() throws Exception {
            Recorder viaMcp = new Recorder(DEF, Validation.STRICT), viaRest = new Recorder(DEF, Validation.STRICT);
            String args = "{\"user\":\"max\",\"tags\":[\"a\"],\"meta\":{\"a\":1},\"quantity\":3,\"anything\":[1,{\"x\":null}]}";
            call(viaMcp, "grant", args);
            UniApiRestServer server = new UniApiRestServer(viaRest).start(LOOPBACK, 0);
            try {
                HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(
                                URI.create("http://" + LOOPBACK + ":" + server.port() + "/api/operations/grant"))
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(args)).build(), HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(200);
            } finally {
                server.stop();
            }
            assertThat(viaMcp.calls).isEqualTo(viaRest.calls);
        }

        @Test void theCliStillGivesText() {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            assertThat(cli(r, "grant", "--user", "max", "--quantity", "3").exit()).isEqualTo(0);
            assertThat(r.calls.get(0).get("quantity")).isEqualTo("3");
        }
    }

    // ── 3. a JSON number or boolean for a string ──────────────────────────────

    @Nested
    class ScalarForString {
        @Test void strictTakesItAsItsText() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            assertThat(call(r, "grant", "{\"user\":12345}").path("isError").asBoolean()).isFalse();
            assertThat(r.calls.get(0).get("user")).isEqualTo("12345");
            call(r, "grant", "{\"user\":true}");
            assertThat(r.calls.get(1).get("user")).isEqualTo("true");
            call(r, "grant", "{\"user\":0.1}");
            assertThat(r.calls.get(2).get("user")).isEqualTo("0.1");
        }

        @Test void lenientPassesItOn() throws Exception {
            Recorder r = new Recorder(DEF, Validation.LENIENT);
            call(r, "grant", "{\"user\":12345}");
            assertThat(r.calls.get(0).get("user")).isEqualTo(12345);
        }

        @Test void notTheReverse() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            assertThat(text(call(r, "grant", "{\"user\":\"max\",\"quantity\":\"3\"}")))
                    .isEqualTo("Error [BAD_ARGUMENT]: quantity: must be a JSON integer, got the string \"3\"");
        }

        @Test void textOf() {
            assertThat(Arguments.textOf(1e21)).isEqualTo("1000000000000000000000");
            assertThat(Arguments.textOf(2.5)).isEqualTo("2.5");
            assertThat(Arguments.textOf(7L)).isEqualTo("7");
            assertThat(Arguments.textOf(false)).isEqualTo("false");
        }
    }

    // ── 4. the same verdict through a RemoteRestExecutor ──────────────────────

    @Nested
    class RemoteParity {
        static Recorder serverSide;
        static UniApiRestServer server;
        static String base;

        @BeforeAll
        static void start() {
            serverSide = new Recorder(DEF, Validation.STRICT);
            server = new UniApiRestServer(serverSide).start(LOOPBACK, 0);
            base = "http://" + LOOPBACK + ":" + server.port();
        }

        @AfterAll
        static void stop() {
            server.stop();
        }

        RemoteRestExecutor fromLiveSpec() throws Exception {
            String spec = HTTP.send(HttpRequest.newBuilder(URI.create(base + "/openapi.json")).build(),
                    HttpResponse.BodyHandlers.ofString()).body();
            return new RemoteRestExecutor(spec, base, HTTP);
        }

        /** The usual set-up: the client shares the server's definition; it checks as the server does by default. */
        RemoteRestExecutor remote() {
            return new RemoteRestExecutor(DEF, base);
        }

        @Test void theLiveSpecCarriesTheServersMode() throws Exception {
            String spec = HTTP.send(HttpRequest.newBuilder(URI.create(base + "/openapi.json")).build(),
                    HttpResponse.BodyHandlers.ofString()).body();
            assertThat(JSON.readTree(spec).path("x-uniapi-validation").asText()).isEqualTo("STRICT");
            assertThat(fromLiveSpec().validation()).isEqualTo(Validation.STRICT);
            // a spec that does not say (not from uni-api): LENIENT
            String unsaid = OpenApiExporter.toJson(DEF);
            assertThat(new RemoteRestExecutor(unsaid, base, HTTP).validation()).isEqualTo(Validation.LENIENT);
            assertThat(new RemoteRestExecutor(api("t", "1").validation(Validation.LENIENT).build(), base).validation())
                    .isEqualTo(Validation.LENIENT);
        }

        @Test void aCallRejectedByTheServersMcpIsRejectedIdentically() throws Exception {
            RemoteRestExecutor remote = remote();
            for (String args : List.of("{\"user\":\"max\",\"quantity\":\"5\"}", "{\"user\":\"max\",\"quantity\":0}",
                    "{\"user\":\"max\",\"plan\":\"gold\"}", "{\"quantitiy\":1}", "{\"user\":\"max\",\"code\":\"ABC\"}")) {
                JsonNode there = call(serverSide, "grant", args), here = call(remote, "grant", args);
                assertThat(here.path("isError").asBoolean()).isTrue();
                assertThat(text(here)).isEqualTo(text(there));
            }
            assertThat(serverSide.calls).isEmpty();
        }

        @Test void andAcceptedIdentically() throws Exception {
            serverSide.calls.clear();
            RemoteRestExecutor remote = remote();
            String args = "{\"user\":12345,\"plan\":\"PROFESSIONAL\",\"quantity\":null,\"tags\":[\"a\"],\"call\":\"c1\"}";
            call(serverSide, "grant", args);
            JsonNode here = call(remote, "grant", args);
            assertThat(here.path("isError").asBoolean()).isFalse();
            assertThat(serverSide.calls).hasSize(2);
            assertThat(serverSide.calls.get(1)).isEqualTo(serverSide.calls.get(0));
            assertThat(serverSide.calls.get(0)).isEqualTo(Map.of("user", "12345", "plan", "pro", "tags", List.of("a"), "call", "c1"));
        }

        @Test void jsonValuesAreNotRetyped() throws Exception {
            // OFF on this side: the string "5" from MCP goes as "5", and the server rejects it, as it would directly
            RemoteRestExecutor remote = new RemoteRestExecutor(DEF, base, HTTP, Validation.OFF);
            assertThat(text(call(remote, "grant", "{\"user\":\"max\",\"quantity\":\"5\"}")))
                    .isEqualTo("Error [BAD_ARGUMENT]: quantity: must be a JSON integer, got the string \"5\"");
            // text from the CLI is turned into JSON
            assertThat(cli(remote, "grant", "--user", "max", "--quantity", "5").exit()).isEqualTo(0);
        }

        @Test void theInputSchemaIsTheSame() throws Exception {
            String list = "{}";
            JsonNode there = tool(mcp(serverSide, "tools/list", list), "grant").path("inputSchema");
            JsonNode here = tool(mcp(remote(), "tools/list", list), "grant").path("inputSchema");
            assertThat(here.toString()).isEqualTo(there.toString());
            assertThat(here.path("additionalProperties").asBoolean(true)).isFalse();   // STRICT on both sides
            assertThat(here.path("required")).isEqualTo(there.path("required"));
            assertThat(here.path("additionalProperties")).isEqualTo(there.path("additionalProperties"));
        }
    }

    // ── 5. messages ───────────────────────────────────────────────────────────

    @Nested
    class Messages {
        List<Violation> json(Object value, com.calpano.uniapi.model.param.ParameterType type) {
            return ArgumentValidator.checkValue(api("t", "1").build(), type, value, "x", Validation.STRICT, false);
        }

        @Test void jsonTypeNames() {
            assertThat(json("true", booleanType()).get(0).message())
                    .isEqualTo("must be a JSON boolean (true or false), got the string \"true\"");
            assertThat(json("5", integerType().build()).get(0).message()).isEqualTo("must be a JSON integer, got the string \"5\"");
            assertThat(json(List.of(1), objectType().build()).get(0).message()).isEqualTo("must be a JSON object, got an array");
            // text transports keep the plain wording
            assertThat(ArgumentValidator.checkValue(api("t", "1").build(), booleanType(), "yes", "x", Validation.STRICT, true)
                    .get(0).message()).isEqualTo("must be true or false, got \"yes\"");
        }

        @Test void patternDescription() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            assertThat(text(call(r, "grant", "{\"user\":\"max\",\"code\":\"ABC\"}")))
                    .isEqualTo("Error [BAD_ARGUMENT]: code: must be three lower-case letters, got \"ABC\"");
            // else the parameter's description, else the pattern
            assertThat(text(call(r, "grant", "{\"user\":\"max\",\"ref\":\"X1\"}")))
                    .isEqualTo("Error [BAD_ARGUMENT]: ref: is not in the expected form (A reference, R and digits), got \"X1\"");
            assertThat(json("x", stringType().pattern("^\\d+$").build()).get(0).message())
                    .isEqualTo("does not match the pattern ^\\d+$, got \"x\"");
        }

        @Test void patternDescriptionInJsonSchemaAndOpenApi() {
            StringType code = stringType().pattern("^[a-z]{3}$", "three lower-case letters").build();
            assertThat(new JsonSchemas("#/$defs/").type(code)).containsEntry(JsonSchemas.PATTERN_DESCRIPTION_EXTENSION,
                    "three lower-case letters");
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            StringType imported = (StringType) back.paramsOf(back.operations().get(0)).stream()
                    .filter(p -> p.name().equals("code")).map(p -> ((com.calpano.uniapi.model.param.SingleParam) p).type())
                    .findFirst().orElseThrow();
            assertThat(imported.patternDescription()).isEqualTo("three lower-case letters");
            ApiDefinition fromJson = ModelBuilder.fromJson(ModelBuilder.toJson(DEF), ApiDefinition.class);
            assertThat(fromJson).isEqualTo(DEF);
        }

        @Test void aBodyThatIsNotAnObject() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF, Validation.STRICT)).start(LOOPBACK, 0);
            try {
                Function<String, JsonNode> post = body -> {
                    try {
                        return JSON.readTree(HTTP.send(HttpRequest.newBuilder(
                                        URI.create("http://" + LOOPBACK + ":" + server.port() + "/api/operations/grant"))
                                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString()).body());
                    } catch (Exception e) {
                        throw new RuntimeException(e);
                    }
                };
                assertThat(post.apply("[1,2]").path("message").asText())
                        .isEqualTo("The body must be a JSON object of arguments, got an array");
                assertThat(post.apply("\"x\"").path("message").asText())
                        .isEqualTo("The body must be a JSON object of arguments, got the string \"x\"");
                String malformed = post.apply("{\"user\":").path("message").asText();
                assertThat(malformed).startsWith("The body is not valid JSON (line 1, column ");
                assertThat(malformed).doesNotContain("jackson");
                assertThat(malformed).doesNotContain("Source");
            } finally {
                server.stop();
            }
        }

        @Test void valuesAreEscapedAsJson() {
            assertThat(json("a\"b\nc", stringType().maxLength(1).build()).get(0).message())
                    .isEqualTo("must be at most 1 characters long, got \"a\\\"b\\nc\"");
            assertThat(ArgumentValidator.describe("tab\there")).isEqualTo("the string \"tab\\there\"");
        }
    }

    // ── 6. CLI ────────────────────────────────────────────────────────────────

    @Nested
    class Cli {
        final Recorder r = new Recorder(DEF, Validation.STRICT);

        @Test void helpListsOnlyTheExitCodesACommandCanProduce() {
            String help = cli(r, "range", "--help").out();
            assertThat(help).containsMatch("(?m)^\\s*2\\s+BAD_ARGUMENT$");
            assertThat(help).containsMatch("(?m)^\\s*4\\s+NOT_FOUND$");
            assertThat(help).doesNotContain("UNKNOWN_OPERATION");
            assertThat(help).doesNotContain("UNREACHABLE");
            assertThat(help).doesNotContain("RESULT_FORMAT");   // no result
            assertThat(cli(r, "health", "--help").out()).doesNotContain("NOT_FOUND");   // withoutError
        }

        @Test void aRemoteCommandCanBeUnreachable() {
            String help = cli(new RemoteRestExecutor(DEF, "http://" + LOOPBACK + ":1"), "range", "--help").out();
            assertThat(help).contains("UNREACHABLE");
            assertThat(help).contains("BAD_RESPONSE");
        }

        @Test void rootHelpListsTheUnion() {
            String help = cli(r, "--help").out();
            assertThat(help).contains("UNKNOWN_OPERATION");
            assertThat(help).contains("RESULT_FORMAT");
            assertThat(help).containsMatch("(?m)^\\s*4\\s+NOT_FOUND$");
        }

        @Test void requiredOptionsAreMarked() {
            String help = cli(r, "grant", "--help").out();
            assertThat(help).containsMatch("Usage: shop grant [^:]*\\s--user=<\\w+>");
            assertThat(help).doesNotContainMatch("\\[--user=");
            assertThat(help).containsMatch("(?m)^\\s*\\*\\s+--user=");
        }

        @Test void usageErrorsAreBadArguments() {
            Run run = cli(r, "grant", "--user", "max", "--bogus");
            assertThat(run.exit()).isEqualTo(2);
            // round-2 feedback: an unknown option is reported as a violation, as MCP reports an unknown argument
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]: --bogus: is not a parameter of grant; the options are --user,");
            assertThat(run.err()).contains("Try 'shop grant --help'");
            ApiDefinition def = api("t", "1").error(error(StandardErrors.BAD_ARGUMENT, "Bad").exitCode(64).build())
                    .operation(operation("a").param(single("x", stringType().build()).build()).build()).build();
            assertThat(cli(new Recorder(def, Validation.STRICT), "a", "--y").exit()).isEqualTo(64);
        }

        @Test void anUnknownCommandIsAnUnknownOperation() {
            Run run = cli(r, "grnat");
            assertThat(run.err()).contains("Error [UNKNOWN_OPERATION]: Unknown operation \"grnat\"; did you mean grant?");
            assertThat(run.exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
        }

        @Test void anArrayParameterTakesJson() {
            assertThat(cli(r, "grant", "--help").out()).contains("--tags=<json>");
            assertThat(cli(r, "grant", "--user", "max", "--tags", "[\"a\",\"b\"]").exit()).isEqualTo(0);
        }
    }

    // ── 7a. API-wide parameters ───────────────────────────────────────────────

    @Nested
    class ApiParams {
        @Test void everyOperationHasThemUnlessExcluded() {
            Operation grant = DEF.operations().get(0), health = DEF.operations().get(1);
            assertThat(DEF.paramsOf(grant).stream().map(p -> p.name()).toList()).contains("call");
            assertThat(DEF.paramsOf(health).stream().map(p -> p.name()).toList()).doesNotContain("call");
        }

        @Test void theOperationsOwnParameterWins() {
            Operation op = operation("x").param(single("call", integerType().build()).build()).build();
            ApiDefinition def = api("t", "1").param(single("call", stringType().build()).build()).operation(op).build();
            assertThat(def.paramsOf(op)).hasSize(1);
            assertThat(def.paramsOf(op).get(0)).isEqualTo(op.params().get(0));
        }

        @Test void onEveryTransport() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            call(r, "grant", "{\"user\":\"max\",\"call\":\"c1\"}");
            cli(r, "grant", "--user", "max", "--call", "c2");
            assertThat(r.calls.get(0).get("call")).isEqualTo("c1");
            assertThat(r.calls.get(1).get("call")).isEqualTo("c2");
            assertThat(tool(mcp(r, "tools/list", "{}"), "grant").path("inputSchema").path("properties").has("call")).isTrue();
            assertThat(tool(mcp(r, "tools/list", "{}"), "health").path("inputSchema").path("properties").has("call")).isFalse();
            assertThat(text(call(r, "health", "{\"call\":\"c\"}"))).contains("call: is not a parameter of health");
        }

        @Test void roundTripsThroughOpenApiAndJson() {
            String exported = OpenApiExporter.toJson(DEF);
            assertThat(exported).contains("#/components/parameters/call");
            ApiDefinition back = OpenApiImporter.fromString(exported);
            assertThat(back.params().stream().map(p -> p.name()).toList()).containsExactly("call");
            Operation health = back.operations().stream().filter(o -> o.name().equals("health")).findFirst().orElseThrow();
            assertThat(health.withoutParams()).containsExactly("call");
            assertThat(back.paramsOf(health).stream().map(p -> p.name()).toList()).doesNotContain("call");
            assertThat(ModelBuilder.toJson(DEF)).contains("\"withoutParams\"");
        }

        @Test void misuseIsRejected() {
            assertThrows(IllegalArgumentException.class, () -> api("t", "1")
                    .operation(operation("a").withoutParam("nope").build()).build());
            assertThrows(IllegalArgumentException.class, () -> api("t", "1")
                    .param(positional(0, stringType().build()).build()).build());
        }
    }

    // ── 7b. anyType ───────────────────────────────────────────────────────────

    @Nested
    class Any {
        @Test void acceptsAnything() {
            ApiDefinition def = api("t", "1").build();
            for (Object v : List.of("s", 1, true, List.of(1, "a"), Map.of("k", List.of())))
                assertThat(ArgumentValidator.checkValue(def, anyType(), v, "x", Validation.STRICT, false)).isEmpty();
        }

        @Test void nullOnlyIfAllowed() throws Exception {
            Operation op = operation("a").param(single("v", anyType()).required(true).build())
                    .param(single("n", anyType()).required(true).allowNull(true).build()).build();
            ApiDefinition def = api("t", "1").operation(op).build();
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("v", null);
            args.put("n", null);
            assertThat(ArgumentValidator.check(def, op, args, Validation.STRICT).stream().map(Violation::toString).toList())
                    .containsExactly("v: must not be null");
        }

        @Test void schemaAndRoundTrip() {
            assertThat(new JsonSchemas("#/$defs/").type(anyType())).isEmpty();
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            assertThat(back.paramsOf(back.operations().get(0)).stream()
                    .filter(p -> p.name().equals("anything"))
                    .map(p -> ((com.calpano.uniapi.model.param.SingleParam) p).type()).findFirst().orElseThrow())
                    .isInstanceOf(AnyType.class);
            assertThat(ModelBuilder.toJson(anyType())).contains("\"any\"");
        }

        @Test void theCliParsesJsonElseKeepsText() {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            cli(r, "grant", "--user", "u", "--anything", "{\"a\":1}");
            assertThat(r.calls.get(0).get("anything")).isEqualTo("{\"a\":1}");   // text to a local executor
            assertThat(TextForms.toJson(DEF, anyType(), "{\"a\":1}")).isEqualTo(Map.of("a", 1));
            assertThat(TextForms.toJson(DEF, anyType(), "plain words")).isEqualTo("plain words");
        }
    }

    // ── 7c. case-insensitive enums with synonyms ──────────────────────────────

    @Nested
    class Enums {
        @Test void theExecutorGetsTheCanonicalValue() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            call(r, "grant", "{\"user\":\"u\",\"plan\":\"PRO\"}");
            call(r, "grant", "{\"user\":\"u\",\"plan\":\"Professional\"}");
            cli(r, "grant", "--user", "u", "--plan", "Basic");
            assertThat(r.calls.stream().map(c -> c.get("plan")).toList()).containsExactly("pro", "pro", "basic").inOrder();
            assertThat(text(call(r, "grant", "{\"user\":\"u\",\"plan\":\"gold\"}")))
                    .isEqualTo("Error [BAD_ARGUMENT]: plan: must be one of basic, pro (in any case), or professional for pro; got \"gold\"");
        }

        @Test void advertisedAsCanonicalValuesPlusExtensions() throws Exception {
            JsonNode plan = tool(mcp(new Recorder(DEF, Validation.STRICT), "tools/list", "{}"), "grant")
                    .path("inputSchema").path("properties").path("plan");
            // round 3: the canonical values in an enum of their own, beside a pattern for any case of every spelling
            assertThat(plan.has("enum")).isFalse();
            assertThat(plan.path("anyOf").get(0).path("enum").toString()).isEqualTo("[\"basic\",\"pro\"]");
            assertThat(plan.path("anyOf").get(1).path("pattern").asText()).startsWith("^(?:[bB][aA][sS][iI][cC]|");
            assertThat(plan.path(JsonSchemas.ENUM_CASE_INSENSITIVE_EXTENSION).asBoolean()).isTrue();
            assertThat(plan.path(JsonSchemas.ENUM_SYNONYMS_EXTENSION).toString()).isEqualTo("{\"professional\":\"pro\"}");
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            StringType st = (StringType) back.paramsOf(back.operations().get(0)).stream()
                    .filter(p -> p.name().equals("plan")).map(p -> ((com.calpano.uniapi.model.param.SingleParam) p).type())
                    .findFirst().orElseThrow();
            assertThat(st.enumCaseInsensitive()).isTrue();
            assertThat(st.enumSynonyms()).containsExactly("professional", "pro");
        }

        @Test void offPassesTheValueAsGiven() throws Exception {
            Recorder r = new Recorder(DEF, Validation.OFF);
            call(r, "grant", "{\"user\":\"u\",\"plan\":\"PRO\"}");
            assertThat(r.calls.get(0).get("plan")).isEqualTo("PRO");
        }

        @Test void synonymsMustNameAValue() {
            assertThrows(IllegalArgumentException.class, () -> stringType().enumValues("a").synonym("b", "c").build());
            assertThrows(IllegalArgumentException.class, () -> stringType().caseInsensitive().build());
        }
    }

    // ── 7d. withoutError, 7e. merged error responses ──────────────────────────

    @Nested
    class Errors {
        @Test void withoutErrorRemovesAnApiError() {
            Operation health = DEF.operations().get(1);
            assertThat(DEF.errorsOf(health).stream().map(e -> e.code()).toList()).doesNotContain("NOT_FOUND");
            assertThat(DEF.errorsOf(DEF.operations().get(0)).stream().map(e -> e.code()).toList()).contains("NOT_FOUND");
            assertThrows(IllegalArgumentException.class, () -> api("t", "1")
                    .operation(operation("a").withoutError("BAD_ARGUMENT").build()).build());
            assertThrows(IllegalArgumentException.class, () -> api("t", "1")
                    .operation(operation("a").withoutError("NOPE").build()).build());
        }

        @Test void withoutErrorRoundTrips() {
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            Operation health = back.operations().stream().filter(o -> o.name().equals("health")).findFirst().orElseThrow();
            assertThat(health.withoutErrors()).containsExactly("NOT_FOUND");
            assertThat(OpenApiExporter.toOpenApi(DEF).getPaths().get("/health").getPost().getResponses()).doesNotContainKey("404");
        }

        @Test void mergedResponsesRoundTrip() {
            ApiDefinition def = api("t", "1")
                    .error(error("IO_ERROR", "I/O failed").httpStatus(500).exitCode(3).build())
                    .operation(operation("ls").result(result(stringType().build()).build()).build())
                    .build();
            var openApi = OpenApiExporter.toOpenApi(def);
            String ref = openApi.getPaths().get("/ls").getPost().getResponses().get("500").get$ref();
            assertThat(ref).isEqualTo("#/components/responses/IO_ERROR_or_INTERNAL_ERROR_or_RESULT_FORMAT");
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(def));
            assertThat(back.errorOf(back.operations().get(0), "IO_ERROR").resolvedHttpStatus()).isEqualTo(500);
        }
    }

    // ── 8. BAD_ARGUMENT from the executor ─────────────────────────────────────

    @Nested
    class BadArgumentFromTheExecutor {
        @Test void answeredAsValidationAnswers() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            Run run = cli(r, "range", "--from", "5", "--to", "3");
            assertThat(run.exit()).isEqualTo(2);
            // round-2 feedback: named as the CLI names it, with the hint every BAD_ARGUMENT gets
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]: --to: must not be before from (5), got 3");
            assertThat(run.err()).contains("Try 'shop range --help'");
            assertThat(text(call(r, "range", "{\"from\":1,\"to\":1}"))).isEqualTo("Error [BAD_ARGUMENT]: The range is empty");
            UniApiRestServer server = new UniApiRestServer(r).start(LOOPBACK, 0);
            try {
                HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(
                                URI.create("http://" + LOOPBACK + ":" + server.port() + "/api/operations/range"))
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString("{\"from\":5,\"to\":3}")).build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(400);
                JsonNode body = JSON.readTree(response.body());
                assertThat(body.path("code").asText()).isEqualTo("BAD_ARGUMENT");
                assertThat(body.path("details").get(0).path("parameter").asText()).isEqualTo("to");
            } finally {
                server.stop();
            }
        }
    }

    // ── 9. MCP protocol versions ──────────────────────────────────────────────

    @Nested
    class ProtocolVersions {
        String negotiate(McpHandler handler, String requested) throws Exception {
            return JSON.readTree(handler.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":"
                    + "{\"protocolVersion\":\"" + requested + "\",\"capabilities\":{},\"clientInfo\":{\"name\":\"t\",\"version\":\"1\"}}}"))
                    .path("result").path("protocolVersion").asText();
        }

        @Test void echoesASupportedVersionElseTheLatest() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            for (String v : List.of("2024-11-05", "2025-03-26", "2025-06-18"))
                assertThat(negotiate(new McpHandler(r), v)).isEqualTo(v);
            assertThat(negotiate(new McpHandler(r), "2099-01-01")).isEqualTo("2025-06-18");
        }

        @Test void outputSchemaAndStructuredContentFrom2025_06_18() throws Exception {
            Recorder r = new Recorder(DEF, Validation.STRICT);
            McpHandler newer = new McpHandler(r), older = new McpHandler(r);
            negotiate(newer, "2025-06-18");
            negotiate(older, "2024-11-05");
            String list = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}";
            String health = "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"tools/call\",\"params\":{\"name\":\"health\",\"arguments\":{}}}";
            JsonNode tools = JSON.readTree(newer.handle(list));
            assertThat(tool(tools, "health").path("outputSchema").path("type").asText()).isEqualTo("object");
            assertThat(tool(tools, "grant").has("outputSchema")).isFalse();   // a string result
            assertThat(JSON.readTree(newer.handle(health)).path("result").path("structuredContent").toString())
                    .isEqualTo("{\"ok\":true}");
            assertThat(tool(JSON.readTree(older.handle(list)), "health").has("outputSchema")).isFalse();
            assertThat(JSON.readTree(older.handle(health)).path("result").has("structuredContent")).isFalse();
        }

        @Test void batches() throws Exception {
            JsonNode answer = JSON.readTree(new McpHandler(new Recorder(DEF, Validation.STRICT)).handle(
                    "[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"},{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}]"));
            assertThat(answer.isArray()).isTrue();
            assertThat(answer.size()).isEqualTo(2);
            assertThat(JSON.readTree(new McpHandler(new Recorder(DEF, Validation.STRICT)).handle("[]"))
                    .path("error").path("code").asInt()).isEqualTo(-32600);
        }

        @Test void streamableHttpServesPerVersion() throws Exception {
            McpStreamableServer server = new McpStreamableServer(new Recorder(DEF, Validation.STRICT)).start(LOOPBACK, 0);
            try {
                URI uri = URI.create("http://" + LOOPBACK + ":" + server.port() + "/mcp");
                String list = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\",\"params\":{}}";
                HttpResponse<String> bad = HTTP.send(HttpRequest.newBuilder(uri).header("MCP-Protocol-Version", "1999-01-01")
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(list)).build(), HttpResponse.BodyHandlers.ofString());
                assertThat(bad.statusCode()).isEqualTo(400);

                HttpResponse<String> init = HTTP.send(HttpRequest.newBuilder(uri).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(
                        "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}"))
                        .build(), HttpResponse.BodyHandlers.ofString());
                String session = init.headers().firstValue("Mcp-Session-Id").orElseThrow();
                JsonNode inSession = JSON.readTree(HTTP.send(HttpRequest.newBuilder(uri).header("Mcp-Session-Id", session)
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(list)).build(), HttpResponse.BodyHandlers.ofString()).body());
                assertThat(tool(inSession, "health").has("outputSchema")).isTrue();
                // no header, no session: 2025-03-26
                JsonNode bare = JSON.readTree(HTTP.send(HttpRequest.newBuilder(uri)
                        .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(list)).build(), HttpResponse.BodyHandlers.ofString()).body());
                assertThat(tool(bare, "health").has("outputSchema")).isFalse();
                HttpResponse<String> end = HTTP.send(HttpRequest.newBuilder(uri).header("Mcp-Session-Id", session).DELETE().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(end.statusCode()).isEqualTo(200);
            } finally {
                server.stop();
            }
        }
    }
}
