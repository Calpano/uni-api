package com.calpano.uniapi.model.impl.param;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;

import com.calpano.uniapi.model.param.TypeRef;

/** Immutable record implementation of {@link TypeRef}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#typeRef(String)}. */
public record TypeRefImpl(String name,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements TypeRef {
    public TypeRefImpl {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("TypeRef needs a name");
    }

    public TypeRefImpl(String name) { this(name, null); }

    @Override public TypeRef withDescription(@Nullable String description) {
        return new TypeRefImpl(name, description);
    }
}
