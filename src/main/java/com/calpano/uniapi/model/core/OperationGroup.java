package com.calpano.uniapi.model.core;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Named, nestable container that groups related {@link Operation}s; maps to an OpenAPI tag and optional path
 * prefix in REST, a subcommand group in CLI, and a tool-name namespace prefix in MCP.
 * Groups may contain other {@link OperationGroup}s for deeper hierarchies.
 */
public interface OperationGroup {
    String name();
    @Nullable String description();
    List<Operation> operations();
    List<OperationGroup> nested();
}
