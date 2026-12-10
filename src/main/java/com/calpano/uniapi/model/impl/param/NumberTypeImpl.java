package com.calpano.uniapi.model.impl.param;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.NumberType;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.NumberType}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#numberType()}. */
public record NumberTypeImpl(
    @Nullable Double minValue, @Nullable Double maxValue, List<Double> enumValues,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements NumberType {
    @Override public NumberType withDescription(@Nullable String description) {
        return new NumberTypeImpl(minValue, maxValue, enumValues, description);
    }
}
