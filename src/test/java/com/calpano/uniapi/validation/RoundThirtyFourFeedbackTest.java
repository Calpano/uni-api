package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.StdStreams;
import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.format.ResultRenderer;
import com.calpano.uniapi.format.TextOutput;
import com.calpano.uniapi.format.TextPresentable;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.TextView;
import com.sun.net.httpserver.HttpServer;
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
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static com.calpano.uniapi.adapter.Hosts.LOOPBACK;
import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Run;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.calpano.uniapi.validation.RoundTwentyNineFeedbackTest.answering;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-34 feedback, decided 2026-12-12: a text view learns the output's charset ({@link TextOutput}); a server's
 * {@code NO_ROUTE} exits as the help lists it; the {@code RESULT_FORMAT} message; {@code --format} by media type; one
 * wording of a {@code format} refusal; the {@code --format} default; {@link UniApiCliRunner#looksLikeOption}; the comma
 * list hint for numbers; {@code id} for {@code ids}.
 */
class RoundThirtyFourFeedbackTest {

    /** A tree as adir draws it: {@code ▼} where the output holds it, {@code v} where not. */
    record Tree(String name) implements TextPresentable {
        @Override public String toText(TextOutput output) {
            return output.pick("▼ ", "v ") + name + "\n";
        }
    }

    /** A tree that draws {@code ▼} whatever the output. */
    record StubbornTree(String name) implements TextPresentable {
        @Override public String toText(ResultRenderer.Audience audience) {
            return "▼ " + name + "\n";
        }
    }

    static final ApiDefinition API = api("adir", "1")
            .error(error("NOT_FOUND", "No such item").httpStatus(404).exitCode(2).build())
            .error(error("LOCKED", "Locked").httpStatus(405).exitCode(3).build())
            .operation(operation("listDir")
                    .param(single("path", stringType().build()).shortAlias("p").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("stubborn")
                    .param(single("path", stringType().build()).shortAlias("p").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("say")
                    .param(single("text", stringType().build()).build())
                    .result(result(stringType().build()).build())
                    .build())
            .operation(operation("echo")
                    .param(single("text", stringType().build()).build())
                    .param(single("json", booleanType().build()).build())
                    .result(result(stringType().build()).build())
                    .build())
            .operation(operation("rows")
                    .result(result(arrayType(objectType().property("a", stringType().build()).build()).build())
                            .textView(TextView.table("", "a")).build())
                    .build())
            .operation(operation("about")
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("layout")
                    .param(single("view", stringType().pattern("^-?\\d+(,-?\\d+){3}$",
                            "four numbers separated by commas, such as 0,0,100,100").build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("users")
                    .param(single("ids", stringType().build()).build())
                    .param(single("team", stringType().build()).shortAlias("t").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static final class Exec implements IExecutor {
        final List<Map<String, Object>> calls = new java.util.ArrayList<>();
        @Override public ApiDefinition definition() { return API; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            String path = String.valueOf(args.get("path"));
            return new ExecutionOutcome.Success(switch (op.name()) {
                case "listDir" -> new Tree(path);
                case "stubborn" -> new StubbornTree(path);
                case "say", "echo" -> String.valueOf(args.get("text"));
                case "rows" -> List.of(Map.of("a", "x"));
                default -> Map.of("ok", true);
            });
        }
    }

    record Out(int exit, String out, String err) {}

    static Out runWith(IExecutor exec, Charset outCs, Charset errCs, boolean terminal, String... args) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(), errBytes = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(bytes, true, outCs);
        PrintStream err = new PrintStream(errBytes, true, errCs);
        int exit = UniApiCliRunner.forSystem(exec, new StdStreams(new ByteArrayInputStream(new byte[0]), out, err,
                terminal)).run(args);
        return new Out(exit, bytes.toString(outCs), errBytes.toString(errCs));
    }

    static Out ascii(String... args) {
        return runWith(new Exec(), StandardCharsets.US_ASCII, StandardCharsets.US_ASCII, false, args);
    }

    // ── 1. A view learns the output's charset ───────────────────────────────

    @Test void aViewThatPicksItsDecorationPassesUnderUsAscii() {
        Out run = ascii("listDir", "-p", "T/dir");
        assertThat(run.exit()).isEqualTo(0);
        assertThat(run.out()).isEqualTo("v T/dir\n");
        assertThat(run.err()).isEmpty();
        // UTF-8: the glyph
        Out utf8 = runWith(new Exec(), StandardCharsets.UTF_8, StandardCharsets.UTF_8, false, "listDir", "-p", "T/dir");
        assertThat(utf8.out()).isEqualTo("▼ T/dir\n");
        // a runner on a StringWriter: UTF-8, as REST and MCP
        assertThat(cli(new Exec(), "listDir", "-p", "T/dir").out()).isEqualTo("▼ T/dir\n");
        // the data itself is still refused
        Out data = ascii("listDir", "-p", "T/Zürich");
        assertThat(data.exit()).isEqualTo(1);
        assertThat(data.out()).isEmpty();
    }

    @Test void aViewThatIgnoresTheCharsetIsStillRefused() {
        Out run = ascii("stubborn", "-p", "T/dir");
        assertThat(run.exit()).isEqualTo(1);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).startsWith("Error [RESULT_FORMAT]: the result cannot be written: standard output is "
                + "US-ASCII (LANG, LC_ALL), which cannot hold U+25BC BLACK DOWN-POINTING TRIANGLE of it");
        // toText(Audience) alone still works where the charset holds it
        assertThat(cli(new Exec(), "stubborn", "-p", "T/dir").out()).isEqualTo("▼ T/dir\n");
    }

    @Test void textOutputCanEncode() {
        TextOutput ascii = new TextOutput(ResultRenderer.Audience.PROGRAM, StandardCharsets.US_ASCII);
        assertThat(ascii.isUnicode()).isFalse();
        assertThat(ascii.canEncode('v')).isTrue();
        assertThat(ascii.canEncode('▼')).isFalse();
        assertThat(ascii.canEncode("a…")).isFalse();
        assertThat(ascii.isTerminal()).isFalse();
        TextOutput latin = new TextOutput(ResultRenderer.Audience.TERMINAL, StandardCharsets.ISO_8859_1);
        assertThat(latin.canEncode("Zürich")).isTrue();
        assertThat(latin.pick("▼", "v")).isEqualTo("v");
        TextOutput utf8 = TextOutput.utf8(ResultRenderer.Audience.TERMINAL);
        assertThat(utf8.isUnicode()).isTrue();
        assertThat(utf8.canEncode("▼ 🎉")).isTrue();
        assertThat(utf8.canEncode("\ud83c")).isFalse();   // half of a pair: no charset holds it
    }

    // ── 2. NO_ROUTE and the other remote errors: help and run time agree ────

    /** The exit code the help lists {@code code} under. */
    static int listedExit(String help, String code) {
        String codes = help.substring(help.indexOf("Exit codes:"));
        Matcher m = Pattern.compile("(?m)^\\s*(\\d+)\\s+([A-Z_, ]+)$").matcher(codes);
        while (m.find()) if (List.of(m.group(2).trim().split(",\\s*")).contains(code)) return Integer.parseInt(m.group(1));
        throw new AssertionError(code + " is not listed: " + codes);
    }

    @Test void remoteErrorsExitAsTheHelpLists() throws Exception {
        Map<String, HttpServer> servers = new LinkedHashMap<>();
        servers.put("NO_ROUTE", answering(404, "application/json",
                "{\"code\":\"NO_ROUTE\",\"message\":\"No route at POST /api/api/operations/users\"}"));
        servers.put("METHOD_NOT_ALLOWED", answering(405, "application/json",
                "{\"code\":\"METHOD_NOT_ALLOWED\",\"message\":\"POST is not allowed\"}"));
        servers.put("BAD_RESPONSE", answering(200, "application/json", "{not json"));
        try {
            for (Map.Entry<String, HttpServer> e : servers.entrySet()) {
                String base = "http://" + LOOPBACK + ":" + e.getValue().getAddress().getPort();
                RemoteRestExecutor remote = new RemoteRestExecutor(API, base);
                Run run = cli(remote, "users", "-t", "demo");
                assertThat(run.err()).startsWith("Error [" + e.getKey() + "]");
                assertThat(run.exit()).isEqualTo(listedExit(cli(remote, "users", "--help").out(), e.getKey()));
            }
        } finally {
            servers.values().forEach(s -> s.stop(0));
        }
        RemoteRestExecutor unreachable = new RemoteRestExecutor(API, "http://" + LOOPBACK + ":1");
        Run run = cli(unreachable, "users", "-t", "demo");
        assertThat(run.err()).startsWith("Error [UNREACHABLE]");
        assertThat(run.exit()).isEqualTo(listedExit(cli(unreachable, "users", "--help").out(), "UNREACHABLE"));
    }

    @Test void noRouteIsNotTheApisNotFound() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new Exec()).start(LOOPBACK, 0);
        try {
            RemoteRestExecutor remote = new RemoteRestExecutor(API, "http://" + LOOPBACK + ":" + server.port() + "/api");
            Run run = cli(remote, "users", "-t", "demo");
            assertThat(run.err()).contains("[NO_ROUTE]");
            assertThat(run.err()).contains("leave /api out of the base URL");
            assertThat(run.exit()).isEqualTo(1);
            assertThat(listedExit(cli(remote, "users", "--help").out(), "NO_ROUTE")).isEqualTo(1);
        } finally {
            server.stop();
        }
    }

    // ── 4. The character, named where stderr cannot show it; distinct ones ─

    @Test void resultFormatNamesTheCharacterOnce() {
        Out run = ascii("say", "--text", "üüü✓✓");
        assertThat(run.exit()).isEqualTo(1);
        assertThat(run.err()).isEqualTo("Error [RESULT_FORMAT]: the result cannot be written: standard output is "
                + "US-ASCII (LANG, LC_ALL), which cannot hold U+00FC LATIN SMALL LETTER U WITH DIAERESIS and 1 other "
                + "character of it; the operation ran. To write it, use a UTF-8 locale (LC_ALL=C.UTF-8), or --json\n");
        // a stderr that shows it: the character and its code point
        Out utf8Err = runWith(new Exec(), StandardCharsets.US_ASCII, StandardCharsets.UTF_8, false, "say", "--text",
                "ü");
        assertThat(utf8Err.err()).contains("which cannot hold \"ü\" (U+00FC) of it;");
        // a terminal: the warning says the same
        Out terminal = runWith(new Exec(), StandardCharsets.US_ASCII, StandardCharsets.US_ASCII, true, "say", "--text",
                "ü");
        assertThat(terminal.err()).isEqualTo("Warning: standard output is US-ASCII (LANG, LC_ALL), which cannot hold "
                + "U+00FC LATIN SMALL LETTER U WITH DIAERESIS of it; shown as ?. To see it whole, use a UTF-8 locale "
                + "(LC_ALL=C.UTF-8), or --json.\n");
    }

    // ── 5. The operation's own JSON switch ──────────────────────────────────

    @Test void remedyNamesTheOperationsJsonSwitch() {
        Out run = ascii("echo", "--text", "ü");
        assertThat(run.exit()).isEqualTo(1);
        assertThat(run.err()).endsWith("or --output-json\n");
        assertThat(ascii("echo", "--text", "ü", "--output-json").exit()).isEqualTo(0);
    }

    // ── 6. --format by media type ───────────────────────────────────────────

    @Test void formatByMediaType() {
        for (String format : List.of("application/json", "application/json; charset=utf-8", "Application/JSON")) {
            Run run = cli(new Exec(), "about", "--format", format);
            assertThat(run.err()).isEmpty();
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).contains("\"ok\"");
        }
        Run text = cli(new Exec(), "say", "--text", "hi", "--format=text/plain");
        assertThat(text.exit()).isEqualTo(0);
        assertThat(text.out()).isEqualTo("hi\n");
        // a media type none has: refused as before
        Run csv = cli(new Exec(), "about", "--format", "text/csv");
        assertThat(csv.exit()).isEqualTo(2);
        assertThat(csv.err()).contains("--format: must be one of");
    }

    // ── 7. One wording of a format refusal ──────────────────────────────────

    @Test void formatRefusalHasOneWording() throws Exception {
        assertThat(callText(new Exec(), "about", "{\"format\":\"text/plain\"}")).isEqualTo("Error [BAD_ARGUMENT]: "
                + "format: is not a parameter of about, which takes none (\"text/plain\" is not available: the result "
                + "has one format, json (application/json))");
        assertThat(callText(new Exec(), "listDir", "{\"format\":\"text/plain\"}")).isEqualTo("Error [BAD_ARGUMENT]: "
                + "format: is not a parameter of listDir (\"text/plain\" is not available: the result has one format, "
                + "json (application/json)); the only parameter is path");
        UniApiRestServer server = new UniApiRestServer(new Exec()).start(LOOPBACK, 0);
        try {
            HttpResponse<String> answer = send(server, "POST", "/api/operations/about", "{\"format\":\"text/plain\"}");
            assertThat(JSON.readTree(answer.body()).path("message").asText()).contains("format: is not a parameter of "
                    + "about, which takes none (\"text/plain\" is not available");
        } finally {
            server.stop();
        }
    }

    // ── 8. The --format default ─────────────────────────────────────────────

    @Test void formatHelpPromisesTabsOnlyForATable() {
        assertThat(RoundFourFeedbackTest.flat(cli(new Exec(), "rows", "--help").out()))
                .contains("Default: text (aligned on a terminal, tab-separated in a pipe).");
        for (String op : List.of("say", "listDir")) {
            String help = RoundFourFeedbackTest.flat(cli(new Exec(), op, "--help").out());
            assertThat(help).contains("Default: text.");
            assertThat(help).doesNotContain("tab-separated");
        }
    }

    // ── 10. looksLikeOption ─────────────────────────────────────────────────

    @Test void looksLikeOption() {
        for (String word : List.of("-x", "--port", "--port=80", "–-port", "—w", "−p", "‐x"))
            assertThat(UniApiCliRunner.looksLikeOption(word)).isTrue();
        for (String word : List.of("-", "--", "x", "-1", "-.5", "-10,0,100,100", "–", "a-b", ""))
            assertThat(UniApiCliRunner.looksLikeOption(word)).isFalse();
    }

    // ── 11. A comma list of numbers sent as an array ────────────────────────

    @Test void commaListOfNumbers() throws Exception {
        assertThat(callText(new Exec(), "layout", "{\"view\":[0,0,100,100]}")).contains("view: must be a JSON "
                + "string, got an array (four numbers separated by commas, such as 0,0,100,100: send \"0,0,100,100\")");
        assertThat(callText(new Exec(), "layout", "{\"view\":[0,-5,100,100]}")).contains("send \"0,-5,100,100\"");
        // not where the joined value would not pass
        assertThat(callText(new Exec(), "layout", "{\"view\":[0,0.5,100,100]}")).doesNotContain("send");
        assertThat(callText(new Exec(), "layout", "{\"view\":[0,0,100]}")).doesNotContain("send");
        assertThat(callText(new Exec(), "layout", "{\"view\":[0,true,100,100]}")).doesNotContain("send");
    }

    // ── 12. id for ids ──────────────────────────────────────────────────────

    @Test void singularIsToldThePlural() throws Exception {
        assertThat(callText(new Exec(), "users", "{\"id\":\"a\"}")).contains("id: is not a parameter of users; did "
                + "you mean ids?");
        assertThat(cli(new Exec(), "users", "--id", "a").err()).contains("did you mean --ids?");
        // as before: no other short name is told a longer one
        assertThat(Suggestions.similar("te", List.of("team", "tea"))).isEmpty();
        assertThat(Suggestions.similar("x", List.of("xs"))).containsExactly("xs");
    }
}
