package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.CrossSiteGuard;
import com.calpano.uniapi.adapter.Hosts;
import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.mcp.McpSseServer;
import com.calpano.uniapi.adapter.mcp.McpStreamableServer;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.io.ErrorResponses;
import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.fasterxml.jackson.databind.JsonNode;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.google.common.truth.Truth.assertThat;

/**
 * The decisions of 2026-12-11 on the ninth round of downstream feedback: one test group per item. See
 * {@code doc/features/argument-validation.adoc}, {@code api-wide-errors.adoc}, {@code cli-customisation.adoc} and
 * {@code content-negotiation.adoc}.
 */
class RoundNineFeedbackTest {

    static final String LONG_PATH = "/home/someone/projects/a-rather-long-directory-name/with/several/levels/below/"
            + "it/README.adoc";

    static final ApiDefinition DEF = api("t", "1")
            // shannon
            .operation(operation("channel_create")
                    .param(single("channel", stringType().build()).required(true).build())
                    .param(single("description", stringType().build()).build())
                    .build())
            .operation(operation("send_message")
                    .param(single("target", stringType().build()).required(true).build())
                    .param(single("message", stringType().build()).required(true).build())
                    .build())
            .operation(operation("list_sessions")
                    .result(result(arrayType(objectType().property("id", stringType().build())
                            .property("name", stringType().build()).build()).build()).build())
                    .build())
            .operation(operation("list_names")
                    .result(result(arrayType(stringType().build()).build()).build())
                    .build())
            .operation(operation("channel_info")
                    .param(single("channel", stringType().build()).required(true).build())
                    .result(result(objectType()
                            .property("name", stringType().build())
                            .property("description", stringType().build())
                            .property("owner", anyType())
                            .property("members", arrayType(objectType()
                                    .property("id", stringType().build())
                                    .property("note", stringType().build()).required("id").build()).build())
                            .required("name").build()).build())
                    .build())
            // kbt
            .operation(operation("set")
                    .param(single("pointer", stringType().build()).required(true).build())
                    .param(single("json", stringType().build()).build())
                    .build())
            // adir
            .operation(operation("reviewMark")
                    .param(single("root", stringType().build()).shortAlias("r").required(true).build())
                    .param(single("coverage", stringType().build()).required(true).build())
                    .build())
            .operation(operation("searchItems")
                    .param(single("root", stringType().build()).shortAlias("r").required(true).build())
                    .param(single("query", stringType().build()).shortAlias("q").build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").build())
                    .build())
            .operation(operation("review")
                    .param(single("reviewType", stringType().build()).build())
                    .param(single("reviewer", stringType().build()).build())
                    .param(single("other", stringType().build()).build())
                    .build())
            .operation(operation("readLines")
                    .param(single("lines", integerType().build()).required(true).build())
                    .build())
            // kbt's merge
            .operation(operation("merge")
                    .param(list("ids", stringType().build()).required(true).build())
                    .param(single("into", stringType().build()).required(true).build())
                    .param(list("versions", stringType().build()).build())
                    .build())
            .operation(operation("build")
                    .param(list("dirs", stringType().pattern("^[\\w.-]+=(on|off)$", "name=on or name=off").build())
                            .shortAlias("d").build())
                    .build())
            // bcard's issues, with several string options
            .operation(operation("issues")
                    .param(single("root", stringType().build()).build())
                    .param(single("query", stringType().build()).build())
                    .param(single("label", stringType().build()).build())
                    .param(single("limit", integerType().minValue(1).build()).build())
                    .build())
            .operation(operation("tree")
                    .param(single("depth", integerType().build()).required(true).build())
                    .build())
            .operation(operation("ping")
                    .result(result(objectType().property("ok", booleanType()).build()).build())
                    .build())
            .build();

    /** Records the calls, and answers what each operation's result needs. */
    static final class Executor implements IExecutor {
        final List<Map<String, Object>> calls = Collections.synchronizedList(new ArrayList<>());

        @Override public ApiDefinition definition() { return DEF; }

        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            return new ExecutionOutcome.Success(switch (op.name()) {
                case "list_sessions", "list_names" -> List.of();
                case "channel_info" -> {
                    Map<String, Object> member = new LinkedHashMap<>();
                    member.put("id", "m1");
                    member.put("note", null);
                    Map<String, Object> channel = new LinkedHashMap<>();
                    channel.put("name", "general");
                    channel.put("description", null);
                    channel.put("owner", null);
                    channel.put("members", List.of(member));
                    yield channel;
                }
                case "ping" -> Map.of("ok", true);
                default -> null;
            });
        }
    }

