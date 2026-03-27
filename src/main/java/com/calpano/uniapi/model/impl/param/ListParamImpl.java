package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.ParameterType;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.ListParam}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#list(String, com.calpano.uniapi.model.param.ParameterType)}. */
public record ListParamImpl(
    String name, @Nullable String description, boolean required, boolean allowNull,
    @Nullable ParameterSource source, @Nullable String shortAlias,
    ParameterType itemType, int minSize, @Nullable Integer maxSize,
    @Nullable ParameterBinding binding
) implements ListParam {}
