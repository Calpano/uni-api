package com.calpano.uniapi.model.impl.auth;
import com.calpano.uniapi.model.auth.MTLSAuth;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.auth.MTLSAuth}. Constructed via {@link com.calpano.uniapi.model.AuthBuilder#mtls()}. */
public record MTLSAuthImpl(@Nullable String trustStore) implements MTLSAuth {}
