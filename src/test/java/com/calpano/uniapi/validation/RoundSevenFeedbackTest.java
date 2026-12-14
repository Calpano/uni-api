package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.mcp.McpStreamableServer;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.StringType;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Oracle;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.flat;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.op;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.google.common.truth.Truth.assertThat;

/**
 * The decisions of 2026-12-11 on the seventh round of downstream feedback: one test group per item. See
 * {@code doc/features/argument-validation.adoc}, {@code api-wide-errors.adoc}, {@code cli-customisation.adoc} and
 * {@code content-negotiation.adoc}.
 */
class RoundSevenFeedbackTest {

    static final StringType STATUS = stringType().enumValues("open", "done").build();
    static final StringType PRIO = stringType().enumValues("A", "B", "C").build();

    /** bcard's issues, and a few more. */
    static final ApiDefinition DEF = api("bcard", "1")
            .operation(operation("issues")
                    .param(single("repo", stringType().build()).shortAlias("r").required(true).build())
                    .param(list("status", STATUS).build())
                    .param(list("prio", PRIO).split(",").build())
                    .param(single("limit", integerType().minValue(1).build()).build())
                    .result(result(stringType().build()).build())
                    .build())
            .operation(operation("issue")
                    .param(single("repo", stringType().build()).shortAlias("r").required(true).build())
                    .param(single("id", stringType().build()).required(true).build())
                    .build())
            .operation(operation("readTree")
                    .param(single("path", stringType().build()).required(true).build())
                    .param(single("depth", integerType().minValue(0).build()).build())
                    .result(result(objectType().property("name", stringType().build()).build()).build())
                    .build())
            .operation(operation("report")
                    .param(single("month", stringType().build()).build())
                    .result(result(stringType().build()).format(Formats.produced("text/markdown", "markdown")).build())
                    .build())
            .operation(operation("send_message")
                    .param(single("to", stringType().build()).required(true).build())
                    .param(single("message", stringType().build()).required(true).build())
                    .param(single("priority", integerType().minValue(1).build()).build())
                    .build())
            .operation(operation("tag")
                    .param(list("labels", stringType().build()).acceptSingle().build())
                    .param(single("ids", arrayType(integerType().build()).acceptSingle().build()).build())
                    .build())
            .operation(operation("view").http(HttpMethod.GET, "/views/{name}")
                    .param(positional(0, stringType().build()).name("name").required(true).build())
                    .result(result(stringType().build()).build()).build())
            .build();

    /** Records what gets through. */
    static class Recorder implements IExecutor {
        final ApiDefinition def;
        final List<Map<String, Object>> calls = new ArrayList<>();

        Recorder(ApiDefinition def) { this.def = def; }

        @Override public ApiDefinition definition() { return def; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            return new ExecutionOutcome.Success(op.name().equals("readTree") ? Map.of("name", "x") : "ok");
        }
    }

    static String firstError(RoundFourFeedbackTest.Run run) {
        return run.err().lines().findFirst().orElseThrow();
    }

    // ── 1. A list option takes one value per occurrence ───────────────────────

