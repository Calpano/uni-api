package com.calpano.uniapi.model.impl.auth;
import com.calpano.uniapi.model.auth.ApiKeyAuth;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.auth.ApiKeyAuth}. Constructed via {@link com.calpano.uniapi.model.AuthBuilder#apiKey(String)}. */
public record ApiKeyAuthImpl(String headerName, @Nullable String queryParamName) implements ApiKeyAuth {}
