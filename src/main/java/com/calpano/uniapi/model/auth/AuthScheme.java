package com.calpano.uniapi.model.auth;

public sealed interface AuthScheme permits BearerAuth, ApiKeyAuth, OAuthScheme, EnvVarAuth, MtlsAuth {
}
