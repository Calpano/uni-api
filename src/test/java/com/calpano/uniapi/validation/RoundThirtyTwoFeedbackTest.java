package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.StdStreams;
import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.TextView;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.adapter.Hosts.LOOPBACK;
import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Run;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.mcp;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-32 feedback, decided 2026-12-12: a JSON text view under a C locale wrote {@code ?}; the U+FFFD refusal
 * claimed bytes that are not UTF-8 where the character was real; and cosmetic points of JSON-RPC, dash hints,
 * {@code tools/list} cursors and a REST {@code format} argument.
 */
class RoundThirtyTwoFeedbackTest {

    static final ApiDefinition API = api("kbt", "1")
            .operation(operation("entity")
                    .param(single("value", stringType().build()).shortAlias("v").build())
                    .result(result(objectType().build()).textView(TextView.json()).build())
                    .build())
            .operation(operation("fields")
                    .param(single("value", stringType().build()).shortAlias("v").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("rows")
                    .param(single("value", stringType().build()).shortAlias("v").build())
                    .result(result(arrayType(objectType().build()).build()).format(Formats.JSON)
                            .format(Formats.NDJSON).build())
                    .build())
            .operation(operation("listDir")
                    .param(single("path", stringType().build()).required(true).build())
                    .param(single("doc", objectType().build()).build())
                    .param(single("root", stringType().build()).shortAlias("r").required(true).build())
                    .param(flag("force").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** Answers with its arguments' value, as {@code {"name": value}} (an array of one for rows). */
    static final class Echo implements IExecutor {
        final List<Map<String, Object>> calls = new java.util.ArrayList<>();
        @Override public ApiDefinition definition() { return API; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            Map<String, Object> one = Map.of("name", String.valueOf(args.get("value")));
            return new ExecutionOutcome.Success(op.name().equals("rows") ? List.of(one) : one);
        }
    }

    static String runWith(Charset charset, String... args) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, charset);
        PrintStream err = new PrintStream(new ByteArrayOutputStream(), true, charset);
        int exit = UniApiCliRunner.forSystem(new Echo(), new StdStreams(new ByteArrayInputStream(new byte[0]), out,
                err, false)).run(args);
        assertThat(exit).isEqualTo(0);
        return bytes.toString(charset);
    }

    // ── 1. JSON text views in a charset that cannot encode everything ──────

    @Test void jsonTextViewIsLosslessInUsAscii() throws Exception {
        String text = runWith(StandardCharsets.US_ASCII, "entity", "-v", "Jörg Größe 🚀");
        assertThat(text).doesNotContain("?");
        assertThat(text).contains("J\\u00f6rg Gr\\u00f6\\u00dfe \\ud83d\\ude80");
        assertThat(JSON.readTree(text).path("name").asText()).isEqualTo("Jörg Größe 🚀");
    }

    @Test void ndjsonIsLosslessInUsAscii() throws Exception {
        String text = runWith(StandardCharsets.US_ASCII, "rows", "-v", "Jörg", "--format", "ndjson");
        assertThat(text).doesNotContain("?");
        assertThat(JSON.readTree(text.lines().findFirst().orElseThrow()).path("name").asText()).isEqualTo("Jörg");
    }

    @Test void otherTextViewsAndUtf8AreUnchanged() {
        // a fields view is for a person: no escapes
        assertThat(runWith(StandardCharsets.UTF_8, "fields", "-v", "Jörg")).contains("Jörg");
        assertThat(runWith(StandardCharsets.ISO_8859_1, "fields", "-v", "Jörg")).doesNotContain("\\u00f6");
        // UTF-8 is never changed, the JSON view neither
        assertThat(runWith(StandardCharsets.UTF_8, "entity", "-v", "Jörg 🚀"))
                .contains("\"Jörg 🚀\"");
        // Latin-1 encodes ö itself
        assertThat(runWith(StandardCharsets.ISO_8859_1, "entity", "-v", "Jörg 🚀"))
                .contains("Jörg \\ud83d\\ude80");
    }

    // ── 2. U+FFFD that is real ──────────────────────────────────────────────

    @Test void replacementCharacterMessageSaysOnlyWhatIsKnown() {
        Echo echo = new Echo();
        Run run = cli(echo, "listDir", "-r", "T", "--path", "rep\uFFFDlace.txt");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("--path: holds U+FFFD (at character 4), which is what the command line becomes "
                + "where its bytes are not ");
        assertThat(run.err()).contains("; check the terminal's encoding (LANG, LC_ALL), or send this value over REST "
                + "or MCP if U+FFFD is really part of it");
        assertThat(run.err()).doesNotContain("held bytes");
        assertThat(run.err()).doesNotContain("JSON text");
        assertThat(echo.calls).isEmpty();
    }

    @Test void jsonTextParametersAreToldTheEscape() throws Exception {
        Echo echo = new Echo();
        Run run = cli(echo, "listDir", "-r", "T", "--path", "p", "--doc", "{\"name\":\"rep\uFFFDlace\"}");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("--doc: holds U+FFFD (at character 13)");
        assertThat(run.err()).contains("or write it as the escape \\ufffd in the JSON text, or send this value over "
                + "REST or MCP if U+FFFD is really part of it");
        assertThat(echo.calls).isEmpty();
        // and the escape does pass, as U+FFFD
        assertThat(cli(echo, "listDir", "-r", "T", "--path", "p", "--doc", "{\"name\":\"rep\\ufffdlace\"}").exit())
                .isEqualTo(0);
        assertThat(echo.calls).hasSize(1);
        // the executor is given the JSON text, which is U+FFFD once parsed
        assertThat(JSON.readTree(echo.calls.get(0).get("doc").toString()).path("name").asText())
                .isEqualTo("rep\uFFFDlace");
    }

    // ── 3. The JSON-RPC envelope ────────────────────────────────────────────

    @Test void idsOtherThanStringNumberOrNullAreInvalidRequests() throws Exception {
        McpHandler h = new McpHandler(new Echo());
        for (String id : List.of("[1]", "{\"a\":1}", "true")) {
            JsonNode answer = JSON.readTree(h.handle("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"method\":\"ping\"}"));
            assertThat(answer.path("error").path("code").asInt()).isEqualTo(-32600);
            assertThat(answer.has("id")).isTrue();
            assertThat(answer.get("id").isNull()).isTrue();
            assertThat(answer.path("error").path("message").asText()).startsWith("Invalid Request: id must be a "
                    + "string, a number or null, not ");
        }
        // strings, numbers and null are ids
        assertThat(JSON.readTree(h.handle("{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"ping\"}")).has("result")).isTrue();
        assertThat(JSON.readTree(h.handle("{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"ping\"}")).path("id").asInt())
                .isEqualTo(7);
    }

    @Test void wrongJsonrpcOrMethodIsAnInvalidRequest() throws Exception {
        McpHandler h = new McpHandler(new Echo());
        JsonNode v1 = JSON.readTree(h.handle("{\"jsonrpc\":\"1.0\",\"id\":3,\"method\":\"ping\"}"));
        assertThat(v1.path("error").path("code").asInt()).isEqualTo(-32600);
        assertThat(v1.path("id").asInt()).isEqualTo(3);
        assertThat(v1.path("error").path("message").asText()).isEqualTo("Invalid Request: jsonrpc must be \"2.0\", not \"1.0\"");
        JsonNode number = JSON.readTree(h.handle("{\"jsonrpc\":2.0,\"id\":3,\"method\":\"ping\"}"));
        assertThat(number.path("error").path("code").asInt()).isEqualTo(-32600);
        JsonNode method = JSON.readTree(h.handle("{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":5}"));
        assertThat(method.path("error").path("message").asText()).isEqualTo("Invalid Request: method must be a string, "
                + "not a number");
        JsonNode none = JSON.readTree(h.handle("{\"jsonrpc\":\"2.0\",\"id\":3}"));
        assertThat(none.path("error").path("message").asText()).isEqualTo("Invalid Request: method is required");
        // jsonrpc left out is still taken
        assertThat(JSON.readTree(h.handle("{\"id\":4,\"method\":\"ping\"}")).has("result")).isTrue();
    }

    // ── 4. and 5. Dash hints ────────────────────────────────────────────────

    @Test void hyphenDashesAreNamedByTheirUnicodeNames() {
        Run run = cli(new Echo(), "listDir", "--path", "p", "-r", "T", "‐‐force");
        assertThat(run.err()).contains("did you mean --force? (‐ is U+2010 HYPHEN, not the ASCII hyphen-minus)");
        assertThat(cli(new Echo(), "listDir", "--path", "p", "-r", "T", "‑-force").err())
                .contains("(‑ is U+2011 NON-BREAKING HYPHEN, not the ASCII hyphen-minus)");
        // em dash kept
        assertThat(cli(new Echo(), "listDir", "--path", "p", "-r", "T", "—-force").err())
                .contains("(— is an em dash, not a hyphen)");
    }

    @Test void aRequiredOptionNamedByADashHintIsNotRequiredBesides() {
        Run run = cli(new Echo(), "listDir", "--path", "p", "–-root", "T");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("\"–-root\": did you mean --root?");
        assertThat(run.err()).doesNotContain("--root: is required");
        run = cli(new Echo(), "listDir", "--path", "p", "—r", "T");
        assertThat(run.err()).contains("did you mean -r?");
        assertThat(run.err()).doesNotContain("is required");
        // another required option missing is still told
        run = cli(new Echo(), "listDir", "–-root", "T");
        assertThat(run.err()).contains("--path: is required");
        assertThat(run.err()).doesNotContain("--root: is required");
    }

    // ── 6. tools/list cursors ───────────────────────────────────────────────

    @Test void anyCursorIsInvalid() throws Exception {
        McpHandler h = new McpHandler(new Echo());
        JsonNode answer = mcp(h, "tools/list", "{\"cursor\":\"abc\"}");
        assertThat(answer.path("error").path("code").asInt()).isEqualTo(-32602);
        assertThat(answer.path("error").path("message").asText()).isEqualTo("Invalid params: cursor \"abc\" is not one "
                + "this server issued; it lists every tool at once, without a nextCursor");
        // none, or null, lists them all
        assertThat(mcp(h, "tools/list", "{}").path("result").path("tools").size()).isEqualTo(4);
        assertThat(mcp(h, "tools/list", "{\"cursor\":null}").path("result").path("tools").size()).isEqualTo(4);
        assertThat(mcp(h, "tools/list", "{}").path("result").has("nextCursor")).isFalse();
    }

    // ── 7. A format argument on REST and MCP ────────────────────────────────

    @Test void restTakesTheOneFormatAsMcpDoes() throws Exception {
        Echo echo = new Echo();
        UniApiRestServer server = new UniApiRestServer(echo).start(LOOPBACK, 0);
        try {
            HttpResponse<String> ok = send(server, "POST", "/api/operations/fields",
                    "{\"value\":\"x\",\"format\":\"json\"}");
            assertThat(ok.statusCode()).isEqualTo(200);
            assertThat(echo.calls.get(0)).doesNotContainKey("format");
            assertThat(send(server, "POST", "/api/operations/fields", "{\"value\":\"x\",\"format\":\"application/JSON\"}")
                    .statusCode()).isEqualTo(200);
            HttpResponse<String> csv = send(server, "POST", "/api/operations/fields", "{\"value\":\"x\",\"format\":\"csv\"}");
            assertThat(csv.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(csv.body()).path("message").asText()).contains("format: is not a parameter of "
                    + "fields (\"csv\" is not available: the result has one format, json (application/json))");
            // several formats: chosen with Accept, which the note says
            HttpResponse<String> rows = send(server, "POST", "/api/operations/rows", "{\"format\":\"ndjson\"}");
            assertThat(rows.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(rows.body()).path("message").asText()).contains("(choose the result format with "
                    + "the Accept header: application/json, application/x-ndjson)");
            assertThat(echo.calls).hasSize(2);
        } finally {
            server.stop();
        }
        // MCP as before: the one format dropped, another refused with the note
        McpHandler h = new McpHandler(new Echo());
        mcp(h, "initialize", "{\"protocolVersion\":\"2025-06-18\"}");
        JsonNode json = mcp(h, "tools/call", "{\"name\":\"fields\",\"arguments\":{\"value\":\"x\",\"format\":\"json\"}}");
        assertThat(json.path("result").path("isError").asBoolean()).isFalse();
        JsonNode csv = mcp(h, "tools/call", "{\"name\":\"fields\",\"arguments\":{\"value\":\"x\",\"format\":\"csv\"}}");
        assertThat(csv.path("result").path("isError").asBoolean()).isTrue();
        assertThat(csv.path("result").path("content").get(0).path("text").asText())
                .contains("the result has one format, json");
    }
}
