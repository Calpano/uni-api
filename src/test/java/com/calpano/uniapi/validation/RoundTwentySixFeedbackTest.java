package com.calpano.uniapi.validation;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;
import java.util.List;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Recorder;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.Run;
import static com.calpano.uniapi.validation.RoundTwentyFourFeedbackTest.recorded;
import static com.calpano.uniapi.validation.RoundTwentyFourFeedbackTest.run;
import static com.calpano.uniapi.validation.RoundTwentyFourFeedbackTest.withServer;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-26 feedback, decided 2026-12-12: no request may succeed without doing what was asked; a hint must be provably
 * right; when unsure, no hint. A lone JSON string that is an array's JSON text, sent for a list that accepts a single
 * value, is refused before it is wrapped; a case-flipped one-letter option is no hint where another option of the
 * letter takes the value; a blank value is told only that it is blank.
 */
class RoundTwentySixFeedbackTest {

    /** adir: lists that accept a single value, one that splits, one with a pattern; keysBind with a pattern. */
    static final ApiDefinition ADIR = api("adir", "1")
            .operation(operation("historyForget")
                    .param(list("items", stringType().build()).acceptSingle().required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("itemTypes")
                    .param(list("ids", stringType().build()).acceptSingle().split(",").required(true).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("concepts")
                    .param(list("paths", stringType().pattern("^[^=]+$", "a path without =").build())
                            .acceptSingle().build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("tag")
                    .param(single("tags", arrayType(stringType().build()).acceptSingle().build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("keysBind")
                    .param(single("word", stringType().notBlank().pattern("^[a-z]+$", "a lower-case word").build())
                            .shortAlias("w").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** kbt: merge takes ids that split; set has --path -p and --pointer, required. */
    static final ApiDefinition KBT = api("kbt", "1")
            .operation(operation("merge")
                    .param(list("ids", stringType().build()).acceptSingle().split(",").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("set")
                    .param(single("path", stringType().build()).shortAlias("p").build())
                    .param(single("pointer", stringType().build()).required(true).build())
                    .param(single("value", stringType().build()).shortAlias("v").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("find")
                    .param(single("limit", integerType().build()).shortAlias("n").build())
                    .param(single("name", stringType().build()).build())
                    .param(single("focus", stringType().build()).shortAlias("f").build())
                    .param(single("query", stringType().build()).shortAlias("q").build())
                    .param(single("repo", stringType().build()).shortAlias("g").build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    static final String SEND_ARRAY = "; send the array itself, not its JSON text";

    static String rest(ApiDefinition def, String operation, String body, int status) throws Exception {
        return withServer(def, server -> {
            HttpResponse<String> r = send(server, "POST", "/api/operations/" + operation, body);
            assertThat(r.statusCode()).isEqualTo(status);
            JsonNode answer = JSON.readTree(r.body());
            if (status == 400) assertThat(answer.path("code").asText()).isEqualTo("BAD_ARGUMENT");
            return answer.path("message").asText();
        });
    }

    // ── 1. An array's JSON text sent as the lone string ─────────────────────

    @Test void restHistoryForgetArrayTextIsRefused() throws Exception {
        // adir REST historyForget {"items":"[\"a.txt\"]"} answered 200 and forgot nothing
        assertThat(rest(ADIR, "historyForget", "{\"items\":\"[\\\"a.txt\\\"]\"}", 400))
                .contains("items: must be a JSON array, got the string \"[\\\"a.txt\\\"]\"" + SEND_ARRAY);
    }

    @Test void restItemTypesSplitArrayTextIsRefusedBeforeTheSplitHint() throws Exception {
        String message = rest(ADIR, "itemTypes", "{\"ids\":\"[\\\"a.txt\\\",\\\"docs\\\"]\"}", 400);
        assertThat(message).contains("ids: must be a JSON array, got the string \"[\\\"a.txt\\\",\\\"docs\\\"]\""
                + SEND_ARRAY);
        assertThat(message).doesNotContain("is one string with");
    }

    @Test void mcpHistoryForgetArrayTextIsRefused() throws Exception {
        Recorder recorder = new Recorder(ADIR);
        assertThat(callText(recorder, "historyForget", "{\"items\":\"[\\\"a.txt\\\",\\\"docs\\\"]\"}"))
                .isEqualTo("Error [BAD_ARGUMENT]: items: must be a JSON array, got the string "
                        + "\"[\\\"a.txt\\\",\\\"docs\\\"]\"" + SEND_ARRAY);
        assertThat(recorder.calls).isEmpty();
    }

    @Test void mcpKbtMergeArrayTextIsRefused() throws Exception {
        String text = callText(new Recorder(KBT), "merge", "{\"ids\":\"[\\\"Carol\\\",\\\"Person\\\"]\"}");
        assertThat(text).isEqualTo("Error [BAD_ARGUMENT]: ids: must be a JSON array, got the string "
                + "\"[\\\"Carol\\\",\\\"Person\\\"]\"" + SEND_ARRAY);
        assertThat(text).doesNotContain("send an array:");
    }

    @Test void patternRefusedItemGetsTheSameAdvice() throws Exception {
        String text = callText(new Recorder(ADIR), "concepts", "{\"paths\":\"[\\\"docs=off\\\"]\"}");
        assertThat(text).isEqualTo("Error [BAD_ARGUMENT]: paths: must be a JSON array, got the string "
                + "\"[\\\"docs=off\\\"]\"" + SEND_ARRAY);
    }

    @Test void acceptSingleArrayTypeTooAndEmptyArray() throws Exception {
        assertThat(callText(new Recorder(ADIR), "tag", "{\"tags\":\"[\\\"x\\\"]\"}")).endsWith(SEND_ARRAY);
        assertThat(callText(new Recorder(ADIR), "historyForget", "{\"items\":\"[]\"}")).endsWith(SEND_ARRAY);
    }

    @Test void textThatIsNoSingleArrayIsAsBefore() throws Exception {
        Recorder recorder = new Recorder(ADIR);
        // no JSON: one item
        assertThat(callText(recorder, "historyForget", "{\"items\":\"[WIP] title\"}")).doesNotContain("Error");
        assertThat(callText(recorder, "historyForget", "{\"items\":\"[1] [2]\"}")).doesNotContain("Error");
        assertThat(callText(recorder, "historyForget", "{\"items\":\"{\\\"a\\\":1}\"}")).doesNotContain("Error");
        assertThat(recorder.calls).hasSize(3);
        assertThat(recorder.calls.get(0)).containsEntry("items", List.of("[WIP] title"));
        // a,b: the round-23 split hint, as before
        assertThat(callText(new Recorder(ADIR), "itemTypes", "{\"ids\":\"a,b\"}"))
                .contains("is one string with \",\" in it; to give several, send an array: [\"a\",\"b\"]");
        // the array itself works
        assertThat(rest(ADIR, "historyForget", "{\"items\":[\"a.txt\"]}", 200)).isEmpty();
    }

    @Test void theCliRefusesTooSinceRoundTwentySeven() {
        // round 26 left the CLI unchanged (one item, as typed); round 27 refuses an array's JSON text there too
        Run run = run(ADIR, "historyForget --items '[\"a.txt\"]'");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("--items: is the JSON text of an array; give each item as its own --items "
                + "(--items a.txt)");
        assertThat(recorded(ADIR, "historyForget --items a.txt")).containsKey("items");
    }

    // ── 2. A case-flipped one-letter option ──────────────────────────────────

    @Test void caseFlipIsNoHintWhereAnotherOptionOfTheLetterTakesTheValue() {
        Run run = run(KBT, "set -P /data/x -v 1");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).doesNotContain("did you mean -p");
        assertThat(run.err()).doesNotContain("did you mean");
        // with --pointer given, -p (--path) is the only one left
        assertThat(run(KBT, "set --pointer /a -P /data/x").err()).contains("did you mean -p (--path)?");
    }

    @Test void goodCaseFlipHintsStay() {
        // --name takes "5" too, so -N 5 is told only where no other n-option takes it
        assertThat(run(KBT, "find -N 5").err()).doesNotContain("did you mean -n");
        assertThat(run(KBT, "find --name x -N 5").err()).contains("did you mean -n (--limit)?");
        assertThat(run(KBT, "find -F x").err()).contains("did you mean -f (--focus)?");
        assertThat(run(KBT, "find -Q x").err()).contains("did you mean -q (--query)?");
        assertThat(run(KBT, "find -G x").err()).contains("did you mean -g (--repo)?");
    }

    // ── 3. A blank value ────────────────────────────────────────────────────

    @Test void aBlankValueIsToldOnlyThat() throws Exception {
        Run run = run(ADIR, "keysBind -w '  '");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.err()).contains("--word: must not be blank");
        assertThat(run.err()).doesNotContain("lower-case word");
        assertThat(callText(new Recorder(ADIR), "keysBind", "{\"word\":\"  \"}")).doesNotContain("lower-case word");
        // a value that is not blank is still told the pattern
        assertThat(run(ADIR, "keysBind -w 'A b'").err()).contains("must be a lower-case word");
    }
}
