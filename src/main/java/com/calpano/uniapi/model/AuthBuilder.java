package com.calpano.uniapi.model;

import com.calpano.uniapi.model.auth.*;
import com.calpano.uniapi.model.impl.auth.*;
import org.jspecify.annotations.Nullable;

import java.util.*;

/**
 * Factory methods and builders for all {@link com.calpano.uniapi.model.auth.AuthScheme} subtypes.
 * Entry points: {@link #bearerAuth()}, {@link #apiKey(String)}, {@link #envVarAuth(String)},
 * {@link #oauthAuth()}, {@link #oauthFlow(OAuthFlowType, String)}, {@link #mtls()}.
 */
public class AuthBuilder {

    public static BearerAuthBuilder      bearerAuth()                          { return new BearerAuthBuilder(); }
    public static ApiKeyAuthBuilder      apiKey(String headerName)             { return new ApiKeyAuthBuilder(headerName); }
    public static EnvVarAuth             envVarAuth(String varName)            { return new EnvVarAuthImpl(varName); }
    public static OAuthAuthBuilder       oauthAuth()                           { return new OAuthAuthBuilder(); }
    public static OAuthFlowBuilder       oauthFlow(OAuthFlowType type, String tokenUrl) { return new OAuthFlowBuilder(type, tokenUrl); }
    public static MTLSAuthBuilder        mtls()                                { return new MTLSAuthBuilder(); }
    /** Builds a {@link LocalRedirectConfig} for CLI PKCE flows. Port 0 = ephemeral. */
    public static LocalRedirectConfig    localRedirect(int port, String path, int timeoutSeconds) {
        return new LocalRedirectConfigImpl(port, path, timeoutSeconds);
    }

    public static final class BearerAuthBuilder {
        private @Nullable String issuer   = null;
        private @Nullable String audience = null;

        public BearerAuthBuilder issuer(String v)   { issuer   = v; return this; }
        public BearerAuthBuilder audience(String v) { audience = v; return this; }
        public BearerAuth build() { return new BearerAuthImpl(issuer, audience); }
    }

    public static final class ApiKeyAuthBuilder {
        private final String     headerName;
        private @Nullable String queryParamName = null;

        private ApiKeyAuthBuilder(String headerName) { this.headerName = headerName; }
        public ApiKeyAuthBuilder queryParamName(String v) { queryParamName = v; return this; }
        public ApiKeyAuth build() { return new ApiKeyAuthImpl(headerName, queryParamName); }
    }

    public static final class OAuthFlowBuilder {
        private final OAuthFlowType        type;
        private final String               tokenUrl;
        private @Nullable String           authorizationUrl = null;
        private Map<String, String>        scopes           = new LinkedHashMap<>();
        private @Nullable LocalRedirectConfig localRedirect = null;

        private OAuthFlowBuilder(OAuthFlowType type, String tokenUrl) {
            this.type = type; this.tokenUrl = tokenUrl;
        }
        public OAuthFlowBuilder authorizationUrl(String v)              { authorizationUrl = v;   return this; }
        public OAuthFlowBuilder scope(String name, String desc)          { scopes.put(name, desc); return this; }
        public OAuthFlowBuilder localRedirect(LocalRedirectConfig v)     { localRedirect   = v;   return this; }
        public OAuthFlow build() {
            return new OAuthFlowImpl(type, authorizationUrl, tokenUrl, Collections.unmodifiableMap(new LinkedHashMap<>(scopes)), localRedirect);
        }
    }

    public static final class OAuthAuthBuilder {
        private List<OAuthFlow> flows          = new ArrayList<>();
        private List<String>    requiredScopes = new ArrayList<>();

        public OAuthAuthBuilder flow(OAuthFlow v)         { flows.add(v);          return this; }
        public OAuthAuthBuilder requiredScope(String v)   { requiredScopes.add(v); return this; }
        public OAuthAuth build() { return new OAuthAuthImpl(List.copyOf(flows), List.copyOf(requiredScopes)); }
    }

    public static final class MTLSAuthBuilder {
        private @Nullable String trustStore = null;

        public MTLSAuthBuilder trustStore(String v) { trustStore = v; return this; }
        public MTLSAuth build() { return new MTLSAuthImpl(trustStore); }
    }
}
