package com.calpano.uniapi.executor;

import io.javalin.Javalin;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static com.google.common.truth.Truth.assertThat;

/**
 * Starts a tiny Javalin "remote" server and exercises {@link RemoteRestExecutor} against it.
 * The executor is configured with an inline OpenAPI 3.x YAML spec that matches the server's routes.
 */
class RemoteRestExecutorTest {

    /**
     * Not every interface: there, the OS may hand out a port that another program already holds on
     * 127.0.0.1, and a request to localhost then reaches that program, which answers 404.
     */
    static final String LOOPBACK = "127.0.0.1";

    // ── mock remote API ───────────────────────────────────────────────────────

    private static Javalin mockServer;
    private static volatile String lastAccept;
    private static int port;

    @BeforeAll
    static void startMockServer() {
        mockServer = Javalin.create(cfg -> {
            cfg.startup.showJavalinBanner = false;

            // GET /greet?name=Alice  →  {"greeting":"Hello, Alice!"}
            cfg.routes.get("/greet", ctx -> {
                String name = ctx.queryParam("name");
                ctx.json(Map.of("greeting", "Hello, " + (name != null ? name : "World") + "!"));
            });

            // POST /echo  body:{"text":"..."}  →  {"echo":"..."}
            cfg.routes.post("/echo", ctx -> {
                var body = ctx.bodyAsClass(Map.class);
                ctx.json(Map.of("echo", body.getOrDefault("text", "")));
            });

            // GET /tags?tag=a&tag=b  Cookie: session=s1  →  {"tags":[...],"session":"s1"}
            cfg.routes.get("/tags", ctx -> {
                var m = new java.util.LinkedHashMap<String, Object>();
                m.put("tags", ctx.queryParams("tag"));
                m.put("session", ctx.cookie("session"));
                ctx.json(m);
            });

            // GET /numbers/add?a=3&b=4  →  {"result":7.0}
            cfg.routes.get("/numbers/add", ctx -> {
                double a = Double.parseDouble(ctx.queryParamAsClass("a", String.class).getOrDefault("0"));
                double b = Double.parseDouble(ctx.queryParamAsClass("b", String.class).getOrDefault("0"));
                ctx.json(Map.of("result", a + b));
            });

            // GET /users/{id}  →  {"id":"42","name":"User 42"}, or as CSV when asked for it
            cfg.routes.get("/users/{id}", ctx -> {
                String id = ctx.pathParam("id");
                lastAccept = ctx.header("Accept");
                if ("text/csv".equals(lastAccept)) ctx.contentType("text/csv").result("id,name\n" + id + ",User " + id + "\n");
                else ctx.json(Map.of("id", id, "name", "User " + id));
            });

            // PUT /users/{id}  body:{"name":"..."}  →  {"id":"...","name":"..."}
            cfg.routes.put("/users/{id}", ctx -> {
                String id = ctx.pathParam("id");
                var body = ctx.bodyAsClass(Map.class);
                ctx.json(Map.of("id", id, "name", body.getOrDefault("name", "")));
            });

            // DELETE /items/{id}  →  404
            cfg.routes.delete("/items/{id}", ctx -> ctx.status(404).result("Not found"));

            // GET /secure  header: X-Api-Key  →  200 or 401
            cfg.routes.get("/secure", ctx -> {
                String key = ctx.header("X-Api-Key");
                if ("secret".equals(key)) {
                    ctx.json(Map.of("data", "classified"));
                } else {
                    ctx.status(401).result("Unauthorized");
                }
            });
        });

        mockServer.start(LOOPBACK, 0);
        port = mockServer.port();
    }

    @AfterAll
    static void stopMockServer() { mockServer.stop(); }

    // ── OpenAPI spec (matches mock server exactly) ────────────────────────────

