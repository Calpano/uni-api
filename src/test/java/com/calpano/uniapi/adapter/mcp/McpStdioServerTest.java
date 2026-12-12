package com.calpano.uniapi.adapter.mcp;

import com.calpano.uniapi.executor.ApiErrorsExecutor;
import com.calpano.uniapi.executor.HelloWorldExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintWriter;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.google.common.truth.Truth.assertThat;

class McpStdioServerTest {

    private PipedOutputStream clientToServer;
    private PipedInputStream serverIn;
    private PipedInputStream clientIn;
    private PipedOutputStream serverOut;
    private PrintWriter writer;
    private BufferedReader reader;
    private ExecutorService bg;

    @BeforeEach
    void setUp() throws Exception {
        clientToServer = new PipedOutputStream();
        serverIn = new PipedInputStream(clientToServer);
        clientIn = new PipedInputStream();
        serverOut = new PipedOutputStream(clientIn);

        McpStdioServer server = new McpStdioServer(new HelloWorldExecutor());
        bg = Executors.newSingleThreadExecutor();
        bg.submit(() -> {
            try {
                server.serve(serverIn, serverOut);
            } catch (Exception e) {
                // expected when streams close
            }
        });

        writer = new PrintWriter(new OutputStreamWriter(clientToServer), true);
        reader = new BufferedReader(new InputStreamReader(clientIn));
    }

    @AfterEach
    void tearDown() throws Exception {
        clientToServer.close();
        bg.shutdown();
        bg.awaitTermination(2, TimeUnit.SECONDS);
    }

    private String sendAndReceive(String json) throws Exception {
        writer.println(json);
        return reader.readLine();
    }

    @Test
    void initialize() throws Exception {
        String response = sendAndReceive(
                "{\"jsonrpc\":\"2.0\",\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2024-11-05\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1.0\"}},\"id\":1}");
        assertThat(response).isNotNull();
        assertThat(response).contains("hello-world");
        assertThat(response).contains("2024-11-05");
    }

    @Test
    void initialized_notification_returns_no_response() throws Exception {
        // First send initialize to get a response (to verify server is running)
        sendAndReceive(
                "{\"jsonrpc\":\"2.0\",\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2024-11-05\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1.0\"}},\"id\":1}");

        // Send initialized notification (no id)
        writer.println("{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}");

        // Send tools/list to verify server is still working (notification shouldn't produce response)
        String response = sendAndReceive(
                "{\"jsonrpc\":\"2.0\",\"method\":\"tools/list\",\"params\":{},\"id\":2}");
        assertThat(response).isNotNull();
        assertThat(response).contains("greet");
    }

    @Test
    void toolsList() throws Exception {
        String response = sendAndReceive(
                "{\"jsonrpc\":\"2.0\",\"method\":\"tools/list\",\"params\":{},\"id\":2}");
        assertThat(response).isNotNull();
        assertThat(response).contains("greet");
    }

    @Test
    void toolsCall_withName() throws Exception {
        String response = sendAndReceive(
                "{\"jsonrpc\":\"2.0\",\"method\":\"tools/call\",\"params\":{\"name\":\"greet\",\"arguments\":{\"name\":\"Alice\"}},\"id\":3}");
        assertThat(response).isNotNull();
        assertThat(response).contains("Hello, Alice!");
    }

    @Test
    void toolsCall_withoutName() throws Exception {
        String response = sendAndReceive(
                "{\"jsonrpc\":\"2.0\",\"method\":\"tools/call\",\"params\":{\"name\":\"greet\",\"arguments\":{}},\"id\":4}");
        assertThat(response).isNotNull();
        assertThat(response).contains("Hello, World!");
    }

    // ── Errors ────────────────────────────────────────────────────────────────

    private static String call(String tool, String arguments) {
        return new McpHandler(new ApiErrorsExecutor()).handle("{\"jsonrpc\":\"2.0\",\"method\":\"tools/call\",\"params\":{\"name\":\""
                + tool + "\",\"arguments\":" + arguments + "},\"id\":9}");
    }

    @Test
    void anExecutorThatThrowsIsAToolErrorWithItsCode() {
        String response = call("crash", "{}");
        assertThat(response).contains("\"isError\":true");
        assertThat(response).contains("Error [INTERNAL_ERROR]: crash failed: boom");
        assertThat(response).doesNotContain("-32700");
        assertThat(response).doesNotContain("\"error\"");
    }

    @Test
    void anUnknownToolIsAToolErrorWithItsCode() {
        String response = call("ghost", "{}");
        assertThat(response).contains("\"isError\":true");
        assertThat(response).contains("Error [UNKNOWN_OPERATION]: Unknown operation \\\"ghost\\\"");
    }

    @Test
    void aReturnedErrorIsReportedWithItsCode() {
        String response = call("missing", "{\"name\":\"x\"}");
        assertThat(response).contains("\"isError\":true");
        assertThat(response).contains("Error [NOT_FOUND]: No thing x");
    }

    @Test
    void malformedJsonIsStillAParseError() {
        assertThat(new McpHandler(new ApiErrorsExecutor()).handle("{nope")).contains("-32700");
    }
}
