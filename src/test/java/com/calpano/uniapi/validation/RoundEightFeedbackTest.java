package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.Hosts;
import com.calpano.uniapi.adapter.mcp.McpStreamableServer;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.param.StringType;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.flat;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.calpano.uniapi.validation.RoundSevenFeedbackTest.Recorder;
import static com.calpano.uniapi.validation.RoundSevenFeedbackTest.details;
import static com.calpano.uniapi.validation.RoundSevenFeedbackTest.firstError;
import static com.calpano.uniapi.validation.RoundSevenFeedbackTest.mcpPost;
import static com.calpano.uniapi.validation.RoundSevenFeedbackTest.request;
import static com.google.common.truth.Truth.assertThat;

/**
 * The decisions of 2026-12-11 on the eighth round of downstream feedback: one test group per item. See
 * {@code doc/features/argument-validation.adoc}, {@code api-wide-errors.adoc}, {@code cli-customisation.adoc} and
 * {@code content-negotiation.adoc}.
 */
class RoundEightFeedbackTest {

    static final StringType PRIO = stringType().enumValues("A", "B", "C").build();

    static final ApiDefinition DEF = api("t", "1")
            // adir's searchItems
            .operation(operation("searchItems")
                    .param(single("root", stringType().build()).shortAlias("r").required(true).build())
                    .param(single("query", stringType().build()).shortAlias("q").build())
                    .param(list("hideTypes", stringType().build()).shortAlias("H").build())
                    .param(list("prio", PRIO).split(",").build())
                    .result(result(stringType().build()).build())
                    .build())
            // kbt's split
            .operation(operation("split")
                    .param(single("id", stringType().build()).required(true).build())
                    .param(list("take", stringType().build()).build())
                    .param(single("newId", stringType().build()).required(true).build())
                    .build())
            .operation(operation("people")
                    .param(list("ids", stringType().build()).required(true).build())
                    .build())
            // shannon's session_info
            .operation(operation("session_info")
                    .param(single("target", stringType().build()).required(true).build())
                    .build())
            // bcard's issues: -r forgotten
            .operation(operation("issues")
                    .param(single("root", stringType().build()).shortAlias("r").build())
                    .param(single("limit", integerType().minValue(1).build()).build())
                    .param(flag("all").build())
                    .build())
            .operation(operation("twoFree")
                    .param(single("a", stringType().build()).build())
                    .param(single("b", stringType().build()).build())
                    .build())
            .operation(operation("grant")
                    .param(single("query", stringType().build()).required(true).build())
                    .build())
            .operation(operation("order")
                    .param(single("quantity", integerType().build()).build())
                    .param(single("price", integerType().build()).build())
                    .build())
            .operation(operation("readme")
                    .result(result(stringType().build()).format(Formats.TEXT).build())
                    .build())
            .operation(operation("readTree")
                    .param(single("path", stringType().build()).required(true).build())
                    .result(result(objectType().property("name", stringType().build()).build()).build())
                    .build())
            .build();

    // ── 1. A surplus word after a list option's value ─────────────────────────

