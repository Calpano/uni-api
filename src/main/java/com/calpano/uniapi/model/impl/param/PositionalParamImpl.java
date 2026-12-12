package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.PositionalParam}; position is zero-based. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#positional(int, com.calpano.uniapi.model.param.ParameterType)}. */
public record PositionalParamImpl(
    String name, @Nullable String description, boolean required, boolean allowNull,
    @Nullable ParameterSource source, @Nullable ParameterBinding binding,
    int index, ParameterType type,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Object defaultValue
) implements PositionalParam {
    /** The 2.0.0 components: no default. */
    public PositionalParamImpl(String name, @Nullable String description, boolean required, boolean allowNull,
                               @Nullable ParameterSource source, @Nullable ParameterBinding binding,
                               int index, ParameterType type) {
        this(name, description, required, allowNull, source, binding, index, type, null);
    }
}
