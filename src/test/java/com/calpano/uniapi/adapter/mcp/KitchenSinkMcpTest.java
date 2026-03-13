package com.calpano.uniapi.adapter.mcp;

import com.calpano.uniapi.executor.KitchenSinkExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.io.PrintWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Base64;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.google.common.truth.Truth.assertThat;

class KitchenSinkMcpTest {

    // ── shared JSON-RPC helpers ───────────────────────────────────────────────

    private static String initialize(int id) {
        return "{\"jsonrpc\":\"2.0\",\"method\":\"initialize\","
                + "\"params\":{\"protocolVersion\":\"2024-11-05\",\"capabilities\":{},"
                + "\"clientInfo\":{\"name\":\"test\",\"version\":\"1.0\"}},"
                + "\"id\":" + id + "}";
    }

    private static String toolsList(int id) {
        return "{\"jsonrpc\":\"2.0\",\"method\":\"tools/list\",\"params\":{},\"id\":" + id + "}";
    }

    private static String toolsCall(int id, String name, String argsJson) {
        return "{\"jsonrpc\":\"2.0\",\"method\":\"tools/call\","
                + "\"params\":{\"name\":\"" + name + "\",\"arguments\":" + argsJson + "},"
                + "\"id\":" + id + "}";
    }

    // =========================================================================
    // Stdio transport
    // =========================================================================

    @Nested
    class Stdio {

        private PipedOutputStream clientToServer;
        private PipedInputStream  clientIn;
        private PipedOutputStream serverOut;
        private PrintWriter       writer;
        private BufferedReader    reader;
        private ExecutorService   bg;

