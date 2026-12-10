package com.calpano.uniapi.adapter.rest;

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
                        output = ResultOutput.of(operation, format, success.value(), def,
                                ResultRenderer.Audience.PROGRAM);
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
                    int status = error.resolvedHttpStatus();
                    ctx.status(status);
                    ctx.json(Map.of(
                        "code", error.code(),
                        "message", error.message()
                    ));
                }
            });
        });

        if (host == null) {
            app.start(port);
        } else {
            app.start(host, port);
        }
        return this;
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
