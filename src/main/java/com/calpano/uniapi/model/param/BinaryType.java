package com.calpano.uniapi.model.param;
/**
 * A {@link ParameterType} for non-text binary data; subtypes are {@link BlobType} (discrete blob),
 * {@link StreamInType} (input stream), and {@link StreamOutType} (output stream).
 */
public sealed interface BinaryType extends ParameterType permits BlobType, StreamInType, StreamOutType {}
