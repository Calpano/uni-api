package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.OpenApiSpecGenerator;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.io.JsonSchemas;
import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StringType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The decisions of 2026-12-11 on the fourth round of downstream feedback: one test group per item. See
 * {@code doc/features/argument-validation.adoc}, {@code api-wide-errors.adoc} and {@code cli-customisation.adoc}.
 */
class RoundFourFeedbackTest {

    static final String LOOPBACK = "127.0.0.1";
    static final ObjectMapper JSON = new ObjectMapper();
    static final HttpClient HTTP = HttpClient.newHttpClient();

    static final StringType LAYOUT = stringType().enumValues("grid", "list", "table").build();
    static final StringType SORT = stringType().enumValues("created", "updated").caseInsensitive().build();
    static final StringType PIN = stringType().enumValues("pinned", "not pinned").synonym("unpinned", "not pinned").build();
    static final StringType COLOUR = stringType().enumValues("@red", "@green", "@blue").optionalPrefix("@").build();
    static final StringType STATUS = stringType().enumValues("open", "done", "closed").caseInsensitive().build();

    /** xweb's view parameters, shared by several operations. */
    static final List<Parameter> VIEW = List.of(
            single("layout", LAYOUT).defaultValue("grid").build(),
            single("sort", SORT).build());

    static final ApiDefinition DEF = api("xweb", "1")
            .operation(operation("view").http(HttpMethod.GET, "/views")
                    .params(VIEW)
                    .param(single("pin", PIN).build())
                    .param(list("pinned", PIN).build())
                    .param(list("status", STATUS).build())
                    .param(single("colour", COLOUR).build())
                    .param(single("levels", integerType().exclusiveMinValue(0).defaultValue(3).build()).build())
                    .param(single("cardLevels", integerType().build()).build())
                    .result(result(stringType().build()).build())
                    .build())
            .operation(operation("export").params(VIEW.toArray(Parameter[]::new))
                    .param(single("ratio", numberType().exclusiveMinValue(0).exclusiveMaxValue(1).build()).build())
                    .param(list("tags", stringType().build()).defaultValue(List.of("a", "b")).build())
                    .build())
            .operation(operation("link")
                    .param(single("name", stringType().build()).build())
                    .param(single("pointer", stringType().build()).build())
                    .build())
            .operation(operation("fetch").param(list("ids", stringType().build()).shortAlias("i").required(true).build()).build())
            .operation(operation("purge").param(flag("all").build()).build())
            .operation(operation("prioritise")
                    .param(list("prio", stringType().enumValues("low", "mid", "high", "urgent").build()).split(",").build())
                    .build())
            .build();

    /** Records what gets through; {@code view} and {@code link} answer as xweb's executor does. */
    static class Recorder implements IExecutor {
        final ApiDefinition def;
        final List<Map<String, Object>> calls = new ArrayList<>();

        Recorder(ApiDefinition def) { this.def = def; }

        @Override public ApiDefinition definition() { return def; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            if (op.name().equals("view") && args.containsKey("cardLevels"))
                return ExecutionOutcome.badArgument(List.of("cardLevels", "levels"), "{cardLevels} must not be more than {levels}");
            if (op.name().equals("link"))
                return ExecutionOutcome.badArgument(List.of("name", "pointer"), Violation.PARAMETERS_AND + " are required");
            return new ExecutionOutcome.Success("ok");
        }
    }

    record Run(int exit, String out, String err) {}

    static Run cli(IExecutor executor, String... args) {
        StringWriter out = new StringWriter(), err = new StringWriter();
        int exit = new UniApiCliRunner(executor, new PrintWriter(out), new PrintWriter(err)).run(args);
        return new Run(exit, out.toString(), err.toString());
    }

    static String flat(String help) {
        return help.replaceAll("\\s+", " ");
    }

    static JsonNode mcp(McpHandler handler, String method, String params) throws Exception {
        return JSON.readTree(handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}"));
    }

