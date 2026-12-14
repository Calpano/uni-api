package com.calpano.uniapi.model.core;

/**
 * What calling an {@link Operation} does to the state it works on. Every transport uses it: the CLI asks before a
 * {@link #CHANGE} or {@link #DESTRUCTIVE} operation runs ({@code -y} skips the question), MCP gives the tool
 * {@code readOnlyHint} and {@code destructiveHint}, OpenAPI keeps it as {@code x-uniapi-effect}.
 *
 * <p>An operation that declares none takes it from its HTTP method ({@link com.calpano.uniapi.model.Effects#of}).
 * See {@code doc/features/cli-conventions.adoc}.
 */
public enum Effect {
    /** Reads only; calling it changes nothing. */
    READ,
    /** Creates or changes something that can be changed back. */
    CHANGE,
    /** Deletes or overwrites something, or does what cannot be undone. */
    DESTRUCTIVE
}
