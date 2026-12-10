package com.calpano.uniapi.executor;

/**
 * A result value already written in a format: the operation produced it, or a remote server did.
 * Adapters pass it through unchanged. {@code content} is a {@link String} for text, a {@code byte[]} otherwise.
 */
public record Rendered(String mediaType, Object content) {
    public Rendered {
        if (!(content instanceof String) && !(content instanceof byte[]))
            throw new IllegalArgumentException("Rendered content must be a String or a byte[], not "
                    + (content == null ? "null" : content.getClass().getName()));
    }
}
