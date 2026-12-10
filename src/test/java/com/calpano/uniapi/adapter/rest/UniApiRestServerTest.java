package com.calpano.uniapi.adapter.rest;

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
    }
}
