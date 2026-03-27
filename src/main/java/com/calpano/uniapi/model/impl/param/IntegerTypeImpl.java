package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.IntegerType;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.IntegerType}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#integerType()}. */
public record IntegerTypeImpl(
    @Nullable Long minValue, @Nullable Long maxValue, List<Long> enumValues
) implements IntegerType {}