    private static final String SPEC = """
            openapi: "3.0.3"
            info:
              title: mock-api
              version: "1.0"
            paths:
              /greet:
                get:
                  operationId: greet
                  summary: Returns a greeting
                  parameters:
                    - name: name
                      in: query
                      schema:
                        type: string
                  responses:
                    "200":
                      description: OK
              /echo:
                post:
                  operationId: echo
                  summary: Echoes the input text
                  requestBody:
                    content:
                      application/json:
                        schema:
                          type: object
                          properties:
                            text:
                              type: string
                  responses:
                    "200":
                      description: OK
              /numbers/add:
                get:
                  operationId: add
                  summary: Adds two numbers
                  parameters:
                    - name: a
                      in: query
                      schema:
                        type: number
                    - name: b
                      in: query
                      schema:
                        type: number
                  responses:
                    "200":
                      description: OK
              /users/{id}:
                get:
                  operationId: getUser
                  summary: Fetch a user by id
                  parameters:
                    - name: id
                      in: path
                      required: true
                      schema:
                        type: string
                  responses:
                    "200":
                      description: OK
                put:
                  operationId: updateUser
                  summary: Update a user
                  parameters:
                    - name: id
                      in: path
                      required: true
                      schema:
                        type: string
                  requestBody:
                    content:
                      application/json:
                        schema:
                          type: object
                          properties:
                            name:
                              type: string
                  responses:
                    "200":
                      description: OK
              /items/{id}:
                delete:
                  operationId: deleteItem
                  parameters:
                    - name: id
                      in: path
                      required: true
                      schema:
                        type: string
                  responses:
                    "404":
                      description: Not found
              /secure:
                get:
                  operationId: secure
                  summary: Requires X-Api-Key header
                  parameters:
                    - name: X-Api-Key
                      in: header
                      schema:
                        type: string
                  responses:
                    "200":
                      description: OK
            """;

    private RemoteRestExecutor executor() {
        return new RemoteRestExecutor(SPEC, "http://" + LOOPBACK + ":" + port);
    }

    // ── definition ────────────────────────────────────────────────────────────

    @Test
    void definition_titleAndVersion() {
        var def = executor().definition();
        assertThat(def.name()).isEqualTo("mock-api");
        assertThat(def.version()).isEqualTo("1.0");
    }

    @Test
    void definition_containsAllOperations() {
        var def = executor().definition();
        var names = def.operations().stream().map(o -> o.name()).toList();
        assertThat(names).containsAtLeast("greet", "echo", "add", "getUser",
                "updateUser", "deleteItem", "secure");
    }

    @Test
    void definition_greetHasNameParam() {
        var def = executor().definition();
        var greet = def.operations().stream().filter(o -> o.name().equals("greet")).findFirst().orElseThrow();
        assertThat(greet.params()).hasSize(1);
        assertThat(greet.params().get(0).name()).isEqualTo("name");
    }

    // ── GET with query params ─────────────────────────────────────────────────

