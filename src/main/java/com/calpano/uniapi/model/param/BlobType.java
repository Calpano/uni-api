package com.calpano.uniapi.model.param;
import java.util.List;
import org.jspecify.annotations.Nullable;
/**
 * A binary blob that crosses the wire in one of the {@link BlobEncoding} encodings (Base64, file path,
 * or multipart); used for file uploads, hash inputs, and other discrete binary payloads.
 * In MCP, blobs are always Base64-encoded strings or passed as resource URIs.
 */
public non-sealed interface BlobType extends BinaryType {
    List<BlobEncoding> encodings();
    @Nullable String contentType();

    @Override BlobType withDescription(@Nullable String description);
}
