package com.calpano.uniapi.adapter.rest;

import java.util.Locale;
import com.calpano.uniapi.io.ErrorResponses;
import com.calpano.uniapi.io.JsonSchemas;
import com.calpano.uniapi.validation.Validation;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.HttpPaths;
import com.calpano.uniapi.model.auth.ApiKeyAuth;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.auth.BearerAuth;
import com.calpano.uniapi.model.auth.OAuthAuth;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.ContactInfo;
import com.calpano.uniapi.model.core.LicenseInfo;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.model.core.ServerInfo;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BinaryType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.TypeRef;
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SecretType;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StringType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Generates an OpenAPI 3.1.1 spec (as a {@code Map} ready for JSON/YAML serialisation)
 * from an {@link ApiDefinition}.
 *
 * <p>Mapping rules:
 * <ul>
 *   <li>Each {@link Operation} → {@code POST /api/operations/{operationId}}</li>
 *   <li>Every parameter → a property in the JSON request body</li>
 *   <li>{@link ParameterSource#AUTH} params → additionally documented via
 *       {@code x-auth-param: true}</li>
 *   <li>Security schemes derived from the first entry in the definition's {@code auth()} list</li>
 *   <li>Named types ({@link ApiDefinition#types()}) → {@code components/schemas}; a {@link TypeRef}
 *       → {@code $ref}</li>
 *   <li>Errors, the operation's, the API's and the standard ones → error responses, as
 *       {@link ErrorResponses} writes them for the OpenAPI export too</li>
 * </ul>
 */
public class OpenApiSpecGenerator {

    private static final JsonSchemas SCHEMAS = new JsonSchemas("#/components/schemas/");
    /**
     * At the document root: how the server checks arguments, {@code STRICT}, {@code LENIENT} or {@code OFF}
     * ({@link com.calpano.uniapi.executor.IExecutor#validation()}). {@code OpenApiImporter} reads it into
     * {@link ApiDefinition#validation()}.
     */
    public static final String VALIDATION_EXTENSION = com.calpano.uniapi.io.OpenApiExporter.VALIDATION_EXTENSION;

    private final Validation validation;

    /** For an executor that validates its arguments strictly, the default. */
    public OpenApiSpecGenerator() {
        this(Validation.STRICT);
    }

    /**
     * For an executor with this {@link com.calpano.uniapi.executor.IExecutor#validation()}: the document
     * carries the constraints argument validation enforces, and in {@link Validation#STRICT} the body of
     * {@code POST /api/operations/{name}} also says that it takes no other properties.
     */
    public OpenApiSpecGenerator(Validation validation) {
        this.validation = validation;
    }

    public Map<String, Object> generate(ApiDefinition def, String serverUrl) {
        Map<String, Object> spec = new LinkedHashMap<>();
        spec.put("openapi", "3.1.1");
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("title", def.name());
        info.put("version", def.version());
        if (def.description() != null) info.put("description", def.description());
        ContactInfo contact = def.contact();
        if (contact != null) {
            Map<String, Object> c = new LinkedHashMap<>();
            if (contact.name() != null) c.put("name", contact.name());
            if (contact.url() != null) c.put("url", contact.url());
            if (contact.email() != null) c.put("email", contact.email());
            info.put("contact", c);
        }
        LicenseInfo license = def.license();
        if (license != null) {
            // identifier and url are mutually exclusive in OpenAPI 3.1
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("name", license.name());
            if (license.identifier() != null) l.put("identifier", license.identifier());
            else if (license.url() != null) l.put("url", license.url());
            info.put("license", l);
        }
        spec.put("info", info);

        // The live server comes first: it is where this spec was fetched from
        List<Map<String, Object>> servers = new ArrayList<>();
        if (serverUrl != null && !serverUrl.isBlank()) servers.add(Map.of("url", serverUrl));
        for (ServerInfo s : def.servers()) {
            if (s.url().equals(serverUrl)) continue;
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("url", s.url());
            if (s.description() != null) m.put("description", s.description());
            servers.add(m);
        }
        if (!servers.isEmpty()) spec.put("servers", servers);

        // ── security schemes (first auth scheme from the list) ────────────────
        AuthScheme primaryAuth = def.auth().isEmpty() ? null : def.auth().get(0);
        Map<String, Object> securitySchemes = buildSecuritySchemes(primaryAuth);
        Map<String, Object> components = new LinkedHashMap<>();
        if (!securitySchemes.isEmpty()) {
            components.put("securitySchemes", securitySchemes);
            spec.put("security", List.of(Map.of(securitySchemes.keySet().iterator().next(), List.of())));
        }
        ErrorResponses errors = new ErrorResponses(def);
        Map<String, Object> schemas = new LinkedHashMap<>();
        def.types().forEach((name, type) -> schemas.put(name, typeToSchema(type)));
        schemas.put(errors.schemaName(), errors.errorSchema());
        components.put("schemas", schemas);
        // API-wide parameters once, as the export writes them; an operation at its own path refers to them
        if (!def.params().isEmpty()) {
            Map<String, Object> parameters = new LinkedHashMap<>();
            for (Parameter p : def.params()) parameters.put(p.name(), parameterObject(def, p));
            components.put("parameters", parameters);
        }
        spec.put("components", components);

        // ── paths ─────────────────────────────────────────────────────────────
        Map<String, Object> paths = new LinkedHashMap<>();
        collectPaths(def, errors, def.operations(), paths);
        for (OperationGroup g : def.groups()) collectGroupPaths(def, errors, g, paths);
        spec.put("paths", paths);
        // after the paths, which add the merged error responses they refer to
        components.put("responses", errors.componentResponses());
        spec.put(ErrorResponses.API_ERRORS_EXTENSION, errors.apiCodes());
        if (!def.params().isEmpty())
            spec.put(com.calpano.uniapi.io.OpenApiExporter.API_PARAMS_EXTENSION, def.params().stream().map(Parameter::name).toList());
        // how this server checks arguments, so that a RemoteRestExecutor on this spec checks the same
        spec.put(VALIDATION_EXTENSION, validation.name());

        return spec;
    }

    // ── path collection ───────────────────────────────────────────────────────

    private void collectPaths(ApiDefinition def, ErrorResponses errors, List<Operation> ops, Map<String, Object> paths) {
        for (Operation op : ops) {
            // An operation is served at its own path when it has one; an operationId is unique, so
            // the uni-api route, which serves it too, is not listed again
            if (op.path() != null) {
                @SuppressWarnings("unchecked")
                Map<String, Object> item = (Map<String, Object>) paths.computeIfAbsent(op.path(), k -> new LinkedHashMap<>());
                item.put(HttpPaths.methodOf(op).name().toLowerCase(Locale.ROOT), buildOperation(def, errors, op, true));
            } else {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("post", buildOperation(def, errors, op, false));
                paths.put("/api/operations/" + op.name(), item);
            }
        }
    }

    private void collectGroupPaths(ApiDefinition def, ErrorResponses errors, OperationGroup group, Map<String, Object> paths) {
        collectPaths(def, errors, group.operations(), paths);
        for (OperationGroup nested : group.nested()) collectGroupPaths(def, errors, nested, paths);
    }

    // ── operation object ──────────────────────────────────────────────────────

    private Map<String, Object> buildOperation(ApiDefinition def, ErrorResponses errors, Operation op, boolean ownPath) {
        Map<String, Object> opObj = new LinkedHashMap<>();
        opObj.put("operationId", op.name());
        if (op.description() != null) opObj.put("summary", op.description());
        if (op.deprecated()) opObj.put("deprecated", true);

        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();
        List<Map<String, Object>> parameters = new ArrayList<>();

        for (Parameter p : def.paramsOf(op)) {
            if (ownPath) {
                // Each parameter where its binding says; the body parameter is the whole body
                ParameterBinding binding = HttpPaths.bindingOf(p);
                Map<String, Object> schema = paramToSchema(p);
                if (binding == ParameterBinding.BODY) {
                    String mediaType = p instanceof SingleParam sp && def.resolve(sp.type()) instanceof BinaryType
                            ? "application/octet-stream" : "application/json";
                    Map<String, Object> body = new LinkedHashMap<>();
                    if (p.description() != null) body.put("description", p.description());
                    body.put("required", JsonSchemas.mustGive(def, p));
                    body.put("content", Map.of(mediaType, Map.of("schema", schema)));
                    opObj.put("requestBody", body);
                } else if (def.params().contains(p)) {
                    parameters.add(new LinkedHashMap<>(Map.of("$ref", "#/components/parameters/" + p.name())));
                } else {
                    parameters.add(parameterObject(def, p));
                }
                continue;
            }
            Map<String, Object> propSchema = paramToSchema(p);
            if (p.source() == ParameterSource.AUTH) propSchema.put("x-auth-param", true);
            if (p.description() != null) propSchema.put("description", p.description());
            properties.put(p.name(), propSchema);
            if (JsonSchemas.mustGive(def, p)) required.add(p.name());
        }

        if (!parameters.isEmpty()) opObj.put("parameters", parameters);
        if (!properties.isEmpty()) {
            Map<String, Object> bodySchema = new LinkedHashMap<>();
            bodySchema.put("type", "object");
            bodySchema.put("properties", properties);
            if (!required.isEmpty()) bodySchema.put("required", required);
            if (validation == Validation.STRICT) bodySchema.put("additionalProperties", false);

            opObj.put("requestBody", Map.of(
                    "content", Map.of(
                            "application/json", Map.of("schema", bodySchema))));
        }

        Map<String, Object> responses = new LinkedHashMap<>();
        OperationResult result = op.result();
        if (result == null) {
            responses.put("204", Map.of("description", "Success, no content"));
        } else {
            // The body is the result itself, in the format negotiated with Accept
            Map<String, Object> content = new LinkedHashMap<>();
            for (ResultFormat f : result.formats())
                content.put(f.mediaType(), Map.of("schema", typeToSchema(f.type() != null ? f.type() : result.type())));
            responses.put("200", Map.of("description", "Success", "content", content));
        }
        responses.putAll(errors.operationResponses(op));
        opObj.put("responses", responses);

        return opObj;
    }

    /** An OpenAPI parameter object: name, where, description, whether required, schema. */
    private Map<String, Object> parameterObject(ApiDefinition def, Parameter p) {
        ParameterBinding binding = HttpPaths.bindingOf(p);
        Map<String, Object> param = new LinkedHashMap<>();
        param.put("name", p.name());
        param.put("in", switch (binding) {
            case PATH -> "path";
            case HEADER -> "header";
            case COOKIE_ENV_VAR -> "cookie";
            default -> "query";
        });
        if (p.description() != null) param.put("description", p.description());
        if (binding == ParameterBinding.PATH || JsonSchemas.mustGive(def, p)) param.put("required", true);
        param.put("schema", paramToSchema(p));
        return param;
    }

    // ── parameter → schema ────────────────────────────────────────────────────

    private Map<String, Object> paramToSchema(Parameter p) {
        return SCHEMAS.param(p);
    }

    private Map<String, Object> typeToSchema(ParameterType t) {
        return SCHEMAS.type(t);
    }

    // ── security schemes ──────────────────────────────────────────────────────

    private Map<String, Object> buildSecuritySchemes(AuthScheme auth) {
        if (auth == null) return Map.of();
        return switch (auth) {
            case BearerAuth ignored -> Map.of("bearerAuth",
                    map("type", "http", "scheme", "bearer", "bearerFormat", "JWT"));
            case ApiKeyAuth k -> {
                String in   = k.queryParamName() != null ? "query" : "header";
                String name = k.queryParamName() != null ? k.queryParamName() : k.headerName();
                yield Map.of("apiKeyAuth", map("type", "apiKey", "in", in, "name", name));
            }
            case OAuthAuth o -> {
                String tokenUrl = o.flows().isEmpty() ? "" : o.flows().get(0).tokenUrl();
                yield Map.of("oauth2",
                        Map.of("type", "oauth2",
                                "flows", Map.of("clientCredentials",
                                        Map.of("tokenUrl", tokenUrl, "scopes", Map.of()))));
            }
            default -> Map.of();
        };
    }

    private static Map<String, Object> map(String... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length - 1; i += 2) m.put(kv[i], kv[i + 1]);
        return m;
    }
}
