package com.calpano.uniapi.model.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/** Who to contact about the API: OpenAPI {@code info.contact}. Every field is optional. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ContactInfo(@Nullable String name, @Nullable String url, @Nullable String email) {}
