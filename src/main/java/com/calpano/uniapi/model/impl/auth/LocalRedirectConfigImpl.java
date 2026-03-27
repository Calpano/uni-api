package com.calpano.uniapi.model.impl.auth;

import com.calpano.uniapi.model.auth.LocalRedirectConfig;

/** Immutable record implementation of {@link LocalRedirectConfig}. Constructed via {@link com.calpano.uniapi.model.AuthBuilder#localRedirect(int, String, int)}. */
public record LocalRedirectConfigImpl(int port, String path, int timeoutSeconds) implements LocalRedirectConfig {}
