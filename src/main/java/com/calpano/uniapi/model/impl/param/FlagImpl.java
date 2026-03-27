package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.param.ParameterSource;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.Flag}; the boolean value is determined by presence/absence at call time, not by a field in this record. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#flag(String)}. */
public record FlagImpl(
    String name, @Nullable String description, boolean required, boolean allowNull,
    @Nullable ParameterSource source, @Nullable String shortAlias,
    @Nullable ParameterBinding binding
) implements Flag {}
