package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.UniApiDefinition;
import com.calpano.uniapi.model.param.ArgumentType;
import com.calpano.uniapi.model.param.ParameterSource;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static com.calpano.uniapi.model.ModelBuilder.*;

/**
 * An {@link IExecutor} whose operations are defined by an OpenAPI 3.x spec and whose
 * {@link #execute} method forwards each call as a real HTTP request to the remote server.
 *
 * <h3>Mapping rules</h3>
 * <ul>
 *   <li>{@code operationId} → {@link Operation#name()}</li>
 *   <li>Parameter {@code in: path}   → {@code Single} (COMMAND source), substituted into URL</li>
 *   <li>Parameter {@code in: query}  → {@code Single} (COMMAND source), appended as query string</li>
 *   <li>Parameter {@code in: header} → {@code Single} (AUTH source), set as HTTP header</li>
 *   <li>{@code requestBody} schema properties → individual {@code Single} body params,
 *       serialised together as a JSON object body</li>
 *   <li>HTTP 2xx → {@link ExecutionOutcome.Success} with the raw response body string</li>
 *   <li>HTTP 4xx/5xx → {@link ExecutionOutcome.Failure} with code {@code HTTP_nnn}</li>
 * </ul>
 *
 * <p>Accepts both JSON ({@code {...}}) and YAML OpenAPI specs.
 */
public class RemoteRestExecutor implements IExecutor {

    // ── internal model ────────────────────────────────────────────────────────

    private record ResolvedParam(String name, String location /* path|query|header|body */) {}

    private record ResolvedOp(
            String operationId,
            String method,          // GET, POST, PUT, PATCH, DELETE …
            String pathTemplate,    // e.g. /users/{id}
            List<ResolvedParam> params) {}

    // ── fields ────────────────────────────────────────────────────────────────

    private final UniApiDefinition definition;
    private final Map<String, ResolvedOp> resolvedOps;
    private final String baseUrl;
    private final HttpClient httpClient;
    private final ObjectMapper jsonMapper = new ObjectMapper();

    // ── constructors ──────────────────────────────────────────────────────────

    /** Parse {@code openApiSpec} (YAML or JSON); base URL taken from {@code servers[0].url}. */
    public RemoteRestExecutor(String openApiSpec) {
        this(openApiSpec, null, HttpClient.newHttpClient());
    }

    /** Like {@link #RemoteRestExecutor(String)} but override the base URL from the spec. */
    public RemoteRestExecutor(String openApiSpec, String baseUrlOverride) {
        this(openApiSpec, baseUrlOverride, HttpClient.newHttpClient());
    }

    /** Full constructor; useful for testing (inject a custom {@link HttpClient}). */
    public RemoteRestExecutor(String openApiSpec, String baseUrlOverride, HttpClient httpClient) {
        this.httpClient = httpClient;
        try {
            ObjectMapper parser = openApiSpec.trim().startsWith("{")
                    ? new ObjectMapper()
                    : new ObjectMapper(new YAMLFactory());
            JsonNode root = parser.readTree(openApiSpec);

            String specUrl = root.path("servers").path(0).path("url").asText("");
            this.baseUrl = (baseUrlOverride != null && !baseUrlOverride.isBlank())
                    ? baseUrlOverride : specUrl;

            String title   = root.path("info").path("title").asText("remote-api");
            String version = root.path("info").path("version").asText("0.0");

            List<Operation>          ops      = new ArrayList<>();
            Map<String, ResolvedOp>  resolved = new LinkedHashMap<>();

            root.path("paths").fields().forEachRemaining(pathEntry -> {
                String pathTemplate = pathEntry.getKey();
                pathEntry.getValue().fields().forEachRemaining(methodEntry -> {
                    String key = methodEntry.getKey();
                    // Skip OpenAPI path-level fields that aren't HTTP methods.
                    if (Set.of("summary", "description", "parameters", "servers").contains(key)
                            || key.startsWith("x-")) return;

                    JsonNode opNode = methodEntry.getValue();
                    String opId = opNode.path("operationId").asText("").trim();
                    if (opId.isEmpty()) return;

                    var opBuilder        = operation(opId);
                    List<ResolvedParam> rParams = new ArrayList<>();

                    String summary = opNode.path("summary").asText("").trim();
                    if (!summary.isEmpty()) opBuilder.description(summary);

                    // ── parameters (path, query, header, cookie) ──────────────
                    opNode.path("parameters").forEach(pNode -> {
                        String pName = pNode.path("name").asText();
                        String pIn   = pNode.path("in").asText();   // path/query/header/cookie
                        String pType = pNode.path("schema").path("type").asText("string");
                        boolean required = pNode.path("required").asBoolean(false);

                        rParams.add(new ResolvedParam(pName, pIn));
                        ParameterSource source = ("header".equals(pIn) || "cookie".equals(pIn))
                                ? ParameterSource.AUTH : ParameterSource.COMMAND;
                        opBuilder.param(single(pName, toArgumentType(pType))
                                .source(source)
                                .build());
                    });

                    // ── requestBody → expand schema properties as body params ──
                    JsonNode bodyProps = opNode.path("requestBody")
                            .path("content").path("application/json")
                            .path("schema").path("properties");
                    if (!bodyProps.isMissingNode()) {
                        bodyProps.fields().forEachRemaining(prop -> {
                            String pName = prop.getKey();
                            String pType = prop.getValue().path("type").asText("string");
                            rParams.add(new ResolvedParam(pName, "body"));
                            opBuilder.param(single(pName, toArgumentType(pType)).build());
                        });
                    }

                    opBuilder.result(result(stringType().build())
                            .contentType("application/json").build());
                    opBuilder.error(error("HTTP_ERROR", "Remote HTTP call failed")
                            .exitCode(1).mcpIsError(true).build());

                    ops.add(opBuilder.build());
                    resolved.put(opId, new ResolvedOp(
                            opId, key.toUpperCase(), pathTemplate, List.copyOf(rParams)));
                });
            });

            this.resolvedOps = Map.copyOf(resolved);

            var apiBuilder = api(title, version);
            ops.forEach(apiBuilder::operation);
            this.definition = apiBuilder.build();

        } catch (Exception e) {
            throw new RuntimeException("Failed to parse OpenAPI spec: " + e.getMessage(), e);
        }
    }

