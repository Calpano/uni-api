package com.calpano.uniapi.model.impl.core;

import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.model.core.TextView;
import com.calpano.uniapi.model.param.ParameterType;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.jspecify.annotations.Nullable;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Immutable record implementation of {@link OperationResult}. Constructed via {@link com.calpano.uniapi.model.ModelBuilder#result(ParameterType)}. */
// contentType and acceptableContentTypes were replaced by formats in 2.0.0
@JsonIgnoreProperties({"contentType", "acceptableContentTypes"})
public record OperationResultImpl(
    ParameterType type, List<ResultFormat> formats, boolean streaming, @Nullable TextView textView
) implements OperationResult {

    /** A result with the generic text view, as in 2.0.0. */
    public OperationResultImpl(ParameterType type, List<ResultFormat> formats, boolean streaming) {
        this(type, formats, streaming, null);
    }

    public OperationResultImpl {
        formats = formats == null || formats.isEmpty() ? List.of(Formats.defaultFor(type)) : List.copyOf(formats);
        Set<String> names = new HashSet<>(), mediaTypes = new HashSet<>();
        for (ResultFormat f : formats) {
            if (!names.add(f.name()))
                throw new IllegalArgumentException("Two result formats are named '" + f.name() + "'");
            if (!mediaTypes.add(f.mediaType()))
                throw new IllegalArgumentException("Two result formats have media type " + f.mediaType());
        }
    }
}
