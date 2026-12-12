package com.calpano.uniapi.format;

import com.calpano.uniapi.executor.Rendered;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.model.core.ResultFormat.Producer;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/**
 * A result in its chosen format, ready to write: text, or bytes for a binary format.
 * Built by {@link #of}, which every adapter uses.
 */
public record ResultOutput(String mediaType, @Nullable String text, byte @Nullable [] bytes) {

    public boolean isText() {
        return text != null;
    }

    public byte[] asBytes() {
        return text != null ? text.getBytes(StandardCharsets.UTF_8) : bytes;
    }

    /**
     * Writes {@code value}, as the executor returned it for {@code op}, in {@code format}.
     * A {@link Rendered} value passes through as it is. For a format uni-api renders, the value is
     * rendered. For one the operation produces, the value must be a {@link String}, {@code byte[]} or
     * {@link InputStream}.
     *
     * @throws IllegalStateException if the operation returned something it cannot be written as
     */
    public static ResultOutput of(Operation op, ResultFormat format, @Nullable Object value, ApiDefinition def,
                                  ResultRenderer.Audience audience) {
        return of(op, format, value, def, audience, null);
    }

    /**
     * {@link #of(Operation, ResultFormat, Object, ApiDefinition, ResultRenderer.Audience)} for output in {@code
     * charset}, which the JSON of nested values in a rendered table or fields view is escaped for
     * ({@link ResultRenderer#escapedFor}). Decided 2026-12-12 (round-33 feedback).
     */
    public static ResultOutput of(Operation op, ResultFormat format, @Nullable Object value, ApiDefinition def,
                                  ResultRenderer.Audience audience, java.nio.charset.@Nullable Charset charset) {
        if (value instanceof Rendered r) return content(r.mediaType(), r.content());
        if (format.producer() == Producer.RENDERER) {
            String text = ResultRenderer.render(Formats.renderingOf(format.mediaType()), value,
                    op.result() != null ? op.result().type() : null,
                    op.result() != null ? op.result().textView() : null, def, audience, charset);
            return new ResultOutput(format.mediaType(), text, null);
        }
        if (value instanceof InputStream in) {
            try (in) {
                return content(format.mediaType(), in.readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException("Reading the " + format.name() + " result of " + op.name(), e);
            }
        }
        if (value instanceof String || value instanceof byte[]) return content(format.mediaType(), value);
        throw new IllegalStateException("Operation '" + op.name() + "' must return a String, byte[] or InputStream"
                + " for format " + format.name() + " (" + format.mediaType() + "), not "
                + (value == null ? "null" : value.getClass().getName()));
    }

    private static ResultOutput content(String mediaType, Object content) {
        if (content instanceof String s) return new ResultOutput(mediaType, s, null);
        byte[] b = (byte[]) content;
        // bytes of a text format are text, so that a terminal and MCP can show them
        return Formats.isText(mediaType)
                ? new ResultOutput(mediaType, new String(b, StandardCharsets.UTF_8), null)
                : new ResultOutput(mediaType, null, b);
    }
}
