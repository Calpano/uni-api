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
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.param.ArrayType;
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
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

/**
 * The decisions of 2026-12-11 on the third round of downstream feedback: one test group per item. See
 * {@code doc/features/argument-validation.adoc}, {@code api-wide-errors.adoc} and {@code cli-customisation.adoc}.
 */
class RoundThreeFeedbackTest {

    static final String LOOPBACK = "127.0.0.1";
    static final ObjectMapper JSON = new ObjectMapper();
    static final HttpClient HTTP = HttpClient.newHttpClient();

    static final StringType STATUS = stringType().enumValues("open", "done", "closed").caseInsensitive()
            .synonym("finished", "done").build();

    static final ApiDefinition DEF = api("kbt", "1")
            .operation(operation("listDir").http(HttpMethod.GET, "/dirs")
                    .param(single("path", stringType().build()).build())
                    .param(single("depth", integerType().build()).build())
                    .result(result(stringType().build()).build())
                    .build())
            .operation(operation("issues")
                    .param(list("status", STATUS).split(",").acceptSingle().build())
                    .param(list("label", stringType().notBlank().build()).minSize(1).build())
                    .param(list("tag", stringType().build()).minSize(2).maxSize(5).build())
                    .param(single("focus", stringType().build()).build())
                    .param(single("value", stringType().build()).build())
                    .param(single("pin", stringType().enumValues("pinned", "not pinned").build()).build())
                    .param(flag("dryRun").build())
                    .build())
            .operation(operation("fetch")
                    .param(list("ids", stringType().build()).required(true).build())
                    .build())
            .operation(operation("compare")
                    .param(single("other", stringType().build()).build())
                    .param(single("rev", stringType().build()).build())
                    .param(single("model", stringType().build()).build())
                    .build())
            .operation(operation("findFiles").param(single("query", stringType().build()).build()).build())
            .build();

    /** Records what gets through; {@code compare} names several parameters, as kbt's does. */
    static class Recorder implements IExecutor {
        final ApiDefinition def;
        final List<Map<String, Object>> calls = new ArrayList<>();

        Recorder(ApiDefinition def) { this.def = def; }

