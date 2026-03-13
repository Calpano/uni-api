package com.calpano.uniapi.model.param;

import java.util.List;
import java.util.Optional;

public non-sealed interface BlobType extends LargeType {
    List<BlobEncoding> encodings();
    Optional<String> contentType();
}
