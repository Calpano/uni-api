package com.calpano.uniapi.model.auth;
/**
 * Auth based on a TLS client certificate presented during the TLS handshake; currently permits
 * only {@link MTLSAuth}. Contrasts with {@link CredentialAuth}, which uses application-layer
 * credentials rather than transport-layer certificates.
 */
public sealed interface CertificateAuth extends AuthScheme permits MTLSAuth {}
