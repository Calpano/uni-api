package com.calpano.uniapi.io;

import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * How errors show in OpenAPI, shared by {@link OpenApiExporter} and the live spec of
 * {@code UniApiRestServer} ({@code OpenApiSpecGenerator}), as JSON-shaped maps:
 * <ul>
 *   <li>a schema {@code components/schemas/Error}, {@code {code, message}}: the body the REST server writes;</li>
 *   <li>{@code components/responses/<CODE>} for each API error and each standard error the server answers
 *       per operation ({@link #PER_OPERATION}), with {@code code} restricted to that code;</li>
 *   <li>per operation, a {@code $ref} to that response; where several effective errors share a status, a
 *       {@code $ref} to a merged component response ({@code IO_ERROR_or_INTERNAL_ERROR}) with the messages as
 *       description and {@code code} as an enum of the codes, which operations with the same errors share;
 *       where the operation's own error says something else, an inline response;</li>
 *   <li>the API's own codes in {@link #API_ERRORS_EXTENSION} at the document root.</li>
 * </ul>
 * {@link OpenApiImporter} reads this back. See {@code doc/features/api-wide-errors.adoc}.
 */
public final class ErrorResponses {

    /** At the document root: the codes of the API's own errors ({@link ApiDefinition#errors()}). */
    public static final String API_ERRORS_EXTENSION = "x-uniapi-errors";
    /** On the error body schema, so that the importer does not take it for a named type of the API. */
    public static final String ERROR_SCHEMA_EXTENSION = "x-uniapi-error-schema";
    static final String RESPONSE_REF_PREFIX = "#/components/responses/";

    /**
     * The standard errors the server answers for an operation, and so documents per operation.
     * {@code UNKNOWN_OPERATION} belongs to {@code /api/operations/{name}}; {@code UNREACHABLE} and
     * {@code BAD_RESPONSE} never come from the server itself.
     */
    public static final List<OperationError> PER_OPERATION = List.of(
            StandardErrors.BAD_ARGUMENT, StandardErrors.NOT_ACCEPTABLE,
            StandardErrors.INTERNAL_ERROR, StandardErrors.RESULT_FORMAT);

    private final ApiDefinition def;
    private final String schemaName;
    /** Code → the error its component response documents, in document order. */
    private final Map<String, OperationError> components = new LinkedHashMap<>();
    /** Name → a merged response of several errors that share a status, in the order operations refer to them. */
    private final Map<String, Map<String, Object>> merged = new LinkedHashMap<>();

    public ErrorResponses(ApiDefinition def) {
        this.def = def;
        String name = "Error";
        for (int i = 2; def.types().containsKey(name); i++) name = "UniApiError" + (i == 2 ? "" : i);
        this.schemaName = name;
        for (OperationError e : def.errors()) components.put(e.code(), def.errorOf(null, e.code()));
        for (OperationError e : PER_OPERATION) components.putIfAbsent(e.code(), def.errorOf(null, e.code()));
    }

    /** The name of the error body schema in {@code components/schemas}: {@code Error}, unless the API has a type of that name. */
    public String schemaName() {
        return schemaName;
    }

    /** The error body: {@code {code, message}}, and {@code details} for {@code BAD_ARGUMENT}. */
    @SuppressWarnings("unchecked")
    /**
     * What {@code details[].rule} says, for the {@code Error} schema: uni-api's rules, and that an executor may name
     * others. Decided 2026-12-11 (round-9 feedback).
     */
    public static final String RULES_DESCRIPTION = "The rule the argument breaks. uni-api's: required (missing),"
            + " type (wrong type, or null), enum, minimum, maximum, exclusiveMinimum, exclusiveMaximum, minLength,"
            + " maxLength, pattern, notBlank, format, minItems, maxItems, additionalProperties (a property the object"
            + " does not allow), unknown (no such parameter), location (a parameter sent in the wrong place, such as the"
            + " query of POST /api/operations/{name}), missingValue (an option without its value), invalid (the"
            + " executor's own check); an executor may name others";

    /**
     * One entry of an error's {@code details}, as REST answers it and the CLI writes it under {@code --json}: {@code
     * parameter}, {@code path}, {@code rule} and {@code message}, the message with plain names. About several
     * parameters: {@code parameters} lists all, {@code parameter} is the first of them, and {@code path} is left out.
     * Where the message names parameters with placeholders, {@code messageTemplate} keeps it with them.
     */
    public static Map<String, Object> detail(com.calpano.uniapi.validation.Violation v) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("parameter", v.parameter());
        if (v.parameters().size() <= 1) d.put("path", v.path());
        d.put("rule", v.rule());
        d.put("message", v.plainMessage());
        if (v.parameters().size() > 1) d.put("parameters", v.parameters());
        if (v.hasPlaceholders()) d.put("messageTemplate", v.message());
        return d;
    }

    public Map<String, Object> errorSchema() {
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("description", "The body of every error the server answers");
        schema.put("required", List.of("code", "message"));
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("code", new LinkedHashMap<>(Map.of("type", "string")));
        properties.put("message", new LinkedHashMap<>(Map.of("type", "string")));
        // BAD_ARGUMENT from argument validation: one entry per violation
        Map<String, Object> violation = new LinkedHashMap<>();
        violation.put("type", "object");
        violation.put("required", List.of("parameter", "rule", "message"));
        Map<String, Object> fields = new LinkedHashMap<>();
        for (String f : List.of("parameter", "path", "rule", "message"))
            fields.put(f, new LinkedHashMap<>(Map.of("type", "string")));
        ((Map<String, Object>) fields.get("parameter")).put("description",
                "The parameter it is about; about several, the first of parameters");
        ((Map<String, Object>) fields.get("path")).put("description",
                "Where in the argument; left out where it is about several parameters");
        // a description, not an enum: an executor may name a rule of its own, and a client generated from an enum
        // would reject it (decided 2026-12-11, round-9 feedback)
        ((Map<String, Object>) fields.get("rule")).put("description", RULES_DESCRIPTION);
        Map<String, Object> parameters = new LinkedHashMap<>();
        parameters.put("type", "array");
        parameters.put("items", new LinkedHashMap<>(Map.of("type", "string")));
        parameters.put("description", "When it is about several parameters: all of them, parameter first");
        fields.put("parameters", parameters);
        Map<String, Object> template = new LinkedHashMap<>();
        template.put("type", "string");
        template.put("description", "The message with its parameters as placeholders ({name}, {parameters},"
                + " {parameters:and}), for a client that names them its own way");
        fields.put("messageTemplate", template);
        violation.put("properties", fields);
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("type", "array");
        details.put("description", "BAD_ARGUMENT: each argument that breaks the declaration, and the rule it breaks");
        details.put("items", violation);
        properties.put("details", details);
        schema.put("properties", properties);
        schema.put(ERROR_SCHEMA_EXTENSION, true);
        return schema;
    }

    /** The codes of the API's own errors, for {@link #API_ERRORS_EXTENSION}. */
    public List<String> apiCodes() {
        return def.errors().stream().map(OperationError::code).toList();
    }

    /**
     * {@code components/responses}: code → response for each API and standard error, then the merged
     * responses the operations written so far refer to ({@link #operationResponses}). Call it after those.
     */
    public Map<String, Map<String, Object>> componentResponses() {
        Map<String, Map<String, Object>> responses = new LinkedHashMap<>();
        components.forEach((code, e) -> responses.put(code, response(e.message(), List.of(code))));
        merged.forEach((name, r) -> responses.putIfAbsent(name, r));
        return responses;
    }

    /**
     * The error responses of an operation: status → a {@code $ref} or an inline response. One error that says
     * what its component says is a {@code $ref} to it; several that share a status are a {@code $ref} to one
     * merged component per set of codes and messages, which operations share; an operation's own error that
     * says something else is written inline.
     */
    public Map<String, Map<String, Object>> operationResponses(Operation op) {
        Map<Integer, List<OperationError>> byStatus = new TreeMap<>();
        for (OperationError e : effectiveErrors(op))
            byStatus.computeIfAbsent(e.resolvedHttpStatus(), k -> new ArrayList<>()).add(e);
        Map<String, Map<String, Object>> responses = new LinkedHashMap<>();
        byStatus.forEach((status, errors) -> {
            if (errors.size() == 1 && sameAsComponent(errors.get(0))) {
                responses.put(String.valueOf(status), ref(errors.get(0).code()));
                return;
            }
            List<String> codes = errors.stream().map(OperationError::code).toList();
            if (errors.size() == 1) {
                responses.put(String.valueOf(status), response(errors.get(0).message(), codes));
                return;
            }
            String description = String.join("\n", errors.stream().map(e -> e.code() + ": " + e.message()).toList());
            Map<String, Object> response = response(description, codes);
            responses.put(String.valueOf(status), ref(mergedName(codes, response)));
        });
        return responses;
    }

    /** {@code $ref} to {@code components/responses/<name>}. */
    private static Map<String, Object> ref(String name) {
        return new LinkedHashMap<>(Map.of("$ref", RESPONSE_REF_PREFIX + name));
    }

    /**
     * The component name of a merged response, {@code IO_ERROR_or_INTERNAL_ERROR}, registered on first use;
     * the same codes with other messages get {@code _2}, {@code _3}.
     */
    private String mergedName(List<String> codes, Map<String, Object> response) {
        String base = String.join("_or_", codes).replaceAll("[^A-Za-z0-9._-]", "_");
        String name = base;
        for (int i = 2; ; i++) {
            Map<String, Object> existing = merged.get(name);
            if (existing == null && !components.containsKey(name)) {
                merged.put(name, response);
                return name;
            }
            if (response.equals(existing)) return name;
            name = base + "_" + i;
        }
    }

    /**
     * The errors written for an operation: {@link ApiDefinition#errorsOf}, without the standard ones the
     * server does not answer for it, unless the operation declares one itself.
     */
    List<OperationError> effectiveErrors(Operation op) {
        List<OperationError> errors = new ArrayList<>();
        for (OperationError e : def.errorsOf(op)) {
            if (StandardErrors.isStandard(e.code()) && !answersPerOperation(e.code(), op)
                    && op.errors().stream().noneMatch(own -> own.code().equals(e.code())))
                continue;
            errors.add(e);
        }
        return errors;
    }

    /**
     * Whether the server can answer this standard code for this operation. {@code BAD_ARGUMENT}: for an
     * operation with parameters, and for every operation served at {@code POST /api/operations/{name}} (one
     * without a path), where an unknown argument or a body that is no JSON object is rejected too. An
     * operation with a path of its own and no parameters ignores what else a request carries.
     */
    boolean answersPerOperation(String code, Operation op) {
        if (code.equals(StandardErrors.INTERNAL_ERROR.code())) return true;
        if (code.equals(StandardErrors.BAD_ARGUMENT.code())) return !def.paramsOf(op).isEmpty() || op.path() == null;
        if (code.equals(StandardErrors.NOT_ACCEPTABLE.code()) || code.equals(StandardErrors.RESULT_FORMAT.code()))
            return op.result() != null;
        return false;
    }

    private boolean sameAsComponent(OperationError e) {
        OperationError c = components.get(e.code());
        // exit codes have no place in OpenAPI
        return c != null && c.message().equals(e.message()) && c.resolvedHttpStatus() == e.resolvedHttpStatus();
    }

    private Map<String, Object> response(String description, List<String> codes) {
        Map<String, Object> code = new LinkedHashMap<>();
        code.put("enum", codes);
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("$ref", OpenApiExporter.SCHEMA_REF_PREFIX + schemaName);
        schema.put("properties", new LinkedHashMap<>(Map.of("code", code)));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("description", description);
        response.put("content", new LinkedHashMap<>(Map.of("application/json", new LinkedHashMap<>(Map.of("schema", schema)))));
        return response;
    }

    /** {@code CODE: message} lines of a merged response's description, code → message; empty if it is not made of them. */
    static Map<String, String> parseMerged(@Nullable String description, List<String> codes) {
        Map<String, String> messages = new LinkedHashMap<>();
        if (description == null) return messages;
        String current = null;
        for (String line : description.split("\n", -1)) {
            int colon = line.indexOf(": ");
            String code = colon > 0 ? line.substring(0, colon) : null;
            if (code != null && codes.contains(code) && !messages.containsKey(code)) {
                current = code;
                messages.put(code, line.substring(colon + 2));
            } else if (current != null) {
                messages.put(current, messages.get(current) + "\n" + line);
            } else {
                return Map.of();
            }
        }
        return messages;
    }
}
