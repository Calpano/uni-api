package com.calpano.uniapi.model.param;
/**
 * Delivery mechanisms for a {@link SecretType} value; controls how the sensitive string reaches
 * the server without exposing it in CLI process lists, MCP arguments, or REST logs.
 */
public enum SecretDelivery { ENV_VAR, HEADER, PROMPT, COOKIE }
