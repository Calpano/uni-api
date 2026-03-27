package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.param.ParameterType;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.OperationResult}. Constructed via {@link com.calpano.uniapi.model.ModelBuilder2#result(com.calpano.uniapi.model.param.ParameterType)}. */
public record OperationResultImpl(
    ParameterType type, @Nullable String contentType,
    List<String> acceptableContentTypes, boolean streaming
) implements OperationResult {}
