package com.calpano.uniapi.io;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.AnyType;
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
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SecretType;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StringType;
import com.calpano.uniapi.model.param.TypeRef;

import com.calpano.uniapi.validation.Enums;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Writes the JSON Schema of a type or parameter as a {@code Map}, with every constraint argument
 * validation enforces: {@code enum}, {@code minimum}, {@code maximum}, {@code minLength},
 * {@code maxLength}, {@code pattern}, {@code format}, {@code items}, {@code minItems}, {@code maxItems},
 * {@code properties}, {@code required} and {@code additionalProperties} as the type says it. The live
 * OpenAPI document ({@code OpenApiSpecGenerator}) and the MCP {@code inputSchema} use it, so that a caller
 * sees what is checked.
 */
public final class JsonSchemas {

    /** On a string schema: what its {@code pattern} means ({@code StringType.patternDescription()}). */
    public static final String PATTERN_DESCRIPTION_EXTENSION = "x-uniapi-pattern-description";
    /**
     * On a string schema: its {@code enum} is matched regardless of case ({@code StringType.enumCaseInsensitive()}).
     * Such an enum, and one with synonyms, is written {@code anyOf: [{enum: [canonical values]}, {pattern: any
     * case of every spelling}]} (with synonyms only: {@code {enum: [synonyms]}} as the second), so that a
     * schema-validating client accepts what the server accepts, and the canonical values, which the executor
     * gets, stay listed in an {@code enum} of their own. See {@code doc/features/argument-validation.adoc}.
     */
    public static final String ENUM_CASE_INSENSITIVE_EXTENSION = "x-uniapi-enum-case-insensitive";
    /**
     * On a string schema: other spellings of its {@code enum} values, synonym → canonical value
     * ({@code StringType.enumSynonyms()}). See {@link #ENUM_CASE_INSENSITIVE_EXTENSION} for how such an enum is
     * written.
     */
    public static final String ENUM_SYNONYMS_EXTENSION = "x-uniapi-enum-synonyms";

    /**
     * On a string schema: a prefix that may be left out of an enum value or synonym that has it
     * ({@code StringType.enumOptionalPrefix()}). The {@code anyOf} of the enum spells out the forms it accepts,
     * so a standard validator agrees.
     */
    public static final String ENUM_OPTIONAL_PREFIX_EXTENSION = "x-uniapi-enum-optional-prefix";
    /**
     * The enum values the optional prefix applies to, where not all ({@code StringType.enumOptionalPrefixValues()});
     * absent for all. The {@code anyOf} of the enum spells out only the forms it accepts.
     */
    public static final String ENUM_OPTIONAL_PREFIX_VALUES_EXTENSION = "x-uniapi-enum-optional-prefix-values";

    /** On a string schema: the value must not be blank ({@code StringType.notBlank()}). */
    public static final String NOT_BLANK_EXTENSION = "x-uniapi-not-blank";
    /** The {@code pattern} that says "not blank" where the type has no pattern of its own. */
    public static final String NOT_BLANK_PATTERN = "\\S";
    /**
     * A JSON transport may send one item for an array ({@code ArrayType.acceptSingle()},
     * {@code ListParam.acceptSingle()}): on the schema {@code anyOf: [array, item]} that says so, which a standard
     * validator applies; on the array schema itself where a single item could not be enough ({@code minItems}
     * above 1).
     */
    public static final String ACCEPT_SINGLE_EXTENSION = "x-uniapi-accept-single";
    /** On the array schema of a list parameter: the separator that splits one text value ({@code ListParam.split()}). */
    public static final String SPLIT_EXTENSION = "x-uniapi-split";

    private final String refPrefix;

    /** @param refPrefix where named types are, such as {@code #/components/schemas/} or {@code #/$defs/} */
    public JsonSchemas(String refPrefix) {
        this.refPrefix = refPrefix;
    }

    /** The schema of a type, with its description. */
    public Map<String, Object> type(ParameterType t) {
        Map<String, Object> schema = bare(t);
        if (t.description() != null) schema.put("description", t.description());
        return schema;
    }

