package com.calpano.uniapi.io;

import com.calpano.uniapi.model.AuthBuilder;
import com.calpano.uniapi.model.ModelBuilder2;
import com.calpano.uniapi.model.ParamBuilder;
import com.calpano.uniapi.model.auth.*;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.*;
import io.swagger.parser.OpenAPIParser;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.*;

/**
 * Imports an OpenAPI 3.x specification into the {@link ApiDefinition} model.
 * <p>
 * Mapping summary:
 * <ul>
 *   <li>{@code info.title / version / description} → {@link ApiDefinition}</li>
 *   <li>Each {@code path + method} → {@link Operation}; grouped by first tag → {@link OperationGroup}</li>
 *   <li>Path/query/header/cookie parameters → {@link SingleParam} with matching {@link ParameterBinding}</li>
 *   <li>Request body → {@code body} {@link SingleParam} with {@link ParameterBinding#BODY}</li>
 *   <li>2xx response → {@link OperationResult}; 4xx/5xx → {@link OperationError} with {@link ErrorCategory}</li>
 *   <li>Security schemes → {@link AuthScheme} subtypes; added as API-level defaults</li>
 *   <li>JSON Schema types → {@link ParameterType} hierarchy</li>
 * </ul>
 */
public class OpenApiImporter {

    // ── Entry points ──────────────────────────────────────────────────────────

    /** Parses an OpenAPI file from disk (YAML or JSON), resolving all {@code $ref}s. */
    public static ApiDefinition fromFile(Path path) {
        ParseOptions opts = resolveOptions();
        SwaggerParseResult result = new OpenAPIParser().readLocation(path.toUri().toString(), null, opts);
        return convert(requireParsed(result));
    }

    /** Parses an OpenAPI document from a URL string, resolving all {@code $ref}s. */
    public static ApiDefinition fromUrl(String url) {
        ParseOptions opts = resolveOptions();
        SwaggerParseResult result = new OpenAPIParser().readLocation(url, null, opts);
        return convert(requireParsed(result));
    }

    /** Parses an OpenAPI document from a raw YAML/JSON string, resolving all {@code $ref}s. */
    public static ApiDefinition fromString(String content) {
        ParseOptions opts = resolveOptions();
        SwaggerParseResult result = new OpenAPIParser().readContents(content, null, opts);
        return convert(requireParsed(result));
    }

    // ── Core conversion ───────────────────────────────────────────────────────

    private static ApiDefinition convert(OpenAPI openAPI) {
        String name    = openAPI.getInfo() != null ? nvl(openAPI.getInfo().getTitle(),   "unnamed") : "unnamed";
        String version = openAPI.getInfo() != null ? nvl(openAPI.getInfo().getVersion(), "1.0")     : "1.0";

        ModelBuilder2.ApiDefinitionBuilder api = ModelBuilder2.api(name, version);
        if (openAPI.getInfo() != null && openAPI.getInfo().getDescription() != null)
            api.description(openAPI.getInfo().getDescription());

        // Security schemes → API-level auth defaults
        Map<String, AuthScheme> authById = new LinkedHashMap<>();
        if (openAPI.getComponents() != null && openAPI.getComponents().getSecuritySchemes() != null) {
            openAPI.getComponents().getSecuritySchemes().forEach((id, scheme) -> {
                AuthScheme auth = convertSecurityScheme(scheme);
                if (auth != null) { authById.put(id, auth); api.auth(auth); }
            });
        }

        // Operations grouped by first tag
        Map<String, ModelBuilder2.OperationGroupBuilder> groups = new LinkedHashMap<>();
        List<Operation> ungrouped = new ArrayList<>();

        if (openAPI.getPaths() != null) {
            openAPI.getPaths().forEach((path, pathItem) ->
                pathItem.readOperationsMap().forEach((method, op) -> {
                    Operation converted = convertOperation(path, method.name(), op, pathItem);
                    List<String> tags = op.getTags();
                    if (tags != null && !tags.isEmpty()) {
                        groups.computeIfAbsent(tags.get(0), ModelBuilder2::group).operation(converted);
                    } else {
                        ungrouped.add(converted);
                    }
                })
            );
        }

        groups.values().forEach(g -> api.group(g.build()));
        ungrouped.forEach(api::operation);
        return api.build();
    }

    // ── Operation conversion ──────────────────────────────────────────────────

