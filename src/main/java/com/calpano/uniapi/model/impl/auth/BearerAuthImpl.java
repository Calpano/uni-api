package com.calpano.uniapi.model.impl.auth;
import com.calpano.uniapi.model.auth.BearerAuth;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.auth.BearerAuth}. Constructed via {@link com.calpano.uniapi.model.AuthBuilder#bearerAuth()}. */
public record BearerAuthImpl(@Nullable String issuer, @Nullable String audience) implements BearerAuth {}
