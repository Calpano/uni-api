package com.calpano.uniapi.model.param;
/**
 * A {@link ParameterType} that maps to a single JSON primitive; subtypes are
 * {@link StringType}, {@link IntegerType}, {@link NumberType}, and {@link BooleanType}.
 */
public sealed interface ScalarType extends ParameterType permits StringType, IntegerType, NumberType, BooleanType {}
