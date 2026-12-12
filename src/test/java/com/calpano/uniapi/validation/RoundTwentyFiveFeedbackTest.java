package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.mcp.McpStdioServer;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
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
 * Round-25 feedback, decided 2026-12-12: no request may succeed without doing what was asked; a hint must be provably
 * right; prefer refusing over guessing. JSON text that goes on after its value is refused on every transport; JSON
 * text for an {@code anyType()} parameter is checked for keys given twice, and {@link TextForms} reads strictly; a
 * value of two characters or fewer is suggested only another case or a swap; an object's JSON text sent as a string
 * is told to send the object; an empty item says so and where; a case-only operation match is named alone; values
 * separated by a space or {@code ;} are told the separator, where every part is an item.
 */
class RoundTwentyFiveFeedbackTest {

    /** A user service: create with a JSON object, patch with an array, saveLenses with any JSON. */
    static final ApiDefinition SVC = api("svc", "1")
            .operation(operation("create")
                    .param(single("json", objectType().property("email", stringType().build())
                            .property("firstName", stringType().build()).build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("patch")
                    .param(single("patches", arrayType(objectType().property("op", stringType().build()).build())
                            .build()).shortAlias("p").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("saveLenses")
                    .param(single("config", anyType()).shortAlias("c").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("grant")
                    .param(single("plan", stringType().enumValues("basic", "team").build()).build())
                    .param(single("limit", integerType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** bcard: issues by size and status. */
    static final ApiDefinition BCARD = api("bcard", "1")
            .operation(operation("issues")
                    .param(single("size", stringType().enumValues("S", "M", "L", "XL").build()).build())
                    .param(list("status", stringType().enumValues("open", "done").build()).split(",").build())
                    .param(single("color", stringType().enumValues("red", "green").build()).build())
                    .param(single("result", stringType().enumValues("success", "failure").build()).build())
                    .param(single("pick", stringType().enumValues("random", "first").build()).build())
                    .param(single("mode", stringType().enumValues("query", "depth", "message").build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("issue")
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static JsonNode mcp(McpHandler handler, String message) throws Exception {
        return JSON.readTree(handler.handle(message));
    }

    // ── 1. Trailing content after a JSON value ───────────────────────────────

    @Test void restBodyWithMoreAfterItsValueIsRefused() throws Exception {
        Recorder recorder = new Recorder(SVC);
        var server = new com.calpano.uniapi.adapter.rest.UniApiRestServer(recorder)
                .start(RoundFourFeedbackTest.LOOPBACK, 0);
        try {
            Map<String, String> bodies = Map.of(
                    "{\"plan\":\"team\"}&{\"limit\":0}", "(line 1, column 16)",
                    "{\"plan\":\"team\"} {\"plan\":\"basic\"}", "(line 1, column 17)",
                    "{\"plan\":\"team\"},{\"plan\":\"basic\"}", "(line 1, column 16)",
                    "{\"plan\":\"team\"}garbage", "(line 1, column 16)",
                    "{\"plan\":\"team\"}\n  x", "(line 2, column 3)");
            for (var e : bodies.entrySet()) {
                HttpResponse<String> r = send(server, "POST", "/api/operations/grant", e.getKey());
                assertThat(r.statusCode()).isEqualTo(400);
                JsonNode body = JSON.readTree(r.body());
                assertThat(body.path("code").asText()).isEqualTo("BAD_ARGUMENT");
                assertThat(body.path("message").asText()).isEqualTo("The body has more after its JSON value "
                        + e.getValue());
            }
            // white space after the value is fine
            assertThat(send(server, "POST", "/api/operations/grant", "{\"plan\":\"team\"}  \n\t ").statusCode())
                    .isEqualTo(200);
            assertThat(recorder.calls).hasSize(1);
        } finally {
            server.stop();
        }
    }

    @Test void restBodyParameterOfAnOperationsOwnRoute() throws Exception {
        ApiDefinition def = api("svc", "1").operation(operation("configure").path("/configure")
                .param(single("body", objectType().property("status", stringType().build()).build())
                        .binding(ParameterBinding.BODY).build())
                .result(result(objectType().build()).build()).build()).build();
        withServer(def, server -> {
            HttpResponse<String> r = send(server, "POST", "/configure", "{\"status\":\"open\"},{\"status\":\"done\"}");
            assertThat(r.statusCode()).isEqualTo(400);
            JsonNode body = JSON.readTree(r.body());
            assertThat(body.path("code").asText()).isEqualTo("BAD_ARGUMENT");
            assertThat(body.path("message").asText()).isEqualTo("The body has more after its JSON value (line 1, "
                    + "column 18)");
            assertThat(send(server, "POST", "/configure", "{\"status\":\"open\"}\n").statusCode()).isEqualTo(200);
            return null;
        });
    }

    @Test void cliJsonTextWithMoreAfterItsValueIsRefused() {
        Run run = run(SVC, "create --json '{\"email\":\"x\"},{\"firstName\":\"Y\"}'");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --json: has more after its JSON value (column 14)");
        run = run(SVC, "patch -p '[{\"op\":\"a\"}] [{\"op\":\"b\"}]'");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --patches: has more after its JSON value (column 14)");
        run = run(SVC, "saveLenses -c '{\"lenses\":[]} {\"lenses\":[1]}'");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --config: has more after its JSON value (column 15)");
        // white space after it is fine
        assertThat(recorded(SVC, "create --json '{\"email\":\"x\"}  '")).containsEntry("json", "{\"email\":\"x\"}  ");
    }

    @Test void mcpMessageWithMoreAfterItsValueIsRefused() throws Exception {
        Recorder recorder = new Recorder(SVC);
        McpHandler handler = new McpHandler(recorder);
        mcp(handler, "{\"jsonrpc\":\"2.0\",\"id\":0,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}");
        String call = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"grant\","
                + "\"arguments\":{\"plan\":\"team\"}}}";
        for (String message : List.of(call + "  " + call, call + "," + call, call + "garbage")) {
            JsonNode answer = mcp(handler, message);
            int column = message.indexOf(message.strip().substring(call.length()).strip(), call.length()) + 1;
            assertThat(answer.path("error").path("code").asInt()).isEqualTo(-32700);
            assertThat(answer.get("id").isNull()).isTrue();
            assertThat(answer.path("error").path("message").asText())
                    .startsWith("Parse error: the request has more after its JSON value (line 1, column "
                            + column + "); send one message, or a batch as one JSON array");
        }
        assertThat(recorder.calls).isEmpty();
        // a batch is one array, and stays; white space after a message is fine
        JsonNode batch = mcp(handler, "[" + call + "," + call + "]");
        assertThat(batch.isArray()).isTrue();
        assertThat(batch).hasSize(2);
        assertThat(mcp(handler, call + "  ").path("result").path("isError").asBoolean()).isFalse();
        assertThat(recorder.calls).hasSize(3);
    }

    @Test void mcpStdioLineWithTwoMessages() throws Exception {
        Recorder recorder = new Recorder(SVC);
        String call = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"grant\","
                + "\"arguments\":{\"plan\":\"team\"}}}";
        String in = call + " " + call + "\n";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new McpStdioServer(recorder).serve(new ByteArrayInputStream(in.getBytes(StandardCharsets.UTF_8)), out);
        JsonNode answer = JSON.readTree(out.toString(StandardCharsets.UTF_8).strip());
        assertThat(answer.path("error").path("code").asInt()).isEqualTo(-32700);
        assertThat(answer.get("id").isNull()).isTrue();
        assertThat(recorder.calls).isEmpty();
    }

    @Test void mcpArgumentsAsJsonTextWithMoreAreNotToldToSendTheObject() throws Exception {
        // the advice is for one object's text only
        assertThat(callText(new Recorder(SVC), "grant", "\"{\\\"plan\\\":\\\"team\\\"} {}\""))
                .isEqualTo("Error [BAD_ARGUMENT]: arguments must be a JSON object, got a string");
    }

    @Test void textFormsReadOneValueOnly() {
        ApiDefinition def = SVC;
        var objectType = def.operations().get(0).params().get(0);
        Object value = TextForms.toJson(def, def.operations().get(0), Map.of("json", "{\"email\":\"x\"},{\"firstName\":\"Y\"}"))
                .get("json");
        // left as typed, for the server to refuse; never the first half
        assertThat(value).isEqualTo("{\"email\":\"x\"},{\"firstName\":\"Y\"}");
        assertThat(objectType).isNotNull();
        Object any = TextForms.toJson(def, anyType(), "{\"lenses\":[],\"lenses\":[{\"name\":\"x\"}]}");
        assertThat(any).isEqualTo("{\"lenses\":[],\"lenses\":[{\"name\":\"x\"}]}");
        assertThat(TextForms.toJson(def, anyType(), "[1] [2]")).isEqualTo("[1] [2]");
        // one value, white space after it: read
        assertThat(TextForms.toJson(def, anyType(), "{\"a\":1} ")).isEqualTo(Map.of("a", 1));
        assertThat(TextForms.toJson(def, anyType(), "hello")).isEqualTo("hello");
    }

    // ── 2. anyType given as JSON text: keys twice ───────────────────────────

    @Test void anyTypeJsonTextWithAKeyTwiceIsRefused() {
        // adir: saveLenses -c '{"lenses":[],"lenses":[{"name":"x"}]}' exited 0
        Run run = run(SVC, "saveLenses -c '{\"lenses\":[],\"lenses\":[{\"name\":\"x\"}]}'");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --config.lenses: is given more than once");
        // JSON text without a key twice, and text that is no JSON: as before
        assertThat(recorded(SVC, "saveLenses -c '{\"lenses\":[]}'")).containsEntry("config", "{\"lenses\":[]}");
        assertThat(recorded(SVC, "saveLenses -c '[WIP] title'")).containsEntry("config", "[WIP] title");
    }

    // ── 3. Suggestions for very short values ─────────────────────────────────

    @Test void aShortValueIsNotToldTheOppositeSize() {
        Run run = run(BCARD, "issues --size xs");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("--size: must be one of S, M, L, XL; got \"xs\"");
        assertThat(run.err()).doesNotContain("did you mean");
        // case only, and a swap, are still told
        assertThat(run(BCARD, "issues --size xl").err()).contains("did you mean XL?");
        assertThat(run(BCARD, "issues --size LX").err()).contains("did you mean XL?");
    }

    @Test void aShortValueOverRestAndMcp() throws Exception {
        assertThat(callText(new Recorder(BCARD), "issues", "{\"size\":\"xs\"}")).doesNotContain("did you mean");
        withServer(BCARD, server -> {
            HttpResponse<String> r = send(server, "POST", "/api/operations/issues", "{\"size\":\"xs\"}");
            assertThat(r.statusCode()).isEqualTo(400);
            assertThat(r.body()).doesNotContain("did you mean");
            return null;
        });
    }

    @Test void goodSuggestionsStay() throws Exception {
        assertThat(Suggestions.similar("Succes", List.of("success", "failure"))).containsExactly("success");
        assertThat(Suggestions.similar("rando", List.of("random", "first"))).containsExactly("random");
        assertThat(Suggestions.similar("reed", List.of("red", "green"))).containsExactly("red");
        assertThat(Suggestions.similar("qeury", List.of("query", "depth", "message"))).containsExactly("query");
        assertThat(Suggestions.similar("depht", List.of("query", "depth", "message"))).containsExactly("depth");
        assertThat(Suggestions.similar("mesage", List.of("query", "depth", "message"))).containsExactly("message");
        assertThat(Suggestions.similar("rad", List.of("red", "green"))).containsExactly("red");
        assertThat(Suggestions.similar("xs", List.of("S", "M", "L", "XL"))).isEmpty();
        assertThat(callText(new Recorder(BCARD), "issues", "{\"color\":\"reed\"}")).contains("did you mean red?");
        assertThat(run(BCARD, "issues --mode depht").err()).contains("did you mean depth?");
    }

    // ── 4. An object's JSON text sent as a string ───────────────────────────

    @Test void objectAsItsJsonTextIsToldToSendTheObject() throws Exception {
        assertThat(callText(new Recorder(SVC), "create", "{\"json\":\"{\\\"email\\\":\\\"x\\\"}\"}"))
                .isEqualTo("Error [BAD_ARGUMENT]: json: must be a JSON object, got the string "
                        + "\"{\\\"email\\\":\\\"x\\\"}\"; send the object itself, not its JSON text");
        assertThat(callText(new Recorder(SVC), "patch", "{\"patches\":\"[{\\\"op\\\":\\\"a\\\"}]\"}"))
                .isEqualTo("Error [BAD_ARGUMENT]: patches: must be a JSON array, got the string "
                        + "\"[{\\\"op\\\":\\\"a\\\"}]\"; send the array itself, not its JSON text");
        withServer(SVC, server -> {
            HttpResponse<String> r = send(server, "POST", "/api/operations/create", "{\"json\":\"{\\\"email\\\":\\\"x\\\"}\"}");
            assertThat(r.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(r.body()).path("message").asText()).endsWith("; send the object itself, not its "
                    + "JSON text");
            return null;
        });
        // not where the string is no JSON of that shape
        assertThat(callText(new Recorder(SVC), "create", "{\"json\":\"[1]\"}")).doesNotContain("send the");
        assertThat(callText(new Recorder(SVC), "create", "{\"json\":\"hello\"}")).doesNotContain("send the");
        assertThat(callText(new Recorder(SVC), "create", "{\"json\":\"{} {}\"}")).doesNotContain("send the");
    }

    // ── 5. An empty item ─────────────────────────────────────────────────────

    @Test void anEmptyItemSaysWhereItIs() {
        Run run = run(BCARD, "issues --status=open,,done");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --status[1]: must be one of open, done; got an empty "
                + "item\n");
    }

    // ── 6. A case-only operation match is named alone ───────────────────────

    @Test void caseOnlyOperationMatchIsNamedAlone() throws Exception {
        withServer(BCARD, server -> {
            HttpResponse<String> r = send(server, "POST", "/api/operations/Issues", "{}");
            assertThat(r.statusCode()).isEqualTo(404);
            assertThat(JSON.readTree(r.body()).path("message").asText())
                    .isEqualTo("Unknown operation \"Issues\"; did you mean issues?");
            return null;
        });
        assertThat(Suggestions.similar("Issues", List.of("issues", "issue"))).containsExactly("issues");
    }

    // ── 7. Values separated by a space or ; ─────────────────────────────────

    @Test void valuesSeparatedByASpaceOrSemicolon() {
        for (String value : List.of("'open done'", "'open; done'", "'open;done'")) {
            Run run = run(BCARD, "issues --status " + value);
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("; to give several, separate them with \",\"");
        }
        // not where a part is no item
        assertThat(run(BCARD, "issues --status 'open dne'").err()).doesNotContain("separate them");
        // following it works
        assertThat(recorded(BCARD, "issues --status open,done")).containsEntry("status", List.of("open", "done"));
    }
}
