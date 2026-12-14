package com.calpano.uniapi.io;

import com.calpano.uniapi.model.AuthBuilder;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.HttpPaths;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.ParamBuilder;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.auth.*;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.*;
import io.swagger.parser.OpenAPIParser;
import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.tags.Tag;
import io.swagger.v3.parser.OpenAPIV3Parser;
import io.swagger.v3.parser.core.models.ParseOptions;
import io.swagger.v3.parser.core.models.SwaggerParseResult;
import io.swagger.v3.parser.util.RemoteUrl;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Imports an OpenAPI specification (Swagger 2.0, OpenAPI 3.0, 3.1 and 3.2) into the {@link ApiDefinition} model.
 * <p>
 * Mapping summary:
 * <ul>
 *   <li>{@code info.title / version / description} → {@link ApiDefinition}</li>
 *   <li>Each {@code path + method} → {@link Operation}; grouped by first tag → {@link OperationGroup};
 *       a tag with {@code x-uniapi-parent} → a nested group</li>
 *   <li>Path/query/header/cookie parameters → {@link SingleParam} with matching {@link ParameterBinding}</li>
 *   <li>Request body → {@code body} {@link SingleParam} with {@link ParameterBinding#BODY}</li>
 *   <li>2xx response → {@link OperationResult}; 4xx/5xx → {@link OperationError} with {@link ErrorCategory},
 *       its code from the {@code code} enum of its schema where there is exactly one, else {@code HTTP_nnn}</li>
 *   <li>API errors ({@link ApiDefinition#errors()}): the codes in {@code x-uniapi-errors}; without it, each
 *       {@code components/responses} entry with a 4xx/5xx status that every operation refers to</li>
 *   <li>Security schemes → {@link AuthScheme} subtypes; added as API-level defaults</li>
 *   <li>JSON Schema types → {@link ParameterType} hierarchy; {@code components/schemas} → named types
 *       ({@link ApiDefinition#types()}), and each schema {@code $ref} → a {@link TypeRef}</li>
 * </ul>
 */
public class OpenApiImporter {

    // ── Entry points ──────────────────────────────────────────────────────────

    /** Parses an OpenAPI file from disk (YAML or JSON), resolving all {@code $ref}s. */
    public static ApiDefinition fromFile(Path path) {
        return fromFile(path, ImportOptions.DEFAULT);
    }

    /** Parses an OpenAPI file from disk (YAML or JSON) as {@code options} allow. */
    public static ApiDefinition fromFile(Path path, ImportOptions options) {
        return convert(parseFile(path, null), options);
    }

    /**
     * The swagger-parser model of an OpenAPI file, a 3.2 document through the shim below; a bare
     * {@code OpenAPIParser} gives {@code null} for 3.2, after trying Swagger 2.0 and 1.2 and logging an error.
     * {@code resolve} {@code null} parses as {@link #fromFile} does, resolving only for external refs.
     */
    static OpenAPI parseFile(Path path, @Nullable Boolean resolve) {
        String location = path.toUri().toString();
        String content;
        try {
            content = Files.readString(path);
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read OpenAPI spec " + path, e);
        }
        ParseOptions opts = resolve == null ? parseOptions(content) : parseOptions(resolve);
        if (isOpenApi32(content)) return requireParsed(parseAs31(content, location, opts));
        return requireParsed(new OpenAPIParser().readLocation(location, null, opts));
    }

    /** Parses an OpenAPI document from a URL string, resolving all {@code $ref}s. */
    public static ApiDefinition fromUrl(String url) {
        return fromUrl(url, ImportOptions.DEFAULT);
    }

    /** Parses an OpenAPI document from a URL string as {@code options} allow. */
    public static ApiDefinition fromUrl(String url, ImportOptions options) {
        // The text decides how to parse (3.2, external refs); the parser fetches it again itself,
        // so that it resolves relative $refs against the url
        String content;
        try {
            content = RemoteUrl.urlToString(url, null);
        } catch (Exception e) {
            content = null;
        }
        if (content != null && isOpenApi32(content)) return convert(requireParsed(parseAs31(content, url, parseOptions(content))), options);
        ParseOptions opts = content != null ? parseOptions(content) : parseOptions(true);
        return convert(requireParsed(new OpenAPIParser().readLocation(url, null, opts)), options);
    }

    /** Parses an OpenAPI document from a raw YAML/JSON string, resolving all {@code $ref}s. */
    public static ApiDefinition fromString(String content) {
        return fromString(content, ImportOptions.DEFAULT);
    }

    /** Parses an OpenAPI document from a raw YAML/JSON string as {@code options} allow. */
    public static ApiDefinition fromString(String content, ImportOptions options) {
        if (isOpenApi32(content)) return convert(requireParsed(parseAs31(content, null, parseOptions(content))), options);
        return convert(requireParsed(new OpenAPIParser().readContents(content, null, parseOptions(content))), options);
    }

    // ── OpenAPI 3.2 shim ──────────────────────────────────────────────────────
    //
    // No swagger-parser release reads OpenAPI 3.2 yet (2.1.49; see swagger-api/swagger-parser#2248).
    // Until one does, a 3.2 document is parsed as 3.1, the same routing upstream PR #2401 proposes.
    // This works because 3.2 is a compatible superset of 3.1. Features new in 3.2 (the QUERY method,
    // additionalOperations, itemSchema, …) are not imported. Remove this shim once swagger-parser
    // supports 3.2.

    /** Top-level {@code openapi: 3.2.x} in YAML. */
    private static final Pattern YAML_OAS_32 =
            Pattern.compile("(?m)^openapi[ \\t]*:[ \\t]*[\"']?(3\\.2\\.\\d+)[\"']?[ \\t]*(?:#.*)?$");
    /** {@code "openapi": "3.2.x"} in JSON. */
    private static final Pattern JSON_OAS_32 = Pattern.compile("\"openapi\"\\s*:\\s*\"(3\\.2\\.\\d+)\"");
    private static final String OAS_31 = "3.1.1";

    static boolean isOpenApi32(String content) {
        return versionMatcher(content).find();
    }

    private static Matcher versionMatcher(String content) {
        return (content.stripLeading().startsWith("{") ? JSON_OAS_32 : YAML_OAS_32).matcher(content);
    }

    /** Parses a 3.2 document as 3.1, resolving relative {@code $ref}s against {@code location}. */
    private static SwaggerParseResult parseAs31(String content, @Nullable String location, ParseOptions opts) {
        Matcher m = versionMatcher(content);
        if (!m.find()) throw new IllegalArgumentException("Not an OpenAPI 3.2 document");
        String as31 = content.substring(0, m.start(1)) + OAS_31 + content.substring(m.end(1));
        return new OpenAPIV3Parser().readContents(as31, null, opts, location);
    }

    // ── Core conversion ───────────────────────────────────────────────────────

    private static ApiDefinition convert(OpenAPI openAPI, ImportOptions options) {
        String name    = openAPI.getInfo() != null ? nvl(openAPI.getInfo().getTitle(),   "unnamed") : "unnamed";
        String version = openAPI.getInfo() != null ? nvl(openAPI.getInfo().getVersion(), "1.0")     : "1.0";

        ModelBuilder.ApiDefinitionBuilder api = ModelBuilder.api(name, version);
        if (openAPI.getInfo() != null && openAPI.getInfo().getDescription() != null)
            api.description(openAPI.getInfo().getDescription());
        importInfoAndServers(openAPI, api);
        Ctx ctx = new Ctx(openAPI.getComponents() != null ? openAPI.getComponents() : new Components(), api, options);
        importApiErrors(openAPI, ctx);
        importApiParams(openAPI, ctx);
        if (openAPI.getExtensions() != null
                && openAPI.getExtensions().get(OpenApiExporter.VALIDATION_EXTENSION) instanceof String mode) {
            try {
                api.validation(com.calpano.uniapi.validation.Validation.valueOf(mode.strip().toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException unknown) {
                // a mode this version does not know: not said
            }
        }

        // Security schemes → API-level auth defaults
        if (ctx.components.getSecuritySchemes() != null) {
            ctx.components.getSecuritySchemes().forEach((id, scheme) -> {
                AuthScheme auth = convertSecurityScheme(scheme);
                if (auth != null) api.auth(auth);
            });
        }

        // Operations grouped by first tag
        Map<String, ModelBuilder.OperationGroupBuilder> groups = new LinkedHashMap<>();
        List<Operation> ungrouped = new ArrayList<>();

        if (openAPI.getPaths() != null) {
            openAPI.getPaths().forEach((path, item) -> {
                PathItem pathItem = ctx.deref(item);
                pathItem.readOperationsMap().forEach((method, op) -> {
                    Operation converted = convertOperation(ctx, path, method.name(), op, pathItem);
                    List<String> tags = op.getTags();
                    if (tags != null && !tags.isEmpty()) {
                        groups.computeIfAbsent(tags.get(0), ModelBuilder::group).operation(converted);
                    } else {
                        ungrouped.add(converted);
                    }
                });
            });
        }

        // Every named schema becomes a named type, used or not, in the order of the document
        // but the error body that uni-api's own export adds
        if (ctx.components.getSchemas() != null)
            ctx.components.getSchemas().forEach((schemaName, schema) -> {
                if (!isErrorSchema(schema)) ctx.register(schemaName);
            });

        buildGroupTree(openAPI.getTags(), groups).forEach(api::group);
        ungrouped.forEach(api::operation);
        return api.build();
    }

    private static void importInfoAndServers(OpenAPI openAPI, ModelBuilder.ApiDefinitionBuilder api) {
        io.swagger.v3.oas.models.info.Info info = openAPI.getInfo();
        if (info != null && info.getContact() != null) {
            var c = info.getContact();
            if (c.getName() != null || c.getUrl() != null || c.getEmail() != null)
                api.contact(new ContactInfo(c.getName(), c.getUrl(), c.getEmail()));
        }
        if (info != null && info.getLicense() != null && info.getLicense().getName() != null
                && !info.getLicense().getName().isBlank()) {
            var l = info.getLicense();
            api.license(new LicenseInfo(l.getName(), l.getIdentifier(), l.getUrl()));
        }
        if (openAPI.getServers() != null) {
            for (var s : openAPI.getServers()) {
                // swagger-parser adds "/" when a document declares no servers
                if (s.getUrl() == null || s.getUrl().isBlank()) continue;
                if ("/".equals(s.getUrl()) && s.getDescription() == null && openAPI.getServers().size() == 1) continue;
                api.server(new ServerInfo(s.getUrl(), s.getDescription()));
            }
        }
    }

    /**
     * Turns the tag → operations map into groups. A tag whose {@code x-uniapi-parent} names another
     * tag becomes a nested group of that tag's group, as written by {@link OpenApiExporter}; tag
     * descriptions become group descriptions. Returns the top-level groups, in tag order.
     */
    private static List<OperationGroup> buildGroupTree(
            @Nullable List<Tag> tags, Map<String, ModelBuilder.OperationGroupBuilder> byTag) {
        Map<String, String> parentOf = new LinkedHashMap<>();
        Map<String, String> description = new HashMap<>();
        List<String> order = new ArrayList<>();
        if (tags != null) {
            for (Tag tag : tags) {
                if (tag.getName() == null) continue;
                order.add(tag.getName());
                if (tag.getDescription() != null) description.put(tag.getName(), tag.getDescription());
                Object parent = tag.getExtensions() != null
                        ? tag.getExtensions().get(OpenApiExporter.PARENT_TAG_EXTENSION) : null;
                if (parent instanceof String p && !p.equals(tag.getName())) parentOf.put(tag.getName(), p);
            }
        }
        byTag.keySet().stream().filter(t -> !order.contains(t)).forEach(order::add);

        // Keep only parents that exist and do not lead back into a cycle
        Set<String> known = new HashSet<>(order);
        parentOf.keySet().removeIf(t -> !known.contains(parentOf.get(t)) || leadsToCycle(t, parentOf));

        // A tag is a group if it has operations or a descendant that has
        Set<String> used = new HashSet<>();
        for (String t : byTag.keySet())
            for (String a = t; a != null && used.add(a); a = parentOf.get(a)) { }

        Map<String, List<String>> children = new LinkedHashMap<>();
        for (String t : order)
            if (used.contains(t) && parentOf.containsKey(t))
                children.computeIfAbsent(parentOf.get(t), k -> new ArrayList<>()).add(t);

        List<OperationGroup> roots = new ArrayList<>();
        for (String t : order)
            if (used.contains(t) && !parentOf.containsKey(t))
                roots.add(buildGroup(t, byTag, children, parentOf, description));
        return roots;
    }

    private static boolean leadsToCycle(String tag, Map<String, String> parentOf) {
        Set<String> seen = new HashSet<>();
        for (String t = tag; t != null; t = parentOf.get(t)) if (!seen.add(t)) return true;
        return false;
    }

    private static OperationGroup buildGroup(String tag, Map<String, ModelBuilder.OperationGroupBuilder> byTag,
                                             Map<String, List<String>> children, Map<String, String> parentOf,
                                             Map<String, String> description) {
        String parent = parentOf.get(tag);
        // the exporter qualifies a clashing nested name as parent/name
        String name = parent != null && tag.startsWith(parent + "/") ? tag.substring(parent.length() + 1) : tag;
        ModelBuilder.OperationGroupBuilder b = byTag.get(tag);
        if (b == null || !name.equals(tag)) {
            ModelBuilder.OperationGroupBuilder renamed = ModelBuilder.group(name);
            if (b != null) b.build().operations().forEach(renamed::operation);
            b = renamed;
        }
        if (description.containsKey(tag)) b.description(description.get(tag));
        for (String child : children.getOrDefault(tag, List.of()))
            b.nested(buildGroup(child, byTag, children, parentOf, description));
        return b.build();
    }

    /**
     * State of one import. {@code $ref}s to schemas become {@link TypeRef}s; every referenced schema is
     * converted once and registered as a named type. References to parameters, request bodies,
     * responses and path items are looked up in {@code components} and inlined.
     */
    private static final class Ctx {
        final Components components;
        final ModelBuilder.ApiDefinitionBuilder api;
        /** Schema names registered, or being converted right now (so recursion stops at the reference). */
        final Set<String> named = new HashSet<>();
        final ImportOptions options;
        /** Whether the document lists its API errors in {@code x-uniapi-errors}, as uni-api writes it. */
        boolean fromUniApi;
        /** {@code components/responses} name → the API error it declares. */
        final Map<String, OperationError> apiErrorByComponent = new LinkedHashMap<>();
        /** Code → API error. */
        final Map<String, OperationError> apiErrorByCode = new LinkedHashMap<>();
        /** Names of the API-wide parameters, from {@code x-uniapi-params}. */
        final Set<String> apiParams = new LinkedHashSet<>();

        Ctx(Components components, ModelBuilder.ApiDefinitionBuilder api, ImportOptions options) {
            this.components = components;
            this.api = api;
            this.options = options;
        }

        /** Registers the component schema {@code name} as a named type; false if there is no such schema. */
        boolean register(String name) {
            if (named.contains(name)) return true;
            Schema<?> schema = components.getSchemas() != null ? components.getSchemas().get(name) : null;
            if (schema == null) return false;
            named.add(name);
            api.type(name, schemaToType(this, schema));
            return true;
        }

        @Nullable Schema<?> schema(String ref) {
            return components.getSchemas() != null ? components.getSchemas().get(refName(ref)) : null;
        }

        io.swagger.v3.oas.models.parameters.Parameter deref(io.swagger.v3.oas.models.parameters.Parameter p) {
            return follow(p, io.swagger.v3.oas.models.parameters.Parameter::get$ref, components.getParameters());
        }

        RequestBody deref(RequestBody rb) {
            return follow(rb, RequestBody::get$ref, components.getRequestBodies());
        }

        ApiResponse deref(ApiResponse r) {
            return follow(r, ApiResponse::get$ref, components.getResponses());
        }

        PathItem deref(PathItem item) {
            return follow(item, PathItem::get$ref, components.getPathItems());
        }

        /** Follows local {@code $ref}s through {@code table}; stops at a reference it cannot follow. */
        private static <T> T follow(T value, java.util.function.Function<T, @Nullable String> ref,
                                    @Nullable Map<String, T> table) {
            T current = value;
            Set<String> seen = new HashSet<>();
            while (ref.apply(current) != null && table != null) {
                String name = refName(ref.apply(current));
                T next = table.get(name);
                if (next == null || !seen.add(name)) break;
                current = next;
            }
            return current;
        }
    }

    /**
     * Last segment of a local {@code $ref} such as {@code #/components/schemas/Pet}, unescaped
     * per JSON Pointer ({@code ~1} → {@code /}, {@code ~0} → {@code ~}) and URL decoding.
     */
    static String refName(String ref) {
        String last = ref.substring(ref.lastIndexOf('/') + 1);
        last = java.net.URLDecoder.decode(last.replace("+", "%2B"), java.nio.charset.StandardCharsets.UTF_8);
        return last.replace("~1", "/").replace("~0", "~");
    }

    // ── Operation conversion ──────────────────────────────────────────────────

    private static Operation convertOperation(
            Ctx ctx, String path, String httpMethodName,
            io.swagger.v3.oas.models.Operation op, PathItem pathItem) {

        String name = op.getOperationId() != null ? op.getOperationId()
                : httpMethodName.toLowerCase(Locale.ROOT) + pathToName(path);

        ModelBuilder.OperationBuilder builder = ModelBuilder.operation(name);

        String desc = op.getDescription() != null ? op.getDescription() : op.getSummary();
        if (desc != null) builder.description(desc);
        builder.httpMethod(toHttpMethod(httpMethodName));
        builder.path(path);
        if (Boolean.TRUE.equals(op.getDeprecated())) builder.deprecated();
        Map<String, Object> extensions = op.getExtensions() != null ? op.getExtensions() : Map.of();
        if (extensions.get(OpenApiExporter.EFFECT_EXTENSION) instanceof String effect) {
            try {
                builder.effect(com.calpano.uniapi.model.core.Effect.valueOf(effect.toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException unknown) {
                // another tool's value: the method says what it can
            }
        }
        if (extensions.get(OpenApiExporter.IDEMPOTENT_EXTENSION) instanceof Boolean idempotent)
            builder.idempotent(idempotent);
        if (extensions.get(OpenApiExporter.CONFIRMATION_EXTENSION) instanceof String confirmation)
            builder.confirmation(confirmation);

        // Parameters: merge path-level + operation-level (operation wins on name clash); a reference to an
        // API-wide parameter is not one of the operation's own
        Map<String, io.swagger.v3.oas.models.parameters.Parameter> paramMap = new LinkedHashMap<>();
        Set<String> apiParamsTaken = new HashSet<>();
        List<io.swagger.v3.oas.models.parameters.Parameter> raw = new ArrayList<>();
        if (pathItem.getParameters() != null) raw.addAll(pathItem.getParameters());
        if (op.getParameters() != null) raw.addAll(op.getParameters());
        for (io.swagger.v3.oas.models.parameters.Parameter r : raw) {
            if (r.get$ref() != null && r.get$ref().startsWith(OpenApiExporter.PARAMETER_REF_PREFIX)
                    && ctx.apiParams.contains(refName(r.get$ref()))) {
                apiParamsTaken.add(refName(r.get$ref()));
                continue;
            }
            io.swagger.v3.oas.models.parameters.Parameter p = ctx.deref(r);
            if (p.getName() != null) paramMap.put(p.getName(), p);
        }
        paramMap.values().stream().map(p -> convertParameter(ctx, p))
                .filter(Objects::nonNull).forEach(builder::param);
        for (String apiParam : ctx.apiParams)
            if (!apiParamsTaken.contains(apiParam) && !paramMap.containsKey(apiParam)) builder.withoutParam(apiParam);
        if (ctx.options.addsMissingPathParameters()) {
            // Only on request: the document is wrong, and the caller has said to fix it this way
            Set<String> declared = new HashSet<>();
            paramMap.values().forEach(p -> { if ("path".equals(p.getIn())) declared.add(p.getName()); });
            for (String v : HttpPaths.variables(path))
                if (!declared.contains(v))
                    builder.param(ParamBuilder.single(v, ParamBuilder.stringType().build())
                            .binding(ParameterBinding.PATH).required(true).build());
        }

        // Request body
        if (op.getRequestBody() != null) {
            Parameter bodyParam = convertRequestBody(ctx, ctx.deref(op.getRequestBody()));
            if (bodyParam != null) builder.param(bodyParam);
        }

        // Responses
        if (ctx.fromUniApi) {
            // an API error that the operation's responses do not mention, uni-api's export left out for it
            Set<String> mentioned = new HashSet<>();
            if (op.getResponses() != null)
                op.getResponses().forEach((statusCode, r) -> {
                    if (r.get$ref() != null && ctx.apiErrorByComponent.containsKey(refName(r.get$ref())))
                        mentioned.add(ctx.apiErrorByComponent.get(refName(r.get$ref())).code());
                    mentioned.addAll(codesOf(ctx.deref(r)));
                });
            for (String code : ctx.apiErrorByCode.keySet())
                if (!mentioned.contains(code)) builder.withoutError(code);
        }
        if (op.getResponses() != null) {
            Set<String> codes = new HashSet<>();
            op.getResponses().forEach((statusCode, r) -> {
                if ("default".equals(statusCode)) return;
                ApiResponse response = ctx.deref(r);
                try {
                    int code = Integer.parseInt(statusCode);
                    if (code >= 200 && code < 300) {
                        OperationResult result = convertSuccessResponse(ctx, response);
                        if (result != null) builder.result(result);
                    } else if (!inheritsError(ctx, r)) {
                        convertErrorResponse(ctx, code, response, codes).forEach(builder::error);
                    }
                } catch (NumberFormatException ignored) {}
            });
        }

        return builder.build();
    }

    // ── Parameter conversion ──────────────────────────────────────────────────

    private static @Nullable Parameter convertParameter(Ctx ctx, io.swagger.v3.oas.models.parameters.Parameter p) {
        if (p.getName() == null) return null;

        ParameterType type = p.getSchema() != null ? schemaToType(ctx, p.getSchema())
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
        paramDefault(p.getSchema(), type, b);
        return b.build();
    }

    private static @Nullable Parameter convertRequestBody(Ctx ctx, RequestBody rb) {
        if (rb.getContent() == null || rb.getContent().isEmpty()) return null;

        Map.Entry<String, MediaType> first = rb.getContent().entrySet().iterator().next();
        Schema<?> schema = first.getValue().getSchema();
        ParameterType type = schema != null ? schemaToType(ctx, schema) : ParamBuilder.objectType().build();

        ParamBuilder.SingleParamBuilder b = ParamBuilder.single("body", type)
                .binding(ParameterBinding.BODY)
                .required(Boolean.TRUE.equals(rb.getRequired()));
        if (rb.getDescription() != null) b.description(rb.getDescription());
        paramDefault(schema, type, b);
        return b.build();
    }

    /**
     * The {@code default} of a parameter's schema where its type does not keep it (an array, an object, a
     * reference): the parameter's own default. A scalar type keeps its default itself.
     */
    private static void paramDefault(@Nullable Schema<?> schema, ParameterType type, ParamBuilder.SingleParamBuilder b) {
        if (schema == null || schema.getDefault() == null || type.defaultValue() != null) return;
        Object value = jsonValue(schema.getDefault());
        if (value != null) b.defaultValue(value);
    }

    /** A schema's {@code default} as a plain JSON value: {@code List}, {@code Map}, number, string, boolean. */
    private static @Nullable Object jsonValue(@Nullable Object value) {
        if (value == null) return null;
        try {
            return io.swagger.v3.core.util.Json.mapper().convertValue(value, Object.class);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ── Response conversion ───────────────────────────────────────────────────

    /** The {@code x-uniapi-text-view} of a response; null if absent or not understood. */
    private static @Nullable TextView textViewOf(@Nullable Object ext) {
        if (!(ext instanceof Map<?, ?> m) || !(m.get("kind") instanceof String kind)) return null;
        TextView.Kind k;
        try {
            k = TextView.Kind.valueOf(kind.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return null;
        }
        List<String> columns = new ArrayList<>();
        if (m.get("columns") instanceof List<?> l) for (Object o : l) columns.add(String.valueOf(o));
        return new TextView(k, m.get("path") instanceof String p ? p : null, columns);
    }

    private static @Nullable OperationResult convertSuccessResponse(Ctx ctx, ApiResponse response) {
        if (response.getContent() == null || response.getContent().isEmpty()) return null;

        Map.Entry<String, MediaType> first = response.getContent().entrySet().iterator().next();
        String contentType = Formats.normalize(first.getKey());
        Schema<?> schema = first.getValue().getSchema();
        ParameterType type = schema != null ? schemaToType(ctx, schema) : ParamBuilder.stringType().build();

        boolean streaming = OpenApiExporter.STREAM_TYPES.contains(contentType);
        ModelBuilder.OperationResultBuilder b = ModelBuilder.result(type).streaming(streaming);
        TextView view = response.getExtensions() == null ? null
                : textViewOf(response.getExtensions().get(OpenApiExporter.TEXT_VIEW_EXTENSION));
        if (view != null) b.textView(view);

        // One format per media type. JSON and YAML of the result type itself are rendered by uni-api;
        // every other one, CSV included, is what the server behind the spec writes, with its own schema
        Set<String> names = new HashSet<>(), mediaTypes = new HashSet<>();
        for (Map.Entry<String, MediaType> e : response.getContent().entrySet()) {
            String mt = Formats.normalize(e.getKey());
            if (!mt.matches("[\\w.+-]+/[\\w.+-]+") || !mediaTypes.add(mt)) continue;   // */*, duplicates
            Schema<?> s = e.getValue().getSchema();
            ParameterType own = s != null ? schemaToType(ctx, s) : null;
            boolean sameType = own == null || own.equals(type);
            Formats.Rendering rendering = Formats.renderingOf(mt);
            String name = uniqueName(Formats.nameOf(mt), names);
            if (sameType && !(type instanceof BinaryType)
                    && (rendering == Formats.Rendering.JSON || rendering == Formats.Rendering.YAML))
                b.format(Formats.rendered(mt, name));
            else
                b.format(Formats.produced(mt, name, sameType ? null : own));
        }
        return b.build();
    }

    private static String uniqueName(String name, Set<String> taken) {
        String n = name;
        for (int i = 2; !taken.add(n); i++) n = name + "-" + i;
        return n;
    }

    // ── Errors ────────────────────────────────────────────────────────────────

    /**
     * The API errors: the codes in {@code x-uniapi-errors}, each declared by the component response of
     * that name; without it, each component response with a 4xx or 5xx status that every operation refers
     * to, always with that status. Registers them with {@code ctx.api}.
     */
    private static void importApiErrors(OpenAPI openAPI, Ctx ctx) {
        Map<String, ApiResponse> components = ctx.components.getResponses() != null
                ? ctx.components.getResponses() : Map.of();
        // which operations refer to which component response, at which status
        Map<String, Set<String>> statusesOf = new HashMap<>();
        Map<String, Integer> operationsReferring = new HashMap<>();
        Map<String, Integer> statusOfCode = new HashMap<>();
        int operations = 0;
        if (openAPI.getPaths() != null) {
            for (PathItem item : openAPI.getPaths().values()) {
                for (io.swagger.v3.oas.models.Operation op : ctx.deref(item).readOperations()) {
                    operations++;
                    if (op.getResponses() == null) continue;
                    Set<String> referred = new HashSet<>();
                    op.getResponses().forEach((status, r) -> {
                        if (r.get$ref() != null) {
                            String name = refName(r.get$ref());
                            statusesOf.computeIfAbsent(name, k -> new HashSet<>()).add(status);
                            referred.add(name);
                            // a merged response of several codes, as uni-api's export shares them
                            List<String> merged = codesOf(ctx.deref(r));
                            if (merged.size() > 1 && status.matches("\\d{3}"))
                                for (String code : merged) statusOfCode.putIfAbsent(code, Integer.parseInt(status));
                        } else if (status.matches("\\d{3}")) {
                            for (String code : codesOf(r)) statusOfCode.putIfAbsent(code, Integer.parseInt(status));
                        }
                    });
                    referred.forEach(name -> operationsReferring.merge(name, 1, Integer::sum));
                }
            }
        }

        Object listed = openAPI.getExtensions() != null
                ? openAPI.getExtensions().get(ErrorResponses.API_ERRORS_EXTENSION) : null;
        if (listed instanceof List<?> codes) {
            ctx.fromUniApi = true;
            for (Object o : codes) {
                if (!(o instanceof String code) || !components.containsKey(code)) continue;
                ApiResponse response = ctx.deref(components.get(code));
                OperationError standard = StandardErrors.byCode(code);
                Set<String> referredAt = statusesOf.getOrDefault(code, Set.of());
                int status = standard != null ? standard.resolvedHttpStatus()
                        : referredAt.size() == 1 && referredAt.iterator().next().matches("\\d{3}")
                                ? Integer.parseInt(referredAt.iterator().next())
                                : statusOfCode.getOrDefault(code, 500);
                addApiError(ctx, code, code, status, response);
            }
            return;
        }
        if (operations == 0) return;
        for (Map.Entry<String, ApiResponse> c : components.entrySet()) {
            Set<String> statuses = statusesOf.getOrDefault(c.getKey(), Set.of());
            if (operationsReferring.getOrDefault(c.getKey(), 0) != operations || statuses.size() != 1) continue;
            String statusKey = statuses.iterator().next();
            if (!statusKey.matches("[45]\\d\\d")) continue;
            int status = Integer.parseInt(statusKey);
            ApiResponse response = ctx.deref(c.getValue());
            String code = codeOf(codesOf(response), status, ctx.apiErrorByCode.keySet());
            if (code == null) continue;
            addApiError(ctx, c.getKey(), code, status, response);
        }
    }

    /** The API-wide parameters: the names in {@code x-uniapi-params}, each from {@code components/parameters}. */
    private static void importApiParams(OpenAPI openAPI, Ctx ctx) {
        Object listed = openAPI.getExtensions() != null
                ? openAPI.getExtensions().get(OpenApiExporter.API_PARAMS_EXTENSION) : null;
        if (!(listed instanceof List<?> names) || ctx.components.getParameters() == null) return;
        for (Object o : names) {
            if (!(o instanceof String name)) continue;
            var component = ctx.components.getParameters().get(name);
            if (component == null) continue;
            Parameter p = convertParameter(ctx, ctx.deref(component));
            if (p == null) continue;
            ctx.apiParams.add(name);
            ctx.api.param(p);
        }
    }

    private static void addApiError(Ctx ctx, String component, String code, int status, ApiResponse response) {
        OperationError error = error(code, nvl(response.getDescription(), "HTTP " + status), status);
        ctx.apiErrorByComponent.put(component, error);
        ctx.apiErrorByCode.put(code, error);
        ctx.api.error(error);
    }

    /** A {@code $ref} to a response that declares an API error, or, in uni-api's own export, a standard one. */
    private static boolean inheritsError(Ctx ctx, ApiResponse raw) {
        if (raw.get$ref() == null) return false;
        String name = refName(raw.get$ref());
        return ctx.apiErrorByComponent.containsKey(name) || ctx.fromUniApi && StandardErrors.isStandard(name);
    }

    /**
     * The errors of one response: one per code of its {@code code} enum, else one {@code HTTP_nnn}. A code
     * whose API or standard error says the same is left out: the operation has it anyway.
     *
     * @param used the codes the operation has so far; a code is not used twice
     */
    private static List<OperationError> convertErrorResponse(Ctx ctx, int status, ApiResponse response, Set<String> used) {
        String description = nvl(response.getDescription(), "HTTP " + status);
        List<String> codes = codesOf(response);
        Map<String, String> messages = codes.size() > 1 ? ErrorResponses.parseMerged(description, codes) : Map.of();
        List<OperationError> errors = new ArrayList<>();
        for (String c : codes.isEmpty() ? List.of("HTTP_" + status) : codes) {
            String message = messages.getOrDefault(c, description);
            OperationError inherited = ctx.apiErrorByCode.containsKey(c) ? ctx.apiErrorByCode.get(c) : StandardErrors.byCode(c);
            if (inherited != null && inherited.resolvedHttpStatus() == status && inherited.message().equals(message)) continue;
            String code = codeOf(List.of(c), status, used);
            if (code == null) continue;
            used.add(code);
            errors.add(error(code, message, status));
            if (codes.size() == 1 || codes.isEmpty()) break;
        }
        return errors;
    }

    /**
     * The code for an error of this status: the only one of {@code codes}, unless taken, or a standard code
     * with another status; else {@code HTTP_nnn}, unless taken; else null.
     */
    private static @Nullable String codeOf(List<String> codes, int status, Set<String> taken) {
        if (codes.size() == 1) {
            String code = codes.get(0);
            OperationError standard = StandardErrors.byCode(code);
            if (!taken.contains(code) && (standard == null || standard.resolvedHttpStatus() == status)) return code;
        }
        String fallback = "HTTP_" + status;
        return taken.contains(fallback) ? null : fallback;
    }

    private static OperationError error(String code, String message, int status) {
        ModelBuilder.OperationErrorBuilder b = ModelBuilder.error(code, message).httpStatus(status);
        ErrorCategory category = httpStatusToCategory(status);
        if (category != null) b.category(category);
        return b.build();
    }

    /** The values of the {@code code} property's {@code enum} (or {@code const}) in the response's schema, also in an {@code allOf} part. */
    private static List<String> codesOf(ApiResponse response) {
        if (response.getContent() == null) return List.of();
        for (MediaType media : response.getContent().values()) {
            List<String> codes = codesOf(media.getSchema());
            if (!codes.isEmpty()) return codes;
        }
        return List.of();
    }

    private static List<String> codesOf(@Nullable Schema<?> schema) {
        if (schema == null) return List.of();
        if (schema.getProperties() != null && schema.getProperties().get("code") instanceof Schema<?> code) {
            List<String> values = new ArrayList<>();
            if (code.getEnum() != null) for (Object v : code.getEnum()) if (v != null) values.add(String.valueOf(v));
            if (values.isEmpty() && code.getConst() != null) values.add(String.valueOf(code.getConst()));
            if (!values.isEmpty()) return values;
        }
        if (schema.getAllOf() != null)
            for (Schema<?> part : schema.getAllOf()) {
                List<String> codes = codesOf(part);
                if (!codes.isEmpty()) return codes;
            }
        return List.of();
    }

    /** The error body schema of uni-api's own export, which is no type of the API. */
    private static boolean isErrorSchema(Schema<?> schema) {
        return schema.getExtensions() != null
                && Boolean.TRUE.equals(schema.getExtensions().get(ErrorResponses.ERROR_SCHEMA_EXTENSION));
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
    /** The schema's type, with the schema's {@code description}, also one next to a {@code $ref} or an {@code allOf}. */
    private static ParameterType schemaToType(Ctx ctx, Schema<?> schema) {
        if (schema == null) return ParamBuilder.stringType().build();
        ParameterType type = schemaToBareType(ctx, schema);
        String description = schema.getDescription();
        return description != null && !description.isBlank() ? type.withDescription(description) : type;
    }

    private static ParameterType schemaToBareType(Ctx ctx, Schema<?> schema) {

        // A reference to a named schema stays a reference
        if (schema.get$ref() != null) {
            String name = refName(schema.get$ref());
            return ctx.register(name) ? ParamBuilder.typeRef(name) : ParamBuilder.stringType().build();
        }
        if (schema.getAllOf() != null && !schema.getAllOf().isEmpty()) return mergeAllOf(ctx, schema);
        ParameterType single = acceptingSingle(ctx, schema);
        if (single != null) return single;
        if (isAny(schema)) return ParamBuilder.anyType();

        String type   = typeOf(schema);
        String format = schema.getFormat();

        // Binary data
        if ("string".equals(type) && "binary".equals(format))
            return ParamBuilder.blobType().build();

        return switch (nvl(type, "string")) {
            case "integer" -> {
                ParamBuilder.IntegerTypeBuilder b = ParamBuilder.integerType();
                if (schema.getMinimum() != null) b.minValue(schema.getMinimum().longValue(), Boolean.TRUE.equals(schema.getExclusiveMinimum()));
                if (schema.getMaximum() != null) b.maxValue(schema.getMaximum().longValue(), Boolean.TRUE.equals(schema.getExclusiveMaximum()));
                if (schema.getExclusiveMinimumValue() != null) b.exclusiveMinValue(schema.getExclusiveMinimumValue().longValue());
                if (schema.getExclusiveMaximumValue() != null) b.exclusiveMaxValue(schema.getExclusiveMaximumValue().longValue());
                List<Long> values = enumNumbers(schema).stream().map(java.math.BigDecimal::longValue).toList();
                if (!values.isEmpty()) b.enumValues(values.toArray(Long[]::new));
                java.math.BigDecimal dflt = number(schema.getDefault());
                if (dflt != null && dflt.stripTrailingZeros().scale() <= 0 && fits(b.build(), dflt.longValue()))
                    b.defaultValue(dflt.longValue());
                yield b.build();
            }
            case "number" -> {
                ParamBuilder.NumberTypeBuilder b = ParamBuilder.numberType();
                if (schema.getMinimum() != null) b.minValue(schema.getMinimum().doubleValue(), Boolean.TRUE.equals(schema.getExclusiveMinimum()));
                if (schema.getMaximum() != null) b.maxValue(schema.getMaximum().doubleValue(), Boolean.TRUE.equals(schema.getExclusiveMaximum()));
                if (schema.getExclusiveMinimumValue() != null) b.exclusiveMinValue(schema.getExclusiveMinimumValue().doubleValue());
                if (schema.getExclusiveMaximumValue() != null) b.exclusiveMaxValue(schema.getExclusiveMaximumValue().doubleValue());
                List<Double> values = enumNumbers(schema).stream().map(java.math.BigDecimal::doubleValue).toList();
                if (!values.isEmpty()) b.enumValues(values.toArray(Double[]::new));
                java.math.BigDecimal dflt = number(schema.getDefault());
                if (dflt != null && fits(b.build(), dflt.doubleValue())) b.defaultValue(dflt.doubleValue());
                yield b.build();
            }
            case "boolean" -> schema.getDefault() instanceof Boolean dflt ? ParamBuilder.booleanType().defaultValue(dflt)
                    : ParamBuilder.booleanType();
            case "array"   -> {
                Schema<?> items = schema.getItems();
                ParameterType itemType = items != null ? schemaToType(ctx, items) : ParamBuilder.stringType().build();
                ParamBuilder.ArrayTypeBuilder b = ParamBuilder.arrayType(itemType);
                if (schema.getMinItems() != null) b.minItems(schema.getMinItems());
                if (schema.getMaxItems() != null) b.maxItems(schema.getMaxItems());
                if (schema.getExtensions() != null
                        && Boolean.TRUE.equals(schema.getExtensions().get(JsonSchemas.ACCEPT_SINGLE_EXTENSION)))
                    b.acceptSingle();
                yield b.build();
            }
            case "object"  -> {
                ParamBuilder.ObjectTypeBuilder b = ParamBuilder.objectType();
                if (schema.getProperties() != null)
                    schema.getProperties()
                            .forEach((k, v) -> b.property(k, schemaToType(ctx, v)));
                if (schema.getRequired() != null)
                    b.required(schema.getRequired().toArray(new String[0]));
                b.additionalProperties(additionalProperties(schema));
                yield b.build();
            }
            default -> {  // string + unknown types
                ParamBuilder.StringTypeBuilder b = ParamBuilder.stringType();
                if (schema.getMinLength() != null) b.minLength(schema.getMinLength());
                if (schema.getMaxLength() != null) b.maxLength(schema.getMaxLength());
                Map<String, Object> ext = schema.getExtensions() != null ? schema.getExtensions() : Map.of();
                boolean notBlank = Boolean.TRUE.equals(ext.get(JsonSchemas.NOT_BLANK_EXTENSION));
                if (notBlank) b.notBlank();
                // the pattern that says "not blank" is the type's own only where it does not say so itself
                if (schema.getPattern() != null && !(notBlank && JsonSchemas.NOT_BLANK_PATTERN.equals(schema.getPattern()))) {
                    if (ext.get(JsonSchemas.PATTERN_DESCRIPTION_EXTENSION) instanceof String pd)
                        b.pattern(schema.getPattern(), pd);
                    else b.pattern(schema.getPattern());
                }
                if (format                != null) b.format(format);
                List<?> values = enumOf(schema, ext);
                if (values != null)
                    b.enumValues(values.stream().filter(Objects::nonNull).map(Object::toString).toArray(String[]::new));
                if (values != null && !values.isEmpty()) {
                    if (Boolean.TRUE.equals(ext.get(JsonSchemas.ENUM_CASE_INSENSITIVE_EXTENSION))) b.caseInsensitive();
                    if (ext.get(JsonSchemas.ENUM_OPTIONAL_PREFIX_EXTENSION) instanceof String prefix && !prefix.isEmpty()) {
                        // the prefix may only be left out: values without it are no part of the rule
                        List<String> only = ext.get(JsonSchemas.ENUM_OPTIONAL_PREFIX_VALUES_EXTENSION) instanceof List<?> l
                                ? l.stream().filter(v -> v instanceof String sv && values.contains(v) && sv.startsWith(prefix))
                                        .map(String.class::cast).toList()
                                : List.of();
                        boolean anyPrefixed = values.stream().anyMatch(v -> v != null && v.toString().startsWith(prefix))
                                || ext.get(JsonSchemas.ENUM_SYNONYMS_EXTENSION) instanceof Map<?, ?> syn
                                        && syn.keySet().stream().anyMatch(k -> k instanceof String ks && ks.startsWith(prefix));
                        if (anyPrefixed && only.isEmpty()) b.optionalPrefix(prefix);
                        else if (anyPrefixed) b.optionalPrefix(prefix, only.toArray(String[]::new));
                    }
                    if (ext.get(JsonSchemas.ENUM_SYNONYMS_EXTENSION) instanceof Map<?, ?> synonyms)
                        synonyms.forEach((k, v) -> {
                            if (k instanceof String syn && v instanceof String canonical
                                    && values.contains(canonical) && !values.contains(syn))
                                b.synonym(syn, canonical);
                        });
                }
                if (schema.getDefault() instanceof String dflt && fits(b.build(), dflt)) b.defaultValue(dflt);
                yield b.build();
            }
        };
    }

    /**
     * The {@code enum} of a string schema: its own, else, where it says it accepts other cases or synonyms, the
     * canonical values of the first {@code anyOf} branch that has one, as uni-api writes such an enum
     * ({@link JsonSchemas#ENUM_CASE_INSENSITIVE_EXTENSION}).
     */
    private static @Nullable List<?> enumOf(Schema<?> schema, Map<String, Object> ext) {
        if (schema.getEnum() != null) return schema.getEnum();
        if (schema.getAnyOf() == null || !(Boolean.TRUE.equals(ext.get(JsonSchemas.ENUM_CASE_INSENSITIVE_EXTENSION))
                || ext.get(JsonSchemas.ENUM_SYNONYMS_EXTENSION) instanceof Map<?, ?>
                || ext.get(JsonSchemas.ENUM_OPTIONAL_PREFIX_EXTENSION) instanceof String)) return null;
        for (Schema<?> branch : schema.getAnyOf()) if (branch.getEnum() != null) return branch.getEnum();
        return null;
    }

    /**
     * An array that takes a single item too, as uni-api writes it: {@code anyOf: [array, item]} with
     * {@link JsonSchemas#ACCEPT_SINGLE_EXTENSION}; null for any other schema.
     */
    private static @Nullable ParameterType acceptingSingle(Ctx ctx, Schema<?> schema) {
        if (schema.getAnyOf() == null || schema.getExtensions() == null
                || !Boolean.TRUE.equals(schema.getExtensions().get(JsonSchemas.ACCEPT_SINGLE_EXTENSION))) return null;
        for (Schema<?> branch : schema.getAnyOf()) {
            if (!"array".equals(typeOf(branch)) || branch.get$ref() != null) continue;
            if (!(schemaToType(ctx, branch) instanceof ArrayType at)) continue;
            ParamBuilder.ArrayTypeBuilder b = ParamBuilder.arrayType(at.items()).minItems(at.minItems()).acceptSingle();
            if (at.maxItems() != null) b.maxItems(at.maxItems());
            return b.build();
        }
        return null;
    }

    /**
     * The empty schema, {@code {}} or one with only a description or title: any JSON value. A schema that
     * says anything about its values (a type, a format, properties, a composition) is not.
     */
    private static boolean isAny(Schema<?> schema) {
        return schema.get$ref() == null && schema.getType() == null && schema.getTypes() == null
                && schema.getProperties() == null && schema.getItems() == null && schema.getAdditionalProperties() == null
                && schema.getAllOf() == null && schema.getAnyOf() == null && schema.getOneOf() == null && schema.getNot() == null
                && schema.getFormat() == null && schema.getEnum() == null && schema.getConst() == null
                && schema.getPattern() == null && schema.getMinLength() == null && schema.getMaxLength() == null
                && schema.getMinimum() == null && schema.getMaximum() == null
                && schema.getMinItems() == null && schema.getMaxItems() == null
                && schema.getRequired() == null && schema.getBooleanSchemaValue() == null;
    }

    /** A {@code default} that is a number; null for none or another value. */
    private static java.math.@Nullable BigDecimal number(@Nullable Object value) {
        if (!(value instanceof Number) && !(value instanceof String)) return null;
        try {
            return new java.math.BigDecimal(value.toString().trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Whether a spec's {@code default} is a valid value of the type: a published spec may say a default its own
     * schema rejects, which the model does not allow; such a default is left out.
     */
    private static boolean fits(ParameterType type, Object value) {
        return com.calpano.uniapi.validation.ArgumentValidator.checkValue(NO_TYPES, type, value, "default",
                com.calpano.uniapi.validation.Validation.STRICT, false).isEmpty();
    }

    private static final ApiDefinition NO_TYPES = ModelBuilder.api("defaults", "0").build();

    /** The numbers of a numeric schema's {@code enum}; entries that are not numbers are left out. */
    private static List<java.math.BigDecimal> enumNumbers(Schema<?> schema) {
        if (schema.getEnum() == null) return List.of();
        List<java.math.BigDecimal> numbers = new ArrayList<>();
        for (Object v : schema.getEnum()) {
            if (v == null) continue;
            try {
                numbers.add(new java.math.BigDecimal(v.toString().trim()));
            } catch (NumberFormatException notANumber) {
                // not representable in the model
            }
        }
        return numbers;
    }

    /**
     * What a schema says of additional properties: {@code true} for {@code true} or a schema (the model
     * cannot type them), {@code false} for {@code false}, {@code null} when it says nothing.
     */
    private static @Nullable Boolean additionalProperties(Schema<?> schema) {
        Object ap = schema.getAdditionalProperties();
        if (ap == null) return null;
        if (ap instanceof Boolean b) return b;
        // OpenAPI 3.1 parses a boolean schema as a Schema with only its boolean value
        if (ap instanceof Schema<?> s && s.getBooleanSchemaValue() != null) return s.getBooleanSchemaValue();
        return true;
    }

    /**
     * The JSON type of a schema: {@code type}, else the single non-null entry of the 3.1 {@code type}
     * array, else {@code object} when it has properties.
     */
    private static @Nullable String typeOf(Schema<?> schema) {
        if (schema.getType() != null) return schema.getType();
        if (schema.getTypes() != null) {
            List<String> types = schema.getTypes().stream().filter(t -> !"null".equals(t)).toList();
            if (types.size() == 1) return types.get(0);
        }
        if (schema.getProperties() != null) return "object";
        return null;
    }

    /**
     * {@code allOf}: an object with the properties and required names of every part, following
     * {@code $ref}s (the named parts stay registered as types of their own).
     * A lone part with nothing beside it, as in {@code allOf: [$ref]} written to attach a description
     * to a reference, is that part's own type, so a reference stays a reference.
     */
    private static ParameterType mergeAllOf(Ctx ctx, Schema<?> schema) {
        if (schema.getAllOf().size() == 1 && schema.getProperties() == null)
            return schemaToType(ctx, schema.getAllOf().get(0));
        ParamBuilder.ObjectTypeBuilder b = ParamBuilder.objectType();
        Set<String> required = new LinkedHashSet<>();
        Boolean additional = null;
        List<Schema<?>> parts = new ArrayList<>();
        collectAllOfParts(ctx, schema, parts, new HashSet<>());
        for (Schema<?> part : parts) {
            if (part.getProperties() != null) part.getProperties().forEach((k, v) -> b.property(k, schemaToType(ctx, v)));
            if (part.getRequired() != null) required.addAll(part.getRequired());
            // one part that allows them wins over one that forbids them: the merged type has all properties
            Boolean says = additionalProperties(part);
            if (says != null && !Boolean.TRUE.equals(additional)) additional = says;
        }
        if (!required.isEmpty()) b.required(required.toArray(new String[0]));
        b.additionalProperties(additional);
        return b.build();
    }

    private static void collectAllOfParts(Ctx ctx, Schema<?> schema, List<Schema<?>> into, Set<String> seenRefs) {
        if (schema.get$ref() != null) {
            String ref = schema.get$ref();
            if (!seenRefs.add(ref)) return;
            Schema<?> target = ctx.schema(ref);
            if (target != null) {
                ctx.register(refName(ref));
                collectAllOfParts(ctx, target, into, seenRefs);
            }
            return;
        }
        into.add(schema);
        if (schema.getAllOf() != null)
            for (Schema<?> part : schema.getAllOf()) collectAllOfParts(ctx, part, into, seenRefs);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /**
     * A {@code $ref} to anything but {@code #…} in this document: another file or a URL. Only then does
     * the parser have to resolve references; this document's own ones are followed by {@link Ctx}.
     */
    private static final Pattern EXTERNAL_REF =
            Pattern.compile("[\"']?\\$ref[\"']?[ \\t]*:[ \\t]*[\"']?(?!#)[^\\s\"'#]");

    static boolean hasExternalRefs(String content) {
        return EXTERNAL_REF.matcher(content).find();
    }

    private static ParseOptions parseOptions(String content) {
        return parseOptions(hasExternalRefs(content));
    }

    /**
     * Keeps internal {@code $ref}s: schema refs become TypeRefs, the others are followed by {@link Ctx}.
     * The parser resolves only when it must, for external refs: its OpenAPI 3.1 resolver replaces a
     * {@code $ref} that has a sibling such as {@code description} with an inline copy of the target,
     * so a named schema would be copied into every place that describes its use.
     */
    private static ParseOptions parseOptions(boolean resolveExternalRefs) {
        ParseOptions opts = new ParseOptions();
        opts.setResolve(resolveExternalRefs);
        opts.setResolveFully(false);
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