    static RoundFourFeedbackTest.Run run(String... args) {
        return cli(new Executor(), args);
    }

    // ── 1. Cross-site requests ────────────────────────────────────────────────

    /** An HTTP/1.1 request on a socket: Java's HttpClient does not let a test set {@code Host}. */
    record Raw(int status, String body, Map<String, String> headers) {
        JsonNode json() throws Exception { return JSON.readTree(body); }
    }

    static Raw raw(int port, String method, String path, String body, String... headers) throws Exception {
        try (Socket socket = new Socket(LOOPBACK, port)) {
            StringBuilder req = new StringBuilder(method + " " + path + " HTTP/1.1\r\n");
            boolean host = false;
            for (int i = 0; i < headers.length; i += 2) {
                req.append(headers[i]).append(": ").append(headers[i + 1]).append("\r\n");
                host |= headers[i].equalsIgnoreCase("Host");
            }
            if (!host) req.append("Host: ").append(LOOPBACK).append(':').append(port).append("\r\n");
            byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            req.append("Content-Length: ").append(bytes.length).append("\r\nConnection: close\r\n\r\n");
            OutputStream out = socket.getOutputStream();
            out.write(req.toString().getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
            InputStream in = socket.getInputStream();
            String all = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            int split = all.indexOf("\r\n\r\n");
            String head = all.substring(0, split);
            String rest = all.substring(split + 4);
            Map<String, String> hs = new LinkedHashMap<>();
            String[] lines = head.split("\r\n");
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                hs.put(lines[i].substring(0, colon).strip().toLowerCase(Locale.ROOT), lines[i].substring(colon + 1).strip());
            }
            if ("chunked".equalsIgnoreCase(hs.get("transfer-encoding"))) rest = unchunk(rest);
            return new Raw(Integer.parseInt(lines[0].split(" ")[1]), rest, hs);
        }
    }

    private static String unchunk(String s) {
        StringBuilder out = new StringBuilder();
        int at = 0;
        while (true) {
            int eol = s.indexOf("\r\n", at);
            int size = Integer.parseInt(s.substring(at, eol).strip().split(";")[0], 16);
            if (size == 0) return out.toString();
            out.append(s, eol + 2, eol + 2 + size);
            at = eol + 2 + size + 2;
        }
    }

    static final String SET = "{\"pointer\":\"/x\",\"json\":\"1\"}";
    static final String CALL = "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/call\",\"params\":{\"name\":\"set\","
            + "\"arguments\":{\"pointer\":\"/x\"}}}";

    @Nested
    class CrossSite {
        @Test void aForeignOriginCannotRunAnOperation() throws Exception {
            Executor executor = new Executor();
            UniApiRestServer server = new UniApiRestServer(executor).start(LOOPBACK, 0);
            try {
                // the repro: a "simple request", text/plain from another site
                Raw r = raw(server.port(), "POST", "/api/operations/set", SET,
                        "Content-Type", "text/plain", "Origin", "http://evil.example");
                assertThat(r.status()).isEqualTo(403);
                assertThat(r.json().path("code").asText()).isEqualTo("FORBIDDEN_ORIGIN");
                // the same with JSON: still refused, the origin is foreign
                assertThat(raw(server.port(), "POST", "/api/operations/set", SET,
                        "Content-Type", "application/json", "Origin", "http://evil.example").status()).isEqualTo(403);
                assertThat(raw(server.port(), "POST", "/api/operations/set", SET,
                        "Content-Type", "application/json", "Origin", "null").status()).isEqualTo(403);
                assertThat(executor.calls).isEmpty();
            } finally {
                server.stop();
            }
        }

