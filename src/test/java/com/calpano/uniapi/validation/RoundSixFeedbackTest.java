package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.mcp.McpStreamableServer;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.io.JsonSchemas;
import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StringType;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Oracle;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.flat;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.op;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The decisions of 2026-12-11 on the sixth round of downstream feedback: one test group per item. See
 * {@code doc/features/argument-validation.adoc}, {@code api-wide-errors.adoc} and {@code cli-customisation.adoc}.
 */
class RoundSixFeedbackTest {

    /** xweb's colours: 18 tokens with {@code @}, {@code none} and {@code auto} without, a synonym with it. */
    static final List<String> TOKENS = List.of("@red", "@green", "@blue", "@yellow", "@orange", "@purple", "@pink",
            "@brown", "@grey", "@black", "@white", "@cyan", "@magenta", "@lime", "@navy", "@teal", "@olive", "@maroon");
    static final StringType COLOUR = colour();

    static StringType colour() {
        List<String> values = new ArrayList<>(TOKENS);
        values.add("none");
        values.add("auto");
        return stringType().enumValues(values.toArray(String[]::new)).synonym("@transparent", "none")
                .optionalPrefix("@").build();
    }

    static final ApiDefinition DEF = api("t", "1")
            .operation(operation("setColor").param(single("colour", COLOUR).shortAlias("c").build()).build())
            .operation(operation("search")
                    .param(single("project", stringType().build()).shortAlias("p").required(true).build())
                    .param(single("limit", integerType().minValue(1).build()).build())
                    .param(single("query", stringType().build()).build())
                    .result(result(stringType().build()).format(Formats.JSON).format(Formats.YAML).build())
                    .build())
            .operation(operation("send_message")
                    .param(single("to", stringType().pattern("^[0-9a-f]{8}$", "a session id").build()).required(true).build())
                    .param(single("message", stringType().build()).required(true).build())
                    .build())
            .operation(operation("purge").param(flag("all").build()).build())
            .operation(operation("prioritise")
                    .param(list("prio", stringType().enumValues("A", "B", "C").build()).split(",").build())
                    .param(single("state", stringType().enumValues("failed", "done").synonym("fail", "failed").build()).build())
                    .build())
            .operation(operation("listDir").param(single("path", stringType().build()).build())
                    .result(result(stringType().build()).build()).build())
            .operation(operation("view").http(HttpMethod.GET, "/views")
                    .param(single("layout", stringType().build()).build())
                    .result(result(stringType().build()).build()).build())
            .build();

    /** Records what gets through. */
    static class Recorder implements IExecutor {
        final ApiDefinition def;
        final Validation validation;
        final List<Map<String, Object>> calls = new ArrayList<>();

        Recorder(ApiDefinition def) { this(def, Validation.STRICT); }
        Recorder(ApiDefinition def, Validation validation) { this.def = def; this.validation = validation; }

        @Override public ApiDefinition definition() { return def; }
        @Override public Validation validation() { return validation; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            return new ExecutionOutcome.Success("ok");
        }
    }

    static List<Violation> check(String opName, Map<String, Object> args) {
        Operation op = op(DEF, opName);
        return ArgumentValidator.check(DEF, op, Arguments.prepare(DEF, op, args, Validation.STRICT), Validation.STRICT);
    }

    // ── 1. The prefix may be left out, never added ────────────────────────────

    @Nested
    class OptionalPrefix {
        @Test void stripOnly() throws Exception {
            Recorder r = new Recorder(DEF);
            assertThat(cli(r, "setColor", "-c", "red").exit()).isEqualTo(0);
            assertThat(cli(r, "setColor", "-c", "none").exit()).isEqualTo(0);
            assertThat(cli(r, "setColor", "-c", "transparent").exit()).isEqualTo(0);
            assertThat(cli(r, "setColor", "-c", "@transparent").exit()).isEqualTo(0);
            assertThat(r.calls).containsExactly(Map.of("colour", "@red"), Map.of("colour", "none"),
                    Map.of("colour", "none"), Map.of("colour", "none")).inOrder();
            // never added: @none and @auto are not none and auto; @@red is not @red
            for (String value : List.of("@none", "@auto", "@@red"))
                assertWithMessage(value).that(check("setColor", Map.of("colour", value))).isNotEmpty();
            assertThat(callText(r, "setColor", "{\"colour\":\"@none\"}")).startsWith("Error [BAD_ARGUMENT]");
        }

