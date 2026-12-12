package com.calpano.uniapi.adapter.rest;

import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.io.OpenApiOracle;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.model.core.HttpMethod.*;
import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Operations with a path are served at their own method and path, beside {@code POST /api/operations/{name}}. */
class NativeRoutesTest {

    static final String LOOPBACK = "127.0.0.1";

    static final ApiDefinition DEF = api("shop", "1")
            // declared before the literal route that must still win over it
            .operation(operation("getOrder").http(GET, "/orders/{orderId}")
                    .param(single("orderId", integerType().build()).binding(ParameterBinding.PATH).build())
                    .result(result(objectType().build()).build()).build())
            .operation(operation("report").http(GET, "/orders/report")
                    .result(result(stringType().build()).build()).build())
            .operation(operation("deleteOrder").http(DELETE, "/orders/{orderId}")
                    .param(single("orderId", integerType().build()).binding(ParameterBinding.PATH).build()).build())
            .operation(operation("listOrders").http(GET, "/orders")
                    .param(list("status", stringType().enumValues("open", "done").build()).build())
                    .param(single("limit", integerType().build()).build())
                    .param(flag("verbose").build())
                    .param(single("X-Trace", stringType().build()).binding(ParameterBinding.HEADER).build())
                    .param(single("session", stringType().build()).binding(ParameterBinding.COOKIE_ENV_VAR).build())
                    .result(result(objectType().build()).build()).build())
            .operation(operation("createOrder").http(POST, "/orders")
                    .param(single("order", objectType().property("item", stringType().build()).build())
                            .binding(ParameterBinding.BODY).required(true).build())
                    .result(result(objectType().build()).build()).build())
            .operation(operation("upload").http(PUT, "/files/{name}")
                    .param(single("name", stringType().build()).binding(ParameterBinding.PATH).build())
                    .param(single("content", blobType().build()).binding(ParameterBinding.BODY).build())
                    .result(result(objectType().build()).build()).build())
            .operation(operation("yearly").http(GET, "/reports/{year}.csv")
                    .param(single("year", integerType().build()).binding(ParameterBinding.PATH).build())
                    .result(result(objectType().build()).build()).build())
            .operation(operation("ping").result(result(stringType().build()).build()).build())
            .build();

