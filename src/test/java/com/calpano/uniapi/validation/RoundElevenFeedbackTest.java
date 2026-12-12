package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.CrossSiteGuard;
import com.calpano.uniapi.adapter.MachineNames;
import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpSseServer;
import com.calpano.uniapi.adapter.mcp.McpStreamableServer;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.OperationError;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundNineFeedbackTest.raw;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-11 feedback, decided 2026-12-11: this machine's own names pass the {@code Host} check, an additive
 * {@code alsoAllowedHosts(..)} that every message advises, the messages' wording and hints, the CLI's extra commands,
 * help and suggestions, and surplus words that line up with missing options.
 */
class RoundElevenFeedbackTest {

    static final String SET = RoundNineFeedbackTest.SET;

    static String code(OperationError e) {
        return e == null ? null : e.code();
    }

    /** A guard whose machine is {@code MaxxBook}, whatever machine runs the test. */
    static CrossSiteGuard maxxBook() {
        return new CrossSiteGuard().machineNames(() -> MachineNames.variants(List.of("MaxxBook.local")));
    }

    // ── 1. This machine's own names ───────────────────────────────────────────

    @Nested
    class OwnNames {
        @Test void variants() {
            Set<String> v = MachineNames.variants(java.util.Arrays.asList("MaxxBook.local", "maxxbook.fritz.box.",
                    "build-07", "192.168.1.20", "localhost", " ", null, "a..b", "bad name"));
            assertThat(v).containsExactly("maxxbook.local", "maxxbook", "maxxbook.fritz.box", "build-07",
                    "build-07.local");
        }

        @Test void areAnsweredOnEveryInterface() {
            CrossSiteGuard guard = maxxBook();
            // the phone on the LAN: curl -H 'Host: MaxxBook.local:PORT' http://<LAN-IP>:PORT/...
            assertThat(guard.check("MaxxBook.local:8080", null, false)).isNull();
            assertThat(guard.check("maxxbook.local.:8080", null, false)).isNull();
            assertThat(guard.check("MAXXBOOK:8080", null, true)).isNull();   // a dotless name over the loopback too
            assertThat(guard.check("maxxbook.local", null, true)).isNull();
            // its page is the server's own, and a page of that name on another port is this machine's, as localhost's
            assertThat(guard.check("maxxbook.local:8080", "http://MaxxBook.local:8080", false)).isNull();
            assertThat(guard.check("192.168.1.20:8080", "http://maxxbook.local:5173", false)).isNull();
            // allowedHosts does not hold them out, as it does not hold out host.docker.internal
            assertThat(maxxBook().allowedHosts("localhost").check("maxxbook.local:8080", null, false)).isNull();
        }

        @Test void lookAlikesAndOtherNamesAreNot() {
            CrossSiteGuard guard = maxxBook();
            assertThat(code(guard.check("maxxbook.local.evil.example", null, false))).isEqualTo("FORBIDDEN_HOST");
            assertThat(code(guard.check("evil.example", null, true))).isEqualTo("FORBIDDEN_HOST");
            assertThat(code(guard.check("otherbook.local", null, false))).isEqualTo("FORBIDDEN_HOST");
            assertThat(code(guard.check("localhost:8080", "http://maxxbook.local.evil.example", false)))
                    .isEqualTo("FORBIDDEN_ORIGIN");
        }

        @Test void canBeTurnedOff() {
            CrossSiteGuard none = new CrossSiteGuard().machineNames(List::of);
            assertThat(code(none.check("maxxbook.local:8080", null, false))).isEqualTo("FORBIDDEN_HOST");
        }

        @Test void areAskedForOnlyWhereARequestWouldBeRefused() {
            List<String> asked = new ArrayList<>();
            CrossSiteGuard guard = new CrossSiteGuard().machineNames(() -> {
                asked.add("x");
                return Set.of("maxxbook.local");
            });
            assertThat(guard.check("localhost:8080", "http://localhost:5173", true)).isNull();
            assertThat(guard.check("192.168.1.20:8080", "http://192.168.1.20:8080", false)).isNull();
            assertThat(guard.check("api:8080", "http://api:8080", false)).isNull();
            assertThat(asked).isEmpty();
            assertThat(guard.check("maxxbook.local:8080", null, false)).isNull();
            assertThat(asked).hasSize(1);
        }

