package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.param.ParameterType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.*;
import static com.calpano.uniapi.validation.RoundFourteenFeedbackTest.PRIORITY;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundNineFeedbackTest.raw;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-15 feedback, decided 2026-12-11: the hint is followed by agents, so a hint naming an option the user plausibly
 * did not mean is a functional bug. Round 14 made the line-up of several words safe; round 15 found the same through
 * the one-word rule and through another order. A hint only where the option is strongly identified: a lone word no
 * longer goes to an optional free-text option (but the operation's only one, or a path to a path option) nor to an
 * option of the API's; an option's name is that option's; text words do not change places; a typed {@code --} is not
 * copied; a format that a switch or a missing option could take is no hint. Also the runner's options in the unknown
 * option list, a repeated option, the {@code =} form in a handler's usage error, and the error handler's media type and
 * path.
 */
class RoundFifteenFeedbackTest {

    static final ParameterType CHANNEL = stringType().pattern("^[a-z0-9][a-z0-9_-]*$").build();

    static final ApiDefinition SHANNON15 = api("shannon", "1")
            .operation(operation("send_message")
                    .param(single("target", stringType().build()).required(true).build())
                    .param(single("text", stringType().notBlank().build()).required(true).build())
                    .param(single("priority", PRIORITY).build())
                    .param(single("from_name", stringType().build()).build())
                    .param(flag("force").build())
                    .build())
            .operation(operation("broadcast_message")
                    .param(single("text", stringType().notBlank().build()).required(true).build())
                    .param(single("priority", PRIORITY).build())
                    .param(single("from_name", stringType().build()).build())
                    .build())
            .operation(operation("channel_publish")
                    .param(single("channel", CHANNEL).required(true).build())
                    .param(single("text", stringType().notBlank().build()).required(true).build())
                    .param(single("priority", PRIORITY).build())
                    .param(single("sender", stringType().build()).build())
                    .build())
            .operation(operation("channel_history")
                    .param(single("channel", CHANNEL).required(true).build())
                    .param(single("limit", integerType().minValue(1).build()).defaultValue(20).build())
                    .build())
            .operation(operation("channel_create")
                    .param(single("channel", CHANNEL).required(true).build())
                    .param(single("description", stringType().build()).build())
                    .build())
            .build();

    static final ApiDefinition BCARD15 = api("bcard", "1")
            .operation(operation("set")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(single("id", stringType().notBlank().build()).shortAlias("i").required(true).build())
                    .param(single("key", stringType().notBlank().build()).shortAlias("k").required(true).build())
                    .param(single("value", stringType().build()).shortAlias("v").build())
                    .build())
            .operation(operation("counts")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(single("state", stringType().enumValues("open", "done", "all").build()).shortAlias("s")
                            .build())
                    .param(list("prio", stringType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("issue")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(single("id", stringType().notBlank().build()).required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("issues")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(flag("text").build())
                    .param(single("limit", integerType().minValue(1).build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("files")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static final ApiDefinition XWEB15 = api("xweb", "1")
            .param(single("call", stringType().build()).build())
            .operation(operation("readTree")
                    .param(single("path", GIVEN).shortAlias("p").required(true).build())
                    .param(single("depth", integerType().minValue(0).maxValue(10).build()).shortAlias("d")
                            .defaultValue(1).build())
                    .build())
            .operation(operation("completePath")
                    .param(single("q", GIVEN).shortAlias("q").required(true).build())
                    .param(single("limit", integerType().minValue(1).build()).defaultValue(20).build())
                    .build())
            .build();

    static final ApiDefinition ADIR15 = api("adir", "1")
            .operation(operation("findFiles")
                    .param(single("root", stringType().notBlank().build()).shortAlias("r").required(true).build())
                    .param(single("query", stringType().notBlank().build()).shortAlias("q").required(true).build())
                    .param(single("limit", integerType().minValue(0).build()).defaultValue(200).shortAlias("n").build())
                    .param(flag("wait").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** Split at spaces, single quotes keep a word together: {@code 'hello world'}, {@code ' '}. */
    static String[] shell(String line) {
        List<String> words = new ArrayList<>();
        StringBuilder w = new StringBuilder();
        boolean quoted = false, any = false;
        for (char ch : line.toCharArray()) {
            if (ch == '\'') { quoted = !quoted; any = true; continue; }
            if (ch == ' ' && !quoted) {
                if (any) words.add(w.toString());
                w.setLength(0);
                any = false;
                continue;
            }
            w.append(ch);
            any = true;
        }
        if (any) words.add(w.toString());
        return words.toArray(String[]::new);
    }

    // ── 1–5, 7, 9. The table: every repro of round 15, and what it is told; then round 13's and 14's ──

    static Stream<Case> round15() {
        return Stream.of(
                // ── 1. one surplus word goes to no optional free-text option
                c("shannon", SHANNON15, "broadcast_message --text hi all", null, "!--from_name"),
                c("shannon", SHANNON15, "send_message --target bob --text hi urgent", null, "!--from_name"),
                c("shannon", SHANNON15, "channel_publish --channel general --text hi bob", null, "!--sender"),
                c("bcard", BCARD15, "set -i X -k prio -v B C", null, "!--root"),
                c("bcard", BCARD15, "issue --id X full", null, "!--root"),
                c("cardui", CARDUI, "cards --ids r deep", null, "!--fields"),
                // never an option of the API's
                c("xweb", XWEB15, "readTree -p T deep", null, "!--call"),
                c("xweb", XWEB15, "completePath -q target/r1 fast", null, "!--call"),
                c("xweb", XWEB15, "completePath -q target/r1 ./fast", null, "!--call"),
                // still: the operation's only option, a path for a path option, a number, an enum value
                c("bcard", BCARD15, "files docs", "--root docs"),
                c("bcard", BCARD15, "issue --id X ./docs", null /* round 16: was "--root ./docs" */),
                c("bcard", BCARD15, "issues 5", null /* round 16: was "--limit 5" */),
                c("bcard", BCARD15, "counts done", "--state done"),
                c("bcard", ISSUES, "issues D", "--repo D"),
                // an option's name is that option's: its label, or nothing
                c("shannon", SHANNON15, "send_message --target bob --text hi priority", null /* round 16: was "--priority <next|later|now>" */,
                        "!--from_name"),
                c("shannon", SHANNON15, "send_message --target bob --text hi --priority now priority", null),
                c("bcard", BCARD15, "counts prio", "--prio <text>", "!--root"),
                c("bcard", BCARD15, "issues limit", "--limit <int>", "!--root"),
                c("kbt", KBT, "split -g G -i n1 --newId n2 dry", null /* round 16: was "--dryRun" */),
                c("kbt", KBT, "split -g G -i n1 --newId n2 dry-run", null /* round 16: was "--dryRun" */),
                c("kbt", KBT, "split -g G -i n1 --newId n2 dryRun", null /* round 16: was "--dryRun" */),
                // ── 2. text words in another order than the options': nothing; numbers and enum values may move
                c("shannon", SHANNON15, "channel_publish 'hello world' general now", null, "!--channel general",
                        "--channel: is required", "--text: is required"),
                c("shannon", SHANNON15, "send_message bob ' ' now", null, "!--target ' '"),
                c("shannon", SHANNON15, "channel_publish general 'hello world' now",
                        null /* round 16: was "shannon channel_publish --channel general --text 'hello world' --priority now" */),
                c("shannon", SHANNON15, "channel_history 5 general", null /* round 16: was "shannon channel_history --channel general --limit 5" */),
                c("shannon", SHANNON15, "channel_history general 5", null /* round 16: was "shannon channel_history --channel general --limit 5" */),
                c("xweb", XWEB15, "readTree 2 T", null /* round 16: was "xweb readTree --path T --depth 2" */),
                // ── 3. a typed "--" is not copied into the line, and what follows it is no option
                c("shannon", SHANNON15, "send_message -- bob hello now",
                        null /* round 16: was "shannon send_message --target bob --text hello --priority now" */, "!-- --target"),
                c("shannon", SHANNON15, "send_message -- --target bob", null,
                        "\"--target\": is not expected; send_message takes no positional arguments; after \"--\" every "
                                + "word is a value, not an option", "!is not a parameter"),
                // ── 4. a format that is a switch's name too: nothing
                c("bcard", BCARD15, "issues text", null, "!--format text"),
                c("bcard", BCARD15, "issues json", "--format json"),
                // ── 5. a format or a switch's name a missing required option takes as well: nothing
                c("adir", ADIR15, "findFiles -r T json", null, "!--format json", "--query: is required"),
                c("adir", ADIR15, "findFiles -r T wait", null, "!--wait", "--query: is required"),
                c("adir", ADIR15, "findFiles -r T -q x json", null /* round 16: was "--format json" */),
                // ── 7. near a value and its synonym: the value
                c("adir", ADIR, "reviewMark -r T -c a.txt faild", null /* round 16: was "--result failed" */),
                // ── 9. a forgotten required option still counts: channel_create general may be --description general
                c("shannon", SHANNON15, "channel_create general", null, "--channel: is required"));
    }

    static Stream<Case> cases() {
        return Stream.concat(round15(), RoundFourteenFeedbackTest.cases());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void surplusWords(Case c) {
        Run run = cli(c.api(), shell(c.line()));
        int bad = c.api().errors().stream().filter(e -> e.code().equals("BAD_ARGUMENT")).findFirst()
                .map(e -> e.resolvedExitCode()).orElse(StandardErrors.BAD_ARGUMENT.resolvedExitCode());
        assertThat(run.exit()).isEqualTo(bad);
        if (c.hint() == null) assertThat(run.err()).doesNotContain("did you mean");
        else {
            String[] hints = c.hint().split(" \\| ");
            for (String hint : hints) assertThat(run.err()).contains("; did you mean " + hint + "?");
            assertThat(run.err().split("did you mean", -1)).hasLength(hints.length + 1);
        }
        for (String also : c.also()) {
            if (also.startsWith("!")) assertThat(run.err()).doesNotContain(also.substring(1));
            else assertThat(run.err()).contains(also);
        }
    }

    // ── 8. The runner's options, the = form, a repeated option ───────────────

    @Test void theRunnersOptionsAreOptions() {
        Run run = cli(BCARD15, "counts", "--josn");
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --josn: is not a parameter of counts; did you mean "
                + "--json? the options are --root, --state, --prio, --format, --json\n");
        assertThat(cli(BCARD15, "counts", "--fromat", "json").err()).contains("did you mean --format?");
    }

    @Test void aRepeatedOptionInOurWords() {
        Run run = cli(SHANNON15, "send_message", "--target", "a", "--target", "b", "--text", "x");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: --target: is given more than once; it takes one value\n"
                + "Try 'shannon send_message --help' for more information.\n");
    }

    @Test void theEqualsFormOfAKnownOption() {
        UniApiCliRunner[] runner = new UniApiCliRunner[1];
        Run run = cli(XWEB15, r -> {
            runner[0] = r;
            // since round 21 told how only where the switches are given (none here)
            r.extraCommand("serve", "Starts", (args, out, err) ->
                    runner[0].usageError("serve", args.get(0), List.of("--port", "--host"), List.of()));
        }, "serve", "--port=8080");
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: --port=8080: the form --port=<value> is not taken; give "
                + "the value as a word of its own: --port 8080\nTry 'xweb serve --help' for more information.\n");
        Run unknown = cli(XWEB15, r -> {
            runner[0] = r;
            r.extraCommand("serve", "Starts", (args, out, err) ->
                    runner[0].usageError("serve", args.get(0), List.of("--port", "--host")));
        }, "serve", "--prot=8080");
        assertThat(unknown.err()).startsWith("Error [BAD_ARGUMENT]: --prot: is not a parameter of serve; did you mean "
                + "--port?");
    }

    // ── 6. The error handler's media type and path ────────────────────────────

    @Test void problemDetailsAreSentAsProblemJson() throws Exception {
        assertThat(UniApiRestServer.JsonErrorHandler.problemDetails().contentType())
                .isEqualTo("application/problem+json");
        assertThat(new UniApiRestServer.JsonErrorHandler().contentType()).isEqualTo("application/json");
        // over the wire, on a Javalin of the application's own
        io.javalin.Javalin app = io.javalin.Javalin.create(config -> {
            config.startup.showJavalinBanner = false;
            config.jetty.modifyServer(s -> s.setErrorHandler(UniApiRestServer.JsonErrorHandler.problemDetails()));
        }).start("127.0.0.1", 0);
        try {
            var response = raw(app.port(), "GET", "/x", null, "Host", "a\"b:1");
            assertThat(response.status()).isEqualTo(400);
            assertThat(response.headers().get("content-type")).startsWith("application/problem+json");
            assertThat(response.body()).contains("\"status\":400");
            assertThat(response.body()).contains("\"detail\":\"The Host header is no host name or address with a port\"");
        } finally {
            app.stop();
        }
    }

    @Test void aMountedMcpAnswersABadHostInJsonRpc() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new RoundNineFeedbackTest.Executor()).mcp("/mcp")
                .start(LOOPBACK, 0);
        try {
            var mcp = raw(server.port(), "POST", "/mcp", "{}", "Host", "a\"b:1", "Content-Type", "application/json");
            assertThat(mcp.status()).isEqualTo(400);
            assertThat(mcp.body()).isEqualTo("{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32600,"
                    + "\"message\":\"The Host header is no host name or address with a port\",\"data\":{\"code\":"
                    + "\"BAD_REQUEST\"}}}");
            var rest = raw(server.port(), "GET", "/openapi.json", null, "Host", "a\"b:1");
            assertThat(rest.body()).isEqualTo("{\"code\":\"BAD_REQUEST\",\"message\":\"The Host header is no host "
                    + "name or address with a port\"}");
        } finally {
            server.stop();
        }
    }
}
