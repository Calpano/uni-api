package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.core.Prompt;
import com.calpano.uniapi.model.core.PromptArgument;
import org.jspecify.annotations.Nullable;
import java.util.List;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.Prompt}; aggregates {@link com.calpano.uniapi.model.core.PromptArgument} instances. Constructed via {@link com.calpano.uniapi.model.ModelBuilder2#prompt(String)}. */
public record PromptImpl(String name, @Nullable String description, List<PromptArgument> arguments) implements Prompt {}
