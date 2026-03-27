package com.calpano.uniapi.model.auth;
/**
 * Auth that requires a multi-step authorization flow before calls can be made; currently permits
 * only {@link OAuthAuth}. Contrasts with {@link CredentialAuth}, which presents a static value
 * on every call without a prior flow.
 */
public sealed interface FlowAuth extends AuthScheme permits OAuthAuth {}
