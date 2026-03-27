package com.calpano.uniapi.model.core;
import com.calpano.uniapi.model.auth.AuthScheme;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Top-level container for the entire API: holds {@link Operation}s, {@link OperationGroup}s, default
 * {@link com.calpano.uniapi.model.auth.AuthScheme}s, MCP {@link Resource}s, and MCP {@link Prompt}s.
 * Built via {@link com.calpano.uniapi.model.ModelBuilder2#api(String, String)}.
 */
public interface ApiDefinition {
    String name();
    String version();
    @Nullable String description();
    List<Operation> operations();
    List<OperationGroup> groups();
    /** Default auth schemes; overridden per-operation. */
    List<AuthScheme> auth();
    /** Read-only addressable data sources (MCP Resources; REST GET endpoints). */
    List<Resource> resources();
    /** Named LLM prompt templates (MCP Prompts; REST GET endpoints). */
    List<Prompt> prompts();
}
