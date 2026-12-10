package com.calpano.uniapi.model.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/** A server the API is published at: OpenAPI {@code servers}. Documentation only; adapters do not bind to it. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ServerInfo(String url, @Nullable String description) {
    public ServerInfo {
        if (url == null || url.isBlank()) throw new IllegalArgumentException("Server url must not be blank");
    }
}
