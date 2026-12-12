package com.calpano.uniapi.adapter;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;

class StdStreamsTest {

    @Test
    void protectKeepsTheRealStdoutAndSendsStrayOutputToStderr() {
        PrintStream original = System.out;
        try {
            StdStreams std = StdStreams.protect();
            assertThat(std.out()).isSameInstanceAs(original);
            assertThat(System.out).isSameInstanceAs(System.err);
            assertThat(StdStreams.protect()).isSameInstanceAs(std);
            assertThat(StdStreams.system()).isSameInstanceAs(std);
        } finally {
            System.setOut(original);
        }
    }

    @Test
    void theCliWritesTheResultToTheStreamItWasGivenAndAPrintElsewhere() {
        ApiDefinition def = api("t", "1").operation(operation("hello")
                .result(result(stringType().build()).build()).build()).build();
        ByteArrayOutputStream out = new ByteArrayOutputStream(), err = new ByteArrayOutputStream();
        IExecutor executor = new IExecutor() {
            public ApiDefinition definition() { return def; }
            public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
                return new ExecutionOutcome.Success("hi");
            }
        };
        StdStreams std = new StdStreams(new ByteArrayInputStream(new byte[0]),
                new PrintStream(out, true, StandardCharsets.UTF_8), new PrintStream(err, true, StandardCharsets.UTF_8), false);
        int exit = UniApiCliRunner.forSystem(executor, std).run("hello");
        assertThat(exit).isEqualTo(0);
        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("hi\n");
    }
}