        @Override public ApiDefinition definition() { return def; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            if (op.name().equals("compare"))
                return ExecutionOutcome.badArgument(List.of("other", "rev", "model"), "Compare with one of " + Violation.PARAMETERS);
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

    static HttpResponse<String> send(UniApiRestServer server, String method, String path, String body) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + server.port() + path))
                        .method(method, body == null ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                        .header("Content-Type", "application/json").build(),
                HttpResponse.BodyHandlers.ofString());
    }

    // ── 1. A list option needs a value ────────────────────────────────────────

    @Nested
    class ListOptionsNeedAValue {
        @Test void aBareListOptionIsABadArgument() {
            Recorder r = new Recorder(DEF);
            Run run = cli(r, "issues", "--status");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]: --status: needs a value");
            assertThat(run.err()).contains("Try 'kbt issues --help'");
            assertThat(r.calls).isEmpty();
        }

        @Test void aBareRequiredListOptionToo() {
            Recorder r = new Recorder(DEF);
            Run run = cli(r, "fetch", "--ids");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("--ids: needs a value");
            assertThat(r.calls).isEmpty();
        }

        @Test void beforeAnotherOptionToo() {
            Run run = cli(new Recorder(DEF), "issues", "--status", "--focus", "x");
            assertThat(run.err()).contains("--status: needs a value");
        }

        @Test void valuesStillWork() {
            Recorder r = new Recorder(DEF);
            // one value per occurrence since round 7: repeat the option for several
            assertThat(cli(r, "fetch", "--ids", "a", "--ids", "b", "--ids", "c").exit()).isEqualTo(0);
            assertThat(r.calls.get(0)).containsEntry("ids", List.of("a", "b", "c"));
        }

        @Test void theUsageShowsTheValueAsNeeded() {
            String help = cli(new Recorder(DEF), "fetch", "--help").out();
            assertThat(help).contains("--ids=<text>...");
            assertThat(help).doesNotContain("[=<text>");
        }
    }

    // ── 2. CLI wording ────────────────────────────────────────────────────────

    @Nested
    class CliWording {
        @Test void oneItemIsSingular() {
            String help = flat(cli(new Recorder(DEF), "issues", "--help").out());
            assertThat(help).contains("Each item not blank; at least 1 item; several: repeat the option.");
            assertThat(help).contains("2 to 5 items; several: repeat the option.");
            assertThat(help).doesNotContain("1 items");
            assertThat(help).contains("Each item one of open, done, closed (any case), also finished for done;");
        }

        @Test void readableLabels() {
            String help = cli(new Recorder(DEF), "issues", "--help").out();
            assertThat(help).contains("--status=<status>[,<status>...]");
            assertThat(help).contains("--pin=<pin>");
            assertThat(help).doesNotContain("not pinned>");
        }

        @Test void suggestionsOnlyForSimilarNames() {
            assertThat(cli(new Recorder(DEF), "issues", "--bogus").err()).doesNotContain("did you mean");
            assertThat(cli(new Recorder(DEF), "listDir", "--pth", "x").err()).contains("did you mean --path?");
            assertThat(cli(new Recorder(DEF), "issues", "--statsu", "open").err()).contains("did you mean --status?");
            assertThat(cli(new Recorder(DEF), "findfiles").err()).contains("did you mean findFiles?");
            assertThat(cli(new Recorder(DEF), "isues").err()).contains("did you mean issues?");
            assertThat(Suggestions.similar("bogus", List.of("focus"))).isEmpty();
            assertThat(Suggestions.similar("statsu", List.of("status"))).containsExactly("status");
            assertThat(Suggestions.similar("lable", List.of("label"))).containsExactly("label");
            assertThat(Suggestions.similar("contnet", List.of("content"))).containsExactly("content");
        }

        @Test void theSuggestionComesBeforeTheList() {
            assertThat(cli(new Recorder(DEF), "listDir", "--pth", "x").err())
                    .contains("--pth: is not a parameter of listDir; did you mean --path? the options are --path, --depth");
        }

        @Test void aMissingValueInTheValidatorsWords() {
            Run run = cli(new Recorder(DEF), "issues", "--value");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]: --value: needs a value");
            assertThat(run.err()).doesNotContain("Missing required parameter");
        }

        @Test void aBooleanThatIsNone() {
            assertThat(cli(new Recorder(DEF), "issues", "--dryRun=yes").err())
                    .contains("--dryRun: must be true or false, got \"yes\"");
        }
    }

    // ── 3. A flag takes true or false ─────────────────────────────────────────

    @Nested
    class FlagValues {
        @Test void onTheCli() {
            Recorder r = new Recorder(DEF);
            assertThat(cli(r, "issues", "--dryRun").exit()).isEqualTo(0);
            assertThat(cli(r, "issues", "--dryRun=false").exit()).isEqualTo(0);
            assertThat(cli(r, "issues", "--dryRun=TRUE").exit()).isEqualTo(0);
            assertThat(cli(r, "issues", "--dryRun", "false").exit()).isEqualTo(0);
            assertThat(r.calls.stream().map(c -> c.get("dryRun")).toList()).containsExactly(true, false, true, false).inOrder();
        }

        @Test void theUsageStillShowsASwitch() {
            String help = cli(new Recorder(DEF), "issues", "--help").out();
            // as a booleanType() option: bare, or with true or false
            assertThat(help).contains("[--dryRun[=<bool>]]");
        }

        @Test void onMcpAndRest() throws Exception {
            Recorder r = new Recorder(DEF);
            callText(r, "issues", "{\"dryRun\":false}");
            assertThat(r.calls.get(0)).containsEntry("dryRun", false);
            UniApiRestServer server = new UniApiRestServer(r).start(LOOPBACK, 0);
            try {
                assertThat(send(server, "POST", "/api/operations/issues", "{\"dryRun\":true}").statusCode()).isEqualTo(204);
                assertThat(r.calls.get(1)).containsEntry("dryRun", true);
            } finally {
                server.stop();
            }
        }
    }

    // ── 4. "Did you mean" on every transport ──────────────────────────────────

    @Nested
    class DidYouMeanEverywhere {
        @Test void inTheValidator() {
            List<Violation> v = ArgumentValidator.check(DEF, DEF.operations().get(0), Map.of("pth", "x"), Validation.STRICT);
            assertThat(v.get(0).message()).isEqualTo("is not a parameter of listDir; did you mean path? the parameters are path, depth");
            List<Violation> none = ArgumentValidator.check(DEF, DEF.operations().get(0), Map.of("zzz", "x"), Validation.STRICT);
            assertThat(none.get(0).message()).isEqualTo("is not a parameter of listDir; the parameters are path, depth");
        }

        @Test void onMcpAndRest() throws Exception {
            assertThat(callText(new Recorder(DEF), "listDir", "{\"pth\":\"x\"}"))
                    .isEqualTo("Error [BAD_ARGUMENT]: pth: is not a parameter of listDir; did you mean path? the parameters are path, depth");
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                HttpResponse<String> response = send(server, "POST", "/api/operations/listDir", "{\"pth\":\"x\"}");
                assertThat(response.statusCode()).isEqualTo(400);
                assertThat(JSON.readTree(response.body()).path("details").get(0).path("message").asText())
                        .contains("did you mean path?");
            } finally {
                server.stop();
            }
        }
    }

    // ── 5. A single value is reported where it was sent ───────────────────────

    @Nested
    class SingleValues {
        @Test void withoutAnIndex() throws Exception {
            assertThat(callText(new Recorder(DEF), "issues", "{\"status\":\"gold\"}"))
                    .isEqualTo("Error [BAD_ARGUMENT]: status: must be one of open, done, closed (in any case), or finished for done; got \"gold\"");
            // an array keeps its indexes
            assertThat(callText(new Recorder(DEF), "issues", "{\"status\":[\"open\",\"gold\"]}")).contains("status[1]:");
        }

        @Test void aSeparatorInAJsonStringGetsAHint() throws Exception {
            // round 23: a lone string with the separator is refused whatever its items, with how to send several
            assertThat(callText(new Recorder(DEF), "issues", "{\"status\":\"open,done\"}"))
                    .isEqualTo("Error [BAD_ARGUMENT]: status: is one string with \",\" in it; to give several, send an "
                            + "array: [\"open\",\"done\"]");
            assertThat(callText(new Recorder(DEF), "issues", "{\"status\":[\"open,done\"]}"))
                    .contains("status[0]: must be one of");
            assertThat(callText(new Recorder(DEF), "issues", "{\"status\":[\"open,done\"]}"))
                    .contains("send an array: [\"open\",\"done\"]");
        }

        @Test void theExecutorStillGetsAList() throws Exception {
            Recorder r = new Recorder(DEF);
            callText(r, "issues", "{\"status\":\"Finished\"}");
            assertThat(r.calls.get(0)).containsEntry("status", List.of("done"));
        }
    }

    // ── 6. Schemas say what the server accepts ────────────────────────────────

    @Nested
    class SchemasMatchLeniency {
        static final SchemaRegistry REGISTRY = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        static final tools.jackson.databind.ObjectMapper JSON3 = tools.jackson.databind.json.JsonMapper.builder().build();

        static boolean valid(Map<String, Object> schema, Object value) {
            Schema s = REGISTRY.getSchema(JSON3.valueToTree(schema));
            return s.validate(JSON3.valueToTree(value)).isEmpty();
        }

        static boolean accepted(ApiDefinition def, ParameterType type, Object value) {
            Operation op = operation("x").param(single("v", type).build()).build();
            ApiDefinition d = api("t", "1").operation(op).build();
            Map<String, Object> args = Arguments.prepare(d, d.operations().get(0), Map.of("v", value), Validation.STRICT);
            return ArgumentValidator.check(d, d.operations().get(0), args, Validation.STRICT).isEmpty();
        }

        @Test void acceptSingleIsAnyOfArrayOrItem() {
            ArrayType ids = arrayType(integerType().minValue(1L).build()).acceptSingle().build();
            Map<String, Object> schema = new JsonSchemas("#/$defs/").type(ids);
            assertThat(schema).containsKey("anyOf");
            assertThat(schema).containsEntry(JsonSchemas.ACCEPT_SINGLE_EXTENSION, true);
            for (Object value : List.of(5, List.of(5), List.of(5, 6), 0, "5", List.of(0), Map.of()))
                assertWithMessage(String.valueOf(value)).that(valid(schema, value)).isEqualTo(accepted(DEF, ids, value));
            // where one item is too few, the array alone
            assertThat(new JsonSchemas("#/$defs/").type(arrayType(integerType().build()).minItems(2).acceptSingle().build()))
                    .containsEntry("type", "array");
        }

        @Test void lenientEnumsKeepTheCanonicalValuesAndAcceptTheRest() {
            Map<String, Object> schema = new JsonSchemas("#/$defs/").type(STATUS);
            assertThat(schema).doesNotContainKey("enum");
            assertThat(JSON.valueToTree(schema).path("anyOf").get(0).path("enum").toString()).isEqualTo("[\"open\",\"done\",\"closed\"]");
            for (String value : List.of("open", "OPEN", "Done", "finished", "FINISHED", "gold", "open,done", "", " open"))
                assertWithMessage(value).that(valid(schema, value)).isEqualTo(accepted(DEF, STATUS, value));
            StringType exactCase = stringType().enumValues("basic", "pro").synonym("professional", "pro").build();
            Map<String, Object> synonyms = new JsonSchemas("#/$defs/").type(exactCase);
            for (String value : List.of("basic", "pro", "professional", "Pro", "gold"))
                assertWithMessage(value).that(valid(synonyms, value)).isEqualTo(accepted(DEF, exactCase, value));
            StringType odd = stringType().enumValues("a.b", "c+d", "not pinned").caseInsensitive().build();
            for (String value : List.of("A.B", "axb", "C+D", "cd", "Not Pinned"))
                assertWithMessage(value).that(valid(new JsonSchemas("#/$defs/").type(odd), value)).isEqualTo(accepted(DEF, odd, value));
        }

        @Test void theExportAgreesToo() throws Exception {
            ApiDefinition def = api("t", "1")
                    .type("Status", STATUS)
                    .type("Ids", arrayType(stringType().build()).acceptSingle().build())
                    .build();
            String doc = "https://oracle.uniapi.test/openapi.json";
            SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12,
                    rb -> rb.schemas(Map.of(doc, OpenApiExporter.toJson(def))));
            Schema status = registry.getSchema(SchemaLocation.of(doc + "#/components/schemas/Status"));
            Schema ids = registry.getSchema(SchemaLocation.of(doc + "#/components/schemas/Ids"));
            assertThat(status.validate(JSON3.valueToTree("Finished"))).isEmpty();
            assertThat(status.validate(JSON3.valueToTree("gold"))).isNotEmpty();
            assertThat(ids.validate(JSON3.valueToTree("a"))).isEmpty();
            assertThat(ids.validate(JSON3.valueToTree(List.of("a")))).isEmpty();
            assertThat(ids.validate(JSON3.valueToTree(5))).isNotEmpty();
        }

        @Test void roundTrips() {
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            Operation issues = back.operations().stream().filter(o -> o.name().equals("issues")).findFirst().orElseThrow();
            SingleParam status = (SingleParam) issues.params().stream().filter(p -> p.name().equals("status")).findFirst().orElseThrow();
            ArrayType at = (ArrayType) status.type();
            assertThat(at.acceptSingle()).isTrue();
            StringType item = (StringType) at.items();
            assertThat(item.enumValues()).containsExactly("open", "done", "closed").inOrder();
            assertThat(item.enumCaseInsensitive()).isTrue();
            assertThat(item.enumSynonyms()).containsExactly("finished", "done");
            ApiDefinition synonymsOnly = api("t", "1").operation(operation("x")
                    .param(single("plan", stringType().enumValues("basic", "pro").synonym("professional", "pro").build()).build())
                    .build()).build();
            ApiDefinition back2 = OpenApiImporter.fromString(OpenApiExporter.toJson(synonymsOnly));
            StringType plan = (StringType) ((SingleParam) back2.operations().get(0).params().get(0)).type();
            assertThat(plan.enumValues()).containsExactly("basic", "pro");
            assertThat(plan.enumSynonyms()).containsExactly("professional", "pro");
            assertThat(plan.enumCaseInsensitive()).isFalse();
        }

        @Test void theLiveSpecAndMcpSayIt() throws Exception {
            String live = JSON.writeValueAsString(new OpenApiSpecGenerator().generate(DEF, "http://x"));
            assertThat(live).contains("\"anyOf\"");
            McpHandler handler = new McpHandler(new Recorder(DEF));
            JsonNode tools = mcp(handler, "tools/list", "{}");
            JsonNode issues = null;
            for (JsonNode t : tools.path("result").path("tools")) if (t.path("name").asText().equals("issues")) issues = t;
            JsonNode status = issues.path("inputSchema").path("properties").path("status");
            assertThat(status.path("anyOf").get(0).path("type").asText()).isEqualTo("array");
            assertThat(status.path(JsonSchemas.SPLIT_EXTENSION).asText()).isEqualTo(",");
        }
    }

    // ── 7. A server's violations resolve on the client ────────────────────────

    @Nested
    class RemoteViolationsResolve {
        @Test void theApisExitCodeHolds() {
            ApiDefinition def = api("mock", "1")
                    .error(error(StandardErrors.BAD_ARGUMENT.code(), "Bad argument").exitCode(3).build())
                    .operation(operation("grant").param(single("quantity", integerType().minValue(1L).build()).build()).build())
                    .build();
            UniApiRestServer server = new UniApiRestServer(new Recorder(def)).start(LOOPBACK, 0);
            try {
                RemoteRestExecutor client = new RemoteRestExecutor(def, "http://" + LOOPBACK + ":" + server.port());
                ExecutionOutcome outcome = client.execute(def.operations().get(0), Map.of("quantity", 0));
                OperationError error = ((ExecutionOutcome.Failure) outcome).error();
                assertThat(error).isInstanceOf(ArgumentErrors.class);
                assertThat(error.resolvedExitCode()).isEqualTo(3);
                assertThat(error.resolvedHttpStatus()).isEqualTo(400);
            } finally {
                server.stop();
            }
        }
    }

    // ── 8. REST: wrong method, unknown route ──────────────────────────────────

    @Nested
    class RestRoutes {
        @Test void aWrongMethodIs405WithAllow() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                // round 5: a known operation; an unknown one is 404 UNKNOWN_OPERATION whatever the method
                HttpResponse<String> response = send(server, "GET", "/api/operations/issues", null);
                assertThat(response.statusCode()).isEqualTo(405);
                assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/json");
                assertThat(response.headers().firstValue("Allow").orElse("")).contains("POST");
                JsonNode body = JSON.readTree(response.body());
                assertThat(body.path("code").asText()).isEqualTo(UniApiRestServer.METHOD_NOT_ALLOWED);
                assertThat(body.path("message").asText()).startsWith("GET is not allowed on /api/operations/issues");
                HttpResponse<String> own = send(server, "DELETE", "/dirs", null);
                assertThat(own.statusCode()).isEqualTo(405);
                assertThat(own.headers().firstValue("Allow").orElse("")).contains("GET");
            } finally {
                server.stop();
            }
        }

        @Test void anUnknownRouteIsAJson404() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                // round 4: UNKNOWN_OPERATION only on uni-api's paths, here near the operation at /dirs
                HttpResponse<String> response = send(server, "GET", "/dirs/nothing/here", null);
                assertThat(response.statusCode()).isEqualTo(404);
                assertThat(response.headers().firstValue("Content-Type").orElse("")).contains("application/json");
                JsonNode body = JSON.readTree(response.body());
                assertThat(body.path("code").asText()).isEqualTo("UNKNOWN_OPERATION");
                assertThat(body.path("message").asText()).isEqualTo("No operation at GET /dirs/nothing/here");
            } finally {
                server.stop();
            }
        }
    }

    // ── 9. Consistency ────────────────────────────────────────────────────────

    @Nested
    class Consistency {
        @Test void anEmptyStringIsShownToo() {
            assertThat(ArgumentValidator.checkValue(DEF, stringType().notBlank().build(), "", "name", Validation.STRICT, false)
                    .get(0).message()).isEqualTo("must not be blank, got \"\"");
        }

        @Test void severalParametersOnTheCli() {
            Run run = cli(new Recorder(DEF), "compare");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]: Compare with one of --other, --rev or --model\n");
        }

        @Test void severalParametersElsewhere() throws Exception {
            assertThat(callText(new Recorder(DEF), "compare", "{}"))
                    .isEqualTo("Error [BAD_ARGUMENT]: Compare with one of other, rev or model");
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                HttpResponse<String> response = send(server, "POST", "/api/operations/compare", "{}");
                JsonNode body = JSON.readTree(response.body());
                assertThat(body.path("message").asText()).isEqualTo("Compare with one of other, rev or model");
                assertThat(body.path("details").get(0).path("message").asText()).isEqualTo("Compare with one of other, rev or model");
                assertThat(body.path("details").get(0).path("parameters").toString()).isEqualTo("[\"other\",\"rev\",\"model\"]");
                // a CLI in front of the server names them as options again
                RemoteRestExecutor client = new RemoteRestExecutor(DEF, "http://" + LOOPBACK + ":" + server.port());
                assertThat(cli(client, "compare").err()).contains("Error [BAD_ARGUMENT]: Compare with one of --other, --rev or --model");
            } finally {
                server.stop();
            }
        }

        @Test void withoutAPlaceholderTheNamesComeFirst() {
            Violation v = Violation.about(List.of("from", "to"), "invalid", "give only one");
            assertThat(ArgumentErrors.message(List.of(v), x -> "--" + x.path())).isEqualTo("--from or --to: give only one");
            assertThat(v.toString()).isEqualTo("from or to: give only one");
        }
    }
}
