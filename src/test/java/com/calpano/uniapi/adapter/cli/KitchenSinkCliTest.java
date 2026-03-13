package com.calpano.uniapi.adapter.cli;

import com.calpano.uniapi.executor.KitchenSinkExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.PrintWriter;
import java.io.StringWriter;

import static com.google.common.truth.Truth.assertThat;

class KitchenSinkCliTest {

    private StringWriter out;
    private StringWriter err;
    private UniApiCliRunner cli;

    @BeforeEach
    void setUp() {
        out = new StringWriter();
        err = new StringWriter();
        cli = new UniApiCliRunner(new KitchenSinkExecutor(),
                new PrintWriter(out, true),
                new PrintWriter(err, true));
    }

    // ── ping (no args, top-level op) ──────────────────────────────────────────

    @Test
    void ping_exitZero_printsPong() {
        int exit = cli.run("ping");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("pong");
    }

    // ── echo (positional arg) ─────────────────────────────────────────────────

    @Test
    void echo_positionalText() {
        int exit = cli.run("echo", "hello CLI");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("hello CLI");
    }

    // ── text wc (StreamIn via - sentinel) ────────────────────────────────────

    @Test
    void wc_fromStdin() {
        byte[] data = "hello world foo bar baz".getBytes();
        cli = new UniApiCliRunner(new KitchenSinkExecutor(),
                new PrintWriter(out, true),
                new PrintWriter(err, true),
                new ByteArrayInputStream(data));
        int exit = cli.run("text", "wc", "--input", "-");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString().trim()).isEqualTo("5");
    }

    @Test
    void wc_fromFile() throws Exception {
        java.nio.file.Path tmp = java.nio.file.Files.createTempFile("uni-api-test", ".txt");
        java.nio.file.Files.writeString(tmp, "one two three");
        try {
            int exit = cli.run("text", "wc", "--input", tmp.toString());
            assertThat(exit).isEqualTo(0);
            assertThat(out.toString().trim()).isEqualTo("3");
        } finally {
            java.nio.file.Files.deleteIfExists(tmp);
        }
    }

    // ── text format (flag, single, list, enum) ────────────────────────────────

    @Test
    void format_plainMessage() {
        int exit = cli.run("text", "format", "--message", "hello");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("hello");
    }

    @Test
    void format_shortAlias() {
        int exit = cli.run("text", "format", "-m", "hi");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("hi");
    }

    @Test
    void format_uppercaseFlag() {
        int exit = cli.run("text", "format", "--message", "world", "--uppercase");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("WORLD");
    }

    @Test
    void format_uppercaseShortAlias() {
        int exit = cli.run("text", "format", "-m", "world", "-u");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("WORLD");
    }

    @Test
    void format_markdownStyle() {
        int exit = cli.run("text", "format", "--message", "bold", "--style", "markdown");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("**");
        assertThat(out.toString()).contains("bold");
    }

    @Test
    void format_htmlStyle() {
        int exit = cli.run("text", "format", "--message", "tag", "--style", "html");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("<p>");
        assertThat(out.toString()).contains("tag");
    }

    @Test
    void format_prefixList() {
        int exit = cli.run("text", "format", "--message", "end", "--prefixes", "A", "B");
        assertThat(exit).isEqualTo(0);
        String output = out.toString();
        assertThat(output).contains("A");
        assertThat(output).contains("B");
        assertThat(output).contains("end");
    }

    @Test
    void format_allOptions() {
        int exit = cli.run("text", "format",
                "--message", "test",
                "--uppercase",
                "--prefixes", ">>",
                "--style", "markdown");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("**");
        assertThat(out.toString()).contains("TEST");
        assertThat(out.toString()).contains(">>");
    }

    // ── math add (two named positionals, group subcommand) ────────────────────

    @Test
    void add_twoPositionals() {
        int exit = cli.run("math", "add", "3.5", "1.5");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("5.0");
    }

    @Test
    void add_negativeNumbers() {
        int exit = cli.run("math", "add", "-10", "3");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("-7.0");
    }

    // ── math advanced power (nested group, integer Single params) ────────────

    @Test
    void power_twoToEighth() {
        int exit = cli.run("math", "advanced", "power", "--base", "2", "--exp", "8");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("256");
    }

    @Test
    void power_withoutExp_defaultsToOne() {
        int exit = cli.run("math", "advanced", "power", "--base", "9");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("9");
    }

    // ── secret validate (two Single params, one source=AUTH) ──────────────────

    @Test
    void validate_inlineToken() {
        int exit = cli.run("secret", "validate", "--token", "read-token", "--scope", "read");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("read");
    }

    @Test
    void validate_tokenFromStdin() {
        // Pass "-" as the token value; the runner reads the actual secret from the InputStream.
        cli = new UniApiCliRunner(new KitchenSinkExecutor(),
                new PrintWriter(out, true),
                new PrintWriter(err, true),
                new ByteArrayInputStream("write-secret\n".getBytes()));
        int exit = cli.run("secret", "validate", "--token", "-", "--scope", "write");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString()).contains("write");
    }

    @Test
    void validate_failure_writesToStderr() {
        // The CLI runner writes business failures to stderr; picocli still returns 0
        // because the Runnable completes without throwing.
        cli.run("secret", "validate", "--token", "readonly", "--scope", "admin");
        assertThat(err.toString()).contains("AUTH_FAILED");
        assertThat(out.toString()).isEmpty();
    }
}
