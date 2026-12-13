package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.StdStreams;
import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpRequest;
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
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Recorder;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Run;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.mcp;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.op;
import static com.calpano.uniapi.validation.RoundThirtyFeedbackTest.HTTP;
import static com.calpano.uniapi.validation.RoundTwentySevenFeedbackTest.rest;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-31 feedback, decided 2026-12-12: JSON text on the CLI made half of a surrogate pair only once parsed, after
 * the check; {@code --json} under a C locale wrote {@code ?}; bytes on the command line that are no text became
 * U+FFFD and were written; and some messages showed half a pair as {@code ?}.
 */
class RoundThirtyOneFeedbackTest {

    static final ApiDefinition API = api("users", "1")
            .operation(operation("ping").result(result(stringType().build()).build()).build())
            .operation(operation("put")
                    .param(single("doc", objectType().build()).build())
                    .param(list("docs", objectType().build()).build())
                    .param(single("any", anyType()).shortAlias("j").build())
                    .param(single("value", stringType().build()).shortAlias("v").build())
                    .param(single("prio", stringType().enumValues("open", "done").build()).shortAlias("p").build())
                    .param(single("root", stringType().build()).shortAlias("r").build())
                    .param(flag("force").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** Answers put with its arguments. */
    static final class Echo implements IExecutor {
        final List<Map<String, Object>> calls = new java.util.ArrayList<>();
        @Override public ApiDefinition definition() { return API; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            return new ExecutionOutcome.Success(Map.of("name", String.valueOf(args.get("value"))));
        }
    }

    static String half(String path, int at) {
        return path + ": has half of a surrogate pair (\\ud83d) at character " + at + "; send whole characters";
    }

    // ── 1. JSON text from the CLI that is half a pair once parsed ───────────

    @Test void cliJsonTextWithAHalfEscapeIsRefused() {
        Echo echo = new Echo();
        Run run = cli(echo, "put", "--doc", "{\"firstName\":\"x\\ud83dy\"}");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains(half("--doc.firstName", 2));
        run = cli(echo, "put", "-j", "\"x\\ud83dy\"");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains(half("--any", 2));
        // in a key it is not JSON: Jackson refuses it as it reads (2.23, jackson-core #1683; decided 2026-12-13)
        run = cli(echo, "put", "--doc", "{\"x\\ud83d\":\"y\"}");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("--doc: is not JSON: Broken surrogate pair in field name");
        run = cli(echo, "put", "--docs", "{\"a\":[\"\\ud83d\"]}");
        assertThat(run.err()).contains(half("--docs[0].a[0]", 1));
        assertThat(echo.calls).isEmpty();
        // a whole pair as escapes is whole text
        assertThat(cli(echo, "put", "--doc", "{\"a\":\"\\ud83d\\ude80\"}", "--json").exit()).isEqualTo(0);
        assertThat(echo.calls).hasSize(1);
    }

    @Test void remoteRestExecutorChecksWhatItSends() throws Exception {
        Recorder recorder = new Recorder(API);
        UniApiRestServer server = new UniApiRestServer(recorder).start(LOOPBACK, 0);
        try {
            RemoteRestExecutor remote = new RemoteRestExecutor(API, "http://" + LOOPBACK + ":" + server.port());
            // in a key it is not JSON, sent as the text it is, as any text that is not JSON (decided 2026-12-13)
            for (Map.Entry<String, String> c : Map.of(
                    "{\"firstName\":\"x\\ud83dy\"}", half("doc.firstName", 2),
                    "{\"x\\ud83d\":\"y\"}", "doc: must be a JSON object, got the string \"{\\\"x\\\\ud83d\\\":\\\"y\\\"}\"")
                    .entrySet()) {
                OperationError e = ((ExecutionOutcome.Failure) remote.execute(op(API, "put"),
                        TextArguments.of(Map.of("doc", c.getKey())))).error();
                assertThat(e.code()).isEqualTo("BAD_ARGUMENT");
                assertThat(e.message()).isEqualTo(c.getValue());
            }
            OperationError any = ((ExecutionOutcome.Failure) remote.execute(op(API, "put"),
                    TextArguments.of(Map.of("any", "\"x\\ud83dy\"")))).error();
            assertThat(any.message()).isEqualTo(half("any", 2));
            assertThat(recorder.calls).isEmpty();
            // the same text as a JSON value is a string with a backslash: whole, and sent
            assertThat(remote.execute(op(API, "put"), Map.of("any", "\"x\\ud83dy\"")))
                    .isInstanceOf(ExecutionOutcome.Success.class);
        } finally {
            server.stop();
        }
    }

    // ── 2. JSON output in a charset that cannot encode everything ──────────

    static String runWith(Charset charset, String... args) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, charset);
        PrintStream err = new PrintStream(new ByteArrayOutputStream(), true, charset);
        int exit = UniApiCliRunner.forSystem(new Echo(), new StdStreams(new ByteArrayInputStream(new byte[0]), out,
                err, false)).run(args);
        assertThat(exit).isEqualTo(0);
        return bytes.toString(charset);
    }

