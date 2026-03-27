package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.SingleParam;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.SingleParam}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#single(String, com.calpano.uniapi.model.param.ParameterType)}. */
public record SingleParamImpl(
    String name, @Nullable String description, boolean required, boolean allowNull,
    @Nullable ParameterSource source, @Nullable String shortAlias,
    ParameterType type, @Nullable ParameterBinding binding
) implements SingleParam {}
