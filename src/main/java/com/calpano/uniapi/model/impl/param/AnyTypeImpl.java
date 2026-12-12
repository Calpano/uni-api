package com.calpano.uniapi.model.impl.param;

import com.calpano.uniapi.model.param.AnyType;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/** Immutable record implementation of {@link AnyType}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#anyType()}. */
public record AnyTypeImpl(
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements AnyType {
    public AnyTypeImpl() { this(null); }
    @Override public AnyType withDescription(@Nullable String description) {
        return new AnyTypeImpl(description);
    }
}
