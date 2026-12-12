package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.OpenApiSpecGenerator;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.model.core.HttpMethod.GET;
import static com.google.common.truth.Truth.assertThat;

/**
 * Argument validation on every transport: a call that breaks the declaration is answered
 * {@code BAD_ARGUMENT} and never reaches the executor. The API is shaped like backstart-mock's
 * {@code grant}, whose {@code --quantity 0} used to succeed.
 */
class ArgumentValidationAdaptersTest {

    static final String LOOPBACK = "127.0.0.1";
    static final ObjectMapper JSON = new ObjectMapper();

    static ApiDefinition shop(OperationError... apiErrors) {
        var b = api("shop", "1");
        for (OperationError e : apiErrors) b.error(e);
        return b
                .operation(operation("grant")
                        .param(single("user", stringType().build()).required(true).build())
                        .param(single("quantity", integerType().minValue(1L).build()).build())
                        .param(single("plan", stringType().enumValues("basic", "pro").build()).build())
                        .param(flag("trial").build())
                        .result(result(stringType().build()).build())
                        .build())
                .operation(operation("show")
                        .param(positional(0, stringType().minLength(2).build()).name("name").build())
                        .result(result(stringType().build()).build())
                        .build())
                .operation(operation("listGrants").http(GET, "/grants")
                        .param(single("limit", integerType().minValue(1L).maxValue(100L).build()).build())
                        .param(single("X-Trace", stringType().build()).binding(ParameterBinding.HEADER).build())
                        .result(result(stringType().build()).build())
                        .build())
                .build();
    }

    static final ApiDefinition DEF = shop();

    /** Records each call that gets through; answers with the arguments it got. */
    static final class Recorder implements IExecutor {
        final ApiDefinition def;
        final Validation validation;
        final List<Map<String, Object>> calls = new ArrayList<>();

        Recorder(ApiDefinition def, Validation validation) {
            this.def = def;
            this.validation = validation;
        }

        @Override public ApiDefinition definition() { return def; }
        @Override public Validation validation() { return validation; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(Map.copyOf(args));
            return new ExecutionOutcome.Success("ok " + new java.util.TreeMap<>(args));
        }
    }

    static Recorder strict = new Recorder(DEF, Validation.STRICT);

    @BeforeEach
    void reset() {
        strict.calls.clear();
    }

    record Run(int exit, String out, String err) {}

    static Run cli(IExecutor executor, String... args) {
        StringWriter out = new StringWriter(), err = new StringWriter();
        int exit = new UniApiCliRunner(executor, new PrintWriter(out), new PrintWriter(err)).run(args);
        return new Run(exit, out.toString(), err.toString());
    }

    // ── CLI ───────────────────────────────────────────────────────────────────

    @Nested
    class Cli {
        @Test void quantityZeroIsRejected() {
            Run r = cli(strict, "grant", "--user", "max", "--quantity", "0");
            assertThat(r.exit()).isEqualTo(2);
            assertThat(r.err()).contains("Error [BAD_ARGUMENT]: --quantity: must be at least 1, got 0");
            assertThat(r.err()).contains("Try 'shop grant --help'");
            assertThat(strict.calls).isEmpty();
        }

        @Test void aMissingRequiredOptionIsABadArgumentNotAUsageError() {
            Run r = cli(strict, "grant", "--quantity", "2");
            assertThat(r.exit()).isEqualTo(2);
            assertThat(r.err()).contains("Error [BAD_ARGUMENT]: --user: is required");
            assertThat(r.err()).doesNotContain("Usage:");
            assertThat(strict.calls).isEmpty();
        }

        @Test void aMissingPositionalIsABadArgument() {
            Run r = cli(strict, "show");
            assertThat(r.exit()).isEqualTo(2);
            assertThat(r.err()).contains("Error [BAD_ARGUMENT]: <name>: is required");
            assertThat(cli(strict, "show", "x").err()).contains("<name>: must be at least 2 characters long, got \"x\"");
        }

        @Test void allViolationsAtOnce() {
            Run r = cli(strict, "grant", "--quantity", "zero", "--plan", "gold");
            assertThat(r.err()).contains("""
                    Error [BAD_ARGUMENT]: 3 invalid arguments:
                    --quantity: must be an integer, got "zero"
                    --plan: must be one of basic, pro; got "gold"
                    --user: is required""");
        }

        @Test void aValidCallGetsTheTextAsBefore() {
            Run r = cli(strict, "grant", "--user", "max", "--quantity", "5");
            assertThat(r.exit()).isEqualTo(0);
            assertThat(strict.calls).containsExactly(Map.of("user", "max", "quantity", "5"));
        }

