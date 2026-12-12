package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.OperationError;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.shell;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.*;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-20 feedback, decided 2026-12-12: a command line must never exit 0 without doing what was typed, so help and the
 * version are given only where they are all that was asked. One check, before parsing, the same on the root, a group,
 * an operation, {@code help <command>} and an extra command (with or without a handler), and public as
 * {@link UniApiCliRunner#helpOrVersionMisuse}; every spelling ({@code -hq}, {@code -Vo}, {@code -h=x}, {@code -V=x},
 * {@code -h2}). {@code -h <command>} on the root or a group is that command's help. A value attached with {@code =}
 * (or to a short option) is the value, even where it starts with {@code -}.
 */
class RoundTwentyFeedbackTest {

    static final ApiDefinition ADIR = RoundThirteenFeedbackTest.ADIR;
    static final ApiDefinition KBT = RoundNineteenFeedbackTest.KBT19;
    static final ApiDefinition XWEB = RoundEighteenFeedbackTest.XWEB18;
    static final ApiDefinition SHANNON = RoundNineteenFeedbackTest.SHANNON19;
    static final ApiDefinition CARDUI = RoundNineteenFeedbackTest.CARDUI19;
    static final ApiDefinition BCARD = RoundNineteenFeedbackTest.BCARD19;

    /** The real xweb's letters: -c is --call in cancel, -l --lines in log; completePath has -q and -n. */
    static final ApiDefinition XWEB20 = api("xweb", "1")
            .operation(operation("setColor")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("id", GIVEN).shortAlias("i").required(true).build())
                    .param(single("color", stringType().enumValues("red", "blue").build()).shortAlias("c")
                            .required(true).build())
                    .build())
            .operation(operation("setLayout")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("id", GIVEN).shortAlias("i").required(true).build())
                    .param(single("layout", stringType().enumValues("grid", "tree").build()).shortAlias("l")
                            .required(true).build())
                    .build())
            .operation(operation("cancel").param(single("call", stringType().build()).shortAlias("c").required(true)
                    .build()).build())
            .operation(operation("log").param(single("lines", stringType().build()).shortAlias("l").required(true)
                    .build()).build())
            .operation(operation("completePath")
                    .param(single("query", stringType().build()).shortAlias("q").required(true).build())
                    .param(single("limit", integerType().minValue(1).build()).shortAlias("n").defaultValue(40).build())
                    .build())
            .build();

    static final String VERSION = "shows the version and takes no other words: ";
    static final String HELP = "shows help and takes no other words: ";

    // ── 1. Help and version with other words: BAD_ARGUMENT, nothing on standard output ──

    static Stream<Case> refused() {
        return Stream.of(
                // adir
                c("adir", ADIR, "reviewMark -r T -c a.txt -Vo failed", null, "-V " + VERSION + "adir -V"),
                c("adir", ADIR, "reviewMark -r T -c a.txt -o failed -Vn fix", null, "-V " + VERSION + "adir -V"),
                c("adir", ADIR, "listDir -p T -V=true", null, "-V " + VERSION + "adir -V", "!=false"),
                c("adir", ADIR, "-V=true listDir", null, "-V " + VERSION + "adir -V", "Try 'adir --help'"),
                c("adir", ADIR, "--help=false listDir -p T", null, "--help " + HELP + "adir listDir --help",
                        "!--help=false;", "!give --help"),
                c("adir", ADIR, "-hV listDir -p T", null, "-h " + HELP + "adir listDir -h"),
                // since round 21 worded as help listDir -p T is, with the command's Try line
                c("adir", ADIR, "-h listDir -p T", null, "\"-p\": is not expected; help takes the name of a command "
                        + "only: adir help listDir", "Try 'adir listDir --help'"),
                c("adir", ADIR, "-V listDir", null, "-V " + VERSION + "adir -V"),
                // kbt
                c("kbt", KBT, "search -Vq ana", null, "-V " + VERSION + "kbt -V"),
                c("kbt", KBT, "search -hq ana", null, "-h " + HELP + "kbt search -h"),
                c("kbt", KBT, "search -q ana -hl 5", null, "-h " + HELP + "kbt search -h"),
                c("kbt", KBT, "search -h5", null, "-h " + HELP + "kbt search -h"),
                c("kbt", KBT, "search -hfoo", null, "-h " + HELP + "kbt search -h"),
                c("kbt", KBT, "search -V2", null, "-V " + VERSION + "kbt -V"),
                c("kbt", KBT, "search -h=true", null, "-h " + HELP + "kbt search -h", "!=false"),
                c("kbt", KBT, "search --help=true", null, "--help " + HELP + "kbt search --help", "!=false"),
                c("kbt", KBT, "search --version=false", null, "--version " + VERSION + "kbt --version"),
                c("kbt", KBT, "help search -q x", null, "\"-q\": is not expected; help takes the name of a command only: "
                        + "kbt help search"),
                c("kbt", KBT, "help search -hq", null, "-h " + HELP + "kbt search -h"),
                c("kbt", KBT, "-h=x", null, "-h " + HELP + "kbt -h", "!must be true or false"),
                // xweb: attached digits where the command has an option h
                c("xweb", XWEB, "place -r T -i T/a -x 1 -y 1 -w 3 -h2", null, "the option h is --h: --h 2"),
                c("xweb", XWEB, "place -r T -i T/a -x 1 -y 1 -w 3 -h=2", null, "the option h is --h: --h 2"),
                c("xweb", XWEB, "registered -V list", null, "-V " + VERSION + "xweb -V"),
                c("xweb", XWEB, "help registered -x", null, "help takes the name of a command only: xweb help registered"),
                // backstart-mock: BAD_ARGUMENT exits with 3
                c("backstart-mock", BACKSTART, "grant -t maps -u max --plan pro -hq 2", null,
                        "-h " + HELP + "backstart-mock grant -h"),
                // the hints of rounds 17 to 19 stay; none for a cluster, or a yes or a no after =
                c("adir", RoundNineteenFeedbackTest.ADIR19, "itemAbout -r T -i X -h java", "-H (--hideTypes)"),
                c("adir", RoundNineteenFeedbackTest.ADIR19, "itemAbout -r T -i X -h=java", "-H (--hideTypes)"),
                c("adir", RoundNineteenFeedbackTest.ADIR19, "itemAbout -r T -i X -h=true", null),
                c("adir", RoundNineteenFeedbackTest.ADIR19, "itemAbout -r T -i X -hjava", null),
                c("bcard", BCARD, "set -i X -k prio -V B", "-v (--value)"),
                c("bcard", BCARD, "set -i X -k prio -VB", null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refused")
    void refusedTable(Case c) {
        Run run = cli(c.api(), shell(c.line()));
        int bad = c.api().errors().stream().filter(e -> e.code().equals("BAD_ARGUMENT")).findFirst()
                .map(OperationError::resolvedExitCode).orElse(StandardErrors.BAD_ARGUMENT.resolvedExitCode());
        assertThat(run.exit()).isEqualTo(bad);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: ");
        if (c.hint() == null) assertThat(run.err()).doesNotContain("did you mean");
        else assertThat(run.err()).contains("; did you mean " + c.hint() + "?");
        for (String also : c.also()) {
            if (also.startsWith("!")) assertThat(run.err()).doesNotContain(also.substring(1));
            else assertThat(run.err()).contains(also);
        }
    }

    // ── 2. Help and version alone, or -h last or before an option, or -h <command>: exit 0 ──

    /** A command line and the first line it prints. */
    record Shown(String project, ApiDefinition api, String line, String first) {
        @Override public String toString() {
            return project + " " + line + " → " + first;
        }
    }

    static Stream<Shown> shown() {
        return Stream.of(
                new Shown("adir", ADIR, "-h listDir", "Usage: adir listDir "),
                new Shown("adir", ADIR, "--help listDir", "Usage: adir listDir "),
                new Shown("kbt", KBT, "-h search", "Usage: kbt search "),
                new Shown("backstart-mock", BACKSTART, "-h grant", "Usage: backstart-mock grant "),
                new Shown("shannon", SHANNON, "-h send_message", "Usage: shannon send_message "),
                new Shown("cardui", CARDUI, "-h cards", "Usage: cardui cards "),
                new Shown("xweb", XWEB, "registered -h list", "Usage: xweb registered list "),
                new Shown("xweb", XWEB, "-h registered list", "Usage: xweb registered list "),
                new Shown("kbt", KBT, "search -h", "Usage: kbt search "),
                new Shown("kbt", KBT, "search -q ana -h", "Usage: kbt search "),
                new Shown("kbt", KBT, "search -q ana -h -l 3", "Usage: kbt search "),
                new Shown("kbt", KBT, "help search -h", "Usage: kbt search "),
                new Shown("kbt", KBT, "-h", "Usage: kbt "),
                new Shown("kbt", KBT, "-V", "kbt 1"),
                new Shown("kbt", KBT, "search -V", "kbt 1"),
                new Shown("kbt", KBT, "search --version", "kbt 1"),
                new Shown("xweb", XWEB, "registered list -V", "xweb 1"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("shown")
    void shownTable(Shown s) {
        Run run = cli(s.api(), shell(s.line()));
        assertThat(run.exit()).isEqualTo(0);
        assertThat(run.err()).isEmpty();
        assertThat(run.out()).startsWith(s.first());
    }

    @Test void helpOfAnUnknownCommand() {
        for (String line : List.of("-h nosuch", "--help nosuch")) {
            Run run = cli(ADIR, shell(line));
            assertThat(run.exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
            assertThat(run.err()).startsWith("Error [UNKNOWN_OPERATION]: Unknown operation \"nosuch\"");
        }
        assertThat(cli(XWEB, shell("registered -h nosuch")).err()).startsWith("Error [UNKNOWN_OPERATION]");
        // as help <command> x is
        assertThat(cli(KBT, shell("-h search x")).err()).contains("\"x\": is not expected; help takes the name of a "
                + "command only: kbt help search");
    }

    // ── 3. Extra commands, with or without a handler: the check runs before the handler ──

    @Test void extraCommands() {
        List<List<String>> calls = new ArrayList<>();
        Consumer<UniApiCliRunner> handled = r -> r
                .extraCommand("serve", "Serves", (args, o, e) -> {
                    calls.add(args);
                    return 0;
                })
                .extraCommand("mcp", "Serves MCP", (args, o, e) -> {
                    calls.add(args);
                    return 0;
                }).takesNoArguments("mcp");
        Consumer<UniApiCliRunner> bare = r -> r.extraCommand("serve", "Serves").extraCommand("mcp", "Serves MCP")
                .takesNoArguments("mcp");
        for (Consumer<UniApiCliRunner> extras : List.of(handled, bare)) {
            for (String[] line : List.of(new String[]{"adir", "serve -h 0.0.0.0", "-h " + HELP + "adir serve -h"},
                    new String[]{"kbt", "serve -h 127.0.0.1", "-h " + HELP + "kbt serve -h"},
                    new String[]{"kbt", "mcp -h x", "-h " + HELP + "kbt mcp -h"},
                    new String[]{"kbt", "serve --port 1 -V", "-V " + VERSION + "kbt -V"},
                    new String[]{"kbt", "serve -hq", "-h " + HELP + "kbt serve -h"},
                    new String[]{"kbt", "serve --help=x", "--help " + HELP + "kbt serve --help"},
                    new String[]{"kbt", "-V serve", "-V " + VERSION + "kbt -V"})) {
                Run run = cli(line[0].equals("adir") ? ADIR : KBT, extras, shell(line[1]));
                assertThat(run.exit()).isEqualTo(2);
                assertThat(run.out()).isEmpty();
                assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: " + line[2]);
            }
        }
        assertThat(calls).isEmpty();
        // help alone, last, or before an option is the handler's (or the runner's usage without one)
        assertThat(cli(ADIR, handled, shell("serve --host 0.0.0.0 -h")).exit()).isEqualTo(0);
        assertThat(cli(ADIR, handled, shell("serve -h")).exit()).isEqualTo(0);
        assertThat(cli(ADIR, handled, shell("-h serve")).exit()).isEqualTo(0);
        assertThat(calls).containsExactly(List.of("--host", "0.0.0.0", "-h"), List.of("-h"), List.of("--help"));
        Run usage = cli(ADIR, bare, shell("serve --host 0.0.0.0 -h"));
        assertThat(usage.exit()).isEqualTo(0);
        assertThat(usage.out()).startsWith("Usage: adir serve");
        // after a typed --, -h and -V are the handler's words
        calls.clear();
        assertThat(cli(ADIR, handled, shell("serve -- -V")).exit()).isEqualTo(0);
        assertThat(calls).containsExactly(List.of("--", "-V"));
    }

    // ── 4. The public check, for an application that parses serve or mcp itself ──

    @Test void publicHelper() {
        StringWriter out = new StringWriter(), err = new StringWriter();
        UniApiCliRunner runner = new UniApiCliRunner(new RoundFourFeedbackTest.Recorder(BACKSTART),
                new PrintWriter(out), new PrintWriter(err));
        assertThat(runner.helpOrVersionMisuse("serve", List.of("--port", "8080"))).isEmpty();
        assertThat(runner.helpOrVersionMisuse("serve", List.of("-h"))).isEmpty();
        assertThat(runner.helpOrVersionMisuse("serve", List.of("-V"))).isEmpty();
        assertThat(runner.helpOrVersionMisuse("serve", List.of("--port", "8080", "-h"))).isEmpty();
        assertThat(runner.helpOrVersionMisuse(null, List.of("-h", "grant"))).isEmpty();
        assertThat(err.toString()).isEmpty();
        // backstart-mock declares BAD_ARGUMENT with exit code 3
        assertThat(runner.helpOrVersionMisuse("serve", List.of("-h", "0.0.0.0"))).isEqualTo(Optional.of(3));
        assertThat(err.toString()).isEqualTo("Error [BAD_ARGUMENT]: -h " + HELP + "backstart-mock serve -h\n"
                + "Try 'backstart-mock serve --help' for more information.\n");
        assertThat(runner.helpOrVersionMisuse("grant", List.of("-u", "max", "-hq", "2"))).isEqualTo(Optional.of(3));
        assertThat(runner.helpOrVersionMisuse(null, List.of("-V", "grant"))).isEqualTo(Optional.of(3));
        assertThat(runner.helpOrVersionMisuse("mcp", List.of("-Vx"))).isEqualTo(Optional.of(3));
        assertThat(out.toString()).isEmpty();
    }

    // ── 5. A value attached with = is the value, even one that starts with - ──

    @Test void attachedValues() {
        Map<String, Object> q = recorded(KBT, "search", "--q=-n");
        assertThat(q).containsEntry("q", "-n");
        assertThat(recorded(KBT, "search", "-q-n")).containsEntry("q", "-n");
        assertThat(recorded(KBT, "search", "-q=-n")).containsEntry("q", "-n");
        assertThat(recorded(RoundThirteenFeedbackTest.BCARD, "set", "-i", "X", "-k", "K", "--value=-x"))
                .containsEntry("value", "-x");
        assertThat(recorded(SHANNON, "send_message", "--target", "bob", "--text=-V")).containsEntry("text", "-V");
        assertThat(recorded(SHANNON, "send_message", "--target", "bob", "--text=--help")).containsEntry("text", "--help");
        // a list too
        Map<String, Object> where = recorded(RoundThirteenFeedbackTest.KBT, "search", "--where=-a", "-w-b");
        assertThat(where).containsEntry("where", List.of("-a", "-b"));
        // a word of its own is still refused, with how to give it
        Run run = cli(KBT, "search", "--q", "-n");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("--q: needs a value; to give \"-n\" as its value, write --q=-n");
        // not where the word is an option, or like one
        assertThat(cli(BCARD, "issues", "--status", "--limit", "3").err()).doesNotContain("write --status=");
        assertThat(cli(BCARD, "issues", "--status", "--limt", "3").err()).doesNotContain("write --status=");
    }

    /** The arguments the executor got for a command line that ran. */
    static Map<String, Object> recorded(ApiDefinition def, String... args) {
        RoundFourFeedbackTest.Recorder recorder = new RoundFourFeedbackTest.Recorder(def);
        StringWriter out = new StringWriter(), err = new StringWriter();
        int exit = new UniApiCliRunner(recorder, new PrintWriter(out), new PrintWriter(err)).run(args);
        assertThat(err.toString()).isEmpty();
        assertThat(exit).isEqualTo(0);
        return recorder.calls.get(0);
    }

    // ── 6. -q -h and -q -V: the same error ──

    @Test void helpOrVersionAfterAnOptionWithoutItsValue() {
        for (String word : List.of("-h", "-V", "--help", "--version")) {
            Run run = cli(KBT, "search", "-q", word);
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.out()).isEmpty();
            // since round 21 with how to give the word as the value, which --q takes
            assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --q: needs a value; to give \"" + word
                    + "\" as its value, write --q=" + word + "\n");
        }
    }

    // ── 7. Cosmetic ──

    @Test void anOptionsNameAfterOneDash() {
        // -lim 5, where -l is the number --limit: as -depth (round 19)
        assertThat(cli(KBT, shell("search -lim 5")).err()).startsWith("Error [BAD_ARGUMENT]: -lim: did you mean "
                + "--limit?\n");
        // -dee, where -d is the switch --deep and -e no switch: the word, not -ee
        Run dee = cli(XWEB, shell("setColor -r R -i n1 -c red -dee"));
        assertThat(dee.err()).startsWith("Error [BAD_ARGUMENT]: -dee: did you mean --deep?\n");
        Run dxx = cli(XWEB, shell("setColor -r R -i n1 -c red -dxx"));
        assertThat(dxx.err()).startsWith("Error [BAD_ARGUMENT]: -dxx: is not a parameter of setColor");
        assertThat(dxx.err()).doesNotContain("-xx");
        // what picocli reads as the option's value is as before
        assertThat(cli(CARDUI, shell("cards -i r -d2")).exit()).isEqualTo(0);
        assertThat(cli(CARDUI, shell("cards -ir")).exit()).isEqualTo(0);
    }

    @Test void usageErrorNeverSuggestsTheWordTyped() {
        StringWriter err = new StringWriter();
        UniApiCliRunner runner = new UniApiCliRunner(new RoundFourFeedbackTest.Recorder(KBT),
                new PrintWriter(new StringWriter()), new PrintWriter(err));
        runner.usageError("serve", "--port", List.of("--port", "--host"));
        assertThat(err.toString()).doesNotContain("did you mean --port");
        runner.usageError("serve", "--prot", List.of("--port", "--host"));
        assertThat(err.toString()).contains("did you mean --port?");
    }

    @Test void hintsExamplesHoldOnTheRealXweb() {
        // cancel's -c (--call) and log's -l (--lines) are options setColor and setLayout have not: since round 27
        // they block no hint of the other case (were no hint); the real xweb's API-wide --call still blocks -C
        // (RoundEighteenFeedbackTest)
        assertThat(cli(XWEB20, shell("setColor -r R -i n1 -C red")).err()).contains("did you mean -c (--color)?");
        assertThat(cli(XWEB20, shell("setLayout -r R -i n1 -L grid")).err()).contains("did you mean -l (--layout)?");
        // what the doc shows now
        assertThat(cli(XWEB20, shell("completePath -Q src")).err()).contains("did you mean -q (--query)?");
        assertThat(cli(XWEB20, shell("completePath -q src -N 5")).err()).contains("did you mean -n (--limit)?");
    }

    // ── 8. The rounds before ─────────────────────────────────────────────────

    @ParameterizedTest(name = "{0}")
    @MethodSource("com.calpano.uniapi.validation.RoundNineteenFeedbackTest#round19")
    void round19(Case c) {
        Run run = cli(c.api(), shell(c.line()));
        int bad = c.api().errors().stream().filter(e -> e.code().equals("BAD_ARGUMENT")).findFirst()
                .map(OperationError::resolvedExitCode).orElse(StandardErrors.BAD_ARGUMENT.resolvedExitCode());
        assertThat(run.exit()).isEqualTo(bad);
        if (c.hint() == null) assertThat(run.err()).doesNotContain("did you mean");
        else assertThat(run.err()).contains("; did you mean " + c.hint() + "?");
    }
}
