package com.calpano.uniapi.model.auth;
/**
 * Sealed root of the authentication scheme hierarchy; carried by
 * {@link com.calpano.uniapi.model.core.ApiDefinition#auth()} as the default or by
 * {@link com.calpano.uniapi.model.core.Operation#auth()} as a per-operation override.
 * Subtypes: {@link CredentialAuth}, {@link FlowAuth}, {@link CertificateAuth}.
 */
public sealed interface AuthScheme permits CredentialAuth, FlowAuth, CertificateAuth {}
