package com.calpano.uniapi.model.core;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.TypeRef;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/**
 * Top-level container for the entire API: holds {@link Operation}s, {@link OperationGroup}s, default
 * {@link com.calpano.uniapi.model.auth.AuthScheme}s, MCP {@link Resource}s, and MCP {@link Prompt}s.
 * Built via {@link com.calpano.uniapi.model.ModelBuilder#api(String, String)}.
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

    /** Where the API is published (OpenAPI {@code servers}); documentation only. */
    List<ServerInfo> servers();

    /** Who to contact about the API (OpenAPI {@code info.contact}). */
    @Nullable ContactInfo contact();

    /** The license the API is offered under (OpenAPI {@code info.license}). */
    @Nullable LicenseInfo license();
    /**
     * Named types, referenced from anywhere in the API by a {@link TypeRef}; in insertion order.
     * Maps to {@code components/schemas} in OpenAPI.
     */
    Map<String, ParameterType> types();

    /**
     * Follows {@link TypeRef}s to the type they name; returns any other type unchanged.
     * The result is never a {@link TypeRef}, but its parts may be.
     *
     * @throws IllegalArgumentException for a reference to an unknown name, or a chain of references
     *                                  that loops back without reaching a type
     */
    /**
     * The description of a type: its own, which for a {@link TypeRef} is the one next to the reference,
     * else that of the type it resolves to; {@code null} when neither has one.
     */
    default @Nullable String descriptionOf(ParameterType type) {
        return type.description() != null ? type.description() : resolve(type).description();
    }

    default ParameterType resolve(ParameterType type) {
        Set<String> seen = new HashSet<>();
        ParameterType t = type;
        while (t instanceof TypeRef ref) {
            if (!seen.add(ref.name()))
                throw new IllegalArgumentException("Type reference cycle through '" + ref.name() + "'");
            t = types().get(ref.name());
            if (t == null) throw new IllegalArgumentException("Unknown type '" + ref.name() + "'");
        }
        return t;
    }
}
