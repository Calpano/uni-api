package com.calpano.uniapi.model.impl.auth;
import com.calpano.uniapi.model.auth.OAuthAuth;
import com.calpano.uniapi.model.auth.OAuthFlow;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.auth.OAuthAuth}; aggregates one or more {@link com.calpano.uniapi.model.auth.OAuthFlow} instances. Constructed via {@link com.calpano.uniapi.model.AuthBuilder#oauthAuth()}. */
public record OAuthAuthImpl(List<OAuthFlow> flows, List<String> requiredScopes) implements OAuthAuth {}
