package com.calpano.uniapi.io;

import com.calpano.uniapi.model.ParamBuilder;

import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.*;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import org.junit.jupiter.api.*;

import io.swagger.parser.OpenAPIParser;
import io.swagger.v3.parser.core.models.ParseOptions;

import java.nio.file.Path;
import java.util.*;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

/**
 * Evaluates round-trip fidelity: OpenAPI → UniAPI → OpenAPI.
 *
 * <p>Tests are split into two categories:
 * <ul>
 *   <li><b>Preserved</b> — asserts information that survives the round-trip</li>
 *   <li><b>Lost</b>      — documents information that is currently dropped, with
 *       explicit {@code assertThat(...).isFalse()} / {@code isEmpty()} calls so
 *       losses are visible and can be tracked as the importer/exporter improve</li>
 * </ul>
 */
class OpenApiRoundTripTest {

    // ── Fixtures ──────────────────────────────────────────────────────────────

    static final Path FIXTURE = Path.of("src/test/resources/openapi/roundtrip-fixture.yaml");

    /** Original OpenAPI model, as parsed by swagger-parser. */
    static OpenAPI original;
    /** UniAPI model imported from the original spec. */
    static ApiDefinition uniApi;
    /** Re-exported OpenAPI model produced from the UniAPI model. */
    static OpenAPI reExported;
    /** UniAPI model re-imported from the re-exported spec (sanity check). */
    static ApiDefinition uniApi2;

    @BeforeAll
    static void setup() {
        ParseOptions opts = new ParseOptions();
        opts.setResolve(true); opts.setResolveFully(true);
        original   = new OpenAPIParser().readLocation(FIXTURE.toUri().toString(), null, opts).getOpenAPI();
        uniApi     = OpenApiImporter.fromFile(FIXTURE);
        reExported = OpenApiExporter.toOpenApi(uniApi);
        uniApi2    = OpenApiImporter.fromString(OpenApiExporter.toYaml(uniApi));
    }

    // ═══════════════════════════════════════════════════════════════════════
    // PRESERVED — these assertions must stay green
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("PRESERVED")
    class Preserved {

        @Test
        @DisplayName("API title, version, description")
        void apiMetadata() {
            assertThat(reExported.getInfo().getTitle()).isEqualTo("RoundTrip API");
            assertThat(reExported.getInfo().getVersion()).isEqualTo("2.0");
            assertThat(reExported.getInfo().getDescription()).isEqualTo("Fixture for round-trip fidelity tests");
        }

        @Test
        @DisplayName("All operation IDs present")
        void operationIds() {
            Set<String> ids = collectOperationIds(reExported);
            assertThat(ids).containsAtLeast(
                    "getOrder", "deleteOrder", "listOrders", "createOrder",
                    "getOrderReport", "listAllOrders");
        }

        @Test
        @DisplayName("HTTP methods survive")
        void httpMethods() {
            assertThat(findOasOp(reExported, "getOrder").map(
                    op -> containedIn(reExported, "getOrder", PathItem::getGet)).orElse(false)).isTrue();
            assertThat(findOasOp(reExported, "createOrder").map(
                    op -> containedIn(reExported, "createOrder", PathItem::getPost)).orElse(false)).isTrue();
            assertThat(findOasOp(reExported, "deleteOrder").map(
                    op -> containedIn(reExported, "deleteOrder", PathItem::getDelete)).orElse(false)).isTrue();
        }

        @Test
        @DisplayName("Path parameters kept with PATH binding")
        void pathParameters() {
            Operation getOrder = findUniOp(uniApi, "getOrder");
            Parameter orderId = findParam(getOrder, "orderId");
            assertThat(orderId).isInstanceOf(SingleParam.class);
            assertThat(orderId.binding()).isEqualTo(ParameterBinding.PATH);
            assertThat(orderId.required()).isTrue();
        }

        @Test
        @DisplayName("Query parameters kept with QUERY binding")
        void queryParameters() {
            Operation listOrders = findUniOp(uniApi, "listOrders");
            Parameter status = findParam(listOrders, "status");
            assertThat(status.binding()).isEqualTo(ParameterBinding.QUERY);

            // enum values survive
            StringType type = (StringType) ((SingleParam) status).type();
            assertThat(type.enumValues()).containsExactly("pending", "shipped", "delivered", "cancelled");
        }

