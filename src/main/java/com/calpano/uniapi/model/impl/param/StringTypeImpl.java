package com.calpano.uniapi.model.impl.param;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.StringType;
import org.jspecify.annotations.Nullable;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
/**
 * Immutable record implementation of {@link com.calpano.uniapi.model.param.StringType}. Constructed via
 * {@link com.calpano.uniapi.model.ParamBuilder#stringType()}. The components after {@code description}
 * are absent from JSON written before 2.1.0, and read as their defaults.
 */
public record StringTypeImpl(
    @Nullable Integer minLength, @Nullable Integer maxLength,
    @Nullable String pattern, @Nullable String format,
    List<String> enumValues,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String patternDescription,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean enumCaseInsensitive,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) Map<String, String> enumSynonyms,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean notBlank,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String enumOptionalPrefix,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String defaultValue,
    @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> enumOptionalPrefixValues
) implements StringType {
    public StringTypeImpl {
        enumValues = enumValues == null ? List.of() : enumValues;
        enumOptionalPrefixValues = enumOptionalPrefixValues == null ? List.of() : List.copyOf(enumOptionalPrefixValues);
        enumSynonyms = enumSynonyms == null || enumSynonyms.isEmpty() ? Map.of()
                : Collections.unmodifiableMap(new LinkedHashMap<>(enumSynonyms));
    }
    /** The 2.0.0 components: no pattern description, case-sensitive enum, no synonyms. */
    public StringTypeImpl(@Nullable Integer minLength, @Nullable Integer maxLength, @Nullable String pattern,
                          @Nullable String format, List<String> enumValues, @Nullable String description) {
        this(minLength, maxLength, pattern, format, enumValues, description, null, false, Map.of(), false, null, null, List.of());
    }
    /** The components of 2.1.0 before round 4: no optional prefix, no default. */
    public StringTypeImpl(@Nullable Integer minLength, @Nullable Integer maxLength, @Nullable String pattern,
                          @Nullable String format, List<String> enumValues, @Nullable String description,
                          @Nullable String patternDescription, boolean enumCaseInsensitive,
                          Map<String, String> enumSynonyms, boolean notBlank) {
        this(minLength, maxLength, pattern, format, enumValues, description, patternDescription, enumCaseInsensitive,
                enumSynonyms, notBlank, null, null, List.of());
    }
    /** The components of 2.1.0 before round 5: the optional prefix applies to every enum value. */
    public StringTypeImpl(@Nullable Integer minLength, @Nullable Integer maxLength, @Nullable String pattern,
                          @Nullable String format, List<String> enumValues, @Nullable String description,
                          @Nullable String patternDescription, boolean enumCaseInsensitive,
                          Map<String, String> enumSynonyms, boolean notBlank, @Nullable String enumOptionalPrefix,
                          @Nullable String defaultValue) {
        this(minLength, maxLength, pattern, format, enumValues, description, patternDescription, enumCaseInsensitive,
                enumSynonyms, notBlank, enumOptionalPrefix, defaultValue, List.of());
    }
    @Override public StringType withDescription(@Nullable String description) {
        return new StringTypeImpl(minLength, maxLength, pattern, format, enumValues, description,
                patternDescription, enumCaseInsensitive, enumSynonyms, notBlank, enumOptionalPrefix, defaultValue,
                enumOptionalPrefixValues);
    }
}
