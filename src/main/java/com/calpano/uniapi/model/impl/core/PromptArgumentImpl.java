package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.core.PromptArgument;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.PromptArgument}. Constructed via {@link com.calpano.uniapi.model.ModelBuilder2#promptArg(String)}. */
public record PromptArgumentImpl(String name, @Nullable String description, boolean required) implements PromptArgument {}
