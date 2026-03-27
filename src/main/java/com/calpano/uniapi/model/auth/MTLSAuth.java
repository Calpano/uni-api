package com.calpano.uniapi.model.auth;
import org.jspecify.annotations.Nullable;
/**
 * Mutual TLS: the client presents a certificate during the TLS handshake, validated by the server
 * against an optional {@link #trustStore()}. No equivalent in MCP or CLI; common in zero-trust
 * internal service meshes where no {@code Authorization} header is needed.
 */
public non-sealed interface MTLSAuth extends CertificateAuth {
    @Nullable String trustStore();
}
