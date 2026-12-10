package com.calpano.uniapi.model.impl.param;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.IntegerType;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.IntegerType}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#integerType()}. */
public record IntegerTypeImpl(
    @Nullable Long minValue, @Nullable Long maxValue, List<Long> enumValues,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements IntegerType {
    @Override public IntegerType withDescription(@Nullable String description) {
        return new IntegerTypeImpl(minValue, maxValue, enumValues, description);
    }
}