    @Nested
    class SurplusAfterAList {
        @Test void repeatTheOption() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "searchItems", "-r", "T", "-q", "a", "-H", "java", "adoc");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(firstError(run)).isEqualTo("Error [BAD_ARGUMENT]: \"adoc\": is not expected; to give several, "
                    + "repeat the option: --hideTypes java --hideTypes adoc");
        }

        @Test void severalWordsAreOneHint() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "searchItems", "-r", "T", "--hideTypes=java", "adoc", "pdf");
            assertThat(firstError(run)).isEqualTo("Error [BAD_ARGUMENT]: \"adoc\": is not expected; to give several, "
                    + "repeat the option: --hideTypes java --hideTypes adoc --hideTypes pdf");
            assertThat(run.err()).doesNotContain("\"pdf\": is not expected");
        }

        @Test void separatedWhereTheListSplits() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "searchItems", "-r", "T", "--prio", "A", "B");
            assertThat(firstError(run)).isEqualTo("Error [BAD_ARGUMENT]: \"B\": is not expected; to give several, "
                    + "repeat the option or separate them with commas: --prio A,B");
        }

        @Test void notForAWordThatIsNoItem() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "searchItems", "-r", "T", "--prio", "A", "stray");
            assertThat(firstError(run)).isEqualTo("Error [BAD_ARGUMENT]: \"stray\": is not expected; searchItems takes no "
                    + "positional arguments");
        }

        @Test void beforeTheMissingOption() {
            // kbt: was "did you mean --newId /label/entries/1?"
            // round 16: with a required option missing, the word may be its value: no hint at all
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "split", "--id", "x", "--take", "/types/0", "/label/entries/1");
            assertThat(run.err()).contains("\"/label/entries/1\": is not expected; split takes no positional arguments\n");
            assertThat(cli(new Recorder(DEF), "split", "--id", "x", "--newId", "y", "--take", "/types/0",
                    "/label/entries/1").err()).contains("\"/label/entries/1\": is not expected; to give several, repeat "
                    + "the option: --take /types/0 --take /label/entries/1");
            assertThat(run.err()).doesNotContain("did you mean --newId");
            assertThat(run.err()).contains("--newId: is required");
        }

        @Test void aRequiredList() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "people", "--ids", "Carol", "Person");
            assertThat(firstError(run)).isEqualTo("Error [BAD_ARGUMENT]: \"Person\": is not expected; to give several, "
                    + "repeat the option: --ids Carol --ids Person");
        }

        @Test void anUnknownOptionIsNotToldTheMissingOne() {
            // round 8 told --to the one missing option, --target; round 18 removed that hint, which named wrong options
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "session_info", "--to", "a", "b");
            assertThat(run.err()).contains("--to: is not a parameter of session_info; the only option is --target\n");
            assertThat(run.err()).contains("\"b\": is not expected; session_info takes no positional arguments\n");
            assertThat(run.err()).doesNotContain("did you mean");
            assertThat(run.err()).contains("--target: is required");
        }

        @Test void aSimilarNameWinsOverTheMissingOne() {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "searchItems", "--rot", "T");
            assertThat(run.err()).contains("--rot: is not a parameter of searchItems; did you mean --root?");
        }
    }

    // ── 3. A surplus word that fits one optional option ───────────────────────

    @Nested
    class FitsOneOption {
        @Test void didYouMeanTheOne() {
            // round 15: --root is free text and issues has more options, and D does not look like a path: no hint
            // (an agent ran such lines); a path still goes to it
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "issues", "D");
            assertThat(firstError(run)).isEqualTo("Error [BAD_ARGUMENT]: \"D\": is not expected; issues takes no positional "
                    + "arguments");
            // round 16: nor a path (--limit is no candidate, but the path rule is gone)
            assertThat(cli(new Recorder(DEF), "issues", "./D").err()).doesNotContain("did you mean");
        }

        @Test void notWhereSeveralFit() {
            // 5 fits --root and --limit; round 12 took the integer --limit, round 16 nothing: --root takes it too
            assertThat(cli(new Recorder(DEF), "issues", "5").err()).doesNotContain("did you mean");
            assertThat(cli(new Recorder(DEF), "twoFree", "x").err()).doesNotContain("did you mean");
        }

        @Test void notAnOptionAlreadyGiven() {
            assertThat(cli(new Recorder(DEF), "issues", "-r", "x", "D").err()).doesNotContain("did you mean");
        }
    }

    // ── 4. Counted once ───────────────────────────────────────────────────────

    @Test void aSuggestedMissingOptionIsNotAlsoRequired() {
        RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "grant", "a");
        assertThat(run.err()).contains("\"a\": is not expected; grant takes no positional arguments; did you mean --query a?");
        assertThat(run.err()).doesNotContain("--query: is required");
        assertThat(run.err()).doesNotContain("invalid arguments");
    }

    // ── 5. Help says commas ───────────────────────────────────────────────────

    @Test void helpSaysCommas() {
        String help = flat(cli(new Recorder(DEF), "searchItems", "--help").out());
        assertThat(help).contains("Each item one of A, B, C; several: repeat the option, or separate them with commas.");
        assertThat(help).doesNotContain("with ,");
    }

    // ── 6. The bind warning ───────────────────────────────────────────────────

    @Test void bindWarningIsNeutralAndOnce() {
        // round 9 added the advice for a container
        assertThat(Hosts.warning("The REST server", "0.0.0.0", 8183)).isEqualTo("The REST server listens on all interfaces "
                + "(0.0.0.0:8183): reachable from other machines; bind 127.0.0.1 to keep it local, or in a container "
                + "publish the port on 127.0.0.1 (-p 127.0.0.1:8183:8183)");
        PrintStream before = System.err;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        System.setErr(new PrintStream(captured, true, StandardCharsets.UTF_8));
        try {
            Hosts.bind("0.0.0.0", "The REST server", 61883);
            Hosts.bind("0.0.0.0", "The REST server", 61883);
        } finally {
            System.setErr(before);
        }
        String log = captured.toString(StandardCharsets.UTF_8);
        assertThat(log).contains("bind 127.0.0.1 to keep it local");
        assertThat(log).doesNotContain("start(port)");
        assertThat(log.split("listens on all interfaces", -1).length - 1).isEqualTo(1);
    }

    // ── 7. Query parameters: rule location, one format ────────────────────────

    @Test void queryParametersInTheWrongPlace() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
        try {
            HttpResponse<String> r = send(server, "POST", "/api/operations/readTree?path=/x", "{}");
            assertThat(JSON.readTree(r.body()).path("details").get(0).path("rule").asText()).isEqualTo("location");
            HttpResponse<String> both = send(server, "POST", "/api/operations/readTree?path=/x", "{\"path\":\"/y\"}");
            assertThat(JSON.readTree(both.body()).path("details").get(0).path("rule").asText()).isEqualTo("location");
            assertThat(details(send(server, "POST", "/api/operations/readme?output_format=json", "{}")))
                    .containsExactly("output_format: is a query parameter, which POST /api/operations/readme does not read; "
                            + "\"json\" is not available: the result has one format, text (text/plain)");
            HttpResponse<String> unknown = send(server, "POST", "/api/operations/readTree?x=1", "{\"path\":\"/x\"}");
            assertThat(JSON.readTree(unknown.body()).path("details").get(0).path("rule").asText()).isEqualTo("unknown");
        } finally {
            server.stop();
        }
    }

    // ── 8. PUT /mcp on the REST server ────────────────────────────────────────

    @Test void putOnMcpAllowsPostAndDelete() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).mcp("/mcp").start(LOOPBACK, 0);
        try {
            HttpResponse<String> put = request(server.port(), "PUT", "/mcp");
            assertThat(put.statusCode()).isEqualTo(405);
            assertThat(put.headers().firstValue("Allow").orElse("")).isEqualTo("POST, DELETE");
            assertThat(JSON.readTree(put.body()).path("message").asText()).contains("use POST or DELETE");
        } finally {
            server.stop();
        }
    }

    // ── 9. Abbreviations ──────────────────────────────────────────────────────

    @Nested
    class Abbreviations {
        @Test void qtyIsQuantity() {
            assertThat(Suggestions.similar("--qty", List.of("--quantity", "--price"))).containsExactly("--quantity");
            assertThat(cli(new Recorder(DEF), "order", "--qty", "3").err()).contains("did you mean --quantity?");
            assertThat(Suggestions.similar("maxRes", List.of("maxResults", "minResults"))).containsExactly("maxResults");
        }

        @Test void theEarlierRulesHold() {
            assertThat(Suggestions.similar("--bogus", List.of("--focus", "--path"))).isEmpty();
            assertThat(Suggestions.similar("get", List.of("set", "list"))).isEmpty();
            assertThat(Suggestions.similar("nosuchcmd", List.of("matchCounts", "matchArchive", "gitRepos"))).isEmpty();
        }

        @Test void notWhereSeveralOrTooShort() {
            // two names it abbreviates: both since round 9 (round 8: neither)
            assertThat(Suggestions.similar("cnt", List.of("count", "content"))).containsExactly("count", "content");
            // a quarter of the name or less: not an abbreviation
            assertThat(Suggestions.similar("cnt", List.of("containerNameText"))).isEmpty();
            assertThat(Suggestions.similar("qt", List.of("quantity"))).isEmpty();
        }
    }

    // ── 2. MCP sessions per the specification ─────────────────────────────────

    static final String INIT = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2025-06-18\"}}";
    static final String LIST = "{\"jsonrpc\":\"2.0\",\"id\":2,\"method\":\"tools/list\"}";

    static void sessionsPerSpec(int port, String path) throws Exception {
        // the server names the session, never the client
        HttpResponse<String> init = mcpPost(port, path, INIT, "Mcp-Session-Id", "chosen-by-attacker");
        assertThat(init.statusCode()).isEqualTo(200);
        String session = init.headers().firstValue("Mcp-Session-Id").orElseThrow();
        assertThat(session).isNotEqualTo("chosen-by-attacker");
        assertThat(mcpPost(port, path, LIST, "Mcp-Session-Id", "chosen-by-attacker").statusCode()).isEqualTo(404);
        // a known session works; an unknown one is 404 with a JSON-RPC error, also for a notification
        assertThat(mcpPost(port, path, LIST, "Mcp-Session-Id", session).statusCode()).isEqualTo(200);
        HttpResponse<String> unknown = mcpPost(port, path, LIST, "Mcp-Session-Id", "no-such-session");
        assertThat(unknown.statusCode()).isEqualTo(404);
        assertThat(JSON.readTree(unknown.body()).path("error").path("message").asText()).contains("initialize");
        assertThat(mcpPost(port, path, "{\"jsonrpc\":\"2.0\",\"method\":\"notifications/initialized\"}",
                "Mcp-Session-Id", "no-such-session").statusCode()).isEqualTo(404);
        // without a header: served, sessions are not required
        assertThat(mcpPost(port, path, LIST).statusCode()).isEqualTo(200);
        // DELETE: ends it, then it is unknown
        assertThat(request(port, "DELETE", path, "Mcp-Session-Id", session).statusCode()).isEqualTo(200);
        assertThat(mcpPost(port, path, LIST, "Mcp-Session-Id", session).statusCode()).isEqualTo(404);
        assertThat(request(port, "DELETE", path, "Mcp-Session-Id", session).statusCode()).isEqualTo(404);
        assertThat(request(port, "DELETE", path).statusCode()).isEqualTo(400);
        // and a client re-initialises without a header
        assertThat(mcpPost(port, path, INIT).headers().firstValue("Mcp-Session-Id")).isPresent();
    }

    @Nested
    class McpSessions {
        @Test void standalone() throws Exception {
            McpStreamableServer server = new McpStreamableServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                sessionsPerSpec(server.port(), McpStreamableServer.PATH);
            } finally {
                server.stop();
            }
        }

        @Test void mounted() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).mcp("/mcp").start(LOOPBACK, 0);
            try {
                sessionsPerSpec(server.port(), "/mcp");
            } finally {
                server.stop();
            }
        }
    }
}
