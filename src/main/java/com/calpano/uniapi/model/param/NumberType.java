package com.calpano.uniapi.model.param;
import java.util.List;
import org.jspecify.annotations.Nullable;
/**
 * A 64-bit floating-point number with optional bounds (inclusive, or exclusive with {@link #minExclusive()}) and an allow-list of
 * {@link #enumValues()}; maps to {@code {"type":"number"}} in JSON Schema and a float CLI option.
 */
public non-sealed interface NumberType extends ScalarType {
    @Nullable Double minValue();
    @Nullable Double maxValue();
    List<Double> enumValues();
    /** Whether {@link #minValue()} itself is excluded: JSON Schema {@code exclusiveMinimum}, "more than 0". */
    default boolean minExclusive() { return false; }
    /** Whether {@link #maxValue()} itself is excluded: JSON Schema {@code exclusiveMaximum}, "less than 1". */
    default boolean maxExclusive() { return false; }
    /** The value a parameter of this type gets when it is not given; see {@link ParameterType#defaultValue()}. */
    @Override default @Nullable Double defaultValue() { return null; }

    @Override NumberType withDescription(@Nullable String description);
}
