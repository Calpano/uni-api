package com.calpano.uniapi.model.auth;
import java.util.List;
/**
 * OAuth 2.0/2.1 auth with one or more {@link OAuthFlow}s (e.g. Authorization Code + PKCE for
 * user-delegated access, Client Credentials for service-to-service). Maps to OAuth 2.1 Bearer
 * in MCP HTTP transport and {@code mycli login} browser/device flows in CLI.
 */
public non-sealed interface OAuthAuth extends FlowAuth {
    List<OAuthFlow> flows();
    /** OAuth scopes required by this API. */
    List<String> requiredScopes();
}
