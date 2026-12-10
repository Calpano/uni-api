package com.calpano.uniapi.model.impl.param;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.BooleanType;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.BooleanType}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#booleanType()}. */
public record BooleanTypeImpl(
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements BooleanType {
    public BooleanTypeImpl() { this(null); }

    @Override public BooleanType withDescription(@Nullable String description) {
        return new BooleanTypeImpl(description);
    }
}
