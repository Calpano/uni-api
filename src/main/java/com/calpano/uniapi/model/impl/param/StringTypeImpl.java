package com.calpano.uniapi.model.impl.param;
import com.calpano.uniapi.model.param.StringType;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.param.StringType}. Constructed via {@link com.calpano.uniapi.model.ParamBuilder#stringType()}. */
public record StringTypeImpl(
    @Nullable Integer minLength, @Nullable Integer maxLength,
    @Nullable String pattern, @Nullable String format,
    List<String> enumValues
) implements StringType {}
