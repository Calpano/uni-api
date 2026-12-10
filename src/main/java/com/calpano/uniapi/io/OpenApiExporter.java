package com.calpano.uniapi.io;

import com.calpano.uniapi.model.auth.*;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.*;
import io.swagger.v3.core.util.Json31;
import io.swagger.v3.core.util.Yaml31;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.SpecVersion;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.*;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.OAuthFlows;
import io.swagger.v3.oas.models.security.Scopes;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.tags.Tag;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * Exports a {@link ApiDefinition} to an OpenAPI 3.1.1 specification.
 * <p>
 * Mapping summary:
 * <ul>
 *   <li>{@link ApiDefinition} metadata → {@code info}</li>
 *   <li>Each {@link Operation} → a path entry ({@code /{operationName}} + PATH params) + HTTP method</li>
 *   <li>{@link OperationGroup} → OpenAPI {@code tag}; operations get the group name as their tag</li>
 *   <li>{@link SingleParam}/{@link Flag}/{@link ListParam} → query/path/header/cookie parameter or request body</li>
 *   <li>{@link PositionalParam} → path parameter</li>
 *   <li>{@link OperationResult} → {@code 200} response with content</li>
 *   <li>{@link OperationError} → response entry keyed by HTTP status</li>
 *   <li>{@link OperationGroup}s, nested ones included → tags; a nested group's tag names its parent
 *       in {@code x-uniapi-parent}</li>
 *   <li>{@link AuthScheme} subtypes → {@code components.securitySchemes} + global {@code security}</li>
 *   <li>{@link EnvVarAuth} → {@code x-env-var} extension (no native OpenAPI equivalent)</li>
 * </ul>
 * Path derivation: {@code /{operationName}} with {@code /{paramName}} appended for each PATH-bound parameter.
 */
public class OpenApiExporter {

    // ── Entry points ──────────────────────────────────────────────────────────

    /** Converts a UniAPI definition to an OpenAPI 3.1.1 object model. */
    public static OpenAPI toOpenApi(ApiDefinition api) {
        return new Converter(api).convert();
    }

