package com.calpano.uniapi.model.core;
import com.calpano.uniapi.model.auth.AuthScheme;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.TypeRef;
import java.util.ArrayList;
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
     * Errors any operation can raise; an operation's own error of the same code wins. Empty for an API
     * that declares none. See {@code doc/features/api-wide-errors.adoc}.
     */
    List<OperationError> errors();
    /**
     * Parameters every operation takes, such as a call id; an operation's own parameter of the same name
     * wins, and an operation can leave one out ({@link Operation#withoutParams()}). Named parameters only
     * (flags, single and list parameters), bound to query, header or cookie. Empty for an API that
     * declares none. Adapters see them through {@link #paramsOf(Operation)}.
     */
    default List<Parameter> params() {
        return List.of();
    }
    /**
     * The parameters of an operation as every adapter sees them: its own, then the API's ({@link #params()})
     * that it neither declares itself nor leaves out.
     */
    default List<Parameter> paramsOf(Operation op) {
        if (params().isEmpty()) return op.params();
        List<Parameter> all = new ArrayList<>(op.params());
        Set<String> own = new HashSet<>();
        for (Parameter p : op.params()) own.add(p.name());
        for (Parameter p : params())
            if (!own.contains(p.name()) && !op.withoutParams().contains(p.name())) all.add(p);
        return List.copyOf(all);
    }
    /**
     * How a server of this API checks arguments, when the definition says: {@code null} when it does not.
     * {@link com.calpano.uniapi.executor.IExecutor#validation()} defaults to it; the live OpenAPI document
     * writes the executor's mode as {@code x-uniapi-validation}, and the importer reads it back, so that a
     * {@link com.calpano.uniapi.executor.RemoteRestExecutor} checks on the client side as the server does.
     * See {@code doc/features/argument-validation.adoc}.
     */
    default com.calpano.uniapi.validation.@Nullable Validation validation() {
        return null;
    }

    /**
     * The effective errors of an operation, one per code: its own, then the API's, then the
     * {@link com.calpano.uniapi.model.StandardErrors standard ones}. The first level that declares a code
     * wins; the fields it leaves null come from the levels below.
     *
     * @param op the operation, or null for the errors of the API as a whole (API and standard ones)
     */
    default List<OperationError> errorsOf(@Nullable Operation op) {
        return com.calpano.uniapi.model.ErrorLookup.errorsOf(this, op);
    }

    /** The error declared for this code where the operation (or, for null, the API) can see it, or null. */
    default @Nullable OperationError errorOf(@Nullable Operation op, String code) {
        return com.calpano.uniapi.model.ErrorLookup.errorOf(this, op, code);
    }

    /**
     * The raised error, with what it leaves null ({@code httpStatus}, {@code exitCode}, {@code category})
     * taken from the declaration of its code; its message stays. An error of a code nothing declares is
     * returned as it is. Every adapter calls this before it answers.
     *
     * @param op the operation that raised it, or null when there is none (an unknown operation)
     */
    default OperationError resolveError(@Nullable Operation op, OperationError raised) {
        return com.calpano.uniapi.model.ErrorLookup.resolve(this, op, raised);
    }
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
