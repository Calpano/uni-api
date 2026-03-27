package com.calpano.uniapi.model.param;
/**
 * Wire-location hint for a {@link Parameter} in REST; consumed by the REST adapter to place the value
 * in the path, query string, header, body, or cookie. CLI and MCP adapters treat all parameters as
 * named inputs regardless of this hint. {@code COOKIE_ENV_VAR} unifies HTTP cookies with CLI env vars.
 */
public enum ParameterBinding { BODY, QUERY, PATH, HEADER, COOKIE_ENV_VAR }