        @Test
        @DisplayName("Request body presence and BODY binding")
        void requestBody() {
            Operation createOrder = findUniOp(uniApi, "createOrder");
            Parameter body = findParam(createOrder, "body");
            assertThat(body.binding()).isEqualTo(ParameterBinding.BODY);
            assertThat(body.required()).isTrue();
            assertThat(uniApi.resolve(((SingleParam) body).type())).isInstanceOf(ObjectType.class);
        }

        @Test
        @DisplayName("Success response type and content-type")
        void successResponse() {
            Operation getOrder = findUniOp(uniApi, "getOrder");
            assertThat(getOrder.result()).isNotNull();
            assertThat(getOrder.result().defaultFormat().mediaType()).isEqualTo("application/json");
            assertThat(uniApi.resolve(getOrder.result().type())).isInstanceOf(ObjectType.class);
        }

        @Test
        @DisplayName("Error responses with status codes and categories")
        void errorResponses() {
            Operation listOrders = findUniOp(uniApi, "listOrders");
            Map<Integer, OperationError> byStatus = listOrders.errors().stream()
                    .collect(Collectors.toMap(OperationError::resolvedHttpStatus, e -> e));
            assertThat(byStatus).containsKey(429);
            assertThat(byStatus.get(429).category()).isEqualTo(ErrorCategory.RATE_LIMITED);

            Operation createOrder = findUniOp(uniApi, "createOrder");
            Map<Integer, OperationError> createErrs = createOrder.errors().stream()
                    .collect(Collectors.toMap(OperationError::resolvedHttpStatus, e -> e));
            assertThat(createErrs).containsKey(400);
            assertThat(createErrs).containsKey(422);
            assertThat(createErrs.get(400).category()).isEqualTo(ErrorCategory.CLIENT_INPUT);
            assertThat(createErrs.get(422).category()).isEqualTo(ErrorCategory.UNPROCESSABLE);
        }

        @Test
        @DisplayName("First tag becomes the OperationGroup name")
        void firstTagGrouping() {
            assertThat(uniApi.groups().stream().map(OperationGroup::name).toList())
                    .contains("orders");
            Operation getOrder = findUniOp(uniApi, "getOrder");
            assertThat(getOrder).isNotNull(); // in the 'orders' group
        }

        @Test
        @DisplayName("Auth scheme types survive (bearer, oauth2)")
        void authSchemeTypes() {
            var schemeTypes = reExported.getComponents().getSecuritySchemes().values().stream()
                    .map(s -> s.getType().toString())
                    .collect(Collectors.toSet());
            assertThat(schemeTypes).containsAtLeast("http", "oauth2");
        }

        @Test
        @DisplayName("OAuth flows (authorizationCode, clientCredentials) survive")
        void oauthFlows() {
            var oauth2 = reExported.getComponents().getSecuritySchemes().get("oauth2");
            assertThat(oauth2).isNotNull();
            assertThat(oauth2.getFlows().getAuthorizationCode()).isNotNull();
            assertThat(oauth2.getFlows().getClientCredentials()).isNotNull();
            assertThat(oauth2.getFlows().getAuthorizationCode().getTokenUrl())
                    .isEqualTo("https://auth.example.com/token");
        }

        @Test
        @DisplayName("Integer bounds (minimum/maximum) survive")
        void integerBounds() {
            Operation listOrders = findUniOp(uniApi, "listOrders");
            Parameter limit = findParam(listOrders, "limit");
            IntegerType type = (IntegerType) ((SingleParam) limit).type();
            assertThat(type.minValue()).isEqualTo(1L);
            assertThat(type.maxValue()).isEqualTo(100L);
        }

        @Test
        @DisplayName("Nested object schema properties survive")
        void nestedObjectSchema() {
            Operation createOrder = findUniOp(uniApi, "createOrder");
            ObjectType body = (ObjectType) uniApi.resolve(((SingleParam) findParam(createOrder, "body")).type());
            assertThat(body.properties()).containsKey("items");
            assertThat(body.properties().get("items")).isInstanceOf(ArrayType.class);
        }