        @Test void theSystemsNamesAreNeverLoopbackNamesOrAddresses() {
            Set<String> names = MachineNames.system().get();
            for (String n : names) {
                assertThat(CrossSiteGuard.isLoopbackName(n)).isFalse();
                assertThat(CrossSiteGuard.isIpLiteral(n)).isFalse();
                assertThat(n).isEqualTo(n.toLowerCase(java.util.Locale.ROOT));
            }
        }

        @Test void overHttp() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new RoundNineFeedbackTest.Executor()).start(LOOPBACK, 0);
            server.guard().machineNames(() -> MachineNames.variants(List.of("MaxxBook.local")));
            try {
                int port = server.port();
                assertThat(raw(port, "POST", "/api/operations/set", SET, "Content-Type", "application/json",
                        "Host", "MaxxBook.local:" + port).status()).isEqualTo(204);
                assertThat(raw(port, "GET", "/openapi.json", null, "Host", "evil.example:" + port).status())
                        .isEqualTo(403);
            } finally {
                server.stop();
            }
        }
    }

    // ── 2. alsoAllowedHosts(..) adds; allowedHosts(..) restricts ──────────────

    @Nested
    class AlsoAllowedHosts {
        @Test void addsANameAndRefusesNothingElse() {
            CrossSiteGuard guard = maxxBook().alsoAllowedHosts("MyBox.fritz.box.", "api.example.com:8443");
            assertThat(guard.alsoAllowedHosts()).containsExactly("mybox.fritz.box", "api.example.com:8443");
            assertThat(guard.check("mybox.fritz.box:8080", "http://mybox.fritz.box:8080", false)).isNull();
            assertThat(guard.check("mybox.fritz.box", null, true)).isNull();
            assertThat(guard.check("api.example.com:8443", null, false)).isNull();
            assertThat(code(guard.check("api.example.com:9999", null, false))).isEqualTo("FORBIDDEN_HOST");
            // the phone by address and the container by service name still pass: the trap of round 10 is gone
            assertThat(guard.check("192.168.1.20:8080", "http://192.168.1.20:8080", false)).isNull();
            assertThat(guard.check("api:8080", null, false)).isNull();
            assertThat(code(guard.check("evil.example", null, false))).isEqualTo("FORBIDDEN_HOST");
        }

        @Test void allowedHostsStillRestricts() {
            CrossSiteGuard only = maxxBook().allowedHosts("mybox.fritz.box");
            assertThat(only.check("mybox.fritz.box", null, false)).isNull();
            OperationError byAddress = only.check("192.168.1.20:8080", null, false);
            assertThat(code(byAddress)).isEqualTo("FORBIDDEN_HOST");
            // following the advice works: the address added, nothing else refused
            assertThat(byAddress.message()).contains("the application can allow it");
            assertThat(only.alsoAllowedHosts("192.168.1.20").check("192.168.1.20:8080", null, false)).isNull();
        }

        @Test void starTurnsTheCheckOff() {
            assertThat(maxxBook().alsoAllowedHosts("*").check("evil.example", null, true)).isNull();
        }

        @Test void everyMessageAdvisesTheAdditiveOne() {
            List<OperationError> refusals = List.of(
                    maxxBook().check("evil.example", null, true),
                    maxxBook().check("evil.example", null, false),
                    maxxBook().allowedHosts("a.example").check("evil.example", null, false),
                    maxxBook().allowedHosts("a.example").check("10.0.0.5", null, false),
                    maxxBook().allowedHosts("*").check("evil.example", "http://evil.example", false));
            for (OperationError e : refusals) {
                // round 16: the advice in words an end user can act on; the method goes to the log
                assertThat(e.message()).contains("the application can allow");
                assertThat(e.message()).doesNotContain("allowedHosts");
                assertThat(e.message()).doesNotContain("(..)");
            }
        }

        @Test void onEveryServer() {
            RoundNineFeedbackTest.Executor executor = new RoundNineFeedbackTest.Executor();
            assertThat(new UniApiRestServer(executor).alsoAllowedHosts("a.example").guard().alsoAllowedHosts())
                    .containsExactly("a.example");
            assertThat(new McpStreamableServer(executor).alsoAllowedHosts("a.example").guard().alsoAllowedHosts())
                    .containsExactly("a.example");
            assertThat(new McpSseServer(executor).alsoAllowedHosts("a.example").guard().alsoAllowedHosts())
                    .containsExactly("a.example");
        }
    }

    // ── 3. FORBIDDEN_HOST wording and hints ───────────────────────────────────

    @Nested
    class Messages {
        @Test void listsThisMachinesNamesAndWhatWasAddedQuotesWithoutPort() {
            OperationError e = maxxBook().allowedLoopbackHosts("host.orb.internal").alsoAllowedHosts("mybox.lan")
                    .check("evil.example:8080", null, false);
            assertThat(e.message()).isEqualTo("This server answers requests to IP addresses, names without a dot (a "
                    + "container's service name), localhost, 127.0.0.1, [::1], host.orb.internal, mybox.lan and this "
                    + "machine's own names (its host name, host.docker.internal and similar), not to \"evil.example\": "
                    + "a page whose DNS name points to this server is refused (DNS rebinding); the application can allow "
                    + "it where it is reached by a DNS name, behind a reverse proxy or by its domain");
            // the machine's name itself is not told: a rebound page reads the answer
            assertThat(e.message()).doesNotContain("maxxbook");
        }

        @Test void hintsReplaceTheAdvice() {
            CrossSiteGuard guard = maxxBook().hostHint("start it with --allow-host <name>")
                    .originHint("start it with --allow-origin <origin>");
            assertThat(guard.check("evil.example:8080", null, false).message())
                    .endsWith("(DNS rebinding); start it with --allow-host <name>");
            assertThat(guard.check("evil.example:8080", null, true).message())
                    .endsWith("(DNS rebinding); start it with --allow-host <name>");
            assertThat(guard.check("localhost", "https://other.example", true).message())
                    .endsWith("; start it with --allow-origin <origin>");
            assertThat(maxxBook().hostHint(" ").check("evil.example", null, true).message())
                    .endsWith("the application can allow it");
        }
    }

    // ── 4. CLI: extra commands, help, suggestions ─────────────────────────────

    static final ApiDefinition CLI = api("xweb", "1")
            .operation(operation("greet").param(single("name", stringType().build()).build()).build())
            .operation(operation("set")
                    .param(single("id", stringType().build()).required(true).build())
                    .param(single("key", stringType().build()).required(true).build())
                    .param(single("value", stringType().build()).required(true).build())
                    .param(single("note", stringType().build()).build())
                    .param(flag("force").build())
                    .build())
            .operation(operation("tag")
                    .param(single("id", stringType().build()).required(true).build())
                    .param(single("count", integerType().build()).required(true).build())
                    .param(single("label", stringType().build()).build())
                    .param(single("colour", stringType().build()).build())
                    .build())
            .build();

    record Run(int exit, String out, String err) {}

    static Run cliWith(java.util.function.Consumer<UniApiCliRunner> configure, String... args) {
        StringWriter out = new StringWriter(), err = new StringWriter();
        UniApiCliRunner runner = new UniApiCliRunner(new RoundFourFeedbackTest.Recorder(CLI), new PrintWriter(out),
                new PrintWriter(err));
        configure.accept(runner);
        int exit = runner.run(args);
        return new Run(exit, out.toString(), err.toString());
    }

    static Run cli(String... args) {
        return cliWith(r -> r.extraCommand("serve", "Starts the web server").extraCommand("mcp", "Serves MCP on stdio"),
                args);
    }

    @Nested
    class ExtraCommands {
        @Test void areListedInTheRootsHelp() {
            Run help = cli("--help");
            assertThat(help.exit()).isEqualTo(0);
            assertThat(RoundFourFeedbackTest.flat(help.out())).contains("serve Starts the web server");
            assertThat(RoundFourFeedbackTest.flat(help.out())).contains("mcp Serves MCP on stdio");
            assertThat(RoundFourFeedbackTest.flat(help.out())).contains("help Shows the help of a command");
        }

        @Test void areSuggested() {
            Run run = cli("srve");
            assertThat(run.exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
            assertThat(run.err()).contains("Unknown operation \"srve\"; did you mean serve?");
            assertThat(cli("srve", "--help").exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
        }

        @Test void aHandlerIsRunWithTheRest() {
            List<List<String>> calls = new ArrayList<>();
            Run run = cliWith(r -> r.extraCommand("serve", "Starts the web server", rest -> {
                calls.add(rest);
                return 7;
            }), "serve", "--port", "8080");
            assertThat(run.exit()).isEqualTo(7);
            assertThat(calls).containsExactly(List.of("--port", "8080"));
            calls.clear();
            assertThat(cliWith(r -> r.extraCommand("serve", "Starts", rest -> {
                calls.add(rest);
                return 0;
            }), "help", "serve").exit()).isEqualTo(0);
            assertThat(calls).containsExactly(List.of("--help"));
        }

        @Test void withoutAHandlerRunSaysSo() {
            // round 13: UNKNOWN_OPERATION, neutral (was INTERNAL_ERROR, "… runs itself, and it did not")
            Run run = cli("serve");
            assertThat(run.exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
            assertThat(run.err()).contains("serve is not available here; run \"xweb serve\" directly");
        }

        @Test void anOperationOfTheSameNameWins() {
            Run run = cliWith(r -> r.extraCommand("greet", "Not this one", rest -> 9), "greet", "--name", "A");
            assertThat(run.exit()).isEqualTo(0);
        }
    }

    @Nested
    class Help {
        @Test void helpOptionsAreSuggested() {
            Run root = cli("--hlp");
            assertThat(root.exit()).isEqualTo(StandardErrors.BAD_ARGUMENT.resolvedExitCode());
            // worded as a command's unknown option since round 19 (was Unknown option "--hlp"; did you mean --help?)
            assertThat(root.err()).contains("--hlp: is not a parameter of xweb; did you mean --help?");
            assertThat(cli("--versio").err()).contains("did you mean --version?");
            Run command = cli("greet", "--hlp");
            assertThat(command.err()).contains("--hlp: is not a parameter of greet; did you mean --help?");
            // a parameter that is similar wins
            assertThat(cli("greet", "--nme", "A").err()).contains("did you mean --name?");
        }

        @Test void helpFirstThenAnUnknownCommand() {
            Run run = cli("--help", "nosuchcmd");
            assertThat(run.exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
            assertThat(run.err()).contains("Unknown operation \"nosuchcmd\"");
            assertThat(cli("--help", "greet").exit()).isEqualTo(0);
        }

        @Test void helpCommand() {
            Run root = cli("help");
            assertThat(root.exit()).isEqualTo(0);
            assertThat(root.out()).contains("greet");
            Run greet = cli("help", "greet");
            assertThat(greet.exit()).isEqualTo(0);
            assertThat(greet.out()).contains("--name");
            Run unknown = cli("help", "nosuchcmd");
            assertThat(unknown.exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
            assertThat(unknown.err()).contains("Unknown operation \"nosuchcmd\"");
            assertThat(cli("hlp").err()).contains("did you mean help?");
        }
    }

    // ── 5. Surplus words that line up with missing options ────────────────────

    @Nested
    class LineUp {
        @Test void requiredOptionsInOrder() {
            // round 14: --id abc --key status --note open, the required --value forgotten, is a reading too, so there
            // is no hint (was: did you mean --id abc --key status --value open?)
            Run run = cli("set", "abc", "status", "open");
            assertThat(run.exit()).isEqualTo(StandardErrors.BAD_ARGUMENT.resolvedExitCode());
            assertThat(run.err()).doesNotContain("did you mean");
            assertThat(run.err()).contains("\"abc\": is not expected; set takes no positional arguments");
            assertThat(run.err()).contains("--value: is required");
        }

        @Test void thenTheOptionalOnes() {
            // round 14: the optional --note is a text option, which is a guess (was: did you mean --id abc --key
            // status --value open --note 'a note'?)
            Run run = cli("set", "abc", "status", "open", "a note");
            assertThat(run.err()).doesNotContain("did you mean");
        }

        @Test void onlyWhereUnambiguous() {
            // a word that does not fit its option's type
            assertThat(cli("tag", "abc", "many").err()).doesNotContain("did you mean");
            // round 14: the whole line; round 16: only where every word goes to a missing option, which 5 does not
            assertThat(cli("tag", "abc", "5").err()).doesNotContain("did you mean");
            // fewer words than missing options
            assertThat(cli("set", "abc", "status").err()).doesNotContain("did you mean");
            // two optional options for one word left over
            assertThat(cli("tag", "abc", "5", "red").err()).doesNotContain("did you mean");
            // an option given that is unknown: its own suggestion, no line
            assertThat(cli("set", "--idd", "abc", "status", "open").err()).doesNotContain("--key status --value open");
        }
    }
}
