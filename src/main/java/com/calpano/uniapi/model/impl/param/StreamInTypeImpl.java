package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.StreamInType;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.StreamInType}; carries no fields — the stream is resolved at execution time from stdin or the request body. */
public record StreamInTypeImpl() implements StreamInType {}
