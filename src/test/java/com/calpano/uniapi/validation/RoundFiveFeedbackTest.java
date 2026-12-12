package com.calpano.uniapi.validation;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.Executors;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.executor.RemoteRestExecutor;
import com.calpano.uniapi.io.JsonSchemas;
import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.HttpMethod;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StringType;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.JSON;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.LOOPBACK;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.Oracle;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.callText;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.cli;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.flat;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.op;
import static com.calpano.uniapi.validation.RoundFourFeedbackTest.send;
import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The decisions of 2026-12-11 on the fifth round of downstream feedback: one test group per item. See
 * {@code doc/features/argument-validation.adoc}, {@code api-wide-errors.adoc} and {@code cli-customisation.adoc}.
 */
class RoundFiveFeedbackTest {

    /** xweb's colours: the prefix may be left out of the colours, not of {@code @auto} and {@code @none}. */
    static final StringType COLOUR = stringType().enumValues("@red", "@green", "@blue", "@auto", "@none")
            .optionalPrefix("@", "@red", "@green", "@blue").build();

    static final ApiDefinition DEF = api("xweb", "1")
            .operation(operation("view").http(HttpMethod.GET, "/views")
                    .param(single("levels", integerType().defaultValue(6).build()).build())
                    .param(single("cardLevels", integerType().defaultValue(5).build()).build())
                    .param(single("colour", COLOUR).build())
                    .param(single("prio", stringType().enumValues("A", "B", "C").build()).build())
                    .param(single("note", stringType().build()).build())
                    .param(single("root", stringType().build()).defaultValue(".").build())
                    .result(result(stringType().build()).format(Formats.JSON).format(Formats.YAML).build())
                    .build())
            .operation(operation("tenants").result(result(stringType().build()).build()).build())
            .operation(operation("set").param(single("key", stringType().build()).build()).build())
            .operation(operation("list").build())
            .build();

    /** Records what the caller gave; {@code view} answers as xweb's executor does. */
    static class Recorder implements IExecutor {
        final ApiDefinition def;
        final List<Map<String, Object>> calls = new ArrayList<>();
        final List<Set<String>> given = new ArrayList<>();

        Recorder(ApiDefinition def) { this.def = def; }