        @Test void aBodyThatIsNotJsonIs415() throws Exception {
            Executor executor = new Executor();
            UniApiRestServer server = new UniApiRestServer(executor).start(LOOPBACK, 0);
            try {
                Raw plain = raw(server.port(), "POST", "/api/operations/set", SET, "Content-Type", "text/plain");
                assertThat(plain.status()).isEqualTo(415);
                assertThat(plain.json().path("code").asText()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
                assertThat(plain.json().path("message").asText()).contains("application/json, not text/plain");
                Raw none = raw(server.port(), "POST", "/api/operations/set", SET);
                assertThat(none.status()).isEqualTo(415);
                Raw form = raw(server.port(), "POST", "/api/operations/set", SET,
                        "Content-Type", "application/x-www-form-urlencoded");
                assertThat(form.json().path("message").asText()).contains("curl -d");
                assertThat(executor.calls).isEmpty();
                // JSON with a charset, and no body without a type, pass
                assertThat(raw(server.port(), "POST", "/api/operations/set", SET,
                        "Content-Type", "application/json; charset=utf-8").status()).isEqualTo(204);
                assertThat(raw(server.port(), "POST", "/api/operations/list_sessions", "").status()).isEqualTo(200);
            } finally {
                server.stop();
            }
        }

        @Test void loopbackPagesAndClientsWithoutOriginWork() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Executor()).start(LOOPBACK, 0);
            try {
                int port = server.port();
                // a Vite dev server, and its proxy, on another port of this machine
                for (String origin : List.of("http://localhost:5173", "http://127.0.0.1:5173", "http://[::1]:5173",
                        "https://localhost", "http://127.0.0.1:" + port))
                    assertThat(raw(port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                            "Origin", origin).status()).isEqualTo(204);
                assertThat(raw(port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "localhost:5173", "Origin", "http://localhost:5173").status()).isEqualTo(204);
                assertThat(raw(port, "GET", "/openapi.json", null).status()).isEqualTo(200);
            } finally {
                server.stop();
            }
        }

