package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.model.core.ApiDefinition;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.Optional;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.shell;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.*;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-22 feedback, decided 2026-12-12: a hint or note that names an option or a form must be provably right, and
 * following it must work and be what was meant; when unsure, none; a rule is removed rather than patched. The note "a
 * value with spaces must be quoted as one word" after a free-text value is gone, and no hint is given there; the runner's {@code --json} takes
 * {@code =true} and {@code =false} as an operation's switch does; {@code helpOrVersionMisuse} knows {@code help -h
 * <command>}; a whole command line in one word is not told a similar command.
 */
class RoundTwentyTwoFeedbackTest {

    static final String NOTE = "a value with spaces must be quoted as one word";

    static final ApiDefinition BCARD = RoundNineteenFeedbackTest.BCARD19;
    static final ApiDefinition ADIR = RoundThirteenFeedbackTest.ADIR;
    static final ApiDefinition KBT = RoundThirteenFeedbackTest.KBT;
    static final ApiDefinition KBT21 = RoundTwentyOneFeedbackTest.KBT21;

    /** backstart-mock's checkout: a free-text --tenant, an enum --outcome, a number --rate. */
    static final ApiDefinition BACKSTART = api("backstart-mock", "0.1.0")
            .operation(operation("checkout")
                    .param(single("tenant", stringType().build()).shortAlias("t").build())
                    .param(single("outcome", stringType().enumValues("success", "decline", "random").build())
                            .defaultValue("success").build())
                    .param(single("rate", numberType().minValue(0).maxValue(1).build()).build())
                    .build())
            .build();

    /** The real cardui (2026-12-12): layout has -v for --view, so the API has a -v. */
    static final ApiDefinition CARDUI = api("cardui", "1")
            .operation(operation("cards")
                    .param(single("ids", stringType().notBlank().build()).shortAlias("i").required(true).build())
                    .param(single("fields", stringType().build()).shortAlias("f").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("layout")
                    .param(single("view", stringType().build()).shortAlias("v").build())
                    .param(single("width", integerType().minValue(1).build()).defaultValue(800).build())
                    .build())
            .build();

    static Run run(ApiDefinition def, String line) {
        return cli(def, shell(line));
    }

    /** No note, and no option hint: a word after a free-text value may be its rest or meant for another option. */
    static void noNote(Run run) {
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).doesNotContain(NOTE);
        assertThat(run.err()).doesNotContain("quoted");
        assertThat(run.err()).doesNotContain("did you mean");
    }

    // ── 1. No note after a free-text value ───────────────────────────────────

