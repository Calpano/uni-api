package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.CrossSiteGuard;
import com.calpano.uniapi.adapter.Hosts;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.format.ResultRenderer;
import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.OperationError;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundNineFeedbackTest.raw;
import static com.google.common.truth.Truth.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The decisions of 2026-12-11 on the tenth round of downstream feedback: one test group per item. See
 * {@code doc/features/api-wide-errors.adoc} (cross-site requests, the bind warning), {@code content-negotiation.adoc}
 * (nulls) and {@code cli-customisation.adoc} (an unknown command with {@code --help}).
 */
class RoundTenFeedbackTest {

    static final String SET = RoundNineFeedbackTest.SET;

    static String code(OperationError e) {
        return e == null ? null : e.code();
    }

    // ── 1. Container → host: the names container runtimes give the host machine ──

    @Nested
    class HostMachineNames {
        @Test void areLoopbackNames() {
            CrossSiteGuard guard = new CrossSiteGuard();
            // Docker Desktop delivers a container's connection to host.docker.internal over the host's loopback
            for (String name : List.of("host.docker.internal", "gateway.docker.internal", "host.containers.internal",
                    "host.lima.internal", "HOST.DOCKER.INTERNAL", "host.docker.internal."))
                assertThat(guard.check(name + ":8183", null, true)).isNull();
            // from the network too (Linux: --add-host=host.docker.internal:host-gateway arrives on docker0)
            assertThat(guard.check("host.docker.internal:8183", null, false)).isNull();
            // a page served on that name is a loopback origin, as one on localhost is
            assertThat(guard.check("host.docker.internal:8183", "http://host.docker.internal:5173", true)).isNull();
            // allowedHosts does not hold them out
            assertThat(new CrossSiteGuard().allowedHosts("api.example.com").check("host.docker.internal:8183", null, true))
                    .isNull();
            // a look-alike is no such name
            assertThat(code(guard.check("host.docker.internal.evil.example", null, true))).isEqualTo("FORBIDDEN_HOST");
            assertThat(code(guard.check("host.docker.internal.evil.example", null, false))).isEqualTo("FORBIDDEN_HOST");
        }

        @Test void allowedLoopbackHostsAddsNamesWithoutHoldingOthers() {
            CrossSiteGuard guard = new CrossSiteGuard().allowedLoopbackHosts("host.orb.internal", "Dev-Box.lan.");
            assertThat(guard.allowedLoopbackHosts()).containsExactly("host.orb.internal", "dev-box.lan");
            assertThat(guard.check("host.orb.internal:8183", null, true)).isNull();
            assertThat(guard.check("dev-box.lan", "http://dev-box.lan:5173", true)).isNull();
            // not a list every request is held to: a service name and an address still pass from the network
            assertThat(guard.check("api:8183", null, false)).isNull();
            assertThat(guard.check("10.0.0.5:8183", null, false)).isNull();
            assertThat(code(guard.check("evil.example", null, false))).isEqualTo("FORBIDDEN_HOST");
            // allowedHosts would: the service name is refused there
            CrossSiteGuard holding = new CrossSiteGuard().allowedHosts("host.orb.internal");
            assertThat(code(holding.check("api:8183", null, false))).isEqualTo("FORBIDDEN_HOST");
        }

