package com.calpano.uniapi.adapter;

import com.calpano.uniapi.adapter.cli.UniApiCliRunner;
import com.calpano.uniapi.adapter.mcp.McpHandler;
import com.calpano.uniapi.adapter.rest.OpenApiSpecGenerator;
import com.calpano.uniapi.adapter.rest.UniApiRestServer;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.ResultFormat;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;

/** One result, several formats: REST {@code Accept}, CLI {@code --format}/{@code --json}, MCP {@code format}. */
class ContentNegotiationTest {

    static final byte[] PDF = "%PDF-1.7 fake".getBytes(StandardCharsets.US_ASCII);
    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0, 1, 2};

    static final ApiDefinition DEF = api("shop", "1")
            .type("Order", objectType()
                    .property("id", integerType().build())
                    .property("item", stringType().build())
                    .build())
            .operation(operation("orders").description("List the orders")
                    .result(result(arrayType(typeRef("Order")).build())
                            .format(Formats.JSON)
                            .format(Formats.CSV)
                            .format("text/markdown")
                            .format("application/pdf")
                            .format("image/png")
                            .build())
                    .build())
            .operation(operation("note").result(result(stringType().build()).build()).build())
            .operation(operation("touch").build())
            .operation(operation("broken").result(result(stringType().build()).build())
                    .error(error("JAMMED", "The printer is jammed").exitCode(3).build()).build())
            .operation(operation("convert")
                    .param(single("format", stringType().build()).description("Input format").build())
                    .result(result(objectType().build()).format(Formats.JSON).format(Formats.YAML).build())
                    .build())
            .build();

    static List<Map<String, Object>> orders() {
        Map<String, Object> a = new LinkedHashMap<>(), b = new LinkedHashMap<>();
        a.put("id", 1); a.put("item", "tea");
        b.put("id", 22); b.put("item", "coffee");
        return List.of(a, b);
    }

    static final IExecutor EXECUTOR = new IExecutor() {
        @Override public ApiDefinition definition() { return DEF; }

        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
            return execute(op, args, op.result() != null ? op.result().defaultFormat() : null);
        }

        @Override public ExecutionOutcome execute(Operation op, Map<String, Object> args, ResultFormat format) {
            return switch (op.name()) {
                case "orders" -> new ExecutionOutcome.Success(switch (format.name()) {
                    case "markdown" -> "| id | item |\n|---|---|\n| 1 | tea |\n";
                    case "pdf" -> PDF;
                    case "png" -> new ByteArrayInputStream(PNG);
                    default -> orders();
                });
                case "note" -> new ExecutionOutcome.Success("hello");
                case "touch" -> new ExecutionOutcome.Success(null);
                case "broken" -> new ExecutionOutcome.Failure(op.errors().get(0));
                case "convert" -> new ExecutionOutcome.Success(Map.of("from", String.valueOf(args.get("format"))));
                default -> throw new IllegalArgumentException(op.name());
            };
        }
    };

    // ── REST ──────────────────────────────────────────────────────────────────

    @Nested
    class Rest {

        static UniApiRestServer server;
        static final HttpClient CLIENT = HttpClient.newHttpClient();

        @BeforeAll
        static void start() { server = new UniApiRestServer(EXECUTOR).start("127.0.0.1", 0); }

        @AfterAll
        static void stop() { server.stop(); }

        static HttpResponse<byte[]> post(String op, String accept) throws Exception {
            HttpRequest.Builder b = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + server.port() + "/api/operations/" + op))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("{}"));
            if (accept != null) b.header("Accept", accept);
            return CLIENT.send(b.build(), HttpResponse.BodyHandlers.ofByteArray());
        }

        static String text(HttpResponse<byte[]> r) { return new String(r.body(), StandardCharsets.UTF_8); }

        @Test
        void noAcceptGivesTheDefaultFormatWithoutAnEnvelope() throws Exception {
            var r = post("orders", null);
            assertThat(r.statusCode()).isEqualTo(200);
            assertThat(r.headers().firstValue("Content-Type").orElseThrow().replace(" ", "")).isEqualTo("application/json;charset=utf-8");
            assertThat(r.headers().firstValue("Vary")).hasValue("Accept");
            assertThat(text(r)).isEqualTo("[{\"id\":1,\"item\":\"tea\"},{\"id\":22,\"item\":\"coffee\"}]");
        }

        @Test
        void acceptChoosesARenderedFormat() throws Exception {
            var r = post("orders", "text/csv, application/json;q=0.5");
            assertThat(r.headers().firstValue("Content-Type").orElseThrow().replace(" ", "")).isEqualTo("text/csv;charset=utf-8");
            assertThat(text(r)).isEqualTo("id,item\n1,tea\n22,coffee\n");
        }

        @Test
        void acceptChoosesAProducedFormat() throws Exception {
            assertThat(text(post("orders", "text/markdown"))).startsWith("| id | item |");
            var pdf = post("orders", "application/pdf");
            assertThat(pdf.headers().firstValue("Content-Type")).hasValue("application/pdf");
            assertThat(pdf.body()).isEqualTo(PDF);
            assertThat(post("orders", "image/*").body()).isEqualTo(PNG);
        }

        @Test
        void nothingAcceptableIs406AndListsWhatIs() throws Exception {
            var r = post("orders", "image/gif");
            assertThat(r.statusCode()).isEqualTo(406);
            assertThat(text(r)).contains("\"available\":[\"application/json\",\"text/csv\",\"text/markdown\"");
        }

        @Test
        void aStringIsJsonByDefaultAndNoResultIs204() throws Exception {
            assertThat(text(post("note", null))).isEqualTo("\"hello\"");
            assertThat(post("note", null).headers().firstValue("Vary")).isEmpty();
            assertThat(post("touch", null).statusCode()).isEqualTo(204);
        }

        @Test
        void errorsStayJson() throws Exception {
            // broken has only JSON; it would answer CSV first, so the error must not depend on that
            var r = post("broken", "text/csv, */*;q=0.1");
            assertThat(r.statusCode()).isEqualTo(500);
            assertThat(text(r)).contains("\"code\":\"JAMMED\"");
        }

        @Test
        @SuppressWarnings("unchecked")
        void theLiveSpecListsEveryFormat() {
            Map<String, Object> paths = (Map<String, Object>) new OpenApiSpecGenerator().generate(DEF, null).get("paths");
            Map<String, Object> post = (Map<String, Object>) ((Map<String, Object>) paths.get("/api/operations/orders")).get("post");
            Map<String, Object> ok = (Map<String, Object>) ((Map<String, Object>) post.get("responses")).get("200");
            assertThat(((Map<String, Object>) ok.get("content")).keySet()).containsExactly(
                    "application/json", "text/csv", "text/markdown", "application/pdf", "image/png").inOrder();
            Map<String, Object> touch = (Map<String, Object>) ((Map<String, Object>) paths.get("/api/operations/touch")).get("post");
            assertThat(((Map<String, Object>) touch.get("responses")).keySet()).contains("204");
        }
    }

    // ── CLI ───────────────────────────────────────────────────────────────────

    @Nested
    class Cli {

        record Run(int exit, String out, String err, byte[] bytes) {}

        static Run run(boolean terminal, String... args) {
            StringWriter out = new StringWriter(), err = new StringWriter();
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            int exit = new UniApiCliRunner(EXECUTOR, new PrintWriter(out), new PrintWriter(err),
                    new ByteArrayInputStream(new byte[0]), terminal, bytes).run(args);
            return new Run(exit, out.toString(), err.toString(), bytes.toByteArray());
        }

        @Test
        void aTerminalGetsAnAlignedTableAndAPipeTabSeparatedLines() {
            assertThat(run(true, "orders").out()).isEqualTo("ID  ITEM\n1   tea\n22  coffee\n");
            assertThat(run(false, "orders").out()).isEqualTo("1\ttea\n22\tcoffee\n");
        }

        @Test
        void jsonIsAskedFor() {
            assertThat(run(false, "orders", "--json").out())
                    .isEqualTo("[{\"id\":1,\"item\":\"tea\"},{\"id\":22,\"item\":\"coffee\"}]" + System.lineSeparator());
            assertThat(run(true, "orders", "--json").out()).contains("\"item\" : \"tea\"");
            assertThat(run(false, "orders", "--format", "json").out()).startsWith("[{\"id\":1");
        }

        @Test
        void formatChoosesAnyDeclaredFormat() {
            assertThat(run(false, "orders", "--format", "csv").out()).isEqualTo("id,item\n1,tea\n22,coffee\n");
            // a format the operation produces is a document: its bytes, never encoded again (round-33 feedback)
            assertThat(new String(run(true, "orders", "--format", "markdown").bytes(),
                    java.nio.charset.StandardCharsets.UTF_8)).startsWith("| id | item |");
            assertThat(run(false, "orders", "--format", "text").out()).isEqualTo("1\ttea\n22\tcoffee\n");
        }

        @Test
        void anUnknownFormatIsAUsageError() {
            Run r = run(false, "orders", "--format", "xml");
            assertThat(r.exit()).isEqualTo(2);
            // round 5: in the words of an enum violation
            assertThat(r.err()).contains("Error [BAD_ARGUMENT]: --format: must be one of json, csv, markdown, pdf, png, text; got \"xml\"");
        }

        @Test
        void binaryGoesToTheByteStreamButNeverToATerminal() {
            Run piped = run(false, "orders", "--format", "pdf");
            assertThat(piped.exit()).isEqualTo(0);
            assertThat(piped.bytes()).isEqualTo(PDF);
            Run tty = run(true, "orders", "--format", "png");
            assertThat(tty.exit()).isEqualTo(2);
            assertThat(tty.err()).contains("redirect it to a file");
            assertThat(tty.bytes()).isEmpty();
        }

        @Test
        void helpListsTheFormats() {
            String help = run(false, "orders", "--help").out();
            assertThat(help).contains("--format=<format>");
            assertThat(help).contains("Result format: json, csv, markdown, pdf, png, text.");
            assertThat(help).contains("--json");
        }

        @Test
        void aParameterNamedFormatKeepsItsName() {
            Run r = run(false, "convert", "--format", "csv", "--output-format", "yaml");
            assertThat(r.exit()).isEqualTo(0);
            assertThat(r.out()).isEqualTo("from: csv\n");
        }

        @Test
        void aStringIsWrittenAsItIs() {
            assertThat(run(false, "note").out()).isEqualTo("hello" + System.lineSeparator());
            assertThat(run(false, "note", "--json").out()).isEqualTo("\"hello\"" + System.lineSeparator());
        }

        @Test
        void aFailureExitsWithItsExitCode() {
            Run r = run(false, "broken");
            assertThat(r.exit()).isEqualTo(3);
            assertThat(r.err()).contains("Error [JAMMED]: The printer is jammed");
        }
    }

    // ── MCP ───────────────────────────────────────────────────────────────────

    @Nested
    class Mcp {

        static final ObjectMapper JSON = new ObjectMapper();

        static JsonNode call(String tool, String arguments) throws Exception {
            String response = new McpHandler(EXECUTOR).handle("{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\","
                    + "\"params\":{\"name\":\"" + tool + "\",\"arguments\":" + arguments + "}}");
            return JSON.readTree(response).path("result");
        }

        @Test
        void theFormatArgumentIsAnEnumOfTheFormats() throws Exception {
            JsonNode tools = JSON.readTree(new McpHandler(EXECUTOR).handle(
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/list\",\"params\":{}}")).path("result").path("tools");
            for (JsonNode tool : tools) {
                JsonNode props = tool.path("inputSchema").path("properties");
                switch (tool.path("name").asText()) {
                    case "orders" -> assertThat(props.path("format").path("enum").toString())
                            .isEqualTo("[\"json\",\"csv\",\"markdown\",\"pdf\",\"png\"]");
                    case "note" -> assertThat(props.has("format")).isFalse();
                    case "convert" -> {
                        assertThat(props.path("format").path("type").asText()).isEqualTo("string");   // the parameter
                        assertThat(props.path("output_format").path("enum").toString()).isEqualTo("[\"json\",\"yaml\"]");
                    }
                    default -> { }
                }
            }
        }

        @Test
        void jsonByDefaultAndTextFormatsOnRequest() throws Exception {
            assertThat(call("orders", "{}").path("content").get(0).path("text").asText())
                    .isEqualTo("[{\"id\":1,\"item\":\"tea\"},{\"id\":22,\"item\":\"coffee\"}]");
            assertThat(call("orders", "{\"format\":\"csv\"}").path("content").get(0).path("text").asText())
                    .isEqualTo("id,item\n1,tea\n22,coffee\n");
            assertThat(call("note", "{}").path("content").get(0).path("text").asText()).isEqualTo("hello");
        }

        @Test
        void imagesAreImagesAndOtherBinariesEmbeddedResources() throws Exception {
            JsonNode png = call("orders", "{\"format\":\"png\"}").path("content").get(0);
            assertThat(png.path("type").asText()).isEqualTo("image");
            assertThat(png.path("mimeType").asText()).isEqualTo("image/png");
            assertThat(java.util.Base64.getDecoder().decode(png.path("data").asText())).isEqualTo(PNG);
            JsonNode pdf = call("orders", "{\"format\":\"pdf\"}").path("content").get(0);
            assertThat(pdf.path("type").asText()).isEqualTo("resource");
            assertThat(pdf.path("resource").path("mimeType").asText()).isEqualTo("application/pdf");
            assertThat(java.util.Base64.getDecoder().decode(pdf.path("resource").path("blob").asText())).isEqualTo(PDF);
        }

        @Test
        void theFormatArgumentIsNotPassedToTheOperation() throws Exception {
            assertThat(call("convert", "{\"format\":\"csv\",\"output_format\":\"yaml\"}").path("content").get(0)
                    .path("text").asText()).isEqualTo("from: csv\n");
        }

        @Test
        void anUnknownFormatIsAToolError() throws Exception {
            JsonNode r = call("orders", "{\"format\":\"xml\"}");
            assertThat(r.path("isError").asBoolean()).isTrue();
            // round 5: in the words of an enum violation, as BAD_ARGUMENT
            assertThat(r.path("content").get(0).path("text").asText())
                    .startsWith("Error [BAD_ARGUMENT]: format: must be one of json, csv, markdown, pdf, png; got \"xml\"");
        }
    }
}
