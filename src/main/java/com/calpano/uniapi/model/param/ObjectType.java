package com.calpano.uniapi.model.param;

import org.jspecify.annotations.Nullable;
import java.util.List;
import java.util.Map;
/**
 * A JSON object with named {@link #properties()}, a {@link #required()} list, and an
 * {@link #additionalProperties()} flag; maps to a nested JSON body in REST,
 * a structured argument in MCP, and a JSON-string option or stdin in CLI.
 */
public non-sealed interface ObjectType extends CompositeType {
    Map<String, ParameterType> properties();
    List<String> required();
    boolean additionalProperties();

    @Override ObjectType withDescription(@Nullable String description);
}
