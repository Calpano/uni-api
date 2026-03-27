package com.calpano.uniapi.model.impl.core;
import com.calpano.uniapi.model.core.IncludeContext;
import com.calpano.uniapi.model.core.SamplingConfig;
import org.jspecify.annotations.Nullable;
/** Immutable record implementation of {@link com.calpano.uniapi.model.core.SamplingConfig}; all priority fields are 0–1 doubles, absent meaning no preference. Constructed via {@link com.calpano.uniapi.model.ModelBuilder2#samplingConfig()}. */
public record SamplingConfigImpl(
    @Nullable Double costPriority, @Nullable Double speedPriority,
    @Nullable Double intelligencePriority, @Nullable Integer maxTokens,
    @Nullable String systemPrompt, IncludeContext includeContext
) implements SamplingConfig {}