        @Test void aReboundNameIsRefused() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Executor()).start(LOOPBACK, 0);
            try {
                // DNS rebinding: evil.example resolves to 127.0.0.1, so the page is same-origin
                Raw r = raw(server.port(), "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "evil.example:" + server.port(), "Origin", "http://evil.example:" + server.port());
                assertThat(r.status()).isEqualTo(403);
                assertThat(r.json().path("code").asText()).isEqualTo("FORBIDDEN_HOST");
                assertThat(r.json().path("message").asText()).contains("DNS rebinding");
                assertThat(raw(server.port(), "GET", "/openapi.json", null, "Host", "evil.example").status())
                        .isEqualTo(403);
            } finally {
                server.stop();
            }
        }

        @Test void allowListsForDeployments() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Executor())
                    .allowedHosts("my-service").allowedOrigins("https://app.example.com").start(LOOPBACK, 0);
            try {
                int port = server.port();
                // a container reached by its service name, a page of the deployment's own origin
                assertThat(raw(port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "my-service:" + port).status()).isEqualTo(204);
                assertThat(raw(port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "my-service:" + port, "Origin", "http://my-service:" + port).status()).isEqualTo(204);
                assertThat(raw(port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Origin", "https://app.example.com").status()).isEqualTo(204);
                assertThat(raw(port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Origin", "https://other.example.com").status()).isEqualTo(403);
                assertThat(raw(port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "other-name:" + port).status()).isEqualTo(403);
            } finally {
                server.stop();
            }
            UniApiRestServer open = new UniApiRestServer(new Executor()).allowedOrigins("*").allowedHosts("*")
                    .start(LOOPBACK, 0);
            try {
                assertThat(raw(open.port(), "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "any.example", "Origin", "http://evil.example").status()).isEqualTo(204);
            } finally {
                open.stop();
            }
        }

        @Test void theHostsRoutesAreGuardedToo() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Executor())
                    .routes(cfg -> cfg.routes.get("/hello", ctx -> ctx.result("hi"))).start(LOOPBACK, 0);
            try {
                assertThat(raw(server.port(), "GET", "/hello", null).body()).isEqualTo("hi");
                assertThat(raw(server.port(), "GET", "/hello", null, "Origin", "http://evil.example").status())
                        .isEqualTo(403);
            } finally {
                server.stop();
            }
        }

        static void mcpGuarded(int port, String path, Executor executor) throws Exception {
            Raw foreign = raw(port, "POST", path, CALL, "Content-Type", "application/json", "Origin", "http://evil.example");
            assertThat(foreign.status()).isEqualTo(403);
            assertThat(foreign.json().path("id").asInt()).isEqualTo(7);
            assertThat(foreign.json().path("error").path("data").path("code").asText()).isEqualTo("FORBIDDEN_ORIGIN");
            Raw plain = raw(port, "POST", path, CALL, "Content-Type", "text/plain");
            assertThat(plain.status()).isEqualTo(415);
            assertThat(plain.json().path("error").path("code").asInt()).isEqualTo(-32600);
            assertThat(raw(port, "POST", path, CALL, "Content-Type", "application/json", "Host", "evil.example")
                    .status()).isEqualTo(403);
            assertThat(executor.calls).isEmpty();
            Raw ok = raw(port, "POST", path, CALL, "Content-Type", "application/json", "Origin", "http://localhost:5173");
            assertThat(ok.status()).isEqualTo(200);
            assertThat(executor.calls).hasSize(1);
        }

        @Test void mcpStandalone() throws Exception {
            Executor executor = new Executor();
            McpStreamableServer server = new McpStreamableServer(executor).start(LOOPBACK, 0);
            try {
                mcpGuarded(server.port(), McpStreamableServer.PATH, executor);
            } finally {
                server.stop();
            }
        }

        @Test void mcpMounted() throws Exception {
            Executor executor = new Executor();
            UniApiRestServer server = new UniApiRestServer(executor).mcp("/mcp").start(LOOPBACK, 0);
            try {
                mcpGuarded(server.port(), "/mcp", executor);
                // the REST server's allow-list holds for its MCP too
            } finally {
                server.stop();
            }
            UniApiRestServer allowing = new UniApiRestServer(new Executor()).allowedOrigins("https://app.example.com")
                    .mcp("/mcp").start(LOOPBACK, 0);
            try {
                assertThat(raw(allowing.port(), "POST", "/mcp", CALL, "Content-Type", "application/json",
                        "Origin", "https://app.example.com").status()).isEqualTo(200);
            } finally {
                allowing.stop();
            }
        }

        @Test void mcpSse() throws Exception {
            McpSseServer server = new McpSseServer(new Executor()).start(LOOPBACK, 0);
            try {
                Raw foreign = raw(server.port(), "POST", "/mcp/message?sessionId=x", CALL, "Content-Type",
                        "application/json", "Origin", "http://evil.example");
                assertThat(foreign.status()).isEqualTo(403);
                assertThat(raw(server.port(), "POST", "/mcp/message?sessionId=x", CALL, "Content-Type", "text/plain")
                        .status()).isEqualTo(415);
                // an unknown session: a JSON-RPC error that answers the id (item 4)
                Raw unknown = raw(server.port(), "POST", "/mcp/message?sessionId=x", CALL, "Content-Type",
                        "application/json");
                assertThat(unknown.status()).isEqualTo(404);
                assertThat(unknown.json().path("id").asInt()).isEqualTo(7);
            } finally {
                server.stop();
            }
        }

        @Test void theGuardsRules() {
            CrossSiteGuard guard = new CrossSiteGuard();
            assertThat(guard.check("127.0.0.1:8080", null, true)).isNull();
            assertThat(guard.check("localhost:8080", "http://localhost:5173", true)).isNull();
            assertThat(guard.check("app.localhost:8080", "http://app.localhost:5173", true)).isNull();
            assertThat(guard.check("[::1]:8080", "http://[::1]:8080", true)).isNull();
            assertThat(guard.check("evil.example", null, true).code()).isEqualTo("FORBIDDEN_HOST");
            // reached over the network, by name: no Host check without allowedHosts (a container bound to 0.0.0.0)
            assertThat(guard.check("my-service:8080", null, false)).isNull();
            assertThat(guard.check("my-service:8080", "http://my-service:8080", false)).isNull();
            assertThat(guard.check("my-service", "http://my-service:80", false)).isNull();
            assertThat(guard.check("my-service:8080", "http://evil.example", false).code()).isEqualTo("FORBIDDEN_ORIGIN");
            assertThat(guard.check("localhost", "file://", true).code()).isEqualTo("FORBIDDEN_ORIGIN");
            assertThat(new CrossSiteGuard().allowedHosts("localhost").check("my-service:8080", null, false).code())
                    .isEqualTo("FORBIDDEN_HOST");
            assertThat(new CrossSiteGuard().allowedOrigins("HTTPS://App.Example.com:443/").allowedOrigins())
                    .containsExactly("https://app.example.com");
            assertThat(CrossSiteGuard.jsonBody("application/vnd.api+json", true)).isNull();
            assertThat(CrossSiteGuard.jsonBody(null, false)).isNull();
            assertThat(CrossSiteGuard.jsonBody(null, true).code()).isEqualTo("UNSUPPORTED_MEDIA_TYPE");
            assertThat(CrossSiteGuard.isLoopbackAddress("0:0:0:0:0:0:0:1")).isTrue();
            assertThat(CrossSiteGuard.isLoopbackAddress("192.168.1.2")).isFalse();
        }
    }

    // ── 2. structuredContent satisfies its outputSchema ───────────────────────

    @Test void structuredContentSatisfiesItsOutputSchema() throws Exception {
        McpHandler handler = new McpHandler(new Executor());
        RoundFourFeedbackTest.mcp(handler, "initialize", "{\"protocolVersion\":\"2025-06-18\"}");
        JsonNode toolList = RoundFourFeedbackTest.mcp(handler, "tools/list", "{}").path("result").path("tools");
        JsonNode schema = null;
        for (JsonNode t : toolList) if (t.path("name").asText().equals("channel_info")) schema = t.path("outputSchema");
        assertThat(schema).isNotNull();
        JsonNode result = RoundFourFeedbackTest.mcp(handler, "tools/call",
                "{\"name\":\"channel_info\",\"arguments\":{\"channel\":\"general\"}}").path("result");
        JsonNode structured = result.path("structuredContent");
        assertThat(structured.has("description")).isFalse();
        assertThat(structured.path("members").get(0).has("note")).isFalse();
        // anyType allows null: kept
        assertThat(structured.has("owner")).isTrue();
        tools.jackson.databind.ObjectMapper json3 = tools.jackson.databind.json.JsonMapper.builder().build();
        var oracle = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(json3.readTree(schema.toString()));
        assertThat(oracle.validate(json3.readTree(structured.toString()))).isEmpty();
        // as the executor returned it, the schema would reject it: the reason for the change
        assertThat(oracle.validate(json3.readTree("{\"name\":\"general\",\"description\":null}"))).isNotEmpty();
    }

    // ── 3. An empty table in a pipe ───────────────────────────────────────────

    static String out(boolean terminal, String... args) {
        StringWriter out = new StringWriter(), err = new StringWriter();
        new UniApiCliRunner(new Executor(), new PrintWriter(out), new PrintWriter(err), System.in, terminal, null).run(args);
        return out.toString();
    }

    @Test void anEmptyTableIsNoLineInAPipe() {
        assertThat(out(false, "list_sessions")).isEmpty();
        assertThat(out(false, "list_names")).isEmpty();
        // a person sees that it ran: the header where the columns are known, else (none)
        assertThat(out(true, "list_sessions").strip()).isEqualTo("ID  NAME");
        assertThat(out(true, "list_names")).isEqualTo("(none)\n");
        assertThat(out(false, "list_sessions", "--json")).isEqualTo("[]" + System.lineSeparator());
    }

    // ── 4. JSON-RPC errors answer the request's id ────────────────────────────

    @Test void httpLevelErrorsEchoTheId() throws Exception {
        McpStreamableServer server = new McpStreamableServer(new Executor()).start(LOOPBACK, 0);
        try {
            int port = server.port();
            Raw unknown = raw(port, "POST", "/mcp", CALL, "Content-Type", "application/json", "Mcp-Session-Id", "nope");
            assertThat(unknown.status()).isEqualTo(404);
            assertThat(unknown.json().path("id").asInt()).isEqualTo(7);
            Raw version = raw(port, "POST", "/mcp", "{\"jsonrpc\":\"2.0\",\"id\":\"a\",\"method\":\"ping\"}",
                    "Content-Type", "application/json", "MCP-Protocol-Version", "1999-01-01");
            assertThat(version.status()).isEqualTo(400);
            assertThat(version.json().path("id").asText()).isEqualTo("a");
            // a notification, a batch, a body that does not parse: null
            Raw notification = raw(port, "POST", "/mcp", "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}",
                    "Content-Type", "application/json", "Mcp-Session-Id", "nope");
            assertThat(notification.json().path("id").isNull()).isTrue();
            Raw batch = raw(port, "POST", "/mcp", "[" + CALL + "]", "Content-Type", "application/json",
                    "Mcp-Session-Id", "nope");
            assertThat(batch.json().path("id").isNull()).isTrue();
        } finally {
            server.stop();
        }
    }

    // ── 5. No logging provider of uni-api's choice ────────────────────────────

    @Test void theBindWarningHasAProviderInTests() {
        // the tests bring slf4j-simple (test scope); an application without a provider gets the warning on stderr
        assertThat(Hosts.warning("The MCP server", "0.0.0.0", 0)).endsWith("in a container publish the port on 127.0.0.1");
    }

    // ── 6. Counted once ───────────────────────────────────────────────────────

    @Nested
    class CountedOnce {
        @Test void aSimilarNameForAMissingOption() {
            RoundFourFeedbackTest.Run run = run("channel_create", "--chanel", "x");
            assertThat(run.err()).contains("--chanel: is not a parameter of channel_create; did you mean --channel?");
            assertThat(run.err()).doesNotContain("--channel: is required");
            assertThat(run.err()).doesNotContain("invalid arguments");
        }

        @Test void anAbbreviationForAMissingOption() {
            assertThat(run("set", "--ptr", "/data/x").err()).doesNotContain("--pointer: is required");
            RoundFourFeedbackTest.Run adir = run("reviewMark", "-r", "P", "--cov", "pom.xml");
            assertThat(adir.err()).contains("did you mean --coverage?");
            assertThat(adir.err()).doesNotContain("--coverage: is required");
        }

        @Test void theUnknownOptionsValueIsNotSuggestedAgain() {
            RoundFourFeedbackTest.Run run = run("searchItems", "-r", "P", "--qry", "a", "b");
            assertThat(run.err()).contains("--qry: is not a parameter of searchItems; did you mean --query?");
            assertThat(run.err()).contains("\"b\": is not expected; searchItems takes no positional arguments\n");
            assertThat(run.err()).doesNotContain("--query b");
        }

        @Test void restAndMcp() throws Exception {
            assertThat(callText(new Executor(), "channel_create", "{\"chanel\":\"x\"}"))
                    .isEqualTo("Error [BAD_ARGUMENT]: chanel: is not a parameter of channel_create; did you mean channel? "
                            + "the parameters are channel, description");
            assertThat(callText(new Executor(), "readLines", "{\"line\":3}")).doesNotContain("lines: is required");
            // round 8's rule on REST and MCP, the one required parameter missing, was removed in round 23 (bcard's
            // {"prio": "B"} → key, which answered 200 and set nothing): to is like no parameter
            assertThat(callText(new Executor(), "send_message", "{\"to\":\"x\",\"message\":\"hi\"}"))
                    .isEqualTo("Error [BAD_ARGUMENT]: 2 invalid arguments:\nto: is not a parameter of send_message; "
                            + "the parameters are target, message\ntarget: is required");
            UniApiRestServer server = new UniApiRestServer(new Executor()).start(LOOPBACK, 0);
            try {
                assertThat(RoundSevenFeedbackTest.details(RoundFourFeedbackTest.send(server, "POST",
                        "/api/operations/channel_create", "{\"chanel\":\"x\"}")))
                        .containsExactly("chanel: is not a parameter of channel_create; did you mean channel? the "
                                + "parameters are channel, description");
            } finally {
                server.stop();
            }
        }
    }

    // ── 7. One suggestion per option ──────────────────────────────────────────

    @Test void anOptionIsSuggestedOnce() throws Exception {
        RoundFourFeedbackTest.Run run = run("set", "--ptr", "/data/x", "--value", "1");
        assertThat(run.err()).contains("--ptr: is not a parameter of set; did you mean --pointer?");
        assertThat(run.err()).contains("--value: is not a parameter of set\n");
        assertThat(run.err().split("--pointer", -1).length - 1).isEqualTo(2);   // the suggestion and the list
        assertThat(callText(new Executor(), "set", "{\"ptr\":\"/x\",\"pointr\":\"/y\"}"))
                .endsWith("pointr: is not a parameter of set");
    }

    // ── 8. Surplus words ──────────────────────────────────────────────────────

    @Nested
    class SurplusWords {
        @Test void aListOptionOnTheCommandLine() {
            // round 16: Person follows --into's value, which it may be the rest of; round 17: a note naming no option;
            // round 22: no note, a surplus word as any other
            RoundFourFeedbackTest.Run run = run("merge", "--ids", "Carol", "--into", "Y", "Person");
            assertThat(run.err()).contains("\"Person\": is not expected; merge takes no positional arguments\n");
            assertThat(run.err()).doesNotContain("--into 'Y Person'");
            assertThat(run.err()).doesNotContain("--versions");
        }

        @Test void anInvalidValueIsNotCopied() {
            RoundFourFeedbackTest.Run run = run("build", "-d", "src", "lib=off");
            assertThat(run.err()).contains("--dirs: must be name=on or name=off");
            assertThat(run.err()).contains("\"lib=off\": is not expected; to give several, repeat the option: --dirs lib=off");
            assertThat(run.err()).doesNotContain("--dirs src");
        }

        @Test void aPathGoesToThePathOption() {
            // round 16: no path heuristics; --limit and --root are not on the line, and --root takes any word
            assertThat(run("issues", "./docs").err()).doesNotContain("did you mean");
            assertThat(run("issues", "notes.adoc").err()).doesNotContain("did you mean");
            // not a path, several take it: nothing
            assertThat(run("issues", "D").err()).doesNotContain("did you mean");
        }
    }

    // ── 9. An abbreviation of two names ───────────────────────────────────────

    @Test void anAbbreviationOfTwoNamesNamesBoth() {
        assertThat(Suggestions.similar("--rvw", List.of("--reviewType", "--reviewer", "--other")))
                .containsExactly("--reviewType", "--reviewer").inOrder();
        assertThat(run("review", "--rvw", "x").err()).contains("did you mean --reviewType, --reviewer?");
        assertThat(Suggestions.similar("abc", List.of("abcd1", "abcd2", "abcd3", "abcd4"))).isNotEmpty();
        // more than three names it abbreviates: a guess among many, none
        assertThat(Suggestions.similar("rvw", List.of("reviewA1", "reviewB2", "reviewC3", "reviewD4"))).isEmpty();
    }

    // ── 10. MCP wording ───────────────────────────────────────────────────────

    @Test void mcpWording() throws Exception {
        assertThat(callText(new Executor(), "ping", "{\"format\":\"yaml\"}")).isEqualTo("Error [BAD_ARGUMENT]: format: is "
                + "not a parameter of ping, which takes none (\"yaml\" is not available: the result has one format, json "
                + "(application/json))");   // REST's words since round 33, one wording since round 34
        JsonNode parse = JSON.readTree(new McpHandler(new Executor()).handle("{x"));
        assertThat(parse.path("error").path("message").asText())
                .isEqualTo("Parse error: the request is not valid JSON (line 1, column 2)");
        assertThat(parse.path("error").path("code").asInt()).isEqualTo(-32700);
    }

    // ── 11. The bind warning, the rules of details ────────────────────────────

    @Test void bindWarningFitsContainers() {
        assertThat(Hosts.warning("The REST server", "0.0.0.0", 8183)).isEqualTo("The REST server listens on all interfaces "
                + "(0.0.0.0:8183): reachable from other machines; bind 127.0.0.1 to keep it local, or in a container "
                + "publish the port on 127.0.0.1 (-p 127.0.0.1:8183:8183)");
    }

    @Test void theErrorSchemaSaysTheRules() throws Exception {
        JsonNode exported = JSON.readTree(OpenApiExporter.toJson(DEF));
        String rule = exported.at("/components/schemas/Error/properties/details/items/properties/rule/description").asText();
        assertThat(rule).isEqualTo(ErrorResponses.RULES_DESCRIPTION);
        for (String r : List.of("required", "type", "enum", "unknown", "location", "missingValue", "invalid", "notBlank"))
            assertThat(rule).contains(r);
        UniApiRestServer server = new UniApiRestServer(new Executor()).start(LOOPBACK, 0);
        try {
            JsonNode live = raw(server.port(), "GET", "/openapi.json", null).json();
            assertThat(live.at("/components/schemas/Error/properties/details/items/properties/rule/description").asText())
                    .isEqualTo(ErrorResponses.RULES_DESCRIPTION);
        } finally {
            server.stop();
        }
    }

    // ── 12. The order of the command line, long words ─────────────────────────

    @Test void longSurplusWordsKeepTheirPlaceAndTheirEnd() {
        RoundFourFeedbackTest.Run run = run("tree", "--depth", "1", LONG_PATH, "5");
        List<String> lines = run.err().lines().filter(l -> l.contains("is not expected")).toList();
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).contains("README.adoc\": is not expected");
        assertThat(lines.get(0)).contains("\"/home/someone/projec…");
        assertThat(lines.get(1)).contains("\"5\": is not expected");
        assertThat(ArgumentValidator.showWord("a".repeat(60))).isEqualTo("\"" + "a".repeat(60) + "\"");
        assertThat(ArgumentValidator.showWord("a".repeat(100)).codePointCount(0, 62)).isEqualTo(62);
    }
}
