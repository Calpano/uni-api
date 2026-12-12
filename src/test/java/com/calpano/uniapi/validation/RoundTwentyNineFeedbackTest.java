package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.mcp.McpStdioServer;
import com.calpano.uniapi.adapter.mcp.McpStreamableServer;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.net.InetSocketAddress;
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
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.mcp;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.op;
import static com.calpano.uniapi.validation.RoundTwentyFourFeedbackTest.run;
import static com.calpano.uniapi.validation.RoundTwentySevenFeedbackTest.rest;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-29 feedback, decided 2026-12-12: nothing may succeed without doing what was asked; refuse rather than guess; a
 * hint must be provably right. {@code 1e400} is refused wherever no number type speaks for it; a body that is not
 * valid UTF-8 is refused; MCP arguments outside {@code params.arguments} are told so; a {@code BAD_ARGUMENT} about
 * another declaration is not this API's; and cosmetic ones.
 */
class RoundTwentyNineFeedbackTest {

    static final HttpClient HTTP = HttpClient.newHttpClient();

    /** kbt: set takes any JSON value; add an object with an id and any data; search a query, with its own route. */
    static final ApiDefinition KBT = api("kbt", "1")
            .operation(operation("set")
                    .param(single("key", stringType().build()).shortAlias("k").build())
                    .param(single("json", anyType()).shortAlias("j").required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("add")
                    .param(single("json", objectType().property("id", stringType().build())
                            .property("data", anyType()).required("id").build()).shortAlias("j").required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("put")
                    .param(single("doc", objectType().build()).shortAlias("d").required(true).build())
                    .param(list("values", anyType()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("search")
                    .param(single("q", stringType().build()).build())
                    .param(single("limit", integerType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("find")
                    .path("/find")
                    .param(single("body", objectType().property("q", stringType().build()).build())
                            .binding(com.calpano.uniapi.model.param.ParameterBinding.BODY).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    // ── 1. 1e400 where no number type speaks for it ─────────────────────────

    static final String TOO_LARGE = "is too large; at most 1.7976931348623157E308";

    @Test void infinityIsRefusedOnTheCli() {
        RoundThirteenFeedbackTest.Run set = run(KBT, "set -k a -j 1e400");
        assertThat(set.exit()).isEqualTo(2);
        assertThat(set.err()).contains("--json: " + TOO_LARGE);
        RoundThirteenFeedbackTest.Run add = run(KBT, "add -j '{\"id\":\"Zed\",\"data\":{\"n\":1e400}}'");
        assertThat(add.exit()).isEqualTo(2);
        assertThat(add.err()).contains("--json.data.n: " + TOO_LARGE);
        assertThat(run(KBT, "set -j -1e400").err()).contains("--json: is too small; at least -1.7976931348623157E308");
        // text that is no JSON stays text; a big whole number survives
        assertThat(run(KBT, "set -j Infinity").exit()).isEqualTo(0);
        assertThat(run(KBT, "set -j 1e300").exit()).isEqualTo(0);
        assertThat(run(KBT, "set -j 123456789012345678901234567890").exit()).isEqualTo(0);
    }

    @Test void infinityIsRefusedOverRestAndMcp() throws Exception {
        assertThat(rest(KBT, "set", "{\"json\":1e400}", 400)).isEqualTo("json: " + TOO_LARGE);
        assertThat(rest(KBT, "add", "{\"json\":{\"id\":\"Zed\",\"data\":{\"n\":1e400}}}", 400))
                .isEqualTo("json.data.n: " + TOO_LARGE);
        // an undeclared property of an open object, an item of any type
        assertThat(rest(KBT, "put", "{\"doc\":{\"a\":[1,1e400]}}", 400)).isEqualTo("doc.a[1]: " + TOO_LARGE);
        Recorder recorder = new Recorder(KBT);
        assertThat(callText(recorder, "put", "{\"doc\":{},\"values\":[2,-1e400]}"))
                .contains("values[1]: is too small; at least -1.7976931348623157E308");
        assertThat(callText(recorder, "set", "{\"json\":{\"n\":1E400}}")).contains("json.n: " + TOO_LARGE);
        assertThat(recorder.calls).isEmpty();
        // big integers keep surviving, exactly
        String big = "123456789012345678901234567890";
        assertThat(callText(recorder, "set", "{\"json\":{\"n\":" + big + "}}")).isEqualTo("ok");
        assertThat(recorder.calls.get(0).get("json")).isEqualTo(Map.of("n", new BigInteger(big)));
    }

    @Test void textFormsNeverSendInfinity() {
        Operation set = op(KBT, "set");
        Map<String, Object> json = TextForms.toJson(KBT, set, Map.of("json", "1e400"));
        assertThat(json.get("json")).isInstanceOf(BigDecimal.class);
        Object nested = TextForms.toJson(KBT, anyType(), "{\"n\":1e400,\"m\":0.5}");
        assertThat(((Map<?, ?>) nested).get("n")).isInstanceOf(BigDecimal.class);
        // what is finite is read as before
        assertThat(TextForms.toJson(KBT, anyType(), "{\"m\":0.5}")).isEqualTo(Map.of("m", 0.5));
        assertThat(TextForms.toJson(KBT, numberType().build(), "1e400")).isInstanceOf(BigDecimal.class);
    }

    // ── 2. A body that is not valid UTF-8 ───────────────────────────────────

    /** {"q":"caf\xe9"}: an ISO-8859-1 é, which is no UTF-8. */
    static final byte[] LATIN1 = "{\"q\":\"café\"}".getBytes(StandardCharsets.ISO_8859_1);

    static HttpResponse<String> post(int port, String path, byte[] body, String contentType) throws Exception {
        return HTTP.send(HttpRequest.newBuilder(URI.create("http://" + LOOPBACK + ":" + port + path))
                .POST(HttpRequest.BodyPublishers.ofByteArray(body)).header("Content-Type", contentType)
                .header("Accept", "application/json, text/event-stream").build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test void restRefusesInvalidUtf8() throws Exception {
        Recorder recorder = new Recorder(KBT);
        UniApiRestServer server = new UniApiRestServer(recorder).start(LOOPBACK, 0);
        try {
            for (String type : List.of("application/json", "application/json; charset=utf-8", "application/json;charset=UTF-8")) {
                HttpResponse<String> r = post(server.port(), "/api/operations/search", LATIN1, type);
                assertThat(r.statusCode()).isEqualTo(400);
                JsonNode answer = JSON.readTree(r.body());
                assertThat(answer.path("code").asText()).isEqualTo("BAD_ARGUMENT");
                assertThat(answer.path("message").asText())
                        .isEqualTo("The body is not valid UTF-8 (byte 10); send UTF-8, or name its charset");
                // an operation's own route the same
                HttpResponse<String> own = post(server.port(), "/find", LATIN1, type);
                assertThat(own.statusCode()).isEqualTo(400);
                assertThat(JSON.readTree(own.body()).path("message").asText())
                        .isEqualTo("The body is not valid UTF-8 (byte 10); send UTF-8, or name its charset");
            }
            assertThat(recorder.calls).isEmpty();
            // a charset the request names is read in it
            HttpResponse<String> latin = post(server.port(), "/api/operations/search", LATIN1,
                    "application/json; charset=ISO-8859-1");
            assertThat(latin.statusCode()).isEqualTo(200);
            assertThat(recorder.calls.get(0)).containsEntry("q", "café");
            assertThat(post(server.port(), "/find", LATIN1, "application/json; charset=iso-8859-1").statusCode())
                    .isEqualTo(200);
            assertThat(recorder.calls.get(1).get("body")).isEqualTo(Map.of("q", "café"));
            // valid UTF-8 as before
            assertThat(post(server.port(), "/api/operations/search", "{\"q\":\"café\"}".getBytes(StandardCharsets.UTF_8),
                    "application/json").statusCode()).isEqualTo(200);
            assertThat(recorder.calls.get(2)).containsEntry("q", "café");
        } finally {
            server.stop();
        }
    }

    @Test void mcpRefusesInvalidUtf8() throws Exception {
        // stdio: one line of bytes
        Recorder recorder = new Recorder(KBT);
        byte[] call = ("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"search\","
                + "\"arguments\":{\"q\":\"café\"}}}\n").getBytes(StandardCharsets.ISO_8859_1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        new McpStdioServer(recorder).serve(new ByteArrayInputStream(call), out);
        JsonNode answer = JSON.readTree(out.toString(StandardCharsets.UTF_8));
        assertThat(answer.path("error").path("code").asInt()).isEqualTo(-32700);
        assertThat(answer.path("error").path("message").asText())
                .isEqualTo("Parse error: the request is not valid UTF-8 (byte 94)");
        assertThat(recorder.calls).isEmpty();
        // valid UTF-8, \r\n line ends, as before
        ByteArrayOutputStream ok = new ByteArrayOutputStream();
        new McpStdioServer(recorder).serve(new ByteArrayInputStream(new String(call, StandardCharsets.ISO_8859_1)
                .replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8)), ok);
        assertThat(ok.toString(StandardCharsets.UTF_8)).doesNotContain("\"error\"");
        assertThat(recorder.calls.get(0)).containsEntry("q", "café");

        // Streamable HTTP: the body
        McpStreamableServer http = new McpStreamableServer(recorder).start(LOOPBACK, 0);
        try {
            HttpResponse<String> r = post(http.port(), McpStreamableServer.PATH, call, "application/json");
            assertThat(JSON.readTree(r.body()).path("error").path("message").asText())
                    .isEqualTo("Parse error: the request is not valid UTF-8 (byte 94)");
            assertThat(recorder.calls).hasSize(1);
        } finally {
            http.stop();
        }
        // the handler, as every transport calls it
        assertThat(new McpHandler(recorder).handle(call)).contains("not valid UTF-8 (byte 94)");
    }

    // ── 3. MCP arguments outside params.arguments ───────────────────────────

    @Test void misplacedMcpArgumentsAreTold() throws Exception {
        Recorder recorder = new Recorder(KBT);
        McpHandler handler = new McpHandler(recorder);
        for (String key : List.of("args", "input", "parameters")) {
            JsonNode answer = mcp(handler, "tools/call", "{\"name\":\"search\",\"" + key + "\":{\"q\":\"x\",\"limit\":2}}");
            assertThat(answer.path("error").path("code").asInt()).isEqualTo(-32602);
            assertThat(answer.path("error").path("message").asText()).isEqualTo("Invalid params: arguments is missing; "
                    + "did you mean \"arguments\" instead of \"" + key + "\"?");
        }
        JsonNode flat = mcp(handler, "tools/call", "{\"name\":\"search\",\"q\":\"x\",\"_meta\":{\"progressToken\":1}}");
        assertThat(flat.path("error").path("message").asText())
                .isEqualTo("Invalid params: arguments is missing; the tool's arguments go in params.arguments");
        assertThat(mcp(handler, "tools/call", "{\"name\":\"search\",\"args\":{\"q\":\"x\"},\"arguments\":null}")
                .path("error").path("code").asInt()).isEqualTo(-32602);
        assertThat(recorder.calls).isEmpty();
        // not beyond doubt: a call without arguments, as before
        for (String params : List.of("{\"name\":\"search\",\"_meta\":{\"q\":\"x\"}}",
                "{\"name\":\"search\",\"args\":{\"query\":\"x\"}}",
                "{\"name\":\"search\",\"args\":{}}",
                "{\"name\":\"search\",\"args\":{\"q\":\"x\"},\"input\":{\"q\":\"y\"}}",
                "{\"name\":\"search\",\"q\":\"x\",\"other\":1}",
                "{\"name\":\"search\",\"args\":\"q=x\"}")) {
            JsonNode answer = mcp(handler, "tools/call", params);
            assertThat(answer.has("error")).isFalse();
        }
        assertThat(recorder.calls).hasSize(6);
        // with arguments, other keys are not looked at
        assertThat(mcp(handler, "tools/call", "{\"name\":\"search\",\"arguments\":{},\"args\":{\"q\":\"x\"}}")
                .has("error")).isFalse();
    }

    // ── 4. A BAD_ARGUMENT about another declaration ─────────────────────────

    /** cardui's cards: ids required. */
    static final ApiDefinition CARDUI = api("cardui", "1")
            .operation(operation("cards")
                    .param(single("ids", stringType().build()).required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** bcard's cards: no ids, a status. */
    static final ApiDefinition BCARD = api("bcard", "1")
            .operation(operation("cards")
                    .param(single("status", stringType().build()).build())
                    .param(single("ids", stringType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static final ApiDefinition BCARD_WITHOUT_IDS = api("bcard", "1")
            .operation(operation("cards")
                    .param(single("status", stringType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    @Test void aViolationAboutAnotherDeclarationIsNotThisApi() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new Recorder(CARDUI)).start(LOOPBACK, 0);
        try {
            String base = "http://" + LOOPBACK + ":" + server.port();
            RemoteRestExecutor bcard = new RemoteRestExecutor(BCARD_WITHOUT_IDS, base);
            OperationError e = ((ExecutionOutcome.Failure) bcard.execute(op(BCARD_WITHOUT_IDS, "cards"), Map.of())).error();
            assertThat(e.code()).isEqualTo("BAD_RESPONSE");
            assertThat(e.message()).isEqualTo(base + " is not this API: POST /api/operations/cards answered 400 "
                    + "BAD_ARGUMENT: ids: is required");
            assertThat(cli(bcard, "cards").exit()).isEqualTo(1);
            // a parameter the client has that the server calls unknown
            OperationError unknown = ((ExecutionOutcome.Failure) new RemoteRestExecutor(BCARD, base)
                    .execute(op(BCARD, "cards"), Map.of("ids", "a", "status", "open"))).error();
            assertThat(unknown.code()).isEqualTo("BAD_RESPONSE");
            assertThat(unknown.message()).contains("is not this API");
            // the same declaration: the server's violation, as before
            OperationError same = ((ExecutionOutcome.Failure) new RemoteRestExecutor(CARDUI, base)
                    .execute(op(CARDUI, "cards"), Map.of())).error();
            assertThat(same.code()).isEqualTo("BAD_ARGUMENT");
        } finally {
            server.stop();
        }
    }

    // ── 5. A page of HTML, 405 and 501 ──────────────────────────────────────

    static HttpServer answering(int status, String contentType, String body) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(LOOPBACK, 0), 0);
        server.createContext("/", exchange -> {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", contentType);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        return server;
    }

    static final String PAGE = "<!DOCTYPE html>\n<html><head><title>502 Bad Gateway</title></head>\n<body><center><h1>"
            + "502 Bad Gateway</h1></center>\n<hr><center>nginx</center>\n" + "<p>padding</p>\n".repeat(40) + "</body></html>";

    static OperationError failure(HttpServer server, ApiDefinition def, String opName) {
        String base = "http://" + LOOPBACK + ":" + server.getAddress().getPort();
        return ((ExecutionOutcome.Failure) new RemoteRestExecutor(def, base).execute(op(def, opName), Map.of())).error();
    }

    @Test void anHtmlPageIsShortened() throws Exception {
        HttpServer gateway = answering(502, "text/html", PAGE);
        try {
            OperationError e = failure(gateway, BCARD, "cards");
            assertThat(e.httpStatus()).isEqualTo(502);
            assertThat(e.message()).isEqualTo("502 Bad Gateway");
        } finally {
            gateway.stop(0);
        }
        HttpServer untitled = answering(503, "text/html; charset=utf-8", "<html><body>down</body></html>");
        try {
            assertThat(failure(untitled, BCARD, "cards").message()).isEqualTo("HTTP 503");
        } finally {
            untitled.stop(0);
        }
    }

    @Test void a405Or501AtTheOperationsRouteIsNotThisApi() throws Exception {
        for (int status : List.of(405, 501)) {
            HttpServer other = answering(status, "text/html", "<html><head><title>Error " + status
                    + " Not Implemented</title></head><body>" + "x".repeat(500) + "</body></html>");
            try {
                String base = "http://" + LOOPBACK + ":" + other.getAddress().getPort();
                OperationError e = failure(other, BCARD, "cards");
                assertThat(e.code()).isEqualTo("BAD_RESPONSE");
                assertThat(e.message()).isEqualTo(base + " is not this API: POST /api/operations/cards answered "
                        + status + " text/html Error " + status + " Not Implemented");
            } finally {
                other.stop(0);
            }
        }
    }

    // ── 6. A base URL that ends in /api ─────────────────────────────────────

    @Test void aBaseUrlEndingInApiIsTold() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new Recorder(CARDUI)).start(LOOPBACK, 0);
        try {
            String base = "http://" + LOOPBACK + ":" + server.port() + "/api";
            OperationError e = ((ExecutionOutcome.Failure) new RemoteRestExecutor(CARDUI, base)
                    .execute(op(CARDUI, "cards"), Map.of("ids", "a"))).error();
            assertThat(e.code()).isEqualTo("NO_ROUTE");
            assertThat(e.message()).contains("/api/api/operations/cards");
            assertThat(e.message()).endsWith("; leave /api out of the base URL");
            // without /api: it works, so the hint is right
            assertThat(new RemoteRestExecutor(CARDUI, "http://" + LOOPBACK + ":" + server.port())
                    .execute(op(CARDUI, "cards"), Map.of("ids", "a"))).isInstanceOf(ExecutionOutcome.Success.class);
        } finally {
            server.stop();
        }
    }

    // ── 7. Positional words alone: the Try line ─────────────────────────────

    @Test void positionalWordsGetTheTryLine() {
        for (String line : List.of("send_message 999999 hi", "send_message --target x --text y 999999 hi",
                "send_message --target 999999 --text hi extra")) {
            RoundThirteenFeedbackTest.Run run = run(RoundNineteenFeedbackTest.SHANNON19, line);
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("is not expected; send_message takes no positional arguments");
            assertThat(run.err()).contains("Try 'shannon send_message --help' for more information.");
        }
    }
}
