package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.core.Callback;
import com.calpano.uniapi.model.core.Operation;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.Callback}; the {@code payload} is an {@link com.calpano.uniapi.model.core.Operation} describing the shape of the server's POST. Constructed via {@link com.calpano.uniapi.model.ModelBuilder2#callback(String, String, com.calpano.uniapi.model.core.Operation)}. */
public record CallbackImpl(
    String name, @Nullable String description, String urlExpression, Operation payload
) implements Callback {}
