package com.calpano.uniapi.model.auth;
/**
 * Token read from a named environment variable ({@link #envVarName()}); the primary auth mechanism
 * for MCP stdio transport (injected via the client's {@code mcpServers} config) and for CLI tools.
 * Equivalent to {@link com.calpano.uniapi.model.param.ParameterBinding#COOKIE_ENV_VAR} ambient session values.
 */
public non-sealed interface EnvVarAuth extends CredentialAuth {
    String envVarName();
}
