package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.OperationError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.SHANNON15;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.shell;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundNineFeedbackTest.raw;
import static com.calpano.uniapi.validation.RoundSixteenFeedbackTest.ADIR16;
import static com.calpano.uniapi.validation.RoundSixteenFeedbackTest.BCARD16;
import static com.calpano.uniapi.validation.RoundSixteenFeedbackTest.KBT16;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.*;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-17 feedback, decided 2026-12-12: a hint that names an option for a stray word must be provably right, or name
 * no option. Round 16's {@code if it belongs to --x, quote it: --x '…'} named the wrong option in more than a quarter
 * of real lines, and agents that followed it wrote wrong data; it is now a note that names no option. An unknown option
 * with nothing similar is told the one missing required option only where that is the only option left off the line,
 * and a one-letter one the one option starting with its letter. Also {@code -h} where {@code -H} exists, words after
 * {@code help <command>}, {@code --output-json} named as typed, the runner's {@code --json yes}, {@code --dryRun=yes},
 * an enum value with spaces, and a WebSocket upgrade to a path without a handler.
 */
class RoundSeventeenFeedbackTest {

    // ── The downstream operations of round 17, modelled as they declare them ──

    /** backstart-mock: token, with an optional --client that has no short alias. */
    static final ApiDefinition BACKSTART17 = api("backstart-mock", "0.1.0")
            .operation(operation("token").param(tenant()).param(username())
                    .param(single("client", stringType().build()).build())
                    .param(single("scope", stringType().build()).build())
                    .build())
            .operation(operation("user").param(tenant()).param(username()).build())
            .build();

