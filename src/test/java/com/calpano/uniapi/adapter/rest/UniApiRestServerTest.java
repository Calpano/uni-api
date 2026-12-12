package com.calpano.uniapi.adapter.rest;

import com.calpano.uniapi.executor.ApiErrorsExecutor;
import com.calpano.uniapi.executor.HelloWorldExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static com.google.common.truth.Truth.assertThat;

class UniApiRestServerTest {

    /**
     * Not every interface: there, the OS may hand out a port that another program already holds on
     * 127.0.0.1, and a request to localhost then reaches that program, which answers 404.
     */
    static final String LOOPBACK = "127.0.0.1";

    private UniApiRestServer server;
    private HttpClient client;

    @BeforeEach
    void setUp() {
        server = new UniApiRestServer(new HelloWorldExecutor()).start(LOOPBACK, 0);
        client = HttpClient.newHttpClient();
    }

    @AfterEach
    void tearDown() {
        server.stop();
    }

    @Test
    void greet_withName() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://" + LOOPBACK + ":" + server.port() + "/api/operations/greet"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"name\":\"Alice\"}"))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("Hello, Alice!");
    }

    @Test
    void greet_withoutName() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://" + LOOPBACK + ":" + server.port() + "/api/operations/greet"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("Hello, World!");
    }

    @Test
    void listOperations() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://" + LOOPBACK + ":" + server.port() + "/api/operations"))
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("greet");
    }

    @Test
    void unknownOperation() throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://" + LOOPBACK + ":" + server.port() + "/api/operations/xyz"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(404);
        assertThat(response.body()).contains("\"code\":\"UNKNOWN_OPERATION\"");
    }

    // ── Errors resolved against the declarations ──────────────────────────────

    private HttpResponse<String> postErrors(UniApiRestServer s, String op, String body) throws Exception {
        return client.send(HttpRequest.newBuilder()
                .uri(URI.create("http://" + LOOPBACK + ":" + s.port() + "/api/operations/" + op))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build(), HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void aReturnedErrorWithoutStatusTakesItFromTheDeclaration() throws Exception {
        UniApiRestServer s = new UniApiRestServer(new ApiErrorsExecutor()).start(LOOPBACK, 0);
        try {
            HttpResponse<String> missing = postErrors(s, "missing", "{\"name\":\"x\"}");
            assertThat(missing.statusCode()).isEqualTo(404);
            assertThat(missing.body()).contains("\"code\":\"NOT_FOUND\"");
            assertThat(missing.body()).contains("No thing x");

            HttpResponse<String> crash = postErrors(s, "crash", "{}");
            assertThat(crash.statusCode()).isEqualTo(500);
            assertThat(crash.body()).contains("\"code\":\"INTERNAL_ERROR\"");
            assertThat(crash.body()).contains("boom");

            HttpResponse<String> odd = postErrors(s, "odd", "{}");
            assertThat(odd.statusCode()).isEqualTo(418);
            assertThat(odd.body()).contains("\"code\":\"ODD\"");
        } finally {
            s.stop();
        }
    }
}