        @Test void overHttp() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new RoundNineFeedbackTest.Executor())
                    .allowedLoopbackHosts("host.orb.internal").start(LOOPBACK, 0);
            try {
                int port = server.port();
                assertThat(raw(port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "host.docker.internal:" + port).status()).isEqualTo(204);
                assertThat(raw(port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "host.orb.internal:" + port).status()).isEqualTo(204);
                assertThat(raw(port, "GET", "/openapi.json", null, "Host", "evil.example:" + port).status())
                        .isEqualTo(403);
            } finally {
                server.stop();
            }
        }
    }

    // ── 2. DNS rebinding through a published port: requests that arrive on eth0 ──

    @Nested
    class NotOverLoopback {
        final CrossSiteGuard guard = new CrossSiteGuard();

        @Test void aDottedNameIsRefused() {
            // the repro: -p 127.0.0.1:38183:8183, the request arrives on the container's eth0
            OperationError e = guard.check("evil.example:38183", "http://evil.example:38183", false);
            assertThat(code(e)).isEqualTo("FORBIDDEN_HOST");
            // round 11: the host without its port, and the additive alsoAllowedHosts(..)
            assertThat(e.message()).contains("not to \"evil.example\": a page whose DNS name points to this "
                    + "server is refused (DNS rebinding); the application can allow it where it is reached by a DNS "
                    + "name, behind a reverse proxy or by its domain");
            assertThat(code(guard.check("evil.example.", null, false))).isEqualTo("FORBIDDEN_HOST");
            assertThat(code(guard.check("a.b.c.example:80", null, false))).isEqualTo("FORBIDDEN_HOST");
        }

        @Test void addressesServiceNamesAndLoopbackNamesPass() {
            // from the host, through the published port
            assertThat(guard.check("localhost:38183", "http://localhost:38183", false)).isNull();
            assertThat(guard.check("127.0.0.1:38183", null, false)).isNull();
            // LAN or a phone, by address: the server's own page works
            assertThat(guard.check("192.168.1.20:8080", "http://192.168.1.20:8080", false)).isNull();
            assertThat(guard.check("[fe80::1]:8080", "http://[fe80::1]:8080", false)).isNull();
            // another container, by service name
            assertThat(guard.check("api:8080", "http://api:8080", false)).isNull();
            assertThat(guard.check("api", null, false)).isNull();
        }

        @Test void overLoopbackAServiceNameIsStillRefused() {
            // unchanged from round 9: over the loopback only loopback names (and now addresses, which cannot rebind)
            assertThat(code(guard.check("mymac:8080", null, true))).isEqualTo("FORBIDDEN_HOST");
            assertThat(code(guard.check("evil.example", null, true))).isEqualTo("FORBIDDEN_HOST");
            assertThat(guard.check("192.168.1.20:8080", null, true)).isNull();
        }

        @Test void aReverseProxyWithADomainNamesIt() {
            OperationError e = guard.check("api.example.com", "https://api.example.com", false);
            assertThat(code(e)).isEqualTo("FORBIDDEN_HOST");
            assertThat(e.message()).contains("the application can allow it");   // round 16: no Java method names
            CrossSiteGuard named = new CrossSiteGuard().allowedHosts("api.example.com");
            assertThat(named.check("api.example.com", "https://api.example.com", false)).isNull();
            assertThat(named.check("api.example.com:443", null, false)).isNull();
        }

        @Test void anOriginEqualToAnUntrustedHostIsNotTheServersOwn() {
            // allowedHosts("*") answers any Host, as adir's workaround did, but a rebound page is no own page
            CrossSiteGuard any = new CrossSiteGuard().allowedHosts("*");
            assertThat(any.check("evil.example:38183", null, false)).isNull();
            OperationError e = any.check("evil.example:38183", "http://evil.example:38183", false);
            assertThat(code(e)).isEqualTo("FORBIDDEN_ORIGIN");
            assertThat(e.message()).contains("only by a name it trusts");
            // round 16: no Java method names in what an end user reads
            assertThat(e.message()).contains("the application can allow that name, or the page");
            // trusted names keep their own pages
            assertThat(any.check("localhost:8183", "http://localhost:8183", false)).isNull();
            assertThat(any.check("192.168.1.20:8183", "http://192.168.1.20:8183", false)).isNull();
            assertThat(new CrossSiteGuard().allowedHosts("*", "app.example.com")
                    .check("app.example.com", "https://app.example.com", false)).isNull();
            assertThat(new CrossSiteGuard().allowedHosts("*").allowedOrigins("https://app.example.com")
                    .check("app.example.com", "https://app.example.com", false)).isNull();
            // over the loopback alike
            assertThat(code(any.check("evil.example:8183", "http://evil.example:8183", true))).isEqualTo("FORBIDDEN_ORIGIN");
        }

        @Test void cardui() {
            // allowedHosts("localhost") holds a server on 0.0.0.0 to loopback names, addresses included
            CrossSiteGuard cardui = new CrossSiteGuard().allowedHosts("localhost");
            assertThat(code(cardui.check("my-service:8080", null, false))).isEqualTo("FORBIDDEN_HOST");
            assertThat(code(cardui.check("192.168.1.20:8080", null, false))).isEqualTo("FORBIDDEN_HOST");
            assertThat(cardui.check("localhost:8080", null, false)).isNull();
            assertThat(cardui.check("host.docker.internal:8080", null, false)).isNull();
        }

        @Test void overTheNetwork() throws Exception {
            String address = nonLoopbackAddress();
            assumeTrue(address != null, "no non-loopback IPv4 address to reach the server by");
            UniApiRestServer server = new UniApiRestServer(new RoundNineFeedbackTest.Executor())
                    .start(Hosts.ALL_INTERFACES, 0);
            try {
                int port = server.port();
                // the repro of the feedback, as curl sent it
                assertThat(rawTo(address, port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "evil.example:" + port, "Origin", "http://evil.example:" + port)).isEqualTo(403);
                assertThat(rawTo(address, port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", address + ":" + port, "Origin", "http://" + address + ":" + port)).isEqualTo(204);
                assertThat(rawTo(address, port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "my-service:" + port)).isEqualTo(204);
            } finally {
                server.stop();
            }
        }
    }

    static String nonLoopbackAddress() throws Exception {
        for (NetworkInterface ni : Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!ni.isUp() || ni.isLoopback()) continue;
            for (InetAddress a : Collections.list(ni.getInetAddresses()))
                if (a instanceof Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress())
                    return a.getHostAddress();
        }
        return null;
    }

    /** The status of an HTTP/1.1 request to {@code address}. */
    static int rawTo(String address, int port, String method, String path, String body, String... headers)
            throws Exception {
        try (Socket socket = new Socket(address, port)) {
            StringBuilder req = new StringBuilder(method + " " + path + " HTTP/1.1\r\n");
            for (int i = 0; i < headers.length; i += 2) req.append(headers[i]).append(": ").append(headers[i + 1]).append("\r\n");
            byte[] bytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            req.append("Content-Length: ").append(bytes.length).append("\r\nConnection: close\r\n\r\n");
            OutputStream out = socket.getOutputStream();
            out.write(req.toString().getBytes(StandardCharsets.UTF_8));
            out.write(bytes);
            out.flush();
            InputStream in = socket.getInputStream();
            String all = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return Integer.parseInt(all.substring(0, all.indexOf("\r\n")).split(" ")[1]);
        }
    }

    // ── 8. A Vite dev proxy ───────────────────────────────────────────────────

    @Test void viteDevProxy() {
        CrossSiteGuard guard = new CrossSiteGuard();
        // opened on localhost: a loopback origin, whatever Host the proxy sends
        assertThat(guard.check("localhost:5173", "http://localhost:5173", true)).isNull();
        assertThat(guard.check("localhost:8080", "http://localhost:5173", true)).isNull();
        // from a phone, changeOrigin: true (Host rewritten to the target): the origin must be named
        assertThat(code(guard.check("localhost:8080", "http://192.168.1.20:5173", true))).isEqualTo("FORBIDDEN_ORIGIN");
        assertThat(new CrossSiteGuard().allowedOrigins("http://192.168.1.20:5173")
                .check("localhost:8080", "http://192.168.1.20:5173", true)).isNull();
        // without changeOrigin the Host is the page's address: its own origin, by an address
        assertThat(guard.check("192.168.1.20:5173", "http://192.168.1.20:5173", true)).isNull();
    }

    // ── 3. An unknown command with --help ─────────────────────────────────────

    @Nested
    class UnknownCommandWithHelp {
        @Test void isUnknownOperation() {
            RoundFourFeedbackTest.Run run = RoundNineFeedbackTest.run("chanel_create", "--help");
            assertThat(run.exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
            assertThat(run.err()).contains("Error [UNKNOWN_OPERATION]: Unknown operation \"chanel_create\"; did you "
                    + "mean channel_create?");
            assertThat(run.out()).isEmpty();
            assertThat(RoundNineFeedbackTest.run("nothingLikeIt", "-h").exit())
                    .isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
            assertThat(RoundNineFeedbackTest.run("setColr", "--version").exit())
                    .isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
        }

        @Test void helpOfAKnownCommandAndOfTheRootStays() {
            RoundFourFeedbackTest.Run root = RoundNineFeedbackTest.run("--help");
            assertThat(root.exit()).isEqualTo(0);
            assertThat(root.out()).contains("channel_create");
            RoundFourFeedbackTest.Run command = RoundNineFeedbackTest.run("channel_create", "--help");
            assertThat(command.exit()).isEqualTo(0);
            assertThat(command.out()).contains("--channel");
            // a value of a command is not taken for a command
            assertThat(RoundNineFeedbackTest.run("channel_create", "general", "--help").exit()).isEqualTo(0);
            // help first, then an unknown command: UNKNOWN_OPERATION as well since round 11 (round 10: the root's help)
            assertThat(RoundNineFeedbackTest.run("--help", "setColr").exit())
                    .isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
        }

        @Test void inAGroup() {
            var def = com.calpano.uniapi.model.ModelBuilder.api("t", "1")
                    .group(com.calpano.uniapi.model.ModelBuilder.group("registered")
                            .operation(com.calpano.uniapi.model.ModelBuilder.operation("list").build()).build())
                    .build();
            var executor = new RoundFourFeedbackTest.Recorder(def);
            RoundFourFeedbackTest.Run run = RoundFourFeedbackTest.cli(executor, "registered", "lst", "--help");
            assertThat(run.exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
            assertThat(run.err()).contains("did you mean list?");
            RoundFourFeedbackTest.Run unknownGroup = RoundFourFeedbackTest.cli(executor, "registerd", "--help");
            assertThat(unknownGroup.exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
            assertThat(RoundFourFeedbackTest.cli(executor, "registered", "list", "--help").exit()).isEqualTo(0);
            assertThat(RoundFourFeedbackTest.cli(executor, "registered", "--help").exit()).isEqualTo(0);
        }
    }

    // ── 4. Nulls in REST's and the CLI's JSON ─────────────────────────────────

    @Nested
    class Nulls {
        @Test void restLeavesOptionalNullsOutAndSatisfiesTheLiveOpenApi() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new RoundNineFeedbackTest.Executor()).start(LOOPBACK, 0);
            try {
                int port = server.port();
                RoundNineFeedbackTest.Raw answer = raw(port, "POST", "/api/operations/channel_info",
                        "{\"channel\":\"general\"}", "Content-Type", "application/json");
                assertThat(answer.status()).isEqualTo(200);
                JsonNode body = answer.json();
                assertThat(body.has("description")).isFalse();
                assertThat(body.path("members").get(0).has("note")).isFalse();
                assertThat(body.has("owner")).isTrue();   // anyType allows null: kept
                assertThat(body.path("owner").isNull()).isTrue();
                JsonNode spec = raw(port, "GET", "/openapi.json", null).json();
                assertThat(oracle(spec, "channel_info", body)).isEmpty();
                // as the executor returned it, the live document's schema would reject it: the reason for the change
                ObjectNode withNull = body.deepCopy();
                withNull.putNull("description");
                assertThat(oracle(spec, "channel_info", withNull)).isNotEmpty();
            } finally {
                server.stop();
            }
        }

        @Test void cliJsonAndYamlLeaveThemOut() throws Exception {
            RoundFourFeedbackTest.Run json = RoundNineFeedbackTest.run("channel_info", "--channel", "general", "--json");
            assertThat(json.exit()).isEqualTo(0);
            JsonNode node = JSON.readTree(json.out());
            assertThat(node.has("description")).isFalse();
            assertThat(node.path("members").get(0).has("note")).isFalse();
            assertThat(node.has("owner")).isTrue();
            // the exported document agrees with what the CLI wrote
            JsonNode exported = JSON.readTree(OpenApiExporter.toJson(RoundNineFeedbackTest.DEF));
            assertThat(oracle(exported, "channel_info", node)).isEmpty();
        }

        @Test void everyStructuredRenderingAgrees() {
            var def = RoundNineFeedbackTest.DEF;
            var type = def.operations().stream().filter(o -> o.name().equals("channel_info")).findFirst().orElseThrow()
                    .result().type();
            Map<String, Object> value = new java.util.LinkedHashMap<>();
            value.put("name", null);           // required: kept, the executor's breach is not hidden
            value.put("description", null);
            value.put("undeclared", null);     // not in the type: left as it is
            for (Formats.Rendering r : List.of(Formats.Rendering.JSON, Formats.Rendering.YAML, Formats.Rendering.NDJSON)) {
                String text = ResultRenderer.render(r, value, type, def, ResultRenderer.Audience.PROGRAM);
                assertThat(text).contains("name");
                assertThat(text).contains("undeclared");
                assertThat(text).doesNotContain("description");
            }
            // MCP's text content, the result as rendered, now agrees with structuredContent
            McpHandler handler = new McpHandler(new RoundNineFeedbackTest.Executor());
            try {
                RoundFourFeedbackTest.mcp(handler, "initialize", "{\"protocolVersion\":\"2025-06-18\"}");
                JsonNode result = RoundFourFeedbackTest.mcp(handler, "tools/call",
                        "{\"name\":\"channel_info\",\"arguments\":{\"channel\":\"general\"}}").path("result");
                JsonNode text = JSON.readTree(result.path("content").get(0).path("text").asText());
                assertThat(text).isEqualTo(result.path("structuredContent"));
            } catch (Exception e) {
                throw new AssertionError(e);
            }
        }
    }

    /**
     * The networknt validator's verdict on {@code body} against the {@code 200} JSON response schema of the operation
     * {@code operationId} in the OpenAPI document {@code spec}, its components at hand for {@code $ref}.
     */
    static List<String> oracle(JsonNode spec, String operationId, JsonNode body) throws Exception {
        JsonNode schema = null;
        for (Iterator<JsonNode> paths = spec.path("paths").elements(); paths.hasNext(); ) {
            for (Iterator<JsonNode> ops = paths.next().elements(); ops.hasNext(); ) {
                JsonNode op = ops.next();
                if (operationId.equals(op.path("operationId").asText()))
                    schema = op.path("responses").path("200").path("content").path("application/json").path("schema");
            }
        }
        assertThat(schema).isNotNull();
        assertThat(schema.isMissingNode()).isFalse();
        ObjectNode withComponents = schema.deepCopy();
        if (spec.has("components")) withComponents.set("components", spec.get("components"));
        tools.jackson.databind.ObjectMapper json3 = tools.jackson.databind.json.JsonMapper.builder().build();
        var validator = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(json3.readTree(withComponents.toString()));
        return validator.validate(json3.readTree(body.toString())).stream().map(Object::toString).toList();
    }

    // ── 5. FORBIDDEN_HOST wording ─────────────────────────────────────────────

    @Nested
    class HostMessages {
        /** A guard that knows a name of this machine, whatever machine runs the test. */
        static CrossSiteGuard named() {
            return new CrossSiteGuard().machineNames(() -> java.util.Set.of("maxxbook"));
        }

        @Test void anAddressIsNoRebinding() {
            // round 12: the wording depends on this machine's names, so the test names them
            OperationError e = named().allowedHosts("localhost", "my-service").check("10.0.0.5:8080", null, false);
            assertThat(code(e)).isEqualTo("FORBIDDEN_HOST");
            // round 11: this machine's own names, the host without its port, the additive alsoAllowedHosts(..)
            assertThat(e.message()).isEqualTo("This server answers requests to localhost, 127.0.0.1, [::1], my-service "
                    + "and this machine's own names (its host name, host.docker.internal and similar), "
                    + "not to \"10.0.0.5\", an address rather than a name: a reverse proxy, or a client that "
                    + "reached this server by another address, sent it (not DNS rebinding, which needs a name); the "
                    + "application can allow it");
        }

        @Test void namesOnce() {
            OperationError e = named().allowedHosts("localhost", "127.0.0.1", "api.example.com")
                    .check("evil.example", null, true);
            assertThat(e.message()).startsWith("This server answers requests to localhost, 127.0.0.1, [::1], "
                    + "api.example.com and this machine's own names (its host name, host.docker.internal and similar), "
                    + "not to \"evil.example\"; a page whose name points to this machine is refused (DNS rebinding)");
            OperationError overLoopback = named().check("evil.example", null, true);
            assertThat(overLoopback.message()).isEqualTo("This server answers requests over the loopback to IP "
                    + "addresses, localhost, 127.0.0.1, [::1] and this machine's own names (its host name, "
                    + "host.docker.internal and similar), not to \"evil.example\": a page whose DNS name points to this "
                    + "machine is refused (DNS rebinding); the application can allow it");
        }

        @Test void ipLiterals() {
            assertThat(CrossSiteGuard.isIpLiteral("192.168.1.20")).isTrue();
            assertThat(CrossSiteGuard.isIpLiteral("[fe80::1%25en0]")).isTrue();
            assertThat(CrossSiteGuard.isIpLiteral("[::1]")).isTrue();
            assertThat(CrossSiteGuard.isIpLiteral("1.2.3.example")).isFalse();
            assertThat(CrossSiteGuard.isIpLiteral("api")).isFalse();
        }
    }

    // ── 6. The bind warning can be quiet ──────────────────────────────────────

    @Test void theBindWarningCanBeQuiet() {
        assertThat(Hosts.isQuiet()).isFalse();
        Hosts.quiet(true);
        try {
            assertThat(Hosts.isQuiet()).isTrue();
            // still bound to every interface, logged at INFO
            assertThat(Hosts.bind("0.0.0.0", "The REST server", 0)).isEqualTo("0.0.0.0");
        } finally {
            Hosts.quiet(false);
        }
        System.setProperty("uniapi.bindWarning", "off");
        try {
            assertThat(Hosts.isQuiet()).isTrue();
        } finally {
            System.clearProperty("uniapi.bindWarning");
        }
        assertThat(Hosts.isQuiet()).isFalse();
    }
}