    /** The schema of a parameter's argument: a flag is a boolean, a list an array of its items. */
    public Map<String, Object> param(Parameter p) {
        Map<String, Object> schema = paramBare(p);
        if (p.defaultValue() != null) schema.put("default", p.defaultValue());
        return schema;
    }

    private Map<String, Object> paramBare(Parameter p) {
        return switch (p) {
            case Flag ignored -> new LinkedHashMap<>(Map.of("type", "boolean"));
            case SingleParam s -> type(s.type());
            case PositionalParam pos -> type(pos.type());
            case ListParam l -> {
                Map<String, Object> s = new LinkedHashMap<>();
                s.put("type", "array");
                s.put("items", type(l.itemType()));
                if (l.minSize() > 0) s.put("minItems", l.minSize());
                if (l.maxSize() != null) s.put("maxItems", l.maxSize());
                if (l.split() != null) s.put(SPLIT_EXTENSION, l.split());
                yield l.acceptSingle() ? acceptingSingle(s, type(l.itemType()), l.minSize()) : s;
            }
        };
    }

    /**
     * Whether a caller must give this parameter: it is {@code required}, and neither the auth layer nor
     * an environment variable supplies it (validation exempts those too).
     */
    public static boolean mustGive(ApiDefinition def, Parameter p) {
        if (!p.required() || p.source() == ParameterSource.AUTH) return false;
        // a declared default is filled in where the caller gives none
        if (com.calpano.uniapi.validation.Arguments.defaultOf(def, p) != null) return false;
        ParameterType t = switch (p) {
            case SingleParam s -> s.type();
            case PositionalParam pos -> pos.type();
            default -> null;
        };
        try {
            return t == null || !(def.resolve(t) instanceof SecretType);
        } catch (IllegalArgumentException unresolvable) {
            return true;
        }
    }

    /** The named types an operation's parameters refer to, also through other named types. */
    public static Set<String> referencedTypes(ApiDefinition def, Operation op) {
        Set<String> names = new LinkedHashSet<>();
        for (Parameter p : def.paramsOf(op)) {
            switch (p) {
                case SingleParam s -> collect(def, s.type(), names);
                case PositionalParam pos -> collect(def, pos.type(), names);
                case ListParam l -> collect(def, l.itemType(), names);
                case Flag ignored -> { }
            }
        }
        return names;
    }

    /** The named types a type refers to, also through other named types. */
    public static Set<String> referencedTypes(ApiDefinition def, ParameterType type) {
        Set<String> names = new LinkedHashSet<>();
        collect(def, type, names);
        return names;
    }

    private static void collect(ApiDefinition def, ParameterType t, Set<String> names) {
        switch (t) {
            case TypeRef ref -> {
                if (names.add(ref.name()) && def.types().get(ref.name()) != null)
                    collect(def, def.types().get(ref.name()), names);
            }
            case ArrayType at -> collect(def, at.items(), names);
            case ObjectType ot -> ot.properties().values().forEach(v -> collect(def, v, names));
            default -> { }
        }
    }

    /**
     * {@code anyOf: [array, item]} with {@link #ACCEPT_SINGLE_EXTENSION}, and the split separator, for an array
     * that takes a single item too; the array with the extension where one item is too few.
     */
    private static Map<String, Object> acceptingSingle(Map<String, Object> array, Map<String, Object> item, int minItems) {
        Map<String, Object> s = new LinkedHashMap<>();
        if (minItems > 1) {
            array.put(ACCEPT_SINGLE_EXTENSION, true);
            return array;
        }
        Object split = array.remove(SPLIT_EXTENSION);
        s.put("anyOf", List.of(array, item));
        s.put(ACCEPT_SINGLE_EXTENSION, true);
        if (split != null) s.put(SPLIT_EXTENSION, split);
        return s;
    }