    // ── IExecutor ─────────────────────────────────────────────────────────────

    @Override
    public UniApiDefinition definition() { return definition; }

    @Override
    public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
        ResolvedOp r = resolvedOps.get(op.name());
        if (r == null) {
            return fail("UNKNOWN_OPERATION",
                    "No HTTP mapping for operation: " + op.name(), null);
        }
        try {
            String url = baseUrl + r.pathTemplate();

            // ── path substitution ─────────────────────────────────────────────
            for (ResolvedParam rp : r.params()) {
                if ("path".equals(rp.location())) {
                    Object val = args.get(rp.name());
                    url = url.replace("{" + rp.name() + "}",
                            encode(val != null ? val.toString() : ""));
                }
            }

            // ── query string ──────────────────────────────────────────────────
            List<String> qParts = new ArrayList<>();
            for (ResolvedParam rp : r.params()) {
                if ("query".equals(rp.location()) && args.containsKey(rp.name())) {
                    qParts.add(encode(rp.name()) + "=" + encode(args.get(rp.name()).toString()));
                }
            }
            if (!qParts.isEmpty()) url += "?" + String.join("&", qParts);

            // ── build request ─────────────────────────────────────────────────
            HttpRequest.Builder req = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .header("Accept", "application/json");

            // header params
            for (ResolvedParam rp : r.params()) {
                if ("header".equals(rp.location()) && args.containsKey(rp.name())) {
                    req.header(rp.name(), args.get(rp.name()).toString());
                }
            }

            // body
            String method = r.method();
            if (List.of("POST", "PUT", "PATCH").contains(method)) {
                Map<String, Object> bodyMap = new LinkedHashMap<>();
                for (ResolvedParam rp : r.params()) {
                    if ("body".equals(rp.location()) && args.containsKey(rp.name())) {
                        bodyMap.put(rp.name(), args.get(rp.name()));
                    }
                }
                req.header("Content-Type", "application/json")
                   .method(method, HttpRequest.BodyPublishers.ofString(
                           jsonMapper.writeValueAsString(bodyMap)));
            } else {
                req.method(method, HttpRequest.BodyPublishers.noBody());
            }

            // ── execute & map response ────────────────────────────────────────
            HttpResponse<String> resp = httpClient.send(req.build(),
                    HttpResponse.BodyHandlers.ofString());

            if (resp.statusCode() >= 200 && resp.statusCode() < 300) {
                return new ExecutionOutcome.Success(resp.body());
            }
            return fail("HTTP_" + resp.statusCode(), resp.body(), resp.statusCode());

        } catch (Exception e) {
            return fail("HTTP_ERROR", e.getMessage(), null);
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static ArgumentType toArgumentType(String type) {
        return switch (type) {
            case "integer" -> ModelBuilder.integerType();
            case "number"  -> ModelBuilder.numberType().build();
            case "boolean" -> ModelBuilder.booleanType();
            default        -> ModelBuilder.stringType().build();
        };
    }

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static ExecutionOutcome fail(String code, String message, Integer httpStatus) {
        var b = ModelBuilder.error(code, message != null ? message : "")
                .exitCode(1).mcpIsError(true);
        if (httpStatus != null) b.httpStatus(httpStatus);
        return new ExecutionOutcome.Failure(b.build());
    }
}