    @Test void jsonOutputIsLosslessInUsAscii() throws Exception {
        String json = runWith(StandardCharsets.US_ASCII, "put", "-v", "Größe 🚀", "--json");
        assertThat(json).doesNotContain("?");
        assertThat(json).contains("Gr\\u00f6\\u00dfe \\ud83d\\ude80");
        assertThat(JSON.readTree(json).path("name").asText()).isEqualTo("Größe 🚀");
        // Latin-1 encodes ö and ß itself
        String latin = runWith(StandardCharsets.ISO_8859_1, "put", "-v", "Größe 🚀", "--json");
        assertThat(latin).contains("Größe \\ud83d\\ude80");
        assertThat(JSON.readTree(latin).path("name").asText()).isEqualTo("Größe 🚀");
    }

    @Test void utf8OutputIsUnchanged() {
        assertThat(runWith(StandardCharsets.UTF_8, "put", "-v", "Größe 🚀", "--json")).contains("\"Größe 🚀\"");
        // a text view is left as it is
        assertThat(runWith(StandardCharsets.UTF_8, "put", "-v", "Größe 🚀")).contains("Größe 🚀");
    }

    @Test void aRunnerOnAWriterTakesTheCharsetIfTold() {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        PrintWriter out = new PrintWriter(new java.io.OutputStreamWriter(bytes, StandardCharsets.US_ASCII), true);
        int exit = new UniApiCliRunner(new Echo(), out, new PrintWriter(new StringWriter()))
                .outputCharset(StandardCharsets.US_ASCII).run("put", "-v", "ö", "--json");
        assertThat(exit).isEqualTo(0);
        assertThat(bytes.toString(StandardCharsets.US_ASCII)).contains("\\u00f6");
    }

    // ── 3. U+FFFD on the command line ───────────────────────────────────────

    @Test void replacementCharacterOnTheCommandLineIsRefused() {
        Echo echo = new Echo();
        Run run = cli(echo, "put", "-v", "J\uFFFDrg");
        assertThat(run.exit()).isEqualTo(2);
        // the wording of round 32, which no longer says the bytes were not UTF-8
        assertThat(run.err()).contains("--value: holds U+FFFD (at character 2), which is what the command line "
                + "becomes where its bytes are not ");
        assertThat(run.err()).contains("; check the terminal's encoding (LANG, LC_ALL), or send this value");
        // in a list item, and instead of what the value is told besides
        run = cli(echo, "put", "-p", "op\uFFFDn");
        assertThat(run.err()).contains("--prio: holds U+FFFD");
        assertThat(run.err()).doesNotContain("must be one of");
        assertThat(echo.calls).isEmpty();
    }

    @Test void overJsonTransportsAReplacementCharacterIsText() throws Exception {
        // REST and MCP refuse bodies that are not UTF-8 themselves (round 29); U+FFFD sent as such is a character
        Recorder recorder = new Recorder(API);
        assertThat(RoundFourFeedbackTest.callText(recorder, "put", "{\"value\":\"J\uFFFDrg\"}")).isEqualTo("ok");
        assertThat(recorder.calls).hasSize(1);
    }

    // ── 4. Half a pair is never shown as ? ──────────────────────────────────

    @Test void pathsAndNamesShowTheEscape() throws Exception {
        // in a key half a pair is not JSON (decided 2026-12-13); in a value it is named where it is
        assertThat(rest(API, "put", "{\"no\\ud83dte\":1}", 400)).startsWith("The body is not valid JSON");
        assertThat(rest(API, "put", "{\"doc\":{\"a b\":[1,{\"c\":\"\\ud83d\"}]}}", 400))
                .contains("doc[\"a b\"][1].c: has half of a surrogate pair");
        assertThat(cli(new Echo(), "reviewNote\uD83D").err()).contains("Unknown operation \"reviewNote\\ud83d\"");
        assertThat(cli(new Echo(), "put", "--no\uD83Dte", "x").err()).contains("\"--no\\ud83dte\": is not a parameter");
    }

