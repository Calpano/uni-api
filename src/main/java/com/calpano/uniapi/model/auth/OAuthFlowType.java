package com.calpano.uniapi.model.auth;
/**
 * The OAuth 2.x grant type for an {@link OAuthFlow}; determines which endpoints are required
 * and how the client obtains an access token.
 */
public enum OAuthFlowType { AUTHORIZATION_CODE_PKCE, CLIENT_CREDENTIALS, DEVICE_CODE, IMPLICIT }
