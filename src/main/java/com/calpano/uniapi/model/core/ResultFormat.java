package com.calpano.uniapi.model.core;

import com.calpano.uniapi.model.param.ParameterType;
import org.jspecify.annotations.Nullable;

/**
 * One format an {@link OperationResult} can be returned in: a media type, the name a CLI flag or an
 * MCP argument uses for it, and who writes it. Built-in ones are in {@link com.calpano.uniapi.model.Formats}.
 *
 * @see <a href="https://github.com/Calpano/uni-api/blob/main/doc/features/content-negotiation.adoc">Content negotiation</a>
 */
public interface ResultFormat {

    /** The media type, without parameters: {@code application/json}, {@code text/csv}. */
    String mediaType();

    /** The name on the CLI ({@code --format csv}) and in an MCP {@code format} argument. */
    String name();

    /** Who writes this format: uni-api from the result value, or the operation itself. */
    Producer producer();

    /**
     * The schema of this representation where it is not the result type, as for a CSV document
     * produced by the operation, which is a {@code string}. Always {@code null} for {@link Producer#RENDERER}.
     */
    @Nullable ParameterType type();

    enum Producer {
        /** uni-api renders the value the operation returns: JSON, YAML, NDJSON, CSV, TSV, plain text. */
        RENDERER,
        /** The operation writes it and returns text or bytes: a PDF, an image, Markdown, XML. */
        OPERATION
    }
}
