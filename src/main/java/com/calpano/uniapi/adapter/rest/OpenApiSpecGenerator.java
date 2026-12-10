package com.calpano.uniapi.adapter.rest;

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
 * </ul>
 */
public class OpenApiSpecGenerator {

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
        if (!def.types().isEmpty()) {
            Map<String, Object> schemas = new LinkedHashMap<>();
            def.types().forEach((name, type) -> schemas.put(name, typeToSchema(type)));
            components.put("schemas", schemas);
        }
        if (!components.isEmpty()) spec.put("components", components);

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
        if (op.description() != null) opObj.put("summary", op.description());
        if (op.deprecated()) opObj.put("deprecated", true);

        Map<String, Object> properties = new LinkedHashMap<>();
        List<String> required = new ArrayList<>();

        for (Parameter p : op.params()) {
            Map<String, Object> propSchema = paramToSchema(p);
            if (p.source() == ParameterSource.AUTH) propSchema.put("x-auth-param", true);
            if (p.description() != null) propSchema.put("description", p.description());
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
            responses.put("406", Map.of("description", "None of the media types the Accept header allows"));
        }
        for (var error : op.errors()) {
            int status = error.resolvedHttpStatus();
            responses.put(String.valueOf(status), Map.of("description", error.message()));
        }
        opObj.put("responses", responses);

        return opObj;
    }

    // ── parameter → schema ────────────────────────────────────────────────────

    private Map<String, Object> paramToSchema(Parameter p) {
        return switch (p) {
            case Flag ignored        -> new LinkedHashMap<>(Map.of("type", "boolean"));
            case SingleParam s       -> typeToSchema(s.type());
            case ListParam ignored   -> new LinkedHashMap<>(Map.of("type", "array", "items", Map.of("type", "string")));
            case PositionalParam pos -> typeToSchema(pos.type());
        };
    }

    private Map<String, Object> typeToSchema(ParameterType t) {
        Map<String, Object> schema = bareTypeToSchema(t);
        if (t.description() != null) schema.put("description", t.description());
        return schema;
    }

    private Map<String, Object> bareTypeToSchema(ParameterType t) {
        return switch (t) {
            case SecretType ignored   -> new LinkedHashMap<>(Map.of("type", "string", "format", "password"));
            case IntegerType ignored  -> new LinkedHashMap<>(Map.of("type", "integer"));
            case StringType ignored   -> new LinkedHashMap<>(Map.of("type", "string"));
            case NumberType ignored   -> new LinkedHashMap<>(Map.of("type", "number"));
            case BooleanType ignored  -> new LinkedHashMap<>(Map.of("type", "boolean"));
            case ArrayType at         -> new LinkedHashMap<>(Map.of("type", "array", "items", typeToSchema(at.items())));
            case ObjectType ot        -> {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("type", "object");
                if (!ot.properties().isEmpty()) {
                    Map<String, Object> props = new LinkedHashMap<>();
                    ot.properties().forEach((k, v) -> props.put(k, typeToSchema(v)));
                    s.put("properties", props);
                }
                if (!ot.required().isEmpty()) s.put("required", ot.required());
                yield s;
            }
            case BinaryType ignored   -> new LinkedHashMap<>(Map.of("type", "string", "format", "binary"));
            case TypeRef ref          -> new LinkedHashMap<>(Map.of("$ref", "#/components/schemas/" + ref.name()));
        };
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
