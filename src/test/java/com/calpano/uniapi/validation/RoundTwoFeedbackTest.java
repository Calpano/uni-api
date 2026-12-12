package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.OpenApiSpecGenerator;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.Executors;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.io.JsonSchemas;
import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StringType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The decisions of 2026-12-11 on the second round of downstream feedback: one test group per item. See
 * {@code doc/features/argument-validation.adoc}, {@code api-wide-errors.adoc} and {@code cli-customisation.adoc}.
 */
class RoundTwoFeedbackTest {

    static final String LOOPBACK = "127.0.0.1";
    static final ObjectMapper JSON = new ObjectMapper();
    static final HttpClient HTTP = HttpClient.newHttpClient();

    static final StringType STATUS = stringType().enumValues("open", "done", "closed").caseInsensitive()
            .synonym("finished", "done").build();

    static final ApiDefinition DEF = api("adir", "1")
            .param(single("call", stringType().build()).build())
            .operation(operation("findFiles")
                    .param(single("root", stringType().notBlank().build()).build())
                    .param(single("query", stringType().build()).required(true).build())
                    .result(result(arrayType(stringType().build()).build()).build())
                    .build())
            .operation(operation("grant")
                    .param(single("quantity", integerType().minValue(1L).maxValue(100L).build()).description("How many.").build())
                    .param(single("plan", stringType().enumValues("basic", "pro").caseInsensitive()
                            .synonym("professional", "pro").build()).build())
                    .param(single("code", stringType().pattern("^[a-z]{3}$", "three lower-case letters").build()).build())
                    .param(single("name", stringType().minLength(3).maxLength(20).notBlank().build()).build())
                    .param(single("dry", booleanType()).build())
                    .param(positional(0, stringType().build()).name("file").required(false).build())
                    .result(result(stringType().build()).build())
                    .build())
            .operation(operation("cards")
                    .param(list("status", STATUS).split(",").acceptSingle().build())
                    .param(list("label", stringType().build()).build())
                    .param(single("ids", arrayType(integerType().build()).acceptSingle().build()).build())
                    .param(single("filter", objectType()
                            .property("tags", arrayType(stringType().build()).acceptSingle().build()).build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("put")
                    .param(single("json", objectType().build()).shortAlias("j").build())
                    .param(flag("dryRun").build())
                    .result(result(objectType().property("ok", booleanType()).build()).build())
                    .build())
            .operation(operation("check")
                    .param(positional(0, stringType().build()).name("name").build())
                    .build())
            .operation(operation("health").withoutParam("call").http(com.calpano.uniapi.model.core.HttpMethod.GET, "/health")
                    .result(result(objectType().property("ok", booleanType()).build()).build())
                    .build())
            .operation(operation("ping").withoutParam("call").build())
            .operation(operation("status").withoutParam("call").http(com.calpano.uniapi.model.core.HttpMethod.GET, "/status").build())
            .operation(operation("search").http(com.calpano.uniapi.model.core.HttpMethod.GET, "/search")
                    .param(list("status", STATUS).split(",").build())
                    .build())
            .build();

    /** Records what gets through; {@code check} rejects a name the way only the executor can. */
    static class Recorder implements IExecutor {
        final ApiDefinition def;
        final List<Map<String, Object>> calls = new ArrayList<>();

        Recorder(ApiDefinition def) { this.def = def; }

        @Override public ApiDefinition definition() { return def; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            if (op.name().equals("check")) return ExecutionOutcome.badArgument("name", "is taken");
            if (op.name().equals("findFiles")) return new ExecutionOutcome.Success(List.of("a"));
            if (op.name().equals("cards") || op.name().equals("put") || op.name().equals("health"))
                return new ExecutionOutcome.Success(Map.of("ok", true));
            return new ExecutionOutcome.Success("ok");
        }
    }

    record Run(int exit, String out, String err) {}

    static Run cli(IExecutor executor, String... args) {
        StringWriter out = new StringWriter(), err = new StringWriter();
        int exit = new UniApiCliRunner(executor, new PrintWriter(out), new PrintWriter(err)).run(args);
        return new Run(exit, out.toString(), err.toString());
    }

    static JsonNode mcp(McpHandler handler, String method, String params) throws Exception {
        return JSON.readTree(handler.handle(
                "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"" + method + "\",\"params\":" + params + "}"));
    }

    static McpHandler mcp2025(IExecutor executor) throws Exception {
        McpHandler handler = new McpHandler(executor);
        mcp(handler, "initialize", "{\"protocolVersion\":\"2025-06-18\"}");
        return handler;
    }

    static JsonNode call(McpHandler handler, String tool, String arguments) throws Exception {
        return mcp(handler, "tools/call", "{\"name\":\"" + tool + "\",\"arguments\":" + arguments + "}").path("result");
    }

    /** Help text with its line breaks and indentation as single spaces. */
    static String flat(String help) {
        return help.replaceAll("\\s+", " ");
    }

    static String text(JsonNode result) {
        return result.path("content").get(0).path("text").asText();
    }

    static JsonNode tool(JsonNode toolsList, String name) {
        for (JsonNode t : toolsList.path("result").path("tools")) if (t.path("name").asText().equals(name)) return t;
        throw new AssertionError("no tool " + name);
    }

    // ── 1. A missing option does not hide an unknown one ──────────────────────

    @Nested
    class UnknownOptionsWithViolations {
        @Test void bothAreReportedInOneError() {
            Recorder r = new Recorder(DEF);
            Run run = cli(r, "findFiles", "--root", "X", "--pattern", "Invoice");
            assertThat(run.exit()).isEqualTo(2);
            // round 8: the unknown option was told the one required option that is missing; round 17: only where it
            // is the only option left off the line, and --call is left off too
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]: 2 invalid arguments:\n--pattern: is not a parameter "
                    + "of findFiles; the options are --root, --query, --call, --format, --json\n--query: is required");
            assertThat(run.err()).doesNotContain("did you mean");
            // round 18: not even where it is the only one left off; the one missing is reported as missing
            Run only = cli(new Recorder(DEF), "findFiles", "--root", "X", "--call", "c", "--pattern", "Invoice");
            assertThat(only.err()).contains("--pattern: is not a parameter of findFiles; the options are ");
            assertThat(only.err()).doesNotContain("did you mean");
            assertThat(only.err()).contains("--query: is required");
            assertThat(run.err()).contains("Try 'adir findFiles --help'");
            assertThat(r.calls).isEmpty();
        }

        @Test void anUnknownOptionComesWithTheOtherViolations() {
            Run run = cli(new Recorder(DEF), "findFiles", "--query", "q", "--root", " ", "--bogus");
            assertThat(run.err()).contains("--root: must not be blank, got \" \"");
            assertThat(run.err()).contains("--bogus: is not a parameter of findFiles");
        }

        @Test void offStillReportsUnknownOptions() {
            IExecutor off = new Recorder(DEF) {
                @Override public Validation validation() { return Validation.OFF; }
            };
            Run run = cli(off, "findFiles", "--query", "q", "--bogus");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("--bogus: is not a parameter of findFiles");
        }
    }

