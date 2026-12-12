package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.adapter.Hosts.LOOPBACK;
import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.HTTP;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Recorder;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.Run;
import static com.calpano.uniapi.validation.RoundTwentyFourFeedbackTest.recorded;
import static com.calpano.uniapi.validation.RoundTwentyFourFeedbackTest.run;
import static com.calpano.uniapi.validation.RoundTwentyFourFeedbackTest.withServer;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-27 feedback, decided 2026-12-12: nothing may succeed without doing what was asked; a hint must be provably
 * right; when unsure, no hint. A CLI list option given an array's JSON text is refused; the split hint proposes no
 * array of JSON texts; {@code --help} and {@code --version} are suggested only where they would work; a whole number
 * for an integer reaches the executor as an integer; another operation's alias blocks a case-flip hint only where its
 * option is this operation's too; a byte-order mark is told as such.
 */
class RoundTwentySevenFeedbackTest {

    /** adir: historyForget and itemTypes take items that split; findFiles has -n --limit, review -n --note. */
    static final ApiDefinition ADIR = api("adir", "1")
            .operation(operation("historyForget")
                    .param(single("root", stringType().build()).shortAlias("r").required(true).build())
                    .param(list("items", stringType().build()).shortAlias("i").acceptSingle().split(",")
                            .required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("forget")
                    .param(list("items", stringType().build()).shortAlias("i").acceptSingle().required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("itemTypes")
                    .param(list("ids", stringType().build()).shortAlias("i").acceptSingle().split(",")
                            .required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("counts")
                    .param(list("sizes", integerType().build()).build())
                    .param(list("matrix", arrayType(stringType().build()).build()).build())
                    .param(list("any", anyType()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("findFiles")
                    .param(single("query", stringType().build()).shortAlias("q").build())
                    .param(single("limit", integerType().build()).shortAlias("n").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("review")
                    .param(single("note", stringType().build()).shortAlias("n").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("pageRoute")
                    .httpMethod(HttpMethod.POST).path("/pages")
                    .param(single("page", objectType().property("limit", integerType().build())
                            .property("ratio", numberType().build()).build()).binding(ParameterBinding.BODY).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("page")
                    .param(single("limit", integerType().build()).build())
                    .param(single("ratio", numberType().build()).build())
                    .param(single("filter", objectType().property("max", integerType().build()).build()).build())
                    .param(list("ids", integerType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** kbt: search with -p and -q. */
    static final ApiDefinition KBT = api("kbt", "1")
            .operation(operation("search")
                    .param(single("project", stringType().build()).shortAlias("p").build())
                    .param(single("query", stringType().build()).shortAlias("q").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static String rest(ApiDefinition def, String operation, String body, int status) throws Exception {
        return withServer(def, server -> {
            HttpResponse<String> r = send(server, "POST", "/api/operations/" + operation, body);
            assertThat(r.statusCode()).isEqualTo(status);
            JsonNode answer = JSON.readTree(r.body());
            if (status == 400) assertThat(answer.path("code").asText()).isEqualTo("BAD_ARGUMENT");
            return answer.path("message").asText();
        });
    }

    // ── 1. A CLI list option given an array's JSON text ─────────────────────

    @Test void cliHistoryForgetArrayTextIsRefused() {
        Run run = run(ADIR, "historyForget -r T -i '[\"a.txt\"]'");
        assertThat(run.exit()).isEqualTo(2);
        // one item: no "or separate them with commas" repeating the example (round-28 feedback)
        assertThat(run.err()).contains("--items: is the JSON text of an array; give each item as its own --items "
                + "(--items a.txt)\n");
        Run two = run(ADIR, "historyForget -r T -i '[\"a.txt\",\"docs\"]'");
        assertThat(two.exit()).isEqualTo(2);
        assertThat(two.err()).contains("--items: is the JSON text of an array; give each item as its own --items "
                + "(--items a.txt --items docs), or separate them with commas (--items a.txt,docs)");
        assertThat(run(ADIR, "itemTypes -i '[\"a.txt\",\"docs\"]'").err()).contains("--ids: is the JSON text of an "
                + "array; give each item as its own --ids (--ids a.txt --ids docs), or separate them with commas "
                + "(--ids a.txt,docs)");
        // attached, and once among others
        assertThat(run(ADIR, "historyForget -r T --items=[\"a.txt\"]").exit()).isEqualTo(2);
        assertThat(run(ADIR, "historyForget -r T -i b -i '[\"a.txt\"]'").err()).contains("is the JSON text of an array");
    }

    @Test void cliListThatDoesNotSplit() {
        Run run = run(ADIR, "forget -i '[\"a.txt\",\"docs\"]'");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("--items: is the JSON text of an array; give each item as its own --items "
                + "(--items a.txt --items docs)\n");
        // no example that would not work: an empty array, a nested one, an item with the separator or a dash
        assertThat(run(ADIR, "forget -i '[]'").err()).contains("give each item as its own --items\n");
        assertThat(run(ADIR, "forget -i '[[\"a\"]]'").err()).contains("give each item as its own --items\n");
        assertThat(run(ADIR, "forget -i '[\"-x\"]'").err()).contains("give each item as its own --items\n");
        assertThat(run(ADIR, "itemTypes -i '[\"a,b\",\"c\"]'").err())
                .contains("give each item as its own --ids, or separate them with commas\n");
    }

    @Test void cliTextThatIsNoSingleArrayIsAsBefore() {
        assertThat(recorded(ADIR, "forget -i '[WIP] title'")).containsEntry("items", List.of("[WIP] title"));
        assertThat(recorded(ADIR, "forget -i '[1] [2]'")).containsEntry("items", List.of("[1] [2]"));
        assertThat(recorded(ADIR, "forget -i a.txt -i docs")).containsEntry("items", List.of("a.txt", "docs"));
        assertThat(recorded(ADIR, "historyForget -r T -i a.txt,docs")).containsEntry("items", List.of("a.txt", "docs"));
        // items that are arrays or of any type take the text
        assertThat(recorded(ADIR, "counts --matrix '[\"a\"]'")).containsKey("matrix");
        assertThat(recorded(ADIR, "counts --any '[\"a\"]'")).containsKey("any");
        // integers: refused, with the same words
        assertThat(run(ADIR, "counts --sizes '[1,2]'").err()).contains("--sizes: is the JSON text of an array; give "
                + "each item as its own --sizes (--sizes 1 --sizes 2)");
    }

    // ── 2. No array of JSON texts in the split hint ──────────────────────────

    @Test void splitHintProposesNoArrayOfJsonTexts() throws Exception {
        String message = rest(ADIR, "historyForget", "{\"root\":\"T\",\"items\":\"[\\\"a.txt\\\"],[\\\"docs\\\"]\"}", 400);
        assertThat(message).contains("items: must be a JSON array, got the string \"[\\\"a.txt\\\"],[\\\"docs\\\"]\"");
        assertThat(message).doesNotContain("send an array:");
        String pairs = callText(new Recorder(ADIR), "historyForget",
                "{\"root\":\"T\",\"items\":\"[\\\"a\\\",\\\"b\\\"],[\\\"c\\\"]\"}");
        assertThat(pairs).doesNotContain("send an array:");
        assertThat(pairs).contains("must be a JSON array");
        // an object's text with the separator
        assertThat(callText(new Recorder(ADIR), "itemTypes", "{\"ids\":\"{\\\"a\\\":1,\\\"b\\\":2}\"}"))
                .doesNotContain("send an array:");
        // plain words keep the round-23 hint
        assertThat(callText(new Recorder(ADIR), "itemTypes", "{\"ids\":\"a,b\"}"))
                .contains("send an array: [\"a\",\"b\"]");
    }

    // ── 3. --help and --version only where they would work ───────────────────

    @Test void versionIsNotSuggestedBesideOtherWords() {
        for (String line : List.of("search -p KB -q alice --versions a=1", "search -p KB -q alice --versions=a=1",
                "search --versions a=1", "search --versions=1")) {
            Run run = run(KBT, line);
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).doesNotContain("--version?");
        }
        // alone, it would work: still told
        assertThat(run(KBT, "search --versions").err()).contains("did you mean --version?");
        assertThat(run(KBT, "search --hlp").err()).contains("did you mean --help?");
        assertThat(run(KBT, "--versio").err()).contains("did you mean --version?");
        assertThat(run(KBT, "--versio x").err()).doesNotContain("did you mean --version?");
        assertThat(run(KBT, "--versio=1").err()).doesNotContain("did you mean --version?");
    }

    // ── 4. A whole number for an integer reaches the executor as an integer ──

    @Test void wholeNumbersReachTheExecutorAsIntegers() throws Exception {
        Recorder recorder = new Recorder(ADIR);
        callText(recorder, "page", "{\"limit\":1.0,\"ratio\":2,\"filter\":{\"max\":1e2},\"ids\":[3.0,4]}");
        Map<String, Object> args = recorder.calls.get(0);
        assertThat(args.get("limit")).isEqualTo(1);
        assertThat(args.get("limit")).isInstanceOf(Integer.class);
        assertThat(((Map<?, ?>) args.get("filter")).get("max")).isEqualTo(100);
        assertThat(args.get("ids")).isEqualTo(List.of(3, 4));
        // a number stays as it came
        assertThat(args.get("ratio")).isEqualTo(2);
        // beyond an int: a Long, as 3000000000 arrives
        Recorder big = new Recorder(ADIR);
        callText(big, "page", "{\"limit\":3.0e9}");
        assertThat(big.calls.get(0).get("limit")).isEqualTo(3_000_000_000L);
        // 1 as before
        Recorder one = new Recorder(ADIR);
        callText(one, "page", "{\"limit\":1}");
        assertThat(one.calls.get(0).get("limit")).isInstanceOf(Integer.class);
        // not whole: refused as before
        assertThat(callText(new Recorder(ADIR), "page", "{\"limit\":1.5}")).contains("must be a JSON integer");
    }

    @Test void wholeNumbersOverRest() throws Exception {
        Recorder recorder = new Recorder(ADIR);
        UniApiRestServer server = new UniApiRestServer(recorder).start(LOOPBACK, 0);
        try {
            assertThat(send(server, "POST", "/api/operations/page", "{\"limit\":1.0}").statusCode()).isEqualTo(200);
            assertThat(send(server, "POST", "/pages", "{\"limit\":1e2,\"ratio\":0.5}").statusCode()).isEqualTo(200);
        } finally {
            server.stop();
        }
        assertThat(recorder.calls.get(0).get("limit")).isEqualTo(1);
        Map<?, ?> page = (Map<?, ?>) recorder.calls.get(1).get("page");
        assertThat(page.get("limit")).isEqualTo(100);
        assertThat(page.get("ratio")).isEqualTo(0.5);
    }

    // ── 5. Another operation's alias, for the other case ─────────────────────

    @Test void caseFlipIgnoresAnAliasWhoseOptionIsNotHere() {
        // -n is --note in review, which findFiles has not: -N 5 is -n (--limit), as the docs said
        assertThat(run(ADIR, "findFiles -q x -N 5").err()).contains("did you mean -n (--limit)?");
        // an alias in the case typed still blocks it: -N is --newest elsewhere, which may be meant
        ApiDefinition exact = api("adir", "1")
                .operation(operation("findFiles")
                        .param(single("limit", integerType().build()).shortAlias("n").build())
                        .result(result(objectType().build()).build()).build())
                .operation(operation("recent")
                        .param(single("newest", integerType().build()).shortAlias("N").build())
                        .result(result(objectType().build()).build()).build())
                .build();
        assertThat(run(exact, "findFiles -N 5").err()).doesNotContain("did you mean");
        // and an option of this operation the other alias names, as before
        ApiDefinition here = api("adir", "1")
                .operation(operation("findFiles")
                        .param(single("limit", integerType().build()).shortAlias("n").build())
                        .param(single("count", integerType().build()).build())
                        .result(result(objectType().build()).build()).build())
                .operation(operation("tally")
                        .param(single("count", integerType().build()).shortAlias("n").build())
                        .result(result(objectType().build()).build()).build())
                .build();
        assertThat(run(here, "findFiles -N 5").err()).doesNotContain("did you mean");
    }

    // ── 6. A byte-order mark ─────────────────────────────────────────────────

    @Test void aByteOrderMarkIsToldAsSuch() throws Exception {
        String bom = "﻿";
        assertThat(rest(ADIR, "page", bom + "{\"limit\":1}", 400))
                .isEqualTo("The body starts with a byte-order mark; send UTF-8 without one");
        Recorder recorder = new Recorder(ADIR);
        UniApiRestServer server = new UniApiRestServer(recorder).start(LOOPBACK, 0);
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":"
                            + server.port() + "/pages"))
                    .POST(HttpRequest.BodyPublishers.ofString(bom + "{\"limit\":1,\"limit\":2}", StandardCharsets.UTF_8))
                    .header("Content-Type", "application/json").build(), HttpResponse.BodyHandlers.ofString());
            assertThat(r.statusCode()).isEqualTo(400);
            assertThat(r.body()).contains("byte-order mark");
        } finally {
            server.stop();
        }
        assertThat(recorder.calls).isEmpty();
        String answer = new McpHandler(new Recorder(ADIR)).handle(bom + "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}");
        assertThat(answer).contains("-32700");
        assertThat(answer).contains("starts with a byte-order mark; send UTF-8 without one");
    }
}
