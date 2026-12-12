package com.calpano.uniapi.model.core;

import com.calpano.uniapi.model.param.ParameterType;

import java.util.List;

/**
 * Describes what a successful {@link Operation} returns: a {@link ParameterType}, the formats it can
 * be returned in, and a streaming flag that switches REST to SSE/chunked and CLI to NDJSON stdout.
 * See {@code doc/features/content-negotiation.adoc}.
 */
public interface OperationResult {
    ParameterType type();

    /**
     * The formats, in order of preference: the first is the default. Never empty: a result declared
     * without formats has {@link com.calpano.uniapi.model.Formats#JSON}, or
     * {@code application/octet-stream} for binary data. REST negotiates them with {@code Accept},
     * the CLI with {@code --format}, MCP with a {@code format} argument.
     */
    List<ResultFormat> formats();

    boolean streaming();

    /** How the result looks to a person; null for the generic text view. Since 2.1.0. */
    default @org.jspecify.annotations.Nullable TextView textView() {
        return null;
    }

    /** The first of {@link #formats()}. */
    default ResultFormat defaultFormat() {
        return formats().get(0);
    }
}
