package com.calpano.uniapi.adapter.rest;

import com.calpano.uniapi.executor.KitchenSinkExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Base64;

import static com.google.common.truth.Truth.assertThat;

class KitchenSinkRestTest {

    private UniApiRestServer server;
    private HttpClient client;

    @BeforeEach
    void setUp() {
        server = new UniApiRestServer(new KitchenSinkExecutor()).start(0);
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void tearDown() { server.stop(); }

    // ── helpers ───────────────────────────────────────────────────────────────

    private HttpResponse<String> get(String path) throws Exception {
        return client.send(
                HttpRequest.newBuilder().uri(uri(path)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String opName, String jsonBody) throws Exception {
        return client.send(
                HttpRequest.newBuilder()
                        .uri(uri("/api/operations/" + opName))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(jsonBody))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + server.port() + path);
    }

    // ── list operations ───────────────────────────────────────────────────────

    @Test
    void listOperations_containsAllOps() throws Exception {
        var resp = get("/api/operations");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("ping");
        assertThat(resp.body()).contains("echo");
        assertThat(resp.body()).contains("format");
        assertThat(resp.body()).contains("add");
        assertThat(resp.body()).contains("power");
        assertThat(resp.body()).contains("hash");
        assertThat(resp.body()).contains("upload");
        assertThat(resp.body()).contains("validate");
    }

    // ── ping ──────────────────────────────────────────────────────────────────

    @Test
    void ping_returnsPong() throws Exception {
        var resp = post("ping", "{}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("pong");
    }

    // ── echo ──────────────────────────────────────────────────────────────────

    @Test
    void echo_returnsText() throws Exception {
        var resp = post("echo", "{\"text\":\"hello REST\"}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("hello REST");
    }

    // ── format ────────────────────────────────────────────────────────────────

    @Test
    void format_plain() throws Exception {
        var resp = post("format", "{\"message\":\"world\"}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("world");
    }

    @Test
    void format_uppercaseFlag() throws Exception {
        var resp = post("format", "{\"message\":\"hello\",\"uppercase\":true}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("HELLO");
    }

    @Test
    void format_prefixesAndMarkdown() throws Exception {
        var resp = post("format",
                "{\"message\":\"world\",\"prefixes\":[\"A\",\"B\"],\"style\":\"markdown\"}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("**");
        assertThat(resp.body()).contains("world");
    }

    @Test
    void format_htmlStyle() throws Exception {
        var resp = post("format", "{\"message\":\"hi\",\"style\":\"html\"}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("<p>");
        assertThat(resp.body()).contains("hi");
    }

    // ── wc (StreamIn as plain string over REST) ───────────────────────────────

    @Test
    void wc_countWords() throws Exception {
        var resp = post("wc", "{\"input\":\"hello world foo\"}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("3");
    }

    // ── add ───────────────────────────────────────────────────────────────────

    @Test
    void add_twoNumbers() throws Exception {
        var resp = post("add", "{\"a\":3.5,\"b\":1.5}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("5.0");
    }

    // ── power ─────────────────────────────────────────────────────────────────

    @Test
    void power_twoToEighth() throws Exception {
        var resp = post("power", "{\"base\":2,\"exp\":8}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("256");
    }

    @Test
    void power_missingExp_defaultsToOne() throws Exception {
        var resp = post("power", "{\"base\":7}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("7");
    }

    // ── hash ──────────────────────────────────────────────────────────────────

    @Test
    void hash_sha256OfHello() throws Exception {
        String b64 = Base64.getEncoder().encodeToString("hello".getBytes());
        var resp = post("hash", "{\"data\":\"" + b64 + "\",\"algorithm\":\"sha256\"}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824");
    }

    @Test
    void hash_unknownAlgorithm_returns500() throws Exception {
        var resp = post("hash", "{\"data\":\"aGVsbG8=\",\"algorithm\":\"crc99\"}");
        // executor returns Failure; REST server maps it to 500 (no httpStatus set on default error)
        assertThat(resp.statusCode()).isGreaterThan(399);
    }

    // ── upload ────────────────────────────────────────────────────────────────

    @Test
    void upload_reportsByteCount() throws Exception {
        String b64 = Base64.getEncoder().encodeToString("hello".getBytes());
        var resp = post("upload", "{\"content\":\"" + b64 + "\",\"filename\":\"hello.txt\"}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("5 bytes");
        assertThat(resp.body()).contains("hello.txt");
    }

    // ── validate ──────────────────────────────────────────────────────────────

    @Test
    void validate_success() throws Exception {
        var resp = post("validate", "{\"token\":\"token-with-read\",\"scope\":\"read\"}");
        assertThat(resp.statusCode()).isEqualTo(200);
        assertThat(resp.body()).contains("read");
    }

    @Test
    void validate_failure_returns401() throws Exception {
        var resp = post("validate", "{\"token\":\"readonlytoken\",\"scope\":\"admin\"}");
        assertThat(resp.statusCode()).isEqualTo(401);
    }

    // ── unknown op ────────────────────────────────────────────────────────────

    @Test
    void unknownOperation_returns404() throws Exception {
        var resp = post("nonexistent", "{}");
        assertThat(resp.statusCode()).isEqualTo(404);
    }
}
