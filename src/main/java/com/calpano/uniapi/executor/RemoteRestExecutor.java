package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.HttpPaths;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BinaryType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.core.ResultFormat;
import org.jspecify.annotations.Nullable;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.fasterxml.jackson.databind.ObjectMapper;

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
import java.util.Collection;

/**
 * An {@link IExecutor} that forwards each call as an HTTP request to a remote server, as the
 * {@link ApiDefinition} describes it.
 *
 * <h2>Mapping rules</h2>
 * <ul>
 *   <li>Method and path: {@link HttpPaths#methodOf} and {@link Operation#path()}, relative to the base URL</li>
 *   <li>An operation without a path: {@code POST /api/operations/{name}} with every argument in a JSON
 *       object, as {@code UniApiRestServer} serves it</li>
 *   <li>Each argument where its binding says ({@link HttpPaths#bindingOf}): substituted into the path,
 *       a query parameter (a list repeats it), a header, a cookie, or the request body</li>
 *   <li>The body argument is the whole body: JSON, or the bytes of a binary parameter. A string for an
 *       object or array type is taken as JSON text, as the CLI and MCP pass it</li>
 *   <li>HTTP 2xx → {@link ExecutionOutcome.Success}; 4xx/5xx → {@link ExecutionOutcome.Failure} with code {@code HTTP_nnn}</li>
 * </ul>
 */
public class RemoteRestExecutor implements IExecutor {

    private final ApiDefinition definition;
    private final String baseUrl;
    private final HttpClient httpClient;
    private final ObjectMapper jsonMapper = new ObjectMapper();

    // ── constructors ──────────────────────────────────────────────────────────

    /** Imports {@code openApiSpec} (YAML or JSON); base URL from its first server. */
    public RemoteRestExecutor(String openApiSpec) {
        this(openApiSpec, null, HttpClient.newHttpClient());
    }

    /** Like {@link #RemoteRestExecutor(String)} but override the base URL from the spec. */
    public RemoteRestExecutor(String openApiSpec, @Nullable String baseUrlOverride) {
        this(openApiSpec, baseUrlOverride, HttpClient.newHttpClient());
    }

    /** Full constructor; useful for testing (inject a custom {@link HttpClient}). */
    public RemoteRestExecutor(String openApiSpec, @Nullable String baseUrlOverride, HttpClient httpClient) {
        this(importSpec(openApiSpec), baseUrlOverride, httpClient);
    }

    /** Calls the API that {@code definition} describes at {@code baseUrl}, else at its first server. */
    public RemoteRestExecutor(ApiDefinition definition, @Nullable String baseUrl) {
        this(definition, baseUrl, HttpClient.newHttpClient());
    }

    public RemoteRestExecutor(ApiDefinition definition, @Nullable String baseUrl, HttpClient httpClient) {
        this.definition = definition;
        this.httpClient = httpClient;
        String url = baseUrl != null && !baseUrl.isBlank() ? baseUrl
                : definition.servers().isEmpty() ? "" : definition.servers().get(0).url();
        this.baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static ApiDefinition importSpec(String openApiSpec) {
        try {
            return OpenApiImporter.fromString(openApiSpec);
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
        try {
            HttpRequest.Builder req = op.path() != null ? pathRequest(op, args) : rpcRequest(op, args);
            req.header("Accept", accept(op, format));

            // ── execute & map response ────────────────────────────────────────
            HttpResponse<byte[]> resp = httpClient.send(
                    req.build(), HttpResponse.BodyHandlers.ofByteArray());
            String text = new String(resp.body(), StandardCharsets.UTF_8);

            if (resp.statusCode() < 200 || resp.statusCode() >= 300)
                return fail("HTTP_" + resp.statusCode(), text, resp.statusCode());
            if (format == null) return new ExecutionOutcome.Success(text);
            String mediaType = resp.headers().firstValue("Content-Type").map(Formats::normalize)
                    .orElse(format.mediaType());
            if (format.producer() == ResultFormat.Producer.RENDERER) {
                // The value, for the adapter to render; a server without JSON sends text, which is the value then
                if (text.isBlank()) return new ExecutionOutcome.Success(null);
                return new ExecutionOutcome.Success(Formats.renderingOf(mediaType) == Formats.Rendering.JSON
                        ? jsonMapper.readValue(text, Object.class) : text);
            }
            return new ExecutionOutcome.Success(Formats.isText(mediaType)
                    ? new Rendered(mediaType, text) : new Rendered(mediaType, resp.body()));

        } catch (Exception e) {
            return fail("HTTP_ERROR", e.getMessage(), null);
        }
    }

    /** The request for an operation with a path: each argument where its binding says. */
    private HttpRequest.Builder pathRequest(Operation op, Map<String, Object> args) throws Exception {
        String path = op.path();
        List<String> query = new ArrayList<>();
        List<String> cookies = new ArrayList<>();
        Map<String, String> headers = new LinkedHashMap<>();
        Parameter bodyParam = null;
        for (Parameter p : op.params()) {
            Object value = args.get(p.name());
            ParameterBinding binding = HttpPaths.bindingOf(p);
            if (binding == ParameterBinding.BODY) { bodyParam = p; continue; }
            if (value == null) continue;
            switch (binding) {
                case PATH -> path = path.replace("{" + p.name() + "}", encode(text(value)));
                case QUERY -> {
                    for (Object v : value instanceof Collection<?> c ? c : List.of(value))
                        query.add(encode(p.name()) + "=" + encode(text(v)));
                }
                case HEADER -> headers.put(p.name(), text(value));
                case COOKIE_ENV_VAR -> cookies.add(p.name() + "=" + encode(text(value)));
                default -> { }
            }
        }
        String url = baseUrl + path + (query.isEmpty() ? "" : "?" + String.join("&", query));
        HttpRequest.Builder req = HttpRequest.newBuilder().uri(URI.create(url));
        headers.forEach(req::header);
        if (!cookies.isEmpty()) req.header("Cookie", String.join("; ", cookies));

        String method = HttpPaths.methodOf(op).name();
        Object body = bodyParam != null ? args.get(bodyParam.name()) : null;
        if (body == null) return req.method(method, HttpRequest.BodyPublishers.noBody());
        ParameterType type = bodyParam instanceof SingleParam sp ? definition.resolve(sp.type()) : null;
        if (type instanceof BinaryType) {
            byte[] bytes = body instanceof byte[] b ? b : text(body).getBytes(StandardCharsets.UTF_8);
            return req.header("Content-Type", "application/octet-stream")
                    .method(method, HttpRequest.BodyPublishers.ofByteArray(bytes));
        }
        String json = body instanceof String str && (type instanceof ObjectType || type instanceof ArrayType)
                ? str : jsonMapper.writeValueAsString(body);
        return req.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(json));
    }

    /** The request for an operation without a path: uni-api's own {@code POST /api/operations/{name}}. */
    private HttpRequest.Builder rpcRequest(Operation op, Map<String, Object> args) throws Exception {
        return HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/operations/" + encode(op.name())))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(args)));
    }

    /**
     * Without a format, the operation's default; for one uni-api renders, JSON to render from, else
     * whatever the server has; for one the server produces, exactly that.
     */
    private static String accept(Operation op, @Nullable ResultFormat format) {
        if (format == null)
            return op.result() != null ? op.result().defaultFormat().mediaType() + ", */*;q=0.1" : "*/*";
        if (format.producer() == ResultFormat.Producer.RENDERER) return "application/json, */*;q=0.1";
        return format.mediaType();
    }

    private static String text(Object value) {
        return value.toString();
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
