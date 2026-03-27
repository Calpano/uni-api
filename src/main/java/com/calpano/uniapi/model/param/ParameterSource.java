package com.calpano.uniapi.model.param;
/**
 * Who supplies the value of a {@link Parameter} at call time: {@code COMMAND} means the caller passes
 * it explicitly (a regular flag or positional), {@code AUTH} means the auth layer supplies it
 * (a token from env var or header that must never be a user-visible CLI flag or MCP argument).
 */
public enum ParameterSource {
    /** Supplied by the caller as an explicit argument. */
    COMMAND,
    /** Supplied by the auth layer (token, cookie, env var). Never a user-visible flag. */
    AUTH
}
