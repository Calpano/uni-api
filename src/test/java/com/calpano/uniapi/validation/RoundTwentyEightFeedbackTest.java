package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.OperationError;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.adapter.Hosts.LOOPBACK;
import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Recorder;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.mcp;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.Run;
import static com.calpano.uniapi.validation.RoundTwentyFourFeedbackTest.recorded;
import static com.calpano.uniapi.validation.RoundTwentyFourFeedbackTest.run;
import static com.calpano.uniapi.validation.RoundTwentySevenFeedbackTest.ADIR;
import static com.calpano.uniapi.validation.RoundTwentySevenFeedbackTest.rest;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

/**
 * Round-28 feedback, decided 2026-12-12: nothing may succeed without doing what was asked; a hint must be provably
 * right; when unsure, no hint. An item that is an array's JSON text is refused; the split hint shows the whole array,
 * and only where it works; {@code --version=x} names a similar option that takes it; a remote error that is not this
 * API's is {@code BAD_RESPONSE}; and cosmetic ones.
 */
class RoundTwentyEightFeedbackTest {

    /** bcard: issues with a status that splits. */
    static final ApiDefinition BCARD = api("bcard", "1")
            .operation(operation("issues")
                    .param(list("status", stringType().enumValues("open", "done", "unknown").build()).shortAlias("s")
                            .acceptSingle().split(",").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** kbt: merge has --versions, which takes name=version. */
    static final ApiDefinition KBT = api("kbt", "1")
            .operation(operation("merge")
                    .param(list("ids", stringType().build()).build())
                    .param(list("versions", stringType().pattern("^[^=]+=.+$").build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("search")
                    .param(single("query", stringType().build()).shortAlias("q").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** backstart: users, NOT_FOUND declared for 404. */
    static final ApiDefinition BACKSTART = api("backstart", "1")
            .operation(operation("users")
                    .param(single("tenant", stringType().build()).shortAlias("t").build())
                    .error(error("NOT_FOUND", "no such user").httpStatus(404).exitCode(2).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static String mcpText(ApiDefinition def, String tool, String arguments) throws Exception {
        return callText(new Recorder(def), tool, arguments);
    }

    // ── 1. An item that is an array's JSON text ──────────────────────────────

    @Test void restItemArrayTextIsRefused() throws Exception {
        assertThat(rest(ADIR, "historyForget", "{\"root\":\"T\",\"items\":[\"[\\\"a.txt\\\"]\"]}", 400))
                .isEqualTo("items[0]: is the JSON text of an array; send its items as items of items");
        Recorder recorder = new Recorder(ADIR);
        assertThat(callText(recorder, "historyForget", "{\"root\":\"T\",\"items\":[\"[\\\"a.txt\\\"]\"]}"))
                .contains("items[0]: is the JSON text of an array; send its items as items of items");
        assertThat(recorder.calls).isEmpty();
        // a list that does not split, an empty array, the second item
        assertThat(mcpText(ADIR, "forget", "{\"items\":[\"b\",\"[]\"]}"))
                .contains("items[1]: is the JSON text of an array; send its items as items of items");
        // integers: the same words, not "must be a JSON integer"
        assertThat(mcpText(ADIR, "counts", "{\"sizes\":[\"[1]\"]}"))
                .contains("sizes[0]: is the JSON text of an array; send its items as items of sizes");
    }

    @Test void nearJsonAndOtherItemTypesAreAsBefore() throws Exception {
        for (String item : List.of("['a.txt']", "[a.txt]", "[\\\"a.txt\\\",]", "[WIP] title", "[1] [2]")) {
            Recorder recorder = new Recorder(ADIR);
            String answer = callText(recorder, "forget", "{\"items\":[\"" + item + "\"]}");
            assertWithMessage(item + ": " + answer).that(recorder.calls).hasSize(1);
        }
        // items of any type take the text
        Recorder recorder = new Recorder(ADIR);
        String answer = callText(recorder, "counts", "{\"any\":[\"[\\\"a\\\"]\"]}");
        assertWithMessage(answer).that(recorder.calls).hasSize(1);
        // an array's text as the string item of an inner array is refused there
        assertThat(mcpText(ADIR, "counts", "{\"matrix\":[[\"[\\\"a\\\"]\"]]}"))
                .contains("matrix[0][0]: is the JSON text of an array; send its items as items of matrix[0]");
    }

    @Test void cliSplitPartArrayTextIsRefused() {
        Run run = run(ADIR, "historyForget -r T -i '[\"a.txt\"],[\"docs\"]'");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("--items: is the JSON text of an array; give each item as its own --items "
                + "(--items a.txt --items docs), or separate them with commas (--items a.txt,docs)");
        assertThat(run(ADIR, "historyForget -r T -i '[\"a\",\"b\"],[\"c\"]'").err()).contains("(--items a --items b "
                + "--items c), or separate them with commas (--items a,b,c)");
        assertThat(run(ADIR, "historyForget -r T -i 'x,[\"docs\"]'").err()).contains("(--items x --items docs)");
        // near JSON: an item as before
        assertThat(recorded(ADIR, "historyForget -r T -i '[a.txt]'")).containsEntry("items", List.of("[a.txt]"));
        assertThat(recorded(ADIR, "historyForget -r T -i '[\"a.txt\";]'")).containsEntry("items", List.of("[\"a.txt\";]"));
    }

    // ── 2. The split hint: whole, and only where it works ───────────────────

    @Test void splitHintOnlyWhereItWorks() throws Exception {
        String lone = mcpText(BCARD, "issues", "{\"status\":\"open,nope\"}");
        assertThat(lone).contains("is one string with \",\" in it; to give several, send an array");
        assertThat(lone).doesNotContain("[\"open\",\"nope\"]");
        assertThat(mcpText(BCARD, "issues", "{\"status\":\"open,done\"}"))
                .contains("send an array: [\"open\",\"done\"]");
        // one element of a larger array: the whole array, that element spread
        assertThat(mcpText(BCARD, "issues", "{\"status\":[\"open,done\",\"unknown\"]}"))
                .contains("send an array: [\"open\",\"done\",\"unknown\"]");
        String bad = mcpText(BCARD, "issues", "{\"status\":[\"open,done\",\"nope\"]}");
        assertThat(bad).doesNotContain("send an array");
        assertThat(mcpText(BCARD, "issues", "{\"status\":[\"open,nope\"]}")).doesNotContain("send an array");
        assertThat(rest(BCARD, "issues", "{\"status\":[\"unknown\",\"open,done\"]}", 400))
                .contains("send an array: [\"unknown\",\"open\",\"done\"]");
    }

    // ── 3. --version=<value> where a similar option takes it ────────────────

    @Test void versionWithAValueNamesTheSimilarOption() {
        for (String line : List.of("merge --ids a --version=people.kbase.cj.json=x",
                "merge --ids a --version people.kbase.cj.json=x", "merge --version=a=1")) {
            Run run = run(KBT, line);
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("--version: did you mean --versions?");
            assertThat(run.err()).doesNotContain("shows the version");
        }
        // --versions does not take x: the refusal as before
        assertThat(run(KBT, "merge --version=x").err()).contains("--version shows the version and takes no other words");
        // no similar option
        assertThat(run(KBT, "search -q a --version=x").err()).contains("--version shows the version");
        assertThat(run(KBT, "merge --help=a=1").err()).doesNotContain("did you mean --versions");
    }

    // ── 4. An answer that is not this API's ─────────────────────────────────

    static HttpServer plain404() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/", exchange -> {
            byte[] body = "404 page not found".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            exchange.sendResponseHeaders(404, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server;
    }

    @Test void aPlainTextAnswerIsNotThisApi() throws Exception {
        HttpServer server = plain404();
        try {
            String base = "http://" + LOOPBACK + ":" + server.getAddress().getPort();
            RemoteRestExecutor remote = new RemoteRestExecutor(BACKSTART, base);
            RoundFourFeedbackTest.Run run = cli(remote, "users", "-t", "maps");
            assertThat(run.exit()).isEqualTo(1);
            assertThat(run.err()).contains("BAD_RESPONSE");
            assertThat(run.err()).contains(base + " is not this API: POST /api/operations/users answered 404 "
                    + "text/plain 404 page not found");
            assertThat(run.err()).doesNotContain("no such user");
            // an imported spec keeps the fallback by status
            String spec = com.calpano.uniapi.io.OpenApiExporter.toJson(BACKSTART);
            OperationError e = ((ExecutionOutcome.Failure) new RemoteRestExecutor(spec, base)
                    .execute(new RemoteRestExecutor(spec, base).definition().operations().get(0), Map.of())).error();
            assertThat(e.code()).isNotEqualTo("BAD_RESPONSE");
        } finally {
            server.stop(0);
        }
    }

    @Test void anotherUniApiWithoutTheOperationIsNotThisApi() throws Exception {
        ApiDefinition other = api("mock", "1").operation(operation("control")
                .result(result(objectType().build()).build()).build()).build();
        UniApiRestServer server = new UniApiRestServer(new Recorder(other)).start(LOOPBACK, 0);
        try {
            String base = "http://" + LOOPBACK + ":" + server.port();
            RoundFourFeedbackTest.Run run = cli(new RemoteRestExecutor(BACKSTART, base), "users", "-t", "maps");
            assertThat(run.exit()).isEqualTo(1);
            assertThat(run.err()).contains(base + " is not this API: POST /api/operations/users answered 404 "
                    + "UNKNOWN_OPERATION");
        } finally {
            server.stop();
        }
    }

    // ── 5. The CLI array-text hint ──────────────────────────────────────────

    @Test void cliArrayTextHintNamesEveryItem() {
        assertThat(run(ADIR, "historyForget -r T -i '[\"a.txt\"]'").err()).contains("give each item as its own "
                + "--items (--items a.txt)\n");
        assertThat(run(ADIR, "historyForget -r T -i b -i '[\"a.txt\"]'").err()).contains("(--items b --items a.txt), "
                + "or separate them with commas (--items b,a.txt)");
        assertThat(run(ADIR, "forget -i b -i '[\"a.txt\"]'").err()).contains("(--items b --items a.txt)\n");
    }

    // ── 6. Numbers beyond the type ──────────────────────────────────────────

    @Test void tooLargeIsSaidSo() throws Exception {
        assertThat(mcpText(ADIR, "page", "{\"limit\":99999999999999999999}"))
                .contains("limit: is too large; at most 9223372036854775807");
        assertThat(mcpText(ADIR, "page", "{\"limit\":-99999999999999999999}"))
                .contains("limit: is too small; at least -9223372036854775808");
        String huge = mcpText(ADIR, "page", "{\"limit\":1E400,\"ratio\":1E400}");
        assertThat(huge).contains("limit: is too large; at most 9223372036854775807");
        assertThat(huge).contains("ratio: is too large; at most 1.7976931348623157E308");
        assertThat(huge).doesNotContain("Infinity");
        assertThat(rest(ADIR, "page", "{\"limit\":1E400}", 400)).doesNotContain("Infinity");
        assertThat(run(ADIR, "findFiles -n 99999999999999999999").err())
                .contains("--limit: is too large; at most 9223372036854775807");
    }

    // ── 7. An invalid base URL ──────────────────────────────────────────────

    @Test void anInvalidBaseUrlIsNamed() {
        RoundFourFeedbackTest.Run run = cli(new RemoteRestExecutor(BACKSTART, "localhost:18283"), "users", "-t", "maps");
        assertThat(run.exit()).isNotEqualTo(2);
        assertThat(run.err()).contains("UNREACHABLE");
        assertThat(run.err()).contains("Cannot call \"localhost:18283\": the base URL must be an http:// or https:// "
                + "URL with a host");
        assertThat(run.err()).doesNotContain("--help");
    }

    // ── 8. MCP: params.name, and a method similar to one ────────────────────

    @Test void mcpNameRequiredAndMethodHint() throws Exception {
        McpHandler handler = new McpHandler(new Recorder(ADIR));
        JsonNode noName = mcp(handler, "tools/call", "{\"tool\":\"forget\",\"arguments\":{\"items\":[\"a\"]}}");
        assertThat(noName.path("error").path("code").asInt()).isEqualTo(-32602);
        assertThat(noName.path("error").path("message").asText()).isEqualTo("Invalid params: params.name is required");
        for (String method : List.of("tools/calls", "tool/call")) {
            JsonNode answer = mcp(handler, method, "{}");
            assertThat(answer.path("error").path("message").asText())
                    .isEqualTo("Method not found: " + method + "; did you mean tools/call?");
        }
        assertThat(mcp(handler, "resources/list", "{}").path("error").path("message").asText())
                .isEqualTo("Method not found: resources/list");
    }
}
