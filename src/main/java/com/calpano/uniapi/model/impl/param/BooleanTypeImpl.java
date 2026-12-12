package com.calpano.uniapi.model.impl.param;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.BooleanType;
/**
 * Immutable record implementation of {@link com.calpano.uniapi.model.param.BooleanType}. Constructed via
 * {@link com.calpano.uniapi.model.ParamBuilder#booleanType()}. {@code defaultValue} is absent from JSON
 * written before 2.1.0, and when not set.
 */
public record BooleanTypeImpl(
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Boolean defaultValue
) implements BooleanType {
    public BooleanTypeImpl() { this(null, null); }

    /** The 2.0.0 component: a description, no default. */
    public BooleanTypeImpl(@Nullable String description) { this(description, null); }

    @Override public BooleanType withDescription(@Nullable String description) {
        return new BooleanTypeImpl(description, defaultValue);
    }

    @Override public BooleanType defaultValue(boolean value) {
        return new BooleanTypeImpl(description, value);
    }
}
