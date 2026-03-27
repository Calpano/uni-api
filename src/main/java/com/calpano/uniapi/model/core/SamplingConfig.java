package com.calpano.uniapi.model.core;
import org.jspecify.annotations.Nullable;

/**
 * Configuration for a server-initiated LLM completion request via MCP's {@code sampling/createMessage};
 * enables agentic server behaviour where the server iterates with the LLM mid-operation.
 * Has no REST or CLI equivalent.
 */
public interface SamplingConfig {
    /** 0–1. How much the server cares about low cost. */
    @Nullable Double costPriority();
    /** 0–1. How much the server cares about low latency. */
    @Nullable Double speedPriority();
    /** 0–1. How much the server cares about response quality. */
    @Nullable Double intelligencePriority();
    @Nullable Integer maxTokens();
    @Nullable String systemPrompt();
    IncludeContext includeContext();
}