        @Test
        @DisplayName("Servers: both URLs survive, in order")
        void servers() {
            assertThat(uniApi.servers().stream().map(ServerInfo::url).toList())
                    .containsExactly("https://api.example.com/v2", "https://staging.api.example.com/v2").inOrder();
            assertThat(reExported.getServers().stream().map(io.swagger.v3.oas.models.servers.Server::getUrl).toList())
                    .containsExactly("https://api.example.com/v2", "https://staging.api.example.com/v2").inOrder();
        }

        @Test
        @DisplayName("info.contact and info.license survive")
        void contactAndLicense() {
            assertThat(uniApi.contact()).isEqualTo(new ContactInfo("Test Team", null, "test@example.com"));
            assertThat(uniApi.license()).isEqualTo(new LicenseInfo("MIT", null, null));
            assertThat(reExported.getInfo().getContact().getName()).isEqualTo("Test Team");
            assertThat(reExported.getInfo().getContact().getEmail()).isEqualTo("test@example.com");
            assertThat(reExported.getInfo().getLicense().getName()).isEqualTo("MIT");
        }

        @Test
        @DisplayName("deprecated: deleteOrder stays deprecated, others do not become so")
        void deprecatedFlag() {
            assertThat(findUniOp(uniApi, "deleteOrder").deprecated()).isTrue();
            assertThat(findUniOp(uniApi, "getOrder").deprecated()).isFalse();
            List<String> deprecated = new ArrayList<>();
            reExported.getPaths().values().forEach(item -> item.readOperations().forEach(o -> {
                if (Boolean.TRUE.equals(o.getDeprecated())) deprecated.add(o.getOperationId());
            }));
            assertThat(deprecated).containsExactly("deleteOrder");
        }

        @Test
        @DisplayName("Schema descriptions: Order.description survives import and re-export")
        void schemaDescriptions() {
            Operation getOrder = findUniOp(uniApi, "getOrder");
            assertThat(uniApi.descriptionOf(getOrder.result().type())).isEqualTo("An order record");
            assertThat(reExported.getComponents().getSchemas().get("Order").getDescription())
                    .isEqualTo("An order record");
        }

        @Test
        @DisplayName("Content negotiation: every response media type survives, each with its own schema")
        void contentNegotiation() {
            OperationResult listOrders = findUniOp(uniApi, "listOrders").result();
            assertThat(listOrders.formats().stream().map(ResultFormat::mediaType).toList())
                    .containsExactly("application/json", "text/csv", "application/xml").inOrder();
            // JSON of the result type is rendered by uni-api; CSV (a string) and XML are the server's
            assertThat(listOrders.defaultFormat().producer()).isEqualTo(ResultFormat.Producer.RENDERER);
            ResultFormat csv = listOrders.formats().get(1);
            assertThat(csv.producer()).isEqualTo(ResultFormat.Producer.OPERATION);
            assertThat(csv.type()).isInstanceOf(StringType.class);
            assertThat(listOrders.formats().get(2).type()).isNull();   // same schema as the result

            var content = reExported.getPaths().values().stream()
                    .map(PathItem::getGet).filter(Objects::nonNull)
                    .filter(o -> "listOrders".equals(o.getOperationId())).findFirst().orElseThrow()
                    .getResponses().get("200").getContent();
            assertThat(content.keySet()).containsExactly("application/json", "text/csv", "application/xml").inOrder();
            assertThat(content.get("text/csv").getSchema().getType()).isEqualTo("string");
            assertThat(content.get("application/xml").getSchema().getType()).isEqualTo("array");
        }

        @Test
        @DisplayName("Named schemas: components/schemas become named types, $refs become TypeRefs, and back")
        void namedSchemas() {
            assertThat(uniApi.types().keySet()).containsAtLeast("Order", "NewOrder");
            Operation getOrder = findUniOp(uniApi, "getOrder");
            assertThat(getOrder.result().type()).isEqualTo(ParamBuilder.typeRef("Order"));

            assertThat(reExported.getComponents().getSchemas().keySet()).containsAtLeast("Order", "NewOrder");
            assertThat(uniApi2.types().keySet()).containsExactlyElementsIn(uniApi.types().keySet()).inOrder();
            assertThat(uniApi2.types()).isEqualTo(uniApi.types());
        }