        @Test void anApiCanChangeTheExitCode() {
            ApiDefinition def = shop(error(StandardErrors.BAD_ARGUMENT, "Bad input").exitCode(64).build());
            Run r = cli(new Recorder(def, Validation.STRICT), "grant", "--user", "max", "--quantity", "0");
            assertThat(r.exit()).isEqualTo(64);
            assertThat(r.err()).contains("Error [BAD_ARGUMENT]: --quantity: must be at least 1, got 0");
        }

        @Test void offPassesEverything() {
            Recorder off = new Recorder(DEF, Validation.OFF);
            assertThat(cli(off, "grant", "--quantity", "0").exit()).isEqualTo(0);
            assertThat(off.calls).hasSize(1);
        }
    }

    // ── MCP ───────────────────────────────────────────────────────────────────

    @Nested
    class Mcp {
        JsonNode call(IExecutor executor, String arguments) throws Exception {
            String response = new McpHandler(executor).handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"grant\",\"arguments\":" + arguments + "}}");
            return JSON.readTree(response).path("result");
        }

        @Test void aToolErrorTheModelCanRead() throws Exception {
            JsonNode result = call(strict, "{\"user\":\"max\",\"quantity\":0}");
            assertThat(result.path("isError").asBoolean()).isTrue();
            assertThat(result.path("content").get(0).path("text").asText())
                    .isEqualTo("Error [BAD_ARGUMENT]: quantity: must be at least 1, got 0");
            assertThat(strict.calls).isEmpty();
        }

        @Test void jsonTypesOnlyAndNoUnknownArguments() throws Exception {
            String text = call(strict, "{\"user\":\"max\",\"quantity\":\"5\",\"quantitiy\":5}")
                    .path("content").get(0).path("text").asText();
            assertThat(text).contains("quantity: must be a JSON integer, got the string \"5\"");
            assertThat(text).contains("quantitiy: is not a parameter of grant");
            assertThat(strict.calls).isEmpty();
        }

        @Test void lenientTakesTextAndExtraKeys() throws Exception {
            Recorder lenient = new Recorder(DEF, Validation.LENIENT);
            assertThat(call(lenient, "{\"user\":\"max\",\"quantity\":\"5\",\"extra\":1}").path("isError").asBoolean()).isFalse();
            assertThat(call(lenient, "{\"user\":\"max\",\"quantity\":\"0\"}").path("isError").asBoolean()).isTrue();
        }

