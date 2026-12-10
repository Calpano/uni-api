package com.calpano.uniapi.adapter.rest;

import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.HttpPaths;
import com.calpano.uniapi.model.ParamBuilder;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BinaryType;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SingleParam;
import io.javalin.http.Context;
import io.javalin.http.Handler;
import java.nio.charset.StandardCharsets;
import java.util.Comparator;
import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.format.FormatNegotiator;
import com.calpano.uniapi.format.ResultOutput;
import com.calpano.uniapi.format.ResultRenderer;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import io.javalin.Javalin;

import io.javalin.config.JavalinConfig;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

public class UniApiRestServer {

    private final IExecutor executor;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());
    private final OpenApiSpecGenerator specGenerator = new OpenApiSpecGenerator();
    private Javalin app;
    private Consumer<JavalinConfig> extraRoutes;

    public UniApiRestServer(IExecutor executor) {
        this.executor = executor;
    }

    /**
     * Routes of the embedder's own, registered alongside the generated ones.
     *
     * <p>An operation is a {@code POST} with a JSON body, which is the right shape for a client that
     * knows what it is calling and the wrong one for a browser following a link. Serving a file for
     * a browser to open needs a {@code GET} whose response is the file, and generating that from an
     * operation definition would mean inventing a second meaning for every operation. So the
     * embedder adds what it needs, and keeps whatever the API generates.
     *
     * <p>Must be called before {@link #start(int)}: Javalin registers routes while the server is
     * being configured, and there is no adding them afterwards.
     */
    public UniApiRestServer routes(Consumer<JavalinConfig> extraRoutes) {
        this.extraRoutes = extraRoutes;
        return this;
    }

    /**
     * Starts on every interface.
     *
     * <p>Kept as it was, so nothing that already calls it changes behaviour. A server that answers
     * the network is the right default for something deployed and the wrong one for a tool run on a
     * laptop, and only the caller knows which it is — {@link #start(String, int)} is how it says so.
     */
    public UniApiRestServer start(int port) {
        return start(null, port);
    }

    /**
     * Starts bound to {@code host}, or to every interface when it is null.
     *
     * <p>{@code "127.0.0.1"} is the one worth knowing: it makes the port unreachable from anywhere
     * but this machine, which is what an API that reads local files wants. Binding is the only way
     * to get that — a check on the request's remote address can be defeated by a forged header, and
     * a firewall rule is somewhere else and someone else's.
     */
    public UniApiRestServer start(String host, int port) {
        app = Javalin.create(config -> {
            config.startup.showJavalinBanner = false;

            // The embedder's first, so it can serve a path the generated routes would otherwise
            // claim -- and so a reader sees what is being added before the generated bulk.
            if (extraRoutes != null) extraRoutes.accept(config);

            config.routes.get("/openapi.json", ctx -> {
                String serverUrl = ctx.scheme() + "://" + ctx.host();
                var spec = specGenerator.generate(executor.definition(), serverUrl);
                ctx.contentType("application/json");
                ctx.result(jsonMapper.writerWithDefaultPrettyPrinter().writeValueAsString(spec));
            });

            config.routes.get("/openapi.yaml", ctx -> {
                String serverUrl = ctx.scheme() + "://" + ctx.host();
                var spec = specGenerator.generate(executor.definition(), serverUrl);
                ctx.contentType("text/yaml");
                ctx.result(yamlMapper.writerWithDefaultPrettyPrinter().writeValueAsString(spec));
            });

            config.routes.get("/api/operations", ctx -> {
                ApiDefinition def = executor.definition();
                List<String> names = new ArrayList<>();
                collectOperationNames(def.operations(), def.groups(), names);
                ctx.json(names);
            });

            config.routes.post("/api/operations/{name}", ctx -> {
                String opName = ctx.pathParam("name");
                ApiDefinition def = executor.definition();
                Operation operation = findOperation(opName, def.operations(), def.groups());
                if (operation == null) {
                    ctx.status(404);
                    ctx.json(Map.of("error", "Operation not found: " + opName));
                    return;
                }
                String body = ctx.body();
                Map<String, Object> args;
                if (body == null || body.isBlank()) {
                    args = new HashMap<>();
                } else {
                    args = jsonMapper.readValue(body, new TypeReference<Map<String, Object>>() {});
                }
                respond(ctx, operation, args, def);
            });

            // Each operation with a path also at its own method and path, most specific first, so
            // that /orders/report wins over /orders/{orderId}
            ApiDefinition def = executor.definition();
            List<Operation> routed = new ArrayList<>();
            collectOperations(def.operations(), def.groups(), routed);
            routed.removeIf(op -> op.path() == null);
            routed.sort(Comparator.comparing(op -> specificity(op.path())));
            for (Operation op : routed) {
                checkNotReserved(op);
                Handler handler = ctx -> {
                    Map<String, Object> args;
                    try {
                        args = arguments(ctx, op, def);
                    } catch (IllegalArgumentException e) {
                        ctx.status(400);
                        ctx.json(Map.of("code", "BAD_ARGUMENT", "message", String.valueOf(e.getMessage())));
                        return;
                    }
                    respond(ctx, op, args, def);
                };
                switch (HttpPaths.methodOf(op)) {
                    case GET     -> config.routes.get(op.path(), handler);
                    case POST    -> config.routes.post(op.path(), handler);
                    case PUT     -> config.routes.put(op.path(), handler);
                    case PATCH   -> config.routes.patch(op.path(), handler);
                    case DELETE  -> config.routes.delete(op.path(), handler);
                    case HEAD    -> config.routes.head(op.path(), handler);
                    case OPTIONS -> config.routes.options(op.path(), handler);
                }
            }
        });

        if (host == null) {
            app.start(port);
        } else {
            app.start(host, port);
        }
        return this;
    }

    /** Negotiates, runs and answers: the same for the uni-api route and an operation's own. */
    private void respond(Context ctx, Operation operation, Map<String, Object> args, ApiDefinition def) {
        OperationResult result = operation.result();
        ResultFormat format = null;
        if (result != null) {
            // Negotiate before running: an unacceptable Accept must not cause side effects
            format = FormatNegotiator.negotiate(ctx.header("Accept"), result.formats()).orElse(null);
            if (format == null) {
                ctx.status(406);
                ctx.json(Map.of(
                        "code", "NOT_ACCEPTABLE",
                        "message", "Cannot answer with any media type the Accept header allows",
                        "available", result.formats().stream().map(ResultFormat::mediaType).toList()));
                return;
            }
            if (result.formats().size() > 1) ctx.header("Vary", "Accept");
        }
        ExecutionOutcome outcome = format != null
                ? executor.execute(operation, args, format)
                : executor.execute(operation, args);
        if (outcome instanceof ExecutionOutcome.Success success) {
            if (format == null) {
                ctx.status(204);
                return;
            }
            ResultOutput output;
            try {
                output = ResultOutput.of(operation, format, success.value(), def, ResultRenderer.Audience.PROGRAM);
            } catch (RuntimeException e) {
                ctx.status(500);
                ctx.json(Map.of("code", "RESULT_FORMAT", "message", String.valueOf(e.getMessage())));
                return;
            }
            ctx.status(200);
            ctx.contentType(output.isText() ? output.mediaType() + "; charset=utf-8" : output.mediaType());
            ctx.result(output.asBytes());
        } else if (outcome instanceof ExecutionOutcome.Failure failure) {
            OperationError error = failure.error();
            ctx.status(error.resolvedHttpStatus());
            ctx.json(Map.of("code", error.code(), "message", error.message()));
        }
    }

    /** The arguments of a call on an operation's own route: each from where its binding says. */
    private Map<String, Object> arguments(Context ctx, Operation op, ApiDefinition def) throws Exception {
        Map<String, Object> args = new HashMap<>();
        for (Parameter p : op.params()) {
            ParameterType type = typeOf(p);
            switch (HttpPaths.bindingOf(p)) {
                case PATH -> args.put(p.name(), ArgumentParser.parse(p.name(), ctx.pathParam(p.name()), type, def));
                case QUERY -> {
                    List<String> values = ctx.queryParams(p.name());
                    if (values.isEmpty()) continue;
                    boolean many = p instanceof ListParam || def.resolve(type) instanceof ArrayType;
                    if (many) {
                        List<Object> list = new ArrayList<>();
                        for (String v : values) list.add(ArgumentParser.parse(p.name(), v, type, def));
                        args.put(p.name(), list);
                    } else {
                        args.put(p.name(), ArgumentParser.parse(p.name(), values.get(0), type, def));
                    }
                }
                case HEADER -> {
                    String v = ctx.header(p.name());
                    if (v != null) args.put(p.name(), ArgumentParser.parse(p.name(), v, type, def));
                }
                case COOKIE_ENV_VAR -> {
                    String v = ctx.cookie(p.name());
                    if (v != null) args.put(p.name(), ArgumentParser.parse(p.name(), v, type, def));
                }
                case BODY -> {
                    byte[] body = ctx.bodyAsBytes();
                    if (body.length == 0) continue;
                    ParameterType resolved = def.resolve(type);
                    String contentType = ctx.contentType() != null ? Formats.normalize(ctx.contentType()) : "application/json";
                    if (resolved instanceof BinaryType) args.put(p.name(), body);
                    else if (Formats.renderingOf(contentType) == Formats.Rendering.JSON)
                        args.put(p.name(), jsonMapper.readValue(body, Object.class));
                    else args.put(p.name(), new String(body, StandardCharsets.UTF_8));
                }
            }
        }
        return args;
    }

    private static ParameterType typeOf(Parameter p) {
        return switch (p) {
            case SingleParam sp -> sp.type();
            case PositionalParam pp -> pp.type();
            case ListParam lp -> lp.itemType();
            case Flag ignored -> ParamBuilder.booleanType();
        };
    }

    /** Sorts literal segments before variables, segment by segment: {@code /orders/report} before {@code /orders/{id}}. */
    static String specificity(String path) {
        StringBuilder key = new StringBuilder();
        for (String segment : path.split("/")) key.append(segment.contains("{") ? '1' : '0');
        return key + path;
    }

    private static void checkNotReserved(Operation op) {
        String path = op.path();
        if (path.equals("/openapi.json") || path.equals("/openapi.yaml")
                || path.equals("/api/operations") || path.startsWith("/api/operations/"))
            throw new IllegalStateException("Operation '" + op.name() + "' has path " + path
                    + ", which this server keeps for itself");
    }

    private static void collectOperations(List<Operation> ops, List<OperationGroup> groups, List<Operation> into) {
        into.addAll(ops);
        for (OperationGroup g : groups) collectOperations(g.operations(), g.nested(), into);
    }

    public int port() {
        return app.port();
    }

    public void stop() {
        app.stop();
    }

    private void collectOperationNames(List<Operation> ops, List<OperationGroup> groups, List<String> names) {
        for (Operation op : ops) names.add(op.name());
        for (OperationGroup group : groups) {
            collectOperationNames(group.operations(), group.nested(), names);
        }
    }

    private Operation findOperation(String name, List<Operation> ops, List<OperationGroup> groups) {
        for (Operation op : ops) {
            if (op.name().equals(name)) return op;
        }
        for (OperationGroup group : groups) {
            Operation found = findOperation(name, group.operations(), group.nested());
            if (found != null) return found;
        }
        return null;
    }
}