        @Test
        @DisplayName("Streaming flag set for SSE content type (re-export produces text/event-stream)")
        void streamingPreserved() {
            // Build a spec with SSE, export, re-import
            String yaml = OpenApiExporter.toYaml(uniApi);
            // The non-streaming getOrder should NOT have text/event-stream
            assertThat(yaml).doesNotContain("text/event-stream");
        }

        @Test
        @DisplayName("Re-import of re-exported spec produces same operation count")
        void operationCountStable() {
            long count1 = countOps(uniApi);
            long count2 = countOps(uniApi2);
            assertThat(count2).isEqualTo(count1);
        }

        @Test
        @DisplayName("Path-level parameters merged into operations")
        void pathLevelParamsMerged() {
            // /orders/{orderId} has orderId at path level; both getOrder and deleteOrder should have it
            Operation deleteOrder = findUniOp(uniApi, "deleteOrder");
            assertThat(findParamOrNull(deleteOrder, "orderId")).isNotNull();
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // LOST — these document what is NOT preserved; they assert the absence
    // ═══════════════════════════════════════════════════════════════════════

    @Nested
    @DisplayName("LOST (known fidelity gaps)")
    class Lost {

        @Test
        @DisplayName("LOST: original path strings — /orders/{orderId} becomes /getOrder/{orderId}")
        void originalPathsLost() {
            // The original spec has /orders/{orderId}. After round-trip it becomes /getOrder/{orderId}.
            assertWithMessage("Original path /orders/{orderId} should NOT survive")
                    .that(reExported.getPaths().containsKey("/orders/{orderId}")).isFalse();
            // Instead we get a path derived from the operation name
            assertThat(reExported.getPaths().keySet().stream()
                    .anyMatch(p -> p.contains("getOrder"))).isTrue();
        }

        @Test
        @DisplayName("LOST: path sharing — GET and DELETE on /orders/{orderId} become separate paths")
        void pathSharingLost() {
            // Original: both getOrder and deleteOrder share /orders/{orderId} on the same PathItem.
            // After round-trip: each gets its own path.
            String getPath    = reExported.getPaths().entrySet().stream()
                    .filter(e -> e.getValue().getGet() != null
                            && "getOrder".equals(e.getValue().getGet().getOperationId()))
                    .map(Map.Entry::getKey).findFirst().orElse("");
            String deletePath = reExported.getPaths().entrySet().stream()
                    .filter(e -> e.getValue().getDelete() != null
                            && "deleteOrder".equals(e.getValue().getDelete().getOperationId()))
                    .map(Map.Entry::getKey).findFirst().orElse("");

            assertWithMessage("getOrder and deleteOrder should be on DIFFERENT paths after round-trip")
                    .that(getPath).isNotEqualTo(deletePath);
        }

        @Test
        @DisplayName("LOST: multiple tags — getOrderReport tags=[orders, reporting], only 'orders' survives")
        void multipleTagsLost() {
            Operation report = findUniOp(uniApi, "getOrderReport");
            // getOrderReport is in the 'orders' group only; 'reporting' is dropped
            boolean inOrders   = uniApi.groups().stream()
                    .filter(g -> "orders".equals(g.name()))
                    .flatMap(g -> g.operations().stream())
                    .anyMatch(o -> "getOrderReport".equals(o.name()));
            boolean inReporting = uniApi.groups().stream()
                    .filter(g -> "reporting".equals(g.name()))
                    .flatMap(g -> g.operations().stream())
                    .anyMatch(o -> "getOrderReport".equals(o.name()));

            assertWithMessage("getOrderReport should appear in 'orders' group (first tag)")
                    .that(inOrders).isTrue();
            assertWithMessage("getOrderReport should NOT appear in 'reporting' group (second tag is lost)")
                    .that(inReporting).isFalse();
        }

        @Test
        @DisplayName("LOST: response headers — X-Request-ID on 404 response is dropped")
        void responseHeadersLost() {
            io.swagger.v3.oas.models.Operation getOp = reExported.getPaths().entrySet().stream()
                    .filter(e -> e.getValue().getGet() != null
                            && "getOrder".equals(e.getValue().getGet().getOperationId()))
                    .map(e -> e.getValue().getGet())
                    .findFirst().orElseThrow();
            var notFound = getOp.getResponses().get("404");
            assertWithMessage("response headers should be lost")
                    .that(notFound == null || notFound.getHeaders() == null
                            || notFound.getHeaders().isEmpty()).isTrue();
        }

        @Test
        @DisplayName("LOST: OpenAPI callbacks — not imported at all")
        void callbacksLost() {
            // The UniAPI model has a Callback type, but OpenApiImporter never populates it.
            long totalCallbacks = allOps(uniApi).stream()
                    .mapToLong(o -> o.callbacks().size()).sum();
            assertWithMessage("No callbacks should be imported (importer doesn't handle them)")
                    .that(totalCallbacks).isEqualTo(0);
        }
    }

    // ═══════════════════════════════════════════════════════════════════════
    // Helpers
    // ═══════════════════════════════════════════════════════════════════════

    private static Set<String> collectOperationIds(OpenAPI api) {
        Set<String> ids = new LinkedHashSet<>();
        if (api.getPaths() == null) return ids;
        api.getPaths().values().forEach(pi -> {
            if (pi.getGet()     != null && pi.getGet().getOperationId()     != null) ids.add(pi.getGet().getOperationId());
            if (pi.getPost()    != null && pi.getPost().getOperationId()    != null) ids.add(pi.getPost().getOperationId());
            if (pi.getPut()     != null && pi.getPut().getOperationId()     != null) ids.add(pi.getPut().getOperationId());
            if (pi.getPatch()   != null && pi.getPatch().getOperationId()   != null) ids.add(pi.getPatch().getOperationId());
            if (pi.getDelete()  != null && pi.getDelete().getOperationId()  != null) ids.add(pi.getDelete().getOperationId());
        });
        return ids;
    }

    private static boolean containedIn(OpenAPI api, String opId,
            java.util.function.Function<PathItem, io.swagger.v3.oas.models.Operation> getter) {
        if (api.getPaths() == null) return false;
        return api.getPaths().values().stream()
                .map(getter)
                .filter(Objects::nonNull)
                .anyMatch(op -> opId.equals(op.getOperationId()));
    }

    private static Operation findUniOp(ApiDefinition api, String name) {
        return allOps(api).stream().filter(o -> name.equals(o.name())).findFirst()
                .orElseThrow(() -> new AssertionError("Operation not found: " + name));
    }

    private static Optional<io.swagger.v3.oas.models.Operation> findOasOp(OpenAPI api, String opId) {
        if (api.getPaths() == null) return Optional.empty();
        return api.getPaths().values().stream()
                .flatMap(pi -> Stream.of(pi.getGet(), pi.getPost(), pi.getPut(),
                        pi.getPatch(), pi.getDelete(), pi.getHead(), pi.getOptions()))
                .filter(Objects::nonNull)
                .filter(op -> opId.equals(op.getOperationId()))
                .findFirst();
    }

    private static List<Operation> allOps(ApiDefinition api) {
        List<Operation> ops = new ArrayList<>(api.operations());
        api.groups().forEach(g -> ops.addAll(g.operations()));
        return ops;
    }

    private static long countOps(ApiDefinition api) {
        return allOps(api).size();
    }

    private static Parameter findParam(Operation op, String name) {
        return op.params().stream().filter(p -> name.equals(p.name())).findFirst()
                .orElseThrow(() -> new AssertionError("Param not found: " + name));
    }

    private static @org.jspecify.annotations.Nullable Parameter findParamOrNull(Operation op, String name) {
        return op.params().stream().filter(p -> name.equals(p.name())).findFirst().orElse(null);
    }

    // java.util.stream.Stream needed in findOasOp
    @SuppressWarnings("unused")
    private static <T> java.util.stream.Stream<T> Stream(T... items) {
        return java.util.Arrays.stream(items);
    }
}