    private static Operation convertOperation(
            String path, String httpMethodName,
            io.swagger.v3.oas.models.Operation op, PathItem pathItem) {

        String name = op.getOperationId() != null ? op.getOperationId()
                : httpMethodName.toLowerCase(Locale.ROOT) + pathToName(path);

        ModelBuilder2.OperationBuilder builder = ModelBuilder2.operation(name);

        String desc = op.getDescription() != null ? op.getDescription() : op.getSummary();
        if (desc != null) builder.description(desc);
        builder.httpMethod(toHttpMethod(httpMethodName));

        // Parameters: merge path-level + operation-level (operation wins on name clash)
        Map<String, io.swagger.v3.oas.models.parameters.Parameter> paramMap = new LinkedHashMap<>();
        if (pathItem.getParameters() != null)
            pathItem.getParameters().forEach(p -> { if (p.getName() != null) paramMap.put(p.getName(), p); });
        if (op.getParameters() != null)
            op.getParameters().forEach(p -> { if (p.getName() != null) paramMap.put(p.getName(), p); });
        paramMap.values().stream().map(OpenApiImporter::convertParameter)
                .filter(Objects::nonNull).forEach(builder::param);

        // Request body
        if (op.getRequestBody() != null) {
            Parameter bodyParam = convertRequestBody(op.getRequestBody());
            if (bodyParam != null) builder.param(bodyParam);
        }

        // Responses
        if (op.getResponses() != null) {
            op.getResponses().forEach((statusCode, response) -> {
                if ("default".equals(statusCode)) return;
                try {
                    int code = Integer.parseInt(statusCode);
                    if (code >= 200 && code < 300) {
                        OperationResult result = convertSuccessResponse(response);
                        if (result != null) builder.result(result);
                    } else {
                        builder.error(convertErrorResponse(code, response));
                    }
                } catch (NumberFormatException ignored) {}
            });
        }

        return builder.build();
    }

    // ── Parameter conversion ──────────────────────────────────────────────────

    private static @Nullable Parameter convertParameter(io.swagger.v3.oas.models.parameters.Parameter p) {
        if (p.getName() == null) return null;

        ParameterType type = p.getSchema() != null ? schemaToType(p.getSchema())
                : ParamBuilder.stringType().build();
        ParameterBinding binding = switch (nvl(p.getIn(), "query")) {
            case "path"   -> ParameterBinding.PATH;
            case "header" -> ParameterBinding.HEADER;
            case "cookie" -> ParameterBinding.COOKIE_ENV_VAR;
            default       -> ParameterBinding.QUERY;
        };

        ParamBuilder.SingleParamBuilder b = ParamBuilder.single(p.getName(), type)
                .binding(binding)
                .required(Boolean.TRUE.equals(p.getRequired()));
        if (p.getDescription() != null) b.description(p.getDescription());
        return b.build();
    }

    private static @Nullable Parameter convertRequestBody(RequestBody rb) {
        if (rb.getContent() == null || rb.getContent().isEmpty()) return null;

        Map.Entry<String, MediaType> first = rb.getContent().entrySet().iterator().next();
        Schema<?> schema = first.getValue().getSchema();
        ParameterType type = schema != null ? schemaToType(schema) : ParamBuilder.objectType().build();

        ParamBuilder.SingleParamBuilder b = ParamBuilder.single("body", type)
                .binding(ParameterBinding.BODY)
                .required(Boolean.TRUE.equals(rb.getRequired()));
        if (rb.getDescription() != null) b.description(rb.getDescription());
        return b.build();
    }

    // ── Response conversion ───────────────────────────────────────────────────

    private static @Nullable OperationResult convertSuccessResponse(ApiResponse response) {
        if (response.getContent() == null || response.getContent().isEmpty()) return null;

        Map.Entry<String, MediaType> first = response.getContent().entrySet().iterator().next();
        String contentType = first.getKey();
        Schema<?> schema = first.getValue().getSchema();
        ParameterType type = schema != null ? schemaToType(schema) : ParamBuilder.stringType().build();

        boolean streaming = "text/event-stream".equals(contentType)
                || "application/x-ndjson".equals(contentType)
                || "application/octet-stream".equals(contentType);

        ModelBuilder2.OperationResultBuilder b = ModelBuilder2.result(type)
                .contentType(contentType)
                .streaming(streaming);

        // Remaining content types → acceptable types for content negotiation
        response.getContent().keySet().stream().skip(1).forEach(b::acceptableContentType);
        return b.build();
    }