        @Test void theInputSchemaAdvertisesWhatIsChecked() throws Exception {
            JsonNode tools = JSON.readTree(new McpHandler(strict).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}")).path("result").path("tools");
            JsonNode grant = tools.get(0).path("inputSchema");
            assertThat(grant.path("required").toString()).isEqualTo("[\"user\"]");
            assertThat(grant.path("additionalProperties").asBoolean(true)).isFalse();
            assertThat(grant.path("properties").path("quantity").toString()).isEqualTo("{\"type\":\"integer\",\"minimum\":1}");
            assertThat(grant.path("properties").path("plan").path("enum").toString()).isEqualTo("[\"basic\",\"pro\"]");
        }
    }

    // ── REST, and a RemoteRestExecutor in front of it ─────────────────────────

    @Nested
    class Rest {
        static UniApiRestServer server;
        static String base;
        static final HttpClient HTTP = HttpClient.newHttpClient();

        @BeforeAll
        static void start() {
            server = new UniApiRestServer(strict).start(LOOPBACK, 0);
            base = "http://" + LOOPBACK + ":" + server.port();
        }

        @AfterAll
        static void stop() {
            server.stop();
        }

        HttpResponse<String> post(String op, String body) throws Exception {
            return HTTP.send(HttpRequest.newBuilder(URI.create(base + "/api/operations/" + op))
                    .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
        }

        HttpResponse<String> get(String path) throws Exception {
            return HTTP.send(HttpRequest.newBuilder(URI.create(base + path)).build(), HttpResponse.BodyHandlers.ofString());
        }

        @Test void thePostRouteAnswers400WithDetails() throws Exception {
            HttpResponse<String> r = post("grant", "{\"user\":\"max\",\"quantity\":0}");
            assertThat(r.statusCode()).isEqualTo(400);
            JsonNode body = JSON.readTree(r.body());
            assertThat(body.path("code").asText()).isEqualTo("BAD_ARGUMENT");
            assertThat(body.path("message").asText()).isEqualTo("quantity: must be at least 1, got 0");
            assertThat(body.path("details").toString()).isEqualTo("[{\"parameter\":\"quantity\",\"path\":\"quantity\","
                    + "\"rule\":\"minimum\",\"message\":\"must be at least 1, got 0\"}]");
            assertThat(strict.calls).isEmpty();
        }

        @Test void aJsonBodyNeedsJsonTypes() throws Exception {
            assertThat(post("grant", "{\"user\":\"max\",\"quantity\":\"5\"}").statusCode()).isEqualTo(400);
            assertThat(post("grant", "{\"user\":\"max\",\"quantity\":5}").statusCode()).isEqualTo(200);
            assertThat(strict.calls).containsExactly(Map.of("user", "max", "quantity", 5));
        }

        @Test void aMalformedBodyIsABadArgument() throws Exception {
            HttpResponse<String> r = post("grant", "{\"user\":");
            assertThat(r.statusCode()).isEqualTo(400);
            assertThat(JSON.readTree(r.body()).path("code").asText()).isEqualTo("BAD_ARGUMENT");
            assertThat(post("grant", "[1,2]").statusCode()).isEqualTo(400);
            assertThat(strict.calls).isEmpty();
        }

        @Test void theOwnRouteTakesTextAndChecksIt() throws Exception {
            HttpResponse<String> r = get("/grants?limit=0");
            assertThat(r.statusCode()).isEqualTo(400);
            JsonNode body = JSON.readTree(r.body());
            assertThat(body.path("message").asText()).isEqualTo("limit: must be at least 1, got 0");
            assertThat(body.path("details").get(0).path("rule").asText()).isEqualTo("minimum");
            assertThat(get("/grants?limit=5").statusCode()).isEqualTo(200);
        }

        @Test void theLiveSpecListsRequiredAndConstraints() {
            Map<String, Object> spec = new OpenApiSpecGenerator().generate(DEF, base);
            String text = spec.toString();
            assertThat(text).contains("required=[user]");
            assertThat(text).contains("quantity={type=integer, minimum=1}");
            assertThat(text).contains("additionalProperties=false");
            assertThat(new OpenApiSpecGenerator(Validation.LENIENT).generate(DEF, base).toString())
                    .doesNotContain("additionalProperties=false");
        }

        @Test void aRemoteClientGetsTheServersRejection() {
            // OFF leaves the check to the server (the default is now the server's mode, STRICT; decided 2026-12-11)
            RemoteRestExecutor remote = new RemoteRestExecutor(DEF, base, HttpClient.newHttpClient(), Validation.OFF);
            assertThat(new RemoteRestExecutor(DEF, base).validation()).isEqualTo(Validation.STRICT);
            Run r = cli(remote, "grant", "--user", "max", "--quantity", "0");
            assertThat(r.exit()).isEqualTo(2);
            // the server's details name the parameter, which the CLI shows as its option (round-2 feedback)
            assertThat(r.err()).contains("Error [BAD_ARGUMENT]: --quantity: must be at least 1, got 0");
            assertThat(r.err()).contains("Try 'shop grant --help'");
            assertThat(strict.calls).isEmpty();
        }

        @Test void aRemoteClientSendsTextFormsAsJson() {
            RemoteRestExecutor remote = new RemoteRestExecutor(DEF, base);
            Run r = cli(remote, "grant", "--user", "max", "--quantity", "5", "--trial");
            assertThat(r.exit()).isEqualTo(0);
            assertThat(strict.calls).containsExactly(Map.of("user", "max", "quantity", 5, "trial", true));
        }

        @Test void aValidatingRemoteClientSavesTheRoundTrip() {
            RemoteRestExecutor remote = new RemoteRestExecutor(DEF, base, HttpClient.newHttpClient(), Validation.STRICT);
            Run r = cli(remote, "grant", "--user", "max", "--quantity", "0");
            assertThat(r.err()).contains("Error [BAD_ARGUMENT]: --quantity: must be at least 1, got 0");
        }

        @Test void aRequestThatCannotBeBuiltIsABadArgument() {
            RemoteRestExecutor remote = new RemoteRestExecutor(DEF, base);
            Operation list = DEF.operations().get(2);
            ExecutionOutcome outcome = remote.execute(list, Map.of("X-Trace", "a\nb"));
            OperationError e = ((ExecutionOutcome.Failure) outcome).error();
            assertThat(e.code()).isEqualTo("BAD_ARGUMENT");
            assertThat(e.message()).startsWith("Cannot build the request for listGrants");
            assertThat(e.resolvedHttpStatus()).isEqualTo(400);
            assertThat(e.resolvedExitCode()).isEqualTo(2);
        }
    }
}
