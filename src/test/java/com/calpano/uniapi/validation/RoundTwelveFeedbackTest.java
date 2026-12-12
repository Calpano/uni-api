package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.CrossSiteGuard;
import com.calpano.uniapi.adapter.MachineNames;
import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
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
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.flat;
import static com.calpano.uniapi.validation.RoundNineFeedbackTest.raw;
import static com.google.common.truth.Truth.assertThat;

/**
 * Round-12 feedback, decided 2026-12-11: surplus words line up in declaration order and leave out defaulted options,
 * extra commands answer their help without a handler and get the runner's streams, {@code help --help}, a command line
 * without a command, the root help's sections and epilogue, and the cross-site guard's wording, placeholders and this
 * machine's own addresses.
 */
class RoundTwelveFeedbackTest {

    static final ApiDefinition CLI = api("xweb", "1")
            // backstart-mock: an optional option declared before the required ones
            .operation(operation("revoke")
                    .param(single("tenant", stringType().build()).build())
                    .param(single("username", stringType().build()).required(true).build())
                    .param(single("plan", stringType().build()).required(true).build())
                    .build())
            // bcard: an optional value next to a defaulted root
            .operation(operation("set")
                    .param(single("id", stringType().build()).required(true).build())
                    .param(single("key", stringType().build()).required(true).build())
                    .param(single("value", stringType().build()).build())
                    .param(single("root", stringType().build()).defaultValue(".").build())
                    .build())
            .operation(operation("readTree")
                    .param(positional(0, stringType().build()).name("path").build())
                    .param(single("filter", stringType().build()).build())
                    .param(single("depth", integerType().build()).build())
                    .build())
            .operation(operation("status").withoutParam("callId").result(result(objectType().build()).build()).build())
            .group(group("registered")
                    .operation(operation("list").build())
                    .build())
            .param(single("callId", stringType().build()).build())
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
        return cliWith(r -> r.extraCommand("serve", "Starts the web server")
                .extraCommand("mcp", "Serves MCP on stdio", "Options:\n  --port <port>  The port"), args);
    }

    static final int BAD = StandardErrors.BAD_ARGUMENT.resolvedExitCode();

    // ── 1. Surplus words line up in declaration order ─────────────────────────

    @Nested
    class LineUp {
        @Test void inDeclarationOrderAcrossRequiredAndOptional() {
            // round 14: --tenant is an optional text option, and acme to it a guess from the order (was: did you
            // mean --tenant acme --username max --plan pro?)
            Run run = cli("revoke", "acme", "max", "pro");
            assertThat(run.exit()).isEqualTo(BAD);
            assertThat(run.err()).doesNotContain("did you mean");
            assertThat(run.err()).contains("--username: is required");
        }

        @Test void requiredOnlyWhereTheWordsAreAsMany() {
            // round 13: --tenant max --username pro is as likely, so no hint, and --plan stays required
            // (was: did you mean --username max --plan pro?)
            Run run = cli("revoke", "max", "pro");
            assertThat(run.err()).doesNotContain("did you mean");
            assertThat(run.err()).contains("--plan: is required");
        }

        @Test void aDefaultedOptionIsNoCandidate() {
            // round 14: --value is an optional text option, and --id abc --value status, --key forgotten, a reading
            // too: no hint (was: did you mean --id abc --key status --value open?, and --key status --value open)
            Run run = cli("set", "abc", "status", "open");
            assertThat(run.err()).doesNotContain("did you mean");
            assertThat(run.err()).doesNotContain("--root");
            Run withId = cli("set", "--id", "abc", "status", "open");
            assertThat(withId.err()).doesNotContain("did you mean");
            assertThat(withId.err()).contains("--key: is required");
        }

        @Test void apiWideParametersAreNoCandidates() {
            // callId is optional and API-wide: three words for --username, --plan and --tenant only
            assertThat(cli("revoke", "acme", "max", "pro", "x").err()).doesNotContain("did you mean");
        }

        @Test void stillNothingWhereAmbiguous() {
            assertThat(cli("set", "abc").err()).doesNotContain("did you mean --id abc --key");
            assertThat(cli("set", "abc", "status", "open", "extra").err()).doesNotContain("did you mean");
        }

        @Test void aSingleWordGoesToTheNarrowerType() {
            // round 16: no preference for the narrower type, and readTree takes a positional: no hint
            Run run = cli("readTree", "./docs", "1");
            assertThat(run.err()).contains("\"1\": is not expected; readTree takes only <path>\n");
            // a word only the text option takes is no guess
            assertThat(cli("readTree", "./docs", "abc").err()).doesNotContain("did you mean");
        }
    }

    // ── 2. Extra commands: help without a handler, the runner's streams ───────

    @Nested
    class ExtraCommands {
        @Test void helpWithoutAHandler() {
            for (String[] args : List.of(new String[]{"help", "serve"}, new String[]{"serve", "--help"},
                    new String[]{"serve", "-h"})) {
                Run run = cli(args);
                assertThat(run.exit()).isEqualTo(0);
                assertThat(run.out()).isEqualTo("Usage: xweb serve\nStarts the web server\n");
                assertThat(run.err()).isEmpty();
            }
            // run without help is still the application's job; round 13: UNKNOWN_OPERATION (was INTERNAL_ERROR)
            assertThat(cli("serve").exit()).isEqualTo(StandardErrors.UNKNOWN_OPERATION.resolvedExitCode());
        }

        @Test void usageText() {
            Run run = cli("help", "mcp");
            assertThat(run.exit()).isEqualTo(0);
            assertThat(run.out()).isEqualTo("Usage: xweb mcp\nServes MCP on stdio\n\nOptions:\n  --port <port>  The port\n");
        }

        @Test void aHandlerGetsTheRunnersStreams() {
            List<List<String>> calls = new ArrayList<>();
            Run run = cliWith(r -> r.extraCommand("serve", "Starts", (args, out, err) -> {
                calls.add(args);
                out.print("listening");
                err.print("warned");
                return 3;
            }), "serve", "--port", "1");
            assertThat(run.exit()).isEqualTo(3);
            assertThat(run.out()).isEqualTo("listening");
            assertThat(run.err()).isEqualTo("warned");
            assertThat(calls).containsExactly(List.of("--port", "1"));
            // the round-11 handler still works
            assertThat(cliWith(r -> r.extraCommand("serve", "Starts", rest -> 5), "serve").exit()).isEqualTo(5);
        }
    }

    // ── 3. help --help, help -h, help --hlp ───────────────────────────────────

    @Nested
    class HelpOfHelp {
        @Test void helpHelpIsTheRootsHelp() {
            for (String h : List.of("--help", "-h")) {
                Run run = cli("help", h);
                assertThat(run.exit()).isEqualTo(0);
                assertThat(run.out()).contains("Usage: xweb");
                assertThat(run.err()).isEmpty();
            }
            Run greet = cli("help", "revoke", "-h");
            assertThat(greet.exit()).isEqualTo(0);
            assertThat(greet.out()).contains("--username");
        }

        @Test void aMistypedOptionIsReported() {
            Run run = cli("help", "--hlp");
            assertThat(run.exit()).isEqualTo(BAD);
            // worded as a command's unknown option since round 19 (was Unknown option "--hlp"; did you mean --help?)
            assertThat(run.err()).contains("--hlp: is not a parameter of xweb; did you mean --help?");
            assertThat(run.out()).isEmpty();
        }
    }

    // ── 5. No command ─────────────────────────────────────────────────────────

    @Nested
    class NoCommand {
        @Test void theRootsHelpAsAnError() {
            Run run = cli();
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.out()).isEmpty();
            assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: Missing command\n\nUsage: xweb");
            assertThat(run.err()).contains("revoke");
            assertThat(run.err()).doesNotContain("Missing required subcommand");
        }

        @Test void aGroupsHelp() {
            Run run = cli("registered");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).startsWith("Error [BAD_ARGUMENT]: Missing command of registered\n\nUsage: xweb registered");
            assertThat(run.err()).contains("list");
        }
    }

    // ── 7. A command without options ──────────────────────────────────────────

    @Test void noOptionsOfItsOwn() {
        Run run = cli("status", "--hlp");
        assertThat(run.err()).contains("--hlp: is not a parameter of status, which takes no options of its own; "
                + "did you mean --help?");
        assertThat(cli("status", "--help").out()).contains("--json");
    }

    // ── 8, 9. The root's help: other commands, epilogue ───────────────────────

    @Nested
    class RootHelp {
        @Test void otherCommandsHaveTheirOwnSection() {
            String help = cli("--help").out();
            int commands = help.indexOf("Commands:"), other = help.indexOf("Other commands:");
            assertThat(commands).isAtLeast(0);
            assertThat(other).isGreaterThan(commands);
            String api = help.substring(commands, other), rest = help.substring(other);
            assertThat(api).contains("revoke");
            assertThat(api).doesNotContain("serve");
            assertThat(api).doesNotContain("help");
            assertThat(flat(rest)).contains("serve Starts the web server");
            assertThat(flat(rest)).contains("help Shows the help of a command");
            assertThat(rest).doesNotContain("revoke");
            // still suggested
            assertThat(cli("srve").err()).contains("did you mean serve?");
        }

        @Test void epilogueEndsTheRootsHelp() {
            Run run = cliWith(r -> r.epilogue("Environment:\n  XWEB_HOME  where 100% of it lives"), "--help");
            assertThat(run.out()).endsWith("Exit codes:\n" + run.out().substring(run.out().indexOf("Exit codes:\n")
                    + "Exit codes:\n".length(), run.out().indexOf("\nEnvironment:")) + "\nEnvironment:\n"
                    + "  XWEB_HOME  where 100% of it lives\n");
            assertThat(cliWith(r -> r.epilogue("Environment: X"), "revoke", "--help").out())
                    .doesNotContain("Environment");
        }
    }

    // ── 4, 6, 10. The cross-site guard ────────────────────────────────────────

    static CrossSiteGuard noNames() {
        return new CrossSiteGuard().machineNames(List::of).machineAddresses(List::of);
    }

    @Nested
    class Guard {
        @Test void withoutMachineNamesTheMessagesDoNotClaimThem() {
            OperationError host = noNames().check("evil.example:8080", null, false);
            assertThat(host.message()).doesNotContain("this machine's own names");
            assertThat(host.message()).contains("localhost, 127.0.0.1, [::1] and the names container runtimes give "
                    + "this machine (host.docker.internal and similar), not to \"evil.example\"");
            OperationError origin = noNames().check("localhost", "https://other.example", true);
            assertThat(origin.message()).contains("this server answers pages of its own origin, of localhost and of "
                    + "the names container runtimes give this machine (host.docker.internal and similar);");
            // with names, as before
            CrossSiteGuard named = new CrossSiteGuard().machineNames(() -> Set.of("maxxbook"))
                    .machineAddresses(List::of);
            assertThat(named.check("evil.example", null, true).message()).contains("this machine's own names");
            assertThat(named.check("localhost", "https://other.example", true).message())
                    .contains("of localhost and of this machine's own names;");
            assertThat(noNames().machineAddresses(() -> Set.of("192.168.1.20"))
                    .check("localhost", "https://other.example", true).message())
                    .contains("of localhost and of this machine's own addresses;");
        }

        @Test void hintPlaceholders() {
            CrossSiteGuard guard = noNames().hostHint("start it with --allow-host {host} (port {port})")
                    .originHint("start it with --allow-origin {origin}, or open http://localhost:{port}");
            assertThat(guard.check("evil.example:8080", null, false).message())
                    .endsWith("; start it with --allow-host evil.example (port 8080)");
            // the port the request came in on, where the Host has none
            assertThat(guard.check("evil.example", null, false, 9090).message())
                    .endsWith("; start it with --allow-host evil.example (port 9090)");
            assertThat(guard.check("evil.example", null, false).message())
                    .endsWith("; start it with --allow-host evil.example (port )");
            assertThat(guard.check("localhost:8080", "https://other.example", true).message())
                    .endsWith("; start it with --allow-origin https://other.example, or open http://localhost:8080");
            // a quote in a header is not echoed
            assertThat(guard.check("localhost:8080", "https://a\"b.example", true).message())
                    .contains("--allow-origin https://a?b.example,");
        }

        @Test void aPageOfThisMachinesOwnAddressIsLocal() {
            CrossSiteGuard guard = noNames().machineAddresses(() -> Set.of("192.168.1.20", "fe80::1%en0"));
            assertThat(guard.check("localhost:8080", "http://192.168.1.20:5173", true)).isNull();
            assertThat(guard.check("192.168.1.20:8080", "http://192.168.1.20:5173", false)).isNull();
            assertThat(guard.check("localhost:8080", "http://[FE80::1]:5173", true)).isNull();
            assertThat(guard.check("localhost:8080", "http://[fe80:0:0:0:0:0:0:1]:5173", true)).isNull();
            // another machine's address, and names, are not
            assertThat(guard.check("localhost:8080", "http://192.168.1.30:5173", true).code())
                    .isEqualTo("FORBIDDEN_ORIGIN");
            assertThat(guard.check("localhost:8080", "http://192.168.1.20.evil.example", true).code())
                    .isEqualTo("FORBIDDEN_ORIGIN");
            // off
            assertThat(noNames().check("localhost:8080", "http://192.168.1.20:5173", true).code())
                    .isEqualTo("FORBIDDEN_ORIGIN");
        }

        @Test void addressesAreAskedForOnlyForAnAddressThatWouldBeRefused() {
            List<String> asked = new ArrayList<>();
            CrossSiteGuard guard = new CrossSiteGuard().machineNames(List::of).machineAddresses(() -> {
                asked.add("x");
                return Set.of("192.168.1.20");
            });
            assertThat(guard.check("localhost:8080", "http://localhost:5173", true)).isNull();
            assertThat(guard.check("192.168.1.20:8080", "http://192.168.1.20:8080", false)).isNull();
            assertThat(asked).isEmpty();
            assertThat(guard.check("localhost:8080", "http://192.168.1.20:5173", true)).isNull();
            assertThat(asked).hasSize(1);
        }

        @Test void addressForms() {
            assertThat(MachineNames.address("192.168.001.020")).isEqualTo("192.168.1.20");
            assertThat(MachineNames.address("[FE80::1%25en0]")).isEqualTo("fe80:0:0:0:0:0:0:1");
            assertThat(MachineNames.address("999.1.1.1")).isNull();
            assertThat(MachineNames.address("evil.example")).isNull();
            for (String a : MachineNames.addresses().get()) {
                assertThat(a).isEqualTo(MachineNames.address(a));
                assertThat(CrossSiteGuard.isLoopbackAddress(a)).isFalse();
            }
        }

        @Test void overHttpThePortIsTheServers() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new RoundNineFeedbackTest.Executor()).start(LOOPBACK, 0);
            server.guard().machineNames(List::of).hostHint("open http://localhost:{port}/ instead");
            try {
                int port = server.port();
                var response = raw(port, "GET", "/openapi.json", null, "Host", "evil.example");
                assertThat(response.status()).isEqualTo(403);
                assertThat(response.body()).contains("open http://localhost:" + port + "/ instead");
            } finally {
                server.stop();
            }
        }
    }
}