    private static OperationError convertErrorResponse(int code, ApiResponse response) {
        String message = nvl(response.getDescription(), "HTTP " + code);
        ModelBuilder2.OperationErrorBuilder b = ModelBuilder2.error("HTTP_" + code, message).httpStatus(code);
        ErrorCategory category = httpStatusToCategory(code);
        if (category != null) b.category(category);
        return b.build();
    }

    // ── Security scheme conversion ────────────────────────────────────────────

    private static @Nullable AuthScheme convertSecurityScheme(SecurityScheme scheme) {
        if (scheme == null || scheme.getType() == null) return null;
        return switch (scheme.getType()) {
            case HTTP -> {
                if ("bearer".equalsIgnoreCase(scheme.getScheme()))
                    yield AuthBuilder.bearerAuth().build();
                yield null; // basic/digest — no clean mapping
            }
            case APIKEY -> {
                String name = nvl(scheme.getName(), "X-API-Key");
                boolean inQuery = scheme.getIn() == SecurityScheme.In.QUERY;
                AuthBuilder.ApiKeyAuthBuilder b = AuthBuilder.apiKey(inQuery ? "X-API-Key" : name);
                if (inQuery) b.queryParamName(name);
                yield b.build();
            }
            case OAUTH2 -> {
                AuthBuilder.OAuthAuthBuilder oauthBuilder = AuthBuilder.oauthAuth();
                if (scheme.getFlows() != null) {
                    var flows = scheme.getFlows();
                    if (flows.getAuthorizationCode() != null) {
                        var f = flows.getAuthorizationCode();
                        AuthBuilder.OAuthFlowBuilder fb = AuthBuilder.oauthFlow(
                                OAuthFlowType.AUTHORIZATION_CODE_PKCE, nvl(f.getTokenUrl(), ""));
                        if (f.getAuthorizationUrl() != null) fb.authorizationUrl(f.getAuthorizationUrl());
                        if (f.getScopes() != null) f.getScopes().forEach(fb::scope);
                        oauthBuilder.flow(fb.build());
                    }
                    if (flows.getClientCredentials() != null) {
                        var f = flows.getClientCredentials();
                        AuthBuilder.OAuthFlowBuilder fb = AuthBuilder.oauthFlow(
                                OAuthFlowType.CLIENT_CREDENTIALS, nvl(f.getTokenUrl(), ""));
                        if (f.getScopes() != null) f.getScopes().forEach(fb::scope);
                        oauthBuilder.flow(fb.build());
                    }
                    if (flows.getImplicit() != null) {
                        var f = flows.getImplicit();
                        AuthBuilder.OAuthFlowBuilder fb = AuthBuilder.oauthFlow(OAuthFlowType.IMPLICIT, "");
                        if (f.getAuthorizationUrl() != null) fb.authorizationUrl(f.getAuthorizationUrl());
                        if (f.getScopes() != null) f.getScopes().forEach(fb::scope);
                        oauthBuilder.flow(fb.build());
                    }
                    if (flows.getPassword() != null) {
                        // Password grant → closest match is CLIENT_CREDENTIALS
                        var f = flows.getPassword();
                        AuthBuilder.OAuthFlowBuilder fb = AuthBuilder.oauthFlow(
                                OAuthFlowType.CLIENT_CREDENTIALS, nvl(f.getTokenUrl(), ""));
                        if (f.getScopes() != null) f.getScopes().forEach(fb::scope);
                        oauthBuilder.flow(fb.build());
                    }
                }
                yield oauthBuilder.build();
            }
            case MUTUALTLS    -> AuthBuilder.mtls().build();
            case OPENIDCONNECT -> AuthBuilder.bearerAuth().build(); // OIDC → bearer token in practice
        };
    }

    // ── Schema → ParameterType ────────────────────────────────────────────────

