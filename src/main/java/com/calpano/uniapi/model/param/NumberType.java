package com.calpano.uniapi.model.param;
import java.util.List;
import org.jspecify.annotations.Nullable;
/**
 * A 64-bit floating-point number with optional inclusive bounds and an allow-list of
 * {@link #enumValues()}; maps to {@code {"type":"number"}} in JSON Schema and a float CLI option.
 */
public non-sealed interface NumberType extends ScalarType {
    @Nullable Double minValue();
    @Nullable Double maxValue();
    List<Double> enumValues();

    @Override NumberType withDescription(@Nullable String description);
}
