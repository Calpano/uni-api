package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.PositionalParam}; position is zero-based. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#positional(int, com.calpano.uniapi.model.param.ParameterType)}. */
public record PositionalParamImpl(
    String name, @Nullable String description, boolean required, boolean allowNull,
    @Nullable ParameterSource source, @Nullable ParameterBinding binding,
    int index, ParameterType type
) implements PositionalParam {}
