package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.mcp.McpSseServer;
import com.calpano.uniapi.adapter.mcp.McpStreamableServer;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.adapter.Hosts.LOOPBACK;
import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Recorder;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.op;
import static com.calpano.uniapi.validation.RoundTwentySevenFeedbackTest.rest;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-30 feedback, decided 2026-12-12: MCP's Streamable HTTP answered {@code text/event-stream} in ISO-8859-1, so
 * {@code Jörg 🚀} came as {@code J\xf6rg ?}; and a string with half of a surrogate pair ({@code "\ud83c"}) was accepted,
 * to fail with 500 in an executor that writes it, or to be written as {@code ?}.
 */
class RoundThirtyFeedbackTest {

    static final HttpClient HTTP = HttpClient.newHttpClient();

    static final ApiDefinition API = api("users", "1")
            .operation(operation("echo")
                    .param(single("q", stringType().build()).build())
                    .result(result(stringType().build()).build())
                    .build())
            .operation(operation("put")
                    .param(single("doc", objectType().build()).build())
                    .param(list("tags", stringType().build()).build())
                    .param(single("any", anyType()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** Answers echo with its q. */
    static final class Echo implements IExecutor {
        @Override public ApiDefinition definition() { return API; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            return new ExecutionOutcome.Success(String.valueOf(args.get("q")));
        }
    }

    static final String NAME = "Jörg 🚀 ✓";

    // ── 1. text/event-stream in UTF-8 ───────────────────────────────────────

    @Test void streamableHttpAnswersInUtf8() throws Exception {
        McpStreamableServer server = new McpStreamableServer(new Echo()).start(LOOPBACK, 0);
        try {
            String call = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\","
                    + "\"arguments\":{\"q\":\"" + NAME + "\"}}}";
            for (String accept : List.of("application/json, text/event-stream", "application/json")) {
                HttpResponse<byte[]> r = HTTP.send(HttpRequest.newBuilder(
                                URI.create("http://" + LOOPBACK + ":" + server.port() + McpStreamableServer.PATH))
                        .POST(HttpRequest.BodyPublishers.ofString(call, StandardCharsets.UTF_8))
                        .header("Content-Type", "application/json").header("Accept", accept).build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                assertThat(r.headers().firstValue("Content-Type").orElse("").toLowerCase()).contains("charset=utf-8");
                String body = new String(r.body(), StandardCharsets.UTF_8);
                assertThat(body).doesNotContain("\uFFFD");
                String json = body.startsWith("event:") ? body.substring(body.indexOf("data: ") + 6).trim() : body;
                JsonNode answer = JSON.readTree(json);
                assertThat(answer.path("result").path("content").get(0).path("text").asText()).isEqualTo(NAME);
            }
        } finally {
            server.stop();
        }
    }

    @Test void theOlderSseTransportAnswersInUtf8() throws Exception {
        McpSseServer server = new McpSseServer(new Echo()).start(LOOPBACK, 0);
        String base = "http://" + LOOPBACK + ":" + server.port();
        try {
            HttpResponse<InputStream> stream = HTTP.send(HttpRequest.newBuilder(URI.create(base + "/mcp/sse"))
                    .header("Accept", "text/event-stream").build(), HttpResponse.BodyHandlers.ofInputStream());
            try (BufferedReader in = new BufferedReader(new InputStreamReader(stream.body(), StandardCharsets.UTF_8))) {
                String endpoint = null;
                for (String line; endpoint == null && (line = in.readLine()) != null; )
                    if (line.startsWith("data: ")) endpoint = line.substring(6);
                String call = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"echo\","
                        + "\"arguments\":{\"q\":\"" + NAME + "\"}}}";
                HTTP.send(HttpRequest.newBuilder(URI.create(base + endpoint))
                        .POST(HttpRequest.BodyPublishers.ofString(call, StandardCharsets.UTF_8))
                        .header("Content-Type", "application/json").build(), HttpResponse.BodyHandlers.discarding());
                String data = null;
                for (String line; data == null && (line = in.readLine()) != null; )
                    if (line.startsWith("data: ")) data = line.substring(6);
                assertThat(JSON.readTree(data).path("result").path("content").get(0).path("text").asText())
                        .isEqualTo(NAME);
            }
        } finally {
            server.stop();
        }
    }

    @Test void openApiYamlNamesItsCharset() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new Echo()).start(LOOPBACK, 0);
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(
                    URI.create("http://" + LOOPBACK + ":" + server.port() + "/openapi.yaml")).build(),
                    HttpResponse.BodyHandlers.ofString());
            assertThat(r.headers().firstValue("Content-Type").orElse("").toLowerCase()).contains("charset=utf-8");
        } finally {
            server.stop();
        }
    }

