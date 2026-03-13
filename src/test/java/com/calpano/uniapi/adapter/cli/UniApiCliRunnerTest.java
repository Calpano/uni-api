package com.calpano.uniapi.adapter.cli;

import com.calpano.uniapi.executor.HelloWorldExecutor;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;

import static com.google.common.truth.Truth.assertThat;

class UniApiCliRunnerTest {

    private StringWriter out;
    private StringWriter err;
    private UniApiCliRunner runner;

    @BeforeEach
    void setUp() {
        out = new StringWriter();
        err = new StringWriter();
        runner = new UniApiCliRunner(new HelloWorldExecutor(), new PrintWriter(out), new PrintWriter(err));
    }

    @Test
    void greet_withName() {
        int exitCode = runner.run("greet", "--name", "Alice");
        assertThat(exitCode).isEqualTo(0);
        assertThat(out.toString()).contains("Hello, Alice!");
    }

    @Test
    void greet_withoutName() {
        int exitCode = runner.run("greet");
        assertThat(exitCode).isEqualTo(0);
        assertThat(out.toString()).contains("Hello, World!");
    }

    @Test
    void unknownCommand() {
        int exitCode = runner.run("nonexistent");
        assertThat(exitCode).isNotEqualTo(0);
    }
}