    @Test void mcpMessagesShowTheEscape() throws Exception {
        McpHandler h = new McpHandler(new Recorder(API));
        mcp(h, "initialize", "{\"protocolVersion\":\"2025-06-18\"}");
        JsonNode method = JSON.readTree(h.handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\\ud83d\",\"params\":{}}"));
        assertThat(method.path("error").path("message").asText()).isEqualTo("Method not found: ping\\ud83d; did you mean ping?");
        JsonNode tool = mcp(h, "tools/call", "{\"name\":\"pu\\ud83dt\",\"arguments\":{}}");
        assertThat(tool.path("result").path("content").get(0).path("text").asText())
                .isEqualTo("Error [UNKNOWN_OPERATION]: Unknown operation \"pu\\ud83dt\"; did you mean put?");
        // an id that cannot be echoed as it came
        JsonNode id = JSON.readTree(h.handle("{\"jsonrpc\":\"2.0\",\"id\":\"a\\ud83d\",\"method\":\"ping\",\"params\":{}}"));
        assertThat(id.path("error").path("code").asInt()).isEqualTo(-32600);
        assertThat(id.path("error").path("message").asText())
                .isEqualTo("Invalid Request: id has half of a surrogate pair (\\ud83d) at character 2; send whole characters");
        assertThat(id.get("id").isNull()).isTrue();
    }

    // ── 5. JsonNode ─────────────────────────────────────────────────────────

    @Test void findWalksAJacksonTree() throws Exception {
        // built, not parsed: since 2.23 Jackson refuses half a pair in a key as it reads
        com.fasterxml.jackson.databind.node.ObjectNode tree = JSON.createObjectNode();
        tree.putArray("a").add("ok").addObject().put("b\uD83D", "x\uDF89");
        tree.put("c", "\uD83D\uDE80");
        List<WholeCharacters.Half> found = WholeCharacters.find(tree, "doc", 10);
        assertThat(found).hasSize(2);
        assertThat(found.get(0).path()).isEqualTo("doc.a[1]");
        assertThat(found.get(0).key()).isEqualTo("b\uD83D");
        assertThat(found.get(1).path()).isEqualTo("doc.a[1][\"b\\ud83d\"]");
        assertThat(found.get(1).unit()).isEqualTo('\uDF89');
        assertThat(WholeCharacters.find(JSON.readTree("{\"c\":\"\\ud83d\\ude80\"}"), "x", 10)).isEmpty();
    }

    // ── 6. HEAD of the spec ─────────────────────────────────────────────────

    @Test void headOfTheSpecHasItsContentType() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new Echo()).start(LOOPBACK, 0);
        try {
            for (String path : List.of("/openapi.json", "/openapi.yaml")) {
                URI uri = URI.create("http://" + LOOPBACK + ":" + server.port() + path);
                HttpResponse<String> get = HTTP.send(HttpRequest.newBuilder(uri).build(), HttpResponse.BodyHandlers.ofString());
                HttpResponse<String> head = HTTP.send(HttpRequest.newBuilder(uri)
                        .method("HEAD", HttpRequest.BodyPublishers.noBody()).build(), HttpResponse.BodyHandlers.ofString());
                assertThat(head.statusCode()).isEqualTo(200);
                assertThat(head.headers().firstValue("Content-Type")).isEqualTo(get.headers().firstValue("Content-Type"));
                assertThat(head.body()).isEmpty();
            }
        } finally {
            server.stop();
        }
    }

    // ── 7. Exit codes of a remote client ────────────────────────────────────

    @Test void remoteClientHelpListsRouteErrors() {
        RemoteRestExecutor remote = new RemoteRestExecutor(API, "http://" + LOOPBACK + ":1");
        String help = cli(remote, "put", "--help").out();
        assertThat(help).containsMatch("1\\s+[A-Z_, ]*NO_ROUTE");
        assertThat(help).containsMatch("2\\s+[A-Z_, ]*METHOD_NOT_ALLOWED");
        assertThat(cli(remote, "--help").out()).contains("NO_ROUTE");
        // a local executor raises neither
        assertThat(cli(new Echo(), "put", "--help").out()).doesNotContain("NO_ROUTE");
    }

    // ── 8. Typographic dashes, and --root: ──────────────────────────────────

    @Test void aTypographicDashIsToldWhereItGivesAnOption() {
        Echo echo = new Echo();
        Run run = cli(echo, "put", "\u2014r", "x");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("\"\u2014r\": did you mean -r? (\u2014 is an em dash, not a hyphen)\n");
        // its value is not reported besides
        assertThat(run.err()).doesNotContain("\"x\"");
        assertThat(cli(echo, "put", "\u2013-root", "x").err())
                .contains("\"\u2013-root\": did you mean --root? (\u2013 is an en dash, not a hyphen)");
        assertThat(cli(echo, "put", "\u2212p", "open").err())
                .contains("\"\u2212p\": did you mean -p? (\u2212 is a minus sign, not a hyphen)");
        assertThat(cli(echo, "put", "\u2014\u2013force").err())
                .contains("did you mean --force? (\u2014 is an em dash and \u2013 is an en dash, not hyphens)");
        // no option of that name: no hint
        assertThat(cli(echo, "put", "\u2014x").err()).contains("\"\u2014x\": is not expected; put takes no positional");
        assertThat(echo.calls).isEmpty();
    }

    @Test void anOptionWithAColonIsQuoted() {
        Run run = cli(new Echo(), "put", "--root:", "x");
        assertThat(run.err()).contains("\"--root:\": is not a parameter of put; did you mean --root?");
        assertThat(run.err()).doesNotContain("::");
    }

    // ── 9. Enum did-you-mean is the same on the CLI ─────────────────────────

    @Test void cliEnumSuggestionMatchesRest() throws Exception {
        assertThat(cli(new Echo(), "put", "--prio=opened").err()).contains("got \"opened\"; did you mean open?");
        assertThat(rest(API, "put", "{\"prio\":\"opened\"}", 400)).contains("got \"opened\"; did you mean open?");
        // a value like none is told none, on either
        assertThat(cli(new Echo(), "put", "--prio=hi").err()).doesNotContain("did you mean");
        assertThat(rest(API, "put", "{\"prio\":\"hi\"}", 400)).doesNotContain("did you mean");
    }
}
