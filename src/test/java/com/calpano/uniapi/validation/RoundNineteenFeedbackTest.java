package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.OperationError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.shell;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.*;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-19 feedback, decided 2026-12-12: {@code -V} with any other word, and {@code -h} followed by a word, are
 * {@code BAD_ARGUMENT} on every command (both ended in exit 0 without doing what was typed); an extra command's
 * {@code -V} is the root's version; the one-letter rule counts a switch for a yes or no, and names no other switch where
 * one with the letter is given; smaller fixes to the wording of unknown options.
 */
class RoundNineteenFeedbackTest {

    // ── The downstream operations of round 19, modelled as they declare them ──

    /** backcard: set with -v for --value; issues with a --status list that splits and a --sort enum. */
    static final ApiDefinition BCARD19 = api("bcard", "1")
            .operation(operation("set")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(single("id", stringType().notBlank().build()).shortAlias("i").required(true).build())
                    .param(single("key", stringType().notBlank().build()).shortAlias("k").required(true).build())
                    .param(single("value", stringType().build()).shortAlias("v").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("issues")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(list("status", stringType().enumValues("open", "done").build()).split(",").build())
                    .param(single("sort", stringType().enumValues("size", "date").build()).build())
                    .param(single("limit", integerType().minValue(1).build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** shannon: send_message with --from_name and --force; channel_delete with --force; mcp, an extra command. */
    static final ApiDefinition SHANNON19 = api("shannon", "1")
            .operation(operation("send_message")
                    .param(single("target", stringType().build()).required(true).build())
                    .param(single("text", stringType().notBlank().build()).required(true).build())
                    .param(single("priority", stringType().enumValues("next", "later", "now").build()).build())
                    .param(single("from_name", stringType().build()).build())
                    .param(flag("force").build())
                    .build())
            .operation(operation("channel_delete")
                    .param(single("channel", stringType().pattern("^[a-z0-9][a-z0-9_-]*$").build()).required(true)
                            .build())
                    .param(flag("force").build())
                    .build())
            .build();

    /** cardui: cards with -d for --depth; layout with --width and --height (no -H); serve, an extra command. */
    static final ApiDefinition CARDUI19 = api("cardui", "1")
            .operation(operation("cards")
                    .param(single("ids", stringType().notBlank().build()).shortAlias("i").required(true).build())
                    .param(single("depth", integerType().minValue(0).defaultValue(0).build()).shortAlias("d").build())
                    .param(single("limit", integerType().minValue(0).build()).shortAlias("l").build())
                    .param(single("fields", stringType().build()).shortAlias("f").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("layout")
                    .param(single("width", integerType().minValue(1).build()).defaultValue(800).build())
                    .param(single("height", integerType().minValue(1).build()).defaultValue(600).build())
                    .build())
            .build();

    /** adir: graphView, concepts, activeFiles, searchItems, itemAbout, each with -H for --hideTypes. */
    static final ApiDefinition ADIR19 = api("adir", "1")
            .operation(operation("graphView")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").build())
                    .param(single("limit", integerType().minValue(1).build()).defaultValue(200).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("concepts")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("query", stringType().build()).shortAlias("q").build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("activeFiles")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").build())
                    .param(single("days", integerType().minValue(1).build()).defaultValue(7).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("searchItems")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("query", GIVEN).shortAlias("q").required(true).build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("itemAbout")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("item", GIVEN).shortAlias("i").required(true).build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").build())
                    .param(single("depth", integerType().minValue(0).build()).defaultValue(1).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** kbase-tool: set with --delete and --dryRun; patch with --dryRun; search with --q and --kind. */
    static final ApiDefinition KBT19 = api("kbt", "1")
            .operation(operation("set").param(single("path", stringType().build()).shortAlias("p").build())
                    .param(single("graph", stringType().build()).shortAlias("g").required(true).build())
                    .param(single("id", stringType().build()).shortAlias("i").required(true).build())
                    .param(single("key", stringType().build()).shortAlias("k").required(true).build())
                    .param(single("value", stringType().build()).build())
                    .param(flag("delete").build())
                    .param(flag("dryRun").build())
                    .build())
            .operation(operation("patch").param(single("path", stringType().build()).shortAlias("p").build())
                    .param(single("graph", stringType().build()).shortAlias("g").required(true).build())
                    .param(single("id", stringType().build()).shortAlias("i").required(true).build())
                    .param(single("json", objectType().build()).required(true).build())
                    .param(flag("dryRun").build())
                    .build())
            .operation(operation("search").param(single("path", stringType().build()).shortAlias("p").build())
                    .param(single("q", stringType().build()).shortAlias("q").build())
                    .param(single("graph", stringType().build()).shortAlias("g").build())
                    .param(single("kind", KIND).shortAlias("k").build())
                    .param(single("limit", integerType().minValue(1).build()).shortAlias("l").defaultValue(20).build())
                    .build())
            .build();

    /** shannon with its mcp server, which takes no arguments; cardui with serve, which the application runs. */
    static Consumer<UniApiCliRunner> shannonExtras() {
        return r -> r.extraCommand("mcp", "Runs the MCP server on stdio", args -> 0).takesNoArguments("mcp");
    }

    static Consumer<UniApiCliRunner> carduiExtras() {
        return r -> r.extraCommand("serve", "Starts the web UI");
    }

    /** Two operations: -D is --debug in one; the other has --dryRun without an alias. */
    static final ApiDefinition ALIAS19 = api("t", "1")
            .operation(operation("run").param(flag("debug").shortAlias("D").build()).build())
            .operation(operation("apply").param(flag("dryRun").build()).build())
            .build();

    static final String VERSION = "shows the version and takes no other words: ";
    static final String HELP = "shows help and takes no other words: ";

    // ── 1. The table ──────────────────────────────────────────────────────────

    static Stream<Case> round19() {
        return Stream.of(
                // -V with any other word: printed the version, exit 0, and did nothing
                c("bcard", BCARD19, "set -i X -k prio -V", null, "-V " + VERSION + "bcard -V"),
                c("bcard", BCARD19, "set -i X -k prio -v B -V", null, "-V " + VERSION + "bcard -V"),
                c("bcard", BCARD19, "set -i X -k prio -V B", "-v (--value)"),
                c("bcard", BCARD19, "set -i X -k prio --version", null, "--version " + VERSION + "bcard --version"),
                c("bcard", BCARD19, "-V set -i X -k prio", null, "-V " + VERSION + "bcard -V"),
                c("shannon", SHANNON19, "send_message --target bob --text hi -V", null, "-V " + VERSION + "shannon -V"),
                c("shannon", SHANNON19, "channel_delete --channel general -V", null, "-V " + VERSION),
                c("cardui", CARDUI19, "cards -i r -f title -V", null, "-V " + VERSION + "cardui -V"),
                c("kbt", KBT19, "patch -g G -i X --json {} -V", null, "-V " + VERSION + "kbt -V"),
                // -h followed by a word, on every command: printed the help, exit 0, and did nothing
                c("backstart-mock", BACKSTART, "grant -t maps -u max --plan pro -h 2", null,
                        "-h " + HELP + "backstart-mock grant -h"),
                c("backstart-mock", BACKSTART, "user -t maps -h max", null, "-h " + HELP + "backstart-mock user -h"),
                c("xweb", RoundEighteenFeedbackTest.XWEB18, "setColor -r R -i n1 -c red -h red", null,
                        "-h " + HELP + "xweb setColor -h"),
                c("kbt", KBT19, "search -g G -h node", null, "-h " + HELP + "kbt search -h"),
                c("cardui", CARDUI19, "layout -h 600", null, "-h " + HELP + "cardui layout -h"),
                c("bcard", BCARD19, "set -i X -k prio --help=java", null, "--help " + HELP + "bcard set --help",
                        "!--help=false"),
                // -H only where nothing else takes the word
                c("adir", ADIR19, "graphView -r T -h 20", null, "-h " + HELP + "adir graphView -h"),
                c("adir", ADIR19, "graphView -r T -h java", "-H (--hideTypes)"),
                c("adir", ADIR19, "concepts -r T -h java", null),
                c("adir", ADIR19, "activeFiles -r T -h adoc", "-H (--hideTypes)"),
                c("adir", ADIR19, "activeFiles -r T -h 3", null),
                c("adir", ADIR19, "searchItems -r T -q x -h java", "-H (--hideTypes)"),
                c("adir", ADIR19, "searchItems -r T -h java", null),
                c("adir", ADIR19, "itemAbout -r T -i X -h java", "-H (--hideTypes)"),
                c("adir", ADIR19, "itemAbout -r T -i X -H a -h java", null),
                c("adir", ADIR19, "itemAbout -r T -i X -h json", null),
                // the one-letter rule: a yes or no counts the switches; a switch with the letter given
                c("shannon", SHANNON19, "send_message --target bob --text hi -f yes", null),
                c("shannon", SHANNON19, "send_message --target bob --text hi -f Bob", "--from_name"),
                c("shannon", SHANNON19, "send_message --target bob --text hi -f", "--force"),
                c("shannon", SHANNON19, "channel_delete --channel general -f yes", "--force"),
                c("kbt", KBT19, "set -g G -i X -k K -d --dryRun=false", null),
                c("kbt", KBT19, "set -g G -i X -k K --dryRun -d", null),
                c("kbt", KBT19, "patch -g G -i X --json {} -d", "--dryRun"),
                // a list that splits, item by item
                c("bcard", BCARD19, "issues -s done,open", "--status"),
                c("bcard", BCARD19, "issues -s done,nosuch", null),
                // another operation's alias, in either case
                c("t", ALIAS19, "apply -d", null),
                // one-letter option names
                c("kbt", KBT19, "search -Q x", "-q (--q)", "!did you mean --q"),
                c("xweb", RoundEighteenFeedbackTest.XWEB18, "place -r R -i n1 -X 1 -y 2 -w 3 --h 4", "-x (--x)"),
                // the root's unknown option, worded as a command's; since round 21 -v alone, where no option of the
                // API is v, is told -V (--version)
                c("cardui", CARDUI19, "-v", "-V (--version)", "-v: is not a parameter of cardui; did you mean "
                        + "-V (--version)? the options are --help, --version"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("round19")
    void table(Case c) {
        Run run = cli(c.api(), shell(c.line()));
        int bad = c.api().errors().stream().filter(e -> e.code().equals("BAD_ARGUMENT")).findFirst()
                .map(OperationError::resolvedExitCode).orElse(StandardErrors.BAD_ARGUMENT.resolvedExitCode());
        assertThat(run.exit()).isEqualTo(bad);
        assertThat(run.out()).isEmpty();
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

    // ── 2. -h at the end, or before an option, is help ───────────────────────

    @Test void dashHAloneIsHelp() {
        for (String line : List.of("layout -h", "layout -h --width 3", "layout --width 3 -h", "layout --help")) {
            Run run = cli(CARDUI19, shell(line));
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).contains("Usage: cardui layout");
        }
        assertThat(cli(BACKSTART, shell("grant -t maps -u max --plan pro -h")).exit()).isEqualTo(0);
    }

    // ── 3. -depth where -d is --depth ────────────────────────────────────────

    @Test void anOptionsNameAfterOneDash() {
        Run run = cli(CARDUI19, shell("cards -i r -depth 2"));
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: -depth: did you mean --depth?\n"
                + "Try 'cardui cards --help' for more information.\n");
        // a value attached to -d as picocli takes it is as before; round 20: a misspelt name, which -d does not take,
        // is told as --dpth is (was --depth: must be an integer, got "pth")
        assertThat(cli(CARDUI19, shell("cards -i r -d2")).exit()).isEqualTo(0);
        assertThat(cli(CARDUI19, shell("cards -i r -dpth 2")).err()).contains("-dpth: did you mean --depth?");
        assertThat(cli(CARDUI19, shell("cards -i r -dxyz 2")).err()).doesNotContain("did you mean");
    }

    // ── 4. An extra command's -V ─────────────────────────────────────────────

    @Test void extraCommandVersion() {
        java.util.concurrent.atomic.AtomicBoolean ran = new java.util.concurrent.atomic.AtomicBoolean();
        Consumer<UniApiCliRunner> shannon = r -> r.extraCommand("mcp", "Runs the MCP server", args -> {
            ran.set(true);
            return 0;
        }).takesNoArguments("mcp");
        for (String v : List.of("-V", "--version")) {
            Run mcp = cli(SHANNON19, shannon, "mcp", v);
            assertThat(mcp.exit()).isEqualTo(0);
            assertThat(mcp.out()).isEqualTo("shannon 1\n");
            Run serve = cli(CARDUI19, carduiExtras(), "serve", v);
            assertThat(serve.exit()).isEqualTo(0);
            assertThat(serve.out()).isEqualTo("cardui 1\n");
            assertThat(serve.err()).isEmpty();
        }
        assertThat(ran.get()).isFalse();
        Run more = cli(CARDUI19, carduiExtras(), "serve", "--port", "1", "-V");
        assertThat(more.exit()).isEqualTo(2);
        assertThat(more.err()).isEqualTo("Error [BAD_ARGUMENT]: -V " + VERSION + "cardui -V\n"
                + "Try 'cardui serve --help' for more information.\n");
        assertThat(cli(SHANNON19, shannon, "mcp", "x", "-V").exit()).isEqualTo(2);
        assertThat(ran.get()).isFalse();
        // round 20: a handler that takes words is not called either; -V with other words is BAD_ARGUMENT (round 19
        // gave the handler "--port 1 -V")
        java.util.List<String> got = new java.util.ArrayList<>();
        Run handled = cli(CARDUI19, r -> r.extraCommand("serve", "Serves", args -> {
            got.addAll(args);
            return 0;
        }), "serve", "--port", "1", "-V");
        assertThat(handled.exit()).isEqualTo(2);
        assertThat(handled.err()).startsWith("Error [BAD_ARGUMENT]: -V " + VERSION + "cardui -V");
        assertThat(got).isEmpty();
    }

    // ── 5. help <cmd> -V ─────────────────────────────────────────────────────

    @Test void helpWithVersion() {
        for (String line : List.of("help set -V", "help -V", "help set --version")) {
            Run run = cli(BCARD19, shell(line));
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.out()).isEmpty();
            assertThat(run.err()).contains(VERSION + "bcard ");
        }
        assertThat(cli(BCARD19, "help", "set").exit()).isEqualTo(0);
    }

    // ── 6. version(Supplier) ─────────────────────────────────────────────────

    @Test void versionHook() {
        Consumer<UniApiCliRunner> hook = r -> r.version(() -> "xweb 2.1 (uni-api 2.1.0)")
                .extraCommand("serve", "Serves");
        for (String line : List.of("-V", "--version", "view -V", "registered -V", "registered list --version",
                "serve -V")) {
            Run run = cli(RoundEighteenFeedbackTest.XWEB18, hook, shell(line));
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).isEqualTo("xweb 2.1 (uni-api 2.1.0)\n");
        }
        Run lines = cli(RoundEighteenFeedbackTest.XWEB18, r -> r.version(() -> "xweb 2.1\nbuilt today"), "-V");
        assertThat(lines.out()).isEqualTo("xweb 2.1\nbuilt today\n");
        assertThat(cli(RoundEighteenFeedbackTest.XWEB18, r -> r.version(null), "-V").out()).isEqualTo("xweb 1\n");
    }

    // ── 7. The rounds before ─────────────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @MethodSource("com.calpano.uniapi.validation.RoundEighteenFeedbackTest#cases")
    void earlierRounds(Case c) {
        Run run = cli(c.api(), shell(c.line()));
        int bad = c.api().errors().stream().filter(e -> e.code().equals("BAD_ARGUMENT")).findFirst()
                .map(OperationError::resolvedExitCode).orElse(StandardErrors.BAD_ARGUMENT.resolvedExitCode());
        assertThat(run.exit()).isEqualTo(bad);
        if (c.hint() == null) assertThat(run.err()).doesNotContain("did you mean");
        else assertThat(run.err()).contains("; did you mean " + c.hint() + "?");
    }
}
