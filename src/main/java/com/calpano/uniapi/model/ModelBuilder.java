package com.calpano.uniapi.model;

import com.calpano.uniapi.model.auth.*;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.impl.auth.*;
import com.calpano.uniapi.model.impl.core.*;
import com.calpano.uniapi.model.impl.param.*;
import com.calpano.uniapi.model.param.*;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * Fluent DSL for constructing {@link ApiDefinition} object graphs and for
 * JSON serialization/deserialization via Jackson. Core entry points: {@link #api(String, String)},
 * {@link #operation(String)}, {@link #group(String)}. For auth builders see {@link AuthBuilder};
 * for parameter/type builders see {@link ParamBuilder}. Jackson mixins handle {@code @type}
 * discriminators for all sealed hierarchies.
 */
public class ModelBuilder {

    // ── JSON ─────────────────────────────────────────────────────────────────

    private static final ObjectMapper MAPPER = buildMapper();

    private static ObjectMapper buildMapper() {
        ObjectMapper m = new ObjectMapper();
        m.setSerializationInclusion(JsonInclude.Include.NON_NULL);

        // Polymorphic type resolution via @type discriminator
        m.addMixIn(ParameterType.class, ParameterTypeMixin.class);
        m.addMixIn(Parameter.class,     ParameterMixin.class);
        m.addMixIn(NamedParameter.class,ParameterMixin.class);
        m.addMixIn(AuthScheme.class,    AuthSchemeMixin.class);
        m.addMixIn(OAuthFlow.class,     OAuthFlowMixin.class);

        // Non-polymorphic interface → concrete record mappings
        SimpleModule mod = new SimpleModule();
        mod.addAbstractTypeMapping(OperationResult.class,  OperationResultImpl.class);
        mod.addAbstractTypeMapping(ResultFormat.class,     ResultFormatImpl.class);
        mod.addAbstractTypeMapping(OperationError.class,   OperationErrorImpl.class);
        mod.addAbstractTypeMapping(Operation.class,        OperationImpl.class);
        mod.addAbstractTypeMapping(OperationGroup.class,   OperationGroupImpl.class);
        mod.addAbstractTypeMapping(ApiDefinition.class,    ApiDefinitionImpl.class);
        mod.addAbstractTypeMapping(Callback.class,         CallbackImpl.class);
        mod.addAbstractTypeMapping(Resource.class,         ResourceImpl.class);
        mod.addAbstractTypeMapping(Prompt.class,           PromptImpl.class);
        mod.addAbstractTypeMapping(PromptArgument.class,   PromptArgumentImpl.class);
        mod.addAbstractTypeMapping(SamplingConfig.class,      SamplingConfigImpl.class);
        mod.addAbstractTypeMapping(LocalRedirectConfig.class,  LocalRedirectConfigImpl.class);
        m.registerModule(mod);
        return m;
    }

    public static String toJson(Object model) {
        try { return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(model); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    public static <T> T fromJson(String json, Class<T> type) {
        try { return MAPPER.readValue(json, type); }
        catch (Exception e) { throw new RuntimeException(e); }
    }

    // ── Core factories ────────────────────────────────────────────────────────

    public static OperationResultBuilder result(ParameterType type)                  { return new OperationResultBuilder(type); }
    public static OperationErrorBuilder  error(String code, String message)          { return new OperationErrorBuilder(code, message); }
    /**
     * An error like {@code base}, with its code, HTTP status, exit code and category, and another message:
     * {@code error(StandardErrors.INTERNAL_ERROR, "Internal error").exitCode(3).build()}.
     */
    public static OperationErrorBuilder  error(OperationError base, String message) {
        OperationErrorBuilder b = new OperationErrorBuilder(base.code(), message);
        b.httpStatus = base.httpStatus();
        b.exitCode = base.exitCode();
        b.category = base.category();
        return b;
    }
    public static OperationBuilder       operation(String name)                      { return new OperationBuilder(name); }
    public static OperationGroupBuilder  group(String name)                          { return new OperationGroupBuilder(name); }
    public static ApiDefinitionBuilder   api(String name, String version)            { return new ApiDefinitionBuilder(name, version); }
    public static CallbackBuilder        callback(String name, String urlExpression, Operation payload) {
        return new CallbackBuilder(name, urlExpression, payload);
    }
    public static ResourceBuilder        resource(String name)                       { return new ResourceBuilder(name); }
    public static PromptBuilder          prompt(String name)                         { return new PromptBuilder(name); }
    public static PromptArgumentBuilder  promptArg(String name)                      { return new PromptArgumentBuilder(name); }
    public static SamplingConfigBuilder  samplingConfig()                            { return new SamplingConfigBuilder(); }

    // ── Core builders ─────────────────────────────────────────────────────────

    public static final class OperationResultBuilder {
        private final ParameterType  type;
        private final List<ResultFormat> formats = new ArrayList<>();
        private boolean              streaming              = false;
        private @Nullable TextView   textView               = null;

        private OperationResultBuilder(ParameterType type) { this.type = type; }
        /** Adds a format; the first one added is the default. See {@link Formats}. */
        public OperationResultBuilder format(ResultFormat v)            { formats.add(v);                return this; }
        /** Adds the format for a media type: rendered by uni-api if it can, else written by the operation ({@link Formats#of}). */
        public OperationResultBuilder format(String mediaType)          { return format(Formats.of(mediaType)); }
        public OperationResultBuilder streaming(boolean v)              { streaming   = v;               return this; }
        /** How the result looks to a person, on the CLI and as text; see {@link TextView}. */
        public OperationResultBuilder textView(TextView v)              { textView    = v;               return this; }
        public OperationResult build() {
            return new OperationResultImpl(type, List.copyOf(formats), streaming, textView);
        }
    }

    public static final class OperationErrorBuilder {
        private final String            code;
        private final String            message;
        private @Nullable Integer       httpStatus = null;
        private @Nullable Integer       exitCode   = null;
        private @Nullable ErrorCategory category   = null;

        private OperationErrorBuilder(String code, String message) { this.code = code; this.message = message; }
        public OperationErrorBuilder httpStatus(int v)         { httpStatus = v; return this; }
        public OperationErrorBuilder exitCode(int v)           { exitCode   = v; return this; }
        public OperationErrorBuilder category(ErrorCategory v) { category   = v; return this; }
        public OperationError build() {
            return new OperationErrorImpl(code, message, httpStatus, exitCode, category);
        }
    }

    public static final class OperationBuilder {
        private final String              name;
        private @Nullable String          description = null;
        private List<Parameter>           params      = new ArrayList<>();
        private @Nullable OperationResult result      = null;
        private List<OperationError>      errors      = new ArrayList<>();
        private @Nullable AuthScheme      auth        = null;
        private @Nullable HttpMethod      httpMethod  = null;
        private @Nullable String          path        = null;
        private List<Callback>            callbacks   = new ArrayList<>();
        private boolean                   deprecated  = false;
        private final List<String>        withoutParams = new ArrayList<>();
        private final List<String>        withoutErrors = new ArrayList<>();
        private @Nullable Effect          effect      = null;
        private @Nullable Boolean         idempotent  = null;
        private @Nullable String          confirmation = null;

        private OperationBuilder(String name) { this.name = name; }
        public OperationBuilder description(String v)      { description = v; return this; }
        public OperationBuilder param(Parameter v)         { params.add(v);   return this; }
        /**
         * Several parameters at once, in this order: a group that several operations share, such as
         * {@code static final List<Parameter> VIEW = List.of(...)} and {@code .params(VIEW)}.
         */
        public OperationBuilder params(List<? extends Parameter> v) { params.addAll(v); return this; }
        /** {@link #params(List)} for these parameters. */
        public OperationBuilder params(Parameter... v)     { return params(List.of(v)); }
        public OperationBuilder result(OperationResult v)  { result      = v; return this; }
        public OperationBuilder error(OperationError v)    { errors.add(v);   return this; }
        public OperationBuilder auth(AuthScheme v)         { auth        = v; return this; }
        public OperationBuilder httpMethod(HttpMethod v)   { httpMethod  = v; return this; }
        /** REST path template such as {@code /orders/{orderId}}; its variables are the path parameters. */
        public OperationBuilder path(String v)             { path        = v; return this; }
        /** Method and path together: {@code .http(GET, "/orders/{orderId}")}. */
        public OperationBuilder http(HttpMethod method, String path) { httpMethod = method; this.path = path; return this; }
        public OperationBuilder callback(Callback v)       { callbacks.add(v); return this; }
        /**
         * What calling it does: {@link Effect#READ}, {@link Effect#CHANGE} or {@link Effect#DESTRUCTIVE}. The CLI
         * asks before a changing or destructive operation runs; MCP and OpenAPI carry it. Without it, the HTTP method
         * says ({@link Effects#of}).
         */
        public OperationBuilder effect(Effect v)           { effect      = v; return this; }
        /** Whether calling it twice has the effect of calling it once (MCP {@code idempotentHint}). */
        public OperationBuilder idempotent(boolean v)      { idempotent  = v; return this; }
        /**
         * The CLI's question before it runs, without {@code [y/N]}: {@code Delete the order {id}?}, each
         * {@code {name}} the value given for that parameter. Only for an operation that changes state.
         */
        public OperationBuilder confirmation(String v)     { confirmation = v; return this; }
        public OperationBuilder deprecated()               { deprecated  = true; return this; }
        public OperationBuilder deprecated(boolean v)      { deprecated  = v; return this; }
        /** Leaves out the API-wide parameter of this name ({@link ApiDefinitionBuilder#param(Parameter)}). */
        public OperationBuilder withoutParam(String name)  { withoutParams.add(name); return this; }
        /**
         * Leaves out the API-wide error of this code ({@link ApiDefinitionBuilder#error(OperationError)}):
         * the operation cannot raise it, and help and OpenAPI do not list it for the operation.
         */
        public OperationBuilder withoutError(String code)  { withoutErrors.add(code); return this; }
        /** {@link #withoutError(String)} for the code of this error, as declared with the API. */
        public OperationBuilder withoutError(OperationError error) { return withoutError(error.code()); }
        /** {@link #withoutError(String)} for each of these codes. */
        public OperationBuilder withoutErrors(String... codes) {
            for (String code : codes) withoutError(code);
            return this;
        }
        /**
         * Leaves out every API-wide error: the operation raises only its own and the standard ones. Kept as
         * {@value Operation#ALL_API_ERRORS} in {@link Operation#withoutErrors()}.
         */
        public OperationBuilder withoutApiErrors()         { return withoutError(Operation.ALL_API_ERRORS); }
        public Operation build() {
            return new OperationImpl(name, description, List.copyOf(params), result,
                    List.copyOf(errors), auth, httpMethod, path, List.copyOf(callbacks), deprecated,
                    List.copyOf(withoutParams), List.copyOf(withoutErrors), effect, idempotent, confirmation);
        }
    }

    public static final class OperationGroupBuilder {
        private final String         name;
        private @Nullable String     description = null;
        private List<Operation>      operations  = new ArrayList<>();
        private List<OperationGroup> nested      = new ArrayList<>();

        private OperationGroupBuilder(String name) { this.name = name; }
        public OperationGroupBuilder description(String v)     { description = v;   return this; }
        public OperationGroupBuilder operation(Operation v)    { operations.add(v); return this; }
        public OperationGroupBuilder nested(OperationGroup v)  { nested.add(v);     return this; }
        public OperationGroup build() {
            return new OperationGroupImpl(name, description, List.copyOf(operations), List.copyOf(nested));
        }
    }

    public static final class ApiDefinitionBuilder {
        private final String         name;
        private final String         version;
        private @Nullable String     description = null;
        private List<Operation>      operations  = new ArrayList<>();
        private List<OperationGroup> groups      = new ArrayList<>();
        private List<AuthScheme>     auth        = new ArrayList<>();
        private List<Resource>       resources   = new ArrayList<>();
        private List<Prompt>         prompts     = new ArrayList<>();
        private final Map<String, ParameterType> types = new LinkedHashMap<>();
        private List<ServerInfo>     servers     = new ArrayList<>();
        private @Nullable ContactInfo contact    = null;
        private @Nullable LicenseInfo license    = null;
        private List<OperationError> errors      = new ArrayList<>();
        private final List<Parameter> params     = new ArrayList<>();
        private com.calpano.uniapi.validation.@Nullable Validation validation = null;

        private ApiDefinitionBuilder(String name, String version) { this.name = name; this.version = version; }
        public ApiDefinitionBuilder description(String v)   { description = v;      return this; }
        public ApiDefinitionBuilder operation(Operation v)  { operations.add(v);    return this; }
        public ApiDefinitionBuilder group(OperationGroup v) { groups.add(v);        return this; }
        public ApiDefinitionBuilder auth(AuthScheme v)      { auth.add(v);          return this; }
        public ApiDefinitionBuilder resource(Resource v)    { resources.add(v);     return this; }
        public ApiDefinitionBuilder prompt(Prompt v)        { prompts.add(v);       return this; }
        public ApiDefinitionBuilder server(ServerInfo v)    { servers.add(v);       return this; }
        public ApiDefinitionBuilder server(String url)      { return server(new ServerInfo(url, null)); }
        public ApiDefinitionBuilder contact(ContactInfo v)  { contact = v;          return this; }
        public ApiDefinitionBuilder license(LicenseInfo v)  { license = v;          return this; }
        /**
         * An error any operation can raise; an operation's own error of the same code wins. Declaring a
         * {@link StandardErrors standard} code changes its exit code or message.
         */
        public ApiDefinitionBuilder error(OperationError v) { errors.add(v);        return this; }
        /**
         * A parameter every operation takes, such as a call id: a flag, single or list parameter bound to
         * query, header or cookie (or not bound). An operation's own parameter of the same name wins, and
         * {@link OperationBuilder#withoutParam(String)} leaves it out. See {@link ApiDefinition#params()}.
         */
        public ApiDefinitionBuilder param(Parameter v)      { params.add(v);        return this; }
        /**
         * How a server of this API checks arguments; executors default to it ({@code IExecutor.validation()}),
         * and a {@code RemoteRestExecutor} checks on the client side by it. See {@link ApiDefinition#validation()}.
         */
        public ApiDefinitionBuilder validation(com.calpano.uniapi.validation.Validation v) { validation = v; return this; }
        /** Registers a named type, to be referenced with {@link ParamBuilder#typeRef(String)}. */
        public ApiDefinitionBuilder type(String typeName, ParameterType v) {
            if (types.putIfAbsent(typeName, v) != null)
                throw new IllegalArgumentException("Type '" + typeName + "' is already defined");
            return this;
        }
        /**
         * @throws IllegalArgumentException if a {@link TypeRef} names no registered type, or references only
         *                                  loop; if the API or an operation declares one error code twice, or
         *                                  a standard error code with another HTTP status; if an API-wide
         *                                  parameter is positional, bound to path or body, or named twice; if
         *                                  an operation leaves out a parameter or error the API does not declare
         */
        public ApiDefinition build() {
            ApiDefinition def = new ApiDefinitionImpl(name, version, description,
                    List.copyOf(operations), List.copyOf(groups), List.copyOf(auth),
                    List.copyOf(resources), List.copyOf(prompts), types,
                    List.copyOf(servers), contact, license, List.copyOf(errors), List.copyOf(params), validation);
            checkParams(def);
            checkErrors(def);
            checkTypeRefs(def);
            checkFormats(def);
            checkTextViews(def);
            HttpPaths.check(def);
            return def;
        }
    }

    public static final class CallbackBuilder {
        private final String     name;
        private final String     urlExpression;
        private final Operation  payload;
        private @Nullable String description = null;

        private CallbackBuilder(String name, String urlExpression, Operation payload) {
            this.name = name; this.urlExpression = urlExpression; this.payload = payload;
        }
        public CallbackBuilder description(String v) { description = v; return this; }
        public Callback build() { return new CallbackImpl(name, description, urlExpression, payload); }
    }

    public static final class ResourceBuilder {
        private final String     name;
        private @Nullable String description = null;
        private @Nullable String uri         = null;
        private @Nullable String uriTemplate = null;
        private @Nullable String mimeType    = null;

        private ResourceBuilder(String name) { this.name = name; }
        public ResourceBuilder description(String v) { description = v; return this; }
        public ResourceBuilder uri(String v)         { uri         = v; return this; }
        public ResourceBuilder uriTemplate(String v) { uriTemplate = v; return this; }
        public ResourceBuilder mimeType(String v)    { mimeType    = v; return this; }
        public Resource build() { return new ResourceImpl(name, description, uri, uriTemplate, mimeType); }
    }

    public static final class PromptArgumentBuilder {
        private final String     name;
        private @Nullable String description = null;
        private boolean          required    = false;

        private PromptArgumentBuilder(String name) { this.name = name; }
        public PromptArgumentBuilder description(String v) { description = v; return this; }
        public PromptArgumentBuilder required(boolean v)   { required    = v; return this; }
        public PromptArgument build() { return new PromptArgumentImpl(name, description, required); }
    }

    public static final class PromptBuilder {
        private final String         name;
        private @Nullable String     description = null;
        private List<PromptArgument> arguments   = new ArrayList<>();

        private PromptBuilder(String name) { this.name = name; }
        public PromptBuilder description(String v)    { description = v;    return this; }
        public PromptBuilder arg(PromptArgument v)    { arguments.add(v);   return this; }
        public Prompt build() { return new PromptImpl(name, description, List.copyOf(arguments)); }
    }

    public static final class SamplingConfigBuilder {
        private @Nullable Double  costPriority          = null;
        private @Nullable Double  speedPriority         = null;
        private @Nullable Double  intelligencePriority  = null;
        private @Nullable Integer maxTokens             = null;
        private @Nullable String  systemPrompt          = null;
        private IncludeContext    includeContext         = IncludeContext.NONE;

        public SamplingConfigBuilder costPriority(double v)         { costPriority         = v; return this; }
        public SamplingConfigBuilder speedPriority(double v)        { speedPriority        = v; return this; }
        public SamplingConfigBuilder intelligencePriority(double v) { intelligencePriority = v; return this; }
        public SamplingConfigBuilder maxTokens(int v)               { maxTokens            = v; return this; }
        public SamplingConfigBuilder systemPrompt(String v)         { systemPrompt         = v; return this; }
        public SamplingConfigBuilder includeContext(IncludeContext v){ includeContext        = v; return this; }
        public SamplingConfig build() {
            return new SamplingConfigImpl(costPriority, speedPriority, intelligencePriority,
                    maxTokens, systemPrompt, includeContext);
        }
    }

    // ── Checks ────────────────────────────────────────────────────────────────

    /** No code twice on one level, and no standard code with another HTTP status; see {@link ErrorLookup#checkLevel}. */
    static void checkErrors(ApiDefinition def) {
        ErrorLookup.checkLevel("API '" + def.name() + "'", def.errors());
        List<Operation> ops = new ArrayList<>();
        collectOperations(def.operations(), def.groups(), ops);
        Set<String> apiCodes = new HashSet<>();
        for (OperationError e : def.errors()) apiCodes.add(e.code());
        for (Operation op : ops) {
            ErrorLookup.checkLevel("Operation '" + op.name() + "'", op.errors());
            for (String code : op.withoutErrors()) {
                if (code.equals(Operation.ALL_API_ERRORS)) continue;
                if (StandardErrors.isStandard(code))
                    throw new IllegalArgumentException("Operation '" + op.name() + "' leaves out the standard error "
                            + code + "; uni-api raises standard errors for every operation");
                if (!apiCodes.contains(code))
                    throw new IllegalArgumentException("Operation '" + op.name() + "' leaves out error " + code
                            + ", which the API does not declare");
            }
        }
    }

    /** API-wide parameters are named, not bound to path or body, and unique; operations leave out only those. */
    static void checkParams(ApiDefinition def) {
        Set<String> names = new HashSet<>();
        for (Parameter p : def.params()) {
            String where = "API parameter '" + p.name() + "'";
            if (p instanceof PositionalParam)
                throw new IllegalArgumentException(where + " is positional; an API-wide parameter must be named");
            if (p.binding() == ParameterBinding.PATH || p.binding() == ParameterBinding.BODY)
                throw new IllegalArgumentException(where + " is bound to " + p.binding()
                        + "; an API-wide parameter goes in the query, a header or a cookie");
            if (!names.add(p.name())) throw new IllegalArgumentException(where + " is declared twice");
        }
        List<Operation> ops = new ArrayList<>();
        collectOperations(def.operations(), def.groups(), ops);
        for (Operation op : ops)
            for (String name : op.withoutParams())
                if (!names.contains(name))
                    throw new IllegalArgumentException("Operation '" + op.name() + "' leaves out parameter '" + name
                            + "', which is no API-wide parameter");
    }

    // ── Type reference check ──────────────────────────────────────────────────

    /** Every {@link TypeRef} anywhere in {@code def} must resolve to a type. */
    /** Every rendered format of a result must be able to render its type: CSV needs a table, NDJSON an array. */
    static void checkFormats(ApiDefinition def) {
        List<Operation> ops = new ArrayList<>();
        collectOperations(def.operations(), def.groups(), ops);
        for (Operation op : ops) {
            OperationResult result = op.result();
            if (result == null) continue;
            for (ResultFormat f : result.formats()) {
                if (f.producer() != ResultFormat.Producer.RENDERER) continue;
                String problem = Formats.whyNotRenderable(Formats.renderingOf(f.mediaType()), result, def);
                if (problem != null)
                    throw new IllegalArgumentException("Operation '" + op.name() + "' cannot be returned as "
                            + f.name() + ": " + problem);
            }
        }
    }

    /** A declared text view must fit its result type: a table needs an array of objects, columns need properties. */
    static void checkTextViews(ApiDefinition def) {
        List<Operation> ops = new ArrayList<>();
        collectOperations(def.operations(), def.groups(), ops);
        for (Operation op : ops) {
            OperationResult result = op.result();
            if (result == null || result.textView() == null) continue;
            String problem = TextViews.whyNot(result.textView(), result, def);
            if (problem != null)
                throw new IllegalArgumentException("Operation '" + op.name() + "' cannot have text view "
                        + result.textView().kind().name().toLowerCase(java.util.Locale.ROOT) + ": " + problem);
        }
    }

    private static void collectOperations(List<Operation> ops, List<OperationGroup> groups, List<Operation> into) {
        into.addAll(ops);
        for (OperationGroup g : groups) collectOperations(g.operations(), g.nested(), into);
    }

    static void checkTypeRefs(ApiDefinition def) {
        List<ParameterType> roots = new ArrayList<>(def.types().values());
        collectTypes(def.operations(), def.groups(), roots);
        collectParamTypes(def.params(), roots);
        Set<ParameterType> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        Deque<ParameterType> todo = new ArrayDeque<>(roots);
        while (!todo.isEmpty()) {
            ParameterType t = todo.pop();
            if (!visited.add(t)) continue;
            switch (t) {
                case TypeRef ref   -> def.resolve(ref);
                case ArrayType at  -> todo.push(at.items());
                case ObjectType ot -> ot.properties().values().forEach(todo::push);
                default            -> { }
            }
        }
    }

    private static void collectTypes(List<Operation> ops, List<OperationGroup> groups, List<ParameterType> into) {
        for (Operation op : ops) {
            collectParamTypes(op.params(), into);
            if (op.result() != null) into.add(op.result().type());
            for (Callback cb : op.callbacks()) collectTypes(List.of(cb.payload()), List.of(), into);
        }
        for (OperationGroup g : groups) collectTypes(g.operations(), g.nested(), into);
    }

    private static void collectParamTypes(List<Parameter> params, List<ParameterType> into) {
        for (Parameter p : params) {
            switch (p) {
                case SingleParam s     -> into.add(s.type());
                case ListParam l       -> into.add(l.itemType());
                case PositionalParam q -> into.add(q.type());
                default                -> { }
            }
        }
    }

    // ── Jackson mixins ────────────────────────────────────────────────────────

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "@type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = StringTypeImpl.class,    name = "string"),
        @JsonSubTypes.Type(value = SecretTypeImpl.class,    name = "secret"),
        @JsonSubTypes.Type(value = NumberTypeImpl.class,    name = "number"),
        @JsonSubTypes.Type(value = IntegerTypeImpl.class,   name = "integer"),
        @JsonSubTypes.Type(value = BooleanTypeImpl.class,   name = "boolean"),
        @JsonSubTypes.Type(value = ArrayTypeImpl.class,     name = "array"),
        @JsonSubTypes.Type(value = ObjectTypeImpl.class,    name = "object"),
        @JsonSubTypes.Type(value = BlobTypeImpl.class,      name = "blob"),
        @JsonSubTypes.Type(value = StreamInTypeImpl.class,  name = "streamIn"),
        @JsonSubTypes.Type(value = StreamOutTypeImpl.class, name = "streamOut"),
        @JsonSubTypes.Type(value = TypeRefImpl.class,       name = "ref"),
        @JsonSubTypes.Type(value = AnyTypeImpl.class,       name = "any")
    })
    private interface ParameterTypeMixin {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "@type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = FlagImpl.class,           name = "flag"),
        @JsonSubTypes.Type(value = SingleParamImpl.class,    name = "single"),
        @JsonSubTypes.Type(value = ListParamImpl.class,      name = "list"),
        @JsonSubTypes.Type(value = PositionalParamImpl.class,name = "positional")
    })
    private interface ParameterMixin {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "@type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = BearerAuthImpl.class,  name = "bearer"),
        @JsonSubTypes.Type(value = ApiKeyAuthImpl.class,  name = "apiKey"),
        @JsonSubTypes.Type(value = OAuthAuthImpl.class,   name = "oauth"),
        @JsonSubTypes.Type(value = EnvVarAuthImpl.class,  name = "envVar"),
        @JsonSubTypes.Type(value = MTLSAuthImpl.class,    name = "mtls")
    })
    private interface AuthSchemeMixin {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "@type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = OAuthFlowImpl.class, name = "oauthFlow")
    })
    private interface OAuthFlowMixin {}
}