    @Test void bcardSetKeyThenAWord() {
        // following the note wrote --key 'prio B', a junk line; -v B was meant
        Run run = run(BCARD, "set -i X -k prio B");
        noNote(run);
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: \"B\": is not expected; set takes no positional "
                + "arguments\nTry 'bcard set --help' for more information.\n");
        assertThat(RoundTwentyFeedbackTest.recorded(BCARD, shell("set -i X -k prio -v B"))).containsEntry("value", "B");
    }

    @Test void adirReviewMarkCoverageThenAVerdict() {
        // following the note recorded a verdict on the file "a.txt ok"; -o ok was meant, but after a free-text value
        // no option is told (--text hi now → --priority now was wrong in round 16)
        Run run = run(ADIR, "reviewMark -r T -c a.txt ok");
        noNote(run);
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: \"ok\": is not expected; reviewMark takes no "
                + "positional arguments\nTry 'adir reviewMark --help' for more information.\n");
        assertThat(RoundTwentyFeedbackTest.recorded(ADIR, shell("reviewMark -r T -c a.txt --result ok")))
                .containsEntry("coverage", "a.txt");
        assertThat(run(ADIR, "reviewMark -r T -c a.txt -o ok").exit()).isEqualTo(0);
    }

    @Test void backstartCheckoutTenantThenTwoWords() {
        // --outcome random was meant; two words: no one-word hint, no line (nothing is missing)
        Run run = run(BACKSTART, "checkout -t demo random 0.5");
        noNote(run);
        assertThat(run.err()).doesNotContain("did you mean");
        assertThat(run.err()).contains("\"random\": is not expected; checkout takes no positional arguments\n");
        assertThat(run.err()).contains("\"0.5\": is not expected; checkout takes no positional arguments\n");
        assertThat(run(BACKSTART, "checkout -t demo --outcome random --rate 0.5").exit()).isEqualTo(0);
    }

    @Test void kbtSearchQueryThenAKind() {
        // --kind node was meant; after a free-text value no option is told
        Run run = run(KBT, "search -q Alice node");
        noNote(run);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: \"node\": is not expected; search takes no positional "
                + "arguments\n");
        assertThat(RoundTwentyFeedbackTest.recorded(KBT, shell("search -q Alice --kind node")))
                .containsEntry("kind", "node");
    }

    @Test void adirFindFilesRootThenTheQuery() {
        // following the note searched the root "T a", NOT_FOUND; --root is free text, so a follows a free-text value:
        // no hint, and --query: is required
        Run run = run(ADIR, "findFiles -r T a");
        noNote(run);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: 2 invalid arguments:\n\"a\": is not expected; findFiles "
                + "takes no positional arguments\n--query: is required\n");
        // where no free-text value comes before, the line rule as before
        assertThat(run(ADIR, "findFiles T a").err()).contains("did you mean adir findFiles --root T --query a?");
        assertThat(RoundTwentyFeedbackTest.recorded(ADIR, shell("findFiles -r T --query a")))
                .containsEntry("root", "T");
    }

    @Test void noHintAfterAFreeTextValue() {
        // rounds 16 and 17: these hints were wrong where the word was the rest of the value
        noNote(run(RoundFifteenFeedbackTest.SHANNON15, "send_message --target bob --text hi now"));
        noNote(run(ADIR, "reviewMark -r T -c a.txt failed"));
        // the same word not after a free-text value: the one-word rule as before
        assertThat(run(KBT, "search node").err()).contains("did you mean --kind node?");
    }

    @Test void theEnumValueWithSpacesStays() {
        // provably right: the words make one of the enum's values
        Run run = run(RoundEighteenFeedbackTest.BCARD18, "issues --pinned not pinned");
        assertThat(run.err()).contains("\"pinned\": is not expected; " + NOTE + ": --pinned 'not pinned'");
    }

    // ── 2. The runner's --json takes true and false ──────────────────────────

    @Test void jsonTakesTrueAndFalse() {
        Run yes = run(KBT21, "readDoc -p x --json yes");
        // round 23: a yes is told --json only
        // with --json on the line, the error is JSON (spec-cli)
        assertThat(yes.err()).contains("\\\"yes\\\": is not expected; --json is a switch; give --json\"");
        // following it works
        Run off = run(KBT21, "readDoc -p x --json=false");
        assertThat(off.exit()).isEqualTo(0);
        assertThat(off.err()).isEmpty();
        assertThat(run(KBT21, "readDoc -p x --json=false").out()).isEqualTo(run(KBT21, "readDoc -p x").out());
        assertThat(run(KBT21, "readDoc -p x --json=true").out()).isEqualTo(run(KBT21, "readDoc -p x --json").out());
        assertThat(run(KBT21, "readDoc -p x --json true").exit()).isEqualTo(0);
        // --json=false and --format text agree; --json=true and --format text do not
        assertThat(run(KBT21, "readDoc -p x --json=false --format text").exit()).isEqualTo(0);
        assertThat(run(KBT21, "readDoc -p x --json=true --format text").err()).contains("--json: asks for JSON and "
                + "--format for text; give one of them");
        // a word that is no boolean: how to give it, which works
        assertThat(run(KBT21, "readDoc -p x --json=yes").err()).contains("must be true or false, got \\\"yes\\\"; give "
                + "--json\"");
        assertThat(run(KBT21, "readDoc -p x --json --json").err()).contains("--json: is given more than once; give it "
                + "once");
        // --output-json, where the operation has a parameter json, alike
        assertThat(run(KBT21, "readRaw -p x --output-json=false").exit()).isEqualTo(0);
        assertThat(run(KBT21, "readRaw -p x --output-json yes").err()).contains("give --output-json\"");
    }

    // ── 3. helpOrVersionMisuse(null, help -h <command>) ──────────────────────

    @Test void helpDashHCommandInHelpOrVersionMisuse() {
        StringWriter err = new StringWriter();
        UniApiCliRunner runner = new UniApiCliRunner(new RoundFourFeedbackTest.Recorder(CARDUI),
                new PrintWriter(new StringWriter()), new PrintWriter(err));
        for (List<String> line : List.of(List.of("help", "-h", "layout"), List.of("help", "--help", "layout"),
                List.of("help", "-h", "-h", "layout")))
            assertThat(runner.helpOrVersionMisuse(null, line)).isEqualTo(Optional.empty());
        assertThat(err.toString()).isEmpty();
        // as run has it
        Run run = run(CARDUI, "help -h layout");
        assertThat(run.exit()).isEqualTo(0);
        assertThat(run.out()).startsWith("Usage: cardui layout ");
        // a misuse stays one
        assertThat(runner.helpOrVersionMisuse(null, List.of("help", "-hq", "layout"))).isPresent();
    }

    // ── 4. A whole command line in one word ──────────────────────────────────

    @Test void aCommandLineInOneWord() {
        Run run = cli(BCARD, "issues -r");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).startsWith("Error [UNKNOWN_OPERATION]: Unknown operation \"issues -r\"; the command and "
                + "its options are separate words: bcard issues -r\n");
        assertThat(run.err()).doesNotContain("did you mean");
        assertThat(cli(BCARD, "issues -r .").err()).contains("separate words: bcard issues -r .\n");
        // following it works
        assertThat(cli(BCARD, "issues", "-r", ".").exit()).isEqualTo(0);
        // its first word no command: nothing suggested
        Run other = cli(BCARD, "isues -r");
        assertThat(other.err()).startsWith("Error [UNKNOWN_OPERATION]: Unknown operation \"isues -r\"\n");
        // one word as before
        assertThat(cli(BCARD, "isues").err()).contains("did you mean issues?");
    }

    // ── 5. usageError with a known option and no = ───────────────────────────

    @Test void usageErrorOfARepeat() {
        for (boolean withSwitches : List.of(false, true)) {
            StringWriter err = new StringWriter();
            UniApiCliRunner runner = new UniApiCliRunner(new RoundFourFeedbackTest.Recorder(KBT21),
                    new PrintWriter(new StringWriter()), new PrintWriter(err));
            int exit = withSwitches ? runner.usageError("serve", "--port", List.of("--port", "--write"),
                    List.of("--write")) : runner.usageError("serve", "--port", List.of("--port", "--write"));
            assertThat(exit).isEqualTo(2);
            assertThat(err.toString()).isEqualTo("Error [BAD_ARGUMENT]: --port: is given more than once; give it "
                    + "once\nTry 'kbt serve --help' for more information.\n");
        }
    }

    // ── 6. "takes no positional arguments" only where the runner knows it ────

    @Test void usageErrorOfAWord() {
        StringWriter err = new StringWriter();
        UniApiCliRunner runner = new UniApiCliRunner(new RoundFourFeedbackTest.Recorder(KBT21),
                new PrintWriter(new StringWriter()), new PrintWriter(err));
        runner.extraCommand("serve", "Serves", (a, o, e) -> 0);
        runner.extraCommand("mcp", "MCP", (a, o, e) -> 0).takesNoArguments("mcp");
        runner.usageError("serve", "--", List.of("--port"));
        runner.usageError("serve", "extra", List.of("--port"));
        runner.usageError("mcp", "--", List.of());
        assertThat(err.toString()).isEqualTo("Error [BAD_ARGUMENT]: \"--\": is not expected\n"
                + "Try 'kbt serve --help' for more information.\n"
                + "Error [BAD_ARGUMENT]: \"extra\": is not expected\n"
                + "Try 'kbt serve --help' for more information.\n"
                + "Error [BAD_ARGUMENT]: \"--\": is not expected; mcp takes no positional arguments\n"
                + "Try 'kbt mcp --help' for more information.\n");
    }

    // ── 7. -v on the real cardui ─────────────────────────────────────────────

    @Test void dashVOnTheRealCardui() {
        // layout's -v is --view: -v may be meant, so -V is not told
        assertThat(run(CARDUI, "-v").err()).doesNotContain("did you mean");
        assertThat(run(CARDUI, "cards -v").err()).doesNotContain("-V (--version)");
        // the example the doc keeps: an API without -v
        assertThat(run(RoundNineteenFeedbackTest.CARDUI19, "-v").err()).contains("did you mean -V (--version)?");
    }

    // ── 8. --format -text ────────────────────────────────────────────────────

    @Test void formatThenADashWord() {
        Run run = run(KBT21, "readDoc -p x --format -text");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: --format: needs a value\n"
                + "Try 'kbt readDoc --help' for more information.\n");
        // -json: --json, as --format=-json is told
        Run json = run(KBT21, "readDoc -p x --format -json");
        assertThat(json.err()).isEqualTo("Error [BAD_ARGUMENT]: --format: needs a value; did you mean --json?\n"
                + "Try 'kbt readDoc --help' for more information.\n");
        assertThat(run(KBT21, "readDoc -p x --json").exit()).isEqualTo(0);
        // not where --json is the operation's parameter
        assertThat(run(KBT21, "readRaw -p x --format -json").err()).doesNotContain("did you mean --json");
        // an operation's option keeps its own report of the word
        assertThat(run(KBT21, "readDoc -p x --limit -n").err()).contains("--limit: needs a value");
    }
}
