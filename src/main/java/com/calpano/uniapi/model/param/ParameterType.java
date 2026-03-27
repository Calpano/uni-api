package com.calpano.uniapi.model.param;
/**
 * Sealed root of the parameter type hierarchy; every {@link Parameter} carries a ParameterType
 * that constrains its value and drives JSON Schema generation for REST and MCP.
 * Subtypes: {@link ScalarType}, {@link CompositeType}, {@link BinaryType}, {@link SecretType}.
 */
public sealed interface ParameterType permits ScalarType, CompositeType, BinaryType, SecretType {}
