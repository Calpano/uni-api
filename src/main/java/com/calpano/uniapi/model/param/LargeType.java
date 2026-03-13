package com.calpano.uniapi.model.param;

public sealed interface LargeType extends ArgumentType permits BlobType, StreamIn, StreamOut {
}
