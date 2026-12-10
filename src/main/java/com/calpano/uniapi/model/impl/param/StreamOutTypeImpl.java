package com.calpano.uniapi.model.impl.param;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.StreamOutType;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.StreamOutType}; carries no fields — streaming mode is signalled by {@link com.calpano.uniapi.model.core.OperationResult#streaming()}. */
public record StreamOutTypeImpl(
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements StreamOutType {
    public StreamOutTypeImpl() { this(null); }

    @Override public StreamOutType withDescription(@Nullable String description) {
        return new StreamOutTypeImpl(description);
    }
}