    /** xweb: searchItems, with -H for --hideTypes. */
    static final ApiDefinition XWEB17 = api("xweb", "1")
            .operation(operation("searchItems")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("query", GIVEN).shortAlias("q").required(true).build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** backcard: issues with an enum value that has a space and a --dryRun switch; an operation with a param json. */
    static final ApiDefinition BCARD17 = api("bcard", "1")
            .operation(operation("issues")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(single("pinned", stringType().enumValues("pinned", "not pinned", "any").build()).build())
                    .param(flag("dryRun").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("put")
                    .param(single("json", objectType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static final String NOTE = "a value with spaces must be quoted as one word";

    // ── 1. The table ──────────────────────────────────────────────────────────

    static Stream<Case> round17() {
        return Stream.of(
                // the quote hint named the wrong option: round 17 made it a note that names none; round 22 removed
                // the note (agents followed it into wrong writes); the words get no hint at all
                c("adir", ADIR, "reviewMark -r T -c a.txt failed", null, "\"failed\": is not expected; reviewMark "
                        + "takes no positional arguments\n", "!--coverage '", "!--result", "!quoted"),
                c("adir", ADIR16, "findFiles -r T 5", null, "\"5\": is not expected; findFiles takes no positional "
                        + "arguments\n", "!--root '", "!--limit", "--query: is required"),
                c("bcard", BCARD16, "set -i X -k prio B", null, "\"B\": is not expected; set takes no positional "
                        + "arguments\n", "!--key '"),
                c("bcard", BCARD16, "set -i X -k text -v some more text", null, "\"more\": is not expected; set takes "
                        + "no positional arguments\n", "!--value '", "!--format"),
                c("bcard", BCARD16, "issues -q issue status", null, "!quoted", "!--query '", "!--status"),
                c("shannon", SHANNON15, "send_message --target bob --text hi now", null, "\"now\": is not expected; "
                        + "send_message takes no positional arguments\n", "!--text '", "!--priority", "!quoted"),
                c("shannon", SHANNON15, "broadcast_message --text hi self", null, "\"self\": is not expected; "
                        + "broadcast_message takes no positional arguments\n", "!--text '"),
                c("shannon", SHANNON15, "send_message --target bob --text thanks for", null, "!quoted", "!--force",
                        "!--text '"),
                c("kbt", KBT, "entity -g people -k node -i Alice Bob", null, "!quoted", "!--id '"),
                c("kbt", KBT16, "remove -g people -i Alice Bob", null, "!quoted", "!--id '", "!--versions"),
                c("xweb", XWEB, "readTree -p T 2", null, "!quoted", "!--path '", "!--depth"),
                c("xweb", XWEB, "setColor -r R -i n1 -c red deep", null, "!--deep", "!--color '"),
                c("cardui", CARDUI, "cards -i c1 c2", null, "!quoted", "!--ids '"),
                c("cardui", CARDUI, "cards -i c1 -f title body", null, "!quoted", "!--fields '"),
                // an unknown option: the missing required one only where it is the only option left off
                c("backstart-mock", BACKSTART17, "token -t maps -c mighty-maps", "--client", "!--username?"),
                c("backstart-mock", BACKSTART17, "token -t maps --cl mighty-maps", null, "!--username?"),
                // round 18 removed the one missing required option for an unknown option: wrong too often
                c("backstart-mock", BACKSTART17, "user -t maps --who bob", null, "--username: is required"),
                c("shannon", SHANNON15, "send_message --to bob --text hi", null, "--target: is required"),
                // -t: --target and --text both start with t; since round 18 only those not given count: --target
                c("shannon", SHANNON15, "send_message -t bob --text hi", "--target"),
                c("shannon", SHANNON15, "send_message -t bob", null),
                // -d: --dryRun is a switch, and yes no value it takes
                c("bcard", BCARD17, "issues -d", "--dryRun"),
                // round 19: a yes or no counts a switch, which is the only option with d here (round 17: no hint)
                c("bcard", BCARD17, "issues -d yes", "--dryRun"),
                // -f: --format, where the value is a format
                c("bcard", BCARD17, "issues -f json", "--format"),
                c("bcard", BCARD17, "issues -f yaml", null),
                // an enum value with a space: provably right
                c("bcard", BCARD17, "issues --pinned not pinned", null,
                        "\"pinned\": is not expected; " + NOTE + ": --pinned 'not pinned'", "!got \"not\""),
                // not sure is no value: the enum's own suggestion only
                c("bcard", BCARD17, "issues --pinned not sure", "\"not pinned\"", "!--pinned '", "got \"not\"",
                        "\"sure\": is not expected; issues takes no positional arguments"),
                // the runner's --json is a switch too; with --json on the line, the error is JSON (spec-cli)
                c("bcard", BCARD17, "issues --json yes", null,
                        "{\"error\":{\"code\":\"BAD_ARGUMENT\",\"message\":\"\\\"yes\\\": is not expected; --json is a"
                                + " switch; give --json\"", "!--json=false"));
    }

    static Stream<Case> cases() {
        return Stream.concat(round17(), RoundSixteenFeedbackTest.cases());
    }

    /**
     * No stray word of rounds 13 to 17 is told an option it might not mean: no {@code quote it} hint is left, and the
     * line or option told is the expected one.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void strayWords(Case c) {
        Run run = cli(c.api(), shell(c.line()));
        int bad = c.api().errors().stream().filter(e -> e.code().equals("BAD_ARGUMENT")).findFirst()
                .map(OperationError::resolvedExitCode).orElse(StandardErrors.BAD_ARGUMENT.resolvedExitCode());
        assertThat(run.exit()).isEqualTo(bad);
        assertThat(run.err()).doesNotContain("quote it");
        assertThat(run.err()).doesNotContain("if it belongs to");
        if (c.hint() == null) assertThat(run.err()).doesNotContain("did you mean");
        else {
            assertThat(run.err()).contains("; did you mean " + c.hint() + "?");
            assertThat(run.err().split("did you mean", -1)).hasLength(2);
        }
        for (String also : c.also()) {
            if (also.startsWith("!")) assertThat(run.err()).doesNotContain(also.substring(1));
            else assertThat(run.err()).contains(also);
        }
    }

    @Test void noNoteAfterAFreeTextValue() {
        // round 22: no note at all; each word is not expected, none is told an option (two words: no one-word hint)
        Run run = cli(SHANNON15, shell("send_message --target bob --text hi now --from_name a b"));
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).doesNotContain(NOTE);
        assertThat(run.err()).doesNotContain("did you mean");
        assertThat(run.err()).contains("\"now\": is not expected; send_message takes no positional arguments\n");
        assertThat(run.err()).contains("\"b\": is not expected; send_message takes no positional arguments\n");
    }

    // ── 2. -h where the command has -H ───────────────────────────────────────

    @Test void dashHWhereTheCommandHasDashCapitalH() {
        Run run = cli(XWEB17, "searchItems", "-r", "T", "-q", "x", "-h", "java");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        // round 19: the message names the help asked for, as on every command
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: -h shows help and takes no other words: xweb "
                + "searchItems -h; did you mean -H (--hideTypes)?\nTry 'xweb searchItems --help' for more information.\n");
        // alone, help
        assertThat(cli(XWEB17, "searchItems", "-h").exit()).isEqualTo(0);
        // -V where -v is --value
        Run version = cli(BCARD16, "set", "-i", "X", "-k", "k", "-V", "hi");
        assertThat(version.exit()).isEqualTo(2);
        // round 19: -V with any other word, the message names the version asked for
        assertThat(version.err()).startsWith("Error [BAD_ARGUMENT]: -V shows the version and takes no other words: "
                + "bcard -V; did you mean -v (--value)?\n");
        // without a variant, -h with other words is help as before
        assertThat(cli(XWEB, "readTree", "-p", "T", "-h").exit()).isEqualTo(0);
    }

    // ── 3. help <command> with more words ────────────────────────────────────

    @Test void wordsAfterHelpCommand() {
        Run run = cli(XWEB, r -> r.extraCommand("serve", "Serves"), "help", "serve", "x");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: \"x\": is not expected; help takes the name of a "
                + "command only: xweb help serve\nTry 'xweb serve --help' for more information.\n");
        assertThat(cli(XWEB, "help", "readTree", "x").err()).startsWith("Error [BAD_ARGUMENT]: \"x\": is not "
                + "expected; help takes the name of a command only: xweb help readTree\n");
        assertThat(cli(XWEB, r -> r.extraCommand("serve", "Serves"), "help", "serve").exit()).isEqualTo(0);
        assertThat(cli(XWEB, "help", "readTree").exit()).isEqualTo(0);
        assertThat(cli(XWEB, "help", "nosuch").err()).startsWith("Error [UNKNOWN_OPERATION]");
    }

    // ── 4. The runner's options as typed ─────────────────────────────────────

    @Test void outputJsonNamedAsTyped() {
        Run run = cli(BCARD17, "put", "--output-json", "--format", "text");
        assertThat(run.exit()).isEqualTo(2);
        // with --output-json on the line the error is JSON (spec-cli)
        assertThat(run.err()).startsWith("{\"error\":{\"code\":\"BAD_ARGUMENT\",\"message\":\"--output-json: asks for "
                + "JSON and --format for text; give one of them\"");
    }

    @Test void aSwitchWithAValueSaysHowToGiveIt() {
        Run run = cli(BCARD17, "issues", "--dryRun=yes");
        assertThat(run.exit()).isEqualTo(2);
        // round 23: the form the yes meant only
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --dryRun: must be true or false, got \"yes\"; give "
                + "--dryRun\n");
        assertThat(cli(BCARD17, "issues", "--dryRun=false").exit()).isEqualTo(0);
    }

    // ── 5. A WebSocket upgrade to a path without a handler ───────────────────

    @Test void aWebSocketUpgradeWithoutAHandler() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new RoundNineFeedbackTest.Executor())
                .routes(c -> c.routes.ws("/ws", ws -> ws.onMessage(m -> m.send("echo " + m.message()))))
                .start(LOOPBACK, 0);
        try {
            String[] upgrade = {"Upgrade", "websocket", "Connection", "Upgrade",
                    "Sec-WebSocket-Key", "dGhlIHNhbXBsZSBub25jZQ==", "Sec-WebSocket-Version", "13"};
            var refused = raw(server.port(), "GET", "/nows", null, with(upgrade, "Origin", "http://evil.example"));
            assertThat(refused.status()).isEqualTo(403);
            assertThat(refused.body()).startsWith("{\"code\":\"FORBIDDEN_ORIGIN\"");
            var none = raw(server.port(), "GET", "/nows", null, upgrade);
            assertThat(none.status()).isEqualTo(404);
            assertThat(none.headers().get("content-type")).startsWith("application/json");
            assertThat(none.body()).isEqualTo("{\"code\":\"NO_ROUTE\",\"message\":\"No route at GET /nows\"}");
            // the handler of the application still takes its own path
            CompletableFuture<String> got = new CompletableFuture<>();
            WebSocket ws = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create("ws://" + LOOPBACK + ":" + server.port() + "/ws"), new WebSocket.Listener() {
                        @Override public CompletionStage<?> onText(WebSocket w, CharSequence data, boolean last) {
                            got.complete(data.toString());
                            return null;
                        }
                    }).get(5, TimeUnit.SECONDS);
            ws.sendText("hi", true);
            assertThat(got.get(5, TimeUnit.SECONDS)).isEqualTo("echo hi");
            ws.abort();
        } finally {
            server.stop();
        }
    }

    private static String[] with(String[] headers, String... more) {
        String[] all = java.util.Arrays.copyOf(headers, headers.length + more.length);
        System.arraycopy(more, 0, all, headers.length, more.length);
        return all;
    }
}
