package com.calpano.uniapi.model.auth;
import org.jspecify.annotations.Nullable;
/**
 * JWT Bearer token delivered in the {@code Authorization: Bearer} header; the token is validated
 * against the declared {@link #issuer()} and {@link #audience()} claims server-side.
 * Maps to OAuth 2.1 Bearer in MCP HTTP transport and a {@code MYAPP_TOKEN} env var in CLI.
 */
public non-sealed interface BearerAuth extends CredentialAuth {
    @Nullable String issuer();
    @Nullable String audience();
}
