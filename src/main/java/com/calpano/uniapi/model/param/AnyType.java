package com.calpano.uniapi.model.param;
import org.jspecify.annotations.Nullable;
/**
 * Any JSON value: an object, an array, a string, a number, a boolean, or {@code null}. Maps to the empty
 * JSON Schema {@code {}} in OpenAPI and MCP, a {@code <json>} option on the CLI, and JSON as it comes in REST.
 * Argument validation accepts any value; {@code null} for a parameter only if it {@link Parameter#allowNull()}.
 * The CLI hands the executor text, as for every type.
 */
public non-sealed interface AnyType extends ParameterType {
    @Override AnyType withDescription(@Nullable String description);
}
