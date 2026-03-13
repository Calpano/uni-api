package com.calpano.uniapi.model.param;

public sealed interface JsonType extends ArgumentType permits StringType, NumberType, BooleanType, ArrayType, ObjectType {
}