        @Test void aShortMessage() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "setColor", "-c", "gren");
            assertThat(run.exit()).isEqualTo(2);
            String line = run.err().lines().findFirst().orElseThrow();
            // round 7: the values without the prefix first, which the summary would hide
            assertThat(line).isEqualTo("Error [BAD_ARGUMENT]: --colour: must be one of none, auto, @red, @green, @blue, "
                    + "@yellow, @orange, @purple and 12 others (the @ may be left out), or @transparent for none; "
                    + "got \"gren\"; did you mean @green, @grey?");
            assertThat(line.length()).isLessThan(220);
            // help keeps the full list, and says the rule once
            String help = flat(cli(new Recorder(DEF), "setColor", "--help").out());
            assertThat(help).contains("@olive, @maroon, none, auto (the @ may be left out); also @transparent for none.");
        }

        @Test void someValuesOnly() {
            StringType all = stringType().enumValues("@red", "@blue", "auto").optionalPrefix("@", "@red", "@blue").build();
            assertThat(Enums.prefixRule(all)).isEqualTo("the @ may be left out");
            StringType some = stringType().enumValues("@red", "@blue", "@auto").optionalPrefix("@", "@red", "@blue").build();
            assertThat(Enums.prefixRule(some)).isEqualTo("the @ may be left out of @red and @blue");
            StringType many = stringType().enumValues(TOKENS.toArray(String[]::new))
                    .optionalPrefix("@", TOKENS.subList(0, 14).toArray(String[]::new)).build();
            assertThat(Enums.prefixRule(many)).isEqualTo(
                    "the @ may be left out of @red, @green, @blue, @yellow, @orange, @purple, @pink, @brown and 6 others");
            assertThat(Enums.canonical(some, "red")).isEqualTo("@red");
            assertThat(Enums.canonical(some, "auto")).isNull();
            // the prefix cannot be added: a value without it, or a rule no value could use, is a build error
            assertThrows(IllegalArgumentException.class,
                    () -> stringType().enumValues("@red", "auto").optionalPrefix("@", "@red", "auto").build());
            assertThrows(IllegalArgumentException.class,
                    () -> stringType().enumValues("red", "auto").optionalPrefix("@").build());
        }

        @Test void theSchemaAgrees() throws Exception {
            Map<String, Object> schema = new JsonSchemas("#/$defs/").type(COLOUR);
            for (String value : List.of("@red", "red", "@@red", "none", "@none", "auto", "@auto", "transparent",
                    "@transparent", "Red", "maroon", "x", ""))
                assertWithMessage(value).that(Oracle.valid(schema, value)).isEqualTo(Oracle.accepted(COLOUR, value));
            StringType anyCase = stringType().enumValues("@red", "blue").optionalPrefix("@").caseInsensitive().build();
            for (String value : List.of("RED", "@Red", "@BLUE", "Blue", "@@red", "x"))
                assertWithMessage(value).that(Oracle.valid(new JsonSchemas("#/$defs/").type(anyCase), value))
                        .isEqualTo(Oracle.accepted(anyCase, value));
            // it round-trips: the model's JSON and OpenAPI
            assertThat(ModelBuilder.fromJson(ModelBuilder.toJson(DEF), ApiDefinition.class)).isEqualTo(DEF);
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            StringType colour = (StringType) ((SingleParam) op(back, "setColor").params().get(0)).type();
            assertThat(colour.enumOptionalPrefix()).isEqualTo("@");
            assertThat(Enums.canonical(colour, "red")).isEqualTo("@red");
            assertThat(Enums.canonical(colour, "@none")).isNull();
        }

        @Test void theImporterDropsWhatCannotBeLeftOut() throws Exception {
            String spec = """
                    {"openapi": "3.1.0", "info": {"title": "t", "version": "1"}, "paths": {"/x": {"get": {
                      "operationId": "x", "parameters": [{"name": "c", "in": "query", "schema": {"type": "string",
                        "enum": ["@red", "auto"], "x-uniapi-enum-optional-prefix": "@",
                        "x-uniapi-enum-optional-prefix-values": ["@red", "auto"]}}],
                      "responses": {"204": {"description": "ok"}}}}}}""";
            ApiDefinition def = OpenApiImporter.fromString(spec);
            StringType c = (StringType) ((SingleParam) def.operations().get(0).params().get(0)).type();
            assertThat(c.enumOptionalPrefixValues()).containsExactly("@red");
        }
    }

    // ── 2. A bad --format comes with the other violations ─────────────────────

    @Nested
    class FormatWithTheOthers {
        @Test void onTheCli() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "search", "-p", "kb", "--format", "jsn", "--limit", "0");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("""
                    Error [BAD_ARGUMENT]: 2 invalid arguments:
                    --format: must be one of json, yaml, text; got "jsn"; did you mean json?
                    --limit: must be at least 1, got 0""");
            RoundFourFeedbackTest.Run unknown = cli(new Recorder(DEF), "search", "-p", "kb", "--bogus", "--format", "jsn");
            assertThat(unknown.err()).contains("--bogus: is not a parameter of search");
            assertThat(unknown.err()).contains("--format: must be one of json, yaml, text; got \"jsn\"");
        }

        @Test void inMcp() throws Exception {
            String text = callText(new Recorder(DEF), "search", "{\"project\":\"kb\",\"limit\":0,\"format\":\"jsn\"}");
            assertThat(text).contains("limit: must be at least 1, got 0");
            assertThat(text).contains("format: must be one of json, yaml; got \"jsn\"; did you mean json?");
        }
    }

    // ── 3. The order of the command line ──────────────────────────────────────

    @Nested
    class CommandLineOrder {
        @Test void unknownThenInvalidThenMissing() {
            // round 8: --kb was told the one missing option, once; round 17: where it is the only option left off;
            // round 18: never, the missing option is reported last
            assertThat(cli(new Recorder(DEF), "search", "--kb", "x", "--limit", "0", "--query", "q").err()).contains("""
                    Error [BAD_ARGUMENT]: 3 invalid arguments:
                    --kb: is not a parameter of search; the options are --project, --limit, --query, --format, --json
                    --limit: must be at least 1, got 0
                    --project: is required""");
            assertThat(cli(new Recorder(DEF), "search", "--kb", "x", "--limit", "0").err()).contains("""
                    --kb: is not a parameter of search; the options are --project, --limit, --query, --format, --json
                    --limit: must be at least 1, got 0
                    --project: is required""");
            assertThat(cli(new Recorder(DEF), "send_message", "--to", "x", "--text", "hi").err()).contains("""
                    Error [BAD_ARGUMENT]: 3 invalid arguments:
                    --to: must be a session id, got "x"
                    --text: is not a parameter of send_message; the options are --to, --message
                    --message: is required
                    Try""");   // round 8 told --text the one missing option; round 18 removed that hint
            // as typed, not as declared
            assertThat(cli(new Recorder(DEF), "search", "-p", "kb", "--limit", "0", "--format", "jsn").err()).contains("""
                    --limit: must be at least 1, got 0
                    --format: must be one""");
        }
    }

    // ── 4. A copy keeps the kind of map ───────────────────────────────────────

    @Test void copyOfKeepsTextArguments() {
        ArgumentMap text = TextArguments.of(Map.of("limit", "5"));
        assertThat(ArgumentMap.copyOf(text)).isInstanceOf(TextArguments.class);
        assertThat(TextArguments.isText(ArgumentMap.copyOf(text))).isTrue();
        assertThat(ArgumentMap.copyOf(Map.of("limit", 5))).isNotInstanceOf(TextArguments.class);
    }

    // ── 5. Wording ────────────────────────────────────────────────────────────

    @Nested
    class Wording {
        @Test void theOnlyParameter() throws Exception {
            assertThat(cli(new Recorder(DEF), "purge", "--bogus").err())
                    .contains("--bogus: is not a parameter of purge; the only option is --all");
            assertThat(callText(new Recorder(DEF), "purge", "{\"bogus\":1}"))
                    .contains("bogus: is not a parameter of purge; the only parameter is all");
        }

        @Test void aSynonymIsSuggestedAsItsValue() {
            assertThat(check("prioritise", Map.of("state", "fial")).get(0).message()).endsWith("; did you mean failed?");
        }

        @Test void severalWrongItemsAreOneViolation() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "prioritise", "--prio", "Z,Q", "--prio", "A");
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]: --prio: must be one of A, B, C; got \"Z\", \"Q\"\n");
            assertThat(cli(new Recorder(DEF), "prioritise", "--prio", "Z", "--prio", "Q").err())
                    .contains("--prio: must be one of A, B, C; got \"Z\", \"Q\"");
            // a JSON array keeps one violation per index
            List<Violation> v = check("prioritise", Map.of("prio", List.of("Z", "Q")));
            assertThat(v.stream().map(Violation::path).toList()).containsExactly("prio[0]", "prio[1]");
        }

        @Test void percentEncodedNames() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                HttpResponse<String> post = send(server, "POST", "/api/operations/list%20Dir", "{}");
                assertThat(JSON.readTree(post.body()).path("message").asText())
                        .isEqualTo("Unknown operation \"list Dir\"; did you mean listDir?");
                HttpResponse<String> get = send(server, "GET", "/api/operations/list%20Dir", null);
                assertThat(get.statusCode()).isEqualTo(404);
                assertThat(JSON.readTree(get.body()).path("message").asText())
                        .isEqualTo("Unknown operation \"list Dir\"; did you mean listDir?");
                HttpResponse<String> host = send(server, "GET", "/no%20such", null, "Accept", "application/json");
                assertThat(JSON.readTree(host.body()).path("message").asText()).isEqualTo("No route at GET /no such");
            } finally {
                server.stop();
            }
        }
    }

    // ── 6. REST ───────────────────────────────────────────────────────────────

    @Nested
    class Rest {
        @Test void anOperationNameAsPath() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                HttpResponse<String> r = send(server, "GET", "/listDir", null);
                assertThat(r.statusCode()).isEqualTo(404);
                JsonNode body = JSON.readTree(r.body());
                assertThat(body.path("code").asText()).isEqualTo("UNKNOWN_OPERATION");
                assertThat(body.path("message").asText())
                        .isEqualTo("No operation at GET /listDir; did you mean POST /api/operations/listDir?");
                assertThat(JSON.readTree(send(server, "GET", "/listdir", null).body()).path("message").asText())
                        .endsWith("did you mean POST /api/operations/listDir?");
                // an operation with a route of its own is named by it
                assertThat(JSON.readTree(send(server, "GET", "/view", null).body()).path("message").asText())
                        .isEqualTo("No operation at GET /view; did you mean GET /views?");
                // anything else stays the host's
                assertThat(JSON.readTree(send(server, "GET", "/favicon.ico", null, "Accept", "application/json").body())
                        .path("code").asText()).isEqualTo("NO_ROUTE");
            } finally {
                server.stop();
            }
        }

        @Test void queryParametersOnThePostRoute() throws Exception {
            Recorder strict = new Recorder(DEF);
            UniApiRestServer server = new UniApiRestServer(strict).start(LOOPBACK, 0);
            try {
                HttpResponse<String> r = send(server, "POST", "/api/operations/search?limit=5&verbose", "{\"limit\":0}");
                assertThat(r.statusCode()).isEqualTo(400);
                JsonNode body = JSON.readTree(r.body());
                List<String> messages = new ArrayList<>();
                body.path("details").forEach(d -> messages.add(d.path("parameter").asText() + ": " + d.path("message").asText()));
                // round 7: in the order of the body's keys, then the query's, the missing last; an undeclared query
                // parameter is told what an unknown property of the body is
                assertThat(messages).containsExactly("limit: must be at least 1, got 0",
                        "limit: is a query parameter, which POST /api/operations/search does not read; send it in the JSON body",
                        "verbose: is not a parameter of search; the parameters are project, limit, query",
                        "project: is required")
                        .inOrder();
                assertThat(strict.calls).isEmpty();
                // an operation's own route ignores query parameters it does not declare (a browser's, a proxy's)
                assertThat(send(server, "GET", "/views?layout=grid&_=1702", null).statusCode()).isEqualTo(200);
            } finally {
                server.stop();
            }
            Recorder lenient = new Recorder(DEF, Validation.LENIENT);
            UniApiRestServer lax = new UniApiRestServer(lenient).start(LOOPBACK, 0);
            try {
                assertThat(send(lax, "POST", "/api/operations/listDir?x=1", "{}").statusCode()).isEqualTo(200);
            } finally {
                lax.stop();
            }
        }

        @Test void aWrongMethodOnUniApisPaths() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                // an API client gets JSON, with or without Accept
                for (String[] headers : List.of(new String[0], new String[]{"Accept", "*/*"},
                        new String[]{"Accept", "application/json"})) {
                    HttpResponse<String> r = send(server, "POST", "/openapi.json", "{}", headers);
                    assertThat(r.statusCode()).isEqualTo(405);
                    assertThat(r.headers().firstValue("Allow")).hasValue("GET, HEAD");   // HEAD since round 31
                    assertThat(JSON.readTree(r.body()).path("code").asText()).isEqualTo("METHOD_NOT_ALLOWED");
                }
                // a browser a page
                String browser = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8";
                HttpResponse<String> page = send(server, "GET", "/api/operations/listDir", null, "Accept", browser);
                assertThat(page.statusCode()).isEqualTo(405);
                assertThat(page.headers().firstValue("Content-Type").orElse("")).startsWith("text/html");
                assertThat(page.body()).contains("GET is not allowed on /api/operations/listDir; use POST");
                HttpResponse<String> unknown = send(server, "GET", "/api/operations/lstDir", null, "Accept", browser);
                assertThat(unknown.statusCode()).isEqualTo(404);
                assertThat(unknown.body()).contains("Unknown operation \"lstDir\"; did you mean listDir?");
            } finally {
                server.stop();
            }
        }

        @Test void mcpAnswersGetWith405() throws Exception {
            McpStreamableServer server = new McpStreamableServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                HttpResponse<String> r = RoundFourFeedbackTest.HTTP.send(java.net.http.HttpRequest.newBuilder(
                                java.net.URI.create("http://" + LOOPBACK + ":" + server.port() + "/mcp"))
                        .header("Accept", "text/event-stream").GET().build(), HttpResponse.BodyHandlers.ofString());
                assertThat(r.statusCode()).isEqualTo(405);
                assertThat(r.headers().firstValue("Allow")).hasValue("POST, DELETE");
            } finally {
                server.stop();
            }
        }
    }

    // ── 7. MCP's format argument ──────────────────────────────────────────────

    @Test void aFormatArgumentOnlyForSeveralFormats() throws Exception {
        assertThat(RoundFourFeedbackTest.tool(new Recorder(DEF), "search").path("inputSchema").path("properties").has("format"))
                .isTrue();
        assertThat(RoundFourFeedbackTest.tool(new Recorder(DEF), "listDir").path("inputSchema").path("properties").has("format"))
                .isFalse();
        // round 7: the note comes before the list, and "json", the one format, is taken without a word
        assertThat(callText(new Recorder(DEF), "listDir", "{\"format\":\"yaml\"}")).contains(
                "format: is not a parameter of listDir (\"yaml\" is not available: the result has one format, json "
                        + "(application/json)); the only parameter is path");   // REST's words since round 33
        assertThat(callText(new Recorder(DEF), "listDir", "{\"format\":\"json\"}")).isEqualTo("ok");
    }
}
