package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.model.core.ApiDefinition;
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
 * Round-21 feedback, decided 2026-12-12: a hint that names an option or a form must be provably right (following it
 * works), else there is none; no command line exits 0 without doing what was typed. The runner's {@code --format} takes
 * an attached value as any option does; {@code usageError} knows switches where it is told them; {@code help -h <cmd>}
 * is that command's help; {@code -help}, {@code -v}, {@code --h2} are told what works; a trailing {@code -h} is help,
 * whatever else is wrong.
 */
class RoundTwentyOneFeedbackTest {

    /** kbt's readDoc: a result with json and text, a free-text --viewBox, a number --limit, a switch --wait. */
    static final ApiDefinition KBT21 = api("kbt", "1")
            .operation(operation("readDoc")
                    .param(single("path", stringType().build()).shortAlias("p").required(true).build())
                    .param(single("viewBox", stringType().build()).build())
                    .param(single("limit", integerType().minValue(1).build()).shortAlias("l").build())
                    .param(flag("wait").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("readRaw")
                    .param(single("path", stringType().build()).shortAlias("p").required(true).build())
                    .param(single("json", objectType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /**
     * The real adir's searchItems and itemAbout (AdirApi, 2026-12-12): -H is --hideTypes, and both have a free-text
     * --search, which takes any word after -h unless it is given.
     */
    static final ApiDefinition ADIR21 = api("adir", "1")
            .operation(operation("searchItems")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("query", GIVEN).shortAlias("q").required(true).build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").acceptSingle().split(",").build())
                    .param(flag("anyType").build())
                    .param(list("paths", stringType().pattern("=(?i:on|off)$", "a path rule").build())
                            .shortAlias("d").acceptSingle().build())
                    .param(single("search", stringType().build()).shortAlias("s").build())
                    .param(single("limit", integerType().minValue(0).build()).defaultValue(200).shortAlias("n").build())
                    .param(flag("wait").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("itemAbout")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("id", GIVEN).shortAlias("i").required(true).build())
                    .param(list("paths", stringType().pattern("=(?i:on|off)$", "a path rule").build())
                            .shortAlias("d").acceptSingle().build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").acceptSingle().split(",").build())
                    .param(single("depth", integerType().minValue(1).maxValue(2).build()).defaultValue(1).build())
                    .param(flag("wait").build())
                    .param(single("search", stringType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static final ApiDefinition XWEB = RoundThirteenFeedbackTest.XWEB;
    static final ApiDefinition CARDUI = RoundNineteenFeedbackTest.CARDUI19;
    static final ApiDefinition BCARD = RoundNineteenFeedbackTest.BCARD19;
    static final ApiDefinition SHANNON = RoundNineteenFeedbackTest.SHANNON19;

    static Run run(ApiDefinition def, String line) {
        return cli(def, shell(line));
    }

    // ── 1. The runner's --format takes an attached value ─────────────────────

    @Test void formatTakesAnAttachedValue() {
        Run text = run(KBT21, "readDoc -p x --format=-text");
        assertThat(text.exit()).isEqualTo(2);
        assertThat(text.err()).isEqualTo("Error [BAD_ARGUMENT]: --format: must be one of json, text; got \"-text\"\n"
                + "Try 'kbt readDoc --help' for more information.\n");
        Run json = run(KBT21, "readDoc -p x --format=-json");
        assertThat(json.err()).startsWith("Error [BAD_ARGUMENT]: --format: must be one of json, text; got \"-json\"; "
                + "did you mean --json?\n");
        // following it works
        assertThat(run(KBT21, "readDoc -p x --json").exit()).isEqualTo(0);
        // not where --json is given already, nor where --json is the operation's parameter
        assertThat(run(KBT21, "readDoc -p x --format=-json --json").err()).doesNotContain("did you mean");
        Run raw = run(KBT21, "readRaw -p x --format=-json");
        assertThat(raw.err()).contains("--format: must be one of json, text; got \"-json\"");
        assertThat(raw.err()).doesNotContain("did you mean");
        // a format attached is taken as before
        assertThat(run(KBT21, "readDoc -p x --format=json").exit()).isEqualTo(0);
        assertThat(run(KBT21, "readDoc -p x --format=jsn").err()).contains("did you mean json?");
    }

    @Test void neverTheFormTyped() {
        // a word of its own: no write --format=-text, which fails; no line repeats what was typed
        Run run = run(KBT21, "readDoc -p x --format -text");
        assertThat(run.err()).contains("--format: needs a value\n");
        assertThat(run.err()).doesNotContain("write --format=");
        // --limit -n: --limit=-n would fail as well
        assertThat(run(KBT21, "readDoc -p x --limit -n").err()).doesNotContain("write --limit=");
        for (String line : List.of("readDoc -p x --format=-text", "readDoc -p x --format=-json")) {
            String err = run(KBT21, line).err();
            String typed = line.substring(line.lastIndexOf(' ') + 1);
            assertThat(err).doesNotContain("write " + typed);
        }
    }

    // ── 2. usageError knows switches where it is told them ───────────────────

    @Test void usageErrorOfASwitch() {
        List<String> known = List.of("--port", "--host", "--write");
        Consumer<UniApiCliRunner> declared = r -> r.extraCommand("serve", "Serves",
                (args, o, e) -> r.usageError("serve", args.get(0), known, List.of("--write")));
        Consumer<UniApiCliRunner> undeclared = r -> r.extraCommand("serve", "Serves",
                (args, o, e) -> r.usageError("serve", args.get(0), known));
        assertThat(cli(KBT21, declared, "serve", "--write=true").err()).isEqualTo("Error [BAD_ARGUMENT]: --write=true: "
                + "--write takes no value: --write\nTry 'kbt serve --help' for more information.\n");
        assertThat(cli(KBT21, declared, "serve", "--write=yes").err()).contains("--write takes no value: --write\n");
        assertThat(cli(KBT21, declared, "serve", "--write=false").err()).contains("--write=false: --write takes no "
                + "value; leave it out\n");
        assertThat(cli(KBT21, declared, "serve", "--write=maybe").err()).contains("--write=maybe: --write takes no "
                + "value\n");
        // a value option, where the switches are known: the word of its own, as round 15 said
        assertThat(cli(KBT21, declared, "serve", "--port=8080").err()).contains("give the value as a word of its own: "
                + "--port 8080");
        // without the switches it cannot know: no form, neither --write true nor --port 8080
        Run unknown = cli(KBT21, undeclared, "serve", "--write=true");
        assertThat(unknown.exit()).isEqualTo(2);
        assertThat(unknown.err()).isEqualTo("Error [BAD_ARGUMENT]: --write=true: the form --write=<value> is not "
                + "taken\nTry 'kbt serve --help' for more information.\n");
        assertThat(cli(KBT21, undeclared, "serve", "--port=8080").err()).doesNotContain("--port 8080");
        // the other words as before
        assertThat(cli(KBT21, undeclared, "serve", "--prot").err()).contains("did you mean --port?");
    }

    // ── 3. help -h <command> ─────────────────────────────────────────────────

    @Test void helpDashHCommand() {
        for (String line : List.of("help -h readDoc", "help --help readDoc", "help readDoc -h", "-h readDoc")) {
            Run run = run(KBT21, line);
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.err()).isEmpty();
            assertThat(run.out()).startsWith("Usage: kbt readDoc ");
        }
        for (String line : List.of("help -h", "help --help", "help")) {
            Run run = run(KBT21, line);
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).startsWith("Usage: kbt ");
            assertThat(run.out()).doesNotContain("Usage: kbt readDoc");
        }
        assertThat(run(KBT21, "help -h nosuch").err()).startsWith("Error [UNKNOWN_OPERATION]");
        assertThat(run(KBT21, "help -h readDoc x").err()).contains("\"x\": is not expected; help takes the name of a "
                + "command only: kbt help readDoc");
    }

    // ── 4. -help ─────────────────────────────────────────────────────────────

    @Test void helpWithOneDash() {
        for (String line : List.of("-help", "readDoc -help", "readDoc -p x -help", "-help readDoc")) {
            Run run = run(KBT21, line);
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.out()).isEmpty();
            assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: -help: did you mean --help?\n");
        }
        assertThat(run(KBT21, "readDoc -help").err()).contains("Try 'kbt readDoc --help'");
        // where --help in its place would be refused too, the misuse as before
        assertThat(run(KBT21, "readDoc -help foo").err()).startsWith("Error [BAD_ARGUMENT]: -h shows help and takes "
                + "no other words");
        assertThat(run(KBT21, "-version").err()).contains("did you mean --version?");
    }

    // ── 5. -h <command> --option, worded as help <command> --option ──────────

    @Test void helpOfACommandWithOptions() {
        Run run = run(ADIR, "-h listDir -p T");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: \"-p\": is not expected; help takes the name of a "
                + "command only: adir help listDir\nTry 'adir listDir --help' for more information.\n");
        assertThat(run(ADIR, "help listDir -p T").err()).isEqualTo(run.err());
        // a Try line names the command the message names
        Run named = run(ADIR, "--help=false listDir -p T");
        assertThat(named.err()).contains("--help shows help and takes no other words: adir listDir --help\n"
                + "Try 'adir listDir --help'");
        assertThat(run(KBT21, "-h serve --port 1").err()).isNotEmpty();
    }

    // ── 6. A value that starts with - after a value option ───────────────────

    @Test void aDashValueOfItsOwn() {
        Run run = run(KBT21, "readDoc -p x --viewBox -v");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: --viewBox: needs a value; to give \"-v\" as its value, "
                + "write --viewBox=-v\nTry 'kbt readDoc --help' for more information.\n");
        // a word that starts with a negative number is a value, as -1 is
        assertThat(RoundTwentyFeedbackTest.recorded(KBT21, "readDoc", "-p", "x", "--viewBox", "-10,0,100,100"))
                .containsEntry("viewBox", "-10,0,100,100");
        assertThat(RoundTwentyFeedbackTest.recorded(KBT21, "readDoc", "-p", "x", "--viewBox", "-1"))
                .containsEntry("viewBox", "-1");
        assertThat(RoundTwentyFeedbackTest.recorded(KBT21, "readDoc", "-p", "x", "--viewBox", "-.5,1"))
                .containsEntry("viewBox", "-.5,1");
        // an option, or one like it, is still no value
        assertThat(run(KBT21, "readDoc -p x --viewBox --limt 3").err()).doesNotContain("write --viewBox=");
    }

    // ── 7. --text -V, --text -h ──────────────────────────────────────────────

    @Test void helpOrVersionWordAsAValue() {
        for (String word : List.of("-V", "-h", "--version", "--help")) {
            Run run = cli(SHANNON, "send_message", "--target", "bob", "--text", word);
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.out()).isEmpty();
            assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --text: needs a value; to give \"" + word
                    + "\" as its value, write --text=" + word + "\n");
            // following it works
            assertThat(RoundTwentyFeedbackTest.recorded(SHANNON, "send_message", "--target", "bob", "--text=" + word))
                    .containsEntry("text", word);
        }
        // not where the option does not take it
        assertThat(run(KBT21, "readDoc -p x --limit -V").err()).doesNotContain("write --limit=");
    }

    // ── 8. -v where nothing is v ─────────────────────────────────────────────

    @Test void versionWithALowerCaseV() {
        assertThat(run(CARDUI, "-v").err()).startsWith("Error [BAD_ARGUMENT]: -v: is not a parameter of cardui; did "
                + "you mean -V (--version)? the options are --help, --version\n");
        assertThat(run(CARDUI, "cards -v").err()).contains("-v: is not a parameter of cards; did you mean -V "
                + "(--version)?");
        // following it works
        assertThat(run(CARDUI, "-V").exit()).isEqualTo(0);
        // not where anything follows, nor where an option of the API is v (bcard's set -v is --value)
        assertThat(run(CARDUI, "cards -i r -v").err()).doesNotContain("did you mean");
        assertThat(run(CARDUI, "-v cards").err()).doesNotContain("--version)?");
        assertThat(run(BCARD, "-v").err()).doesNotContain("did you mean");
        assertThat(run(BCARD, "issues -v").err()).doesNotContain("did you mean -V");
    }

    // ── 9. --h2 ──────────────────────────────────────────────────────────────

    @Test void aNumberJoinedToAnOptionsName() {
        Run run = run(XWEB, "place -r T -i a -x 1 -y 1 -w 3 --h2");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: --h2: is not a parameter of place; did you mean --h 2?");
        // said once: not --h: is required besides
        assertThat(run.err()).doesNotContain("--h: is required");
        assertThat(run(XWEB, "place -r T -i a -x 1 -y 1 -w 3 --h 2").exit()).isEqualTo(0);
        // not where --h is given, nor where a value follows
        assertThat(run(XWEB, "place -r T -i a -x 1 -y 1 -w 3 --h 1 --h2").err()).doesNotContain("--h 2?");
        assertThat(run(XWEB, "place -r T -i a -x 1 -y 1 -w 3 --h2 5").err()).doesNotContain("--h 2?");
        // --limit10 where --limit takes 10
        assertThat(run(KBT21, "readDoc -p x --limit10").err()).contains("did you mean --limit 10?");
        assertThat(run(KBT21, "readDoc -p x --limit0").err()).doesNotContain("did you mean --limit 0?");
    }

    // ── 10. Help asked for twice, and a trailing -h after a wrong value ──────

    @Test void helpTwiceIsHelp() {
        for (String line : List.of("-h -h", "-h --", "--help --help", "-h --help", "readDoc -h -h", "readDoc -h --",
                "help -h -h readDoc")) {
            Run run = run(KBT21, line);
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.err()).isEmpty();
            assertThat(run.out()).startsWith("Usage: kbt ");
        }
        StringWriter err = new StringWriter();
        UniApiCliRunner runner = new UniApiCliRunner(new RoundFourFeedbackTest.Recorder(KBT21),
                new PrintWriter(new StringWriter()), new PrintWriter(err));
        assertThat(runner.helpOrVersionMisuse("serve", List.of("-h", "-h"))).isEqualTo(Optional.empty());
        assertThat(runner.helpOrVersionMisuse("serve", List.of("--help", "--"))).isEqualTo(Optional.empty());
        assertThat(err.toString()).isEmpty();
    }

