package com.calpano.uniapi.model.param;
import java.util.List;
import org.jspecify.annotations.Nullable;
/**
 * A 64-bit integer with optional inclusive numeric bounds and an allow-list of {@link #enumValues()};
 * maps to {@code {"type":"integer"}} in JSON Schema (REST/MCP) and an integer CLI option.
 */
public non-sealed interface IntegerType extends ScalarType {
    @Nullable Long minValue();
    @Nullable Long maxValue();
    List<Long> enumValues();

    @Override IntegerType withDescription(@Nullable String description);
}
