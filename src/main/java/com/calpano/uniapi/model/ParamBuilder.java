package com.calpano.uniapi.model;

import com.calpano.uniapi.model.impl.param.*;
import com.calpano.uniapi.model.param.*;
import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * Factory methods and builders for all {@link ParameterType} and {@link Parameter} subtypes.
 * Type entry points: {@link #stringType()}, {@link #integerType()}, {@link #numberType()},
 * {@link #booleanType()}, {@link #arrayType(ParameterType)}, {@link #objectType()},
 * {@link #blobType()}, {@link #secretType()}, {@link #streamIn()}, {@link #streamOut()}, {@link #typeRef(String)}.
 * Parameter entry points: {@link #flag(String)}, {@link #single(String, ParameterType)},
 * {@link #list(String, ParameterType)}, {@link #positional(int, ParameterType)}.
 */
public class ParamBuilder {

    // ── Type factories ────────────────────────────────────────────────────────

    public static StringTypeBuilder  stringType()   { return new StringTypeBuilder(); }
    public static SecretTypeBuilder  secretType()   { return new SecretTypeBuilder(); }
    public static NumberTypeBuilder  numberType()   { return new NumberTypeBuilder(); }
    public static IntegerTypeBuilder integerType()  { return new IntegerTypeBuilder(); }
    public static BooleanType        booleanType()  { return new BooleanTypeImpl(); }
    public static ArrayTypeBuilder   arrayType(ParameterType items) { return new ArrayTypeBuilder(items); }
    public static ObjectTypeBuilder  objectType()   { return new ObjectTypeBuilder(); }
    public static BlobTypeBuilder    blobType()     { return new BlobTypeBuilder(); }
    public static StreamInType       streamIn()     { return new StreamInTypeImpl(); }
    public static StreamOutType      streamOut()    { return new StreamOutTypeImpl(); }
    /** A reference to the type registered under {@code name} with {@link ModelBuilder.ApiDefinitionBuilder#type(String, ParameterType)}. */
    public static TypeRef            typeRef(String name) { return new TypeRefImpl(name); }

    // ── Parameter factories ───────────────────────────────────────────────────

    public static FlagBuilder         flag(String name)                              { return new FlagBuilder(name); }
    public static SingleParamBuilder  single(String name, ParameterType type)        { return new SingleParamBuilder(name, type); }
    public static ListParamBuilder    list(String name, ParameterType itemType)      { return new ListParamBuilder(name, itemType); }
    public static PositionalBuilder   positional(int index, ParameterType type)      { return new PositionalBuilder(index, type); }

    // ── Type builders ─────────────────────────────────────────────────────────

    public static class StringTypeBuilder {
        protected @Nullable String description = null;
        protected @Nullable Integer minLength  = null;
        protected @Nullable Integer maxLength  = null;
        protected @Nullable String  pattern    = null;
        protected @Nullable String  format     = null;
        protected List<String>      enumValues = new ArrayList<>();

        public StringTypeBuilder minLength(int v)        { minLength  = v; return this; }
        public StringTypeBuilder maxLength(int v)        { maxLength  = v; return this; }
        public StringTypeBuilder pattern(String v)       { pattern    = v; return this; }
        public StringTypeBuilder format(String v)        { format     = v; return this; }
        public StringTypeBuilder enumValues(String... v) { enumValues = List.of(v); return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public StringTypeBuilder description(String v) { description = v; return this; }
        public StringType build() {
            return new StringTypeImpl(minLength, maxLength, pattern, format, List.copyOf(enumValues), description);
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

        public NumberTypeBuilder minValue(double v)       { minValue  = v; return this; }
        public NumberTypeBuilder maxValue(double v)       { maxValue  = v; return this; }
        public NumberTypeBuilder enumValues(Double... v)  { enumValues = List.of(v); return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public NumberTypeBuilder description(String v) { description = v; return this; }
        public NumberType build() { return new NumberTypeImpl(minValue, maxValue, List.copyOf(enumValues), description); }
    }

    public static final class IntegerTypeBuilder {
        private @Nullable String description = null;
        private @Nullable Long minValue  = null;
        private @Nullable Long maxValue  = null;
        private List<Long>     enumValues = new ArrayList<>();

        public IntegerTypeBuilder minValue(long v)       { minValue  = v; return this; }
        public IntegerTypeBuilder maxValue(long v)       { maxValue  = v; return this; }
        public IntegerTypeBuilder enumValues(Long... v)  { enumValues = List.of(v); return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public IntegerTypeBuilder description(String v) { description = v; return this; }
        public IntegerType build() { return new IntegerTypeImpl(minValue, maxValue, List.copyOf(enumValues), description); }
    }

    public static final class ArrayTypeBuilder {
        private @Nullable String description = null;
        private final ParameterType  items;
        private int                  minItems = 0;
        private @Nullable Integer    maxItems = null;

        private ArrayTypeBuilder(ParameterType items) { this.items = items; }
        public ArrayTypeBuilder minItems(int v) { minItems = v; return this; }
        public ArrayTypeBuilder maxItems(int v) { maxItems = v; return this; }
        /** What a value of this type means; see {@link ParameterType#description()}. */
        public ArrayTypeBuilder description(String v) { description = v; return this; }
        public ArrayType build() { return new ArrayTypeImpl(items, minItems, maxItems, description); }
    }

    public static final class ObjectTypeBuilder {
        private @Nullable String description = null;
        private Map<String, ParameterType> properties          = new LinkedHashMap<>();
        private List<String>               required            = new ArrayList<>();
        private boolean                    additionalProperties = false;

        public ObjectTypeBuilder property(String name, ParameterType type)        { properties.put(name, type); return this; }
        public ObjectTypeBuilder required(String... names)                         { required = List.of(names); return this; }
        public ObjectTypeBuilder additionalProperties(boolean v)                   { additionalProperties = v;  return this; }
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

        private SingleParamBuilder(String name, ParameterType type) { this.name = name; this.type = type; }
        public SingleParamBuilder description(String v)       { description = v; return this; }
        public SingleParamBuilder required(boolean v)         { required    = v; return this; }
        public SingleParamBuilder allowNull(boolean v)        { allowNull   = v; return this; }
        public SingleParamBuilder source(ParameterSource v)   { source      = v; return this; }
        public SingleParamBuilder shortAlias(String v)        { shortAlias  = v; return this; }
        public SingleParamBuilder binding(ParameterBinding v) { binding     = v; return this; }
        public SingleParam build() {
            return new SingleParamImpl(name, description, required, allowNull, source, shortAlias, type, binding);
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

        private ListParamBuilder(String name, ParameterType itemType) { this.name = name; this.itemType = itemType; }
        public ListParamBuilder description(String v)        { description = v; return this; }
        public ListParamBuilder required(boolean v)          { required    = v; return this; }
        public ListParamBuilder allowNull(boolean v)         { allowNull   = v; return this; }
        public ListParamBuilder source(ParameterSource v)    { source      = v; return this; }
        public ListParamBuilder shortAlias(String v)         { shortAlias  = v; return this; }
        public ListParamBuilder minSize(int v)               { minSize     = v; return this; }
        public ListParamBuilder maxSize(int v)               { maxSize     = v; return this; }
        public ListParamBuilder binding(ParameterBinding v)  { binding     = v; return this; }
        public ListParam build() {
            return new ListParamImpl(name, description, required, allowNull, source, shortAlias, itemType, minSize, maxSize, binding);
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

        private PositionalBuilder(int index, ParameterType type) { this.index = index; this.type = type; }
        public PositionalBuilder name(String v)              { name        = v; return this; }
        public PositionalBuilder description(String v)       { description = v; return this; }
        public PositionalBuilder required(boolean v)         { required    = v; return this; }
        public PositionalBuilder allowNull(boolean v)        { allowNull   = v; return this; }
        public PositionalBuilder source(ParameterSource v)   { source      = v; return this; }
        public PositionalBuilder binding(ParameterBinding v) { binding     = v; return this; }
        public PositionalParam build() {
            return new PositionalParamImpl(name, description, required, allowNull, source, binding, index, type);
        }
    }
}
