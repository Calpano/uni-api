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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundNineFeedbackTest.raw;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.*;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-14 feedback, decided 2026-12-11: the hint for surplus words is made safe before it is made helpful. A wrong
 * hint is a functional bug (agents run it, writes among them); a missing one is cosmetic. The table holds every
 * repro of round 13 and round 14 and what each is told now. Also: options in declaration order in help, the whole
 * corrected line as the hint, a usage error at the root and with a suggestion, an extra command's help wrapped, Jetty's
 * refusals without Jetty's words, MCP's in JSON-RPC.
 */
class RoundFourteenFeedbackTest {

    // ── The downstream operations of round 14, modelled as they declare them ──

    /** adir with results, so that --format json|text exists: listDir, reviewNotes, findFiles, reviewMark. */
    static final ApiDefinition ADIR14 = api("adir", "1")
            .operation(operation("listDir")
                    .param(single("path", stringType().notBlank().build()).shortAlias("p").required(true).build())
                    .param(single("root", stringType().build()).shortAlias("r").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("reviewNotes")
                    .param(single("root", stringType().notBlank().build()).shortAlias("r").required(true).build())
                    .param(single("reviewType", stringType().build()).shortAlias("t").defaultValue("review").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static final ParameterType PRIORITY = stringType().enumValues("next", "later", "now").caseInsensitive()
            .defaultValue("next").build();

    /** shannon: send_message, broadcast_message, channel_publish; priority is an enum with a default. */
    static final ApiDefinition SHANNON14 = api("shannon", "1")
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
                    .param(single("channel", stringType().notBlank().build()).required(true).build())
                    .param(single("text", stringType().notBlank().build()).required(true).build())
                    .param(single("priority", PRIORITY).build())
                    .param(single("sender", stringType().build()).build())
                    .build())
            .build();

    /** backcard: set as round 13 has it; counts, with a defaulted --root and a --state enum. */
    static final ApiDefinition BCARD14 = api("bcard", "1")
            .operation(operation("set")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(single("id", stringType().notBlank().build()).shortAlias("i").required(true).build())
                    .param(single("key", stringType().notBlank().build()).shortAlias("k").required(true).build())
                    .param(single("value", stringType().build()).build())
                    .build())
            .operation(operation("counts")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(single("state", stringType().enumValues("open", "done", "all").build()).shortAlias("s")
                            .build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** kbase-tool: entity as round 13 has it; move; merge with a required list --ids and an optional --versions. */
    static final ApiDefinition KBT14 = api("kbt", "1")
            .operation(operation("entity").param(single("path", stringType().build()).shortAlias("p").build())
                    .param(single("graph", stringType().build()).shortAlias("g").required(true).build())
                    .param(single("kind", KIND).shortAlias("k").required(true).build())
                    .param(single("id", stringType().build()).shortAlias("i").build())
                    .param(single("index", integerType().minValue(0).build()).shortAlias("x").build())
                    .build())
            .operation(operation("move").param(single("path", stringType().build()).shortAlias("p").build())
                    .param(single("graph", stringType().build()).shortAlias("g").required(true).build())
                    .param(single("id", stringType().build()).shortAlias("i").required(true).build())
                    .param(single("into", stringType().build()).build())
                    .build())
            .operation(operation("merge").param(single("path", stringType().build()).shortAlias("p").build())
                    .param(single("graph", stringType().build()).shortAlias("g").required(true).build())
                    .param(list("ids", stringType().build()).required(true).build())
                    .param(single("into", stringType().build()).required(true).build())
                    .param(list("versions", stringType().build()).build())
                    .build())
            .build();

    /** xweb: setColor as round 13 has it, autoLayout with a --deep switch and the view options. */
    static final ApiDefinition XWEB14 = api("xweb", "1")
            .operation(operation("setColor")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("id", GIVEN).shortAlias("i").required(true).build())
                    .param(single("color", stringType().enumValues("@red", "@blue", "@red-light", "none", "auto")
                            .caseInsensitive().optionalPrefix("@").synonym("transparent", "none").build())
                            .shortAlias("c").required(true).build())
                    .param(single("deep", booleanType()).shortAlias("d").defaultValue(false).build())
                    .params(view())
                    .build())
            .operation(operation("autoLayout")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("id", GIVEN).shortAlias("i").required(true).build())
                    .param(single("deep", booleanType()).defaultValue(false).build())
                    .params(view())
                    .build())
            .build();

    // ── 1–6. The table: every repro of round 13 and 14, and what it is told ──

    static Stream<Case> cases() {
        return Stream.of(
                // ── round 14: format words go to --format or nowhere
                // round 15: the missing --path takes json as well, so --format json is a guess: no hint
                c("adir", ADIR14, "listDir T json", null, "!--root json", "!--path T", "--path: is required",
                        "\"json\": is not expected; listDir takes no positional arguments"),
                c("adir", ADIR14, "reviewNotes -r T json", null /* round 16: was "--format json" */, "!--reviewType"),
                c("adir", ADIR14, "reviewNotes -r T JSON", null /* round 16: was "--format json" */),
                c("adir", ADIR14, "reviewNotes -r T --format text json", null),
                // ── round 14: misspelt enum values go to the enum or nowhere
                c("shannon", SHANNON14, "send_message bob hello nwo", null /* round 16: was "--priority now" */, "!--from_name",
                        "--target: is required", "--text: is required"),
                c("shannon", SHANNON14, "send_message bob hello urgent", null, "!--from_name"),
                c("shannon", SHANNON14, "send_message bob hello high", null, "!--from_name"),
                c("shannon", SHANNON14, "broadcast_message hello nwo", null /* round 16: was "--priority now" */, "!--from_name"),
                c("shannon", SHANNON14, "channel_publish general hello urgent", null, "!--sender"),
                c("bcard", BCARD14, "counts opne", null /* round 16: was "--state open" */, "!--root"),
                c("bcard", BCARD14, "counts open", "--state open"),
                // ── round 14: a forgotten required option is a reading too
                c("bcard", BCARD14, "set ISSUES.adoc#bar done", null, "!--key done", "--id: is required",
                        "--key: is required"),
                c("kbt", KBT14, "entity -k node Alice", null, "!--graph Alice", "--graph: is required"),
                c("kbt", KBT14, "entity node Alice", null, "!--graph Alice", "!--id Alice"),
                c("kbt", KBT14, "move Alice legacy", null),
                // ── round 14: true, false and a boolean's name go to no text option
                c("xweb", XWEB14, "setColor -r T -i D red true", null /* round 16: was "--color red" */, "!--focus"),
                c("xweb", XWEB14, "setColor -r T -i D red deep", null /* round 16: was "--color red | --deep" */, "!--focus",
                        "!did you mean --deep"),
                c("xweb", XWEB14, "setColor -r T -i D -c red deep", null /* round 16: was "--deep" */),
                c("xweb", XWEB14, "autoLayout -r T D true", null, "!--focus", "--id: is required"),
                // ── round 14: a list option may take several of the words
                c("kbt", KBT14, "merge -g people Alice Bob --into Alice", null, "!--versions"),
                c("kbt", KBT14, "merge -g people Alice Bob", null, "!--into Bob"),
                // ── round 14: two words for text options in either order, one of them optional: nothing
                c("backstart-mock", BACKSTART, "user max maps", null, "!--tenant"),
                c("backstart-mock", BACKSTART, "grant max maps card-bundle", null, "!--tenant"),

                // ── round 13, still told
                c("adir", ADIR, "reviewMark T a.txt failed", null /* round 16: was "adir reviewMark --root T --coverage a.txt --result failed" */,
                        "!--reviewer"),
                c("adir", ADIR, "reviewMark -r T -c a.txt failed", null /* round 16: was "--result failed" */),
                c("adir", ADIR, "reviewMark -r T -c a.txt FAIL", null /* round 16: was "--result FAIL" */),
                c("adir", ADIR, "reviewMark -r T -c a.txt fail", null /* round 16: was "--result fail" */),
                c("adir", ADIR, "findFiles T Invoice 5", null /* round 16: was "adir findFiles --root T --query Invoice --limit 5" */),
                c("adir", ADIR, "findFiles T *.adoc 10", null /* round 16: was "adir findFiles --root T --query '*.adoc' --limit 10" */),
                c("adir", ADIR, "findFiles -r T Invoice 5", null /* round 16: was "adir findFiles -r T --query Invoice --limit 5" */),
                c("adir", ADIR, "findFiles T Invoice --wait", "adir findFiles --root T --query Invoice --wait"),
                c("adir", ADIR, "findFiles T Invoice", "adir findFiles --root T --query Invoice"),
                c("xweb", XWEB, "readTree 1 target/r13/tree", null /* round 16: was "xweb readTree --path target/r13/tree --depth 1" */,
                        "!--path 1"),
                c("xweb", XWEB, "readTree target/r13/tree 1", null /* round 16: was "xweb readTree --path target/r13/tree --depth 1" */),
                c("xweb", XWEB, "readTree -p target/r13/tree 1", null /* round 16: was "--depth 1" */),
                c("xweb", XWEB, "readTree 1 target/r13/tree extra", null /* round 16: was "--path target/r13/tree" */, "!--path 1"),
                c("xweb", XWEB, "setColor R n1 red", null /* round 16: was "xweb setColor --root R --id n1 --color red" */),
                c("xweb", XWEB, "place R n1 1 2 3 4", null /* round 16: was "xweb place --root R --id n1 --x 1 --y 2 --w 3 --h 4" */),
                c("shannon", SHANNON, "send_message bob hello now",
                        null /* round 16: was "shannon send_message --target bob --text hello --priority now" */),
                c("bcard", ISSUES, "issue -r D nosuch", null /* round 16: was "--id nosuch" */),
                c("bcard", ISSUES, "issues D", "--repo D"),

                // ── round 13, no hint then and none now
                c("adir", ADIR, "reviewMark tree a.txt failed max", null, "!--reviewer failed",
                        "--root: is required", "--coverage: is required"),
                c("adir", ADIR, "reviewMark -r T -c a.txt max", null),
                c("adir", ADIR, "reviewMark -r T failed", null, "--coverage: is required"),
                c("backstart-mock", BACKSTART, "revoke maps max", null, "--plan: is required",
                        "--username: is required"),
                c("backstart-mock", BACKSTART, "grant max pro 2", null),
                c("backstart-mock", BACKSTART, "user max", null, "--username: is required"),
                c("backstart-mock", BACKSTART, "app-token cli", null),
                c("backstart-mock", BACKSTART, "put-user max {\"a\":1}", null),
                c("kbt", KBT, "entity people node", null, "!--path people"),
                c("kbt", KBT, "split G n1 n2", null),
                c("kbt", KBT, "search Alice node", null),
                c("xweb", XWEB, "readTree a b", null, "--path: is required"),
                c("xweb", XWEB, "place R n1 1 2 3", null),
                c("shannon", SHANNON, "send_message bob", null),
                c("bcard", ISSUES, "issue -r D nosuch junk", null, "--id: is required"),
                c("bcard", ISSUES, "issues 5", null),
                c("cardui", CARDUI, "cards r 1", null),
                c("cardui", CARDUI, "cards -i r 1", null),

                // ── round 13, told then, no longer: a text option that is optional takes one of the words, or a
                // required one may have been forgotten, so the order is a guess
                c("adir", ADIR, "reviewMark -r T -c a.txt max note", null, "!--reviewer max"),
                c("adir", ADIR, "reviewMark -r T a.txt", null, "--coverage: is required"),
                c("adir", ADIR, "listDir docs", null, "--path: is required"),
                c("adir", ADIR, "listDir docs T", null, "!--root T"),
                c("backstart-mock", BACKSTART, "revoke maps max card-bundle", null, "!--tenant maps"),
                c("backstart-mock", BACKSTART, "grant maps max pro 2", null, "!--tenant maps"),
                c("backstart-mock", BACKSTART, "user maps max", null, "!--tenant maps"),
                c("backstart-mock", BACKSTART, "app-token maps cli", null, "!--tenant maps"),
                c("backstart-mock", BACKSTART, "put-user maps max {\"a\":1}", null, "!--tenant maps"),
                c("kbt", KBT, "entity D people node Alice", null, "!--path D"),
                c("bcard", BCARD, "set abc status open", null, "!--value open", "--id: is required"),
                c("bcard", BCARD, "set --id abc status open", null, "!--value open", "--key: is required"),
                c("shannon", SHANNON, "send_message bob hello", null, "--text: is required"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void surplusWords(Case c) {
        Run run = cli(c.api(), words(c.line()));
        int bad = c.api().errors().stream().filter(e -> e.code().equals("BAD_ARGUMENT")).findFirst()
                .map(e -> e.resolvedExitCode()).orElse(StandardErrors.BAD_ARGUMENT.resolvedExitCode());
        assertThat(run.exit()).isEqualTo(bad);
        if (c.hint() == null) assertThat(run.err()).doesNotContain("did you mean");
        else {
            // several hints, one per word, are separated by " | "
            String[] hints = c.hint().split(" \\| ");
            for (String hint : hints) assertThat(run.err()).contains("; did you mean " + hint + "?");
            assertThat(run.err().split("did you mean", -1)).hasLength(hints.length + 1);
        }
        for (String also : c.also()) {
            if (also.startsWith("!")) assertThat(run.err()).doesNotContain(also.substring(1));
            else assertThat(run.err()).contains(also);
        }
    }

    /** The hint of several words is the whole line: the user's own options kept, the words replaced. */
    @Test void theHintIsTheWholeLine() {
        // round 16: the words go to the missing options only, so not with the 10 for --limit any more
        Run run = cli(ADIR, "findFiles", "--wait", "T", "*.adoc");
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: \"T\": is not expected; findFiles takes no positional "
                + "arguments; did you mean adir findFiles --wait --root T --query '*.adoc'?\n"
                + "Try 'adir findFiles --help' for more information.\n");
    }

    // ── 7. Help lists the options in declaration order ────────────────────────

    @Test void helpListsOptionsInDeclarationOrder() {
        String out = cli(BACKSTART, "grant", "--help").out();
        String usage = out.substring(0, out.indexOf('\n'));
        assertThat(usage).isEqualTo("Usage: backstart-mock grant [-hV] [-t=<text>] -u=<text> --plan=<text> [-q=<int>]");
        String help = out.substring(out.indexOf('\n'));
        assertThat(help.indexOf("--tenant")).isLessThan(help.indexOf("--username"));
        assertThat(help.indexOf("--username")).isLessThan(help.indexOf("--plan"));
        assertThat(help.indexOf("--plan")).isLessThan(help.indexOf("--quantity"));
    }

    // ── 8. Usage errors for handlers ──────────────────────────────────────────

    @Nested
    class UsageErrors {
        @Test void atTheRoot() {
            UniApiCliRunner[] runner = new UniApiCliRunner[1];
            Run run = cli(BACKSTART, r -> {
                runner[0] = r;
                r.extraCommand("serve", "Starts", (args, out, err) -> runner[0].usageError(null, "no config found"));
            }, "serve");
            assertThat(run.exit()).isEqualTo(3);
            assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: no config found\n"
                    + "Try 'backstart-mock --help' for more information.\n");
        }

        @Test void anUnknownOptionWithASuggestion() {
            UniApiCliRunner[] runner = new UniApiCliRunner[1];
            Run run = cli(XWEB, r -> {
                runner[0] = r;
                r.extraCommand("serve", "Starts", (args, out, err) ->
                        runner[0].usageError("serve", args.get(0), List.of("--port", "--host", "--allow-host")));
            }, "serve", "--prot", "1");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: --prot: is not a parameter of serve; did you mean "
                    + "--port? the options are --port, --host, --allow-host\n"
                    + "Try 'xweb serve --help' for more information.\n");
            Run word = cli(XWEB, r -> {
                runner[0] = r;
                r.extraCommand("serve", "Starts", (args, out, err) ->
                        runner[0].usageError("serve", args.get(0), List.of("--port")));
            }, "serve", "port");
            assertThat(word.err()).startsWith("Error [BAD_ARGUMENT]: \"port\": is not expected; did you mean --port?\n");
        }
    }

    // ── 9. An extra command's help wraps its description ──────────────────────

    @Test void anExtraCommandsDescriptionIsWrapped() {
        String description = "Starts the web server that serves the tree, the editor and the MCP endpoint on one "
                + "port, and opens the browser unless told not to";
        Run run = cli(XWEB, r -> r.extraCommand("serve", description), "help", "serve");
        assertThat(run.exit()).isEqualTo(0);
        for (String line : run.out().split("\n")) assertThat(line.length()).isAtMost(80);
        assertThat(RoundFourFeedbackTest.flat(run.out())).contains(description);
    }

    // ── 10. Jetty's refusals ──────────────────────────────────────────────────

    @Test void aBadHostHeaderSaysItInItsOwnWords() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new RoundNineFeedbackTest.Executor()).start(LOOPBACK, 0);
        try {
            var response = raw(server.port(), "GET", "/openapi.json", null, "Host", "a\"b:1");
            assertThat(response.status()).isEqualTo(400);
            assertThat(response.body()).isEqualTo("{\"code\":\"BAD_REQUEST\",\"message\":\"The Host header is no host "
                    + "name or address with a port\"}");
        } finally {
            server.stop();
        }
    }

