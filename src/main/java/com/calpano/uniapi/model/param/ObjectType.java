package com.calpano.uniapi.model.param;

import org.jspecify.annotations.Nullable;
import java.util.List;
import java.util.Map;
/**
 * A JSON object with named {@link #properties()}, a {@link #required()} list, and whether it allows
 * {@link #additionalProperties()}; maps to a nested JSON body in REST,
 * a structured argument in MCP, and a JSON-string option or stdin in CLI.
 */
public non-sealed interface ObjectType extends CompositeType {
    Map<String, ParameterType> properties();
    List<String> required();
    /**
     * Whether properties other than {@link #properties()} are allowed: {@code true}, {@code false}, or
     * {@code null} when the type does not say. Argument validation in {@code STRICT} mode forbids them
     * for {@code false}, and for {@code null} when the type declares properties; an object type without
     * properties and without a say means "any object". See {@code doc/features/argument-validation.adoc}.
     */
    @Nullable Boolean additionalProperties();

    @Override ObjectType withDescription(@Nullable String description);
}