        @BeforeEach
        void setUp() throws Exception {
            clientToServer = new PipedOutputStream();
            PipedInputStream serverIn = new PipedInputStream(clientToServer);
            clientIn  = new PipedInputStream();
            serverOut = new PipedOutputStream(clientIn);

            McpStdioServer server = new McpStdioServer(new KitchenSinkExecutor());
            bg = Executors.newSingleThreadExecutor();
            bg.submit(() -> {
                try { server.serve(serverIn, serverOut); }
                catch (Exception ignored) {}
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

        private String send(String json) throws Exception {
            writer.println(json);
            return reader.readLine();
        }

        @Test
        void initialize_reportsKitchenSink() throws Exception {
            String resp = send(initialize(1));
            assertThat(resp).contains("kitchen-sink");
            assertThat(resp).contains("2024-11-05");
        }

        @Test
        void toolsList_containsAllOps() throws Exception {
            String resp = send(toolsList(1));
            assertThat(resp).contains("ping");
            assertThat(resp).contains("echo");
            assertThat(resp).contains("format");
            assertThat(resp).contains("add");
            assertThat(resp).contains("power");
            assertThat(resp).contains("hash");
            assertThat(resp).contains("upload");
            assertThat(resp).contains("validate");
        }

        @Test
        void ping_returnsPong() throws Exception {
            String resp = send(toolsCall(1, "ping", "{}"));
            assertThat(resp).contains("pong");
            assertThat(resp).contains("\"isError\":false");
        }

        @Test
        void echo_returnsText() throws Exception {
            String resp = send(toolsCall(1, "echo", "{\"text\":\"hello stdio\"}"));
            assertThat(resp).contains("hello stdio");
        }

        @Test
        void format_uppercase() throws Exception {
            String resp = send(toolsCall(1, "format",
                    "{\"message\":\"hello\",\"uppercase\":true}"));
            assertThat(resp).contains("HELLO");
        }

        @Test
        void format_markdownStyle() throws Exception {
            String resp = send(toolsCall(1, "format",
                    "{\"message\":\"bold\",\"style\":\"markdown\"}"));
            assertThat(resp).contains("**");
            assertThat(resp).contains("bold");
        }

        @Test
        void wc_countWords() throws Exception {
            String resp = send(toolsCall(1, "wc", "{\"input\":\"one two three four\"}"));
            assertThat(resp).contains("4");
        }

        @Test
        void add_twoNumbers() throws Exception {
            String resp = send(toolsCall(1, "add", "{\"a\":4.0,\"b\":6.0}"));
            assertThat(resp).contains("10.0");
        }

        @Test
        void power_twoToFourth() throws Exception {
            String resp = send(toolsCall(1, "power", "{\"base\":2,\"exp\":4}"));
            assertThat(resp).contains("16");
        }

        @Test
        void hash_sha256() throws Exception {
            String b64 = Base64.getEncoder().encodeToString("hello".getBytes());
            String resp = send(toolsCall(1, "hash",
                    "{\"data\":\"" + b64 + "\",\"algorithm\":\"sha256\"}"));
            assertThat(resp).contains("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824");
        }

        @Test
        void upload_reportsBytesAndFilename() throws Exception {
            String b64 = Base64.getEncoder().encodeToString("hello".getBytes());
            String resp = send(toolsCall(1, "upload",
                    "{\"content\":\"" + b64 + "\",\"filename\":\"test.txt\"}"));
            assertThat(resp).contains("5 bytes");
            assertThat(resp).contains("test.txt");
        }

        @Test
        void validate_success() throws Exception {
            String resp = send(toolsCall(1, "validate",
                    "{\"token\":\"read-token\",\"scope\":\"read\"}"));
            assertThat(resp).contains("read");
            assertThat(resp).contains("\"isError\":false");
        }

        @Test
        void validate_failure_isErrorTrue() throws Exception {
            String resp = send(toolsCall(1, "validate",
                    "{\"token\":\"readonly\",\"scope\":\"admin\"}"));
            assertThat(resp).contains("\"isError\":true");
        }

        @Test
        void initialized_notification_noResponse_serverStillWorks() throws Exception {
            send(initialize(1));
            writer.println("{\"jsonrpc\":\"2.0\",\"method\":\"initialized\",\"params\":{}}");
            String resp = send(toolsCall(2, "ping", "{}"));
            assertThat(resp).contains("pong");
        }
    }

    // =========================================================================
    // Streamable HTTP transport
    // =========================================================================

    @Nested
    class StreamableHttp {

        private McpStreamableServer server;
        private HttpClient client;

        @BeforeEach
        void setUp() {
            server = new McpStreamableServer(new KitchenSinkExecutor()).start(0);
            client = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
        }

        @AfterEach
        void tearDown() { server.stop(); }

        private HttpResponse<String> post(String json) throws Exception {
            return client.send(
                    HttpRequest.newBuilder()
                            .uri(URI.create("http://localhost:" + server.port() + "/mcp"))
                            .header("Content-Type", "application/json")
                            .header("Accept", "application/json")
                            .POST(HttpRequest.BodyPublishers.ofString(json))
                            .build(),
                    HttpResponse.BodyHandlers.ofString());
        }

        @Test
        void initialize_reportsKitchenSink() throws Exception {
            var resp = post(initialize(1));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("kitchen-sink");
        }

        @Test
        void toolsList_containsAllOps() throws Exception {
            var resp = post(toolsList(1));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("ping");
            assertThat(resp.body()).contains("format");
            assertThat(resp.body()).contains("hash");
        }

        @Test
        void ping_returnsPong() throws Exception {
            var resp = post(toolsCall(1, "ping", "{}"));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("pong");
        }

        @Test
        void echo_returnsText() throws Exception {
            var resp = post(toolsCall(1, "echo", "{\"text\":\"hello HTTP\"}"));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("hello HTTP");
        }

        @Test
        void format_htmlStyle() throws Exception {
            var resp = post(toolsCall(1, "format",
                    "{\"message\":\"world\",\"style\":\"html\"}"));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("<p>");
            assertThat(resp.body()).contains("world");
        }

        @Test
        void wc_countWords() throws Exception {
            var resp = post(toolsCall(1, "wc", "{\"input\":\"hello world\"}"));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("2");
        }

        @Test
        void add_twoNumbers() throws Exception {
            var resp = post(toolsCall(1, "add", "{\"a\":10,\"b\":5}"));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("15.0");
        }

        @Test
        void power_twoToEighth() throws Exception {
            var resp = post(toolsCall(1, "power", "{\"base\":2,\"exp\":8}"));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("256");
        }

        @Test
        void hash_sha1() throws Exception {
            String b64 = Base64.getEncoder().encodeToString("hello".getBytes());
            var resp = post(toolsCall(1, "hash",
                    "{\"data\":\"" + b64 + "\",\"algorithm\":\"sha1\"}"));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("aaf4c61ddcc5e8a2dabede0f3b482cd9aea9434d");
        }

        @Test
        void upload_reportsBytesAndFilename() throws Exception {
            String b64 = Base64.getEncoder().encodeToString("world".getBytes());
            var resp = post(toolsCall(1, "upload",
                    "{\"content\":\"" + b64 + "\",\"filename\":\"world.bin\"}"));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("5 bytes");
            assertThat(resp.body()).contains("world.bin");
        }

        @Test
        void validate_success() throws Exception {
            var resp = post(toolsCall(1, "validate",
                    "{\"token\":\"admin-token\",\"scope\":\"admin\"}"));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("admin");
            assertThat(resp.body()).contains("\"isError\":false");
        }

        @Test
        void validate_failure() throws Exception {
            var resp = post(toolsCall(1, "validate",
                    "{\"token\":\"readonly\",\"scope\":\"write\"}"));
            assertThat(resp.statusCode()).isEqualTo(200);
            assertThat(resp.body()).contains("\"isError\":true");
        }
    }
}
