package com.calpano.uniapi.model.impl;

import com.calpano.uniapi.model.param.BlobEncoding;
import com.calpano.uniapi.model.param.BlobType;

import java.util.List;
import java.util.Optional;

public record BlobTypeImpl(
        List<BlobEncoding> encodings,
        Optional<String> contentType
) implements BlobType {}
