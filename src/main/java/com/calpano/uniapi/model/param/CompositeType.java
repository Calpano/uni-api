package com.calpano.uniapi.model.param;
/**
 * A {@link ParameterType} composed of other types; subtypes are {@link ArrayType} (ordered list)
 * and {@link ObjectType} (named properties map).
 */
public sealed interface CompositeType extends ParameterType permits ArrayType, ObjectType {}