    @Nested
    class ListArity {
        @Test void aMistypedOptionAfterAListIsReportedAsItself() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "issues", "-r", "D", "--status", "open", "--limt", "1");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(firstError(run)).isEqualTo("Error [BAD_ARGUMENT]: --limt: is not a parameter of issues; did you mean "
                    + "--limit? the options are --repo, --status, --prio, --limit, --format, --json");   // round 15: and the runner's
        }

        @Test void anUnknownOptionAfterASplitList() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "issues", "-r", "D", "--prio", "Z", "--bogus");
            assertThat(run.err()).contains("--prio: must be one of A, B, C; got \"Z\"");
            assertThat(run.err()).contains("--bogus: is not a parameter of issues");
            assertThat(run.err()).doesNotContain("\"--bogus\"");
        }

        @Test void aStrayWordIsASurplusArgument() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "issues", "-r", "D", "--prio", "A", "stray");
            assertThat(firstError(run)).isEqualTo("Error [BAD_ARGUMENT]: \"stray\": is not expected; issues takes no positional arguments");
        }

        @Test void anOptionWhereTheValueShouldBe() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "issues", "-r", "D", "--status", "--limt", "1");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("--status: needs a value");
            assertThat(run.err()).contains("--limt: is not a parameter of issues; did you mean --limit?");
            // -r was given before picocli stopped; an option after it is not taken for missing either
            assertThat(run.err()).doesNotContain("is required");
            RoundFourFeedbackTest.Run later = cli(new Recorder(DEF), "issues", "--status", "--limt", "1", "-r", "D");
            assertThat(later.err()).doesNotContain("is required");
        }

        @Test void repeatAndSplitGiveSeveral() {
            Recorder r = new Recorder(DEF);
            assertThat(cli(r, "issues", "-r", "D", "--status", "open", "--status", "done", "--prio", "A,B").exit()).isEqualTo(0);
            assertThat(r.calls.get(0)).containsEntry("status", List.of("open", "done"));
            assertThat(r.calls.get(0)).containsEntry("prio", List.of("A", "B"));
        }

        @Test void negativeNumbersAndDashStayValues() {
            ApiDefinition def = api("t", "1").operation(operation("move")
                    .param(single("offset", integerType().build()).build())
                    .param(list("files", stringType().build()).build()).build()).build();
            Recorder r = new Recorder(def);
            assertThat(cli(r, "move", "--offset", "-5", "--files", "-").exit()).isEqualTo(0);
            assertThat(r.calls.get(0)).containsEntry("offset", "-5");
            assertThat(r.calls.get(0)).containsEntry("files", List.of("-"));
        }

        @Test void helpSaysHowToGiveSeveral() {
            String help = flat(cli(new Recorder(DEF), "issues", "--help").out());
            assertThat(help).contains("--status=<open|done>");
            assertThat(help).doesNotContain("--status=<open|done>...");
            assertThat(help).contains("--status=<open|done> Several: repeat the option.");
        }
    }

    // ── 9. A surplus argument suggests the missing option ─────────────────────

    @Nested
    class SurplusSuggestsMissing {
        @Test void didYouMeanTheOption() {
            // round 16: a word right after a free-text value may be the rest of it, so the line is no longer told;
            // the word on its own still is. Round 17: the note names no option. Round 22: the note is gone, and the
            // word gets no hint at all
            RoundFourFeedbackTest.Run after = cli(new Recorder(DEF), "issue", "-r", "D", "nosuch");
            assertThat(after.err()).contains("\"nosuch\": is not expected; issue takes no positional arguments\n");
            assertThat(after.err()).contains("--id: is required");
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "issue", "nosuch", "-r", "D");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("\"nosuch\": is not expected; issue takes no positional arguments; did you mean --id nosuch?");
            // round 8: counted once, the suggestion says what is missing (was: --id: is required besides)
            assertThat(run.err()).doesNotContain("--id: is required");
        }

        @Test void quotedWhereTheShellNeedsIt() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "issue", "no such", "-r", "D");
            assertThat(run.err()).contains("did you mean --id 'no such'?");
        }

        @Test void notWhereSeveralAreMissing() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "issue", "nosuch");
            assertThat(run.err()).doesNotContain("did you mean");
        }
    }

    // ── 2. Query parameters on the POST route ─────────────────────────────────

    static List<String> details(HttpResponse<String> r) throws Exception {
        List<String> messages = new ArrayList<>();
        JSON.readTree(r.body()).path("details").forEach(d -> messages.add(d.path("parameter").asText() + ": "
                + d.path("message").asText()));
        return messages;
    }

    @Nested
    class QueryAdvice {
        @Test void formatPointsToTheAcceptHeader() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                // round 8: a result of one format says so, and that another is not available (was: the Accept header)
                for (String query : List.of("format=json", "format=text", "output_format=yaml")) {
                    HttpResponse<String> r = send(server, "POST", "/api/operations/readTree?" + query, "{\"path\":\"/x\"}");
                    assertThat(r.statusCode()).isEqualTo(400);
                    String name = query.substring(0, query.indexOf('='));
                    String value = query.substring(query.indexOf('=') + 1);
                    assertThat(details(r)).containsExactly(name + ": is a query parameter, which POST /api/operations/readTree"
                            + " does not read; " + (value.equals("json") ? "" : "\"" + value + "\" is not available: ")
                            + "the result has one format, json (application/json)"
                            + (value.equals("json") ? ", so there is nothing to choose" : ""));
                }
                // an operation without a result has nothing to format
                assertThat(details(send(server, "POST", "/api/operations/issue?format=json", "{\"repo\":\"D\",\"id\":\"1\"}")))
                        .containsExactly("format: is a query parameter, which POST /api/operations/issue does not read; "
                                + "issue has no result to format");
            } finally {
                server.stop();
            }
        }

        @Test void anUndeclaredNameIsAnUnknownParameter() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                assertThat(details(send(server, "POST", "/api/operations/readTree?x=1", "{\"path\":\"/x\"}")))
                        .containsExactly("x: is not a parameter of readTree; the parameters are path, depth");
                // listed once, with the body's unknown argument first; path is given, so pth is not told it
                // (round-24 feedback: never a parameter already given)
                assertThat(details(send(server, "POST", "/api/operations/readTree?x=1", "{\"path\":\"/x\",\"pth\":1}")))
                        .containsExactly("pth: is not a parameter of readTree; the parameters are path, depth",
                                "x: is not a parameter of readTree").inOrder();
            } finally {
                server.stop();
            }
        }

        @Test void aParameterSentInTheQueryIsOneViolation() throws Exception {
            Recorder r = new Recorder(DEF);
            UniApiRestServer server = new UniApiRestServer(r).start(LOOPBACK, 0);
            try {
                assertThat(details(send(server, "POST", "/api/operations/readTree?path=/x", "{}")))
                        .containsExactly("path: was sent as a query parameter; send it in the JSON body");
                assertThat(details(send(server, "POST", "/api/operations/readTree?path=/x", "{\"path\":\"/y\"}")))
                        .containsExactly("path: is a query parameter, which POST /api/operations/readTree does not read; "
                                + "send it in the JSON body");
                assertThat(r.calls).isEmpty();
            } finally {
                server.stop();
            }
        }
    }

    // ── 3. MCP on the REST server's port ──────────────────────────────────────

    static HttpResponse<String> mcpPost(int port, String path, String body, String... headers) throws Exception {
        java.net.http.HttpRequest.Builder b = java.net.http.HttpRequest.newBuilder(
                        java.net.URI.create("http://" + LOOPBACK + ":" + port + path))
                .header("Content-Type", "application/json")
                .POST(java.net.http.HttpRequest.BodyPublishers.ofString(body))
                .header("Content-Type", "application/json").header("Accept", "application/json");
        if (headers.length > 0) b.headers(headers);
        return RoundFourFeedbackTest.HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    static HttpResponse<String> request(int port, String method, String path, String... headers) throws Exception {
        java.net.http.HttpRequest.Builder b = java.net.http.HttpRequest.newBuilder(
                        java.net.URI.create("http://" + LOOPBACK + ":" + port + path))
                .method(method, java.net.http.HttpRequest.BodyPublishers.noBody());
        if (headers.length > 0) b.headers(headers);
        return RoundFourFeedbackTest.HTTP.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    /** What the standalone server does at {@code /mcp}, checked on a mounted one at {@code path}. */
    static void speaksMcp(int port, String path) throws Exception {
        HttpResponse<String> init = mcpPost(port, path, "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\","
                + "\"params\":{\"protocolVersion\":\"2025-06-18\"}}");
        assertThat(init.statusCode()).isEqualTo(200);
        assertThat(JSON.readTree(init.body()).path("result").path("protocolVersion").asText()).isEqualTo("2025-06-18");
        String session = init.headers().firstValue("Mcp-Session-Id").orElseThrow();
        // a notification is accepted without an answer
        assertThat(mcpPost(port, path, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}",
                "Mcp-Session-Id", session).statusCode()).isEqualTo(202);
        // the session's version holds: 2025-06-18 has outputSchema
        JsonNode tools = JSON.readTree(mcpPost(port, path, "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}",
                "Mcp-Session-Id", session).body());
        boolean outputSchema = false;
        for (JsonNode t : tools.path("result").path("tools"))
            if (t.path("name").asText().equals("readTree")) outputSchema = t.has("outputSchema");
        assertThat(outputSchema).isTrue();
        // an unsupported version header is 400
        assertThat(mcpPost(port, path, "{\"jsonrpc\":\"2.0\",\"id\":3,\"method\":\"ping\"}",
                "MCP-Protocol-Version", "1999-01-01").statusCode()).isEqualTo(400);
        // GET is 405: JSON for a client, HTML for a browser
        HttpResponse<String> get = request(port, "GET", path, "Accept", "application/json");
        assertThat(get.statusCode()).isEqualTo(405);
        assertThat(get.headers().firstValue("Allow").orElse("")).isEqualTo("POST, DELETE");
        assertThat(JSON.readTree(get.body()).path("error").path("code").asInt()).isEqualTo(-32000);
        HttpResponse<String> browser = request(port, "GET", path, "Accept", "text/html,application/xhtml+xml,*/*;q=0.8");
        assertThat(browser.statusCode()).isEqualTo(405);
        assertThat(browser.headers().firstValue("Content-Type").orElse("")).startsWith("text/html");
        assertThat(browser.body()).contains("405 Method Not Allowed");
        assertThat(request(port, "DELETE", path, "Mcp-Session-Id", session).statusCode()).isEqualTo(200);
    }

    @Nested
    class McpMounted {
        @Test void onTheRestServer() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).mcp("/mcp").start(LOOPBACK, 0);
            try {
                speaksMcp(server.port(), "/mcp");
                // REST still answers on the same port
                assertThat(send(server, "POST", "/api/operations/readTree", "{\"path\":\"/x\"}").statusCode()).isEqualTo(200);
                // a wrong method on the MCP path is uni-api's: JSON, with Allow
                HttpResponse<String> put = request(server.port(), "PUT", "/mcp");
                assertThat(put.statusCode()).isEqualTo(405);
                assertThat(JSON.readTree(put.body()).path("code").asText()).isEqualTo("METHOD_NOT_ALLOWED");
            } finally {
                server.stop();
            }
        }

        @Test void onAJavalinOfOnesOwn() throws Exception {
            McpStreamableServer mcp = new McpStreamableServer(new Recorder(DEF));
            io.javalin.Javalin app = io.javalin.Javalin.create(config -> mcp.routes(config, "/rpc/mcp")).start(LOOPBACK, 0);
            try {
                speaksMcp(app.port(), "/rpc/mcp");
            } finally {
                app.stop();
            }
        }

        @Test void notOnUniApisOwnPaths() {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF));
            for (String path : List.of("/openapi.json", "/api/operations", "/api/operations/x", "mcp"))
                org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> server.mcp(path));
        }
    }

    // ── 4. Formats that exist ─────────────────────────────────────────────────

    @Nested
    class Formats4 {
        @Test void noTextViewForAResultTheOperationWrites() {
            String help = flat(cli(new Recorder(DEF), "report", "--help").out());
            assertThat(help).doesNotContain("--format");
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "report", "--format", "text");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(firstError(run)).isEqualTo("Error [BAD_ARGUMENT]: --format: is not a parameter of report (the result "
                    + "has one format, markdown, so there is no --format option); the only option is --month");
            // spec-cli: every command takes --json; one without a result writes what it returned, else {}
            RoundFourFeedbackTest.Run json = cli(new Recorder(DEF), "issue", "-r", "D", "--id", "1", "--json");
            assertThat(json.err()).isEmpty();
            assertThat(json.out()).isEqualTo("\"ok\"\n");
        }

        @Test void aRenderedResultKeepsItsTextView() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "readTree", "--path", "/x", "--format", "text");
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).isEqualTo("name\tx\n");
        }

        @Test void mcpTakesTheOneFormatWithoutAWord() throws Exception {
            Recorder r = new Recorder(DEF);
            assertThat(callText(r, "readTree", "{\"path\":\"/x\",\"format\":\"json\"}")).contains("\"name\"");
            assertThat(callText(r, "readTree", "{\"path\":\"/x\",\"format\":\"application/json\"}")).contains("\"name\"");
            assertThat(r.calls).containsExactly(Map.of("path", "/x"), Map.of("path", "/x"));
            // REST's words since round 33, the value quoted
            assertThat(callText(r, "readTree", "{\"path\":\"/x\",\"format\":\"text\"}")).isEqualTo("Error [BAD_ARGUMENT]: "
                    + "format: is not a parameter of readTree (\"text\" is not available: the result has one format, json "
                    + "(application/json)); the parameters are path, depth");
            assertThat(callText(r, "issue", "{\"repo\":\"D\",\"id\":\"1\",\"format\":\"json\"}")).contains(
                    "format: is not a parameter of issue (issue has no result to format)");
        }
    }

    // ── 5. Loopback by default ────────────────────────────────────────────────

    /** An IPv4 address of this machine that is not the loopback, if it has one that is up. */
    static java.net.InetAddress otherAddress() throws Exception {
        for (java.net.NetworkInterface ni : java.util.Collections.list(java.net.NetworkInterface.getNetworkInterfaces())) {
            if (!ni.isUp() || ni.isLoopback()) continue;
            for (java.net.InetAddress a : java.util.Collections.list(ni.getInetAddresses()))
                if (a instanceof java.net.Inet4Address && !a.isLoopbackAddress() && !a.isLinkLocalAddress()) return a;
        }
        return null;
    }

    static boolean reachable(java.net.InetAddress address, int port) {
        try (java.net.Socket socket = new java.net.Socket()) {
            socket.connect(new java.net.InetSocketAddress(address, port), 1000);
            return true;
        } catch (java.io.IOException e) {
            return false;
        }
    }

    @Nested
    class Loopback {
        @Test void theDefaultHost() {
            assertThat(com.calpano.uniapi.adapter.Hosts.orLoopback(null)).isEqualTo("127.0.0.1");
            assertThat(com.calpano.uniapi.adapter.Hosts.orLoopback("10.0.0.1")).isEqualTo("10.0.0.1");
            assertThat(com.calpano.uniapi.adapter.Hosts.isAllInterfaces("0.0.0.0")).isTrue();
            assertThat(com.calpano.uniapi.adapter.Hosts.isAllInterfaces("::")).isTrue();
            assertThat(com.calpano.uniapi.adapter.Hosts.isAllInterfaces("127.0.0.1")).isFalse();
        }

        @Test void everyServerBindsTheLoopbackOnly() throws Exception {
            java.net.InetAddress other = otherAddress();
            org.junit.jupiter.api.Assumptions.assumeTrue(other != null, "no network interface besides the loopback");
            UniApiRestServer rest = new UniApiRestServer(new Recorder(DEF)).start(0);
            McpStreamableServer mcp = new McpStreamableServer(new Recorder(DEF)).start(0);
            com.calpano.uniapi.adapter.mcp.McpSseServer sse = new com.calpano.uniapi.adapter.mcp.McpSseServer(new Recorder(DEF)).start(0);
            try {
                for (int port : List.of(rest.port(), mcp.port(), sse.port())) {
                    assertThat(reachable(java.net.InetAddress.getByName("127.0.0.1"), port)).isTrue();
                    assertThat(reachable(other, port)).isFalse();
                }
            } finally {
                rest.stop();
                mcp.stop();
                sse.stop();
            }
            // asked for, every interface
            UniApiRestServer all = new UniApiRestServer(new Recorder(DEF)).start(com.calpano.uniapi.adapter.Hosts.ALL_INTERFACES, 0);
            try {
                assertThat(reachable(other, all.port())).isTrue();
            } finally {
                all.stop();
            }
        }
    }

    // ── 6. Violations in the order of the JSON object ─────────────────────────

    @Nested
    class ArgumentOrder {
        @Test void mcpFollowsTheKeys() throws Exception {
            String text = callText(new Recorder(DEF), "send_message", "{\"priority\":0,\"bogus\":1,\"message\":\"hi\"}");
            // round 9 suggested the one missing parameter for the unknown one; round 23 removed that: the missing
            // one is reported, last
            assertThat(text.lines().skip(1).map(String::strip).toList()).containsExactly(
                    "priority: must be at least 1, got 0",
                    "bogus: is not a parameter of send_message; the parameters are to, message, priority",
                    "to: is required")
                    .inOrder();
        }

        @Test void restFollowsTheBody() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                assertThat(details(send(server, "POST", "/api/operations/send_message", "{\"priority\":0,\"bogus\":1}")))
                        .containsExactly("priority: must be at least 1, got 0",
                                "bogus: is not a parameter of send_message; the parameters are to, message, priority",
                                "to: is required", "message: is required").inOrder();
            } finally {
                server.stop();
            }
        }

        @Test void theRule() {
            List<Violation> sorted = ArgumentValidator.inArgumentOrder(List.of(
                    new Violation("to", "to", "required", "is required"),
                    new Violation("b", "b.x", "required", "is required"),
                    new Violation("q", "q", "unknown", "is a query parameter"),
                    new Violation("a", "a", "minimum", "must be at least 1")), List.of("a", "b"));
            assertThat(sorted.stream().map(Violation::parameter).toList()).containsExactly("a", "b", "q", "to").inOrder();
        }
    }

    // ── 7. A single value of the wrong type for acceptSingle ──────────────────

    @Nested
    class AcceptSingleMessage {
        @Test void bothFormsAreNamed() throws Exception {
            assertThat(callText(new Recorder(DEF), "tag", "{\"labels\":{\"a\":1}}")).contains(
                    "labels: must be a JSON array of strings, or a string, got an object");
            assertThat(callText(new Recorder(DEF), "tag", "{\"ids\":\"x\"}")).contains(
                    "ids: must be a JSON array of integers, or an integer, got the string \"x\"");
            // the right forms still pass, and the oracle agrees on what is rejected
            assertThat(callText(new Recorder(DEF), "tag", "{\"labels\":\"a\",\"ids\":[1]}")).isEqualTo("ok");
            Map<String, Object> schema = new com.calpano.uniapi.io.JsonSchemas("#/$defs/").param(op(DEF, "tag").params().get(0));
            assertThat(Oracle.valid(schema, Map.of("a", 1))).isFalse();
            assertThat(Oracle.valid(schema, "a")).isTrue();
            assertThat(Oracle.valid(schema, List.of("a"))).isTrue();
        }
    }

    // ── 8. Cosmetics ──────────────────────────────────────────────────────────

    @Nested
    class Cosmetics {
        @Test void anEncodedSlashStaysEncoded() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                HttpResponse<String> r = send(server, "GET", "/no%20such%2Fpath", null, "Accept", "application/json");
                assertThat(r.statusCode()).isEqualTo(404);
                assertThat(JSON.readTree(r.body()).path("message").asText()).isEqualTo("No route at GET /no such%2Fpath");
            } finally {
                server.stop();
            }
        }

        @Test void exitCodesInOneOrder() {
            ApiDefinition def = api("t", "1")
                    .error(error("NOT_FOUND", "No such thing").httpStatus(404).exitCode(4).build())
                    .operation(operation("a").error(error("CONFLICT", "Taken").httpStatus(409).exitCode(4).build()).build())
                    .operation(operation("b").error(error("BUSY", "Busy").httpStatus(503).exitCode(4).build()).build())
                    .build();
            String root = cli(new Recorder(def), "--help").out();
            String a = cli(new Recorder(def), "a", "--help").out();
            assertThat(root).containsMatch("(?m)^\\s*4\\s+BUSY, CONFLICT, NOT_FOUND$");
            assertThat(a).containsMatch("(?m)^\\s*4\\s+CONFLICT, NOT_FOUND$");
            assertThat(root).containsMatch("(?m)^\\s*2\\s+BAD_ARGUMENT, UNKNOWN_OPERATION$");
        }

        @Test void longEnumsShowTheValuesWithoutThePrefix() {
            assertThat(Enums.summaryOrder(RoundSixFeedbackTest.COLOUR).subList(0, 3)).containsExactly("none", "auto", "@red").inOrder();
            // a short list, or one without a prefix, keeps the declaration's order
            StringType shortOne = stringType().enumValues("@red", "none").optionalPrefix("@").build();
            assertThat(Enums.summaryOrder(shortOne)).containsExactly("@red", "none").inOrder();
        }
    }
}