    @SuppressWarnings({"rawtypes"})
    private static ParameterType schemaToType(Schema<?> schema) {
        if (schema == null) return ParamBuilder.stringType().build();

        String type   = schema.getType();
        String format = schema.getFormat();

        // Binary data
        if ("string".equals(type) && "binary".equals(format))
            return ParamBuilder.blobType().build();

        return switch (nvl(type, "string")) {
            case "integer" -> {
                ParamBuilder.IntegerTypeBuilder b = ParamBuilder.integerType();
                if (schema.getMinimum() != null) b.minValue(schema.getMinimum().longValue());
                if (schema.getMaximum() != null) b.maxValue(schema.getMaximum().longValue());
                yield b.build();
            }
            case "number" -> {
                ParamBuilder.NumberTypeBuilder b = ParamBuilder.numberType();
                if (schema.getMinimum() != null) b.minValue(schema.getMinimum().doubleValue());
                if (schema.getMaximum() != null) b.maxValue(schema.getMaximum().doubleValue());
                yield b.build();
            }
            case "boolean" -> ParamBuilder.booleanType();
            case "array"   -> {
                Schema<?> items = schema.getItems();
                ParameterType itemType = items != null ? schemaToType(items) : ParamBuilder.stringType().build();
                ParamBuilder.ArrayTypeBuilder b = ParamBuilder.arrayType(itemType);
                if (schema.getMinItems() != null) b.minItems(schema.getMinItems());
                if (schema.getMaxItems() != null) b.maxItems(schema.getMaxItems());
                yield b.build();
            }
            case "object"  -> {
                ParamBuilder.ObjectTypeBuilder b = ParamBuilder.objectType();
                if (schema.getProperties() != null)
                    schema.getProperties()
                            .forEach((k, v) -> b.property(k, schemaToType(v)));
                if (schema.getRequired() != null)
                    b.required(schema.getRequired().toArray(new String[0]));
                if (Boolean.TRUE.equals(schema.getAdditionalProperties()))
                    b.additionalProperties(true);
                yield b.build();
            }
            default -> {  // string + unknown types
                ParamBuilder.StringTypeBuilder b = ParamBuilder.stringType();
                if (schema.getMinLength() != null) b.minLength(schema.getMinLength());
                if (schema.getMaxLength() != null) b.maxLength(schema.getMaxLength());
                if (schema.getPattern()   != null) b.pattern(schema.getPattern());
                if (format                != null) b.format(format);
                if (schema.getEnum()      != null)
                    b.enumValues(schema.getEnum().stream().map(Object::toString).toArray(String[]::new));
                yield b.build();
            }
        };
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private static ParseOptions resolveOptions() {
        ParseOptions opts = new ParseOptions();
        opts.setResolve(true);
        opts.setResolveFully(true);
        return opts;
    }

    private static OpenAPI requireParsed(SwaggerParseResult result) {
        if (result.getOpenAPI() == null) {
            String msgs = result.getMessages() != null ? String.join("; ", result.getMessages()) : "unknown error";
            throw new IllegalArgumentException("Failed to parse OpenAPI spec: " + msgs);
        }
        return result.getOpenAPI();
    }

    private static HttpMethod toHttpMethod(String name) {
        return switch (name.toUpperCase(Locale.ROOT)) {
            case "GET"     -> HttpMethod.GET;
            case "PUT"     -> HttpMethod.PUT;
            case "PATCH"   -> HttpMethod.PATCH;
            case "DELETE"  -> HttpMethod.DELETE;
            case "HEAD"    -> HttpMethod.HEAD;
            case "OPTIONS" -> HttpMethod.OPTIONS;
            default        -> HttpMethod.POST;
        };
    }

    private static @Nullable ErrorCategory httpStatusToCategory(int code) {
        return switch (code) {
            case 400 -> ErrorCategory.CLIENT_INPUT;
            case 401 -> ErrorCategory.UNAUTHORIZED;
            case 403 -> ErrorCategory.FORBIDDEN;
            case 404 -> ErrorCategory.NOT_FOUND;
            case 409 -> ErrorCategory.CONFLICT;
            case 422 -> ErrorCategory.UNPROCESSABLE;
            case 429 -> ErrorCategory.RATE_LIMITED;
            case 500 -> ErrorCategory.SERVER_ERROR;
            case 501 -> ErrorCategory.NOT_IMPLEMENTED;
            case 503 -> ErrorCategory.SERVICE_UNAVAILABLE;
            default  -> null;
        };
    }

    /** Converts a path like {@code /users/{id}/posts} to {@code UsersByIdPosts}. */
    private static String pathToName(String path) {
        return Arrays.stream(path.split("[/{}]"))
                .filter(s -> !s.isBlank())
                .map(s -> Character.toUpperCase(s.charAt(0)) + s.substring(1))
                .reduce("", String::concat);
    }

    private static String nvl(@Nullable String value, String fallback) {
        return value != null ? value : fallback;
    }
}
