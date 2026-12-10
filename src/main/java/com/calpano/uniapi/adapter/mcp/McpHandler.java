package com.calpano.uniapi.adapter.mcp;

import com.calpano.uniapi.format.FormatNegotiator;
import com.calpano.uniapi.format.ResultOutput;
import com.calpano.uniapi.format.ResultRenderer;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.core.ResultFormat;
import java.util.Base64;
import org.jspecify.annotations.Nullable;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StringType;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

public class McpHandler {

    private final IExecutor executor;
    private final ObjectMapper mapper = new ObjectMapper();

    public McpHandler(IExecutor executor) {
        this.executor = executor;
    }

    /**
     * Process one JSON-RPC request string. Returns response string, or null for notifications.
     */
    public String handle(String requestJson) {
        try {
            JsonNode req = mapper.readTree(requestJson);
            String method = req.path("method").asText("");
            JsonNode id = req.has("id") ? req.get("id") : null;
            JsonNode params = req.path("params");

            return switch (method) {
                case "initialize" -> handleInitialize(id, params);
                case "initialized" -> null; // notification
                case "tools/list" -> handleToolsList(id);
                case "tools/call" -> handleToolsCall(id, params);
                default -> buildErrorResponse(id, -32601, "Method not found");
            };
        } catch (Exception e) {
            return buildErrorResponse(null, -32700, "Parse error: " + e.getMessage());
        }
    }

    private String handleInitialize(JsonNode id, JsonNode params) {
        ApiDefinition def = executor.definition();
        ObjectNode result = mapper.createObjectNode();
        result.put("protocolVersion", "2024-11-05");
        ObjectNode capabilities = mapper.createObjectNode();
        capabilities.set("tools", mapper.createObjectNode());
        result.set("capabilities", capabilities);
        ObjectNode serverInfo = mapper.createObjectNode();
        serverInfo.put("name", def.name());
        serverInfo.put("version", def.version());
        result.set("serverInfo", serverInfo);
        return buildSuccessResponse(id, result);
    }

    private String handleToolsList(JsonNode id) {
        ApiDefinition def = executor.definition();
        List<Operation> allOps = new ArrayList<>();
        collectAllOperations(def.operations(), def.groups(), allOps);

        ArrayNode tools = mapper.createArrayNode();
        for (Operation op : allOps) {
            ObjectNode tool = mapper.createObjectNode();
            tool.put("name", op.name());
            if (op.description() != null) tool.put("description", op.description());
            tool.set("inputSchema", buildInputSchema(def, op));
            tools.add(tool);
        }

        ObjectNode result = mapper.createObjectNode();
        result.set("tools", tools);
        return buildSuccessResponse(id, result);
    }

    private String handleToolsCall(JsonNode id, JsonNode params) {
        String name = params.path("name").asText("");
        JsonNode arguments = params.path("arguments");

        ApiDefinition def = executor.definition();
        List<Operation> allOps = new ArrayList<>();
        collectAllOperations(def.operations(), def.groups(), allOps);

        Operation operation = allOps.stream()
                .filter(op -> op.name().equals(name))
                .findFirst()
                .orElse(null);

        if (operation == null) {
            ObjectNode result = mapper.createObjectNode();
            ArrayNode content = mapper.createArrayNode();
            ObjectNode item = mapper.createObjectNode();
            item.put("type", "text");
            item.put("text", "Unknown tool: " + name);
            content.add(item);
            result.set("content", content);
            result.put("isError", true);
            return buildSuccessResponse(id, result);
        }

        // The format argument chooses the result format; it is not an argument of the operation
        OperationResult opResult = operation.result();
        String formatArg = opResult != null ? formatArgument(operation) : null;
        ResultFormat format = opResult != null ? opResult.defaultFormat() : null;
        if (formatArg != null && arguments != null && arguments.hasNonNull(formatArg)) {
            String asked = arguments.get(formatArg).asText();
            format = FormatNegotiator.byName(asked, opResult.formats()).orElse(null);
            if (format == null)
                return toolError(id, "Unknown format '" + asked + "'; choose one of: "
                        + String.join(", ", opResult.formats().stream().map(ResultFormat::name).toList()));
        }

        Map<String, Object> args = new HashMap<>();
        if (arguments != null && arguments.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = arguments.fields();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> entry = fields.next();
                if (entry.getKey().equals(formatArg)) continue;
                JsonNode val = entry.getValue();
                if (val.isTextual()) {
                    args.put(entry.getKey(), val.asText());
                } else if (val.isBoolean()) {
                    args.put(entry.getKey(), val.asBoolean());
                } else if (val.isNumber()) {
                    args.put(entry.getKey(), val.numberValue());
                } else {
                    args.put(entry.getKey(), val.toString());
                }
            }
        }