    // ── 2. Half of a surrogate pair ─────────────────────────────────────────

    static final String HALF = "has half of a surrogate pair (\\ud83c) at character 3; send whole characters";

    @Test void halfASurrogatePairIsRefusedOverRestAndMcp() throws Exception {
        assertThat(rest(API, "echo", "{\"q\":\"x \\ud83c\"}", 400)).isEqualTo("q: " + HALF);
        // a low surrogate alone, at any depth, in a list, in anyType
        assertThat(rest(API, "echo", "{\"q\":\"\\udf89\"}", 400))
                .isEqualTo("q: has half of a surrogate pair (\\udf89) at character 1; send whole characters");
        assertThat(rest(API, "put", "{\"doc\":{\"a\":{\"b\":\"x \\ud83c\"}}}", 400)).isEqualTo("doc.a.b: " + HALF);
        assertThat(rest(API, "put", "{\"tags\":[\"ok\",\"x \\ud83c\"]}", 400)).isEqualTo("tags[1]: " + HALF);
        assertThat(rest(API, "put", "{\"any\":[\"x \\ud83c\"]}", 400)).isEqualTo("any[0]: " + HALF);
        // a key in JSON text is not JSON: Jackson refuses it as it reads (2.23, jackson-core #1683; decided 2026-12-13)
        assertThat(rest(API, "put", "{\"doc\":{\"x \\ud83c\":1}}", 400)).startsWith("The body is not valid JSON");
        // a key that comes from no JSON text is told as such
        assertThat(ArgumentValidator.check(API, op(API, "put"), Map.of("doc", Map.of("x \uD83C", 1)), Validation.STRICT)
                .get(0).message()).isEqualTo("has a key, \"x \\ud83c\", with half of a surrogate pair (\\ud83c) at "
                        + "character 3; send whole characters");
        Recorder recorder = new Recorder(API);
        assertThat(callText(recorder, "echo", "{\"q\":\"x \\ud83c\"}")).contains("q: " + HALF);
        assertThat(recorder.calls).isEmpty();
        // whole characters pass: a pair as an escape, as text
        assertThat(callText(recorder, "echo", "{\"q\":\"x \\ud83c\\udf89 " + NAME + "\"}")).isEqualTo("ok");
        assertThat(recorder.calls.get(0)).containsEntry("q", "x \uD83C\uDF89 " + NAME);
    }

    @Test void validationOffLetsItThrough() {
        assertThat(ArgumentValidator.check(API, op(API, "echo"), Map.of("q", "x \uD83C"), Validation.OFF)).isEmpty();
        assertThat(ArgumentValidator.check(API, op(API, "echo"), Map.of("q", "x \uD83C"), Validation.STRICT)).hasSize(1);
    }

    @Test void remoteRestExecutorRefusesItLocally() throws Exception {
        Recorder recorder = new Recorder(API);
        UniApiRestServer server = new UniApiRestServer(recorder).start(LOOPBACK, 0);
        try {
            RemoteRestExecutor remote = new RemoteRestExecutor(API, "http://" + LOOPBACK + ":" + server.port());
            OperationError e = ((ExecutionOutcome.Failure) remote.execute(op(API, "echo"), Map.of("q", "x \uD83C"))).error();
            assertThat(e.code()).isEqualTo("BAD_ARGUMENT");
            assertThat(e.message()).isEqualTo("q: " + HALF);
            assertThat(recorder.calls).isEmpty();
            // whole text goes, and comes back, intact
            assertThat(remote.execute(op(API, "echo"), Map.of("q", NAME))).isInstanceOf(ExecutionOutcome.Success.class);
            assertThat(recorder.calls.get(0)).containsEntry("q", NAME);
        } finally {
            server.stop();
        }
    }

    @Test void halfAt() {
        assertThat(WholeCharacters.halfAt("abc")).isEqualTo(-1);
        assertThat(WholeCharacters.halfAt("a\uD83C\uDF89b")).isEqualTo(-1);
        assertThat(WholeCharacters.halfAt("a\uD83C")).isEqualTo(1);
        assertThat(WholeCharacters.halfAt("\uDF89\uD83C")).isEqualTo(0);
        assertThat(WholeCharacters.halfAt("\uD83C\uD83C\uDF89")).isEqualTo(0);
    }
}
