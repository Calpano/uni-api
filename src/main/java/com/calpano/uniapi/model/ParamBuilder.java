package com.calpano.uniapi.model;

import com.calpano.uniapi.model.impl.param.*;
import com.calpano.uniapi.model.param.*;
import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * Factory methods and builders for all {@link ParameterType} and {@link Parameter} subtypes.
 * Type entry points: {@link #stringType()}, {@link #integerType()}, {@link #numberType()},
 * {@link #booleanType()}, {@link #arrayType(ParameterType)}, {@link #objectType()},
 * {@link #blobType()}, {@link #secretType()}, {@link #streamIn()}, {@link #streamOut()}, {@link #typeRef(String)},
 * {@link #anyType()}.
 * Parameter entry points: {@link #flag(String)}, {@link #single(String, ParameterType)},
 * {@link #list(String, ParameterType)}, {@link #positional(int, ParameterType)}.
 */
public class ParamBuilder {

    // ── Type factories ────────────────────────────────────────────────────────

    public static StringTypeBuilder  stringType()   { return new StringTypeBuilder(); }
    public static SecretTypeBuilder  secretType()   { return new SecretTypeBuilder(); }
    public static NumberTypeBuilder  numberType()   { return new NumberTypeBuilder(); }
    public static IntegerTypeBuilder integerType()  { return new IntegerTypeBuilder(); }
    /**
     * A boolean type. It is the type itself, with the builder methods {@code description(..)} and
     * {@code build()}, so it can be used as a type directly or built like the others.
     */
    public static BooleanType        booleanType()  { return new BooleanTypeImpl(); }
    public static ArrayTypeBuilder   arrayType(ParameterType items) { return new ArrayTypeBuilder(items); }
    public static ObjectTypeBuilder  objectType()   { return new ObjectTypeBuilder(); }
    public static BlobTypeBuilder    blobType()     { return new BlobTypeBuilder(); }
    public static StreamInType       streamIn()     { return new StreamInTypeImpl(); }
    public static StreamOutType      streamOut()    { return new StreamOutTypeImpl(); }
    /** A reference to the type registered under {@code name} with {@link ModelBuilder.ApiDefinitionBuilder#type(String, ParameterType)}. */
    public static TypeRef            typeRef(String name) { return new TypeRefImpl(name); }
    /** Any JSON value; see {@link AnyType}. */
    public static AnyType            anyType()      { return new AnyTypeImpl(); }

    // ── Parameter factories ───────────────────────────────────────────────────

    public static FlagBuilder         flag(String name)                              { return new FlagBuilder(name); }
    public static SingleParamBuilder  single(String name, ParameterType type)        { return new SingleParamBuilder(name, type); }
    public static ListParamBuilder    list(String name, ParameterType itemType)      { return new ListParamBuilder(name, itemType); }
    public static PositionalBuilder   positional(int index, ParameterType type)      { return new PositionalBuilder(index, type); }

    // ── Type builders ─────────────────────────────────────────────────────────

    /** A declared default must be a valid value of its type; {@code what} names the builder in the message. */
    private static void checkDefault(ParameterType type, Object value, String what) {
        var violations = com.calpano.uniapi.validation.ArgumentValidator.checkValue(EmptyApi.DEF, type, value, "default",
                com.calpano.uniapi.validation.Validation.STRICT, false);
        if (!violations.isEmpty())
            throw new IllegalArgumentException("The default of " + what + " is invalid: " + violations.get(0));
    }

    /** Made on first use, not when this class loads: {@code build()} of an API uses this class. */
    private static final class EmptyApi {
        static final com.calpano.uniapi.model.core.ApiDefinition DEF = ModelBuilder.api("defaults", "0").build();
    }

    public static class StringTypeBuilder {
        protected @Nullable String description = null;
        protected @Nullable Integer minLength  = null;
        protected @Nullable Integer maxLength  = null;
        protected @Nullable String  pattern    = null;
        protected @Nullable String  patternDescription = null;
        protected @Nullable String  format     = null;
        protected List<String>      enumValues = new ArrayList<>();
        protected boolean           enumCaseInsensitive = false;
        protected Map<String, String> enumSynonyms = new LinkedHashMap<>();
        protected boolean           notBlank = false;
        protected @Nullable String  enumOptionalPrefix = null;
        protected List<String>      enumOptionalPrefixValues = List.of();
        protected @Nullable String  defaultValue = null;

        public StringTypeBuilder minLength(int v)        { minLength  = v; return this; }
        public StringTypeBuilder maxLength(int v)        { maxLength  = v; return this; }
        public StringTypeBuilder pattern(String v)       { pattern    = v; return this; }
        /**
         * A pattern and what it means, a noun phrase that completes "must be …":
         * {@code pattern("^[a-z][a-z0-9-]*$", "a lowercase name (a-z, 0-9 and -)")}. Validation messages
         * say the description instead of the regular expression; see {@link StringType#patternDescription()}.
         */
        public StringTypeBuilder pattern(String v, String description) {
            pattern = v;
            patternDescription = description;
            return this;
        }
        public StringTypeBuilder format(String v)        { format     = v; return this; }
        /** The allowed values, each in the spelling the executor gets. */
        public StringTypeBuilder enumValues(String... v) { enumValues = List.of(v); return this; }
        /** Accept the enum values (and synonyms) in any case; the executor gets the canonical spelling. */
        public StringTypeBuilder caseInsensitive()       { enumCaseInsensitive = true; return this; }
        /** Accept {@code synonym} for the enum value {@code canonical}; the executor gets {@code canonical}. */
        public StringTypeBuilder synonym(String synonym, String canonical) {
            enumSynonyms.put(synonym, canonical);
            return this;
        }
        /**
         * A value must contain a character that is not white space: {@code ""} and {@code "  "} are rejected
         * ({@code must not be blank}). See {@link StringType#notBlank()}.
         */
        public StringTypeBuilder notBlank()              { notBlank = true; return this; }
        /**
         * A rule instead of a synonym per value: {@code prefix} may be left out of an enum value (or synonym) that
         * has it; it is never added to one that does not. {@code enumValues("@red", "@blue", "none")
         * .optionalPrefix("@")} accepts {@code red} for {@code @red}, and not {@code @none}; the executor gets
         * {@code @red}. See {@link StringType#enumOptionalPrefix()}.
         */
        public StringTypeBuilder optionalPrefix(String prefix) {
            if (prefix == null || prefix.isEmpty()) throw new IllegalArgumentException("Empty prefix");
            enumOptionalPrefix = prefix;
            enumOptionalPrefixValues = List.of();
            return this;
        }
        /**
         * {@link #optionalPrefix(String)} for some enum values only, named in their canonical spelling:
         * {@code enumValues("@red", "@blue", "@auto").optionalPrefix("@", "@red", "@blue")} accepts {@code red}, and
         * not {@code auto}. Each value must have the prefix. See {@link StringType#enumOptionalPrefixValues()}.
         */
        public StringTypeBuilder optionalPrefix(String prefix, String... values) {
            optionalPrefix(prefix);
            if (values.length == 0) throw new IllegalArgumentException("optionalPrefix(prefix, values...) needs values");
            enumOptionalPrefixValues = List.of(values);
            return this;
        }
        /** The value a parameter of this type gets when not given; see {@link ParameterType#defaultValue()}. */
        public StringTypeBuilder defaultValue(String v)  { defaultValue = v; return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public StringTypeBuilder description(String v) { description = v; return this; }
        /**
         * @throws IllegalArgumentException if a synonym maps to no enum value, or is an enum value itself,
         *                                  if case-insensitivity, synonyms or an optional prefix are asked for
         *                                  without enum values, or if the default breaks the type
         */
        public StringType build() {
            if ((enumCaseInsensitive || !enumSynonyms.isEmpty() || enumOptionalPrefix != null) && enumValues.isEmpty())
                throw new IllegalArgumentException("caseInsensitive(), synonym() and optionalPrefix() need enumValues(...)");
            for (Map.Entry<String, String> e : enumSynonyms.entrySet()) {
                if (!enumValues.contains(e.getValue()))
                    throw new IllegalArgumentException("Synonym '" + e.getKey() + "' maps to '" + e.getValue()
                            + "', which is not one of the enum values " + enumValues);
                if (enumValues.contains(e.getKey()))
                    throw new IllegalArgumentException("Synonym '" + e.getKey() + "' is an enum value itself");
            }
            for (String v : enumOptionalPrefixValues) {
                if (!enumValues.contains(v))
                    throw new IllegalArgumentException("optionalPrefix(\"" + enumOptionalPrefix + "\", ...) names '" + v
                            + "', which is not one of the enum values " + enumValues);
                if (!v.startsWith(enumOptionalPrefix))
                    throw new IllegalArgumentException("optionalPrefix(\"" + enumOptionalPrefix + "\", ...) names '" + v
                            + "', which does not start with the prefix; the prefix may only be left out, not added");
            }
            if (enumOptionalPrefix != null && enumValues.stream().noneMatch(v -> v.startsWith(enumOptionalPrefix))
                    && enumSynonyms.keySet().stream().noneMatch(v -> v.startsWith(enumOptionalPrefix)))
                throw new IllegalArgumentException("optionalPrefix(\"" + enumOptionalPrefix + "\"): no enum value or synonym"
                        + " starts with it, and the prefix may only be left out, not added");
            StringType type = new StringTypeImpl(minLength, maxLength, pattern, format, List.copyOf(enumValues), description,
                    patternDescription, enumCaseInsensitive, enumSynonyms, notBlank, enumOptionalPrefix, null, enumOptionalPrefixValues);
            if (defaultValue == null) return type;
            // the default as the executor gets it: the canonical spelling
            checkDefault(type, defaultValue, "stringType()");
            String canonical = com.calpano.uniapi.validation.Enums.canonical(type, defaultValue);
            return new StringTypeImpl(minLength, maxLength, pattern, format, List.copyOf(enumValues), description,
                    patternDescription, enumCaseInsensitive, enumSynonyms, notBlank, enumOptionalPrefix,
                    canonical != null ? canonical : defaultValue, enumOptionalPrefixValues);
        }
    }

    public static final class SecretTypeBuilder {
        private @Nullable String description = null;
        private List<SecretDelivery> delivery = new ArrayList<>();

        public SecretTypeBuilder delivery(SecretDelivery... v) { delivery = List.of(v); return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public SecretTypeBuilder description(String v) { description = v; return this; }
        public SecretType build() { return new SecretTypeImpl(List.copyOf(delivery), description); }
    }

    public static final class NumberTypeBuilder {
        private @Nullable String description = null;
        private @Nullable Double minValue  = null;
        private @Nullable Double maxValue  = null;
        private List<Double>     enumValues = new ArrayList<>();
        private boolean          minExclusive = false;
        private boolean          maxExclusive = false;
        private @Nullable Double defaultValue = null;

        public NumberTypeBuilder minValue(double v)       { minValue  = v; minExclusive = false; return this; }
        public NumberTypeBuilder maxValue(double v)       { maxValue  = v; maxExclusive = false; return this; }
        /** A lower bound, excluded when {@code exclusive}: {@code minValue(0, true)} is "more than 0". */
        public NumberTypeBuilder minValue(double v, boolean exclusive) { minValue = v; minExclusive = exclusive; return this; }
        /** An upper bound, excluded when {@code exclusive}: {@code maxValue(1, true)} is "less than 1". */
        public NumberTypeBuilder maxValue(double v, boolean exclusive) { maxValue = v; maxExclusive = exclusive; return this; }
        /** More than {@code v}: JSON Schema {@code exclusiveMinimum}. */
        public NumberTypeBuilder exclusiveMinValue(double v) { return minValue(v, true); }
        /** Less than {@code v}: JSON Schema {@code exclusiveMaximum}. */
        public NumberTypeBuilder exclusiveMaxValue(double v) { return maxValue(v, true); }
        /** The value a parameter of this type gets when not given; see {@link ParameterType#defaultValue()}. */
        public NumberTypeBuilder defaultValue(double v)   { defaultValue = v; return this; }
        public NumberTypeBuilder enumValues(Double... v)  { enumValues = List.of(v); return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public NumberTypeBuilder description(String v) { description = v; return this; }
        /** @throws IllegalArgumentException if the default breaks the type */
        public NumberType build() {
            NumberType type = new NumberTypeImpl(minValue, maxValue, List.copyOf(enumValues), description, minExclusive,
                    maxExclusive, defaultValue);
            if (defaultValue != null) checkDefault(type, defaultValue, "numberType()");
            return type;
        }
    }

    public static final class IntegerTypeBuilder {
        private @Nullable String description = null;
        private @Nullable Long minValue  = null;
        private @Nullable Long maxValue  = null;
        private List<Long>     enumValues = new ArrayList<>();
        private boolean        minExclusive = false;
        private boolean        maxExclusive = false;
        private @Nullable Long defaultValue = null;

        public IntegerTypeBuilder minValue(long v)       { minValue  = v; minExclusive = false; return this; }
        public IntegerTypeBuilder maxValue(long v)       { maxValue  = v; maxExclusive = false; return this; }
        /** A lower bound, excluded when {@code exclusive}: {@code minValue(0, true)} is "more than 0". */
        public IntegerTypeBuilder minValue(long v, boolean exclusive) { minValue = v; minExclusive = exclusive; return this; }
        /** An upper bound, excluded when {@code exclusive}: {@code maxValue(10, true)} is "less than 10". */
        public IntegerTypeBuilder maxValue(long v, boolean exclusive) { maxValue = v; maxExclusive = exclusive; return this; }
        /** More than {@code v}: JSON Schema {@code exclusiveMinimum}. */
        public IntegerTypeBuilder exclusiveMinValue(long v) { return minValue(v, true); }
        /** Less than {@code v}: JSON Schema {@code exclusiveMaximum}. */
        public IntegerTypeBuilder exclusiveMaxValue(long v) { return maxValue(v, true); }
        /** The value a parameter of this type gets when not given; see {@link ParameterType#defaultValue()}. */
        public IntegerTypeBuilder defaultValue(long v)   { defaultValue = v; return this; }
        public IntegerTypeBuilder enumValues(Long... v)  { enumValues = List.of(v); return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public IntegerTypeBuilder description(String v) { description = v; return this; }
        /** @throws IllegalArgumentException if the default breaks the type */
        public IntegerType build() {
            IntegerType type = new IntegerTypeImpl(minValue, maxValue, List.copyOf(enumValues), description, minExclusive,
                    maxExclusive, defaultValue);
            if (defaultValue != null) checkDefault(type, defaultValue, "integerType()");
            return type;
        }
    }

    public static final class ArrayTypeBuilder {
        private @Nullable String description = null;
        private final ParameterType  items;
        private int                  minItems = 0;
        private @Nullable Integer    maxItems = null;

        private ArrayTypeBuilder(ParameterType items) { this.items = items; }
        private boolean              acceptSingle = false;
        public ArrayTypeBuilder minItems(int v) { minItems = v; return this; }
        /** A JSON transport may send a single item for the array; see {@link ArrayType#acceptSingle()}. */
        public ArrayTypeBuilder acceptSingle()  { acceptSingle = true; return this; }
        public ArrayTypeBuilder maxItems(int v) { maxItems = v; return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public ArrayTypeBuilder description(String v) { description = v; return this; }
        public ArrayType build() { return new ArrayTypeImpl(items, minItems, maxItems, description, acceptSingle); }
    }

    public static final class ObjectTypeBuilder {
        private @Nullable String description = null;
        private Map<String, ParameterType> properties          = new LinkedHashMap<>();
        private List<String>               required            = new ArrayList<>();
        private @Nullable Boolean          additionalProperties = null;

        public ObjectTypeBuilder property(String name, ParameterType type)        { properties.put(name, type); return this; }
        public ObjectTypeBuilder required(String... names)                         { required = List.of(names); return this; }
        /**
         * Whether properties other than the declared ones are allowed; {@code null}, the default, leaves
         * it unsaid. See {@link ObjectType#additionalProperties()}.
         */
        public ObjectTypeBuilder additionalProperties(@Nullable Boolean v)         { additionalProperties = v;  return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public ObjectTypeBuilder description(String v) { description = v; return this; }
        public ObjectType build() {
            return new ObjectTypeImpl(Collections.unmodifiableMap(new LinkedHashMap<>(properties)), List.copyOf(required), additionalProperties, description);
        }
    }

    public static final class BlobTypeBuilder {
        private @Nullable String description = null;
        private List<BlobEncoding>   encodings   = new ArrayList<>();
        private @Nullable String     contentType = null;

        public BlobTypeBuilder encodings(BlobEncoding... v) { encodings   = List.of(v); return this; }
        public BlobTypeBuilder contentType(String v)        { contentType = v;          return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public BlobTypeBuilder description(String v) { description = v; return this; }
        public BlobType build() { return new BlobTypeImpl(List.copyOf(encodings), contentType, description); }
    }

    // ── Parameter builders ────────────────────────────────────────────────────

    public static final class FlagBuilder {
        private final String              name;
        private @Nullable String          description = null;
        private boolean                   required    = false;
        private boolean                   allowNull   = false;
        private @Nullable ParameterSource source      = null;
        private @Nullable String          shortAlias  = null;
        private @Nullable ParameterBinding binding    = null;

        private FlagBuilder(String name) { this.name = name; }
        public FlagBuilder description(String v)         { description = v; return this; }
        public FlagBuilder required(boolean v)           { required    = v; return this; }
        public FlagBuilder allowNull(boolean v)          { allowNull   = v; return this; }
        public FlagBuilder source(ParameterSource v)     { source      = v; return this; }
        public FlagBuilder shortAlias(String v)          { shortAlias  = v; return this; }
        public FlagBuilder binding(ParameterBinding v)   { binding     = v; return this; }
        public Flag build() {
            return new FlagImpl(name, description, required, allowNull, source, shortAlias, binding);
        }
    }

    public static final class SingleParamBuilder {
        private final String              name;
        private final ParameterType       type;
        private @Nullable String          description = null;
        private boolean                   required    = false;
        private boolean                   allowNull   = false;
        private @Nullable ParameterSource source      = null;
        private @Nullable String          shortAlias  = null;
        private @Nullable ParameterBinding binding    = null;

        private @Nullable Object          defaultValue = null;

        private SingleParamBuilder(String name, ParameterType type) { this.name = name; this.type = type; }
        /**
         * The value the executor gets when the caller does not give this parameter, as a JSON value; see
         * {@link Parameter#defaultValue()}. A parameter with a default need not be given.
         */
        public SingleParamBuilder defaultValue(Object v)      { defaultValue = v; return this; }
        public SingleParamBuilder description(String v)       { description = v; return this; }
        public SingleParamBuilder required(boolean v)         { required    = v; return this; }
        public SingleParamBuilder allowNull(boolean v)        { allowNull   = v; return this; }
        public SingleParamBuilder source(ParameterSource v)   { source      = v; return this; }
        public SingleParamBuilder shortAlias(String v)        { shortAlias  = v; return this; }
        public SingleParamBuilder binding(ParameterBinding v) { binding     = v; return this; }
        public SingleParam build() {
            return new SingleParamImpl(name, description, required, allowNull, source, shortAlias, type, binding, defaultValue);
        }
    }

    public static final class ListParamBuilder {
        private final String              name;
        private final ParameterType       itemType;
        private @Nullable String          description = null;
        private boolean                   required    = false;
        private boolean                   allowNull   = false;
        private @Nullable ParameterSource source      = null;
        private @Nullable String          shortAlias  = null;
        private int                       minSize     = 0;
        private @Nullable Integer         maxSize     = null;
        private @Nullable ParameterBinding binding    = null;
        private @Nullable String          split       = null;
        private boolean                   acceptSingle = false;

        private @Nullable Object          defaultValue = null;

        private ListParamBuilder(String name, ParameterType itemType) { this.name = name; this.itemType = itemType; }
        /**
         * The list the executor gets when the caller does not give this parameter: {@code defaultValue(List.of("open"))};
         * see {@link Parameter#defaultValue()}.
         */
        public ListParamBuilder defaultValue(List<?> v)      { defaultValue = List.copyOf(v); return this; }
        public ListParamBuilder description(String v)        { description = v; return this; }
        public ListParamBuilder required(boolean v)          { required    = v; return this; }
        public ListParamBuilder allowNull(boolean v)         { allowNull   = v; return this; }
        public ListParamBuilder source(ParameterSource v)    { source      = v; return this; }
        public ListParamBuilder shortAlias(String v)         { shortAlias  = v; return this; }
        public ListParamBuilder minSize(int v)               { minSize     = v; return this; }
        public ListParamBuilder maxSize(int v)               { maxSize     = v; return this; }
        public ListParamBuilder binding(ParameterBinding v)  { binding     = v; return this; }
        /**
         * Also split one text value at {@code separator}: {@code split(",")} lets {@code --status open,done}
         * stand for {@code --status open --status done}. See {@link ListParam#split()}.
         *
         * @throws IllegalArgumentException for an empty separator
         */
        public ListParamBuilder split(String separator) {
            if (separator == null || separator.isEmpty()) throw new IllegalArgumentException("Empty separator");
            split = separator;
            return this;
        }
        /** A JSON transport may send a single value for the list; see {@link ListParam#acceptSingle()}. */
        public ListParamBuilder acceptSingle()               { acceptSingle = true; return this; }
        public ListParam build() {
            return new ListParamImpl(name, description, required, allowNull, source, shortAlias, itemType, minSize, maxSize,
                    binding, split, acceptSingle, defaultValue);
        }
    }

    public static final class PositionalBuilder {
        private final int                 index;
        private final ParameterType       type;
        private String                    name        = "";
        private @Nullable String          description = null;
        private boolean                   required    = true;
        private boolean                   allowNull   = false;
        private @Nullable ParameterSource source      = null;
        private @Nullable ParameterBinding binding    = null;

        private @Nullable Object          defaultValue = null;

        private PositionalBuilder(int index, ParameterType type) { this.index = index; this.type = type; }
        /** The value the executor gets when the positional is left out; see {@link Parameter#defaultValue()}. */
        public PositionalBuilder defaultValue(Object v)      { defaultValue = v; return this; }
        public PositionalBuilder name(String v)              { name        = v; return this; }
        public PositionalBuilder description(String v)       { description = v; return this; }
        public PositionalBuilder required(boolean v)         { required    = v; return this; }
        public PositionalBuilder allowNull(boolean v)        { allowNull   = v; return this; }
        public PositionalBuilder source(ParameterSource v)   { source      = v; return this; }
        public PositionalBuilder binding(ParameterBinding v) { binding     = v; return this; }
        public PositionalParam build() {
            return new PositionalParamImpl(name, description, required, allowNull, source, binding, index, type, defaultValue);
        }
    }
}
