package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.shell;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Recorder;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.Run;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.cli;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-23 feedback, decided 2026-12-12: a hint must be provably right, following it works and is what was meant; when
 * unsure, none; a rule is removed rather than patched. REST and MCP no longer tell an unknown argument the one required
 * parameter missing; a switch given a yes or a no is told the form that word meant; a lone JSON string with the
 * separator for a list that splits is refused; text for an object or array that is no JSON says why; an option and its
 * value in one word, and {@code --p} for {@code -p}, are told the words to type.
 */
class RoundTwentyThreeFeedbackTest {

    /** bcard: set with --delete, issues with an enum list that splits and a switch on by default. */
    static final ApiDefinition BCARD = api("bcard", "1")
            .operation(operation("set")
                    .param(single("id", stringType().notBlank().build()).shortAlias("i").required(true).build())
                    .param(single("key", stringType().notBlank().build()).shortAlias("k").required(true).build())
                    .param(single("value", stringType().build()).shortAlias("v").build())
                    .param(flag("delete").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("issues")
                    .param(list("status", stringType().enumValues("open", "done").build()).split(",").build())
                    .param(single("limit", integerType().minValue(1).build()).build())
                    .param(single("color", booleanType().build()).defaultValue(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** cardui: cards needs ids; patch takes an object and an array as JSON text; render has a parameter json. */
    static final ApiDefinition CARDUI = api("cardui", "1")
            .operation(operation("cards")
                    .param(single("ids", stringType().notBlank().build()).shortAlias("i").required(true).build())
                    .param(single("fields", stringType().build()).shortAlias("f").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("patch")
                    .param(single("json", objectType().build()).build())
                    .param(single("order", arrayType(stringType().build()).build()).build())
                    .build())
            .operation(operation("render")
                    .param(single("json", stringType().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** adir: searchItems hides types given as a list that splits and accepts one value; listDir needs -p. */
    static final ApiDefinition ADIR = api("adir", "1")
            .operation(operation("searchItems")
                    .param(single("query", stringType().build()).shortAlias("q").build())
                    .param(list("hideTypes", stringType().build()).split(",").acceptSingle().shortAlias("H").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("listDir")
                    .param(single("path", stringType().notBlank().build()).shortAlias("p").required(true).build())
                    .param(single("root", stringType().build()).shortAlias("r").build())
                    .build())
            .build();

    static Run run(ApiDefinition def, String line) {
        return cli(def, shell(line));
    }

    static Map<String, Object> recorded(ApiDefinition def, String line) {
        return RoundTwentyFeedbackTest.recorded(def, shell(line));
    }

    // ── 1. REST and MCP: no missing parameter for an unknown argument ──────────

    @Test void bcardSetPrioIsNotToldKey() throws Exception {
        // was "did you mean key?"; {"id": "X", "key": "B"} then answered 200 and set nothing
        String text = callText(new Recorder(BCARD), "set", "{\"id\":\"X\",\"prio\":\"B\"}");
        assertThat(text).isEqualTo("Error [BAD_ARGUMENT]: 2 invalid arguments:\nprio: is not a parameter of set; the "
                + "parameters are id, key, value, delete\nkey: is required");
        UniApiRestServer server = new UniApiRestServer(new Recorder(BCARD)).start(LOOPBACK, 0);
        try {
            HttpResponse<String> r = send(server, "POST", "/api/operations/set", "{\"id\":\"X\",\"prio\":\"B\"}");
            assertThat(r.statusCode()).isEqualTo(400);
            assertThat(RoundSevenFeedbackTest.details(r)).containsExactly(
                    "prio: is not a parameter of set; the parameters are id, key, value, delete",
                    "key: is required").inOrder();
        } finally {
            server.stop();
        }
    }

    @Test void carduiBogusIsNotToldIds() throws Exception {
        String text = callText(new Recorder(CARDUI), "cards", "{\"bogus\":1}");
        assertThat(text).doesNotContain("did you mean");
        assertThat(text).contains("bogus: is not a parameter of cards; the parameters are ids, fields");
        assertThat(text).contains("ids: is required");
    }

    @Test void similarNamesAndAbbreviationsStay() throws Exception {
        assertThat(callText(new Recorder(CARDUI), "cards", "{\"idz\":\"a\"}"))
                .isEqualTo("Error [BAD_ARGUMENT]: idz: is not a parameter of cards; did you mean ids? the parameters "
                        + "are ids, fields");
        assertThat(callText(new Recorder(BCARD), "issues", "{\"lmt\":3}")).contains("lmt: is not a parameter of "
                + "issues; did you mean limit?");
        // counted once still: the missing parameter a similar name names is not "is required" besides
        assertThat(callText(new Recorder(BCARD), "set", "{\"id\":\"X\",\"kye\":\"k\"}")).doesNotContain("key: is "
                + "required");
    }

    // ── 2. A switch given a yes or a no: the form the word meant ─────────────

    @Test void operationSwitchGivenANo() {
        Run run = run(BCARD, "set -i X -k k --delete no");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: \"no\": is not expected; --delete is a switch; give "
                + "--delete=false, or leave it out\nTry 'bcard set --help' for more information.\n");
        // both forms work and do not delete
        assertThat(recorded(BCARD, "set -i X -k k --delete=false")).containsEntry("delete", false);
        assertThat(recorded(BCARD, "set -i X -k k").get("delete")).isNotEqualTo(true);
        assertThat(run(BCARD, "set -i X -k k --delete=no").err()).contains("--delete: must be true or false, got \"no\"; "
                + "give --delete=false, or leave it out\n");
    }

    @Test void operationSwitchGivenAYes() {
        assertThat(run(BCARD, "set -i X -k k --delete yes").err()).contains("\"yes\": is not expected; --delete is a "
                + "switch; give --delete\n");
        assertThat(run(BCARD, "set -i X -k k --delete=on").err()).contains("got \"on\"; give --delete\n");
        assertThat(recorded(BCARD, "set -i X -k k --delete")).containsEntry("delete", true);
        // a word that is neither: both forms, as before
        assertThat(run(BCARD, "set -i X -k k --delete=maybe").err()).contains("give --delete or --delete=false\n");
    }

    @Test void runnerJsonGivenANoOrAYes() {
        for (String no : List.of("off", "no", "0", "n", "disabled")) {
            Run run = run(BCARD, "issues --json " + no);
            // with --json on the line, the error is JSON (spec-cli)
            assertThat(run.err()).contains("\\\"" + no + "\\\": is not expected; --json is a switch; give --json=false, "
                    + "or leave it out\"");
        }
        assertThat(run(BCARD, "issues --json=off").err()).contains("give --json=false, or leave it out\"");
        assertThat(run(BCARD, "issues --json yes").err()).contains("--json is a switch; give --json\"");
        assertThat(run(BCARD, "issues --json=yes").err()).contains("got \\\"yes\\\"; give --json\"");
        // following it works; true and false after it are taken (round 22)
        assertThat(run(BCARD, "issues --json false").exit()).isEqualTo(0);
        assertThat(run(BCARD, "issues --json=false").exit()).isEqualTo(0);
        assertThat(run(BCARD, "issues --json").exit()).isEqualTo(0);
        // --output-json, where the operation has a parameter json
        assertThat(run(CARDUI, "render --output-json off").err()).contains("--output-json is a switch; give "
                + "--output-json=false, or leave it out\"");
        assertThat(run(CARDUI, "render --output-json=false").exit()).isEqualTo(0);
    }

    @Test void aSwitchOnByDefaultIsNotToldToBeLeftOut() {
        // leaving --color out is true: a no is --color=false only
        assertThat(run(BCARD, "issues --color no").err()).contains("--color is a switch; give --color=false\n");
        assertThat(run(BCARD, "issues --color=off").err()).contains("got \"off\"; give --color=false\n");
        assertThat(String.valueOf(recorded(BCARD, "issues --color=false").get("color"))).isEqualTo("false");
    }

    @Test void usageErrorOfAHandlerSwitch() {
        List<String> known = List.of("--port", "--write");
        Consumer<UniApiCliRunner> serve = r -> r.extraCommand("serve", "Serves",
                (args, o, e) -> r.usageError("serve", args.get(args.size() - 1), known, List.of("--write")));
        assertThat(cli(BCARD, serve, "serve", "--write", "yes").err()).isEqualTo("Error [BAD_ARGUMENT]: \"yes\": is "
                + "not expected; --write is a switch; give --write\nTry 'bcard serve --help' for more information.\n");
        // the handler takes no --write=false (round 21): a no is "leave it out"
        assertThat(cli(BCARD, serve, "serve", "--write", "no").err()).contains("\"no\": is not expected; --write is a "
                + "switch; leave it out\n");
        // not after the switch, or the word twice: not known to be its value
        assertThat(cli(BCARD, serve, "serve", "--port", "yes").err()).contains("\"yes\": is not expected\n");
        assertThat(cli(BCARD, serve, "serve", "--write", "yes", "--port", "yes").err()).doesNotContain("is a switch");
        // without the switches: as before
        Consumer<UniApiCliRunner> undeclared = r -> r.extraCommand("serve", "Serves",
                (args, o, e) -> r.usageError("serve", args.get(args.size() - 1), known));
        assertThat(cli(BCARD, undeclared, "serve", "--write", "yes").err()).contains("\"yes\": is not expected\n");
    }

    // ── 3. A lone JSON string with the separator ─────────────────────────────

    static final String HIDE_TYPES = "Error [BAD_ARGUMENT]: hideTypes: is one string with \",\" in it; to give "
            + "several, send an array: [\"java\",\"dir\"]";

    @Test void adirHideTypesAsOneStringIsRefused() throws Exception {
        // it hid nothing (no type is "java,dir"), where the CLI's -H java,dir hides both
        Recorder mcp = new Recorder(ADIR);
        assertThat(callText(mcp, "searchItems", "{\"hideTypes\":\"java,dir\"}")).isEqualTo(HIDE_TYPES);
        assertThat(mcp.calls).isEmpty();
        Recorder rest = new Recorder(ADIR);
        UniApiRestServer server = new UniApiRestServer(rest).start(LOOPBACK, 0);
        try {
            HttpResponse<String> r = send(server, "POST", "/api/operations/searchItems", "{\"hideTypes\":\"java,dir\"}");
            assertThat(r.statusCode()).isEqualTo(400);
            JsonNode body = JSON.readTree(r.body());
            assertThat(body.path("code").asText()).isEqualTo("BAD_ARGUMENT");
            assertThat(RoundSevenFeedbackTest.details(r)).containsExactly("hideTypes: is one string with \",\" in it; "
                    + "to give several, send an array: [\"java\",\"dir\"]");
            assertThat(rest.calls).isEmpty();
            // following it works, and is what the CLI does
            assertThat(send(server, "POST", "/api/operations/searchItems", "{\"hideTypes\":[\"java\",\"dir\"]}")
                    .statusCode()).isEqualTo(200);
            assertThat(rest.calls.get(0)).containsEntry("hideTypes", List.of("java", "dir"));
        } finally {
            server.stop();
        }
        assertThat(recorded(ADIR, "searchItems -H java,dir")).containsEntry("hideTypes", List.of("java", "dir"));
    }

    @Test void anArrayIsNotSplitAndOneValueStays() throws Exception {
        Recorder recorder = new Recorder(ADIR);
        assertThat(callText(recorder, "searchItems", "{\"hideTypes\":[\"java,dir\"]}")).isEqualTo("ok");
        assertThat(callText(recorder, "searchItems", "{\"hideTypes\":\"java\"}")).isEqualTo("ok");
        assertThat(recorder.calls.get(0)).containsEntry("hideTypes", List.of("java,dir"));
        assertThat(recorder.calls.get(1)).containsEntry("hideTypes", List.of("java"));
    }

    // ── 4. Text for an object or array that is no JSON ───────────────────────

    @Test void notJsonSaysWhy() {
        assertThat(run(CARDUI, "patch --json '{email: z}'").err()).isEqualTo("Error [BAD_ARGUMENT]: --json: is not "
                + "JSON: Unexpected character ('e' (code 101)): was expecting double-quote to start field name (line 1, "
                + "column 2)\nTry 'cardui patch --help' for more information.\n");
        assertThat(run(CARDUI, "patch --json {\"a\":1,}").err()).contains("--json: is not JSON: Unexpected character "
                + "('}' (code 125)): was expecting double-quote to start field name (line 1, column 8)\n");
        assertThat(run(CARDUI, "patch --order [\"a\",\"b\"").err()).contains("--order: is not JSON: Unexpected "
                + "end-of-input: expected close marker for Array (line 1, column 9)\n");
        // valid JSON of the wrong shape, and text that is no JSON at all: as before
        assertThat(run(CARDUI, "patch --order {\"a\":1}").err()).contains("--order: must be an array, got ");
        assertThat(run(CARDUI, "patch --json hello").err()).contains("--json: must be an object, got \"hello\"");
        assertThat(run(CARDUI, "patch --json {\"a\":1} --order [\"x\"]").exit()).isEqualTo(0);
    }

    // ── 5. An option and its value in one word ───────────────────────────────

    @Test void optionAndValueInOneWord() {
        Run run = run(BCARD, "issues '--status open'");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: --status open: the option and its value are separate "
                + "words: --status open\nTry 'bcard issues --help' for more information.\n");
        assertThat(recorded(BCARD, "issues --status open")).containsEntry("status", List.of("open"));
        assertThat(run(BCARD, "issues '--limit 5'").err()).contains("separate words: --limit 5\n");
        // not where the rest is no value of the option, or the option is given
        assertThat(run(BCARD, "issues '--status bogus'").err()).doesNotContain("separate words");
        assertThat(run(BCARD, "issues '--limit x'").err()).doesNotContain("separate words");
        assertThat(run(BCARD, "issues --limit 2 '--limit 5'").err()).doesNotContain("separate words");
    }

    // ── 6. Two dashes before a short alias ───────────────────────────────────

    @Test void doubleDashBeforeAShortAlias() {
        Run run = run(ADIR, "listDir --p T");
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: --p: is not a parameter of listDir; did you mean -p "
                + "(--path)? the options are --path, --root\nTry 'adir listDir --help' for more information.\n");
        assertThat(recorded(ADIR, "listDir -p T")).containsEntry("path", "T");
        // not where -p is given already
        assertThat(run(ADIR, "listDir -p U --p T").err()).doesNotContain("did you mean");
        // no alias of that letter: nothing
        assertThat(run(ADIR, "listDir --x T").err()).doesNotContain("did you mean");
    }
}