    /** Serializes to a YAML string. */
    public static String toYaml(ApiDefinition api) {
        try { return Yaml31.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(toOpenApi(api)); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    /** Serializes to a JSON string. */
    public static String toJson(ApiDefinition api) {
        try { return Json31.mapper().writerWithDefaultPrettyPrinter().writeValueAsString(toOpenApi(api)); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    /** Writes YAML to {@code path} (uses JSON if {@code path} ends with {@code .json}). */
    public static void toFile(ApiDefinition api, Path path) {
        String content = path.toString().endsWith(".json") ? toJson(api) : toYaml(api);
        try { Files.writeString(path, content); }
        catch (IOException e) { throw new RuntimeException(e); }
    }

    // ── Converter (handles name clashes with swagger-core via FQN) ────────────

    static final String SCHEMA_REF_PREFIX = "#/components/schemas/";
    /** The OpenAPI version written. */
    public static final String OPENAPI_VERSION = "3.1.1";
    /** Media types that mean a streaming result. */
    static final Set<String> STREAM_TYPES = Set.of("text/event-stream", "application/x-ndjson", "application/octet-stream");
    /** Tag extension naming the parent tag of a nested group's tag (OpenAPI 3.2 has {@code parent} for this). */
    public static final String PARENT_TAG_EXTENSION = "x-uniapi-parent";

    private static final class Converter {
        private final ApiDefinition api;
        private final OpenAPI       openApi    = new OpenAPI(SpecVersion.V31).openapi(OPENAPI_VERSION);
        private final Components    components = new Components();
        private final Paths         paths      = new Paths();
        /** Identity map: UniAPI auth instance → registered security scheme ID. */
        private final Map<AuthScheme, String> schemeIds = new IdentityHashMap<>();
        private final Map<String, Integer>    usedIds   = new LinkedHashMap<>();
        private final Set<String>             usedTags  = new HashSet<>();

        Converter(ApiDefinition api) { this.api = api; }

        OpenAPI convert() {
            openApi.info(new Info()
                    .title(api.name())
                    .version(api.version())
                    .description(api.description())
                    .contact(toOasContact(api.contact()))
                    .license(toOasLicense(api.license())));
            api.servers().forEach(s -> openApi.addServersItem(
                    new io.swagger.v3.oas.models.servers.Server().url(s.url()).description(s.description())));

            // Register API-level auth → components + global security requirements
            api.auth().forEach(auth -> {
                String id = registerScheme(auth);
                if (id != null) openApi.addSecurityItem(new SecurityRequirement().addList(id));
            });

            // Groups, nested ones included → tags + operations
            api.groups().forEach(group -> addGroup(group, null));

            // Ungrouped operations
            api.operations().forEach(op -> addOperation(op, null));

            // Named types → components/schemas, referenced by $ref
            api.types().forEach((name, type) -> components.addSchemas(name, typeToSchema(type)));

            boolean hasSchemes = components.getSecuritySchemes() != null && !components.getSecuritySchemes().isEmpty();
            boolean hasSchemas = components.getSchemas() != null && !components.getSchemas().isEmpty();
            if (hasSchemes || hasSchemas) openApi.components(components);
            openApi.paths(paths);
            return openApi;
        }

        // ── Info ──────────────────────────────────────────────────────────────

        private static io.swagger.v3.oas.models.info.@Nullable Contact toOasContact(@Nullable ContactInfo c) {
            if (c == null) return null;
            return new io.swagger.v3.oas.models.info.Contact().name(c.name()).url(c.url()).email(c.email());
        }

        private static io.swagger.v3.oas.models.info.@Nullable License toOasLicense(@Nullable LicenseInfo l) {
            if (l == null) return null;
            // identifier and url are mutually exclusive in OpenAPI 3.1; the identifier says more
            var license = new io.swagger.v3.oas.models.info.License().name(l.name());
            return l.identifier() != null ? license.identifier(l.identifier()) : license.url(l.url());
        }

        // ── Group → tag ───────────────────────────────────────────────────────

        /**
         * One tag per group, nested groups included. A nested group's tag names its parent's tag in
         * {@link #PARENT_TAG_EXTENSION}, like the {@code parent} field of an OpenAPI 3.2 tag; its name is
         * qualified as {@code parent/name} only when the plain name is taken.
         */
        private void addGroup(OperationGroup group, @Nullable String parentTag) {
            String tag = group.name();
            if (usedTags.contains(tag) && parentTag != null) tag = parentTag + "/" + group.name();
            for (int i = 2; usedTags.contains(tag); i++) tag = group.name() + "-" + i;
            usedTags.add(tag);

            Tag oasTag = new Tag().name(tag).description(group.description());
            if (parentTag != null) oasTag.addExtension(PARENT_TAG_EXTENSION, parentTag);
            openApi.addTagsItem(oasTag);

            String finalTag = tag;
            group.operations().forEach(op -> addOperation(op, finalTag));
            group.nested().forEach(nested -> addGroup(nested, finalTag));
        }

        // ── Operation → path entry ────────────────────────────────────────────

        // NOTE: io.swagger.v3.oas.models.Operation is used via FQN to avoid clash with our Operation
        private void addOperation(Operation op, @Nullable String tag) {
            String oasPath = derivePath(op);
            PathItem pathItem = paths.computeIfAbsent(oasPath, k -> new PathItem());

            io.swagger.v3.oas.models.Operation oasOp = new io.swagger.v3.oas.models.Operation()
                    .operationId(op.name())
                    .summary(op.description());
            if (tag != null) oasOp.addTagsItem(tag);
            if (op.deprecated()) oasOp.deprecated(true);

            // Split params into body vs non-body
            List<io.swagger.v3.oas.models.parameters.Parameter> oasParams = new ArrayList<>();
            RequestBody requestBody = null;
            for (Parameter p : op.params()) {
                if (isBodyBound(p)) {
                    requestBody = toRequestBody(p);
                } else {
                    oasParams.add(toOasParam(p));
                }
            }
            if (!oasParams.isEmpty()) oasOp.parameters(oasParams);
            if (requestBody != null) oasOp.requestBody(requestBody);

            // Responses
            ApiResponses responses = new ApiResponses();
            OperationResult result = op.result();
            if (result != null) {
                responses.addApiResponse("200", toSuccessResponse(result));
            } else {
                responses.addApiResponse("204", new ApiResponse().description("No content"));
            }
            op.errors().forEach(err ->
                    responses.addApiResponse(String.valueOf(err.resolvedHttpStatus()),
                            new ApiResponse().description(err.message())));
            oasOp.responses(responses);

            // Per-operation auth override
            if (op.auth() != null) {
                String id = schemeIds.computeIfAbsent(op.auth(), this::registerScheme);
                if (id != null) oasOp.addSecurityItem(new SecurityRequirement().addList(id));
            }

            // Assign to HTTP method
            HttpMethod method = op.httpMethod() != null ? op.httpMethod() : HttpMethod.POST;
            //noinspection DataFlowIssue — always non-null: either op.httpMethod() or POST
            switch (method) {
                case GET     -> pathItem.setGet(oasOp);
                case POST    -> pathItem.setPost(oasOp);
                case PUT     -> pathItem.setPut(oasOp);
                case PATCH   -> pathItem.setPatch(oasOp);
                case DELETE  -> pathItem.setDelete(oasOp);
                case HEAD    -> pathItem.setHead(oasOp);
                case OPTIONS -> pathItem.setOptions(oasOp);
            }
        }

        // ── Parameter conversion ──────────────────────────────────────────────

        private io.swagger.v3.oas.models.parameters.Parameter toOasParam(Parameter p) {
            String in = toIn(effectiveBinding(p));
            io.swagger.v3.oas.models.parameters.Parameter oasP =
                    new io.swagger.v3.oas.models.parameters.Parameter()
                            .name(p.name())
                            .in(in)
                            .description(p.description())
                            .required(p.required() || "path".equals(in));
            oasP.schema(paramSchema(p));
            return oasP;
        }

        private Schema<?> paramSchema(Parameter p) {
            if (p instanceof SingleParam sp)    return typeToSchema(sp.type());
            if (p instanceof Flag)               return new BooleanSchema();
            if (p instanceof ListParam lp)       return new ArraySchema().items(typeToSchema(lp.itemType()));
            if (p instanceof PositionalParam pp) return typeToSchema(pp.type());
            return new StringSchema();
        }

        private RequestBody toRequestBody(Parameter p) {
            Schema<?> schema = switch (p) {
                case SingleParam   sp -> typeToSchema(sp.type());
                case ListParam     lp -> new ArraySchema().items(typeToSchema(lp.itemType()));
                case Flag          ignored -> new BooleanSchema();
                default                    -> new ObjectSchema();
            };

            String mediaTypeName = resolveBodyMediaType(p);
            return new RequestBody()
                    .description(p.description())
                    .required(p.required())
                    .content(new Content().addMediaType(mediaTypeName, new MediaType().schema(schema)));
        }

        /** One {@code content} entry per format, in order, each with its own schema where it has one. */
        private ApiResponse toSuccessResponse(OperationResult result) {
            Content content = new Content();
            // A streaming result whose formats name no stream is served as Server-Sent Events
            if (result.streaming() && result.formats().stream().noneMatch(f -> STREAM_TYPES.contains(f.mediaType())))
                content.addMediaType("text/event-stream", new MediaType().schema(typeToSchema(result.type())));
            for (ResultFormat f : result.formats())
                content.addMediaType(f.mediaType(),
                        new MediaType().schema(typeToSchema(f.type() != null ? f.type() : result.type())));
            return new ApiResponse().description("Success").content(content);
        }

        // ── Auth scheme registration ──────────────────────────────────────────

        /** Registers the scheme in components and returns its ID; {@code null} for unsupported types. */
        private @Nullable String registerScheme(AuthScheme auth) {
            if (schemeIds.containsKey(auth)) return schemeIds.get(auth);
            SecurityScheme oasScheme = toSecurityScheme(auth);
            if (oasScheme == null) return null;
            String id = uniqueId(schemeBaseId(auth));
            components.addSecuritySchemes(id, oasScheme);
            schemeIds.put(auth, id);
            return id;
        }

        private @Nullable SecurityScheme toSecurityScheme(AuthScheme auth) {
            if (auth instanceof BearerAuth ba) {
                return new SecurityScheme()
                        .type(SecurityScheme.Type.HTTP)
                        .scheme("bearer")
                        .bearerFormat(ba.issuer() != null ? "JWT (issuer: " + ba.issuer() + ")" : "JWT");
            }
            if (auth instanceof ApiKeyAuth ak) {
                SecurityScheme s = new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .name(ak.headerName())
                        .in(SecurityScheme.In.HEADER);
                if (ak.queryParamName() != null) s.addExtension("x-query-param", ak.queryParamName());
                return s;
            }
            if (auth instanceof EnvVarAuth ev) {
                // No native OpenAPI equivalent; document via extension on a header key scheme
                SecurityScheme s = new SecurityScheme()
                        .type(SecurityScheme.Type.APIKEY)
                        .name("Authorization")
                        .in(SecurityScheme.In.HEADER);
                s.addExtension("x-env-var", ev.envVarName());
                return s;
            }
            if (auth instanceof OAuthAuth oa) {
                OAuthFlows oasFlows = new OAuthFlows();
                // NOTE: OAuthFlow here is com.calpano.uniapi2.model.auth.OAuthFlow
                for (OAuthFlow flow : oa.flows()) {
                    // NOTE: io.swagger.v3.oas.models.security.OAuthFlow used via FQN
                    io.swagger.v3.oas.models.security.OAuthFlow oasFlow =
                            new io.swagger.v3.oas.models.security.OAuthFlow();
                    if (flow.authorizationUrl() != null) oasFlow.authorizationUrl(flow.authorizationUrl());
                    if (!flow.tokenUrl().isBlank()) oasFlow.tokenUrl(flow.tokenUrl());
                    Scopes scopes = new Scopes();
                    flow.scopes().forEach(scopes::addString);
                    oasFlow.scopes(scopes);
                    switch (flow.type()) {
                        case AUTHORIZATION_CODE_PKCE -> oasFlows.authorizationCode(oasFlow);
                        case CLIENT_CREDENTIALS      -> oasFlows.clientCredentials(oasFlow);
                        case DEVICE_CODE             -> oasFlows.clientCredentials(oasFlow); // closest match
                        case IMPLICIT                -> oasFlows.implicit(oasFlow);
                    }
                }
                return new SecurityScheme().type(SecurityScheme.Type.OAUTH2).flows(oasFlows);
            }
            if (auth instanceof MTLSAuth ma) {
                SecurityScheme s = new SecurityScheme().type(SecurityScheme.Type.MUTUALTLS);
                if (ma.trustStore() != null) s.addExtension("x-trust-store", ma.trustStore());
                return s;
            }
            return null;
        }

        // ── ParameterType → Schema ────────────────────────────────────────────

        private Schema<?> typeToSchema(ParameterType type) {
            Schema<?> schema = bareTypeToSchema(type);
            // OpenAPI 3.1 allows a description next to a $ref
            if (type.description() != null) schema.description(type.description());
            return schema;
        }

        private Schema<?> bareTypeToSchema(ParameterType type) {
            if (type instanceof TypeRef ref) return new Schema<>().$ref(SCHEMA_REF_PREFIX + ref.name());
            if (type instanceof StringType st) {
                StringSchema s = new StringSchema();
                if (st.minLength()  != null) s.minLength(st.minLength());
                if (st.maxLength()  != null) s.maxLength(st.maxLength());
                if (st.pattern()    != null) s.pattern(st.pattern());
                if (st.format()     != null) s.format(st.format());
                if (!st.enumValues().isEmpty()) s.setEnum(st.enumValues());
                return s;
            }
            if (type instanceof IntegerType it) {
                IntegerSchema s = new IntegerSchema().format("int64");
                Long imin = it.minValue(), imax = it.maxValue();
                if (imin != null) s.minimum(BigDecimal.valueOf(imin));
                if (imax != null) s.maximum(BigDecimal.valueOf(imax));
                return s;
            }
            if (type instanceof NumberType nt) {
                NumberSchema s = new NumberSchema();
                Double nmin = nt.minValue(), nmax = nt.maxValue();
                if (nmin != null) s.minimum(BigDecimal.valueOf(nmin));
                if (nmax != null) s.maximum(BigDecimal.valueOf(nmax));
                return s;
            }
            if (type instanceof BooleanType)  return new BooleanSchema();
            if (type instanceof ArrayType at) {
                ArraySchema s = new ArraySchema().items(typeToSchema(at.items()));
                if (at.minItems() > 0)      s.minItems(at.minItems());
                if (at.maxItems() != null)  s.maxItems(at.maxItems());
                return s;
            }
            if (type instanceof ObjectType ot) {
                ObjectSchema s = new ObjectSchema();
                ot.properties().forEach((k, v) -> s.addProperty(k, typeToSchema(v)));
                if (!ot.required().isEmpty()) s.required(ot.required());
                if (ot.additionalProperties()) s.additionalProperties(true);
                return s;
            }
            if (type instanceof BlobType || type instanceof StreamInType || type instanceof StreamOutType)
                return new BinarySchema();
            if (type instanceof SecretType) return new PasswordSchema();
            return new StringSchema();
        }

        // ── Path derivation ───────────────────────────────────────────────────

        /**
         * Derives the OpenAPI path: {@code /{operationName}} with {@code /{paramName}}
         * appended for each PATH-bound parameter.
         */
        private String derivePath(Operation op) {
            StringBuilder path = new StringBuilder("/").append(op.name());
            op.params().stream()
                    .filter(p -> effectiveBinding(p) == ParameterBinding.PATH)
                    .map(Parameter::name)
                    .forEach(n -> path.append("/{").append(n).append("}"));
            return path.toString();
        }

        // ── Helpers ───────────────────────────────────────────────────────────

        private static boolean isBodyBound(Parameter p) {
            return effectiveBinding(p) == ParameterBinding.BODY;
        }

        private static ParameterBinding effectiveBinding(Parameter p) {
            if (p.binding() != null) return p.binding();
            if (p instanceof PositionalParam) return ParameterBinding.PATH;
            return ParameterBinding.QUERY;
        }

        private static String toIn(ParameterBinding b) {
            return switch (b) {
                case PATH           -> "path";
                case HEADER         -> "header";
                case COOKIE_ENV_VAR -> "cookie";
                default             -> "query";
            };
        }

        private String resolveBodyMediaType(Parameter p) {
            if (p instanceof SingleParam sp) {
                ParameterType resolved = api.resolve(sp.type());
                if (resolved instanceof BlobType || resolved instanceof StreamInType)
                    return "application/octet-stream";
            }
            return "application/json";
        }

        private static String schemeBaseId(AuthScheme auth) {
            if (auth instanceof BearerAuth)       return "bearerAuth";
            if (auth instanceof ApiKeyAuth ak)    return toCamelCase(ak.headerName());
            if (auth instanceof EnvVarAuth ev)    return toCamelCase(ev.envVarName());
            if (auth instanceof OAuthAuth)        return "oauth2";
            if (auth instanceof MTLSAuth)         return "mutualTLS";
            return "auth";
        }

        /** Returns {@code base} on first use, {@code base2}, {@code base3}, … on subsequent uses. */
        private String uniqueId(String base) {
            int n = usedIds.merge(base, 1, Integer::sum);
            return n == 1 ? base : base + n;
        }

        private static String toCamelCase(String s) {
            String[] parts = s.toLowerCase(Locale.ROOT).split("[^a-z0-9]+");
            StringBuilder sb = new StringBuilder();
            for (String part : parts) {
                if (part.isBlank()) continue;
                if (sb.isEmpty()) sb.append(part);
                else sb.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
            }
            return sb.isEmpty() ? "auth" : sb.toString();
        }
    }
}
