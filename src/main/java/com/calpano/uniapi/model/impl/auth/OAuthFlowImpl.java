package com.calpano.uniapi.model.impl.auth;
import com.calpano.uniapi.model.auth.LocalRedirectConfig;
import com.calpano.uniapi.model.auth.OAuthFlow;
import com.calpano.uniapi.model.auth.OAuthFlowType;
import org.jspecify.annotations.Nullable;
import java.util.Map;
/** Immutable record implementation of {@link com.calpano.uniapi.model.auth.OAuthFlow}; one grant type per instance, multiple flows compose an {@link com.calpano.uniapi.model.auth.OAuthAuth}. Constructed via {@link com.calpano.uniapi.model.AuthBuilder#oauthFlow(com.calpano.uniapi.model.auth.OAuthFlowType, String)}. */
public record OAuthFlowImpl(
    OAuthFlowType type, @Nullable String authorizationUrl,
    String tokenUrl, Map<String, String> scopes,
    @Nullable LocalRedirectConfig localRedirect
) implements OAuthFlow {}
