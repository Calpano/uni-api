package com.calpano.uniapi.model.impl.param;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.BlobEncoding;
import com.calpano.uniapi.model.param.BlobType;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.BlobType}; encodings is a {@link com.calpano.uniapi.model.param.BlobEncoding} list. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#blobType()}. */
public record BlobTypeImpl(
    List<BlobEncoding> encodings, @Nullable String contentType,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements BlobType {
    @Override public BlobType withDescription(@Nullable String description) {
        return new BlobTypeImpl(encodings, contentType, description);
    }
}
