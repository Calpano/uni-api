package com.calpano.uniapi.model.impl.core;

import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.model.param.ParameterType;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/** Immutable record implementation of {@link ResultFormat}. Constructed via {@link Formats}. */
public record ResultFormatImpl(
    String mediaType, String name, Producer producer,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable ParameterType type
) implements ResultFormat {
    public ResultFormatImpl {
        if (mediaType == null || !mediaType.matches("[\\w.+-]+/[\\w.+-]+"))
            throw new IllegalArgumentException("Not a media type: '" + mediaType + "'");
        if (name == null || !name.matches("[a-z0-9][a-z0-9-]*"))
            throw new IllegalArgumentException("Format name must be lower case letters, digits and '-': '" + name + "'");
        if (producer == Producer.RENDERER && Formats.renderingOf(mediaType) == null)
            throw new IllegalArgumentException("uni-api cannot render " + mediaType + "; use Formats.produced");
        if (producer == Producer.RENDERER && type != null)
            throw new IllegalArgumentException("A rendered format has no schema of its own: " + mediaType);
    }
}
