package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.StdStreams;
import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.mcp.McpStdioServer;
import com.calpano.uniapi.adapter.mcp.McpStreamableServer;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.executor.Rendered;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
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
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-33 feedback, decided 2026-12-12: CLI text results in a charset that cannot hold them lost characters with exit
 * 0, and a {@code Rendered} document was decoded and encoded again; dash hints under {@code LC_ALL=C}, for an option
 * whose short and long names are one letter, and in {@code usageError}; {@code format} arguments on REST and MCP;
 * JSON-RPC responses a client sends; the enum refusal of a JSON boolean; a comma list sent as an array.
 */
class RoundThirtyThreeFeedbackTest {

    static final String ZURICH = "T/Zürich ✓ 🎉.txt";

    static final ApiDefinition API = api("adir", "1")
            .operation(operation("renderHtml")
                    .param(single("path", stringType().build()).shortAlias("p").build())
                    .result(result(stringType().build()).build())
                    .build())
            .operation(operation("page")
                    .param(single("path", stringType().build()).shortAlias("p").build())
                    .result(result(stringType().build()).format(Formats.produced("text/html", "html")).build())
                    .build())
            .operation(operation("remote")
                    .param(single("path", stringType().build()).shortAlias("p").build())
                    .result(result(stringType().build()).build())
                    .build())
            .operation(operation("visits")
                    .param(single("path", stringType().build()).shortAlias("p").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("search")
                    .param(single("q", stringType().build()).shortAlias("q").build())
                    .param(single("pinned", stringType().enumValues("yes", "no").build()).build())
                    .param(single("ids", stringType().pattern("^[a-z0-9.]+(,[a-z0-9.]+)*$",
                            "ids separated by commas, such as r,r.0").build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static final class Exec implements IExecutor {
        final List<Map<String, Object>> calls = new java.util.ArrayList<>();
        @Override public ApiDefinition definition() { return API; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            String path = String.valueOf(args.get("path"));
            String html = "<meta charset=\"utf-8\"><title>" + path + "</title>";
            return new ExecutionOutcome.Success(switch (op.name()) {
                case "renderHtml", "page" -> html;
                case "remote" -> new Rendered("text/html", html.getBytes(StandardCharsets.UTF_8));
                case "visits" -> Map.of("name", "x", "visits", List.of(Map.of("item", path)));
                default -> Map.of("ok", true);
            });
        }
    }

    record Out(int exit, String out, byte[] bytes, String err) {}

    static Out runWith(Charset charset, boolean terminal, String... args) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(), errBytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, charset);
        PrintStream err = new PrintStream(errBytes, true, charset);
        int exit = UniApiCliRunner.forSystem(new Exec(), new StdStreams(new ByteArrayInputStream(new byte[0]), out,
                err, terminal)).run(args);
        return new Out(exit, bytes.toString(charset), bytes.toByteArray(), errBytes.toString(charset));
    }

    // ── 1a. A document goes as its bytes ────────────────────────────────────

    @Test void renderedDocumentIsWrittenAsItsBytes() {
        Out run = runWith(StandardCharsets.US_ASCII, false, "remote", "-p", ZURICH);
        assertThat(run.exit()).isEqualTo(0);
        assertThat(new String(run.bytes(), StandardCharsets.UTF_8))
                .isEqualTo("<meta charset=\"utf-8\"><title>" + ZURICH + "</title>\n");
        assertThat(run.err()).isEmpty();
    }

    @Test void aFormatTheOperationProducesIsWrittenAsItsBytes() {
        Out run = runWith(StandardCharsets.US_ASCII, false, "page", "-p", ZURICH);
        assertThat(run.exit()).isEqualTo(0);
        assertThat(new String(run.bytes(), StandardCharsets.UTF_8)).contains("<title>" + ZURICH + "</title>");
    }

    @Test void aRunnerOnAStringWriterWritesTheTextAsBefore() {
        Run run = cli(new Exec(), "remote", "-p", ZURICH);
        assertThat(run.exit()).isEqualTo(0);
        assertThat(run.out()).isEqualTo("<meta charset=\"utf-8\"><title>" + ZURICH + "</title>\n");
    }

    // ── 1b. Text the output charset cannot hold ─────────────────────────────

    @Test void textToAFileIsRefusedWhereTheCharsetCannotHoldIt() {
        Out run = runWith(StandardCharsets.US_ASCII, false, "renderHtml", "-p", ZURICH);
        assertThat(run.exit()).isEqualTo(1);
        assertThat(run.out()).isEmpty();
        // stderr is US-ASCII too: the character is named (round 34; it was its escape, then its code point)
        assertThat(run.err()).isEqualTo("Error [RESULT_FORMAT]: the result cannot be written: standard output is "
                + "US-ASCII (LANG, LC_ALL), which cannot hold U+00FC LATIN SMALL LETTER U WITH DIAERESIS and 2 other "
                + "characters of it; the operation ran. To write it, use a UTF-8 locale (LC_ALL=C.UTF-8), or --json\n");
        // --json writes it whole
        Out json = runWith(StandardCharsets.US_ASCII, false, "renderHtml", "-p", ZURICH, "--json");
        assertThat(json.exit()).isEqualTo(0);
        assertThat(json.out()).contains("Z\\u00fcrich");
    }

    @Test void textOnATerminalIsWrittenWithAWarning() {
        Out run = runWith(StandardCharsets.US_ASCII, true, "renderHtml", "-p", ZURICH);
        assertThat(run.exit()).isEqualTo(0);
        assertThat(run.out()).contains("<title>T/Z?rich ? ?.txt</title>");
        assertThat(run.err()).isEqualTo("Warning: standard output is US-ASCII (LANG, LC_ALL), which cannot hold "
                + "U+00FC LATIN SMALL LETTER U WITH DIAERESIS and 2 other characters of it; shown as ?. To see it whole, "
                + "use a UTF-8 locale (LC_ALL=C.UTF-8), or --json.\n");
    }

    @Test void whatTheCharsetHoldsAndUtf8AreUnchanged() {
        Out latin = runWith(StandardCharsets.ISO_8859_1, false, "renderHtml", "-p", "T/Zürich.txt");
        assertThat(latin.exit()).isEqualTo(0);
        assertThat(latin.out()).contains("Zürich");
        Out utf8 = runWith(StandardCharsets.UTF_8, false, "renderHtml", "-p", ZURICH);
        assertThat(utf8.exit()).isEqualTo(0);
        assertThat(utf8.out()).contains(ZURICH);
        assertThat(utf8.err()).isEmpty();
    }

    // ── 2. stderr that cannot hold a dash ───────────────────────────────────

    @Test void dashHintUnderUsAscii() {
        Out run = runWith(StandardCharsets.US_ASCII, false, "renderHtml", "\u2013-path", "x");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("\"\\u2013-path\": did you mean --path? (U+2013 EN DASH, not a hyphen)");
        assertThat(run.err()).doesNotContain("?-path");
        // UTF-8 as before
        Out utf8 = runWith(StandardCharsets.UTF_8, false, "renderHtml", "\u2013-path", "x");
        assertThat(utf8.err()).contains("\"\u2013-path\": did you mean --path? (\u2013 is an en dash, not a hyphen)");
    }

    // ── 3. JSON cells in a fields view ──────────────────────────────────────

    @Test void jsonCellsAreEscapedForTheCharset() {
        Out run = runWith(StandardCharsets.US_ASCII, true, "visits", "-p", "Zürich");
        assertThat(run.exit()).isEqualTo(0);
        assertThat(run.out()).contains("[{\"item\":\"Z\\u00fcrich\"}]");
        assertThat(run.err()).isEmpty();
        // nothing else could not be held: written to a file as well
        assertThat(runWith(StandardCharsets.US_ASCII, false, "visits", "-p", "Zürich").exit()).isEqualTo(0);
        // UTF-8 unchanged
        assertThat(runWith(StandardCharsets.UTF_8, true, "visits", "-p", "Zürich").out())
                .contains("[{\"item\":\"Zürich\"}]");
    }

    // ── 4.–6. format on REST and MCP ────────────────────────────────────────

    @Test void restFormatWithParametersOrNull() throws Exception {
        Exec exec = new Exec();
        UniApiRestServer server = new UniApiRestServer(exec).start(LOOPBACK, 0);
        try {
            for (String format : List.of("\"application/json; charset=utf-8\"", "\" json \"", "null")) {
                HttpResponse<String> ok = send(server, "POST", "/api/operations/visits",
                        "{\"path\":\"x\",\"format\":" + format + "}");
                assertThat(ok.statusCode()).isEqualTo(200);
            }
            assertThat(exec.calls.get(0)).doesNotContainKey("format");
            HttpResponse<String> text = send(server, "POST", "/api/operations/visits", "{\"format\":\"text\"}");
            assertThat(JSON.readTree(text.body()).path("message").asText()).contains("format: is not a parameter of "
                    + "visits (\"text\" is not available: the result has one format, json (application/json))");
        } finally {
            server.stop();
        }
    }

    @Test void mcpFormatWithParametersOrNullAndRestsWords() throws Exception {
        Exec exec = new Exec();
        assertThat(callText(exec, "visits", "{\"path\":\"x\",\"format\":\"application/json; charset=utf-8\"}"))
                .contains("\"name\"");
        assertThat(callText(exec, "visits", "{\"path\":\"x\",\"format\":null}")).contains("\"name\"");
        assertThat(exec.calls).hasSize(2);
        assertThat(exec.calls.get(1)).doesNotContainKey("format");
        assertThat(callText(exec, "visits", "{\"path\":\"x\",\"format\":\"text\"}")).isEqualTo("Error [BAD_ARGUMENT]: "
                + "format: is not a parameter of visits (\"text\" is not available: the result has one format, json "
                + "(application/json)); the only parameter is path");
    }

    // ── 8. -q and --q ───────────────────────────────────────────────────────

    @Test void oneLetterOptionWithShortAndLongNamesGetsADashHint() {
        Run run = cli(new Exec(), "search", "\u2013q", "x");
        assertThat(run.err()).contains("\"\u2013q\": did you mean -q? (\u2013 is an en dash, not a hyphen)");
        run = cli(new Exec(), "search", "\u2013-q", "x");
        assertThat(run.err()).contains("\"\u2013-q\": did you mean --q? (\u2013 is an en dash, not a hyphen)");
    }

    // ── 9. usageError ───────────────────────────────────────────────────────

    @Test void usageErrorAppliesTheDashRules() {
        List<String> known = List.of("--port", "--write");
        StringWriter out = new StringWriter(), err = new StringWriter();
        UniApiCliRunner[] r = {null};
        r[0] = new UniApiCliRunner(new Exec(), new PrintWriter(out), new PrintWriter(err))
                .extraCommand("serve", "Serves", (args, o, e) -> r[0].usageError("serve", args.get(0), known,
                        List.of("--write")));
        assertThat(r[0].run("serve", "\u2013-write")).isEqualTo(2);
        assertThat(err.toString()).startsWith("Error [BAD_ARGUMENT]: \"\u2013-write\": did you mean --write? (\u2013 is "
                + "an en dash, not a hyphen)\n");
        StringWriter err2 = new StringWriter();
        r[0] = new UniApiCliRunner(new Exec(), new PrintWriter(new StringWriter()), new PrintWriter(err2))
                .extraCommand("serve", "Serves", (args, o, e) -> r[0].usageError("serve", args.get(0), known));
        r[0].run("serve", "\u2014port");
        assertThat(err2.toString()).startsWith("Error [BAD_ARGUMENT]: \"\u2014port\": did you mean --port? (\u2014 is an "
                + "em dash, not a hyphen)\n");
    }

    // ── 10. JSON-RPC responses from the client ──────────────────────────────

    @Test void responsesAreNotAnswered() throws Exception {
        McpHandler h = new McpHandler(new Exec());
        assertThat(h.handle("{\"jsonrpc\":\"2.0\",\"id\":11,\"result\":{}}")).isNull();
        assertThat(h.handle("{\"jsonrpc\":\"2.0\",\"id\":12,\"error\":{\"code\":-1,\"message\":\"no\"}}")).isNull();
        // in a batch, no entry
        JsonNode batch = JSON.readTree(h.handle("[{\"jsonrpc\":\"2.0\",\"id\":11,\"result\":{}},"
                + "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"ping\"}]"));
        assertThat(batch.size()).isEqualTo(1);
        assertThat(batch.get(0).path("id").asInt()).isEqualTo(1);
        // stdio: nothing written
        ByteArrayOutputStream stdout = new ByteArrayOutputStream();
        new McpStdioServer(new Exec()).serve(new ByteArrayInputStream("{\"jsonrpc\":\"2.0\",\"id\":11,\"result\":{}}\n"
                .getBytes(StandardCharsets.UTF_8)), stdout);
        assertThat(stdout.size()).isEqualTo(0);
        // Streamable HTTP: 202 without a body
        McpStreamableServer server = new McpStreamableServer(new Exec()).start(LOOPBACK, 0);
        try {
            HttpResponse<String> answer = RoundSevenFeedbackTest.mcpPost(server.port(), McpStreamableServer.PATH,
                    "{\"jsonrpc\":\"2.0\",\"id\":11,\"result\":{}}");
            assertThat(answer.statusCode()).isEqualTo(202);
            assertThat(answer.body()).isEmpty();
        } finally {
            server.stop();
        }
        // a message with neither method nor result is still invalid
        assertThat(JSON.readTree(h.handle("{\"jsonrpc\":\"2.0\",\"id\":13}")).path("error").path("code").asInt())
                .isEqualTo(-32600);
    }

    // ── 11. Enum refusal of a JSON boolean or number ────────────────────────

    @Test void enumRefusalNamesTheJsonType() throws Exception {
        assertThat(callText(new Exec(), "search", "{\"pinned\":true}"))
                .contains("pinned: must be one of yes, no; got the boolean true");
        assertThat(callText(new Exec(), "search", "{\"pinned\":1}"))
                .contains("pinned: must be one of yes, no; got the number 1");
        // the CLI's text is text
        assertThat(cli(new Exec(), "search", "--pinned", "true").err()).contains("got \"true\"");
    }

    // ── 12. A comma list sent as an array ───────────────────────────────────

    @Test void commaListSentAsAnArray() throws Exception {
        assertThat(callText(new Exec(), "search", "{\"ids\":[\"g\",\"j\"]}")).contains("ids: must be a JSON string, got "
                + "an array (ids separated by commas, such as r,r.0: send \"g,j\")");
        // not where the joined value would not pass, or an item holds the separator, or is no string
        assertThat(callText(new Exec(), "search", "{\"ids\":[\"G\",\"j\"]}")).doesNotContain("send");
        assertThat(callText(new Exec(), "search", "{\"ids\":[\"g,h\",\"j\"]}")).doesNotContain("send");
        assertThat(callText(new Exec(), "search", "{\"ids\":[\"g\",true]}")).doesNotContain("send");
        // a number is joined as JSON writes it since round 34
        assertThat(callText(new Exec(), "search", "{\"ids\":[\"g\",1]}")).contains("send \"g,1\"");
        // no pattern description: no hint
        assertThat(callText(new Exec(), "search", "{\"q\":[\"g\",\"j\"]}")).doesNotContain("send");
    }
}
