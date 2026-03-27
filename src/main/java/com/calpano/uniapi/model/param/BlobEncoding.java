package com.calpano.uniapi.model.param;
/**
 * Supported encodings for a {@link BlobType} value that determine how binary data crosses the wire;
 * {@code BASE64} is the universal fallback, {@code FILE_PATH} is CLI-native,
 * and {@code MULTIPART} is REST-native ({@code multipart/form-data}).
 */
public enum BlobEncoding { BASE64, FILE_PATH, MULTIPART }
