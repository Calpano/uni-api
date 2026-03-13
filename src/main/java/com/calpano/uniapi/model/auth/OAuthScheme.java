package com.calpano.uniapi.model.auth;

import java.util.List;

public non-sealed interface OAuthScheme extends AuthScheme {
    String authUrl();
    String tokenUrl();
    List<String> scopes();
    boolean pkce();
}
