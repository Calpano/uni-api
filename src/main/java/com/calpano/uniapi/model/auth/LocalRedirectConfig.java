package com.calpano.uniapi.model.auth;

/**
 * CLI-only hint for the temporary local HTTP server spawned during an
 * {@link OAuthFlowType#AUTHORIZATION_CODE_PKCE} or {@link OAuthFlowType#IMPLICIT} auth flow.
 * The CLI adapter listens on {@link #port()}/{@link #path()} for the one-shot redirect from
 * the OAuth provider, then shuts the server down. REST and MCP adapters ignore this entirely.
 */
public interface LocalRedirectConfig {
    /** TCP port for the local redirect server. {@code 0} means auto-assign an ephemeral port. */
    int port();
    /** URL path the OAuth provider must redirect to, e.g. {@code "/callback"}. */
    String path();
    /** Seconds to wait for the redirect before aborting the flow. */
    int timeoutSeconds();
}
