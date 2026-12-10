package com.calpano.uniapi.model.param;

import org.jspecify.annotations.Nullable;
/**
 * An input stream flowing into the operation; maps to a stdin pipe in CLI, a request body stream
 * ({@code application/octet-stream}) in REST, and a Base64 string or resource URI in MCP
 * (which has no native streaming input concept).
 */
public non-sealed interface StreamInType extends BinaryType {
    @Override StreamInType withDescription(@Nullable String description);
}
