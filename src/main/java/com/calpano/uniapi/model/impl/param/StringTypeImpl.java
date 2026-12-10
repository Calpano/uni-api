package com.calpano.uniapi.model.impl.param;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.calpano.uniapi.model.param.StringType;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.StringType}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#stringType()}. */
public record StringTypeImpl(
    @Nullable Integer minLength, @Nullable Integer maxLength,
    @Nullable String pattern, @Nullable String format,
    List<String> enumValues,
    @JsonInclude(JsonInclude.Include.NON_NULL) @Nullable String description
) implements StringType {
    @Override public StringType withDescription(@Nullable String description) {
        return new StringTypeImpl(minLength, maxLength, pattern, format, enumValues, description);
    }
}
