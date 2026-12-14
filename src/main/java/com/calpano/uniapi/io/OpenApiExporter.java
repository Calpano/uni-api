package com.calpano.uniapi.io;

import com.calpano.uniapi.validation.Enums;

import com.calpano.uniapi.model.HttpPaths;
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
 *   <li>Each {@link Operation} → a path entry (its path, else one derived from its name) + HTTP method</li>
 *   <li>{@link OperationGroup} → OpenAPI {@code tag}; operations get the group name as their tag</li>
 *   <li>{@link SingleParam}/{@link Flag}/{@link ListParam} → query/path/header/cookie parameter or request body</li>
 *   <li>{@link PositionalParam} → path parameter</li>
 *   <li>{@link OperationResult} → {@code 200} response with content</li>
 *   <li>{@link OperationError}s, the operation's, the API's and the standard ones → responses keyed by
 *       HTTP status, {@code $ref}s to {@code components/responses} where they can; see {@link ErrorResponses}</li>
 *   <li>{@link OperationGroup}s, nested ones included → tags; a nested group's tag names its parent
 *       in {@code x-uniapi-parent}</li>
 *   <li>{@link AuthScheme} subtypes → {@code components.securitySchemes} + global {@code security}</li>
 *   <li>{@link EnvVarAuth} → {@code x-env-var} extension (no native OpenAPI equivalent)</li>
 * </ul>
 * Paths: the operation's own, else {@code /{operationName}} with {@code /{paramName}} appended for each
 * PATH-bound parameter; see {@link HttpPaths#pathOf}.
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
    /** On a success response: the result's {@link TextView}, as {@code {kind, path, columns}}. */
    public static final String TEXT_VIEW_EXTENSION = "x-uniapi-text-view";
    /**
     * At the document root: how a server of the API checks arguments ({@link ApiDefinition#validation()}),
     * {@code STRICT}, {@code LENIENT} or {@code OFF}; the live spec writes its executor's mode.
     */
    public static final String VALIDATION_EXTENSION = "x-uniapi-validation";
    /**
     * At the document root: the names of the API-wide parameters ({@link ApiDefinition#params()}), each in
     * {@code components/parameters} under its name, which every operation that takes it refers to.
     */
    public static final String API_PARAMS_EXTENSION = "x-uniapi-params";
    /** An operation's declared {@link com.calpano.uniapi.model.core.Effect}: {@code read}, {@code change} or {@code destructive}. */
    public static final String EFFECT_EXTENSION = "x-uniapi-effect";
    /** An operation's declared idempotence, {@code true} or {@code false}. */
    public static final String IDEMPOTENT_EXTENSION = "x-uniapi-idempotent";
    /** The CLI's question before an operation that changes state runs ({@link Operation#confirmation()}). */
    public static final String CONFIRMATION_EXTENSION = "x-uniapi-confirmation";
    static final String PARAMETER_REF_PREFIX = "#/components/parameters/";

    static java.util.Map<String, Object> textViewToMap(TextView v) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("kind", v.kind().name().toLowerCase(java.util.Locale.ROOT));
        if (v.path() != null && !v.path().isEmpty()) m.put("path", v.path());
        if (!v.columns().isEmpty()) m.put("columns", v.columns());
        return m;
    }

    private static final class Converter {
        private final ApiDefinition api;
        private final OpenAPI       openApi    = new OpenAPI(SpecVersion.V31).openapi(OPENAPI_VERSION);
        private final Components    components = new Components();
        private final Paths         paths      = new Paths();
        /** Identity map: UniAPI auth instance → registered security scheme ID. */
        private final Map<AuthScheme, String> schemeIds = new IdentityHashMap<>();
        private final Map<String, Integer>    usedIds   = new LinkedHashMap<>();
        private final Set<String>             usedTags  = new HashSet<>();
        private final ErrorResponses          errors;

        Converter(ApiDefinition api) { this.api = api; this.errors = new ErrorResponses(api); }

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

            // The error body, the API's and the standard errors → components; the API's codes listed
            components.addSchemas(errors.schemaName(), toOas(errors.errorSchema(), Schema.class));
            errors.componentResponses().forEach((code, r) -> components.addResponses(code, toOas(r, ApiResponse.class)));
            openApi.addExtension(ErrorResponses.API_ERRORS_EXTENSION, errors.apiCodes());

            // API-wide parameters → components/parameters, referred to by each operation that takes them
            if (!api.params().isEmpty()) {
                api.params().forEach(p -> components.addParameters(p.name(), toOasParam(p)));
                openApi.addExtension(API_PARAMS_EXTENSION, api.params().stream().map(Parameter::name).toList());
            }
            if (api.validation() != null) openApi.addExtension(VALIDATION_EXTENSION, api.validation().name());

            openApi.components(components);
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
            String oasPath = HttpPaths.pathOf(op);
            PathItem pathItem = paths.computeIfAbsent(oasPath, k -> new PathItem());

            io.swagger.v3.oas.models.Operation oasOp = new io.swagger.v3.oas.models.Operation()
                    .operationId(op.name())
                    .summary(op.description());
            if (tag != null) oasOp.addTagsItem(tag);
            if (op.deprecated()) oasOp.deprecated(true);
            // only what is declared: what the method implies, the method says already
            if (op.effect() != null)
                oasOp.addExtension(EFFECT_EXTENSION, op.effect().name().toLowerCase(java.util.Locale.ROOT));
            if (op.idempotent() != null) oasOp.addExtension(IDEMPOTENT_EXTENSION, op.idempotent());
            if (op.confirmation() != null) oasOp.addExtension(CONFIRMATION_EXTENSION, op.confirmation());

            // Split params into body vs non-body
            List<io.swagger.v3.oas.models.parameters.Parameter> oasParams = new ArrayList<>();
            RequestBody requestBody = null;
            for (Parameter p : api.paramsOf(op)) {
                if (isBodyBound(p)) {
                    requestBody = toRequestBody(p);
                } else if (api.params().contains(p)) {
                    oasParams.add(new io.swagger.v3.oas.models.parameters.Parameter().$ref(PARAMETER_REF_PREFIX + p.name()));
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
            errors.operationResponses(op).forEach((status, r) -> responses.addApiResponse(status, toOas(r, ApiResponse.class)));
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

        /** A parameter's schema, with its own default, which wins over its type's. */
        private Schema<?> paramSchema(Parameter p) {
            Schema<?> schema = paramBareSchema(p);
            if (p.defaultValue() != null) withDefault(schema, p.defaultValue());
            return schema;
        }

        @SuppressWarnings({"unchecked", "rawtypes"})
        private static void withDefault(Schema schema, Object value) {
            schema.setDefault(value);
        }

        private Schema<?> paramBareSchema(Parameter p) {
            if (p instanceof SingleParam sp)    return typeToSchema(sp.type());
            if (p instanceof Flag)               return new BooleanSchema();
            if (p instanceof ListParam lp)       return listSchema(lp);
            if (p instanceof PositionalParam pp) return typeToSchema(pp.type());
            return new StringSchema();
        }

        /** A list parameter: an array of its items, with its size, {@code acceptSingle} and {@code split}. */
        private Schema<?> listSchema(ListParam lp) {
            ArraySchema s = new ArraySchema().items(typeToSchema(lp.itemType()));
            if (lp.minSize() > 0) s.minItems(lp.minSize());
            if (lp.maxSize() != null) s.maxItems(lp.maxSize());
            if (!lp.acceptSingle()) {
                if (lp.split() != null) s.addExtension(JsonSchemas.SPLIT_EXTENSION, lp.split());
                return s;
            }
            Schema<?> single = acceptingSingle(s, typeToSchema(lp.itemType()), lp.minSize());
            if (lp.split() != null) single.addExtension(JsonSchemas.SPLIT_EXTENSION, lp.split());
            return single;
        }

        private RequestBody toRequestBody(Parameter p) {
            Schema<?> schema = switch (p) {
                case SingleParam   sp -> typeToSchema(sp.type());
                case ListParam     lp -> listSchema(lp);
                case Flag          ignored -> new BooleanSchema();
                default                    -> new ObjectSchema();
            };
            if (p.defaultValue() != null) withDefault(schema, p.defaultValue());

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
            ApiResponse response = new ApiResponse().description("Success").content(content);
            if (result.textView() != null) response.addExtension(TEXT_VIEW_EXTENSION, textViewToMap(result.textView()));
            return response;
        }

        /** A JSON-shaped map, as {@link ErrorResponses} writes them, as a swagger model object. */
        private static <T> T toOas(Map<String, Object> map, Class<T> type) {
            return Json31.mapper().convertValue(map, type);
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

        /** {@code anyOf: [array, item]}, as {@link JsonSchemas} writes an array that takes a single item too. */
        private Schema<?> acceptingSingle(ArraySchema array, Schema<?> item, int minItems) {
            if (minItems > 1) {
                array.addExtension(JsonSchemas.ACCEPT_SINGLE_EXTENSION, true);
                return array;
            }
            Schema<Object> s = new Schema<>();
            s.anyOf(List.of(array, item));
            s.addExtension(JsonSchemas.ACCEPT_SINGLE_EXTENSION, true);
            return s;
        }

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
                else if (st.notBlank())     s.pattern(JsonSchemas.NOT_BLANK_PATTERN);
                if (st.notBlank()) s.addExtension(JsonSchemas.NOT_BLANK_EXTENSION, true);
                if (st.patternDescription() != null)
                    s.addExtension(JsonSchemas.PATTERN_DESCRIPTION_EXTENSION, st.patternDescription());
                if (st.format()     != null) s.format(st.format());
                if (Enums.acceptsMore(st)) {
                    // the canonical values in an enum of their own, and what else the server accepts
                    Schema<Object> canonical = new Schema<>();
                    canonical.setEnum(new ArrayList<>(st.enumValues()));
                    Schema<Object> others = new Schema<>();
                    if (st.enumCaseInsensitive()) others.pattern(Enums.anyCasePattern(st));
                    else others.setEnum(new ArrayList<>(Enums.otherSpellings(st)));
                    s.anyOf(List.of(canonical, others));
                } else if (!st.enumValues().isEmpty()) s.setEnum(st.enumValues());
                if (st.enumCaseInsensitive()) s.addExtension(JsonSchemas.ENUM_CASE_INSENSITIVE_EXTENSION, true);
                if (!st.enumSynonyms().isEmpty()) s.addExtension(JsonSchemas.ENUM_SYNONYMS_EXTENSION, st.enumSynonyms());
                if (st.enumOptionalPrefix() != null)
                    s.addExtension(JsonSchemas.ENUM_OPTIONAL_PREFIX_EXTENSION, st.enumOptionalPrefix());
                if (!st.enumOptionalPrefixValues().isEmpty())
                    s.addExtension(JsonSchemas.ENUM_OPTIONAL_PREFIX_VALUES_EXTENSION, new ArrayList<>(st.enumOptionalPrefixValues()));
                if (st.defaultValue() != null) s.setDefault(st.defaultValue());
                return s;
            }
            if (type instanceof IntegerType it) {
                IntegerSchema s = new IntegerSchema().format("int64");
                Long imin = it.minValue(), imax = it.maxValue();
                if (imin != null && it.minExclusive()) s.exclusiveMinimumValue(BigDecimal.valueOf(imin));
                else if (imin != null) s.minimum(BigDecimal.valueOf(imin));
                if (imax != null && it.maxExclusive()) s.exclusiveMaximumValue(BigDecimal.valueOf(imax));
                else if (imax != null) s.maximum(BigDecimal.valueOf(imax));
                if (!it.enumValues().isEmpty()) s.setEnum(it.enumValues().stream().map(n -> (Number) n).toList());
                if (it.defaultValue() != null) s.setDefault(it.defaultValue());
                return s;
            }
            if (type instanceof NumberType nt) {
                NumberSchema s = new NumberSchema();
                Double nmin = nt.minValue(), nmax = nt.maxValue();
                if (nmin != null && nt.minExclusive()) s.exclusiveMinimumValue(BigDecimal.valueOf(nmin));
                else if (nmin != null) s.minimum(BigDecimal.valueOf(nmin));
                if (nmax != null && nt.maxExclusive()) s.exclusiveMaximumValue(BigDecimal.valueOf(nmax));
                else if (nmax != null) s.maximum(BigDecimal.valueOf(nmax));
                if (!nt.enumValues().isEmpty()) s.setEnum(nt.enumValues().stream().map(BigDecimal::valueOf).toList());
                if (nt.defaultValue() != null) s.setDefault(BigDecimal.valueOf(nt.defaultValue()));
                return s;
            }
            if (type instanceof BooleanType bt) {
                BooleanSchema s = new BooleanSchema();
                if (bt.defaultValue() != null) s.setDefault(bt.defaultValue());
                return s;
            }
            if (type instanceof ArrayType at) {
                ArraySchema s = new ArraySchema().items(typeToSchema(at.items()));
                if (at.minItems() > 0)      s.minItems(at.minItems());
                if (at.maxItems() != null)  s.maxItems(at.maxItems());
                if (at.acceptSingle()) return acceptingSingle(s, typeToSchema(at.items()), at.minItems());
                return s;
            }
            if (type instanceof ObjectType ot) {
                ObjectSchema s = new ObjectSchema();
                ot.properties().forEach((k, v) -> s.addProperty(k, typeToSchema(v)));
                if (!ot.required().isEmpty()) s.required(ot.required());
                if (ot.additionalProperties() != null) s.additionalProperties(ot.additionalProperties());
                return s;
            }
            if (type instanceof BlobType || type instanceof StreamInType || type instanceof StreamOutType)
                return new BinarySchema();
            if (type instanceof SecretType) return new PasswordSchema();
            if (type instanceof AnyType) return new Schema<>();   // {}: any JSON value
            return new StringSchema();
        }

        // ── Helpers ───────────────────────────────────────────────────────────

        private static boolean isBodyBound(Parameter p) {
            return effectiveBinding(p) == ParameterBinding.BODY;
        }

        private static ParameterBinding effectiveBinding(Parameter p) {
            return HttpPaths.bindingOf(p);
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
