package com.calpano.uniapi.model.impl.auth;
import com.calpano.uniapi.model.auth.EnvVarAuth;
/** Immutable record implementation of {@link com.calpano.uniapi.model.auth.EnvVarAuth}. Constructed directly via {@link com.calpano.uniapi.model.AuthBuilder#envVarAuth(String)}. */
public record EnvVarAuthImpl(String envVarName) implements EnvVarAuth {}