    @Test void aTrailingHelpWins() {
        // one rule: a plain -h last, or before an option, is help, whatever else is wrong on the line
        for (String line : List.of("readDoc --wait=no -h", "readDoc --limit=abc -h", "readDoc --bogus -h",
                "readDoc -p x --wait=no -h --limit 3")) {
            Run run = run(KBT21, line);
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.err()).isEmpty();
            assertThat(run.out()).startsWith("Usage: kbt readDoc ");
        }
        // the word right after an option that takes a value is that value's place: no help
        assertThat(run(KBT21, "readDoc --viewBox -h").exit()).isEqualTo(2);
        // the misuses stay misuses
        assertThat(run(KBT21, "readDoc --wait=no -h x").exit()).isEqualTo(2);
        assertThat(run(KBT21, "readDoc --wait=no -hq").exit()).isEqualTo(2);
    }

    // ── 11. usageError(..) with -- ───────────────────────────────────────────

    @Test void usageErrorOfDashes() {
        StringWriter err = new StringWriter();
        UniApiCliRunner runner = new UniApiCliRunner(new RoundFourFeedbackTest.Recorder(KBT21),
                new PrintWriter(new StringWriter()), new PrintWriter(err));
        assertThat(runner.usageError("serve", "--", List.of("--port"))).isEqualTo(2);
        // round 22: "serve takes no positional arguments" only where the runner knows it (takesNoArguments)
        assertThat(err.toString()).isEqualTo("Error [BAD_ARGUMENT]: \"--\": is not expected\n"
                + "Try 'kbt serve --help' for more information.\n");
    }

    // ── 12. The doc's -H examples hold on the real adir ──────────────────────

    static Stream<Case> realAdir() {
        return Stream.of(
                // --search takes java: no -H
                c("adir", ADIR21, "itemAbout -r T -i X -h java", null),
                c("adir", ADIR21, "searchItems -r T -q x -h java", null),
                // --search given: only --hideTypes takes java
                c("adir", ADIR21, "searchItems -r T -q x -s y -h java", "-H (--hideTypes)"),
                // --limit takes 20
                c("adir", ADIR21, "searchItems -r T -q x -s y -h 20", null));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("realAdir")
    void realAdirTable(Case c) {
        Run run = cli(c.api(), shell(c.line()));
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: -h shows help and takes no other words: adir ");
        if (c.hint() == null) assertThat(run.err()).doesNotContain("did you mean");
        else assertThat(run.err()).contains("; did you mean " + c.hint() + "?");
    }

    @Test void trailingHelpOnTheRealAdir() {
        assertThat(run(ADIR21, "searchItems -r T -q Invoice -h").out()).startsWith("Usage: adir searchItems ");
    }

    // ── The rounds before ────────────────────────────────────────────────────

    @Test void round20AttachedValuesStillHold() {
        Map<String, Object> q = RoundTwentyFeedbackTest.recorded(RoundTwentyFeedbackTest.KBT, "search", "--q=-n");
        assertThat(q).containsEntry("q", "-n");
        List<String> calls = new ArrayList<>();
        assertThat(cli(KBT21, r -> r.extraCommand("serve", "S", (a, o, e) -> {
            calls.addAll(a);
            return 0;
        }), "serve", "--port", "1", "-h").exit()).isEqualTo(0);
        assertThat(calls).containsExactly("--port", "1", "-h");
    }
}
