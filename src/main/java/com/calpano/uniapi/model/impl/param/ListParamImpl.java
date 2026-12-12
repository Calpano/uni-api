package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.ParameterType;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;
/**
 * Immutable record implementation of {@link com.calpano.uniapi.model.param.ListParam}. Constructed via
 * {@link com.calpano.uniapi.model.ParamBuilder#list(String, com.calpano.uniapi.model.param.ParameterType)}.
 * {@code split} and {@code acceptSingle} are absent from JSON written before 2.1.0, and when not set.
 */
public record ListParamImpl(
    String name, @Nullable String description, boolean required, boolean allowNull,
    @Nullable ParameterSource source, @Nullable String shortAlias,
    ParameterType itemType, int minSize, @Nullable Integer maxSize,
    @Nullable ParameterBinding binding,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String split,
    @JsonInclude(JsonInclude.Include.NON_DEFAULT) boolean acceptSingle,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable Object defaultValue
) implements ListParam {
    /** The 2.0.0 components: no splitting, no single value for the list. */
    public ListParamImpl(String name, @Nullable String description, boolean required, boolean allowNull,
                         @Nullable ParameterSource source, @Nullable String shortAlias,
                         ParameterType itemType, int minSize, @Nullable Integer maxSize,
                         @Nullable ParameterBinding binding) {
        this(name, description, required, allowNull, source, shortAlias, itemType, minSize, maxSize, binding, null, false, null);
    }
    /** The components of 2.1.0 before round 4: no default. */
    public ListParamImpl(String name, @Nullable String description, boolean required, boolean allowNull,
                         @Nullable ParameterSource source, @Nullable String shortAlias,
                         ParameterType itemType, int minSize, @Nullable Integer maxSize,
                         @Nullable ParameterBinding binding, @Nullable String split, boolean acceptSingle) {
        this(name, description, required, allowNull, source, shortAlias, itemType, minSize, maxSize, binding, split,
                acceptSingle, null);
    }
}
