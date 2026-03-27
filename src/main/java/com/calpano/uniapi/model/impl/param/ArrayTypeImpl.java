package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.ParameterType;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.ArrayType}; the {@code items} field holds the shared {@link com.calpano.uniapi.model.param.ParameterType} for all elements. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#arrayType(com.calpano.uniapi.model.param.ParameterType)}. */
public record ArrayTypeImpl(
    ParameterType items, int minItems, @Nullable Integer maxItems
) implements ArrayType {}
