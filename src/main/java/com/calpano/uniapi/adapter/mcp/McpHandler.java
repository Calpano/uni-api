package com.calpano.uniapi.adapter.mcp;

import com.calpano.uniapi.format.FormatNegotiator;
import com.calpano.uniapi.format.ResultOutput;
import com.calpano.uniapi.format.ResultRenderer;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.core.ResultFormat;
import java.util.Base64;
import org.jspecify.annotations.Nullable;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SingleParam;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import com.calpano.uniapi.io.JsonSchemas;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.validation.ArgumentErrors;
import com.calpano.uniapi.validation.JsonDuplicates;
import com.calpano.uniapi.validation.JsonText;
import com.calpano.uniapi.validation.ArgumentValidator;
import com.calpano.uniapi.validation.Arguments;
import com.calpano.uniapi.validation.Validation;
import com.calpano.uniapi.validation.Violation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Answers MCP's JSON-RPC requests for an executor, whatever the transport: {@code initialize} (negotiating the
 * protocol version, see {@link McpSession}), {@code ping}, {@code tools/list} and {@code tools/call}. A
 * JSON-RPC batch (an array, which 2025-03-26 allows) is answered with an array.
 *
 * <p>A tool call's arguments reach the executor as the JSON values they are, as on the REST routes: a
 * {@code List} for an array, a {@code Map} for an object, after {@link Arguments#prepare} and the
 * {@link ArgumentValidator}. A call that breaks the declaration is a tool error with {@code isError}, so that
 * the model can correct it.
 */
public class McpHandler {

    private final IExecutor executor;
    private final ObjectMapper mapper = new ObjectMapper();
    private static final JsonSchemas SCHEMAS = new JsonSchemas("#/$defs/");
    /** The session of {@link #handle(String)}: one connection, as on stdio. */
    private final McpSession session = new McpSession();

    public McpHandler(IExecutor executor) {
        this.executor = executor;
    }

    /**
     * Process one JSON-RPC message of this handler's one connection. Returns the response, or null for
     * notifications.
     */
    public String handle(String requestJson) {
        return handle(requestJson, session);
    }

    /**
     * {@link #handle(String, McpSession)} of a message as bytes, in {@code charset} (UTF-8 where null), decoded
     * strictly: bytes that are not valid in it are {@code -32700 Parse error: the request is not valid UTF-8 (byte
     * 10)}, where a decoder that replaced them with U+FFFD ran the call with what was not sent. Every transport reads
     * its messages so: a stdio line, a Streamable HTTP body, an SSE {@code POST}. Decided 2026-12-12 (round-29
     * feedback).
     */
    public @Nullable String handle(byte[] request, @Nullable String charset, McpSession session) {
        String text;
        try {
            text = com.calpano.uniapi.adapter.BodyText.decode(request, charset);
        } catch (com.calpano.uniapi.adapter.BodyText.Undecodable e) {
            return buildErrorResponse(null, -32700, e.parseError());
        }
        return handle(text, session);
    }

    /** {@link #handle(byte[], String, McpSession)} of UTF-8 bytes on this handler's one connection, as on stdio. */
    public @Nullable String handle(byte[] request) {
        return handle(request, null, session);
    }

    /** Process one JSON-RPC message (or batch) of the connection {@code session}; null when nothing is answered. */
    public @Nullable String handle(String requestJson, McpSession session) {
        // a UTF-8 byte-order mark: said as such, not "not valid JSON (line 1, column 2)" (round-27 feedback)
        if (requestJson.startsWith("\uFEFF"))
            return buildErrorResponse(null, -32700, "Parse error: the request starts with a byte-order mark; send "
                    + "UTF-8 without one");
        JsonNode req;
        try {
            req = mapper.readTree(requestJson);
        } catch (Exception e) {
            // where, not how the parser failed: its message names Jackson's classes and options (round-9 feedback)
            return buildErrorResponse(null, -32700, parseError(e));
        }
        // two messages in one, {…} {…} or {…},{…}: the second was ignored without a word; nothing is run (decided
        // 2026-12-12, round-25 feedback). A batch is one array, and stays.
        JsonText.Position more = JsonText.trailing(requestJson);
        if (more != null)
            return buildErrorResponse(null, -32700, "Parse error: the request has more after its JSON value "
                    + more.where() + "; send one message, or a batch as one JSON array");
        // keys given twice, which the tree has once, the last (round-24 feedback)
        List<List<Object>> duplicates = JsonDuplicates.find(requestJson);
        if (req != null && req.isArray()) {
            if (req.isEmpty()) return buildErrorResponse(null, -32600, "Invalid Request: an empty batch");
            ArrayNode answers = mapper.createArrayNode();
            int index = 0;
            for (JsonNode one : req) {
                List<List<Object>> mine = new ArrayList<>();
                for (List<Object> d : duplicates)
                    if (d.size() > 1 && d.get(0).equals(index)) mine.add(d.subList(1, d.size()));
                index++;
                String answer = handleOne(one, session, mine);
                if (answer != null) {
                    try {
                        answers.add(mapper.readTree(answer));
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }
            }
            return answers.isEmpty() ? null : answers.toString();
        }
        return handleOne(req, session, duplicates);
    }

    /**
     * {@code Parse error: the request is not valid JSON (line 1, column 2)}: where, without the parser's own words.
     * Decided 2026-12-11 (round-9 feedback).
     */
    static String parseError(Exception e) {
        var at = e instanceof com.fasterxml.jackson.core.JacksonException je ? je.getLocation() : null;
        return "Parse error: the request is not valid JSON" + (at != null && at.getLineNr() > 0
                ? " (line " + at.getLineNr() + ", column " + at.getColumnNr() + ")" : "");
    }

    /**
     * One JSON-RPC message.
     *
     * @param duplicates the keys the message gives twice ({@link JsonDuplicates#find}), paths from the message
     */
    private @Nullable String handleOne(JsonNode req, McpSession session, List<List<Object>> duplicates) {
        if (req == null || !req.isObject()) return buildErrorResponse(null, -32600, "Invalid Request: not a JSON-RPC object");
        // a response the client sends, {"id": 11, "result": {}}, to a request of the server's: uni-api sends none, and
        // answers none, as JSON-RPC answers no response; stdio writes nothing, Streamable HTTP 202 without a body, a
        // batch no entry (decided 2026-12-12, round-33 feedback; it was -32600)
        if (!req.has("method") && (req.has("result") || req.has("error"))) return null;
        try {
            String method = req.path("method").asText("");
            JsonNode id = req.has("id") ? req.get("id") : null;
            JsonNode params = req.path("params");

            // an id that is an array, an object or a boolean is no JSON-RPC id: echoed, the client matched an answer
            // to what it never sent as one (decided 2026-12-12, round-32 feedback)
            if (id != null && !(id.isTextual() || id.isNumber() || id.isNull()))
                return buildErrorResponse(null, -32600, "Invalid Request: id must be a string, a number or null, not "
                        + kindOf(id));
            // A message without an id is a notification, such as notifications/initialized: JSON-RPC
            // answers none, not even an error
            if (id == null) return null;
            // "jsonrpc": "1.0", "method": 5: refused, where they were read as 2.0 and as "5" (round-32 feedback); a
            // message without jsonrpc is still taken, as clients omit it
            JsonNode version = req.get("jsonrpc");
            if (version != null && !(version.isTextual() && version.asText().equals("2.0")))
                return buildErrorResponse(id, -32600, "Invalid Request: jsonrpc must be \"2.0\", not " + shown(version));
            JsonNode methodNode = req.get("method");
            if (methodNode == null || methodNode.isNull())
                return buildErrorResponse(id, -32600, "Invalid Request: method is required");
            if (!methodNode.isTextual())
                return buildErrorResponse(id, -32600, "Invalid Request: method must be a string, not " + kindOf(methodNode));
            // an id with half of a surrogate pair cannot be echoed as it came: it would go as "?", an id the client
            // never sent (decided 2026-12-12, round-31 feedback)
            if (id.isTextual() && com.calpano.uniapi.validation.WholeCharacters.halfAt(id.asText()) >= 0)
                return buildErrorResponse(null, -32600, "Invalid Request: id " + com.calpano.uniapi.validation
                        .WholeCharacters.find(id.asText(), "id", 1).getFirst().message());
            // a key of the message given twice ("method"), or of a tool call's params ({"name": "grant", "name":
            // "revoke"}): which was meant is not known, so nothing is done (decided 2026-12-12, round-24 feedback); in
            // the arguments, a tool error (handleToolsCall). Other methods' params do nothing a duplicate could change
            List<Object> argumentsAt = List.of("params", "arguments");
            boolean call = method.equals("tools/call");
            for (List<Object> d : duplicates) {
                boolean inArguments = d.size() >= 2 && d.subList(0, 2).equals(argumentsAt);
                if (d.size() == 1 || call && !inArguments)
                    return buildErrorResponse(id, -32600, "Invalid Request: " + String.join(".",
                            d.stream().map(String::valueOf).toList()) + " is given more than once");
            }
            return switch (method) {
                case "initialize" -> handleInitialize(id, params, session);
                case "ping" -> buildSuccessResponse(id, mapper.createObjectNode());
                case "tools/list" -> params.hasNonNull("cursor")
                        // uni-api lists every tool at once and issues no cursor, so none is one it issued (round 32)
                        ? buildErrorResponse(id, -32602, "Invalid params: cursor " + shown(params.get("cursor"))
                                + " is not one this server issued; it lists every tool at once, without a nextCursor")
                        : handleToolsList(id, session);
                case "tools/call" -> handleToolsCall(id, params, session, duplicates);
                // tools/calls, tool/call: the method meant, where one is similar (round-28 feedback)
                default -> buildErrorResponse(id, -32601, "Method not found: " + method + didYouMeanMethod(method));
            };
        } catch (Exception e) {
            // a bug in this handler, not the caller's JSON
            return buildErrorResponse(req.has("id") ? req.get("id") : null, -32603, "Internal error: " + e.getMessage());
        }
    }

    /** {@code an array}, {@code an object}, {@code a boolean}, … for a message's member of the wrong kind. */
    private static String kindOf(JsonNode node) {
        return switch (node.getNodeType()) {
            case ARRAY -> "an array";
            case OBJECT -> "an object";
            case BOOLEAN -> "a boolean";
            case NUMBER -> "a number";
            case STRING -> "a string";
            default -> "null";
        };
    }

    /** A JSON value as it was sent, {@code "1.0"}, {@code 2}, half of a surrogate pair as its escape. */
    private static String shown(JsonNode node) {
        return com.calpano.uniapi.validation.WholeCharacters.escaped(node.toString());
    }

    private String handleInitialize(JsonNode id, JsonNode params, McpSession session) {
        ApiDefinition def = executor.definition();
        ObjectNode result = mapper.createObjectNode();
        JsonNode asked = params.path("protocolVersion");
        result.put("protocolVersion", session.negotiate(asked.isTextual() ? asked.asText() : null));
        ObjectNode capabilities = mapper.createObjectNode();
        capabilities.set("tools", mapper.createObjectNode());
        result.set("capabilities", capabilities);
        ObjectNode serverInfo = mapper.createObjectNode();
        serverInfo.put("name", def.name());
        serverInfo.put("version", def.version());
        result.set("serverInfo", serverInfo);
        return buildSuccessResponse(id, result);
    }

    private String handleToolsList(JsonNode id, McpSession session) {
        ApiDefinition def = executor.definition();
        List<Operation> allOps = new ArrayList<>();
        collectAllOperations(def.operations(), def.groups(), allOps);

        ArrayNode tools = mapper.createArrayNode();
        for (Operation op : allOps) {
            ObjectNode tool = mapper.createObjectNode();
            tool.put("name", op.name());
            if (op.description() != null) tool.put("description", op.description());
            tool.set("inputSchema", buildInputSchema(def, op));
            ObjectNode annotations = annotations(op);
            if (annotations != null && session.atLeast(McpSession.V2025_03_26)) tool.set("annotations", annotations);
            if (session.atLeast(McpSession.V2025_06_18)) {
                ObjectNode output = outputSchema(def, op);
                if (output != null) tool.set("outputSchema", output);
            }
            tools.add(tool);
        }

        ObjectNode result = mapper.createObjectNode();
        result.set("tools", tools);
        return buildSuccessResponse(id, result);
    }

    /**
     * A tool's {@code annotations} (MCP 2025-03-26): {@code readOnlyHint}, {@code destructiveHint} and {@code
     * idempotentHint} from its {@link com.calpano.uniapi.model.Effects effect}; null where nothing is known, so that
     * a client keeps MCP's cautious defaults (may change anything, destructively).
     */
    private @Nullable ObjectNode annotations(Operation op) {
        com.calpano.uniapi.model.core.Effect effect = com.calpano.uniapi.model.Effects.of(op);
        Boolean idempotent = com.calpano.uniapi.model.Effects.idempotent(op);
        if (effect == null && idempotent == null) return null;
        ObjectNode a = mapper.createObjectNode();
        if (effect != null) {
            a.put("readOnlyHint", effect == com.calpano.uniapi.model.core.Effect.READ);
            // MCP: meaningful only where readOnlyHint is false
            if (effect != com.calpano.uniapi.model.core.Effect.READ)
                a.put("destructiveHint", effect == com.calpano.uniapi.model.core.Effect.DESTRUCTIVE);
        }
        if (idempotent != null && effect != com.calpano.uniapi.model.core.Effect.READ) a.put("idempotentHint", idempotent);
        return a;
    }

    /** The methods this handler answers, for {@code did you mean tools/call?}. */
    private static final List<String> METHODS = List.of("initialize", "ping", "tools/list", "tools/call");

    /**
     * {@code ; did you mean tools/call?} for an unknown method similar to one this handler answers, else empty: {@code
     * tools/calls} and {@code tool/call} were {@code Method not found} alone. Decided 2026-12-12 (round-28 feedback).
     */
    private static String didYouMeanMethod(String method) {
        String hint = com.calpano.uniapi.validation.Suggestions.didYouMean(method, METHODS);
        return hint.isEmpty() ? "" : "; " + hint;
    }

    private String handleToolsCall(JsonNode id, JsonNode params, McpSession session, List<List<Object>> duplicates) {
        // {"tool": "search"} without "name": what is missing, not "Unknown operation \"\"" (round-28 feedback)
        if (!params.path("name").isTextual())
            return buildErrorResponse(id, -32602, "Invalid params: params.name "
                    + (params.has("name") && !params.get("name").isNull() ? "must be a string" : "is required"));
        String name = params.path("name").asText("");
        JsonNode arguments = params.path("arguments");

        ApiDefinition def = executor.definition();
        List<Operation> allOps = new ArrayList<>();
        collectAllOperations(def.operations(), def.groups(), allOps);

        Operation operation = allOps.stream()
                .filter(op -> op.name().equals(name))
                .findFirst()
                .orElse(null);

        if (operation == null)
            return toolError(id, def, null, StandardErrors.UNKNOWN_OPERATION, com.calpano.uniapi.validation.Suggestions
                    .unknownOperation(name, allOps.stream().map(Operation::name).toList()));

        // {"name": "search", "args": {"q": "x"}}, {"name": "search", "q": "x"}: the arguments, misplaced, where
        // the call ran with none (decided 2026-12-12, round-29 feedback; amends round 24)
        if (arguments.isMissingNode() || arguments.isNull()) {
            String misplaced = misplacedArguments(def, operation, params);
            if (misplaced != null)
                return buildErrorResponse(id, -32602, "Invalid params: arguments is missing; " + misplaced);
        }
        // arguments missing or null are none; anything else must be the object of them: "arguments": "{\"q\":\"x\"}",
        // the object's JSON text, ran search with no query (decided 2026-12-12, round-24 feedback)
        if (!arguments.isMissingNode() && !arguments.isNull() && !arguments.isObject())
            return toolError(id, def, operation, StandardErrors.BAD_ARGUMENT, notAnObject(arguments));
        if (duplicates.contains(List.of("params", "arguments")))
            return toolError(id, def, operation, StandardErrors.BAD_ARGUMENT, "arguments is given more than once");
        // {"plan": "team", "plan": "basic"}: plan: is given more than once, where the tree kept the last
        List<Violation> twice = JsonDuplicates.violations(duplicates, List.of("params", "arguments"));
        if (!twice.isEmpty()) return toolError(id, executor.resolveError(operation, new ArgumentErrors(twice)));

        // The format argument chooses the result format; it is not an argument of the operation
        OperationResult opResult = operation.result();
        String formatArg = opResult != null ? formatArgument(def, operation) : null;
        ResultFormat format = opResult != null ? opResult.defaultFormat() : null;
        Violation formatViolation = null;
        if (formatArg != null && arguments != null && arguments.hasNonNull(formatArg)) {
            String asked = arguments.get(formatArg).asText();
            format = FormatNegotiator.byName(asked, opResult.formats()).orElse(null);
            if (format == null)
                // in the words of an enum violation, reported with the others: format: must be one of json, text; …
                formatViolation = new Violation(formatArg, formatArg, "enum", com.calpano.uniapi.validation.Enums.oneOf(
                        opResult.formats().stream().map(ResultFormat::name).toList(), asked));
        }

        // The JSON values the client sent, as the REST routes get them: List for an array, Map for an object
        Map<String, Object> sent = new LinkedHashMap<>();
        List<String> keyOrder = new ArrayList<>();
        String onlyFormat = onlyFormatArgument(def, operation);
        if (arguments != null && arguments.isObject()) {
            for (Map.Entry<String, JsonNode> entry : arguments.properties()) {
                keyOrder.add(entry.getKey());
                if (entry.getKey().equals(formatArg)) continue;
                // "format": "json" on a tool whose result has one format, json: what it asks for, so no violation
                if (entry.getKey().equals(onlyFormat) && namesTheFormat(operation, entry.getValue())) continue;
                // "format": null is no format, as null is no value of an optional parameter (round-33 feedback)
                if (entry.getKey().equals(onlyFormat) && entry.getValue().isNull()) continue;
                sent.put(entry.getKey(), mapper.convertValue(entry.getValue(), Object.class));
            }
        }
        Validation mode = executor.validation();
        Map<String, Object> args = Arguments.prepare(def, operation, sent, mode);
        List<Violation> violations = new ArrayList<>(ArgumentValidator.check(def, operation, args, mode));
        if (formatViolation != null) violations.add(formatViolation);
        if (!violations.isEmpty())
            // in the order of the arguments as sent, the missing last, as the CLI orders by its command line
            return toolError(id, executor.resolveError(operation, new ArgumentErrors(
                    ArgumentValidator.inArgumentOrder(oneFormatOnly(def, operation, violations, arguments), keyOrder))));

        ExecutionOutcome outcome;
        try {
            outcome = format != null
                    ? executor.execute(operation, args, format)
                    : executor.execute(operation, args);
        } catch (RuntimeException e) {
            return toolError(id, def, operation, StandardErrors.INTERNAL_ERROR, operation.name() + " failed: "
                    + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
        }

        if (outcome instanceof ExecutionOutcome.Failure failure)
            // a defaulted argument a message names says so: cardLevels (default 5)
            return toolError(id, executor.resolveError(operation, Arguments.markDefaults(failure.error(), args)));
        Object value = ((ExecutionOutcome.Success) outcome).value();

        ObjectNode item = mapper.createObjectNode();
        if (format == null) {
            item.put("type", "text");
            item.put("text", value != null ? value.toString() : "");
        } else {
            ResultOutput output;
            try {
                // A string is text as it is; JSON would only put quotes around it
                output = value instanceof CharSequence cs && !(format.producer() == ResultFormat.Producer.OPERATION)
                        && Formats.renderingOf(format.mediaType()) == Formats.Rendering.JSON
                        ? new ResultOutput(format.mediaType(), cs.toString(), null)
                        : ResultOutput.of(operation, format, value, executor.definition(), ResultRenderer.Audience.PROGRAM);
            } catch (RuntimeException e) {
                return toolError(id, def, operation, StandardErrors.RESULT_FORMAT, String.valueOf(e.getMessage()));
            }
            if (output.isText()) {
                item.put("type", "text");
                item.put("text", output.text());
            } else if (output.mediaType().startsWith("image/")) {
                item.put("type", "image");
                item.put("data", Base64.getEncoder().encodeToString(output.bytes()));
                item.put("mimeType", output.mediaType());
            } else {
                item.put("type", "resource");
                ObjectNode resource = item.putObject("resource");
                resource.put("uri", "uniapi:result/" + operation.name() + "." + format.name());
                resource.put("mimeType", output.mediaType());
                resource.put("blob", Base64.getEncoder().encodeToString(output.bytes()));
            }
        }
        ObjectNode result = mapper.createObjectNode();
        result.set("content", mapper.createArrayNode().add(item));
        if (session.atLeast(McpSession.V2025_06_18) && hasStructuredResult(def, operation)) {
            JsonNode structured = structured(value);
            // what the outputSchema says: a null optional property is left out, not "description": null (round-9)
            if (structured != null)
                com.calpano.uniapi.format.ResultRenderer.withoutOptionalNulls(def, structured, operation.result().type());
            if (structured != null) result.set("structuredContent", structured);
        }
        result.put("isError", false);
        return buildSuccessResponse(id, result);
    }

    /** The value as a JSON object, for {@code structuredContent}; null if it is none. */
    private @Nullable JsonNode structured(@Nullable Object value) {
        if (value == null) return null;
        try {
            JsonNode node = mapper.valueToTree(value);
            return node != null && node.isObject() ? node : null;
        } catch (RuntimeException notJson) {
            return null;
        }
    }

    /**
     * Whether a tool's result goes out as {@code structuredContent} too (MCP 2025-06-18): its result is an
     * object, not streamed, and every format of it is rendered by uni-api from the value, so that each call
     * has the value at hand.
     */
    static boolean hasStructuredResult(ApiDefinition def, Operation op) {
        OperationResult result = op.result();
        if (result == null || result.streaming()) return false;
        if (result.formats().stream().anyMatch(f -> f.producer() != ResultFormat.Producer.RENDERER || f.type() != null))
            return false;
        try {
            return def.resolve(result.type()) instanceof ObjectType;
        } catch (IllegalArgumentException unresolvable) {
            return false;
        }
    }

    /**
     * Whether a tool has an {@code outputSchema}: it has a structured result ({@link #hasStructuredResult})
     * whose object type declares properties. An object that declares none would only say
     * {@code {"type": "object"}}, which tells a client nothing; MCP 2025-06-18 allows {@code structuredContent}
     * without an output schema, so the result still carries it.
     */
    static boolean hasOutputSchema(ApiDefinition def, Operation op) {
        return hasStructuredResult(def, op)
                && def.resolve(op.result().type()) instanceof ObjectType ot && !ot.properties().isEmpty();
    }

    /** The {@code outputSchema} of a tool: its result's object schema, named types under {@code $defs}; null if none. */
    private @Nullable ObjectNode outputSchema(ApiDefinition def, Operation op) {
        if (!hasOutputSchema(def, op)) return null;
        ParameterType type = op.result().type();
        ObjectNode schema = mapper.valueToTree(SCHEMAS.type(def.resolve(type)));
        String description = def.descriptionOf(type);
        if (description != null && !schema.has("description")) schema.put("description", description);
        var referenced = JsonSchemas.referencedTypes(def, type);
        if (!referenced.isEmpty()) {
            ObjectNode defs = schema.putObject("$defs");
            for (String name : referenced) {
                ParameterType t = def.types().get(name);
                if (t != null) defs.set(name, mapper.valueToTree(SCHEMAS.type(t)));
            }
        }
        return schema;
    }

    /**
     * What {@code arguments} that are no JSON object are told: {@code arguments must be a JSON object, got a string;
     * send the object itself, not its JSON text}, the advice only where the string is the text of an object.
     */
    /** The keys of a {@code tools/call}'s {@code params} that MCP gives a meaning: none of them holds misplaced arguments. */
    private static final java.util.Set<String> PARAMS_KEYS = java.util.Set.of("name", "arguments", "_meta");

    /**
     * Where a {@code tools/call} without {@code arguments} has them elsewhere in {@code params}, beyond doubt: {@code
     * did you mean "arguments" instead of "args"?} where one other key holds an object (not empty) whose every key is
     * a parameter of the tool, and no other key is one; {@code the tool's arguments go in params.arguments} where every
     * other key is a parameter of the tool (flattened into {@code params}). Else null: {@code _meta}, and keys that are
     * no parameter of the tool, stay allowed, as MCP's {@code params} may carry them. kbt's {@code {"name": "search",
     * "args": {"query": "x"}}} ran search without a query. Decided 2026-12-12 (round-29 feedback); amends round 24's "a
     * misspelt args stays a call without arguments".
     */
    private @Nullable String misplacedArguments(ApiDefinition def, Operation operation, JsonNode params) {
        java.util.Set<String> names = new java.util.LinkedHashSet<>();
        for (com.calpano.uniapi.model.param.Parameter p : def.paramsOf(operation)) names.add(ArgumentValidator.keyOf(p));
        String formatArg = operation.result() != null ? formatArgument(def, operation) : null;
        if (formatArg != null) names.add(formatArg);
        if (names.isEmpty() || !params.isObject()) return null;
        List<String> others = new ArrayList<>();
        for (Map.Entry<String, JsonNode> e : params.properties())
            if (!PARAMS_KEYS.contains(e.getKey())) others.add(e.getKey());
        if (others.isEmpty()) return null;
        List<String> holders = new ArrayList<>();
        for (String key : others) {
            JsonNode v = params.get(key);
            if (names.contains(key) || !v.isObject() || v.isEmpty()) continue;
            boolean all = true;
            for (Map.Entry<String, JsonNode> e : v.properties()) all &= names.contains(e.getKey());
            if (all) holders.add(key);
        }
        boolean anyParameter = others.stream().anyMatch(names::contains);
        if (holders.size() == 1 && !anyParameter)
            return "did you mean \"arguments\" instead of " + ArgumentValidator.show(holders.get(0)) + "?";
        if (holders.isEmpty() && names.containsAll(others)) return "the tool's arguments go in params.arguments";
        return null;
    }

    private String notAnObject(JsonNode arguments) {
        String got = switch (arguments.getNodeType()) {
            case STRING -> "a string";
            case ARRAY -> "an array";
            case NUMBER -> "a number";
            case BOOLEAN -> "a boolean";
            default -> "a " + arguments.getNodeType().name().toLowerCase(java.util.Locale.ROOT);
        };
        String message = "arguments must be a JSON object, got " + got;
        if (arguments.isTextual()) {
            try {
                if (JsonText.STRICT.readTree(arguments.asText()) instanceof ObjectNode)
                    message += "; send the object itself, not its JSON text";
            } catch (Exception notJson) {
                // a string, and no more to say
            }
        }
        return message;
    }

    /** One of uni-api's own errors as a tool error, as the API declares it. */
    private String toolError(JsonNode id, ApiDefinition def, @Nullable Operation op, OperationError standard,
                             String message) {
        return toolError(id, executor.resolveError(op, ModelBuilder.error(standard.code(), message).build()));
    }

    /** {@code Error [CODE]: message}, as a tool result with {@code isError}. */
    private String toolError(JsonNode id, OperationError error) {
        return toolError(id, "Error [" + error.code() + "]: " + error.message());
    }

    private String toolError(JsonNode id, String message) {
        ObjectNode result = mapper.createObjectNode();
        ObjectNode item = mapper.createObjectNode();
        item.put("type", "text");
        // half of a surrogate pair, from a tool name or key, as its escape, never "?" (round-31 feedback)
        item.put("text", com.calpano.uniapi.validation.WholeCharacters.escaped(message));
        result.set("content", mapper.createArrayNode().add(item));
        result.put("isError", true);
        return buildSuccessResponse(id, result);
    }

    /**
     * An unknown {@code format} argument of a tool that offers none says why, before the list of its parameters, in
     * the words REST uses ({@link FormatNegotiator#advice}), the value quoted: {@code format: is not a parameter of
     * list ("text" is not available: the result has one format, json (application/json)); the only parameter is path},
     * or {@code (purge has no result to format)}. Round 7 moved the note before the list (it came last); round 33 took
     * REST's words, where MCP said {@code (the result has one format, json, so there is no format argument)}.
     */
    private List<Violation> oneFormatOnly(ApiDefinition def, Operation op, List<Violation> violations,
                                          @Nullable JsonNode arguments) {
        if (op.result() != null && formatArgument(def, op) != null) return violations;
        List<Violation> out = new ArrayList<>();
        for (Violation v : violations) {
            if (v.rule().equals("unknown") && v.path().equals(v.parameter())
                    && (v.parameter().equals("format") || v.parameter().equals("output_format"))) {
                JsonNode asked = arguments == null ? null : arguments.get(v.parameter());
                String note = FormatNegotiator.advice(op, asked == null || asked.isNull() ? null
                        : mapper.convertValue(asked, Object.class));
                v = new Violation(v.parameter(), v.path(), v.rule(), ArgumentValidator.withNote(v.message(), op.name(), note),
                        v.parameters());
            }
            out.add(v);
        }
        return out;
    }

    /**
     * The argument a client may send to name the one format of a tool that has no format argument: {@code format}, or
     * {@code output_format} where the operation has a parameter named format; null where the tool has a format
     * argument, no result, or a parameter of that name too.
     */
    private static @Nullable String onlyFormatArgument(ApiDefinition def, Operation op) {
        if (op.result() == null || formatArgument(def, op) != null) return null;
        String name = def.paramsOf(op).stream().anyMatch(p -> p.name().equals("format")) ? "output_format" : "format";
        return def.paramsOf(op).stream().anyMatch(p -> p.name().equals(name)) ? null : name;
    }

    /**
     * Whether a {@code format} value names the one format of the result, by its name or media type, in any case:
     * {@code "json"}, {@code "application/json"}. Such an argument is dropped without a word, since it asks for what
     * the tool answers anyway; any other value is reported as before. Decided 2026-12-11 (round-7 feedback).
     */
    private static boolean namesTheFormat(Operation op, JsonNode value) {
        // its media type with parameters too, "application/json; charset=utf-8" (round-33 feedback)
        return value.isTextual() && FormatNegotiator.names(op.result().defaultFormat(), value.asText());
    }

    /**
     * The name of the argument that chooses the result format, when the result has more than one:
     * {@code format}, or {@code output_format} if the operation has a parameter named format.
     */
    static @Nullable String formatArgument(ApiDefinition def, Operation op) {
        if (op.result() == null || op.result().formats().size() < 2) return null;
        return def.paramsOf(op).stream().anyMatch(p -> p.name().equals("format")) ? "output_format" : "format";
    }

    /**
     * The JSON Schema of the tool's arguments, with what validation enforces: {@code required}, the
     * constraints of each type, named types under {@code $defs}, and in {@link Validation#STRICT}
     * {@code additionalProperties: false}.
     */
    private ObjectNode buildInputSchema(ApiDefinition def, Operation op) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = mapper.createObjectNode();
        ArrayNode required = mapper.createArrayNode();

        for (Parameter param : def.paramsOf(op)) {
            String key = ArgumentValidator.keyOf(param);
            ObjectNode propNode = mapper.valueToTree(SCHEMAS.param(param));
            ParameterType type = switch (param) {
                case SingleParam single -> single.type();
                case PositionalParam positional -> positional.type();
                default -> null;
            };
            describe(propNode, type != null ? describedBy(def, param.description(), type) : param.description());
            properties.set(key, propNode);
            if (JsonSchemas.mustGive(def, param)) required.add(key);
        }

        String formatArg = formatArgument(def, op);
        if (formatArg != null) {
            ObjectNode f = mapper.createObjectNode();
            f.put("type", "string");
            ArrayNode names = f.putArray("enum");
            op.result().formats().forEach(fmt -> names.add(fmt.name()));
            f.put("description", "Format of the result; default " + op.result().defaultFormat().name() + ".");
            properties.set(formatArg, f);
        }

        schema.set("properties", properties);
        if (!required.isEmpty()) schema.set("required", required);
        if (executor.validation() == Validation.STRICT) schema.put("additionalProperties", false);
        var referenced = JsonSchemas.referencedTypes(def, op);
        if (!referenced.isEmpty()) {
            ObjectNode defs = schema.putObject("$defs");
            for (String name : referenced) {
                ParameterType t = def.types().get(name);
                if (t != null) defs.set(name, mapper.valueToTree(SCHEMAS.type(t)));
            }
        }
        return schema;
    }

    private static void describe(ObjectNode node, @Nullable String description) {
        if (description != null) node.put("description", description);
    }

    /** A parameter's own description, else its type's. */
    private static @Nullable String describedBy(ApiDefinition def, @Nullable String own, ParameterType type) {
        return own != null ? own : def.descriptionOf(type);
    }

    private void collectAllOperations(List<Operation> ops, List<OperationGroup> groups, List<Operation> result) {
        result.addAll(ops);
        for (OperationGroup group : groups) {
            collectAllOperations(group.operations(), group.nested(), result);
        }
    }

    private String buildSuccessResponse(JsonNode id, JsonNode result) {
        ObjectNode response = mapper.createObjectNode();
        response.put("jsonrpc", "2.0");
        response.set("result", result);
        if (id != null) {
            response.set("id", id);
        } else {
            response.putNull("id");
        }
        try {
            return mapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private String buildErrorResponse(JsonNode id, int code, String message) {
        ObjectNode response = mapper.createObjectNode();
        response.put("jsonrpc", "2.0");
        ObjectNode error = mapper.createObjectNode();
        error.put("code", code);
        // half of a surrogate pair, from a method name, as its escape, never "?" (round-31 feedback)
        error.put("message", com.calpano.uniapi.validation.WholeCharacters.escaped(message));
        response.set("error", error);
        if (id != null) {
            response.set("id", id);
        } else {
            response.putNull("id");
        }
        try {
            return mapper.writeValueAsString(response);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
