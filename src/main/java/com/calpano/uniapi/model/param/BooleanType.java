package com.calpano.uniapi.model.param;

import org.jspecify.annotations.Nullable;
/**
 * A true/false flag type; maps to {@code {"type":"boolean"}} in JSON Schema (REST/MCP) and
 * to a {@link Flag} parameter kind in CLI (presence = true, absence = false).
 */
public non-sealed interface BooleanType extends ScalarType {
    @Override BooleanType withDescription(@Nullable String description);
}
