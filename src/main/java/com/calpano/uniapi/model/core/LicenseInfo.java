package com.calpano.uniapi.model.core;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * The license the API is offered under: OpenAPI {@code info.license}. {@code identifier} is an SPDX
 * expression (OpenAPI 3.1+); {@code url} is the license text.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record LicenseInfo(String name, @Nullable String identifier, @Nullable String url) {
    public LicenseInfo {
        if (name == null || name.isBlank()) throw new IllegalArgumentException("License name must not be blank");
    }
}