    // ── 2. An executor's BAD_ARGUMENT looks like the validator's ──────────────

    @Nested
    class ExecutorBadArgumentOnTheCli {
        @Test void aPositionalIsNamedAsTheCliShowsIt() {
            Run run = cli(new Recorder(DEF), "check", "max");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]: <name>: is taken");
            assertThat(run.err()).contains("Try 'adir check --help'");
        }

        @Test void aBareBadArgumentGetsTheHintToo() {
            IExecutor bare = new Recorder(DEF) {
                @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
                    return ExecutionOutcome.badArgument("The range is empty");
                }
            };
            Run run = cli(bare, "ping");
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]: The range is empty");
            assertThat(run.err()).contains("Try 'adir ping --help'");
            assertThat(run.exit()).isEqualTo(2);
        }

        @Test void otherErrorsGetNoHint() {
            IExecutor failing = new Recorder(DEF) {
                @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
                    return new ExecutionOutcome.Failure(error("NOT_FOUND", "No such thing").build());
                }
            };
            assertThat(cli(failing, "ping").err()).doesNotContain("Try ");
        }
    }

    // ── 3. A parameter named json ─────────────────────────────────────────────

    @Nested
    class JsonParameter {
        @Test void theParameterKeepsJsonAndTheOutputFlagIsOutputJson() throws Exception {
            Recorder r = new Recorder(DEF);
            Run run = cli(r, "put", "-j", "{\"a\":1}", "--dryRun", "--output-json");
            assertThat(run.exit()).isEqualTo(0);
            assertThat(JSON.readTree(run.out()).path("ok").asBoolean()).isTrue();
            assertThat(r.calls.get(0)).containsEntry("json", "{\"a\":1}");
            String help = flat(cli(r, "put", "--help").out());
            assertThat(help).contains("--output-json");
            assertThat(help).contains("--json is this command's parameter json");
        }

        @Test void aBareJsonSaysWhatToUse() {
            Run run = cli(new Recorder(DEF), "put", "-j", "{}", "--dryRun", "--json");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("for JSON output use --output-json");
        }

        @Test void withoutSuchAParameterJsonIsTheOutputFlag() throws Exception {
            Run run = cli(new Recorder(DEF), "findFiles", "--query", "q", "--json");
            assertThat(JSON.readTree(run.out()).isArray()).isTrue();
        }
    }

    // ── 4. Help shows constraints ─────────────────────────────────────────────

    @Nested
    class HelpShowsConstraints {
        @Test void rangesEnumsPatternsAndLengths() {
            String help = flat(cli(new Recorder(DEF), "grant", "--help").out());
            assertThat(help).contains("How many. 1 to 100.");
            assertThat(help).contains("--plan=<basic|pro> In any case; also professional for pro.");
            assertThat(help).contains("Must be three lower-case letters.");
            assertThat(help).contains("3 to 20 characters; not blank.");
        }

        @Test void aListSaysHowToGiveSeveral() {
            String help = flat(cli(new Recorder(DEF), "cards", "--help").out());
            assertThat(help).doesNotContain("\\Q");
            assertThat(help).contains("Each item one of open, done, closed (any case), also finished for done; several: repeat the option, or separate them with commas.");
        }

        @Test void theEnumMessageNamesSynonyms() {
            Run run = cli(new Recorder(DEF), "grant", "--plan", "gold");
            assertThat(run.err()).contains("--plan: must be one of basic, pro (in any case), or professional for pro; got \"gold\"");
        }
    }

    // ── 5. A boolean option is a switch too ───────────────────────────────────

    @Nested
    class BooleanSwitch {
        @Test void bareMeansTrue() {
            Recorder r = new Recorder(DEF);
            assertThat(cli(r, "grant", "--dry", "f.txt").exit()).isEqualTo(0);
            assertThat(r.calls.get(0)).containsEntry("dry", "true");
            assertThat(r.calls.get(0)).containsEntry("file", "f.txt");
        }

        @Test void aValueStillWorks() {
            Recorder r = new Recorder(DEF);
            cli(r, "grant", "--dry", "false");
            cli(r, "grant", "--dry=TRUE");
            assertThat(r.calls.get(0)).containsEntry("dry", "false");
            assertThat(r.calls.get(1)).containsEntry("dry", "true");
        }

        @Test void anythingElseIsABadArgument() {
            Run run = cli(new Recorder(DEF), "grant", "--dry=yes");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("Error [BAD_ARGUMENT]:");
        }
    }

    // ── 6. Wording ────────────────────────────────────────────────────────────

    @Nested
    class Wording {
        @Test void theValueOfAnUnknownOptionIsNotCalledAnOption() {
            Run run = cli(new Recorder(DEF), "findFiles", "--query", "q", "--pattern", "x");
            assertThat(run.err()).contains("--pattern: is not a parameter of findFiles");
            assertThat(run.err()).doesNotContain("'x'");
            assertThat(run.err()).doesNotContain("\"x\"");
        }

        @Test void aSurplusArgumentIsUnexpected() {
            Run run = cli(new Recorder(DEF), "check", "a", "b");
            assertThat(run.err()).contains("\"b\": is not expected; check takes only <name>");
        }

        @Test void suggestionsOnlyForSimilarCommands() {
            Run unrelated = cli(new Recorder(DEF), "nosuchcmd");
            assertThat(unrelated.exit()).isEqualTo(2);
            assertThat(unrelated.err()).contains("Error [UNKNOWN_OPERATION]: Unknown operation \"nosuchcmd\"\n");
            assertThat(unrelated.err()).doesNotContain("did you mean");
            assertThat(cli(new Recorder(DEF), "grnat").err()).contains("did you mean grant?");
            assertThat(cli(new Recorder(DEF), "find").err()).contains("did you mean findFiles?");
        }

        @Test void similarOptionsAreSuggested() {
            assertThat(cli(new Recorder(DEF), "findFiles", "--query", "q", "--rot", "x").err())
                    .contains("did you mean --root?");
        }

    }

    // ── 7. Lists split at a separator ─────────────────────────────────────────

    @Nested
    class Split {
        @Test void onTheCliWithRepeatedOptionsToo() {
            Recorder r = new Recorder(DEF);
            Run run = cli(r, "cards", "--status", "open,DONE", "--status", "finished", "--label", "a,b");
            assertThat(run.exit()).isEqualTo(0);
            assertThat(r.calls.get(0)).containsEntry("status", List.of("open", "done", "done"));
            assertThat(r.calls.get(0)).containsEntry("label", List.of("a,b"));
        }

        @Test void eachItemIsChecked() {
            Run run = cli(new Recorder(DEF), "cards", "--status", "open,gold");
            assertThat(run.err()).contains("--status: must be one of open, done, closed (in any case), or finished for done; got \"gold\"");
        }

        @Test void inARestQuery() throws Exception {
            Recorder r = new Recorder(DEF);
            UniApiRestServer server = new UniApiRestServer(r).start(LOOPBACK, 0);
            try {
                HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create(
                        "http://" + LOOPBACK + ":" + server.port() + "/search?status=open,Done&status=closed")).GET().build(),
                        HttpResponse.BodyHandlers.ofString());
                assertThat(response.statusCode()).isEqualTo(204);
                assertThat(r.calls.get(0)).containsEntry("status", List.of("open", "done", "closed"));
            } finally {
                server.stop();
            }
        }

        @Test void notOnJsonTransports() throws Exception {
            JsonNode result = call(mcp2025(new Recorder(DEF)), "cards", "{\"status\":[\"open,done\"]}");
            assertThat(result.path("isError").asBoolean()).isTrue();
        }

        @Test void writtenToSchemasAndTheModel() throws Exception {
            ListParam status = (ListParam) DEF.operations().get(2).params().get(0);
            assertThat(new JsonSchemas("#/$defs/").param(status)).containsEntry(JsonSchemas.SPLIT_EXTENSION, ",");
            ListParam back = (ListParam) ModelBuilder.fromJson(ModelBuilder.toJson(status), com.calpano.uniapi.model.param.Parameter.class);
            assertThat(back.split()).isEqualTo(",");
            assertThat(back.acceptSingle()).isTrue();
            assertThrows(IllegalArgumentException.class, () -> list("x", stringType().build()).split(""));
        }
    }

    // ── 8. notBlank ───────────────────────────────────────────────────────────

    @Nested
    class NotBlank {
        static final StringType NAME = stringType().notBlank().build();

        @Test void blankFails() {
            ApiDefinition def = api("t", "1").build();
            assertThat(ArgumentValidator.checkValue(def, NAME, "  ", "name", Validation.STRICT, false).get(0).message())
                    .isEqualTo("must not be blank, got \"  \"");
            assertThat(ArgumentValidator.checkValue(def, NAME, "", "name", Validation.LENIENT, false).get(0).rule())
                    .isEqualTo("notBlank");
            assertThat(ArgumentValidator.checkValue(def, NAME, " x ", "name", Validation.STRICT, false)).isEmpty();
        }

        @Test void schemasSayIt() {
            Map<String, Object> schema = new JsonSchemas("#/$defs/").type(NAME);
            assertThat(schema).containsEntry("pattern", "\\S");
            assertThat(schema).containsEntry(JsonSchemas.NOT_BLANK_EXTENSION, true);
            Map<String, Object> withPattern = new JsonSchemas("#/$defs/").type(stringType().pattern("^a").notBlank().build());
            assertThat(withPattern).containsEntry("pattern", "^a");
            assertThat(withPattern).containsEntry(JsonSchemas.NOT_BLANK_EXTENSION, true);
        }

        @Test void survivesOpenApiAndJson() throws Exception {
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            Operation op = back.operations().stream().filter(o -> o.name().equals("findFiles")).findFirst().orElseThrow();
            StringType root = (StringType) ((SingleParam) op.params().stream().filter(p -> p.name().equals("root"))
                    .findFirst().orElseThrow()).type();
            assertThat(root.notBlank()).isTrue();
            assertThat(root.pattern()).isNull();
            StringType json = (StringType) ModelBuilder.fromJson(ModelBuilder.toJson(NAME), com.calpano.uniapi.model.param.ParameterType.class);
            assertThat(json.notBlank()).isTrue();
            assertThat(ModelBuilder.toJson(stringType().build())).doesNotContain("notBlank");
        }
    }

    // ── 9. Standard codes resolve without a definition ────────────────────────

    @Nested
    class StandardCodesResolve {
        @Test void badArgument() {
            OperationError e = StandardErrors.badArgument("from must be before to");
            assertThat(e.resolvedHttpStatus()).isEqualTo(400);
            assertThat(e.resolvedExitCode()).isEqualTo(2);
            ExecutionOutcome.Failure f = ExecutionOutcome.badArgument("x");
            assertThat(f.error().resolvedExitCode()).isEqualTo(2);
        }

        @Test void everyStandardCodeAndNoOther() {
            assertThat(error("UNREACHABLE", "down").build().resolvedHttpStatus()).isEqualTo(503);
            assertThat(error("UNKNOWN_OPERATION", "?").build().resolvedHttpStatus()).isEqualTo(404);
            assertThat(error("NOT_ACCEPTABLE", "?").build().resolvedExitCode()).isEqualTo(2);
            OperationError own = error("NOT_FOUND", "?").build();
            assertThat(own.resolvedHttpStatus()).isEqualTo(500);
            assertThat(own.resolvedExitCode()).isEqualTo(1);
            // what an error says itself still wins
            assertThat(error("BAD_ARGUMENT", "?").exitCode(64).build().resolvedExitCode()).isEqualTo(64);
        }
    }

    // ── 10. Leaving out several or all API errors ─────────────────────────────

    @Nested
    class WithoutErrors {
        static final OperationError IO = error("IO_ERROR", "I/O").httpStatus(500).exitCode(3).build();
        static final OperationError FORBIDDEN = error("FORBIDDEN", "No").httpStatus(403).build();
        static final OperationError NOT_FOUND = error("NOT_FOUND", "Not found").httpStatus(404).build();

        static ApiDefinition def(Operation op) {
            return api("t", "1").error(IO).error(FORBIDDEN).error(NOT_FOUND).operation(op).build();
        }

        static List<String> codes(ApiDefinition def) {
            return def.errorsOf(def.operations().get(0)).stream().map(OperationError::code).toList();
        }

        @Test void several() {
            ApiDefinition def = def(operation("a").withoutErrors("IO_ERROR", "FORBIDDEN").build());
            assertThat(codes(def)).contains("NOT_FOUND");
            assertThat(codes(def)).containsNoneOf("IO_ERROR", "FORBIDDEN");
        }

        @Test void byTheDeclaredError() {
            assertThat(codes(def(operation("a").withoutError(IO).build()))).doesNotContain("IO_ERROR");
        }

        @Test void all() throws Exception {
            ApiDefinition def = def(operation("a").withoutApiErrors().build());
            assertThat(codes(def)).containsNoneOf("IO_ERROR", "FORBIDDEN", "NOT_FOUND");
            assertThat(codes(def)).contains("BAD_ARGUMENT");
            ApiDefinition json = ModelBuilder.fromJson(ModelBuilder.toJson(def), ApiDefinition.class);
            assertThat(codes(json)).containsNoneOf("IO_ERROR", "FORBIDDEN", "NOT_FOUND");
            ApiDefinition imported = OpenApiImporter.fromString(OpenApiExporter.toJson(def));
            assertThat(codes(imported)).containsNoneOf("IO_ERROR", "FORBIDDEN", "NOT_FOUND");
            String help = cli(new Recorder(def), "a", "--help").out();
            assertThat(help).doesNotContain("IO_ERROR");
        }

        @Test void standardOnesStillCannotBeLeftOut() {
            assertThrows(IllegalArgumentException.class, () -> api("t", "1").error(IO)
                    .operation(operation("a").withoutErrors("IO_ERROR", "BAD_ARGUMENT").build()).build());
        }
    }

    // ── 11. BAD_ARGUMENT documented for every operation on POST /api/operations ─

    @Nested
    class BadArgumentInOpenApi {
        @SuppressWarnings("unchecked")
        @Test void liveSpec() {
            Map<String, Object> spec = new OpenApiSpecGenerator().generate(DEF, "http://x");
            Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
            Map<String, Object> ping = (Map<String, Object>) ((Map<String, Object>) paths.get("/api/operations/ping")).get("post");
            assertThat((Map<String, Object>) ping.get("responses")).containsKey("400");
            // its own path and no parameters: nothing else in the request is looked at
            Map<String, Object> status = (Map<String, Object>) ((Map<String, Object>) paths.get("/status")).get("get");
            assertThat((Map<String, Object>) status.get("responses")).doesNotContainKey("400");
        }

        @Test void export() {
            var openApi = OpenApiExporter.toOpenApi(DEF);
            assertThat(openApi.getPaths().get("/ping").getPost().getResponses()).containsKey("400");
            assertThat(openApi.getPaths().get("/status").getGet().getResponses()).doesNotContainKey("400");
        }
    }

    // ── 12. API-wide parameters once in the live spec ─────────────────────────

    @Nested
    class LiveSpecParams {
        @SuppressWarnings("unchecked")
        @Test void componentsAndReferences() {
            Map<String, Object> spec = new OpenApiSpecGenerator().generate(DEF, "http://x");
            assertThat(spec.get(OpenApiExporter.API_PARAMS_EXTENSION)).isEqualTo(List.of("call"));
            Map<String, Object> parameters = (Map<String, Object>) ((Map<String, Object>) spec.get("components")).get("parameters");
            assertThat(((Map<String, Object>) parameters.get("call")).get("in")).isEqualTo("query");
            Map<String, Object> search = (Map<String, Object>) ((Map<String, Object>) ((Map<String, Object>) spec.get("paths"))
                    .get("/search")).get("get");
            assertThat((List<Object>) search.get("parameters")).contains(Map.of("$ref", "#/components/parameters/call"));
            ApiDefinition back = OpenApiImporter.fromString(new ObjectMapperHolder().write(spec));
            assertThat(back.params().stream().map(p -> p.name()).toList()).containsExactly("call");
        }
    }

    static final class ObjectMapperHolder {
        String write(Object o) {
            try {
                return JSON.writeValueAsString(o);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }

    // ── 13. Client-side errors of an executor ─────────────────────────────────

    @Nested
    class ClientErrors {
        static final OperationError NOT_RUNNING = error("NOT_RUNNING", "The server is not running").exitCode(5).build();

        /** As backstart-mock's control client: a server that is down is NOT_RUNNING, exit 5. */
        static final class Control extends RemoteRestExecutor {
            Control(ApiDefinition def) { super(def, "http://" + LOOPBACK + ":1"); }

            @Override public List<OperationError> clientErrors() { return List.of(NOT_RUNNING); }
            @Override public List<String> replacedErrors() { return List.of(StandardErrors.UNREACHABLE.code()); }
            @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
                ExecutionOutcome outcome = super.execute(op, args);
                if (outcome instanceof ExecutionOutcome.Failure(OperationError e) && e.code().equals(StandardErrors.UNREACHABLE.code()))
                    return new ExecutionOutcome.Failure(error("NOT_RUNNING", "Start it with: mock start").build());
                return outcome;
            }
        }

        @Test void resolvedAndListedOnTheClientOnly() {
            Control control = new Control(DEF);
            Run run = cli(control, "ping");
            assertThat(run.err()).contains("Error [NOT_RUNNING]: Start it with: mock start");
            assertThat(run.exit()).isEqualTo(5);
            String help = cli(control, "ping", "--help").out();
            assertThat(help).containsMatch("(?m)^\\s*5\\s+NOT_RUNNING$");
            assertThat(help).doesNotContain("UNREACHABLE");
            assertThat(help).contains("BAD_RESPONSE");
            assertThat(new OpenApiSpecGenerator().generate(control.definition(), "http://x").toString()).doesNotContain("NOT_RUNNING");
            assertThat(OpenApiExporter.toJson(control.definition())).doesNotContain("NOT_RUNNING");
            assertThat(control.errorsOf(control.definition().operations().get(0)).stream().map(OperationError::code).toList())
                    .contains("NOT_RUNNING");
        }

        @Test void theApisDeclarationWins() {
            ApiDefinition def = api("t", "1").error(error("NOT_RUNNING", "Down").exitCode(7).build())
                    .operation(operation("ping").build()).build();
            Control control = new Control(def);
            assertThat(control.resolveError(def.operations().get(0), error("NOT_RUNNING", "x").build()).resolvedExitCode())
                    .isEqualTo(7);
        }
    }

    // ── 14. No empty outputSchema ─────────────────────────────────────────────

    @Nested
    class OutputSchema {
        @Test void leftOutForAnObjectWithoutProperties() throws Exception {
            McpHandler handler = mcp2025(new Recorder(DEF));
            JsonNode list = mcp(handler, "tools/list", "{}");
            assertThat(tool(list, "cards").has("outputSchema")).isFalse();
            assertThat(tool(list, "health").has("outputSchema")).isTrue();
            // structuredContent needs no outputSchema (MCP 2025-06-18)
            JsonNode result = call(handler, "cards", "{}");
            assertThat(result.path("structuredContent").path("ok").asBoolean()).isTrue();
        }
    }

    // ── 15. Running an executor as an adapter does ────────────────────────────

    @Nested
    class ValidatedExecutor {
        @Test void checksResolvesAndCatches() {
            ApiDefinition def = api("t", "1").error(error(StandardErrors.BAD_ARGUMENT, "Bad").exitCode(64).build())
                    .operation(operation("grant").param(single("quantity", integerType().minValue(1L).build()).build()).build())
                    .operation(operation("boom").build())
                    .build();
            Recorder r = new Recorder(def) {
                @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
                    if (op.name().equals("boom")) throw new IllegalStateException("kaputt");
                    return super.execute(op, args);
                }
            };
            IExecutor validated = Executors.validated(r);
            Operation grant = def.operations().get(0);
            ExecutionOutcome bad = validated.execute(grant, Map.of("quantity", 0));
            assertThat(bad).isInstanceOf(ExecutionOutcome.Failure.class);
            OperationError e = ((ExecutionOutcome.Failure) bad).error();
            assertThat(e).isInstanceOf(ArgumentErrors.class);
            assertThat(e.message()).isEqualTo("quantity: must be at least 1, got 0");
            assertThat(e.resolvedExitCode()).isEqualTo(64);
            assertThat(e.resolvedHttpStatus()).isEqualTo(400);
            // JSON: "5" is no integer; text from the CLI is
            assertThat(validated.execute(grant, Map.of("quantity", "5"))).isInstanceOf(ExecutionOutcome.Failure.class);
            assertThat(validated.execute(grant, TextArguments.of(Map.of("quantity", "5")))).isInstanceOf(ExecutionOutcome.Success.class);
            assertThat(r.calls).hasSize(1);
            ExecutionOutcome boom = validated.execute(def.operations().get(1), Map.of());
            assertThat(((ExecutionOutcome.Failure) boom).error().code()).isEqualTo("INTERNAL_ERROR");
            assertThat(((ExecutionOutcome.Failure) boom).error().message()).isEqualTo("boom failed: kaputt");
            assertThat(Executors.validated(validated)).isSameInstanceAs(validated);
        }
    }

    // ── 16. Small things ──────────────────────────────────────────────────────

    @Nested
    class Small {
        @Test void booleanTypeBuildsLikeTheOthers() {
            BooleanType b = booleanType().description("Whether to").build();
            assertThat(b.description()).isEqualTo("Whether to");
            assertThat(booleanType().description()).isNull();
            assertThat(ModelBuilder.toJson(single("x", booleanType()).build())).doesNotContain("build");
        }

        @Test void acceptSingleOnJsonTransports() throws Exception {
            Recorder r = new Recorder(DEF);
            McpHandler handler = mcp2025(r);
            JsonNode result = call(handler, "cards",
                    "{\"status\":\"Open\",\"ids\":5,\"filter\":{\"tags\":\"x\"}}");
            assertThat(result.path("isError").asBoolean()).isFalse();
            assertThat(r.calls.get(0)).containsEntry("status", List.of("open"));
            assertThat(r.calls.get(0)).containsEntry("ids", List.of(5));
            assertThat(r.calls.get(0)).containsEntry("filter", Map.of("tags", List.of("x")));
            // without acceptSingle a single value stays a type error
            JsonNode label = call(handler, "cards", "{\"label\":\"x\"}");
            assertThat(text(label)).contains("label: must be a JSON array");
        }

        @Test void acceptSingleIsNotForText() {
            // the CLI's JSON text for an array is not wrapped
            Recorder r = new Recorder(DEF);
            assertThat(cli(r, "cards", "--ids", "[1,2]").exit()).isEqualTo(0);
            assertThat(r.calls.get(0)).containsEntry("ids", "[1,2]");
        }

        @Test void acceptSingleInSchemasAndOpenApi() {
            SingleParam ids = (SingleParam) DEF.operations().get(2).params().get(2);
            assertThat(new JsonSchemas("#/$defs/").param(ids)).containsEntry(JsonSchemas.ACCEPT_SINGLE_EXTENSION, true);
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            Operation cards = back.operations().stream().filter(o -> o.name().equals("cards")).findFirst().orElseThrow();
            SingleParam backIds = (SingleParam) cards.params().stream().filter(p -> p.name().equals("ids")).findFirst().orElseThrow();
            assertThat(((ArrayType) backIds.type()).acceptSingle()).isTrue();
        }

        @Test void jsonOf200StillReads() {
            String old = "{\"@type\":\"list\",\"name\":\"tag\",\"required\":false,\"allowNull\":false,"
                    + "\"itemType\":{\"@type\":\"array\",\"items\":{\"@type\":\"string\",\"enumValues\":[]},\"minItems\":0},"
                    + "\"minSize\":0}";
            ListParam back = (ListParam) ModelBuilder.fromJson(old, com.calpano.uniapi.model.param.Parameter.class);
            assertThat(back.split()).isNull();
            assertThat(back.acceptSingle()).isFalse();
            assertThat(((ArrayType) back.itemType()).acceptSingle()).isFalse();
            String written = ModelBuilder.toJson(list("tag", stringType().build()).build());
            assertThat(written).doesNotContain("split");
            assertThat(written).doesNotContain("acceptSingle");
        }
    }
}
