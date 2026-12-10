package com.calpano.uniapi.model.impl.param;

import com.calpano.uniapi.model.param.TypeRef;

/** Immutable record implementation of {@link TypeRef}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#typeRef(String)}. */
public record TypeRefImpl(String name) implements TypeRef {
    public TypeRefImpl {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("TypeRef needs a name");
    }
}
