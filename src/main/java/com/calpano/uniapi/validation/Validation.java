package com.calpano.uniapi.validation;

/**
 * How strictly the adapters check the arguments of a call against the operation's declaration before
 * they call the executor; chosen per executor by {@link com.calpano.uniapi.executor.IExecutor#validation()}.
 * See {@code doc/features/argument-validation.adoc}.
 */
public enum Validation {
    /**
     * Every rule: required, null, type, the constraints of every type, {@code format}, unknown arguments,
     * and additional object properties. Text for a number or boolean only where the transport has nothing
     * but text: CLI arguments, and REST path, query, header and cookie values.
     */
    STRICT,
    /**
     * For APIs defined from a spec: required, null, and the constraints of numbers, strings and arrays;
     * text forms on every transport; no type check where a string is declared, no unknown arguments, no
     * additional properties, no {@code format}, and a {@code pattern} Java cannot compile is skipped.
     */
    LENIENT,
    /** No check; the executor gets whatever the transport delivers, as before 2.1.0. */
    OFF
}
