package com.calpano.uniapi.model.auth;
import org.jspecify.annotations.Nullable;
/**
 * Opaque API key delivered in a request header ({@link #headerName()}) or optionally a query
 * parameter ({@link #queryParamName()}); simpler than {@link BearerAuth} but coarser-grained.
 * Maps to a {@code MYAPP_API_KEY} env var in CLI and a server-side env var in MCP stdio.
 */
public non-sealed interface ApiKeyAuth extends CredentialAuth {
    String headerName();
    @Nullable String queryParamName();
}
