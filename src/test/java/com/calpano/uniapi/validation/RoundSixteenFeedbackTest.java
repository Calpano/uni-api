package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.CrossSiteGuard;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.OperationError;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.List;
import java.util.stream.Stream;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.BCARD15;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.SHANNON15;
import static com.calpano.uniapi.validation.RoundFifteenFeedbackTest.shell;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundNineFeedbackTest.raw;
import static com.calpano.uniapi.validation.RoundThirteenFeedbackTest.*;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-16 feedback, decided 2026-12-12: four rounds of tightening the "did you mean" of surplus words were each
 * followed by new wrong hints, which agents ran (a message sent with {@code --force}, a write without its dry run).
 * The loop is ended by cutting the hints down to a core that cannot be wrong: the whole line only where every word goes
 * to a missing required option in declaration order and nothing else could take any of them; one word for the
 * operation's only option, an enum's exact value, a format, an option's name; a word right after a free-text value is
 * told to quote it (round 17: in a note that names no option); a list's "repeat the option" only where nothing is in doubt. The table holds every wrong-hint repro
 * of rounds 13 to 16 (through {@link RoundFifteenFeedbackTest#cases()}) and the right hints kept. Also {@code -h} where
 * a command has an option {@code h}, {@code --json} against {@code --format text}, a switch given a word, the wording of
 * {@code --json=false} and {@code --json --json}, the refused WebSocket upgrade's body, and refusals without Java
 * method names.
 */
class RoundSixteenFeedbackTest {

    // ── The downstream operations of round 16, modelled as they declare them ──

    /** kbase-tool: put and remove with an optional --versions list and a --dryRun switch; merge with --dryRun. */
    static final ApiDefinition KBT16 = api("kbt", "1")
            .operation(operation("put").param(single("path", stringType().build()).shortAlias("p").build())
                    .param(single("graph", stringType().build()).shortAlias("g").required(true).build())
                    .param(single("json", objectType().build()).required(true).build())
                    .param(list("versions", stringType().build()).build())
                    .param(flag("dryRun").build())
                    .build())
            .operation(operation("remove").param(single("path", stringType().build()).shortAlias("p").build())
                    .param(single("graph", stringType().build()).shortAlias("g").required(true).build())
                    .param(single("id", stringType().build()).shortAlias("i").required(true).build())
                    .param(list("versions", stringType().build()).build())
                    .param(flag("dryRun").build())
                    .build())
            .operation(operation("merge").param(single("path", stringType().build()).shortAlias("p").build())
                    .param(single("graph", stringType().build()).shortAlias("g").required(true).build())
                    .param(list("ids", stringType().build()).required(true).build())
                    .param(single("into", stringType().build()).required(true).build())
                    .param(list("versions", stringType().build()).build())
                    .param(flag("dryRun").build())
                    .build())
            .build();

    /** adir: findFiles and completePath, with results, so that --format json|text exists. */
    static final ApiDefinition ADIR16 = api("adir", "1")
            .operation(operation("findFiles")
                    .param(single("root", stringType().notBlank().build()).shortAlias("r").required(true).build())
                    .param(single("query", stringType().notBlank().build()).shortAlias("q").required(true).build())
                    .param(single("limit", integerType().minValue(0).build()).defaultValue(200).shortAlias("n").build())
                    .param(flag("wait").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("completePath")
                    .param(single("query", stringType().notBlank().build()).shortAlias("q").required(true).build())
                    .param(single("limit", integerType().minValue(1).build()).defaultValue(20).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    /** backcard: set with -v, issues with free-text filters, a --status list, a --sort enum and a --text switch. */
    static final ApiDefinition BCARD16 = api("bcard", "1")
            .operation(operation("set")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(single("id", stringType().notBlank().build()).shortAlias("i").required(true).build())
                    .param(single("key", stringType().notBlank().build()).shortAlias("k").required(true).build())
                    .param(single("value", stringType().build()).shortAlias("v").build())
                    .result(result(objectType().build()).build())
                    .build())
            .operation(operation("issues")
                    .param(single("root", stringType().defaultValue(".").build()).shortAlias("r").build())
                    .param(single("query", stringType().build()).shortAlias("q").build())
                    .param(single("assignee", stringType().build()).shortAlias("a").build())
                    .param(list("status", stringType().enumValues("open", "done").build()).shortAlias("s").build())
                    .param(single("sort", stringType().enumValues("size", "date").build()).build())
                    .param(flag("text").build())
                    .param(single("limit", integerType().minValue(1).build()).build())
                    .result(result(objectType().build()).build())
                    .build())
            .build();

    // ── 1. The table ──────────────────────────────────────────────────────────

    static Stream<Case> round16() {
        return Stream.of(
                // kbt: a name=value of an option is no list value; a repeat of a given value, or a list given twice
                c("kbt", KBT16, "put -g people --json {\"a\":1} --versions v1 dryRun=true", null,
                        "!repeat the option", "\"dryRun=true\": is not expected"),
                c("kbt", KBT16, "put -g people --json {\"a\":1} dryRun=true", null, "!--versions"),
                c("kbt", KBT16, "remove -g people -i Alice --versions v2 dryRun=false", null, "!repeat the option"),
                c("kbt", KBT16, "remove -g people -i Alice dryRun=false", null, "!quote it", "!--versions"),
                c("kbt", KBT16, "merge -g people --ids Alice --ids Bob Alice --dryRun", null, "!repeat the option",
                        "--into: is required"),
                // adir: --limit takes 5 as well, so it is no --query 5
                c("adir", ADIR16, "findFiles -r T 5", null, "!--query 5", "--query: is required"),
                c("adir", ADIR16, "findFiles T 5", null, "!--query 5"),
                c("adir", ADIR16, "completePath 5", null, "!--query 5", "--query: is required"),
                // shannon: a word after a free-text value may be the rest of it; round 17's note, which named no
                // option, is gone since round 22: no hint at all
                c("shannon", SHANNON15, "send_message --target bob --text thanks for", null, "!--force",
                        "\"for\": is not expected; send_message takes no positional arguments\n", "!quoted"),
                c("shannon", SHANNON15, "send_message --target bob --text please force push", null, "!--force ",
                        "\"force\": is not expected; send_message takes no positional arguments\n", "!quoted"),
                c("shannon", SHANNON15, "broadcast_message --text hi include", null, "!quoted", "!--text '"),
                // bcard
                c("bcard", BCARD16, "set -i X -k text -v some more text", null, "!--format", "!quoted",
                        "!--value '"),
                c("bcard", BCARD16, "issues -q issue status", null, "!--status", "!quoted", "!--query '"),
                c("bcard", BCARD16, "issues -a max size", null, "!--sort", "!quoted", "!--assignee '"),
                c("bcard", BCARD16, "set -i X -k k -v max root", null, "!--root ", "!quoted", "!--value '"),
                c("bcard", BCARD16, "issues --status open tex", null, "!--text"),
                c("bcard", BCARD16, "issues --json tex", null, "!--text"),
                c("bcard", BCARD16, "issues tex", null, "!--text"),
                c("shannon", SHANNON15, "send_message --target bob --text hi --priority now for", null, "!--force"),
                c("shannon", SHANNON15, "send_message --target bob --text hi --priority now force", null, "!--force"),
                c("kbt", KBT, "split -g G -i n1 --newId n2 --take a dry", null, "!--dryRun"),

                // ── kept: right hints the core rules still give
                c("bcard", ISSUES, "issue nosuch -r D", "--id nosuch", "!--id: is required"),
                c("bcard", ISSUES, "issues D", "--repo D"),
                c("adir", ADIR16, "findFiles T Invoice", "adir findFiles --root T --query Invoice", "!is required"),
                c("adir", ADIR16, "findFiles T Invoice --wait", "adir findFiles --root T --query Invoice --wait"),
                c("adir", ADIR16, "completePath src", "--query src"),
                c("bcard", BCARD15, "files docs", "--root docs"),
                c("bcard", BCARD15, "counts done", "--state done"),
                // a case-sensitive enum: DONE is not done, and --state DONE would fail again
                c("bcard", BCARD15, "counts DONE", null),
                c("bcard", BCARD15, "issues json", "--format json"),
                c("bcard", BCARD15, "counts prio", "--prio <text>"),
                c("bcard", BCARD16, "issues --status open done", null,
                        "\"done\": is not expected; to give several, repeat the option: --status open --status done"),
                c("bcard", BCARD16, "issues --text yes", null,
                        "\"yes\": is not expected; --text is a switch; give --text", "!--text=false"),

                // ── lost: right hints before, none now
                c("adir", ADIR16, "findFiles T Invoice 5", null),
                c("shannon", SHANNON15, "send_message bob hello now", null),
                c("bcard", BCARD15, "issues 5", null),
                c("xweb", XWEB, "readTree 1 target/r13/tree", null),
                c("kbt", KBT, "split -g G -i n1 --newId n2 dry", null, "!--dryRun"),
                c("shannon", SHANNON15, "broadcast_message hello nwo", null, "!--priority"));
    }

    static Stream<Case> cases() {
        return Stream.concat(round16(), RoundFifteenFeedbackTest.cases());
    }

    /** No case of rounds 13 to 16 is told a line that is not its expected one; most are told none. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void surplusWords(Case c) {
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

    // ── 2. -h where a command has an option h ────────────────────────────────

    @Test void dashHWithAnOptionNamedH() {
        Run run = cli(XWEB, "place", "-r", "R", "-i", "n1", "-x", "1", "-y", "2", "-w", "3", "-h", "4");
        assertThat(run.exit()).isEqualTo(2);
        assertThat(run.out()).isEmpty();
        assertThat(run.err()).isEqualTo("Error [BAD_ARGUMENT]: -h is help here; the option h is --h: --h 4\n"
                + "Try 'xweb place --help' for more information.\n");
        // alone it is help, as everywhere
        Run help = cli(XWEB, "place", "-h");
        assertThat(help.exit()).isEqualTo(0);
        assertThat(help.out()).startsWith("Usage: xweb place");
        // a command without an option h: -h is help
        assertThat(cli(XWEB, "readTree", "-p", "T", "-h").exit()).isEqualTo(0);
        // --h is the option
        assertThat(cli(XWEB, "place", "-r", "R", "-i", "n1", "-x", "1", "-y", "2", "-w", "3", "--h", "4").exit())
                .isEqualTo(0);
    }

    // ── 3. --json and --format ────────────────────────────────────────────────

    @Test void jsonAgainstAnotherFormatIsAContradiction() {
        for (String[] args : List.of(new String[]{"counts", "--json", "--format", "text"},
                new String[]{"counts", "--format", "text", "--json"})) {
            Run run = cli(BCARD15, args);
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.out()).isEmpty();
            // with --json on the line, the error is JSON, and no Try line follows (spec-cli)
            assertThat(run.err()).startsWith("{\"error\":{\"code\":\"BAD_ARGUMENT\",\"message\":\"--json: asks for JSON "
                    + "and --format for text; give one of them\"");
        }
        assertThat(cli(BCARD15, "counts", "--json", "--format", "json").exit()).isEqualTo(0);
        assertThat(cli(BCARD15, "counts", "--format", "JSON", "--json").exit()).isEqualTo(0);
        assertThat(cli(BCARD15, "counts", "--json", "--format", "jsn").err()).contains("did you mean json?");
    }

    @Test void jsonTakesNoValueAndIsGivenOnce() {
        // round 22: --json=false is taken, as a switch of the operation's is (it was "takes no value")
        Run off = cli(BCARD15, "counts", "--json=false");
        assertThat(off.exit()).isEqualTo(0);
        assertThat(off.err()).isEmpty();
        assertThat(cli(BCARD15, "counts", "--json", "--json").err()).startsWith("{\"error\":{\"code\":\"BAD_ARGUMENT\","
                + "\"message\":\"--json: is given more than once; give it once\"");
        assertThat(cli(SHANNON15, "send_message", "--target", "a", "--target", "b", "--text", "x").err())
                .contains("--target: is given more than once; it takes one value");
    }

    @Test void aSwitchGivenAWord() {
        Run run = cli(KBT16, "put", "-g", "people", "--json", "{}", "--dryRun", "yes");
        assertThat(run.exit()).isEqualTo(2);
        // round 23: a yes is told the form it meant, not --dryRun=false besides
        assertThat(run.err()).contains("\"yes\": is not expected; --dryRun is a switch; give --dryRun\n");
        // another word after a switch is a surplus word as before
        assertThat(cli(KBT16, "put", "-g", "people", "--json", "{}", "--dryRun", "later").err())
                .contains("\"later\": is not expected; put takes no positional arguments");
    }

    // ── 4. The refused WebSocket upgrade, the refusals' words ─────────────────

    @Test void aRefusedWebSocketUpgradeHasTheJsonBody() throws Exception {
        UniApiRestServer server = new UniApiRestServer(new RoundNineFeedbackTest.Executor())
                .routes(c -> c.routes.ws("/ws", ws -> ws.onMessage(m -> m.send("x"))))
                .start(LOOPBACK, 0);
        try {
            var response = raw(server.port(), "GET", "/ws", null, "Origin", "http://evil.example",
                    "Upgrade", "websocket", "Connection", "Upgrade",
                    "Sec-WebSocket-Key", "dGhlIHNhbXBsZSBub25jZQ==", "Sec-WebSocket-Version", "13");
            assertThat(response.status()).isEqualTo(403);
            assertThat(response.headers().get("content-type")).startsWith("application/json");
            assertThat(response.body()).startsWith("{\"code\":\"FORBIDDEN_ORIGIN\",\"message\":\"Requests from a page "
                    + "of \\\"http://evil.example\\\" are not allowed");
        } finally {
            server.stop();
        }
    }

    @Test void refusalsNameNoJavaMethods() {
        CrossSiteGuard guard = new CrossSiteGuard().machineNames(List::of).machineAddresses(List::of);
        List<@Nullable OperationError> refusals = List.of(
                guard.check("evil.example", null, true),
                guard.check("evil.example", null, false),
                guard.check("localhost", "http://evil.example", true),
                new CrossSiteGuard().machineNames(List::of).allowedHosts("a.example").check("10.0.0.5", null, false),
                new CrossSiteGuard().machineNames(List::of).allowedHosts("*")
                        .check("evil.example", "http://evil.example", false));
        for (OperationError e : refusals) {
            assertThat(e).isNotNull();
            assertThat(e.message()).doesNotContain("(..)");
            assertThat(e.message()).contains("the application can allow");
        }
    }
}
