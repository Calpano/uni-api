package com.calpano.uniapi.validation;

import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.param.ParameterType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.Stream;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.SHANNON15;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.shell;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.*;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-18 feedback, decided 2026-12-12: an unknown option is no longer told the one required option that is missing
 * (round 9, narrowed in round 17), which still named wrong options, and following it returned wrong data with exit 0.
 * A one-letter unknown option is told only the option it can only mean. {@code -h} where the command has {@code -H} is
 * refused only with a value after it; {@code cmd -V} prints the version; the option {@code h} is told in the round-17
 * form; the quote hint for an enum value with spaces covers lists that split, any case and synonyms.
 */
class RoundEighteenFeedbackTest {

    // ── The downstream operations of round 18, modelled as they declare them ──

    static ParameterType text() {
        return stringType().notBlank().build();
    }

    /** adir: keysUnbind, reviewStates, gitRefs, saveLenses, plantumlGraph, searchItems, findFiles. */
    static final ApiDefinition ADIR18 = api("adir", "1")
            .operation(operation("keysUnbind")
                    .param(single("root", text()).shortAlias("r").required(true).build())
                    .param(single("widget", text()).shortAlias("w").required(true).build())
                    .param(single("action", text()).required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("reviewStates")
                    .param(single("root", text()).shortAlias("r").required(true).build())
                    .param(single("reviewType", text()).shortAlias("t").required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("gitRefs")
                    .param(single("root", text()).shortAlias("r").required(true).build())
                    .param(single("repo", text()).required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("saveLenses")
                    .param(single("root", text()).shortAlias("r").required(true).build())
                    .param(single("content", text()).required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("plantumlGraph")
                    .param(single("root", text()).shortAlias("r").required(true).build())
                    .param(single("id", text()).required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("searchItems")
                    .param(single("root", text()).shortAlias("r").required(true).build())
                    .param(single("query", text()).shortAlias("q").required(true).build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("findFiles")
                    .param(single("root", text()).shortAlias("r").required(true).build())
                    .param(single("query", text()).shortAlias("q").required(true).build())
                    .param(single("limit", integerType().minValue(0).build()).defaultValue(200).shortAlias("n").build())
                    .param(flag("wait").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("listDir")
                    .param(single("path", text()).shortAlias("p").required(true).build())
                    .param(single("root", stringType().build()).shortAlias("r").build())
                    .build())
            .build();

    /** xweb: view, setLayout, setColor, place, readTree; -d is --deep in setColor and --depth in readTree. */
    static final ApiDefinition XWEB18 = api("xweb", "1")
            .param(single("call", stringType().build()).build())
            .operation(operation("view")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .params(view())
                    .build())
            .operation(operation("setLayout")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .param(single("layout", stringType().enumValues("grid", "tree", "radial").build())
                            .defaultValue("grid").build())
                    .params(view())
                    .build())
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
            .group(group("registered").operation(operation("list").build()).build())
            .build();

    /** xweb's view alone: -d is no alias elsewhere, and --dotFolders is on by default. */
    static final ApiDefinition VIEW_ALONE = api("xweb", "1")
            .operation(operation("view")
                    .param(single("root", GIVEN).shortAlias("r").required(true).build())
                    .params(view())
                    .build())
            .build();

    /** backcard: issues, with --status and --sort (no -s), and the real --pinned: a list that splits, any case. */
    static final ApiDefinition BCARD18 = api("bcard", "1")
            .operation(operation("issues")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(list("status", stringType().enumValues("open", "done").build()).split(",").build())
                    .param(single("sort", stringType().enumValues("size", "date").build()).build())
                    .param(list("pinned", stringType().enumValues("pinned", "not pinned", "any").caseInsensitive()
                            .synonym("unpinned", "not pinned").synonym("no pin", "not pinned").build())
                            .split(",").build())
                    .param(single("dir", stringType().build()).build())
                    .param(flag("dryRun").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static final String NOTE = "a value with spaces must be quoted as one word";

    // ── 1. The table ──────────────────────────────────────────────────────────

    static Stream<Case> round18() {
        return Stream.of(
                // the one missing required option is no longer told: following it returned wrong data with exit 0
                c("adir", ADIR18, "keysUnbind -r T -w widget:tree -k Ctrl+A", null, "--action: is required",
                        "-k: is not a parameter of keysUnbind"),
                c("adir", ADIR18, "reviewStates -r T -p a.txt", null, "--reviewType: is required"),
                c("adir", ADIR18, "gitRefs -r T -b main", null, "--repo: is required"),
                c("adir", ADIR18, "saveLenses -r T -f lenses.json", null, "--content: is required"),
                c("adir", ADIR18, "plantumlGraph -r T -p x.puml", null, "--id: is required"),
                c("backstart-mock", RoundSeventeenFeedbackTest.BACKSTART17, "user -t maps --who bob", null,
                        "--username: is required"),
                // the other case of a short alias
                c("adir", ADIR18, "findFiles -r T -q Invoice -N 5", "-n (--limit)"),
                c("adir", ADIR18, "findFiles -N 5", "-n (--limit)", "--root: is required", "--query: is required"),
                c("adir", ADIR18, "findFiles -r T -q Invoice -n 1 -N 5", null),
                c("adir", ADIR18, "findFiles -r T -q Invoice -N many", null),
                // --call, not given, takes red as well: no hint (round-26 feedback); with --call given, -c (--color)
                c("xweb", XWEB18, "setColor -r R -i n1 -C red", null),
                c("xweb", XWEB18, "setColor -r R -i n1 --call x -C red", "-c (--color)", "!--color: is required"),
                // a switch on by default, a letter that is another option's alias elsewhere
                c("xweb", XWEB18, "view -r T -d", null),
                c("xweb", VIEW_ALONE, "view -r T -d", null),
                // only the options not given that take the value count
                c("xweb", XWEB18, "setLayout -r T -L grid", "--layout"),
                c("xweb", XWEB18, "setLayout -r T -L 3", "--levels"),
                c("xweb", XWEB18, "setLayout -r T -L nosuch", null),
                c("bcard", BCARD18, "issues -s open", "--status"),
                c("bcard", BCARD18, "issues -s date", "--sort"),
                c("bcard", BCARD18, "issues -s nosuch", null),
                c("shannon", SHANNON15, "send_message --text hi -t bob", "--target", "!--target: is required"),
                c("shannon", SHANNON15, "channel_publish -c general --text hi", "--channel"),
                c("shannon", SHANNON15, "channel_publish --channel general --msg hi", null, "--text: is required"),
                // a bare one-letter option: only a switch; with a value: only an option that takes it
                c("bcard", BCARD18, "issues -d", "--dryRun"),
                c("bcard", BCARD18, "issues -d docs", "--dir"),
                // an enum value with spaces in a list that splits, in any case, a synonym
                c("bcard", BCARD18, "issues --pinned not pinned", null,
                        "\"pinned\": is not expected; " + NOTE + ": --pinned 'not pinned'", "!got \"not\""),
                c("bcard", BCARD18, "issues --pinned Not Pinned", null, NOTE + ": --pinned 'Not Pinned'",
                        "!got \"Not\""),
                c("bcard", BCARD18, "issues --pinned no pin", null, NOTE + ": --pinned 'no pin'"),
                c("bcard", BCARD18, "issues --pinned any,not pinned", null, NOTE + ": --pinned 'any,not pinned'"),
                c("bcard", BCARD18, "issues --pinned not sure", "\"not pinned\"", "!" + NOTE + ":"));
    }

    static Stream<Case> cases() {
        return Stream.concat(round18(), RoundSeventeenFeedbackTest.cases());
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void strayWordsAndUnknownOptions(Case c) {
        Run run = cli(c.api(), shell(c.line()));
        int bad = c.api().errors().stream().filter(e -> e.code().equals("BAD_ARGUMENT")).findFirst()
                .map(OperationError::resolvedExitCode).orElse(StandardErrors.BAD_ARGUMENT.resolvedExitCode());
        assertThat(run.exit()).isEqualTo(bad);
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

    // ── 2. -h where the command has -H: refused only with a value after it ──

    @Test void dashHWithoutAValueIsHelp() {
        Run help = cli(ADIR18, "searchItems", "-r", "T", "-q", "Invoice", "-h");
        assertThat(help.exit()).isEqualTo(0);
        assertThat(help.err()).isEmpty();
        assertThat(help.out()).contains("--hideTypes");
        assertThat(cli(ADIR18, "searchItems", "-h", "-r", "T").exit()).isEqualTo(0);
        Run refused = cli(ADIR18, "searchItems", "-r", "T", "-q", "x", "-h", "java");
        assertThat(refused.exit()).isEqualTo(2);
        // round 19: the message names the help asked for, as on every command
        assertThat(refused.err()).startsWith("Error [BAD_ARGUMENT]: -h shows help and takes no other words: adir "
                + "searchItems -h; did you mean -H (--hideTypes)?\n");
    }

    // ── 3. -V on every command and group ─────────────────────────────────────

    @Test void versionOnEveryCommand() {
        for (String[] args : new String[][]{{"-V"}, {"view", "-V"}, {"view", "--version"}, {"registered", "-V"},
                {"registered", "list", "--version"}}) {
            Run run = cli(XWEB18, args);
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).isEqualTo("xweb 1\n");
        }
    }

    // ── 4. The option h ──────────────────────────────────────────────────────

    @Test void theOptionH() {
        Run run = cli(XWEB18, "place", "-r", "T", "-h");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: -h shows help and takes no other words: xweb place -h; "
                + "the option h is --h <number>\nTry 'xweb place --help' for more information.\n");
        Run value = cli(XWEB18, "place", "-r", "T", "-w", "3", "-h", "4");
        assertThat(value.exit()).isEqualTo(2);
        assertThat(value.err()).startsWith("Error [BAD_ARGUMENT]: -h is help here; the option h is --h: --h 4\n");
        assertThat(cli(XWEB18, "place", "-h").exit()).isEqualTo(0);
    }
}
