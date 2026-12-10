package com.calpano.uniapi.model.impl.param;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.ParameterType;
import java.util.List;
import java.util.Map;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.ObjectType}; properties is an ordered {@code Map<String, ParameterType>}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#objectType()}. */
public record ObjectTypeImpl(
    Map<String, ParameterType> properties, List<String> required, boolean additionalProperties,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements ObjectType {
    @Override public ObjectType withDescription(@Nullable String description) {
        return new ObjectTypeImpl(properties, required, additionalProperties, description);
    }
}
