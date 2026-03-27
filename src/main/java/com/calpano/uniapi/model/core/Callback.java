package com.calpano.uniapi.model.core;
import org.jspecify.annotations.Nullable;

/**
 * A server-initiated async notification POSTed to a runtime URL after an {@link Operation} completes;
 * REST-native (OpenAPI {@code callbacks} object). No CLI or MCP equivalent — CLI uses polling,
 * MCP has the LLM re-invoke the tool.
 */
public interface Callback {
    String name();
    @Nullable String description();
    /** OpenAPI runtime expression resolving to the callback URL at runtime, e.g. {$request.body#/callbackUrl} */
    String urlExpression();
    /** The shape of the POST the server will send to the callback URL. */
    Operation payload();
}