    /** Answers with the arguments it got, each with its Java type, so the tests see the conversion. */
    static final IExecutor ECHO = new IExecutor() {
        @Override public ApiDefinition definition() { return DEF; }

        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            if (op.name().equals("report")) return new ExecutionOutcome.Success("the report");
            if (op.name().equals("ping")) return new ExecutionOutcome.Success("pong");
            if (op.name().equals("deleteOrder")) return new ExecutionOutcome.Success(null);
            Map<String, Object> seen = new TreeMap<>();
            seen.put("@op", op.name());
            args.forEach((k, v) -> seen.put(k, v instanceof byte[] b ? "bytes:" + b.length : v + ":" + v.getClass().getSimpleName()));
            return new ExecutionOutcome.Success(seen);
        }
    };

    static UniApiRestServer server;
    static final HttpClient CLIENT = HttpClient.newHttpClient();

    @BeforeAll static void start() { server = new UniApiRestServer(ECHO).start(LOOPBACK, 0); }
    @AfterAll static void stop() { server.stop(); }

    static String base() { return "http://" + LOOPBACK + ":" + server.port(); }

    static HttpResponse<String> send(String method, String path, HttpRequest.BodyPublisher body, String... headers) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(URI.create(base() + path)).method(method, body);
        for (int i = 0; i < headers.length; i += 2) b.header(headers[i], headers[i + 1]);
        return CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> get(String path, String... headers) throws Exception {
        return send("GET", path, HttpRequest.BodyPublishers.noBody(), headers);
    }

    @Test
    void pathVariablesAreTyped() throws Exception {
        var r = get("/orders/42");
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).isEqualTo("{\"@op\":\"getOrder\",\"orderId\":\"42:Integer\"}");
    }

    @Test
    void aLiteralSegmentWinsOverAVariable() throws Exception {
        assertThat(get("/orders/report").body()).isEqualTo("\"the report\"");
    }

    @Test
    void aVariableCanShareASegmentWithText() throws Exception {
        assertThat(get("/reports/2026.csv").body()).isEqualTo("{\"@op\":\"yearly\",\"year\":\"2026:Integer\"}");
    }

    @Test
    void methodsOnOnePathGoToTheirOperations() throws Exception {
        assertThat(send("DELETE", "/orders/7", HttpRequest.BodyPublishers.noBody()).statusCode()).isEqualTo(204);
    }

    @Test
    void queryHeaderAndCookieArguments() throws Exception {
        var r = get("/orders?status=open&status=done&limit=5&verbose", "X-Trace", "t-1", "Cookie", "session=s1");
        assertThat(r.body()).isEqualTo("{\"@op\":\"listOrders\",\"X-Trace\":\"t-1:String\",\"limit\":\"5:Integer\","
                + "\"session\":\"s1:String\",\"status\":\"[open, done]:ArrayList\",\"verbose\":\"true:Boolean\"}");
        assertThat(get("/orders").body()).isEqualTo("{\"@op\":\"listOrders\"}");
    }

    @Test
    void aValueNotOfItsTypeIs400() throws Exception {
        var r = get("/orders/abc");
        assertThat(r.statusCode()).isEqualTo(400);
        // messages in the form of argument validation since 2.1.0
        assertThat(r.body()).contains("orderId: must be an integer, got \\\"abc\\\"");
        assertThat(r.body()).contains("\"rule\":\"type\"");
        assertThat(get("/orders?status=lost").body()).contains("status: must be one of open, done; got \\\"lost\\\"");
        assertThat(get("/orders?verbose=maybe").statusCode()).isEqualTo(400);
    }

    @Test
    void theBodyIsTheBodyParameter() throws Exception {
        var json = send("POST", "/orders", HttpRequest.BodyPublishers.ofString("{\"item\":\"tea\"}"), "Content-Type", "application/json");
        assertThat(json.body()).isEqualTo("{\"@op\":\"createOrder\",\"order\":\"{item=tea}:LinkedHashMap\"}");
        var bytes = send("PUT", "/files/a.bin", HttpRequest.BodyPublishers.ofByteArray(new byte[]{0, 1, 2}),
                "Content-Type", "application/octet-stream");
        assertThat(bytes.body()).isEqualTo("{\"@op\":\"upload\",\"content\":\"bytes:3\",\"name\":\"a.bin:String\"}");
    }

    @Test
    void negotiationWorksOnOwnRoutesToo() throws Exception {
        assertThat(get("/orders/1", "Accept", "text/csv").statusCode()).isEqualTo(406);
    }

    @Test
    void theUniApiRouteStillServesEveryOperation() throws Exception {
        var r = send("POST", "/api/operations/getOrder", HttpRequest.BodyPublishers.ofString("{\"orderId\":3}"),
                "Content-Type", "application/json");
        assertThat(r.body()).isEqualTo("{\"@op\":\"getOrder\",\"orderId\":\"3:Integer\"}");
        assertThat(send("POST", "/api/operations/ping", HttpRequest.BodyPublishers.noBody()).body()).isEqualTo("\"pong\"");
    }

    @Test
    void remoteRestExecutorCallsTheOwnRoutes() {
        var remote = new RemoteRestExecutor(DEF, base());
        var r = (ExecutionOutcome.Success) remote.execute(DEF.operations().get(3),
                Map.of("status", List.of("open"), "limit", 2, "X-Trace", "x"), com.calpano.uniapi.model.Formats.JSON);
        assertThat(r.value()).isEqualTo(Map.of("@op", "listOrders", "status", "[open]:ArrayList",
                "limit", "2:Integer", "X-Trace", "x:String"));
    }

    @Test
    void aPathTheServerKeepsIsRefused() {
        ApiDefinition clash = api("x", "1").operation(operation("spec").http(GET, "/openapi.json").build()).build();
        var e = assertThrows(IllegalStateException.class, () -> new UniApiRestServer(new IExecutor() {
            @Override public ApiDefinition definition() { return clash; }
            @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) { return null; }
        }).start(LOOPBACK, 0));
        assertThat(e).hasMessageThat().isEqualTo("Operation 'spec' has path /openapi.json, which this server keeps for itself");
    }

    @Test
    @SuppressWarnings("unchecked")
    void theLiveSpecShowsOwnRoutesAndIsValid() throws Exception {
        Map<String, Object> spec = new OpenApiSpecGenerator().generate(DEF, base());
        Map<String, Object> paths = (Map<String, Object>) spec.get("paths");
        assertThat(paths.keySet()).containsExactly("/orders/{orderId}", "/orders/report", "/orders",
                "/files/{name}", "/reports/{year}.csv", "/api/operations/ping").inOrder();
        assertThat(((Map<String, Object>) paths.get("/orders/{orderId}")).keySet()).containsExactly("get", "delete").inOrder();
        assertThat(((Map<String, Object>) paths.get("/orders")).keySet()).containsExactly("get", "post").inOrder();
        String yaml = new ObjectMapper(new YAMLFactory()).writeValueAsString(spec);
        assertThat(OpenApiOracle.validateYaml(yaml).errors()).isEmpty();
    }
}
