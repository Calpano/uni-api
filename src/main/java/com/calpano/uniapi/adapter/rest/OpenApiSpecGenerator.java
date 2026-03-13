package com.calpano.uniapi.adapter.rest;

import com.calpano.uniapi.model.auth.ApiKeyAuth;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.auth.BearerAuth;
import com.calpano.uniapi.model.auth.OAuthScheme;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.core.UniApiDefinition;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.ArgumentType;
import com.calpano.uniapi.model.param.BlobType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.Positional;
import com.calpano.uniapi.model.param.SecretType;
import com.calpano.uniapi.model.param.Single;
import com.calpano.uniapi.model.param.StreamIn;
import com.calpano.uniapi.model.param.StreamOut;
import com.calpano.uniapi.model.param.StringType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Generates an OpenAPI 3.0.3 spec (as a {@code Map} ready for JSON/YAML serialisation)
 * from a {@link UniApiDefinition}.
 *
 * <p>Mapping rules:
 * <ul>
 *   <li>Each {@link Operation} → {@code POST /api/operations/{operationId}}</li>
 *   <li>Every parameter → a property in the JSON request body</li>
 *   <li>{@link ParameterSource#AUTH} params → additionally documented via
 *       {@code x-auth-param: true}</li>
 *   <li>Security schemes derived from the definition's {@code defaultAuth}</li>
 * </ul>
 */
public class OpenApiSpecGenerator {

    public Map<String, Object> generate(UniApiDefinition def, String serverUrl) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("openapi", "3.0.3");
        spec.put("info", Map.of("title", def.name(), "version", def.version()));

        if (serverUrl != null && !serverUrl.isBlank()) {
            spec.put("servers", List.of(Map.of("url", serverUrl)));
        }

        // ── security schemes ──────────────────────────────────────────────────
        Map<String, Object> securitySchemes = buildSecuritySchemes(def.defaultAuth());
        if (!securitySchemes.isEmpty()) {
            spec.put("components", Map.of("securitySchemes", securitySchemes));
            spec.put("security", List.of(Map.of(securitySchemes.keySet().iterator().next(), List.of())));
        }

        // ── paths ─────────────────────────────────────────────────────────────
        Map<String, Object> paths = new LinkedHashMap<>();
        collectPaths(def.operations(), paths);
        for (OperationGroup g : def.groups()) collectGroupPaths(g, paths);
        spec.put("paths", paths);

        return spec;
    }

    // ── path collection ───────────────────────────────────────────────────────

    private void collectPaths(List<Operation> ops, Map<String, Object> paths) {
        for (Operation op : ops) {
            String path = "/api/operations/" + op.name();
            paths.put(path, Map.of("post", buildOperation(op)));
        }
    }

    private void collectGroupPaths(OperationGroup group, Map<String, Object> paths) {
        collectPaths(group.operations(), paths);
        for (OperationGroup nested : group.nested()) collectGroupPaths(nested, paths);
    }

    // ── operation object ──────────────────────────────────────────────────────

    private Map<String, Object> buildOperation(Operation op) {
        Map<String, Object> opObj = new LinkedHashMap<>();
        opObj.put("operationId", op.name());
        op.description().ifPresent(d -> opObj.put("summary", d));

        // All parameters go into a flat JSON request body object.
        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();

        for (Parameter p : op.parameters()) {
            Map<String, Object> propSchema = paramToSchema(p);
            if (p.source() == ParameterSource.AUTH) propSchema.put("x-auth-param", true);
            p.description().ifPresent(d -> propSchema.put("description", d));
            properties.put(p.name(), propSchema);
            if (!p.allowNull()) required.add(p.name());
        }

        if (!properties.isEmpty()) {
            Map<String, Object> bodySchema = new LinkedHashMap<>();
            bodySchema.put("type", "object");
            bodySchema.put("properties", properties);
            if (!required.isEmpty()) bodySchema.put("required", required);

            opObj.put("requestBody", Map.of(
                    "content", Map.of(
                            "application/json", Map.of("schema", bodySchema))));
        }

        // ── responses ─────────────────────────────────────────────────────────
        Map<String, Object> responses = new LinkedHashMap<>();
        responses.put("200", Map.of("description", "Success"));

        for (var error : op.errors()) {
            int status = error.httpStatus().orElse(500);
            responses.put(String.valueOf(status),
                    Map.of("description", error.message()));
        }
        opObj.put("responses", responses);

        return opObj;
    }

    // ── parameter → schema ────────────────────────────────────────────────────

    private Map<String, Object> paramToSchema(Parameter p) {
        return switch (p) {
            case Flag ignored      -> new LinkedHashMap<>(Map.of("type", "boolean"));
            case Single s          -> argTypeToSchema(s.type());
            case ListParam ignored -> new LinkedHashMap<>(Map.of("type", "array", "items", Map.of("type", "string")));
            case Positional pos    -> argTypeToSchema(pos.type());
        };
    }

    private Map<String, Object> argTypeToSchema(ArgumentType t) {
        // Sub-types must come before their parent types in pattern switches.
        return switch (t) {
            case SecretType ignored  -> new LinkedHashMap<>(Map.of("type", "string", "format", "password"));
            case IntegerType ignored -> new LinkedHashMap<>(Map.of("type", "integer"));
            case StringType ignored  -> new LinkedHashMap<>(Map.of("type", "string"));
            case NumberType ignored  -> new LinkedHashMap<>(Map.of("type", "number"));
            case BooleanType ignored -> new LinkedHashMap<>(Map.of("type", "boolean"));
            case ArrayType ignored   -> new LinkedHashMap<>(Map.of("type", "array", "items", Map.of("type", "string")));
            case ObjectType ignored  -> new LinkedHashMap<>(Map.of("type", "object"));
            case BlobType ignored    -> new LinkedHashMap<>(Map.of("type", "string", "format", "binary"));
            case StreamIn ignored    -> new LinkedHashMap<>(Map.of("type", "string", "format", "binary"));
            case StreamOut ignored   -> new LinkedHashMap<>(Map.of("type", "string", "format", "binary"));
        };
    }

    // ── security schemes ──────────────────────────────────────────────────────

    private Map<String, Object> buildSecuritySchemes(AuthScheme auth) {
        if (auth == null) return Map.of();
        return switch (auth) {
            case BearerAuth b -> Map.of("bearerAuth",
                    map("type", "http", "scheme", "bearer", "bearerFormat", "JWT"));
            case ApiKeyAuth k -> {
                String in   = k.headerName().isPresent() ? "header" : "query";
                String name = k.headerName().orElseGet(() -> k.queryParam().orElse("api_key"));
                yield Map.of("apiKeyAuth", map("type", "apiKey", "in", in, "name", name));
            }
            case OAuthScheme o -> Map.of("oauth2",
                    Map.of("type", "oauth2",
                            "flows", Map.of("clientCredentials",
                                    Map.of("tokenUrl", o.tokenUrl(), "scopes", Map.of()))));
            default -> Map.of();
        };
    }

    private static Map<String, Object> map(String... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length - 1; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }
}
