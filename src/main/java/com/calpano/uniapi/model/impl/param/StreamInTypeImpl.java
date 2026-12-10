package com.calpano.uniapi.model.impl.param;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.StreamInType;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.StreamInType}; carries no fields — the stream is resolved at execution time from stdin or the request body. */
public record StreamInTypeImpl(
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements StreamInType {
    public StreamInTypeImpl() { this(null); }

    @Override public StreamInType withDescription(@Nullable String description) {
        return new StreamInTypeImpl(description);
    }
}
