package com.calpano.uniapi.model.impl.param;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.ParameterType;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.ArrayType}; the {@code items} field holds the shared {@link com.calpano.uniapi.model.param.ParameterType} for all elements. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#arrayType(com.calpano.uniapi.model.param.ParameterType)}. */
public record ArrayTypeImpl(
    ParameterType items, int minItems, @Nullable Integer maxItems,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements ArrayType {
    @Override public ArrayType withDescription(@Nullable String description) {
        return new ArrayTypeImpl(items, minItems, maxItems, description);
    }
}
