package com.calpano.uniapi.model;

import com.calpano.uniapi.model.auth.*;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.impl.*;
import com.calpano.uniapi.model.param.*;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonSubTypes;
import com.fasterxml.jackson.annotation.JsonTypeInfo;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.module.SimpleModule;
import com.fasterxml.jackson.datatype.jdk8.Jdk8Module;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

public class ModelBuilder {

    // ── JSON ─────────────────────────────────────────────────────────────────

    private static final ObjectMapper MAPPER = buildMapper();

    private static ObjectMapper buildMapper() {
        ObjectMapper m = new ObjectMapper();
        m.registerModule(new Jdk8Module());
        m.setSerializationInclusion(JsonInclude.Include.NON_ABSENT);

        m.addMixIn(ArgumentType.class,  ArgumentTypeMixin.class);
        m.addMixIn(Parameter.class,     ParameterMixin.class);
        m.addMixIn(NamedParameter.class, ParameterMixin.class);
        m.addMixIn(AuthScheme.class,    AuthSchemeMixin.class);

        SimpleModule mod = new SimpleModule();
        mod.addAbstractTypeMapping(OperationResult.class,  OperationResultImpl.class);
        mod.addAbstractTypeMapping(OperationError.class,   OperationErrorImpl.class);
        mod.addAbstractTypeMapping(Operation.class,        OperationImpl.class);
        mod.addAbstractTypeMapping(OperationGroup.class,   OperationGroupImpl.class);
        mod.addAbstractTypeMapping(UniApiDefinition.class, UniApiDefinitionImpl.class);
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

    // ── Types ─────────────────────────────────────────────────────────────────

    public static StringTypeBuilder  stringType()  { return new StringTypeBuilder(); }
    public static SecretTypeBuilder  secretType()  { return new SecretTypeBuilder(); }
    public static NumberTypeBuilder  numberType()  { return new NumberTypeBuilder(); }
    public static IntegerType        integerType() { return new IntegerTypeImpl(Optional.empty(), Optional.empty(), List.of()); }
    public static BooleanType        booleanType() { return new BooleanTypeImpl(); }
    public static ArrayTypeBuilder   arrayType()   { return new ArrayTypeBuilder(); }
    public static ObjectTypeBuilder  objectType()  { return new ObjectTypeBuilder(); }
    public static BlobTypeBuilder    blobType()    { return new BlobTypeBuilder(); }
    public static StreamIn           streamIn()    { return new StreamInImpl(); }
    public static StreamOut          streamOut()   { return new StreamOutImpl(); }

    // ── Parameters ───────────────────────────────────────────────────────────

    public static FlagBuilder      flag(String name)                          { return new FlagBuilder(name); }
    public static SingleBuilder    single(String name, ArgumentType type)     { return new SingleBuilder(name, type); }
    public static ListParamBuilder list(String name, ArgumentType itemType)   { return new ListParamBuilder(name, itemType); }
    public static PositionalBuilder positional(int position, ArgumentType type) { return new PositionalBuilder(position, type); }

    // ── Auth ─────────────────────────────────────────────────────────────────

    public static BearerAuthBuilder bearerAuth()                              { return new BearerAuthBuilder(); }
    public static ApiKeyAuthBuilder apiKey()                                  { return new ApiKeyAuthBuilder(); }
    public static OAuthBuilder      oauth(String authUrl, String tokenUrl)    { return new OAuthBuilder(authUrl, tokenUrl); }
    public static EnvVarAuth        envVarAuth(String varName)                { return new EnvVarAuthImpl(varName); }
    public static MtlsAuthBuilder   mtls()                                    { return new MtlsAuthBuilder(); }

    // ── Core ─────────────────────────────────────────────────────────────────

    public static OperationResultBuilder result(ArgumentType type)            { return new OperationResultBuilder(type); }
    public static OperationErrorBuilder  error(String code, String message)   { return new OperationErrorBuilder(code, message); }
    public static OperationBuilder       operation(String name)               { return new OperationBuilder(name); }
    public static OperationGroupBuilder  group(String name)                   { return new OperationGroupBuilder(name); }
    public static ApiDefinitionBuilder   api(String name, String version)     { return new ApiDefinitionBuilder(name, version); }

    // ── Type builders ─────────────────────────────────────────────────────────

    public static class StringTypeBuilder {
        protected Optional<Integer> minLength = Optional.empty();
        protected Optional<Integer> maxLength = Optional.empty();
        protected Optional<String>  pattern   = Optional.empty();
        protected Optional<String>  format    = Optional.empty();
        protected List<String>      enumValues = new ArrayList<>();

        public StringTypeBuilder minLength(int v)     { minLength = Optional.of(v); return this; }
        public StringTypeBuilder maxLength(int v)     { maxLength = Optional.of(v); return this; }
        public StringTypeBuilder pattern(String v)    { pattern   = Optional.of(v); return this; }
        public StringTypeBuilder format(String v)     { format    = Optional.of(v); return this; }
        public StringTypeBuilder enumValues(String... v) { enumValues = List.of(v); return this; }
        public StringType build() { return new StringTypeImpl(minLength, maxLength, pattern, format, enumValues); }
    }

    public static final class SecretTypeBuilder extends StringTypeBuilder {
        private List<SecretDelivery> delivery = new ArrayList<>();

        public SecretTypeBuilder delivery(SecretDelivery... v) { delivery = List.of(v); return this; }
        @Override public SecretType build() { return new SecretTypeImpl(minLength, maxLength, pattern, format, enumValues, delivery); }
    }

    public static final class NumberTypeBuilder {
        private Optional<Double> minValue  = Optional.empty();
        private Optional<Double> maxValue  = Optional.empty();
        private List<Double>     enumValues = new ArrayList<>();

        public NumberTypeBuilder minValue(double v)   { minValue  = Optional.of(v); return this; }
        public NumberTypeBuilder maxValue(double v)   { maxValue  = Optional.of(v); return this; }
        public NumberTypeBuilder enumValues(Double... v) { enumValues = List.of(v); return this; }
        public NumberType build() { return new NumberTypeImpl(minValue, maxValue, enumValues); }
    }

    public static final class ArrayTypeBuilder {
        private Optional<Integer>  minItems = Optional.empty();
        private Optional<Integer>  maxItems = Optional.empty();
        private List<Positional>   contents = new ArrayList<>();

        public ArrayTypeBuilder minItems(int v)            { minItems = Optional.of(v); return this; }
        public ArrayTypeBuilder maxItems(int v)            { maxItems = Optional.of(v); return this; }
        public ArrayTypeBuilder contents(Positional... v)  { contents = List.of(v);     return this; }
        public ArrayType build() { return new ArrayTypeImpl(minItems, maxItems, contents); }
    }

    public static final class ObjectTypeBuilder {
        private boolean              additionalProperties = false;
        private List<NamedParameter> properties = new ArrayList<>();

        public ObjectTypeBuilder additionalProperties(boolean v)    { additionalProperties = v;      return this; }
        public ObjectTypeBuilder properties(NamedParameter... v)    { properties = List.of(v);       return this; }
        public ObjectType build() { return new ObjectTypeImpl(additionalProperties, properties); }
    }

    public static final class BlobTypeBuilder {
        private List<BlobEncoding> encodings   = new ArrayList<>();
        private Optional<String>   contentType = Optional.empty();

        public BlobTypeBuilder encodings(BlobEncoding... v)  { encodings   = List.of(v);       return this; }
        public BlobTypeBuilder contentType(String v)         { contentType = Optional.of(v);   return this; }
        public BlobType build() { return new BlobTypeImpl(encodings, contentType); }
    }

    // ── Parameter builders ────────────────────────────────────────────────────

    public static final class FlagBuilder {
        private final String         name;
        private Optional<String>     description = Optional.empty();
        private boolean              allowNull   = false;
        private ParameterSource      source      = ParameterSource.COMMAND;
        private Optional<String>     shortAlias  = Optional.empty();

        private FlagBuilder(String name) { this.name = name; }
        public FlagBuilder description(String v)     { description = Optional.of(v); return this; }
        public FlagBuilder allowNull(boolean v)      { allowNull   = v;              return this; }
        public FlagBuilder source(ParameterSource v) { source      = v;              return this; }
        public FlagBuilder shortAlias(String v)      { shortAlias  = Optional.of(v); return this; }
        public Flag build() { return new FlagImpl(name, description, allowNull, source, shortAlias); }
    }

    public static final class SingleBuilder {
        private final String         name;
        private final ArgumentType   type;
        private Optional<String>     description = Optional.empty();
        private boolean              allowNull   = false;
        private ParameterSource      source      = ParameterSource.COMMAND;
        private Optional<String>     shortAlias  = Optional.empty();

        private SingleBuilder(String name, ArgumentType type) { this.name = name; this.type = type; }
        public SingleBuilder description(String v)     { description = Optional.of(v); return this; }
        public SingleBuilder allowNull(boolean v)      { allowNull   = v;              return this; }
        public SingleBuilder source(ParameterSource v) { source      = v;              return this; }
        public SingleBuilder shortAlias(String v)      { shortAlias  = Optional.of(v); return this; }
        public Single build() { return new SingleImpl(name, description, allowNull, source, shortAlias, type); }
    }

    public static final class ListParamBuilder {
        private final String         name;
        private final ArgumentType   itemType;
        private Optional<String>     description = Optional.empty();
        private boolean              allowNull   = false;
        private ParameterSource      source      = ParameterSource.COMMAND;
        private Optional<String>     shortAlias  = Optional.empty();
        private Optional<Integer>    minSize     = Optional.empty();
        private Optional<Integer>    maxSize     = Optional.empty();

        private ListParamBuilder(String name, ArgumentType itemType) { this.name = name; this.itemType = itemType; }
        public ListParamBuilder description(String v)     { description = Optional.of(v); return this; }
        public ListParamBuilder allowNull(boolean v)      { allowNull   = v;              return this; }
        public ListParamBuilder source(ParameterSource v) { source      = v;              return this; }
        public ListParamBuilder shortAlias(String v)      { shortAlias  = Optional.of(v); return this; }
        public ListParamBuilder minSize(int v)            { minSize     = Optional.of(v); return this; }
        public ListParamBuilder maxSize(int v)            { maxSize     = Optional.of(v); return this; }
        public ListParam build() { return new ListParamImpl(name, description, allowNull, source, shortAlias, itemType, minSize, maxSize); }
    }

    public static final class PositionalBuilder {
        private final int            position;
        private final ArgumentType   type;
        private String               name        = "";
        private Optional<String>     description = Optional.empty();
        private boolean              allowNull   = false;
        private ParameterSource      source      = ParameterSource.COMMAND;

        private PositionalBuilder(int position, ArgumentType type) { this.position = position; this.type = type; }
        public PositionalBuilder name(String v)            { name        = v;              return this; }
        public PositionalBuilder description(String v)     { description = Optional.of(v); return this; }
        public PositionalBuilder allowNull(boolean v)      { allowNull   = v;              return this; }
        public PositionalBuilder source(ParameterSource v) { source      = v;              return this; }
        public Positional build() { return new PositionalImpl(name, description, allowNull, source, position, type); }
    }

    // ── Auth builders ─────────────────────────────────────────────────────────

    public static final class BearerAuthBuilder {
        private Optional<String> issuer   = Optional.empty();
        private Optional<String> audience = Optional.empty();

        public BearerAuthBuilder issuer(String v)   { issuer   = Optional.of(v); return this; }
        public BearerAuthBuilder audience(String v) { audience = Optional.of(v); return this; }
        public BearerAuth build() { return new BearerAuthImpl(issuer, audience); }
    }

    public static final class ApiKeyAuthBuilder {
        private Optional<String> headerName = Optional.empty();
        private Optional<String> queryParam = Optional.empty();

        public ApiKeyAuthBuilder headerName(String v) { headerName = Optional.of(v); return this; }
        public ApiKeyAuthBuilder queryParam(String v) { queryParam = Optional.of(v); return this; }
        public ApiKeyAuth build() { return new ApiKeyAuthImpl(headerName, queryParam); }
    }

    public static final class OAuthBuilder {
        private final String   authUrl;
        private final String   tokenUrl;
        private List<String>   scopes = new ArrayList<>();
        private boolean        pkce   = false;

        private OAuthBuilder(String authUrl, String tokenUrl) { this.authUrl = authUrl; this.tokenUrl = tokenUrl; }
        public OAuthBuilder scope(String v)  { scopes.add(v); return this; }
        public OAuthBuilder pkce(boolean v)  { pkce = v;      return this; }
        public OAuthScheme build() { return new OAuthSchemeImpl(authUrl, tokenUrl, List.copyOf(scopes), pkce); }
    }

    public static final class MtlsAuthBuilder {
        private Optional<String> truststore = Optional.empty();

        public MtlsAuthBuilder truststore(String v) { truststore = Optional.of(v); return this; }
        public MtlsAuth build() { return new MtlsAuthImpl(truststore); }
    }

    // ── Core builders ─────────────────────────────────────────────────────────

    public static final class OperationResultBuilder {
        private final ArgumentType type;
        private boolean            streaming   = false;
        private Optional<String>   contentType = Optional.empty();

        private OperationResultBuilder(ArgumentType type) { this.type = type; }
        public OperationResultBuilder streaming(boolean v)   { streaming   = v;              return this; }
        public OperationResultBuilder contentType(String v)  { contentType = Optional.of(v); return this; }
        public OperationResult build() { return new OperationResultImpl(type, streaming, contentType); }
    }

    public static final class OperationErrorBuilder {
        private final String       code;
        private final String       message;
        private Optional<Integer>  httpStatus = Optional.empty();
        private Optional<Integer>  exitCode   = Optional.empty();
        private boolean            mcpIsError = false;

        private OperationErrorBuilder(String code, String message) { this.code = code; this.message = message; }
        public OperationErrorBuilder httpStatus(int v)   { httpStatus = Optional.of(v); return this; }
        public OperationErrorBuilder exitCode(int v)     { exitCode   = Optional.of(v); return this; }
        public OperationErrorBuilder mcpIsError(boolean v) { mcpIsError = v;            return this; }
        public OperationError build() { return new OperationErrorImpl(code, message, httpStatus, exitCode, mcpIsError); }
    }

    public static final class OperationBuilder {
        private final String              name;
        private Optional<String>          description = Optional.empty();
        private List<Parameter>           parameters  = new ArrayList<>();
        private OperationResult           result;
        private List<OperationError>      errors      = new ArrayList<>();
        private Optional<AuthScheme>      authOverride = Optional.empty();

        private OperationBuilder(String name) { this.name = name; }
        public OperationBuilder description(String v)      { description  = Optional.of(v); return this; }
        public OperationBuilder param(Parameter v)         { parameters.add(v);             return this; }
        public OperationBuilder result(OperationResult v)  { result       = v;              return this; }
        public OperationBuilder error(OperationError v)    { errors.add(v);                 return this; }
        public OperationBuilder auth(AuthScheme v)         { authOverride = Optional.of(v); return this; }
        public Operation build() { return new OperationImpl(name, description, List.copyOf(parameters), result, List.copyOf(errors), authOverride); }
    }

    public static final class OperationGroupBuilder {
        private final String              name;
        private Optional<String>          description = Optional.empty();
        private List<OperationGroup>      nested      = new ArrayList<>();
        private List<Operation>           operations  = new ArrayList<>();

        private OperationGroupBuilder(String name) { this.name = name; }
        public OperationGroupBuilder description(String v)   { description = Optional.of(v); return this; }
        public OperationGroupBuilder nested(OperationGroup v) { nested.add(v);               return this; }
        public OperationGroupBuilder operation(Operation v)   { operations.add(v);           return this; }
        public OperationGroup build() { return new OperationGroupImpl(name, description, List.copyOf(nested), List.copyOf(operations)); }
    }

    public static final class ApiDefinitionBuilder {
        private final String              name;
        private final String              version;
        private Optional<String>          description = Optional.empty();
        private List<OperationGroup>      groups      = new ArrayList<>();
        private List<Operation>           operations  = new ArrayList<>();
        private AuthScheme                defaultAuth;

        private ApiDefinitionBuilder(String name, String version) { this.name = name; this.version = version; }
        public ApiDefinitionBuilder description(String v)    { description = Optional.of(v); return this; }
        public ApiDefinitionBuilder group(OperationGroup v)  { groups.add(v);                return this; }
        public ApiDefinitionBuilder operation(Operation v)   { operations.add(v);            return this; }
        public ApiDefinitionBuilder auth(AuthScheme v)       { defaultAuth = v;              return this; }
        public UniApiDefinition build() { return new UniApiDefinitionImpl(name, version, description, List.copyOf(groups), List.copyOf(operations), defaultAuth); }
    }

    // ── Jackson mixins ────────────────────────────────────────────────────────

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "@type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = StringTypeImpl.class,  name = "string"),
        @JsonSubTypes.Type(value = SecretTypeImpl.class,  name = "secret"),
        @JsonSubTypes.Type(value = NumberTypeImpl.class,  name = "number"),
        @JsonSubTypes.Type(value = IntegerTypeImpl.class, name = "integer"),
        @JsonSubTypes.Type(value = BooleanTypeImpl.class, name = "boolean"),
        @JsonSubTypes.Type(value = ArrayTypeImpl.class,   name = "array"),
        @JsonSubTypes.Type(value = ObjectTypeImpl.class,  name = "object"),
        @JsonSubTypes.Type(value = BlobTypeImpl.class,    name = "blob"),
        @JsonSubTypes.Type(value = StreamInImpl.class,    name = "streamIn"),
        @JsonSubTypes.Type(value = StreamOutImpl.class,   name = "streamOut")
    })
    private interface ArgumentTypeMixin {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "@type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = FlagImpl.class,      name = "flag"),
        @JsonSubTypes.Type(value = SingleImpl.class,    name = "single"),
        @JsonSubTypes.Type(value = ListParamImpl.class, name = "list"),
        @JsonSubTypes.Type(value = PositionalImpl.class, name = "positional")
    })
    private interface ParameterMixin {}

    @JsonTypeInfo(use = JsonTypeInfo.Id.NAME, property = "@type")
    @JsonSubTypes({
        @JsonSubTypes.Type(value = BearerAuthImpl.class,  name = "bearer"),
        @JsonSubTypes.Type(value = ApiKeyAuthImpl.class,  name = "apiKey"),
        @JsonSubTypes.Type(value = OAuthSchemeImpl.class, name = "oauth"),
        @JsonSubTypes.Type(value = EnvVarAuthImpl.class,  name = "envVar"),
        @JsonSubTypes.Type(value = MtlsAuthImpl.class,    name = "mtls")
    })
    private interface AuthSchemeMixin {}
}
