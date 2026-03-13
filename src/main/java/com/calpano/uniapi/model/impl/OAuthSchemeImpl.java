package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.auth.OAuthScheme;

import java.util.List;

public record OAuthSchemeImpl(
        String authUrl,
        String tokenUrl,
        List<String> scopes,
        boolean pkce
) implements OAuthScheme {}
