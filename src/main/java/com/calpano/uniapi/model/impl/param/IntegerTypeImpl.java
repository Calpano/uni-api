package com.calpano.uniapi.model.impl.param;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.IntegerType;
import org.jspecify.annotations.Nullable;
import java.util.List;
/**
 * Immutable record implementation of {@link com.calpano.uniapi.model.param.IntegerType}. Constructed via
 * {@link com.calpano.uniapi.model.ParamBuilder#integerType()}. The components after {@code description} are
 * absent from JSON written before 2.1.0, and when not set.
 */
public record IntegerTypeImpl(
    @Nullable Long minValue, @Nullable Long maxValue, List<Long> enumValues,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean minExclusive,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean maxExclusive,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Long defaultValue
) implements IntegerType {
    public IntegerTypeImpl {
        enumValues = enumValues == null ? List.of() : enumValues;
    }
    /** The 2.0.0 components: inclusive bounds, no default. */
    public IntegerTypeImpl(@Nullable Long minValue, @Nullable Long maxValue, List<Long> enumValues, @Nullable String description) {
        this(minValue, maxValue, enumValues, description, false, false, null);
    }
    @Override public IntegerType withDescription(@Nullable String description) {
        return new IntegerTypeImpl(minValue, maxValue, enumValues, description, minExclusive, maxExclusive, defaultValue);
    }
}
