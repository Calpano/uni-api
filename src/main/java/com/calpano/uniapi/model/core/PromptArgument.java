package com.calpano.uniapi.model.core;
import org.jspecify.annotations.Nullable;

/**
 * A single named input to a {@link Prompt} template; analogous to a
 * {@link com.calpano.uniapi.model.param.Parameter} but for prompt rendering rather than
 * operation invocation.
 */
public interface PromptArgument {
    String name();
    @Nullable String description();
    boolean required();
}
