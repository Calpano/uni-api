package com.calpano.uniapi.model.impl.param;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.NumberType;
import org.jspecify.annotations.Nullable;
import java.util.List;
/**
 * Immutable record implementation of {@link com.calpano.uniapi.model.param.NumberType}. Constructed via
 * {@link com.calpano.uniapi.model.ParamBuilder#numberType()}. The components after {@code description} are
 * absent from JSON written before 2.1.0, and when not set.
 */
public record NumberTypeImpl(
    @Nullable Double minValue, @Nullable Double maxValue, List<Double> enumValues,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean minExclusive,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean maxExclusive,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Double defaultValue
) implements NumberType {
    public NumberTypeImpl {
        enumValues = enumValues == null ? List.of() : enumValues;
    }
    /** The 2.0.0 components: inclusive bounds, no default. */
    public NumberTypeImpl(@Nullable Double minValue, @Nullable Double maxValue, List<Double> enumValues, @Nullable String description) {
        this(minValue, maxValue, enumValues, description, false, false, null);
    }
    @Override public NumberType withDescription(@Nullable String description) {
        return new NumberTypeImpl(minValue, maxValue, enumValues, description, minExclusive, maxExclusive, defaultValue);
    }
}
