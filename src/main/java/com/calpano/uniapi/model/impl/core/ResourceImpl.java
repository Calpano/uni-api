package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.core.Resource;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.Resource}; exactly one of {@code uri} or {@code uriTemplate} should be present. Constructed via {@link com.calpano.uniapi.model.ModelBuilder2#resource(String)}. */
public record ResourceImpl(
    String name, @Nullable String description,
    @Nullable String uri, @Nullable String uriTemplate, @Nullable String mimeType
) implements Resource {}