    @Test
    void greet_withName() {
        var ex = executor();
        var op = findOp(ex, "greet");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("name", "Alice"));
        assertThat(result.value().toString()).contains("Hello, Alice!");
    }

    @Test
    void greet_withoutName() {
        var ex = executor();
        var op = findOp(ex, "greet");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of());
        assertThat(result.value().toString()).contains("Hello, World!");
    }

    @Test
    void add_twoNumbers() {
        var ex = executor();
        var op = findOp(ex, "add");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("a", "3", "b", "4"));
        assertThat(result.value().toString()).contains("7.0");
    }

    // ── POST with request body ────────────────────────────────────────────────

    @Test
    void echo_text() {
        var ex = executor();
        var op = findOp(ex, "echo");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("body", Map.of("text", "hello world")));
        assertThat(result.value().toString()).contains("hello world");
    }

    @Test
    void aBodyGivenAsJsonTextIsSentAsItIs() {
        // The CLI and MCP pass an object argument as JSON text
        var ex = executor();
        var op = findOp(ex, "echo");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("body", "{\"text\":\"as text\"}"));
        assertThat(result.value().toString()).contains("as text");
    }

    @Test
    void listsRepeatTheQueryParameterAndCookiesAreSent() {
        var def = com.calpano.uniapi.model.ModelBuilder.api("t", "1")
                .operation(com.calpano.uniapi.model.ModelBuilder.operation("tags")
                        .http(com.calpano.uniapi.model.core.HttpMethod.GET, "/tags")
                        .param(com.calpano.uniapi.model.ParamBuilder.list("tag",
                                com.calpano.uniapi.model.ParamBuilder.stringType().build()).build())
                        .param(com.calpano.uniapi.model.ParamBuilder.single("session",
                                com.calpano.uniapi.model.ParamBuilder.stringType().build())
                                .binding(com.calpano.uniapi.model.param.ParameterBinding.COOKIE_ENV_VAR).build())
                        .build())
                .build();
        var ex = new RemoteRestExecutor(def, "http://" + LOOPBACK + ":" + port);
        var result = (ExecutionOutcome.Success) ex.execute(def.operations().get(0),
                Map.of("tag", java.util.List.of("a b", "c"), "session", "s1"));
        assertThat(result.value()).isEqualTo(Map.of("tags", java.util.List.of("a b", "c"), "session", "s1"));
    }

    @Test
    void anOperationWithoutAPathIsCalledOnTheUniApiRoute() {
        var hello = new HelloWorldExecutor();
        var server = new com.calpano.uniapi.adapter.rest.UniApiRestServer(hello).start(LOOPBACK, 0);
        try {
            var ex = new RemoteRestExecutor(hello.definition(), "http://" + LOOPBACK + ":" + server.port());
            var op = hello.definition().operations().get(0);
            assertThat(op.path()).isNull();
            var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("name", "Remote"));
            assertThat(result.value().toString()).contains("Hello, Remote");
        } finally {
            server.stop();
        }
    }

    // ── GET with path param ───────────────────────────────────────────────────

    @Test
    void getUser_byId() {
        var ex = executor();
        var op = findOp(ex, "getUser");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("id", "42"));
        // without a format, the default one: the parsed JSON, as with a format
        assertThat(result.value()).isEqualTo(Map.of("id", "42", "name", "User 42"));
    }

    @Test
    void aRenderedFormatAsksForJsonAndReturnsTheParsedValue() {
        var ex = executor();
        var op = findOp(ex, "getUser");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("id", "42"), com.calpano.uniapi.model.Formats.TEXT);
        assertThat(lastAccept).isEqualTo("application/json, */*;q=0.1");
        assertThat(result.value()).isEqualTo(Map.of("id", "42", "name", "User 42"));
    }

    @Test
    void aProducedFormatIsForwardedAndPassedThrough() {
        var ex = executor();
        var op = findOp(ex, "getUser");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("id", "7"),
                com.calpano.uniapi.model.Formats.produced("text/csv"));
        assertThat(lastAccept).isEqualTo("text/csv");
        assertThat(result.value()).isEqualTo(new Rendered("text/csv", "id,name\n7,User 7\n"));
    }

    // ── PUT with path param + body ────────────────────────────────────────────

    @Test
    void updateUser_pathAndBody() {
        var ex = executor();
        var op = findOp(ex, "updateUser");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("id", "7", "body", Map.of("name", "Bob")));
        assertThat(result.value().toString()).contains("Bob");
        assertThat(result.value().toString()).contains("7");
    }

    // ── DELETE → 4xx failure ──────────────────────────────────────────────────

    @Test
    void deleteItem_returns404Failure() {
        var ex = executor();
        var op = findOp(ex, "deleteItem");
        var result = ex.execute(op, Map.of("id", "99"));
        assertThat(result).isInstanceOf(ExecutionOutcome.Failure.class);
        var failure = (ExecutionOutcome.Failure) result;
        assertThat(failure.error().code()).isEqualTo("HTTP_404");
    }

    // ── GET with header param ─────────────────────────────────────────────────

    @Test
    void secure_withValidKey() {
        var ex = executor();
        var op = findOp(ex, "secure");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("X-Api-Key", "secret"));
        assertThat(result.value().toString()).contains("classified");
    }

    @Test
    void secure_withWrongKey_returns401Failure() {
        var ex = executor();
        var op = findOp(ex, "secure");
        var result = ex.execute(op, Map.of("X-Api-Key", "wrong"));
        assertThat(result).isInstanceOf(ExecutionOutcome.Failure.class);
        assertThat(((ExecutionOutcome.Failure) result).error().code()).isEqualTo("HTTP_401");
    }

    // ── JSON spec (alternative to YAML) ──────────────────────────────────────

    @Test
    void jsonSpec_parsedCorrectly() {
        String jsonSpec = """
                {
                  "openapi": "3.0.3",
                  "info": { "title": "json-api", "version": "2.0" },
                  "paths": {
                    "/greet": {
                      "get": {
                        "operationId": "greet",
                        "parameters": [{ "name": "name", "in": "query",
                                         "schema": { "type": "string" } }],
                        "responses": { "200": { "description": "OK" } }
                      }
                    }
                  }
                }
                """;
        var ex = new RemoteRestExecutor(jsonSpec, "http://" + LOOPBACK + ":" + port);
        assertThat(ex.definition().name()).isEqualTo("json-api");
        var op = findOp(ex, "greet");
        var result = (ExecutionOutcome.Success) ex.execute(op, Map.of("name", "JSON"));
        assertThat(result.value().toString()).contains("Hello, JSON!");
    }

    // ── helper ────────────────────────────────────────────────────────────────

    private static com.calpano.uniapi.model.core.Operation findOp(RemoteRestExecutor ex, String name) {
        return ex.definition().operations().stream()
                .filter(o -> o.name().equals(name))
                .findFirst().orElseThrow(() -> new AssertionError("op not found: " + name));
    }
}
