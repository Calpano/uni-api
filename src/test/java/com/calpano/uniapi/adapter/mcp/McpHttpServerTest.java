package com.calpano.uniapi.adapter.mcp;

import com.calpano.uniapi.executor.HelloWorldExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static com.google.common.truth.Truth.assertThat;

class McpHttpServerTest {

    /**
     * Not every interface: there, the OS may hand out a port that another program already holds on
     * 127.0.0.1, and a request to localhost then reaches that program, which answers 404.
     */
    static final String LOOPBACK = "127.0.0.1";

    private McpStreamableServer streamable;
    private McpSseServer sseServer;
    private HttpClient client;

    @BeforeEach
    void setUp() {
        streamable = new McpStreamableServer(new HelloWorldExecutor()).start(LOOPBACK, 0);
        sseServer = new McpSseServer(new HelloWorldExecutor()).start(LOOPBACK, 0);
        client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
    }

    @AfterEach
    void tearDown() {
        streamable.stop();
        sseServer.stop();
    }

    // ── Streamable HTTP tests ─────────────────────────────────────────────────

    @Test
    void streamable_initialize() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"method\":\"initialize\",\"params\":{\"protocolVersion\":\"2024-11-05\",\"capabilities\":{},\"clientInfo\":{\"name\":\"test\",\"version\":\"1.0\"}},\"id\":1}";
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://" + LOOPBACK + ":" + streamable.port() + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("hello-world");
        assertThat(response.body()).contains("2024-11-05");
    }

    @Test
    void streamable_toolsList() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"method\":\"tools/list\",\"params\":{},\"id\":2}";
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://" + LOOPBACK + ":" + streamable.port() + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("greet");
    }

    @Test
    void streamable_toolsCall_withName() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"method\":\"tools/call\",\"params\":{\"name\":\"greet\",\"arguments\":{\"name\":\"Bob\"}},\"id\":3}";
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://" + LOOPBACK + ":" + streamable.port() + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("Hello, Bob!");
    }

    // ── SSE server tests ──────────────────────────────────────────────────────

    @Test
    void sse_postWithoutValidSession_returns4xx() throws Exception {
        String body = "{\"jsonrpc\":\"2.0\",\"method\":\"tools/list\",\"params\":{},\"id\":1}";
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://" + LOOPBACK + ":" + sseServer.port() + "/mcp/message?sessionId=nonexistent-session"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isGreaterThan(399);
    }

    @Test
    void sse_getEndpoint_returnsEventStream() throws Exception {
        // SSE never closes, so read exactly one line in a background thread then disconnect.
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<String> firstLine = new java.util.concurrent.atomic.AtomicReference<>();

        java.net.HttpURLConnection conn = (java.net.HttpURLConnection)
                new java.net.URL("http://" + LOOPBACK + ":" + sseServer.port() + "/mcp/sse").openConnection();
        conn.setRequestProperty("Accept", "text/event-stream");
        conn.setReadTimeout(3000);
        conn.connect();

        Thread reader = Thread.ofVirtual().start(() -> {
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(conn.getInputStream()))) {
                firstLine.set(br.readLine()); // first line: "event: endpoint"
                latch.countDown();
            } catch (Exception ignored) {
                latch.countDown();
            }
        });

        assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        conn.disconnect();
        reader.interrupt();

        assertThat(firstLine.get()).isNotNull();
        assertThat(firstLine.get()).contains("endpoint");
    }
}