        @Override public ApiDefinition definition() { return def; }
        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            calls.add(new LinkedHashMap<>(args));
            given.add(Arguments.given(args));
            if (op.name().equals("view") && args.get("cardLevels") != null && args.get("levels") != null
                    && Long.parseLong(args.get("cardLevels").toString()) > Long.parseLong(args.get("levels").toString()))
                return ExecutionOutcome.badArgument(List.of("cardLevels", "levels"), "{cardLevels} must not be more than {levels}");
            return new ExecutionOutcome.Success("ok");
        }
    }

    // ── 1. @-files ────────────────────────────────────────────────────────────

    @Nested
    class AtFiles {
        Path file() throws Exception {
            Path dir = Files.createDirectories(Path.of("target", "round-five-atfiles"));
            Path red = dir.resolve("red");
            Files.writeString(red, "@blue\n");
            return red.toAbsolutePath();
        }

        @Test void anAtArgumentIsAValueNotAFile() throws Exception {
            Path red = file();
            Recorder r = new Recorder(DEF);
            assertThat(cli(r, "view", "--note", "@" + red).exit()).isEqualTo(0);
            assertThat(r.calls.get(0)).containsEntry("note", "@" + red);
            // an enum value is not read from a file either: rejected, as REST and MCP reject it
            RoundFourFeedbackTest.Run run = cli(r, "view", "--colour", "@" + red);
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains("--colour: must be one of");
            assertThat(cli(r, "view", "--colour", "@@red").exit()).isEqualTo(2);
            assertThat(cli(r, "view", "--colour", "@red").exit()).isEqualTo(0);
            assertThat(r.calls).hasSize(2);
        }

        @Test void anApiMayTurnItOn() throws Exception {
            Path red = file();
            Recorder r = new Recorder(DEF);
            StringWriter out = new StringWriter(), err = new StringWriter();
            int exit = new UniApiCliRunner(r, new PrintWriter(out), new PrintWriter(err)).expandAtFiles(true)
                    .run("view", "--note", "@" + red);
            assertThat(exit).isEqualTo(0);
            assertThat(r.calls.get(0)).containsEntry("note", "@blue");
        }
    }

    // ── 2. A reserved code for "no route" ─────────────────────────────────────

    @Nested
    class NoRoute {
        @Test void theNeutral404IsNoRoute() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                JsonNode body = JSON.readTree(send(server, "GET", "/favicon.ico", null, "Accept", "application/json").body());
                assertThat(body.path("code").asText()).isEqualTo("NO_ROUTE");
                assertThat(body.path("message").asText()).isEqualTo("No route at GET /favicon.ico");
            } finally {
                server.stop();
            }
        }

        @Test void reservedCodesKeepTheirStatus() {
            assertThat(StandardErrors.byCode("NO_ROUTE").resolvedHttpStatus()).isEqualTo(404);
            assertThat(StandardErrors.byCode("METHOD_NOT_ALLOWED").resolvedHttpStatus()).isEqualTo(405);
            assertThat(StandardErrors.ALL).doesNotContain(StandardErrors.NO_ROUTE);
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> api("t", "1")
                    .error(error("NO_ROUTE", "No such page").httpStatus(410).build())
                    .operation(operation("x").build()).build());
            assertThat(e).hasMessageThat().contains("NO_ROUTE");
            assertThrows(IllegalArgumentException.class, () -> api("t", "1")
                    .operation(operation("x").error(error("METHOD_NOT_ALLOWED", "no").httpStatus(400).build()).build())
                    .build());
            // a project's own NOT_FOUND, "no such item", is the project's
            ApiDefinition own = api("t", "1").error(error("NOT_FOUND", "No such issue").httpStatus(404).build())
                    .operation(operation("x").build()).build();
            assertThat(own.errors().get(0).code()).isEqualTo("NOT_FOUND");
        }
    }

    // ── 3. Defaulted or given ─────────────────────────────────────────────────

    @Nested
    class DefaultedOrGiven {
        @Test void theExecutorCanTellOnEveryTransport() throws Exception {
            Recorder r = new Recorder(DEF);
            cli(r, "view", "--levels", "7");
            assertThat(r.given.get(0)).containsExactly("levels");
            assertThat(r.calls.get(0)).containsEntry("cardLevels", "5");
            callText(r, "view", "{\"cardLevels\":2}");
            assertThat(r.given.get(1)).containsExactly("cardLevels");
            Executors.validated(r).execute(op(DEF, "view"), Map.of("levels", 7));
            assertThat(r.given.get(2)).containsExactly("levels");
            UniApiRestServer server = new UniApiRestServer(r).start(LOOPBACK, 0);
            try {
                send(server, "GET", "/views?levels=7", null);
                assertThat(r.given.get(3)).containsExactly("levels");
                // a client leaves the defaults to the server, whose executor can tell them apart too
                RemoteRestExecutor client = new RemoteRestExecutor(DEF, "http://" + LOOPBACK + ":" + server.port());
                assertThat(cli(client, "view", "--levels", "7").exit()).isEqualTo(0);
                assertThat(r.given.get(4)).containsExactly("levels");
                assertThat(r.calls.get(4)).containsEntry("cardLevels", 5L);
            } finally {
                server.stop();
            }
        }

        @Test void aDefaultedValueSaysSoInMessages() throws Exception {
            Recorder r = new Recorder(DEF);
            RoundFourFeedbackTest.Run run = cli(r, "view", "--levels", "3");
            assertThat(run.err()).contains(
                    "Error [BAD_ARGUMENT]: --cardLevels (default 5) must not be more than --levels\n");
            // both given: no mark
            assertThat(cli(r, "view", "--levels", "3", "--cardLevels", "4").err())
                    .contains("Error [BAD_ARGUMENT]: --cardLevels must not be more than --levels\n");
            assertThat(callText(r, "view", "{\"levels\":3}"))
                    .isEqualTo("Error [BAD_ARGUMENT]: cardLevels (default 5) must not be more than levels");
            UniApiRestServer server = new UniApiRestServer(r).start(LOOPBACK, 0);
            try {
                JsonNode detail = JSON.readTree(send(server, "GET", "/views?levels=3", null).body()).path("details").get(0);
                assertThat(detail.path("message").asText()).isEqualTo("cardLevels (default 5) must not be more than levels");
                assertThat(detail.path("messageTemplate").asText())
                        .isEqualTo("{cardLevels} (default 5) must not be more than {levels}");
                // through a client: marked once
                RemoteRestExecutor client = new RemoteRestExecutor(DEF, "http://" + LOOPBACK + ":" + server.port());
                assertThat(cli(client, "view", "--levels", "3").err())
                        .contains("Error [BAD_ARGUMENT]: --cardLevels (default 5) must not be more than --levels\n");
            } finally {
                server.stop();
            }
        }

        @Test void aPlainCopyCountsEveryKeyAsGiven() {
            Operation view = op(DEF, "view");
            Map<String, Object> prepared = Arguments.prepare(DEF, view, Map.of("levels", 7), Validation.STRICT);
            assertThat(Arguments.defaulted(prepared)).containsExactly("cardLevels", "root");
            assertThat(Arguments.isDefaulted(prepared, "cardLevels")).isTrue();
            assertThat(Arguments.defaulted(TextArguments.of(prepared))).containsExactly("cardLevels", "root");
            assertThat(Arguments.defaulted(ArgumentMap.copyOf(prepared))).containsExactly("cardLevels", "root");
            assertThat(Arguments.given(new LinkedHashMap<>(prepared))).containsExactly("levels", "cardLevels", "root");
            // a value put again is given
            prepared.put("cardLevels", 2);
            assertThat(Arguments.given(prepared)).containsExactly("levels", "cardLevels");
        }
    }

    // ── 4. Unknown operation with another method; 405 by Accept ──────────────

    @Nested
    class WrongMethod {
        @Test void anUnknownOperationIs404WhateverTheMethod() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                HttpResponse<String> get = send(server, "GET", "/api/operations/tenans", null);
                assertThat(get.statusCode()).isEqualTo(404);
                JsonNode body = JSON.readTree(get.body());
                assertThat(body.path("code").asText()).isEqualTo("UNKNOWN_OPERATION");
                assertThat(body.path("message").asText()).isEqualTo("Unknown operation \"tenans\"; did you mean tenants?");
                HttpResponse<String> known = send(server, "GET", "/api/operations/tenants", null);
                assertThat(known.statusCode()).isEqualTo(405);
                assertThat(JSON.readTree(known.body()).path("code").asText()).isEqualTo("METHOD_NOT_ALLOWED");
            } finally {
                server.stop();
            }
        }

        @Test void aHostRouteAnswers405ByAccept() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF))
                    .routes(config -> config.routes.get("/host", ctx -> ctx.result("host")))
                    .start(LOOPBACK, 0);
            try {
                HttpResponse<String> plain = send(server, "DELETE", "/host", null);
                assertThat(plain.statusCode()).isEqualTo(405);
                assertThat(plain.headers().firstValue("Content-Type").orElse("")).startsWith("text/plain");
                assertThat(plain.headers().firstValue("Allow").orElse("")).contains("GET");
                assertThat(plain.body()).isEqualTo("DELETE is not allowed on /host; use GET");
                HttpResponse<String> html = send(server, "DELETE", "/host", null, "Accept", "text/html");
                assertThat(html.headers().firstValue("Content-Type").orElse("")).startsWith("text/html");
                assertThat(html.body()).contains("405 Method Not Allowed");
                HttpResponse<String> json = send(server, "DELETE", "/host", null, "Accept", "application/json");
                assertThat(JSON.readTree(json.body()).path("code").asText()).isEqualTo("METHOD_NOT_ALLOWED");
                // uni-api's own paths answer in JSON whatever the client accepts
                HttpResponse<String> own = send(server, "DELETE", "/views", null);
                assertThat(own.statusCode()).isEqualTo(405);
                assertThat(own.headers().firstValue("Content-Type").orElse("")).contains("application/json");
            } finally {
                server.stop();
            }
        }
    }

    // ── 5. Tighter suggestions ────────────────────────────────────────────────

    @Nested
    class TighterSuggestions {
        @Test void noSuggestionForAReplacement() {
            assertThat(Suggestions.similar("Z", List.of("A", "B", "C"))).isEmpty();
            Operation view = op(DEF, "view");
            List<Violation> v = ArgumentValidator.check(DEF, view,
                    Arguments.prepare(DEF, view, Map.of("prio", "Z"), Validation.STRICT), Validation.STRICT);
            assertThat(v.get(0).message()).isEqualTo("must be one of A, B, C; got \"Z\"");
            // what was documented still holds
            assertThat(Suggestions.similar("pth", List.of("path"))).containsExactly("path");
            assertThat(Suggestions.similar("vew", List.of("view"))).containsExactly("view");
            assertThat(Suggestions.similar("gird", List.of("grid"))).containsExactly("grid");
        }

        @Test void aShortNameNeedsItsFirstLetter() throws Exception {
            assertThat(Suggestions.unknownOperation("get", List.of("set", "list")))
                    .isEqualTo("Unknown operation \"get\"");
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "get");
            assertThat(run.err()).contains("Error [UNKNOWN_OPERATION]: Unknown operation \"get\"\n");
            assertThat(callText(new Recorder(DEF), "get", "{}")).isEqualTo("Error [UNKNOWN_OPERATION]: Unknown operation \"get\"");
        }

        @Test void thePrefixRuleSuggestsTheCanonicalForm() {
            Operation view = op(DEF, "view");
            List<Violation> v = ArgumentValidator.check(DEF, view,
                    Arguments.prepare(DEF, view, Map.of("colour", "gren"), Validation.STRICT), Validation.STRICT);
            assertThat(v.get(0).message()).endsWith("; did you mean @green?");
        }
    }

    // ── 6. Format errors ──────────────────────────────────────────────────────

    @Nested
    class FormatErrors {
        @Test void inTheWordsOfAnEnum() throws Exception {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "view", "--format", "jsn");
            assertThat(run.exit()).isEqualTo(2);
            assertThat(run.err()).contains(
                    "Error [BAD_ARGUMENT]: --format: must be one of json, yaml, text; got \"jsn\"; did you mean json?\n");
            assertThat(run.err()).contains("Try 'xweb view --help'");
            assertThat(callText(new Recorder(DEF), "view", "{\"format\":\"jsn\"}")).isEqualTo(
                    "Error [BAD_ARGUMENT]: format: must be one of json, yaml; got \"jsn\"; did you mean json?");
        }
    }

    // ── 7. Small things ───────────────────────────────────────────────────────

    @Nested
    class Small {
        @Test void aRepeatedUnknownOptionIsReportedOnce() throws Exception {
            RoundFourFeedbackTest.Run run = cli(new Recorder(DEF), "view", "--bogus", "1", "--bogus", "2", "--other", "3");
            assertThat(run.err()).contains("2 invalid arguments:\n--bogus: is not a parameter of view; the options are --levels,");
            assertThat(run.err()).contains("\n--other: is not a parameter of view\n");
            assertThat(run.err().split("the options are", -1)).hasLength(2);
            // the same on REST and MCP: the parameters are listed once
            String mcp = callText(new Recorder(DEF), "view", "{\"bogus\":1,\"other\":2}");
            assertThat(mcp.split("the parameters are", -1)).hasLength(2);
        }

        @Test void aDefaultThatIsNoWordIsQuoted() {
            String help = flat(cli(new Recorder(DEF), "view", "--help").out());
            assertThat(help).contains("Default: \".\".");
            assertThat(help).contains("Default: 5.");
            assertThat(Arguments.showDefault("grid")).isEqualTo("grid");
            assertThat(Arguments.showDefault("@red")).isEqualTo("@red");
            assertThat(Arguments.showDefault("1.5")).isEqualTo("1.5");
            assertThat(Arguments.showDefault("a b")).isEqualTo("\"a b\"");
            assertThat(Arguments.showDefault("")).isEqualTo("\"\"");
            assertThat(Arguments.showDefault(List.of("a", "."))).isEqualTo("a, \".\"");
        }

        @Test void aPathLikeTheOperationsRouteGetsASuggestion() throws Exception {
            UniApiRestServer server = new UniApiRestServer(new Recorder(DEF)).start(LOOPBACK, 0);
            try {
                HttpResponse<String> response = send(server, "GET", "/api/operation/tenants", null);
                assertThat(response.statusCode()).isEqualTo(404);
                JsonNode body = JSON.readTree(response.body());
                assertThat(body.path("code").asText()).isEqualTo("UNKNOWN_OPERATION");
                assertThat(body.path("message").asText())
                        .isEqualTo("No operation at GET /api/operation/tenants; did you mean POST /api/operations/tenants?");
                assertThat(JSON.readTree(send(server, "POST", "/api/operatons/tenans", "{}").body()).path("message").asText())
                        .isEqualTo("No operation at POST /api/operatons/tenans; did you mean POST /api/operations/tenants?");
            } finally {
                server.stop();
            }
        }

        @Test void thePrefixRuleForSomeValues() throws Exception {
            Recorder r = new Recorder(DEF);
            assertThat(cli(r, "view", "--colour", "red").exit()).isEqualTo(0);
            assertThat(r.calls.get(0)).containsEntry("colour", "@red");
            RoundFourFeedbackTest.Run auto = cli(r, "view", "--colour", "auto");
            assertThat(auto.exit()).isEqualTo(2);
            assertThat(auto.err()).contains("--colour: must be one of @red, @green, @blue, @auto, @none "
                    + "(the @ may be left out of @red, @green and @blue); got \"auto\"; did you mean @auto?");
            assertThat(cli(r, "view", "--colour", "@auto").exit()).isEqualTo(0);
            assertThat(flat(cli(r, "view", "--help").out())).contains("The @ may be left out of @red, @green and @blue.");
            // the schema accepts what the server accepts
            Map<String, Object> schema = new JsonSchemas("#/$defs/").type(COLOUR);
            assertThat(schema).containsEntry(JsonSchemas.ENUM_OPTIONAL_PREFIX_VALUES_EXTENSION, List.of("@red", "@green", "@blue"));
            for (String value : List.of("@red", "red", "green", "@auto", "auto", "none", "@@red", "x"))
                assertWithMessage(value).that(Oracle.valid(schema, value)).isEqualTo(Oracle.accepted(COLOUR, value));
            StringType anyCase = stringType().enumValues("@red", "@auto").optionalPrefix("@", "@red").caseInsensitive().build();
            for (String value : List.of("RED", "@Red", "AUTO", "@AUTO", "auto"))
                assertWithMessage(value).that(Oracle.valid(new JsonSchemas("#/$defs/").type(anyCase), value))
                        .isEqualTo(Oracle.accepted(anyCase, value));
            // and it round-trips: the model's JSON and OpenAPI
            assertThat(ModelBuilder.fromJson(ModelBuilder.toJson(DEF), ApiDefinition.class)).isEqualTo(DEF);
            ApiDefinition back = OpenApiImporter.fromString(OpenApiExporter.toJson(DEF));
            StringType colour = (StringType) ((SingleParam) op(back, "view").params().stream()
                    .filter(p -> p.name().equals("colour")).findFirst().orElseThrow()).type();
            assertThat(colour.enumOptionalPrefixValues()).containsExactly("@red", "@green", "@blue").inOrder();
            assertThrows(IllegalArgumentException.class,
                    () -> stringType().enumValues("@red").optionalPrefix("@", "@blue").build());
        }
    }
}
