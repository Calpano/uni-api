package com.calpano.uniapi.model.impl.param;

import org.jspecify.annotations.Nullable;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.ParameterType;
import java.util.List;
import java.util.Map;

/**
 * Immutable record implementation of {@link com.calpano.uniapi.model.param.ObjectType}; properties is an ordered {@code Map<String, ParameterType>}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#objectType()}.
 *
 * <p>In JSON, {@code additionalProperties} is written as {@code "additionalProperties": true} when allowed,
 * {@code "additionalPropertiesForbidden": true} when forbidden, and not at all when the type does not say.
 * {@code "additionalProperties": false} is what 2.0.0 wrote for every object, which could not say "not
 * said" either, so it reads as {@code null}.
 */
public record ObjectTypeImpl(
    Map<String, ParameterType> properties, List<String> required,
    @JsonInclude(value = JsonInclude.Include.CUSTOM, valueFilter = ObjectTypeImpl.UnlessTrue.class)
    @Nullable Boolean additionalProperties,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements ObjectType {

    @JsonCreator
    static ObjectTypeImpl fromJson(@JsonProperty("properties") @Nullable Map<String, ParameterType> properties,
                                   @JsonProperty("required") @Nullable List<String> required,
                                   @JsonProperty("additionalProperties") @Nullable Boolean additional,
                                   @JsonProperty("additionalPropertiesForbidden") @Nullable Boolean forbidden,
                                   @JsonProperty("description") @Nullable String description) {
        Boolean ap = Boolean.TRUE.equals(forbidden) ? Boolean.FALSE : Boolean.TRUE.equals(additional) ? Boolean.TRUE : null;
        return new ObjectTypeImpl(properties == null ? Map.of() : properties,
                required == null ? List.of() : required, ap, description);
    }

    /** JSON writes {@code additionalProperties} only when it is {@code true}: the filter says which values to leave out. */
    static final class UnlessTrue {
        @Override public boolean equals(Object value) { return !Boolean.TRUE.equals(value); }
        @Override public int hashCode() { return 0; }
    }

    /** JSON: {@code true} when forbidden, else absent. */
    @JsonProperty("additionalPropertiesForbidden") @JsonInclude(JsonInclude.Include.NON_NULL)
    @Nullable Boolean jsonAdditionalPropertiesForbidden() {
        return Boolean.FALSE.equals(additionalProperties) ? Boolean.TRUE : null;
    }

    @Override public ObjectType withDescription(@Nullable String description) {
        return new ObjectTypeImpl(properties, required, additionalProperties, description);
    }
}