    static String callText(IExecutor executor, String tool, String arguments) throws Exception {
        McpHandler handler = new McpHandler(executor);
        mcp(handler, "initialize", "{\"protocolVersion\":\"2025-06-18\"}");
        JsonNode result = mcp(handler, "tools/call", "{\"name\":\"" + tool + "\",\"arguments\":" + arguments + "}").path("result");
        return result.path("content").get(0).path("text").asText();
    }

    static JsonNode tool(IExecutor executor, String name) throws Exception {
        JsonNode tools = mcp(new McpHandler(executor), "tools/list", "{}");
        for (JsonNode t : tools.path("result").path("tools")) if (t.path("name").asText().equals(name)) return t;
        throw new AssertionError("No tool " + name);
    }

    static HttpResponse<String> send(UniApiRestServer server, String method, String path, String body, String... headers)
            throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + server.port() + path))
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .header("Content-Type", "application/json");
        if (headers.length > 0) b.headers(headers);
        return HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static Operation op(ApiDefinition def, String name) {
        return def.operations().stream().filter(o -> o.name().equals(name)).findFirst().orElseThrow();
    }

    static List<Violation> check(String opName, Map<String, Object> args) {
        Operation op = op(DEF, opName);
        return ArgumentValidator.check(DEF, op, Arguments.prepare(DEF, op, args, Validation.STRICT), Validation.STRICT);
    }

    // ── 1. "Did you mean" for enum values and operations ──────────────────────

    @Nested
    class DidYouMean {
        @Test void forEnumValuesIgnoringCaseAndWhiteSpace() {
            assertThat(check("view", Map.of("layout", "gird")).get(0).message())
                    .isEqualTo("must be one of grid, list, table; got \"gird\"; did you mean grid?");
            assertThat(check("view", Map.of("sort", "Creatd")).get(0).message()).endsWith("did you mean created?");
            assertThat(check("view", Map.of("pin", "notpinned")).get(0).message()).endsWith("did you mean \"not pinned\"?");
            // round 6: a synonym is suggested as the value it stands for
            assertThat(check("view", Map.of("pin", "unpined")).get(0).message()).endsWith("did you mean \"not pinned\"?");
            assertThat(check("view", Map.of("layout", "zzz")).get(0).message()).doesNotContain("did you mean");
        }

        @Test void onEveryTransport() throws Exception {
            assertThat(cli(new Recorder(DEF), "view", "--layout", "gird").err()).contains("--layout: must be one of grid, list, table;"
                    + " got \"gird\"; did you mean grid?");
            assertThat(callText(new Recorder(DEF), "view", "{\"layout\":\"gird\"}")).endsWith("did you mean grid?");
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                // a query value, converted before validation
                JsonNode query = JSON.readTree(send(server, "GET", "/views?layout=gird", null).body());
                assertThat(query.path("message").asText()).endsWith("did you mean grid?");
                JsonNode body = JSON.readTree(send(server, "POST", "/api/operations/view", "{\"layout\":\"gird\"}").body());
                assertThat(body.path("details").get(0).path("message").asText()).endsWith("did you mean grid?");
            } finally {
                server.stop();
            }
        }

        @Test void forUnknownOperationsInOneWording() throws Exception {
            String expected = "Unknown operation \"vew\"; did you mean view?";
            Run run = cli(new Recorder(DEF), "vew");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("Error [UNKNOWN_OPERATION]: " + expected);
            assertThat(callText(new Recorder(DEF), "vew", "{}")).isEqualTo("Error [UNKNOWN_OPERATION]: " + expected);
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                HttpResponse<String> post = send(server, "POST", "/api/operations/vew", "{}");
                assertThat(post.statusCode()).isEqualTo(404);
                assertThat(JSON.readTree(post.body()).path("message").asText()).isEqualTo(expected);
                HttpResponse<String> get = send(server, "GET", "/vews", null);
                assertThat(get.statusCode()).isEqualTo(404);
                JsonNode body = JSON.readTree(get.body());
                assertThat(body.path("code").asText()).isEqualTo("UNKNOWN_OPERATION");
                assertThat(body.path("message").asText()).isEqualTo("No operation at GET /vews; did you mean GET /views?");
            } finally {
                server.stop();
            }
            assertThat(callText(new Recorder(DEF), "nothingLikeIt", "{}"))
                    .isEqualTo("Error [UNKNOWN_OPERATION]: Unknown operation \"nothingLikeIt\"");
        }
    }

    // ── 2. Naming parameters in an executor's message ─────────────────────────

    @Nested
    class Placeholders {
        @Test void eachNameInItsPlace() throws Exception {
            Run run = cli(new Recorder(DEF), "view", "--cardLevels", "5");
            // round 5: levels was not given, so it says its default
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]: --cardLevels must not be more than --levels (default 3)\n");
            assertThat(callText(new Recorder(DEF), "view", "{\"cardLevels\":5}"))
                    .isEqualTo("Error [BAD_ARGUMENT]: cardLevels must not be more than levels (default 3)");
        }

        @Test void joinedWithAnd() throws Exception {
            assertThat(cli(new Recorder(DEF), "link").err()).contains("Error [BAD_ARGUMENT]: --name and --pointer are required\n");
            assertThat(callText(new Recorder(DEF), "link", "{}")).isEqualTo("Error [BAD_ARGUMENT]: name and pointer are required");
            Violation v = Violation.about(List.of("a", "b", "c"), "invalid", "{parameters:or} or {parameters:and}");
            assertThat(v.plainMessage()).isEqualTo("a, b or c or a, b and c");
            // what is not a parameter stays as written
            assertThat(Violation.about(List.of("a"), "invalid", "{a} is not {b}").plainMessage()).isEqualTo("a is not {b}");
        }

        @Test void restDetailsAndTheRoundTrip() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                JsonNode detail = JSON.readTree(send(server, "POST", "/api/operations/view", "{\"cardLevels\":5}").body())
                        .path("details").get(0);
                assertThat(detail.path("message").asText()).isEqualTo("cardLevels must not be more than levels (default 3)");
                assertThat(detail.path("parameter").asText()).isEqualTo("cardLevels");
                assertThat(detail.has("path")).isFalse();
                assertThat(detail.path("parameters").toString()).isEqualTo("[\"cardLevels\",\"levels\"]");
                assertThat(detail.path("messageTemplate").asText()).isEqualTo("{cardLevels} must not be more than {levels} (default 3)");
                RemoteRestExecutor client = new RemoteRestExecutor(DEF, "http://" + LOOPBACK + ":" + server.port());
                assertThat(cli(client, "view", "--cardLevels", "5").err())
                        .contains("Error [BAD_ARGUMENT]: --cardLevels must not be more than --levels (default 3)\n");
                assertThat(cli(client, "link").err()).contains("Error [BAD_ARGUMENT]: --name and --pointer are required\n");
                // one parameter keeps its path
                JsonNode one = JSON.readTree(send(server, "POST", "/api/operations/view", "{\"layout\":\"x\"}").body())
                        .path("details").get(0);
                assertThat(one.path("path").asText()).isEqualTo("layout");
                assertThat(one.has("messageTemplate")).isFalse();
            } finally {
                server.stop();
            }
        }
    }

    // ── 3. The 404 fallback leaves the host's paths alone ─────────────────────

    @Nested
    class NotFound {
        @Test void aHostPathIsANeutral404() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                HttpResponse<String> plain = send(server, "GET", "/favicon.ico", null);
                assertThat(plain.statusCode()).isEqualTo(404);
                assertThat(plain.headers().firstValue("Content-Type").orElse("")).startsWith("text/plain");
                assertThat(plain.body()).isEqualTo("No route at GET /favicon.ico");
                HttpResponse<String> json = send(server, "GET", "/favicon.ico", null, "Accept", "application/json");
                JsonNode body = JSON.readTree(json.body());
                // round 5: a reserved code of its own, not a project's NOT_FOUND
                assertThat(body.path("code").asText()).isEqualTo("NO_ROUTE");
                assertThat(body.path("message").asText()).isEqualTo("No route at GET /favicon.ico");
                HttpResponse<String> html = send(server, "GET", "/nothing", null, "Accept", "text/html,*/*;q=0.8");
                assertThat(html.headers().firstValue("Content-Type").orElse("")).startsWith("text/html");
                assertThat(html.body()).contains("No route at GET /nothing");
                // uni-api's own paths keep UNKNOWN_OPERATION
                assertThat(JSON.readTree(send(server, "GET", "/views/x/y", null).body()).path("code").asText())
                        .isEqualTo("UNKNOWN_OPERATION");
            } finally {
                server.stop();
            }
        }

        @Test void theHostsRoutesStaticFilesAndOwnFallback() throws Exception {
            Path dir = Files.createDirectories(Path.of("target", "round-four-static"));
            Files.writeString(dir.resolve("hello.txt"), "hi");
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF))
                    .routes(config -> {
                        config.staticFiles.add(dir.toAbsolutePath().toString(), io.javalin.http.staticfiles.Location.EXTERNAL);
                        config.routes.get("/host", ctx -> ctx.result("host"));
                    })
                    .notFound(ctx -> ctx.result("the host's own page"))
                    .start(LOOPBACK, 0);
            try {
                assertThat(send(server, "GET", "/host", null).body()).isEqualTo("host");
                assertThat(send(server, "GET", "/hello.txt", null).body()).isEqualTo("hi");
                HttpResponse<String> missing = send(server, "GET", "/favicon.ico", null);
                assertThat(missing.statusCode()).isEqualTo(404);
                assertThat(missing.body()).isEqualTo("the host's own page");
                assertThat(JSON.readTree(send(server, "POST", "/api/operations/vew", "{}").body()).path("code").asText())
                        .isEqualTo("UNKNOWN_OPERATION");
            } finally {
                server.stop();
            }
        }
    }

    // ── 4. CLI list items without an index ────────────────────────────────────

    @Nested
    class ListItems {
        @Test void aSingleValueHasNoIndex() {
            String err = cli(new Recorder(DEF), "view", "--pinned", "bogus").err();
            assertThat(err).contains("--pinned: must be one of pinned, not pinned");
            assertThat(err).doesNotContain("[0]");
        }

        @Test void severalAreTellApartByTheirValue() {
            String err = cli(new Recorder(DEF), "view", "--status", "open", "--status", "bogus").err();
            assertThat(err).contains("--status: must be one of open, done, closed (in any case); got \"bogus\"");
            assertThat(err).doesNotContain("[1]");
        }

        @Test void aJsonArrayKeepsItsIndexes() throws Exception {
            assertThat(callText(new Recorder(DEF), "view", "{\"status\":[\"open\",\"bogus\"]}")).contains("status[1]:");
        }
    }

    // ── 5. Long enums, many synonyms, a prefix rule ───────────────────────────

    @Nested
    class LongEnums {
        static final StringType MANY = stringType()
                .enumValues("alpha", "beta", "gamma", "delta", "epsilon", "zeta", "eta", "theta", "iota").build();
        static final StringType SYNONYMS = stringType().enumValues("done", "open")
                .synonym("finished", "done").synonym("complete", "done").synonym("closed", "done")
                .synonym("resolved", "done").synonym("ok", "done").synonym("todo", "open").build();

        static final ApiDefinition LONG = api("t", "1").operation(operation("x")
                .param(single("greek", MANY).build())
                .param(single("state", SYNONYMS).build())
                .param(single("colour", COLOUR).build())
                .build()).build();

        @Test void longEnumsAreLabelledByName() {
            String help = cli(new Recorder(LONG), "x", "--help").out();
            assertThat(help).contains("--greek=<greek>");
            assertThat(flat(help)).contains("One of alpha, beta, gamma");
            // short ones keep their values in the label, and the line does not repeat them
            assertThat(cli(new Recorder(DEF), "view", "--help").out()).contains("--layout=<grid|list|table>");
            assertThat(flat(cli(new Recorder(DEF), "view", "--help").out())).doesNotContain("One of grid, list, table");
        }

        @Test void manySynonymsAreSummarized() {
            assertThat(Enums.synonyms(SYNONYMS)).isEqualTo("finished for done, complete for done, closed for done and 3 other spellings");
            List<Violation> v = ArgumentValidator.checkValue(LONG, SYNONYMS, "gold", "state", Validation.STRICT, false);
            assertThat(v.get(0).message()).isEqualTo("must be one of done, open, or finished for done, complete for done,"
                    + " closed for done and 3 other spellings; got \"gold\"");
            assertThat(flat(cli(new Recorder(LONG), "x", "--help").out())).contains("Also finished for done, complete for done,"
                    + " closed for done and 3 other spellings.");
        }

        @Test void thePrefixMayBeLeftOut() throws Exception {
            Recorder r = new Recorder(DEF);
            callText(r, "view", "{\"colour\":\"red\"}");
            assertThat(r.calls.get(0)).containsEntry("colour", "@red");
            assertThat(cli(r, "view", "--colour", "@blue").exit()).isEqualTo(0);
            assertThat(cli(r, "view", "--colour", "green").exit()).isEqualTo(0);
            assertThat(r.calls.get(2)).containsEntry("colour", "@green");
            assertThat(check("view", Map.of("colour", "gren")).get(0).message())
                    // round 5: the canonical form is suggested
                    // round 6: the prefix may be left out, never added
                    .isEqualTo("must be one of @red, @green, @blue (the @ may be left out); got \"gren\"; did you mean @green?");
            assertThat(flat(cli(r, "view", "--help").out())).contains("The @ may be left out.");
        }

        @Test void theSchemaAcceptsWhatTheServerAccepts() throws Exception {
            Map<String, Object> schema = new JsonSchemas("#/$defs/").type(COLOUR);
            assertThat(schema).containsEntry(JsonSchemas.ENUM_OPTIONAL_PREFIX_EXTENSION, "@");
            for (String value : List.of("@red", "red", "@@red", "Red", "green", "@yellow", ""))
                assertWithMessage(value).that(Oracle.valid(schema, value)).isEqualTo(Oracle.accepted(COLOUR, value));
            StringType anyCase = stringType().enumValues("@red", "blue").optionalPrefix("@").caseInsensitive().build();
            for (String value : List.of("RED", "@Red", "@BLUE", "Blue", "@@red", "x"))
                assertWithMessage(value).that(Oracle.valid(new JsonSchemas("#/$defs/").type(anyCase), value))
                        .isEqualTo(Oracle.accepted(anyCase, value));
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            StringType colour = (StringType) ((SingleParam) op(back, "view").params().stream()
                    .filter(p -> p.name().equals("colour")).findFirst().orElseThrow()).type();
            assertThat(colour.enumValues()).containsExactly("@red", "@green", "@blue").inOrder();
            assertThat(colour.enumOptionalPrefix()).isEqualTo("@");
            assertThat(colour.enumSynonyms()).isEmpty();
            assertThat(ModelBuilder.fromJson(ModelBuilder.toJson(DEF), ApiDefinition.class)).isEqualTo(DEF);
        }
    }

    // ── 6. Defaults, exclusive bounds, parameter groups ───────────────────────

    @Nested
    class Defaults {
        @Test void theExecutorGetsTheDefaultOnEveryTransport() throws Exception {
            Recorder r = new Recorder(DEF);
            assertThat(cli(r, "view").exit()).isEqualTo(0);
            // the CLI's executor gets text, as for every argument
            assertThat(r.calls.get(0)).containsEntry("layout", "grid");
            assertThat(r.calls.get(0)).containsEntry("levels", "3");
            callText(r, "view", "{}");
            assertThat(r.calls.get(1)).containsEntry("layout", "grid");
            assertThat(r.calls.get(1)).containsEntry("levels", 3L);
            callText(r, "export", "{\"layout\":null}");
            assertThat(r.calls.get(2)).containsEntry("layout", "grid");
            assertThat(r.calls.get(2)).containsEntry("tags", List.of("a", "b"));
            assertThat(cli(r, "export").exit()).isEqualTo(0);
            assertThat(r.calls.get(3)).containsEntry("tags", List.of("a", "b"));
            UniApiRestServer server = new UniApiRestServer(r).start(LOOPBACK, 0);
            try {
                assertThat(send(server, "GET", "/views", null).statusCode()).isEqualTo(200);
                assertThat(r.calls.get(4)).containsEntry("layout", "grid");
                assertThat(r.calls.get(4)).containsEntry("levels", 3L);
                // a value given wins
                send(server, "GET", "/views?layout=list", null);
                assertThat(r.calls.get(5)).containsEntry("layout", "list");
            } finally {
                server.stop();
            }
        }

        @Test void helpAndSchemasShowIt() throws Exception {
            String help = flat(cli(new Recorder(DEF), "view", "--help").out());
            assertThat(help).contains("Default: grid.");
            assertThat(help).contains("More than 0. Default: 3.");
            assertThat(flat(cli(new Recorder(DEF), "export", "--help").out())).contains("Default: a, b.");
            JsonNode input = tool(new Recorder(DEF), "view").path("inputSchema");
            assertThat(input.path("properties").path("layout").path("default").asText()).isEqualTo("grid");
            assertThat(input.path("properties").path("levels").path("default").asInt()).isEqualTo(3);
            String live = JSON.writeValueAsString(new OpenApiSpecGenerator().generate(DEF, "http://x"));
            assertThat(live).contains("\"default\":\"grid\"");
        }

        @Test void theyRoundTrip() {
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            Operation view = op(back, "view");
            assertThat(Arguments.defaultOf(back, view.params().stream().filter(p -> p.name().equals("layout")).findFirst().orElseThrow()))
                    .isEqualTo("grid");
            IntegerType levels = (IntegerType) ((SingleParam) view.params().stream()
                    .filter(p -> p.name().equals("levels")).findFirst().orElseThrow()).type();
            assertThat(levels.defaultValue()).isEqualTo(3L);
            Parameter tags = op(back, "export").params().stream().filter(p -> p.name().equals("tags")).findFirst().orElseThrow();
            assertThat(Arguments.defaultOf(back, tags)).isEqualTo(List.of("a", "b"));
            assertThat(ModelBuilder.fromJson(ModelBuilder.toJson(DEF), ApiDefinition.class)).isEqualTo(DEF);
        }

        @Test void aRequiredParameterWithADefaultNeedNotBeGiven() throws Exception {
            ApiDefinition def = api("t", "1").operation(operation("x")
                    .param(single("n", integerType().build()).required(true).defaultValue(7).build()).build()).build();
            assertThat(tool(new Recorder(def), "x").path("inputSchema").has("required")).isFalse();
            Recorder r = new Recorder(def);
            assertThat(cli(r, "x").exit()).isEqualTo(0);
            assertThat(r.calls.get(0)).containsEntry("n", "7");
        }

        @Test void anInvalidDefaultIsABuildError() {
            assertThrows(IllegalArgumentException.class, () -> integerType().minValue(1).defaultValue(0).build());
            assertThrows(IllegalArgumentException.class, () -> stringType().enumValues("a", "b").defaultValue("c").build());
            assertThat(stringType().enumValues("a", "b").caseInsensitive().defaultValue("A").build().defaultValue()).isEqualTo("a");
        }
    }

    @Nested
    class ExclusiveBounds {
        static final NumberType RATIO = numberType().exclusiveMinValue(0).exclusiveMaxValue(1).build();
        static final IntegerType POSITIVE = integerType().minValue(0, true).maxValue(10).build();

        @Test void messagesAndHelp() {
            assertThat(check("view", Map.of("levels", 0)).get(0).message()).isEqualTo("must be more than 0, got 0");
            assertThat(check("view", Map.of("levels", 0)).get(0).rule()).isEqualTo("exclusiveMinimum");
            assertThat(check("export", Map.of("ratio", 1.0)).get(0).message()).isEqualTo("must be less than 1, got 1");
            assertThat(check("export", Map.of("ratio", 0.5))).isEmpty();
            assertThat(flat(cli(new Recorder(DEF), "export", "--help").out())).contains("More than 0 and less than 1.");
        }

        @Test void schemasAndTheOracle() {
            Map<String, Object> ratio = new JsonSchemas("#/$defs/").type(RATIO);
            assertThat(ratio).containsEntry("exclusiveMinimum", 0.0);
            assertThat(ratio).doesNotContainKey("minimum");
            for (Object value : List.of(0, 0.0, 0.5, 1, 1.0, -1, 2))
                assertWithMessage(String.valueOf(value)).that(Oracle.valid(ratio, value)).isEqualTo(Oracle.accepted(RATIO, value));
            Map<String, Object> positive = new JsonSchemas("#/$defs/").type(POSITIVE);
            for (Object value : List.of(0, 1, 10, 11))
                assertWithMessage(String.valueOf(value)).that(Oracle.valid(positive, value)).isEqualTo(Oracle.accepted(POSITIVE, value));
        }

        @Test void theExportAgreesAndRoundTrips() throws Exception {
            ApiDefinition def = api("t", "1").type("Ratio", RATIO).type("Positive", POSITIVE).build();
            String doc = "https://oracle.uniapi.test/openapi.json";
            SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
                    rb -> rb.schemas(Map.of(doc, OpenApiExporter.toJson(def))));
            Schema ratio = registry.getSchema(SchemaLocation.of(doc + "#/components/schemas/Ratio"));
            assertThat(ratio.validate(Oracle.JSON3.valueToTree(0))).isNotEmpty();
            assertThat(ratio.validate(Oracle.JSON3.valueToTree(0.5))).isEmpty();
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(def));
            NumberType r = (NumberType) back.types().get("Ratio");
            assertThat(r.minExclusive()).isTrue();
            assertThat(r.maxExclusive()).isTrue();
            IntegerType p = (IntegerType) back.types().get("Positive");
            assertThat(p.minExclusive()).isTrue();
            assertThat(p.maxExclusive()).isFalse();
        }
    }

    @Nested
    class ParameterGroups {
        @Test void sharedByOperations() {
            assertThat(op(DEF, "view").params().subList(0, 2)).isEqualTo(VIEW);
            assertThat(op(DEF, "export").params().subList(0, 2)).isEqualTo(VIEW);
        }
    }

    // ── 7. Cosmetics ──────────────────────────────────────────────────────────

    @Nested
    class Cosmetics {
        @Test void aRequiredListIsShownOnceInTheUsage() {
            String help = cli(new Recorder(DEF), "fetch", "--help").out();
            assertThat(help).contains("-i=<text>...");
            assertThat(help).doesNotContain("[-i=<text>...]...");
        }

        @Test void aSuggestionThatIsAllThereIsIsNotListedAgain() {
            // --al, two letters, is no longer told --all: two characters or fewer get another case or a swap only
            // (decided 2026-12-12, round-25 feedback)
            String err = cli(new Recorder(DEF), "purge", "--alll").err();
            assertThat(err).contains("--alll: is not a parameter of purge; did you mean --all?");
            assertThat(err).doesNotContain("the options are");
        }

        @Test void aLabelIsNotWrapped() {
            String help = cli(new Recorder(DEF), "prioritise", "--help").out();
            assertThat(help).contains("--prio=<prio>[,<prio>...]");
        }
    }

    /** networknt, the JSON Schema oracle, against the validator. */
    static final class Oracle {
        static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        static final tools.jackson.databind.ObjectMapper JSON3 = tools.jackson.databind.json.JsonMapper.builder().build();

        static boolean valid(Map<String, Object> schema, Object value) {
            return REGISTRY.getSchema(JSON3.valueToTree(schema)).validate(JSON3.valueToTree(value)).isEmpty();
        }

        static boolean accepted(ParameterType type, Object value) {
            ApiDefinition d = api("t", "1").operation(operation("x").param(single("v", type).build()).build()).build();
            Operation op = d.operations().get(0);
            Map<String, Object> args = Arguments.prepare(d, op, Map.of("v", value), Validation.STRICT);
            return ArgumentValidator.check(d, op, args, Validation.STRICT).isEmpty();
        }
    }
}
