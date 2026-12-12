package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.shell;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Recorder;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.Run;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.cli;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-24 feedback, decided 2026-12-12: no request may succeed without doing what was asked; a hint must be provably
 * right; refusing is better than guessing. MCP {@code arguments} that are no object are refused; a JSON key given
 * twice is refused; the items of a list that splits are trimmed, and a value with no item is refused; no suggestion
 * names a parameter already given; a key that is no plain word is quoted; {@code @file} for an object is told that
 * @-files are not read; {@code usageError} takes the words of a command line read before {@code run}.
 */
class RoundTwentyFourFeedbackTest {

    /** kbt: search with a query. */
    static final ApiDefinition KBT = api("kbt", "1")
            .operation(operation("search")
                    .param(single("q", stringType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** backstart-mock: grant a plan; user with a tenant; configure with an object. */
    static final ApiDefinition BACKSTART = api("backstart-mock", "1")
            .operation(operation("grant")
                    .param(single("plan", stringType().enumValues("basic", "team").build()).required(true).build())
                    .param(single("quantity", integerType().minValue(1).build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("user")
                    .param(single("tenant", stringType().build()).shortAlias("t").build())
                    .param(single("username", stringType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("configure")
                    .param(single("filter", objectType().property("status", stringType().build()).build()).build())
                    .param(single("order", arrayType(stringType().build()).build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** adir: findFiles with a limit; searchItems hides types; a list -d of path=state; issues with --prio. */
    static final ApiDefinition ADIR = api("adir", "1")
            .operation(operation("findFiles")
                    .param(single("limit", integerType().minValue(1).build()).shortAlias("n").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("searchItems")
                    .param(single("query", stringType().build()).shortAlias("q").build())
                    .param(list("hideTypes", stringType().build()).split(",").acceptSingle().shortAlias("H").build())
                    .param(list("deep", stringType().pattern("^[^=]+=(on|off)$").build()).split(",").shortAlias("d")
                            .build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("issues")
                    .param(list("prio", stringType().enumValues("A", "B").build()).split(",").build())
                    .param(list("hideTypes", stringType().enumValues("contains", "has type").build()).split(",")
                            .acceptSingle().build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("listIssues")
                    .httpMethod(HttpMethod.GET).path("/issues")
                    .param(list("prio", stringType().enumValues("A", "B").build()).split(",")
                            .binding(ParameterBinding.QUERY).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static Run run(ApiDefinition def, String line) {
        return cli(def, shell(line));
    }

    static Map<String, Object> recorded(ApiDefinition def, String line) {
        return RoundTwentyFeedbackTest.recorded(def, shell(line));
    }

    static JsonNode call(IExecutorHolder holder, String params) throws Exception {
        McpHandler handler = new McpHandler(holder.recorder);
        handler.handle("{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}");
        return JSON.readTree(handler.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":" + params + "}"));
    }

    record IExecutorHolder(Recorder recorder) {
        IExecutorHolder(ApiDefinition def) { this(new Recorder(def)); }
    }

    static String text(JsonNode answer) {
        return answer.path("result").path("content").get(0).path("text").asText();
    }

    static <T> T withServer(ApiDefinition def, ServerCall<T> call) throws Exception {
        UniApiRestServer server = new UniApiRestServer(new Recorder(def)).start(LOOPBACK, 0);
        try {
            return call.apply(server);
        } finally {
            server.stop();
        }
    }

    interface ServerCall<T> {
        T apply(UniApiRestServer server) throws Exception;
    }

    // ── 1. MCP arguments that are no JSON object ─────────────────────────────

    @Test void argumentsAsJsonTextAreRefused() throws Exception {
        // kbt: succeeded with an empty query
        IExecutorHolder h = new IExecutorHolder(KBT);
        JsonNode answer = call(h, "{\"name\":\"search\",\"arguments\":\"{\\\"q\\\":\\\"x\\\"}\"}");
        assertThat(answer.path("result").path("isError").asBoolean()).isTrue();
        assertThat(text(answer)).isEqualTo("Error [BAD_ARGUMENT]: arguments must be a JSON object, got a string; send "
                + "the object itself, not its JSON text");
        assertThat(h.recorder.calls).isEmpty();
    }

    @Test void argumentsOfAnotherTypeAreRefused() throws Exception {
        IExecutorHolder h = new IExecutorHolder(KBT);
        assertThat(text(call(h, "{\"name\":\"search\",\"arguments\":[\"x\"]}")))
                .isEqualTo("Error [BAD_ARGUMENT]: arguments must be a JSON object, got an array");
        assertThat(text(call(h, "{\"name\":\"search\",\"arguments\":5}")))
                .isEqualTo("Error [BAD_ARGUMENT]: arguments must be a JSON object, got a number");
        assertThat(text(call(h, "{\"name\":\"search\",\"arguments\":true}")))
                .isEqualTo("Error [BAD_ARGUMENT]: arguments must be a JSON object, got a boolean");
        // a string that is not the text of an object: no advice to send "the object itself"
        assertThat(text(call(h, "{\"name\":\"search\",\"arguments\":\"x\"}")))
                .isEqualTo("Error [BAD_ARGUMENT]: arguments must be a JSON object, got a string");
        assertThat(text(call(h, "{\"name\":\"search\",\"arguments\":\"[1]\"}")))
                .isEqualTo("Error [BAD_ARGUMENT]: arguments must be a JSON object, got a string");
        assertThat(h.recorder.calls).isEmpty();
    }

    @Test void missingOrNullArgumentsAreNone() throws Exception {
        IExecutorHolder h = new IExecutorHolder(KBT);
        assertThat(call(h, "{\"name\":\"search\"}").path("result").path("isError").asBoolean()).isFalse();
        assertThat(call(h, "{\"name\":\"search\",\"arguments\":null}").path("result").path("isError").asBoolean())
                .isFalse();
        assertThat(h.recorder.calls).hasSize(2);
    }

    @Test void anUnknownToolIsToldFirst() throws Exception {
        assertThat(text(call(new IExecutorHolder(KBT), "{\"name\":\"serch\",\"arguments\":\"x\"}")))
                .startsWith("Error [UNKNOWN_OPERATION]");
    }

    // ── 2. A JSON key given twice ────────────────────────────────────────────

    @Test void grantWithPlanTwiceIsRefusedOverMcp() throws Exception {
        // backstart-mock: answered 200 and granted basic
        IExecutorHolder h = new IExecutorHolder(BACKSTART);
        JsonNode answer = call(h, "{\"name\":\"grant\",\"arguments\":{\"plan\":\"team\",\"plan\":\"basic\"}}");
        assertThat(answer.path("result").path("isError").asBoolean()).isTrue();
        assertThat(text(answer)).isEqualTo("Error [BAD_ARGUMENT]: plan: is given more than once");
        assertThat(h.recorder.calls).isEmpty();
    }

    @Test void grantWithPlanTwiceIsRefusedOverRest() throws Exception {
        withServer(BACKSTART, server -> {
            HttpResponse<String> r = send(server, "POST", "/api/operations/grant", "{\"plan\":\"team\",\"plan\":\"basic\"}");
            assertThat(r.statusCode()).isEqualTo(400);
            JsonNode body = JSON.readTree(r.body());
            assertThat(body.path("code").asText()).isEqualTo("BAD_ARGUMENT");
            assertThat(body.path("message").asText()).isEqualTo("plan: is given more than once");
            assertThat(body.path("details").get(0).path("rule").asText()).isEqualTo("duplicate");
            assertThat(body.path("details").get(0).path("parameter").asText()).isEqualTo("plan");
            return null;
        });
    }

    @Test void findFilesWithLimitTwiceIsRefused() throws Exception {
        // adir: {"limit": "x", "limit": 3} answered 200
        withServer(ADIR, server -> {
            HttpResponse<String> r = send(server, "POST", "/api/operations/findFiles", "{\"limit\":\"x\",\"limit\":3}");
            assertThat(r.statusCode()).isEqualTo(400);
            assertThat(RoundSevenFeedbackTest.details(r)).containsExactly("limit: is given more than once");
            return null;
        });
        assertThat(callText(new Recorder(ADIR), "findFiles", "{\"limit\":\"x\",\"limit\":3}"))
                .isEqualTo("Error [BAD_ARGUMENT]: limit: is given more than once");
    }

    @Test void aKeyTwiceInAnObjectArgument() throws Exception {
        assertThat(callText(new Recorder(BACKSTART), "configure", "{\"filter\":{\"status\":\"open\",\"status\":\"done\"}}"))
                .isEqualTo("Error [BAD_ARGUMENT]: filter.status: is given more than once");
        assertThat(callText(new Recorder(BACKSTART), "configure", "{\"order\":[{\"a\":1,\"a\":2}],\"filter\":{}}"))
                .isEqualTo("Error [BAD_ARGUMENT]: order[0].a: is given more than once");
        // the same key in two objects is no duplicate
        assertThat(callText(new Recorder(BACKSTART), "configure", "{\"filter\":{\"status\":\"open\"},\"x\":{\"status\":1}}"))
                .doesNotContain("more than once");
        // as JSON text on the CLI
        Run run = run(BACKSTART, "configure --filter '{\"status\":\"open\",\"status\":\"done\"}'");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --filter.status: is given more than once\n");
    }

    @Test void aKeyTwiceInTheBodyOfAnOperationsOwnRoute() throws Exception {
        ApiDefinition def = api("svc", "1").operation(operation("configure").path("/configure")
                .param(single("body", objectType().property("status", stringType().build()).build())
                        .binding(ParameterBinding.BODY).build())
                .result(result(objectType().build()).build()).build()).build();
        withServer(def, server -> {
            HttpResponse<String> r = send(server, "POST", "/configure", "{\"status\":\"open\",\"status\":\"done\"}");
            assertThat(r.statusCode()).isEqualTo(400);
            JsonNode body = JSON.readTree(r.body());
            assertThat(body.path("message").asText()).isEqualTo("body.status: is given more than once");
            return null;
        });
    }

    @Test void aKeyTwiceInOneMessageOfABatch() throws Exception {
        Recorder recorder = new Recorder(BACKSTART);
        McpHandler handler = new McpHandler(recorder);
        JsonNode answers = JSON.readTree(handler.handle("[{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"grant\",\"arguments\":{\"plan\":\"team\"}}},{\"jsonrpc\":\"2.0\",\"id\":2,"
                + "\"method\":\"tools/call\",\"params\":{\"name\":\"grant\",\"arguments\":{\"plan\":\"team\","
                + "\"plan\":\"basic\"}}}]"));
        assertThat(answers.get(0).path("result").path("isError").asBoolean()).isFalse();
        assertThat(text(answers.get(1))).isEqualTo("Error [BAD_ARGUMENT]: plan: is given more than once");
        assertThat(recorder.calls).hasSize(1);
    }

    @Test void aKeyOfTheToolCallTwice() throws Exception {
        IExecutorHolder h = new IExecutorHolder(BACKSTART);
        JsonNode answer = call(h, "{\"name\":\"grant\",\"name\":\"user\",\"arguments\":{}}");
        assertThat(answer.path("error").path("code").asInt()).isEqualTo(-32600);
        assertThat(answer.path("error").path("message").asText())
                .isEqualTo("Invalid Request: params.name is given more than once");
        answer = call(h, "{\"name\":\"grant\",\"arguments\":{\"plan\":\"team\"},\"arguments\":{\"plan\":\"basic\"}}");
        assertThat(text(answer)).isEqualTo("Error [BAD_ARGUMENT]: arguments is given more than once");
        assertThat(h.recorder.calls).isEmpty();
    }

    @Test void aGivenParameterIsNeverSuggested() throws Exception {
        String text = callText(new Recorder(BACKSTART), "grant", "{\"plan\":\"team\",\"plann\":\"basic\"}");
        assertThat(text).isEqualTo("Error [BAD_ARGUMENT]: plann: is not a parameter of grant; the parameters are plan, "
                + "quantity");
        withServer(BACKSTART, server -> {
            HttpResponse<String> r = send(server, "POST", "/api/operations/grant", "{\"plan\":\"team\",\"plann\":\"basic\"}");
            assertThat(r.body()).doesNotContain("did you mean");
            return null;
        });
        // not given: still told
        assertThat(callText(new Recorder(BACKSTART), "grant", "{\"plann\":\"basic\"}")).contains("did you mean plan?");
        // a parameter there only by its default is not given: still told
        ApiDefinition withDefault = api("x", "1").operation(operation("find")
                .param(single("limit", integerType().build()).defaultValue(10).build()).build()).build();
        assertThat(callText(new Recorder(withDefault), "find", "{\"limt\":5}")).contains("did you mean limit?");
        assertThat(run(withDefault, "find --limt 5").err()).contains("did you mean --limit?");
        // the CLI
        Run run = run(BACKSTART, "grant --plan team --plann basic");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).doesNotContain("did you mean --plan");
    }

    // ── 3. Lists that split: trimmed items, a value with no item ────────────

    @Test void cliItemsAreTrimmed() {
        assertThat(recorded(ADIR, "searchItems -d 'a.txt=off, docs=off'")).containsEntry("deep",
                List.of("a.txt=off", "docs=off"));
        assertThat(recorded(ADIR, "searchItems -H 'java, dir'")).containsEntry("hideTypes", List.of("java", "dir"));
        assertThat(recorded(ADIR, "issues --prio 'A, B'")).containsEntry("prio", List.of("A", "B"));
        assertThat(recorded(ADIR, "issues --prio ' A ,B '")).containsEntry("prio", List.of("A", "B"));
        // a single trailing separator stays accepted
        assertThat(recorded(ADIR, "issues --prio A,")).containsEntry("prio", List.of("A"));
        assertThat(recorded(ADIR, "issues --prio 'A, '")).containsEntry("prio", List.of("A"));
    }

    @Test void cliValueWithNoItemIsRefused() {
        for (String value : List.of(",", ",,", "' , '")) {
            Run run = run(ADIR, "issues --prio=" + value);
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --prio: has no item, got \"");
        }
        assertThat(run(ADIR, "issues --prio=,").err()).startsWith("Error [BAD_ARGUMENT]: --prio: has no item, got \",\"\n");
        assertThat(run(ADIR, "searchItems -H ,").err()).startsWith("Error [BAD_ARGUMENT]: --hideTypes: has no item, "
                + "got \",\"");
        // as before: the empty value is one empty item, which the item type judges; an empty item before another too
        assertThat(run(ADIR, "issues --prio=").err()).contains("--prio: must be one of A, B; got \"\"");
        // an empty item before another says so, and where (round-25 feedback)
        assertThat(run(ADIR, "issues --prio ,A").err()).contains("--prio[0]: must be one of A, B; got an empty item");
    }

    @Test void restQueryItemsAreTrimmedAndNoItemRefused() throws Exception {
        Recorder recorder = new Recorder(ADIR);
        UniApiRestServer server = new UniApiRestServer(recorder).start(LOOPBACK, 0);
        try {
            HttpResponse<String> r = send(server, "GET", "/issues?prio=A,%20B", null);
            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(recorder.calls.get(0)).containsEntry("prio", List.of("A", "B"));
            r = send(server, "GET", "/issues?prio=A,", null);
            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(recorder.calls.get(1)).containsEntry("prio", List.of("A"));
            r = send(server, "GET", "/issues?prio=,,", null);
            assertThat(r.statusCode()).isEqualTo(400);
            assertThat(RoundSevenFeedbackTest.details(r)).containsExactly("prio: has no item, got \",,\"");
            assertThat(recorder.calls).hasSize(2);
        } finally {
            server.stop();
        }
    }

    @Test void loneStringHintIsBuiltFromTrimmedItems() throws Exception {
        assertThat(callText(new Recorder(ADIR), "issues", "{\"hideTypes\":\"contains, has type\"}"))
                .isEqualTo("Error [BAD_ARGUMENT]: hideTypes: is one string with \",\" in it; to give several, send an "
                        + "array: [\"contains\",\"has type\"]");
        // following it works
        assertThat(callText(new Recorder(ADIR), "issues", "{\"hideTypes\":[\"contains\",\"has type\"]}")).isEqualTo("ok");
    }

    @Test void loneStringWithNoItemGetsNoArrayHint() throws Exception {
        assertThat(callText(new Recorder(ADIR), "searchItems", "{\"hideTypes\":\",\"}"))
                .isEqualTo("Error [BAD_ARGUMENT]: hideTypes: has no item, got \",\"");
        assertThat(callText(new Recorder(ADIR), "searchItems", "{\"hideTypes\":\",,\"}"))
                .doesNotContain("[\"\"");
    }

    // ── 4. usageError with the words of a command line read before run ──────

    @Test void usageErrorWithWordsTellsTheSwitchForm() {
        java.io.StringWriter err = new java.io.StringWriter();
        UniApiCliRunner runner = new UniApiCliRunner(new Recorder(KBT), new java.io.PrintWriter(new java.io.StringWriter()),
                new java.io.PrintWriter(err));
        // kbt reads serve in main, before run: the four-argument form had no words to look at
        int exit = runner.usageError("serve", "yes", List.of("--write", "--port"), List.of("--write"),
                List.of("serve", "--write", "yes"));
        assertThat(exit).isEqualTo(2);
        assertThat(err.toString()).startsWith("Error [BAD_ARGUMENT]: \"yes\": is not expected; --write is a switch; give "
                + "--write\n");
        err.getBuffer().setLength(0);
        runner.usageError("serve", "no", List.of("--write", "--port"), List.of("--write"), List.of("serve", "--write", "no"));
        assertThat(err.toString()).startsWith("Error [BAD_ARGUMENT]: \"no\": is not expected; --write is a switch; leave "
                + "it out\n");
        err.getBuffer().setLength(0);
        runner.usageError("serve", "yes", List.of("--write", "--port"), List.of("--write"));
        assertThat(err.toString()).startsWith("Error [BAD_ARGUMENT]: \"yes\": is not expected\n");
    }

    // ── 5. A key that is no plain word is quoted ─────────────────────────────

    @Test void anUnknownKeyWithASpaceIsQuoted() throws Exception {
        assertThat(callText(new Recorder(BACKSTART), "user", "{\"tenant \":\"maps\"}"))
                .isEqualTo("Error [BAD_ARGUMENT]: \"tenant \": is not a parameter of user; did you mean tenant? the "
                        + "parameters are tenant, username");
        withServer(BACKSTART, server -> {
            HttpResponse<String> r = send(server, "POST", "/api/operations/user", "{\"tenant \":\"maps\"}");
            JsonNode body = JSON.readTree(r.body());
            assertThat(body.path("message").asText()).startsWith("\"tenant \": is not a parameter of user");
            // the detail keeps the key as sent
            assertThat(body.path("details").get(0).path("parameter").asText()).isEqualTo("tenant ");
            return null;
        });
        // a plain word as before
        assertThat(callText(new Recorder(BACKSTART), "user", "{\"tenat\":\"maps\"}")).startsWith("Error [BAD_ARGUMENT]: "
                + "tenat: is not a parameter of user");
    }

    // ── 6. @file for an object ───────────────────────────────────────────────

    @Test void atFileForAnObjectSaysAtFilesAreNotRead() {
        Run run = run(BACKSTART, "configure --filter @filter.json");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --filter: must be an object, got \"@filter.json\"; "
                + "@-files are not read\n");
        assertThat(run(BACKSTART, "configure --order @order.json").err()).contains("@-files are not read");
        // text that is no @file: as before
        assertThat(run(BACKSTART, "configure --filter hello").err()).doesNotContain("@-files");
    }

    @Test void atFileWhereAtFilesAreRead() {
        // picocli reads @-files here, and leaves one it cannot read as it is: the note would be wrong
        Consumer<UniApiCliRunner> expand = r -> r.expandAtFiles(true);
        Run run = cli(BACKSTART, expand, "configure", "--filter", "@target/no-such-file.json");
        assertThat(run.err()).doesNotContain("@-files are not read");
    }
}
