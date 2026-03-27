package com.calpano.uniapi.model.core;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * A named, parameterized LLM prompt template; MCP-native ({@code prompts/list}, {@code prompts/get}).
 * Each argument is a {@link PromptArgument}. Maps to a {@code GET /prompts/{name}} endpoint in REST;
 * no meaningful CLI equivalent.
 */
public interface Prompt {
    String name();
    @Nullable String description();
    List<PromptArgument> arguments();
}
