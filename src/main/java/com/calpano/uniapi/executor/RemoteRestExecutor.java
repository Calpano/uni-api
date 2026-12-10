package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.ResultFormat;
import org.jspecify.annotations.Nullable;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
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

/**
 * An {@link IExecutor} whose operations are defined by an OpenAPI 3.x spec and whose
 * {@link #execute} method forwards each call as a real HTTP request to the remote server.
 *
 * <h3>Mapping rules</h3>
 * <ul>
 *   <li>{@code operationId} → {@link Operation#name()}</li>
 *   <li>Parameter {@code in: path}   → substituted into URL</li>
 *   <li>Parameter {@code in: query}  → appended as query string</li>
 *   <li>Parameter {@code in: header} → set as HTTP header</li>
 *   <li>{@code requestBody} schema properties → body params serialised as JSON object</li>
 *   <li>HTTP 2xx → {@link ExecutionOutcome.Success} with the raw response body string</li>
 *   <li>HTTP 4xx/5xx → {@link ExecutionOutcome.Failure} with code {@code HTTP_nnn}</li>
 * </ul>
 *
 * <p>Accepts both JSON ({@code {...}}) and YAML OpenAPI specs.
 */
public class RemoteRestExecutor implements IExecutor {

    // ── internal routing model ────────────────────────────────────────────────

    private record ResolvedParam(String name, String location /* path|query|header|body */) {}

    private record ResolvedOp(
            String operationId,
            String method,          // GET, POST, PUT, PATCH, DELETE …
            String pathTemplate,    // e.g. /users/{id}
            List<ResolvedParam> params) {}

    // ── fields ────────────────────────────────────────────────────────────────

    private final ApiDefinition definition;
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

            // Build routing table directly from raw JSON — independent of the model
            Map<String, ResolvedOp> resolved = new LinkedHashMap<>();
            root.path("paths").fields().forEachRemaining(pathEntry -> {
                String pathTemplate = pathEntry.getKey();
                pathEntry.getValue().fields().forEachRemaining(methodEntry -> {
                    String key = methodEntry.getKey();
                    if (Set.of("summary", "description", "parameters", "servers").contains(key)
                            || key.startsWith("x-")) return;

                    JsonNode opNode = methodEntry.getValue();
                    String opId = opNode.path("operationId").asText("").trim();
                    if (opId.isEmpty()) return;

                    List<ResolvedParam> rParams = new ArrayList<>();
                    opNode.path("parameters").forEach(pNode ->
                            rParams.add(new ResolvedParam(
                                    pNode.path("name").asText(),
                                    pNode.path("in").asText())));

                    JsonNode bodyProps = opNode.path("requestBody")
                            .path("content").path("application/json")
                            .path("schema").path("properties");
                    if (!bodyProps.isMissingNode()) {
                        bodyProps.fields().forEachRemaining(prop ->
                                rParams.add(new ResolvedParam(prop.getKey(), "body")));
                    }

                    resolved.put(opId, new ResolvedOp(
                            opId, key.toUpperCase(), pathTemplate, List.copyOf(rParams)));
                });
            });

            this.resolvedOps = Map.copyOf(resolved);
            this.definition = OpenApiImporter.fromString(openApiSpec);

        } catch (Exception e) {
            throw new RuntimeException("Failed to parse OpenAPI spec: " + e.getMessage(), e);
        }
    }

    // ── IExecutor ─────────────────────────────────────────────────────────────

    @Override
    public ApiDefinition definition() { return definition; }

    /** Returns the response body as a string, as the server sent it, asking for JSON. */
    @Override
    public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
        return send(op, args, null);
    }

    /**
     * For a format uni-api renders, asks the server for JSON and returns the parsed value, so that
     * the adapter can render it as CSV, a table, …. For one the server produces, asks for that media
     * type and returns the body as it came, as {@link Rendered}.
     */
    @Override
    public ExecutionOutcome execute(Operation op, Map<String, Object> args, ResultFormat format) {
        return send(op, args, format);
    }

    private ExecutionOutcome send(Operation op, Map<String, Object> args, @Nullable ResultFormat format) {
        ResolvedOp r = resolvedOps.get(op.name());
        if (r == null) {
            return fail("UNKNOWN_OPERATION", "No HTTP mapping for operation: " + op.name(), null);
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
                    .header("Accept", format == null || format.producer() == ResultFormat.Producer.RENDERER
                            ? "application/json" : format.mediaType());

            for (ResolvedParam rp : r.params()) {
                if ("header".equals(rp.location()) && args.containsKey(rp.name())) {
                    req.header(rp.name(), args.get(rp.name()).toString());
                }
            }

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
            HttpResponse<byte[]> resp = httpClient.send(
                    req.build(), HttpResponse.BodyHandlers.ofByteArray());
            String text = new String(resp.body(), StandardCharsets.UTF_8);

            if (resp.statusCode() < 200 || resp.statusCode() >= 300)
                return fail("HTTP_" + resp.statusCode(), text, resp.statusCode());
            if (format == null) return new ExecutionOutcome.Success(text);
            if (format.producer() == ResultFormat.Producer.RENDERER)
                return new ExecutionOutcome.Success(text.isBlank() ? null : jsonMapper.readValue(text, Object.class));
            String mediaType = resp.headers().firstValue("Content-Type").map(Formats::normalize)
                    .orElse(format.mediaType());
            return new ExecutionOutcome.Success(Formats.isText(mediaType)
                    ? new Rendered(mediaType, text) : new Rendered(mediaType, resp.body()));

        } catch (Exception e) {
            return fail("HTTP_ERROR", e.getMessage(), null);
        }
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static ExecutionOutcome fail(String code, String message, Integer httpStatus) {
        var b = ModelBuilder.error(code, message != null ? message : "").exitCode(1);
        if (httpStatus != null) b.httpStatus(httpStatus);
        return new ExecutionOutcome.Failure(b.build());
    }
}
