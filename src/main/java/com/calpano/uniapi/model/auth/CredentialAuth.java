package com.calpano.uniapi.model.auth;
/**
 * Auth based on a static credential value presented on every call; no user interaction required.
 * Subtypes: {@link BearerAuth} (JWT), {@link ApiKeyAuth} (opaque key), {@link EnvVarAuth} (env var).
 */
public sealed interface CredentialAuth extends AuthScheme permits BearerAuth, ApiKeyAuth, EnvVarAuth {}
