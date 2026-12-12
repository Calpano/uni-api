package com.calpano.uniapi.model.param;

import org.jspecify.annotations.Nullable;
/**
 * Sealed root of the parameter type hierarchy; every {@link Parameter} carries a ParameterType
 * that constrains its value and drives JSON Schema generation for REST and MCP.
 * Subtypes: {@link ScalarType}, {@link CompositeType}, {@link BinaryType}, {@link SecretType}, and
 * {@link TypeRef}, a reference to a named type of the API, and {@link AnyType}, any JSON value.
 */
public sealed interface ParameterType permits ScalarType, CompositeType, BinaryType, SecretType, TypeRef, AnyType {

    /**
     * What a value of this type means: the {@code description} of its JSON Schema. {@code null} when
     * undocumented. A parameter's own description says what the parameter is for; this one belongs to
     * the type, and so travels with it, into object properties, array items and named types.
     */
    @Nullable String description();

    /**
     * The value a parameter of this type gets when the caller does not give it: JSON Schema {@code default}.
     * The adapters fill it in before validation, so the executor gets it on every transport. A parameter's own
     * {@link Parameter#defaultValue()} wins. Scalar types have one; {@code null} for none.
     */
    default @Nullable Object defaultValue() { return null; }

    /** A copy of this type with {@code description} in place of its own; {@code null} removes it. */
    ParameterType withDescription(@Nullable String description);
}