        ExecutionOutcome outcome = format != null
                ? executor.execute(operation, args, format)
                : executor.execute(operation, args);

        if (outcome instanceof ExecutionOutcome.Failure failure)
            return toolError(id, "Error [" + failure.error().code() + "]: " + failure.error().message());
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
                return toolError(id, "Error [RESULT_FORMAT]: " + e.getMessage());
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
        result.put("isError", false);
        return buildSuccessResponse(id, result);
    }

    private String toolError(JsonNode id, String message) {
        ObjectNode result = mapper.createObjectNode();
        ObjectNode item = mapper.createObjectNode();
        item.put("type", "text");
        item.put("text", message);
        result.set("content", mapper.createArrayNode().add(item));
        result.put("isError", true);
        return buildSuccessResponse(id, result);
    }

    /**
     * The name of the argument that chooses the result format, when the result has more than one:
     * {@code format}, or {@code output_format} if the operation has a parameter named format.
     */
    static @Nullable String formatArgument(Operation op) {
        if (op.result() == null || op.result().formats().size() < 2) return null;
        return op.params().stream().anyMatch(p -> p.name().equals("format")) ? "output_format" : "format";
    }

    private ObjectNode buildInputSchema(ApiDefinition def, Operation op) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = mapper.createObjectNode();

        for (Parameter param : op.params()) {
            ObjectNode propNode = mapper.createObjectNode();
            if (param instanceof Flag) {
                propNode.put("type", "boolean");
                describe(propNode, param.description());
                properties.set(param.name(), propNode);
            } else if (param instanceof SingleParam single) {
                propNode.put("type", jsonTypeName(def.resolve(single.type())));
                describe(propNode, describedBy(def, single.description(), single.type()));
                properties.set(single.name(), propNode);
            } else if (param instanceof ListParam list) {
                propNode.put("type", "array");
                describe(propNode, list.description());
                properties.set(param.name(), propNode);
            } else if (param instanceof PositionalParam positional) {
                String key = positional.name().isEmpty() ? "#" + positional.index() : positional.name();
                propNode.put("type", jsonTypeName(def.resolve(positional.type())));
                describe(propNode, describedBy(def, positional.description(), positional.type()));
                properties.set(key, propNode);
            }
        }

        String formatArg = formatArgument(op);
        if (formatArg != null) {
            ObjectNode f = mapper.createObjectNode();
            f.put("type", "string");
            ArrayNode names = f.putArray("enum");
            op.result().formats().forEach(fmt -> names.add(fmt.name()));
            f.put("description", "Format of the result; default " + op.result().defaultFormat().name() + ".");
            properties.set(formatArg, f);
        }

        schema.set("properties", properties);
        return schema;
    }

    private static void describe(ObjectNode node, @Nullable String description) {
        if (description != null) node.put("description", description);
    }

    /** A parameter's own description, else its type's. */
    private static @Nullable String describedBy(ApiDefinition def, @Nullable String own, ParameterType type) {
        return own != null ? own : def.descriptionOf(type);
    }

    private String jsonTypeName(ParameterType type) {
        if (type instanceof StringType) return "string";
        if (type instanceof BooleanType) return "boolean";
        if (type instanceof IntegerType) return "integer";
        if (type instanceof NumberType) return "number";
        if (type instanceof ArrayType) return "array";
        if (type instanceof ObjectType) return "object";
        return "string";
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
        error.put("message", message);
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
