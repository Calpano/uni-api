package com.calpano.uniapi.model.auth;
import java.util.Map;
import org.jspecify.annotations.Nullable;
/**
 * A single OAuth 2.x grant flow within an {@link OAuthAuth} scheme; carries the token endpoint,
 * the optional authorization endpoint (required for {@link OAuthFlowType#AUTHORIZATION_CODE_PKCE}),
 * and a map of scope names to human-readable descriptions.
 */
public interface OAuthFlow {
    OAuthFlowType type();
    /** Required for AUTHORIZATION_CODE_PKCE and IMPLICIT flows. */
    @Nullable String authorizationUrl();
    String tokenUrl();
    /** scope name → description */
    Map<String, String> scopes();
    /** CLI-only: local redirect server config for code-exchange flows. Null means use adapter defaults. */
    @Nullable LocalRedirectConfig localRedirect();
}
