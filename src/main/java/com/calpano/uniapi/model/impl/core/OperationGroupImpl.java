package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationGroup;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.OperationGroup}; supports arbitrary nesting via {@code nested}. Constructed via {@link com.calpano.uniapi.model.ModelBuilder2#group(String)}. */
public record OperationGroupImpl(
    String name, @Nullable String description,
    List<Operation> operations, List<OperationGroup> nested
) implements OperationGroup {}