    private Map<String, Object> bare(ParameterType t) {
        Map<String, Object> s = new LinkedHashMap<>();
        switch (t) {
            case TypeRef ref -> s.put("$ref", refPrefix + ref.name());
            case SecretType ignored -> {
                s.put("type", "string");
                s.put("format", "password");
            }
            case StringType st -> {
                s.put("type", "string");
                if (st.minLength() != null) s.put("minLength", st.minLength());
                if (st.maxLength() != null) s.put("maxLength", st.maxLength());
                if (st.pattern() != null) s.put("pattern", st.pattern());
                else if (st.notBlank()) s.put("pattern", NOT_BLANK_PATTERN);
                if (st.notBlank()) s.put(NOT_BLANK_EXTENSION, true);
                if (st.patternDescription() != null) s.put(PATTERN_DESCRIPTION_EXTENSION, st.patternDescription());
                if (st.format() != null) s.put("format", st.format());
                if (Enums.acceptsMore(st)) s.put("anyOf", List.of(
                        new LinkedHashMap<>(Map.of("enum", st.enumValues())),
                        st.enumCaseInsensitive()
                                ? new LinkedHashMap<>(Map.of("pattern", Enums.anyCasePattern(st)))
                                : new LinkedHashMap<>(Map.of("enum", Enums.otherSpellings(st)))));
                else if (!st.enumValues().isEmpty()) s.put("enum", st.enumValues());
                if (st.enumCaseInsensitive()) s.put(ENUM_CASE_INSENSITIVE_EXTENSION, true);
                if (!st.enumSynonyms().isEmpty()) s.put(ENUM_SYNONYMS_EXTENSION, st.enumSynonyms());
                if (st.enumOptionalPrefix() != null) s.put(ENUM_OPTIONAL_PREFIX_EXTENSION, st.enumOptionalPrefix());
                if (!st.enumOptionalPrefixValues().isEmpty())
                    s.put(ENUM_OPTIONAL_PREFIX_VALUES_EXTENSION, st.enumOptionalPrefixValues());
                if (st.defaultValue() != null) s.put("default", st.defaultValue());
            }
            case IntegerType it -> {
                s.put("type", "integer");
                if (it.minValue() != null) s.put(it.minExclusive() ? "exclusiveMinimum" : "minimum", it.minValue());
                if (it.maxValue() != null) s.put(it.maxExclusive() ? "exclusiveMaximum" : "maximum", it.maxValue());
                if (!it.enumValues().isEmpty()) s.put("enum", it.enumValues());
                if (it.defaultValue() != null) s.put("default", it.defaultValue());
            }
            case NumberType nt -> {
                s.put("type", "number");
                if (nt.minValue() != null) s.put(nt.minExclusive() ? "exclusiveMinimum" : "minimum", nt.minValue());
                if (nt.maxValue() != null) s.put(nt.maxExclusive() ? "exclusiveMaximum" : "maximum", nt.maxValue());
                if (!nt.enumValues().isEmpty()) s.put("enum", nt.enumValues());
                if (nt.defaultValue() != null) s.put("default", nt.defaultValue());
            }
            case BooleanType bt -> {
                s.put("type", "boolean");
                if (bt.defaultValue() != null) s.put("default", bt.defaultValue());
            }
            case ArrayType at -> {
                s.put("type", "array");
                s.put("items", type(at.items()));
                if (at.minItems() > 0) s.put("minItems", at.minItems());
                if (at.maxItems() != null) s.put("maxItems", at.maxItems());
                if (at.acceptSingle()) return acceptingSingle(s, type(at.items()), at.minItems());
            }
            case ObjectType ot -> {
                s.put("type", "object");
                if (!ot.properties().isEmpty()) {
                    Map<String, Object> props = new LinkedHashMap<>();
                    ot.properties().forEach((k, v) -> props.put(k, type(v)));
                    s.put("properties", props);
                }
                if (!ot.required().isEmpty()) s.put("required", ot.required());
                if (ot.additionalProperties() != null) s.put("additionalProperties", ot.additionalProperties());
            }
            case BinaryType ignored -> {
                s.put("type", "string");
                s.put("format", "binary");
            }
            case AnyType ignored -> { }   // the empty schema: any JSON value
        }
        return s;
    }
}