    @Test void mcpAnswersABadHostInJsonRpc() throws Exception {
        var mcp = new com.calpano.uniapi.adapter.mcp.McpStreamableServer(new RoundNineFeedbackTest.Executor())
                .start(LOOPBACK, 0);
        try {
            var response = raw(mcp.port(), "POST", "/mcp", "{}", "Host", "a\"b:1", "Content-Type", "application/json");
            assertThat(response.status()).isEqualTo(400);
            assertThat(response.headers().get("content-type")).startsWith("application/json");
            assertThat(response.body()).isEqualTo("{\"jsonrpc\":\"2.0\",\"id\":null,\"error\":{\"code\":-32600,"
                    + "\"message\":\"The Host header is no host name or address with a port\",\"data\":{\"code\":"
                    + "\"BAD_REQUEST\"}}}");
        } finally {
            mcp.stop();
        }
    }

    @Test void theErrorHandlerTakesABody() {
        var handler = new UniApiRestServer.JsonErrorHandler((status, message) ->
                java.util.Map.of("status", status, "reason", message));
        assertThat(handler).isNotNull();
        // and it can be extended
        assertThat(java.lang.reflect.Modifier.isFinal(UniApiRestServer.JsonErrorHandler.class.getModifiers())).isFalse();
    }
}
