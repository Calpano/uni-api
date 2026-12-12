package com.calpano.uniapi.model.param;
import java.util.List;
import org.jspecify.annotations.Nullable;
/**
 * A 64-bit integer with optional numeric bounds (inclusive, or exclusive with {@link #minExclusive()}) and an allow-list of {@link #enumValues()};
 * maps to {@code {"type":"integer"}} in JSON Schema (REST/MCP) and an integer CLI option.
 */
public non-sealed interface IntegerType extends ScalarType {
    @Nullable Long minValue();
    @Nullable Long maxValue();
    List<Long> enumValues();
    /** Whether {@link #minValue()} itself is excluded: JSON Schema {@code exclusiveMinimum}, "more than 0". */
    default boolean minExclusive() { return false; }
    /** Whether {@link #maxValue()} itself is excluded: JSON Schema {@code exclusiveMaximum}, "less than 10". */
    default boolean maxExclusive() { return false; }
    /** The value a parameter of this type gets when it is not given; see {@link ParameterType#defaultValue()}. */
    @Override default @Nullable Long defaultValue() { return null; }

    @Override IntegerType withDescription(@Nullable String description);
}
