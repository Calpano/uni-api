package com.calpano.uniapi.model.param;
/**
 * A true/false flag type; maps to {@code {"type":"boolean"}} in JSON Schema (REST/MCP) and
 * to a {@link Flag} parameter kind in CLI (presence = true, absence = false).
 */
public non-sealed interface BooleanType extends ScalarType {}
