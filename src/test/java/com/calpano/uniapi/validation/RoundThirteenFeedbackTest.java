package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundNineFeedbackTest.raw;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-13 feedback, decided 2026-12-11: a surplus-word hint ("did you mean <line>?") only where exactly one reading
 * of the words exists; a value of an enum never goes to a text option; the word that fits the one missing option best;
 * extra commands without a handler, a usage error for handlers, synopses; the epilogue unwrapped; Jetty's refusals as
 * JSON.
 */
class RoundThirteenFeedbackTest {

    // ── The downstream operations, modelled as they declare them ──────────────

    /** adir: reviewMark, listDir, findFiles. */
    static final ApiDefinition ADIR = api("adir", "1")
            .operation(operation("reviewMark")
                    .param(single("root", stringType().notBlank().build()).shortAlias("r").required(true).build())
                    .param(single("coverage", stringType().notBlank().build()).shortAlias("c").required(true).build())
                    .param(single("result", stringType().enumValues("ok", "failed").caseInsensitive()
                            .synonym("pass", "ok").synonym("fail", "failed").defaultValue("ok").build())
                            .shortAlias("o").build())
                    .param(single("reviewType", stringType().build()).shortAlias("t").defaultValue("review").build())
                    .param(single("reviewer", stringType().build()).shortAlias("w").build())
                    .param(single("note", stringType().build()).shortAlias("n").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("listDir")
                    .param(single("path", stringType().notBlank().build()).shortAlias("p").required(true).build())
                    .param(single("root", stringType().build()).shortAlias("r").build())
                    .build())
            .operation(operation("findFiles")
                    .param(single("root", stringType().notBlank().build()).shortAlias("r").required(true).build())
                    .param(single("query", stringType().notBlank().build()).shortAlias("q").required(true).build())
                    .param(single("limit", integerType().minValue(0).build()).defaultValue(200).shortAlias("n").build())
                    .param(flag("wait").build())
                    .build())
            .build();

    static Parameter tenant() {
        return single("tenant", stringType().build()).shortAlias("t").build();
    }

    static Parameter username() {
        return single("username", stringType().notBlank().build()).shortAlias("u").required(true).build();
    }

    static Parameter req(String name) {
        return single(name, stringType().notBlank().build()).required(true).build();
    }

    /** backstart-mock: an optional --tenant before the required options everywhere; BAD_ARGUMENT exits with 3. */
    static final ApiDefinition BACKSTART = api("backstart-mock", "0.1.0")
            .error(error(StandardErrors.BAD_ARGUMENT, "An argument is missing, of the wrong type, or invalid")
                    .exitCode(3).build())
            .operation(operation("user").param(tenant()).param(username()).build())
            .operation(operation("put-user").param(tenant()).param(username())
                    .param(single("json", objectType().build()).required(true).build()).build())
            .operation(operation("app-token").param(tenant()).param(req("client")).build())
            .operation(operation("grant").param(tenant()).param(username()).param(req("plan"))
                    .param(single("quantity", integerType().minValue(1).build()).shortAlias("q").defaultValue(1).build())
                    .build())
            .operation(operation("revoke").param(tenant()).param(username()).param(req("plan")).build())
            .build();

    static final ParameterType KIND = stringType().enumValues("node", "edge").build();

    static Parameter kbPath() {
        return single("path", stringType().build()).shortAlias("p").build();
    }

    /** kbase-tool: split, entity, search. */
    static final ApiDefinition KBT = api("kbt", "1")
            .operation(operation("split").param(kbPath())
                    .param(single("graph", stringType().build()).shortAlias("g").required(true).build())
                    .param(single("id", stringType().build()).shortAlias("i").required(true).build())
                    .param(req("newId"))
                    .param(list("take", stringType().build()).acceptSingle().build())
                    .param(flag("dryRun").build())
                    .param(list("versions", stringType().build()).acceptSingle().build())
                    .build())
            .operation(operation("entity").param(kbPath())
                    .param(single("graph", stringType().build()).shortAlias("g").required(true).build())
                    .param(single("kind", KIND).shortAlias("k").required(true).build())
                    .param(single("id", stringType().build()).shortAlias("i").build())
                    .param(single("index", integerType().minValue(0).build()).shortAlias("x").build())
                    .build())
            .operation(operation("search").param(kbPath())
                    .param(single("q", stringType().build()).shortAlias("q").build())
                    .param(single("graph", stringType().build()).shortAlias("g").build())
                    .param(single("kind", KIND).shortAlias("k").build())
                    .param(single("limit", integerType().minValue(1).build()).shortAlias("l").defaultValue(20).build())
                    .param(list("where", stringType().build()).acceptSingle().shortAlias("w").build())
                    .build())
            .build();

    /** xweb's view options, all optional, all but focus with a default. */
    static List<Parameter> view() {
        return List.of(
                single("focus", stringType().build()).shortAlias("f").build(),
                single("aspect", numberType().exclusiveMinValue(0).build()).shortAlias("a").defaultValue(1.5).build(),
                single("budget", integerType().minValue(1).maxValue(2000).build()).shortAlias("b").defaultValue(400)
                        .build(),
                single("minEm", numberType().minValue(0).maxValue(1).build()).shortAlias("m").defaultValue(0).build(),
                single("cardLevels", integerType().minValue(1).maxValue(9).build()).defaultValue(2).build(),
                single("levels", integerType().minValue(1).maxValue(9).build()).defaultValue(4).build(),
                single("properties", booleanType()).defaultValue(false).build(),
                single("dotFolders", booleanType()).defaultValue(true).build(),
                single("pdfPages", integerType().minValue(1).maxValue(50).build()).defaultValue(3).build(),
                single("split", integerType().minValue(0).maxValue(6).build()).defaultValue(2).build(),
                single("labels", stringType().enumValues("map", "top").build()).defaultValue("top").build(),
                single("tree", stringType().enumValues("names", "created").build()).defaultValue("names").build());
    }

    static final ParameterType GIVEN = stringType().notBlank().build();
    static final ParameterType DECIMAL = numberType().build();

    /** xweb: readTree, setColor, place; an API-wide --call. */
    static final ApiDefinition XWEB = api("xweb", "1")
            .param(single("call", stringType().build()).build())
            .operation(operation("readTree")
                    .param(single("path", GIVEN).shortAlias("p").required(true).build())
                    .param(single("depth", integerType().minValue(0).maxValue(10).build()).shortAlias("d")
                            .defaultValue(1).build())
                    .build())
            .operation(operation("setColor")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("id", GIVEN).shortAlias("i").required(true).build())
                    .param(single("color", stringType().enumValues("@red", "@blue", "@red-light", "none", "auto")
                            .caseInsensitive().optionalPrefix("@").synonym("transparent", "none").build())
                            .shortAlias("c").required(true).build())
                    .param(single("deep", booleanType()).shortAlias("d").defaultValue(false).build())
                    .params(view())
                    .build())
            .operation(operation("place")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("id", GIVEN).shortAlias("i").required(true).build())
                    .param(single("x", DECIMAL).shortAlias("x").required(true).build())
                    .param(single("y", DECIMAL).shortAlias("y").required(true).build())
                    .param(single("w", DECIMAL).shortAlias("w").required(true).build())
                    .param(single("h", DECIMAL).required(true).build())
                    .params(view())
                    .build())
            .build();

    /** backcard: set, with a defaulted --root and an optional --value. */
    static final ApiDefinition BCARD = api("bcard", "1")
            .operation(operation("set")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(single("id", stringType().notBlank().build()).shortAlias("i").required(true).build())
                    .param(single("key", stringType().notBlank().build()).shortAlias("k").required(true).build())
                    .param(single("value", stringType().build()).build())
                    .build())
            .build();

    /** shannon: send_message, with a priority enum whose type has a default. */
    static final ApiDefinition SHANNON = api("shannon", "1")
            .operation(operation("send_message")
                    .param(single("target", stringType().build()).required(true).build())
                    .param(single("text", stringType().notBlank().build()).required(true).build())
                    .param(single("priority", stringType().enumValues("next", "later", "now").caseInsensitive()
                            .defaultValue("next").build()).build())
                    .param(single("from_name", stringType().build()).build())
                    .param(flag("force").build())
                    .build())
            .build();

    /** cardui: cards, two integers, one with a default. */
    static final ApiDefinition CARDUI = api("cardui", "1")
            .operation(operation("cards")
                    .param(single("ids", stringType().notBlank().build()).shortAlias("i").required(true).build())
                    .param(single("depth", integerType().minValue(0).defaultValue(0).build()).shortAlias("d").build())
                    .param(single("limit", integerType().minValue(0).build()).shortAlias("l").build())
                    .param(single("fields", stringType().build()).shortAlias("f").build())
                    .build())
            .build();

    /** backcard as round 7 modelled it: a required repository, an integer limit without a default. */
    static final ApiDefinition ISSUES = api("bcard", "1")
            .operation(operation("issue")
                    .param(single("repo", stringType().build()).shortAlias("r").required(true).build())
                    .param(single("id", stringType().build()).required(true).build())
                    .build())
            .operation(operation("issues")
                    .param(single("repo", stringType().build()).shortAlias("r").required(true).build())
                    .param(single("limit", integerType().minValue(1).build()).build())
                    .build())
            .build();

    record Run(int exit, String out, String err) {}

    static Run cli(ApiDefinition def, java.util.function.Consumer<UniApiCliRunner> configure, String... args) {
        StringWriter out = new StringWriter(), err = new StringWriter();
        UniApiCliRunner runner = new UniApiCliRunner(new RoundFourFeedbackTest.Recorder(def), new PrintWriter(out),
                new PrintWriter(err));
        configure.accept(runner);
        int exit = runner.run(args);
        return new Run(exit, out.toString(), err.toString());
    }

    static Run cli(ApiDefinition def, String... args) {
        return cli(def, r -> {}, args);
    }

    // ── 1–3. The table: each repro, and what it is told ──────────────────────

    /**
     * A command line (split at spaces; {@code {"a":1}} stays one word) and the line it is told ({@code did you mean
     * <hint>?}), or null where it must not be told any; {@code also}: more text the error has, {@code !text} text it
     * must not have.
     */
    record Case(String project, ApiDefinition api, String line, @Nullable String hint, List<String> also) {
        @Override public String toString() {
            return project + " " + line + " → " + (hint == null ? "no hint" : hint);
        }
    }

    static Case c(String project, ApiDefinition api, String line, @Nullable String hint, String... also) {
        return new Case(project, api, line, hint, List.of(also));
    }

    // The table of round 13's repros is RoundFourteenFeedbackTest's, with round 14's and what each is told since
    // round 14, which made the hint safe first.

    static String[] words(String line) {
        List<String> words = new ArrayList<>();
        for (String w : line.split(" ")) words.add(w);
        return words.toArray(String[]::new);
    }

    @Test void theHintIsOnTheFirstWordAndTheOthersAreNotReported() {
        // round 14: the whole line; round 16: only where the words go to the missing options in their order, which
        // readTree 1 target/r13/tree does not (--depth takes 1 as well)
        Run run = cli(ADIR, "findFiles", "T", "Invoice");
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: \"T\": is not expected; findFiles takes no positional "
                + "arguments; did you mean adir findFiles --root T --query Invoice?\nTry 'adir findFiles --help' "
                + "for more information.\n");
        assertThat(cli(XWEB, "readTree", "1", "target/r13/tree").err()).doesNotContain("did you mean");
    }

    @Test void tooManyWordsGiveUp() {
        Run run = cli(KBT, "search", "a", "b", "c", "d", "e", "f", "g", "h", "i");
        assertThat(run.err()).doesNotContain("did you mean");
    }

    // ── 4. Extra commands without a handler; a usage error for handlers ───────

    @Nested
    class ExtraCommands {
        @Test void withoutAHandlerItIsNotAvailableHere() {
            Run run = cli(XWEB, r -> r.extraCommand("serve", "Starts the web server"), "serve");
            assertThat(run.exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
            assertThat(run.err()).isEqualTo("Error [UNKNOWN_OPERATION]: serve is not available here; run \"xweb serve\" "
                    + "directly\n");
            // words after it change nothing: the command is not run here at all
            assertThat(cli(XWEB, r -> r.extraCommand("serve", "Starts"), "serve", "--port", "1").err())
                    .contains("serve is not available here");
            Run own = cli(XWEB, r -> r.extraCommand("serve", "Starts")
                    .extraCommandUnavailable("{app} {command} runs on the host, not through the daemon"), "serve");
            assertThat(own.err()).isEqualTo("Error [UNKNOWN_OPERATION]: xweb serve runs on the host, not through the "
                    + "daemon\n");
        }

        @Test void takesNoArguments() {
            List<List<String>> calls = new ArrayList<>();
            Run run = cli(BACKSTART, r -> r.extraCommand("mcp", "Serves MCP", (args, out, err) -> {
                calls.add(args);
                return 0;
            }).takesNoArguments("mcp"), "mcp", "foo");
            assertThat(run.exit()).isEqualTo(3);
            assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: \"foo\": is not expected; mcp takes no arguments\n"
                    + "Try 'backstart-mock mcp --help' for more information.\n");
            assertThat(calls).isEmpty();
            // without a handler too; its help still answers
            Run bare = cli(XWEB, r -> r.extraCommand("mcp", "Serves MCP").takesNoArguments("mcp"), "mcp", "foo");
            assertThat(bare.exit()).isEqualTo(2);
            assertThat(bare.err()).startsWith("Error [BAD_ARGUMENT]: \"foo\": is not expected; mcp takes no arguments");
            assertThat(cli(XWEB, r -> r.extraCommand("mcp", "Serves MCP").takesNoArguments("mcp"), "mcp", "--help")
                    .exit()).isEqualTo(0);
            assertThat(cli(BACKSTART, r -> r.extraCommand("mcp", "Serves MCP", (a, o, e) -> 7)
                    .takesNoArguments("mcp"), "mcp").exit()).isEqualTo(7);
        }

        @Test void aHandlerReportsAUsageErrorAsTheCliDoes() {
            UniApiCliRunner[] runner = new UniApiCliRunner[1];
            Run run = cli(BACKSTART, r -> {
                runner[0] = r;
                r.extraCommand("serve", "Starts", (args, out, err) ->
                        runner[0].usageError("serve", "--port: must be a number, got \"x\""));
            }, "serve", "--port", "x");
            assertThat(run.exit()).isEqualTo(3);
            assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: --port: must be a number, got \"x\"\n"
                    + "Try 'backstart-mock serve --help' for more information.\n");
        }

        // ── 5. Synopsis ───────────────────────────────────────────────────────

        @Test void aSynopsisReplacesTheUsageLine() {
            Run run = cli(XWEB, r -> r.extraCommand("serve", "Starts the web server", "xweb serve [--port <port>]",
                    "Options:\n  --port <port>  The port"), "help", "serve");
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).isEqualTo("Usage: xweb serve [--port <port>]\nStarts the web server\n\nOptions:\n"
                    + "  --port <port>  The port\n");
        }

        @Test void aUsageTextThatStartsWithUsageIsTheWholeHelp() {
            Run run = cli(XWEB, r -> r.extraCommand("serve", "Starts the web server",
                    "Usage: xweb serve [--port <port>]\n\nServes the tree at http://localhost:<port>/."), "serve", "-h");
            assertThat(run.out()).isEqualTo("Usage: xweb serve [--port <port>]\n\nServes the tree at "
                    + "http://localhost:<port>/.\n");
            // the description is the root's listing's
            assertThat(RoundFourFeedbackTest.flat(cli(XWEB, r -> r.extraCommand("serve", "Starts the web server",
                    "Usage: xweb serve"), "--help").out())).contains("serve Starts the web server");
        }
    }

    // ── 6. The epilogue as given ──────────────────────────────────────────────

    @Test void theEpilogueIsNotWrapped() {
        String epilogue = "Environment:\n  XWEB_HOME     where xweb keeps its state; default ~/.xweb, which is created "
                + "on the first start if it is missing\n    (indented continuation)";
        Run run = cli(XWEB, r -> r.epilogue(epilogue), "--help");
        assertThat(run.out()).endsWith("\n\n" + epilogue + "\n");
    }

    // ── 8. Jetty's refusals as JSON ───────────────────────────────────────────

    @Test void aBadHostHeaderIsAJsonError() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new RoundNineFeedbackTest.Executor()).start(LOOPBACK, 0);
        try {
            var response = raw(server.port(), "GET", "/openapi.json", null, "Host", "a\"b:1");
            assertThat(response.status()).isEqualTo(400);
            assertThat(response.headers().get("content-type")).startsWith("application/json");
            assertThat(response.body()).startsWith("{\"code\":\"BAD_REQUEST\",\"message\":\"The Host header is no host "
                    + "name or address with a port");
        } finally {
            server.stop();
        }
        var mcp = new com.calpano.uniapi.adapter.mcp.McpStreamableServer(new RoundNineFeedbackTest.Executor())
                .start(LOOPBACK, 0);
        try {
            var response = raw(mcp.port(), "POST", "/mcp", "{}", "Host", "a\"b:1", "Content-Type", "application/json");
            assertThat(response.status()).isEqualTo(400);
            // round 14: in a JSON-RPC envelope, as MCP's other refusals (was the REST body)
            assertThat(response.body()).startsWith("{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32600");
        } finally {
            mcp.stop();
        }
    }
}
