package com.calpano.uniapi.adapter.rest;

import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.HttpPaths;
import com.calpano.uniapi.model.ParamBuilder;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.StandardErrors;
import org.jspecify.annotations.Nullable;
import java.util.LinkedHashMap;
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
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Predicate;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.validation.ArgumentErrors;
import com.calpano.uniapi.validation.ArgumentValidator;
import com.calpano.uniapi.validation.Arguments;
import com.calpano.uniapi.validation.Validation;
import com.fasterxml.jackson.databind.JsonNode;
import com.calpano.uniapi.validation.Violation;
import com.fasterxml.jackson.core.JacksonException;
import com.calpano.uniapi.validation.JsonDuplicates;
import com.calpano.uniapi.validation.JsonText;
import com.calpano.uniapi.validation.SplitItems;

public class UniApiRestServer {

    private final IExecutor executor;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final ObjectMapper yamlMapper = new ObjectMapper(new YAMLFactory());
    private final OpenApiSpecGenerator specGenerator;
    private Javalin app;
    private Consumer<JavalinConfig> extraRoutes;
    private @Nullable Handler notFound;
    private @Nullable String mcpPath;
    private com.calpano.uniapi.adapter.mcp.@Nullable McpStreamableServer mcp;
    private final com.calpano.uniapi.adapter.CrossSiteGuard guard = new com.calpano.uniapi.adapter.CrossSiteGuard();

    public UniApiRestServer(IExecutor executor) {
        this.executor = executor;
        this.specGenerator = new OpenApiSpecGenerator(executor.validation());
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
     * Serves MCP's Streamable HTTP transport at {@code path} on this server's port, for the same executor, as a
     * {@link com.calpano.uniapi.adapter.mcp.McpStreamableServer} serves it on its own: sessions, {@code DELETE},
     * {@code MCP-Protocol-Version}, {@code 202} for a notification, {@code 405} for {@code GET} (a small HTML page for a
     * browser). The path then counts as uni-api's: a wrong method on it is answered in JSON. Must be called before
     * {@link #start(int)}. Decided 2026-12-11 (round-7 feedback).
     *
     * @param path such as {@code "/mcp"}; not one of uni-api's own paths
     */
    public UniApiRestServer mcp(String path) {
        if (!path.startsWith("/") || path.equals("/openapi.json") || path.equals("/openapi.yaml")
                || path.equals("/api/operations") || path.startsWith("/api/operations/"))
            throw new IllegalArgumentException("MCP cannot be served at " + path + ", which this server keeps for itself");
        this.mcpPath = path;
        this.mcp = new com.calpano.uniapi.adapter.mcp.McpStreamableServer(executor).guard(guard);
        return this;
    }

    /**
     * Origins of web pages that may call this server besides the loopback ones ({@code http://localhost:5173}, any
     * port) and its own: {@code "https://app.example.com"}, or {@code "*"} for any. A request from any other page is
     * {@code 403 FORBIDDEN_ORIGIN}, on every route of the server, the host's included, and on MCP. See
     * {@link com.calpano.uniapi.adapter.CrossSiteGuard}. Decided 2026-12-11 (round-9 feedback).
     */
    public UniApiRestServer allowedOrigins(String... origins) {
        guard.allowedOrigins(origins);
        return this;
    }

    /**
     * <b>Only</b> these host names, besides this machine's own names and the loopback names: restrictive, so that IP
     * addresses (a phone on the LAN by {@code http://192.168.1.20:8080}) and names without a dot (a container's service
     * name) are refused once one is given; {@code allowedHosts("localhost")} keeps a server on {@code 0.0.0.0} to
     * loopback names; {@code "*"} answers any. To add a name and refuse nothing else (a reverse proxy's domain,
     * {@code mybox.fritz.box}), use {@link #alsoAllowedHosts(String...)}. See
     * {@link com.calpano.uniapi.adapter.CrossSiteGuard#allowedHosts}. Decided 2026-12-11 (round-9 feedback; round 10:
     * dotted names on every interface; round 11: "only").
     */
    public UniApiRestServer allowedHosts(String... hosts) {
        guard.allowedHosts(hosts);
        return this;
    }

    /**
     * Host names this server is answered by <b>as well</b>: a reverse proxy's domain, {@code mybox.fritz.box},
     * {@code svc.ns}; additive, so that everything answered without it still is (IP addresses, names without a dot
     * from the network, this machine's own names). What every {@code FORBIDDEN_HOST} message advises. See
     * {@link com.calpano.uniapi.adapter.CrossSiteGuard#alsoAllowedHosts}. Decided 2026-12-11 (round-11 feedback).
     */
    public UniApiRestServer alsoAllowedHosts(String... hosts) {
        guard.alsoAllowedHosts(hosts);
        return this;
    }

    /**
     * Names that are this machine as much as {@code localhost}, beyond {@code host.docker.internal} and the other
     * names container runtimes give it ({@code CrossSiteGuard.HOST_MACHINE_NAMES}): answered on every request, without
     * holding any other request to a list as {@link #allowedHosts} does. See
     * {@link com.calpano.uniapi.adapter.CrossSiteGuard#allowedLoopbackHosts}. Decided 2026-12-11 (round-10 feedback).
     */
    public UniApiRestServer allowedLoopbackHosts(String... names) {
        guard.allowedLoopbackHosts(names);
        return this;
    }

    /** The guard of this server's requests ({@link #allowedOrigins}, {@link #allowedHosts}), shared with its MCP. */
    public com.calpano.uniapi.adapter.CrossSiteGuard guard() {
        return guard;
    }

    /**
     * How the host answers a request that no route takes, outside uni-api's own paths: a page of its own, say.
     * Without it the answer is {@code 404 NO_ROUTE}, {@code No route at GET /x}, as JSON for a client that
     * accepts JSON, else as HTML or plain text. uni-api's own paths ({@code /api/operations/...} and paths near an
     * operation's own) are always answered with {@code UNKNOWN_OPERATION}. The handler is called with status 404
     * set. Must be called before {@link #start(int)}.
     */
    public UniApiRestServer notFound(Handler handler) {
        this.notFound = handler;
        return this;
    }

    /**
     * Starts on the loopback interface, {@code 127.0.0.1}: only this machine reaches the server.
     *
     * <p>Until 2.1.0 this bound every interface, the right default for something deployed and the wrong one for a
     * tool run on a laptop, which then answered anyone on its network. A server meant for the network says so,
     * {@code start(Hosts.ALL_INTERFACES, port)}; see {@link #start(String, int)}. Decided 2026-12-11 (round-7
     * feedback).
     */
    public UniApiRestServer start(int port) {
        return start(null, port);
    }

    /**
     * Starts bound to {@code host}; to the loopback interface, {@code 127.0.0.1}, when it is null
     * ({@link com.calpano.uniapi.adapter.Hosts}). {@code "0.0.0.0"} ({@code Hosts.ALL_INTERFACES}) binds every
     * interface, and logs a warning that the server is reachable from other machines.
     *
     * <p>Binding is the one sure way to keep a port to this machine: a check on the request's remote address can be
     * defeated by a forged header, and a firewall rule is somewhere else and someone else's.
     */
    public UniApiRestServer start(@Nullable String host, int port) {
        app = Javalin.create(config -> {
            config.startup.showJavalinBanner = false;
            // A request Jetty refuses before any route (a Host header with a quote: "Bad HostPort") is answered in
            // the {code, message} body of every other error, not Jetty's HTML page (round-13 feedback); on
            // the path MCP is mounted at in a JSON-RPC envelope, as MCP answers there (round-15 feedback)
            String mounted = mcpPath;
            config.jetty.modifyServer(server -> server.setErrorHandler(new JsonErrorHandler("application/json",
                    (path, status, message) -> mounted != null && mounted.equals(path)
                            ? JsonErrorHandler.jsonRpcBody(status, message) : JsonErrorHandler.plain(status, message))));

            // A route that exists with another method is 405 with Allow; one that does not exist 404; both in
            // the {code, message} body of every other error, not Javalin's text/plain
            config.http.prefer405over404 = true;
            config.routes.exception(io.javalin.http.MethodNotAllowedResponse.class, (e, ctx) -> {
                ApiDefinition def = executor.definition();
                String path = decodedPath(ctx);
                // GET /api/operations/tenans: no such operation, whatever the method
                String name = operationNameIn(path);
                if (name != null && findOperation(name, def.operations(), def.groups()) == null) {
                    List<String> names = new ArrayList<>();
                    collectOperationNames(def.operations(), def.groups(), names);
                    answerOnUniApiPath(ctx, executor.resolveError(null, ModelBuilder.error(
                            StandardErrors.UNKNOWN_OPERATION.code(),
                            com.calpano.uniapi.validation.Suggestions.unknownOperation(name, names)).build()));
                    return;
                }
                // the MCP path routes GET only to answer it 405 itself: it allows POST and DELETE (round-8 feedback)
                List<String> allowed = path.equals(mcpPath) ? List.of("POST", "DELETE") : allowedMethods(e.getDetails());
                if (!allowed.isEmpty()) ctx.header("Allow", String.join(", ", allowed));
                OperationError error = ModelBuilder.error(METHOD_NOT_ALLOWED, ctx.method() + " is not allowed on " + path
                        + (allowed.isEmpty() ? "" : "; use " + Violation.list(allowed))).httpStatus(405).build();
                // uni-api's paths answer in JSON, except to a browser; the host's as its 404 does, by Accept
                if (isUniApiPath(def, path) || path.equals(mcpPath)) answerOnUniApiPath(ctx, error);
                else answerByAccept(ctx, error);
            });
            config.routes.exception(io.javalin.http.NotFoundResponse.class, (e, ctx) -> {
                // Javalin's own "Endpoint GET /x not found"; a handler's NotFoundResponse keeps its message
                boolean noRoute = e.getMessage() == null || e.getMessage().startsWith("Endpoint ")
                        || e.getMessage().equals("Not Found") || e.getMessage().equals("Not found");
                if (!noRoute) {
                    answer(ctx, ModelBuilder.error("NOT_FOUND", e.getMessage()).httpStatus(404).build(), Map.of());
                    return;
                }
                ApiDefinition def = executor.definition();
                String unknown = unknownOperationAt(def, ctx.method().name(), decodedPath(ctx));
                if (unknown != null) {
                    answerOnUniApiPath(ctx, executor.resolveError(null, ModelBuilder.error(
                            StandardErrors.UNKNOWN_OPERATION.code(), unknown).build()));
                } else {
                    noRoute(ctx);
                }
            });

            // Before any route, the host's too: a page of another site, or a rebound DNS name, is refused (round-9
            // feedback). The MCP path answers its own refusals, as JSON-RPC errors, with the same guard.
            Handler crossSite = ctx -> {
                if (mcpPath != null && ctx.path().equals(mcpPath)) return;
                OperationError refused = guard.check(ctx.header("Host"), ctx.header("Origin"),
                        com.calpano.uniapi.adapter.CrossSiteGuard.isLoopbackAddress(ctx.req().getLocalAddr()),
                        ctx.req().getLocalPort());
                if (refused != null) {
                    answer(ctx, refused, Map.of());
                    ctx.skipRemainingHandlers();
                }
            };
            config.routes.before(crossSite);
            // a refused WebSocket upgrade gets the same JSON body: Javalin sends only the status of a handler before
            // an upgrade, so the body is written to the response itself (round-16 feedback: it was empty)
            config.routes.wsBeforeUpgrade(ctx -> {
                OperationError refused = guard.check(ctx.header("Host"), ctx.header("Origin"),
                        com.calpano.uniapi.adapter.CrossSiteGuard.isLoopbackAddress(ctx.req().getLocalAddr()),
                        ctx.req().getLocalPort());
                if (refused != null) refuseUpgrade(ctx, refused);
            });
            // an upgrade to a path without a WebSocket handler: the guard above first, then NO_ROUTE as for HTTP; was
            // Jetty's 404 "WebSocket handler not found", before the guard (round-17 feedback). The handler for any path
            // is added after the embedder's, so that it takes only an upgrade none of theirs takes.
            config.routes.wsBeforeUpgrade(ctx -> {
                // the first endpoint is the WebSocket handler's, the others these handlers'
                List<io.javalin.router.Endpoint> matched = ctx.endpoints().list();
                if (matched.isEmpty() || !NO_WEBSOCKET.equals(matched.get(0).path)) return;
                refuseUpgrade(ctx, ModelBuilder.error(StandardErrors.NO_ROUTE.code(), "No route at " + ctx.method()
                        + " " + decodedPath(ctx)).httpStatus(StandardErrors.NO_ROUTE.resolvedHttpStatus()).build());
            });

            // The embedder's first, so it can serve a path the generated routes would otherwise
            // claim -- and so a reader sees what is being added before the generated bulk.
            if (extraRoutes != null) extraRoutes.accept(config);
            if (mcp != null) mcp.routes(config, mcpPath);
            config.routes.ws(NO_WEBSOCKET, ws -> {});

            io.javalin.http.Handler openApiJson = ctx -> {
                String serverUrl = ctx.scheme() + "://" + ctx.host();
                var spec = specGenerator.generate(executor.definition(), serverUrl);
                ctx.contentType("application/json; charset=utf-8");
                ctx.result(jsonMapper.writerWithDefaultPrettyPrinter().writeValueAsString(spec));
            };
            io.javalin.http.Handler openApiYaml = ctx -> {
                String serverUrl = ctx.scheme() + "://" + ctx.host();
                var spec = specGenerator.generate(executor.definition(), serverUrl);
                ctx.contentType("text/yaml; charset=utf-8");
                ctx.result(yamlMapper.writerWithDefaultPrettyPrinter().writeValueAsString(spec));
            };
            config.routes.get("/openapi.json", openApiJson);
            config.routes.get("/openapi.yaml", openApiYaml);
            // HEAD as GET, without the body: its Content-Type and length, where it was 200 text/plain, length 0
            // (decided 2026-12-12, round-31 feedback)
            config.routes.head("/openapi.json", openApiJson);
            config.routes.head("/openapi.yaml", openApiYaml);

            config.routes.get("/api/operations", ctx -> {
                ApiDefinition def = executor.definition();
                List<String> names = new ArrayList<>();
                collectOperationNames(def.operations(), def.groups(), names);
                ctx.json(names);
            });

            config.routes.post("/api/operations/{name}", ctx -> {
                // JSON only, so that a browser must ask before it sends one cross-site (round-9 feedback)
                OperationError notJson = com.calpano.uniapi.adapter.CrossSiteGuard.jsonBody(ctx.header("Content-Type"),
                        ctx.bodyAsBytes().length > 0);
                if (notJson != null) {
                    answer(ctx, notJson, Map.of());
                    return;
                }
                String opName = ctx.pathParam("name");
                ApiDefinition def = executor.definition();
                Operation operation = findOperation(opName, def.operations(), def.groups());
                if (operation == null) {
                    List<String> names = new ArrayList<>();
                    collectOperationNames(def.operations(), def.groups(), names);
                    answerError(ctx, def, null, StandardErrors.UNKNOWN_OPERATION,
                            com.calpano.uniapi.validation.Suggestions.unknownOperation(opName, names));
                    return;
                }
                Map<String, Object> args;
                String bodyText;
                try {
                    // {"q":"caf\xe9"}: refused, where U+FFFD took the byte's place (round-29 feedback)
                    bodyText = com.calpano.uniapi.adapter.BodyText.of(ctx);
                    args = bodyArguments(bodyText);
                } catch (IllegalArgumentException e) {
                    answerError(ctx, def, operation, StandardErrors.BAD_ARGUMENT, e.getMessage());
                    return;
                }
                // {"plan": "team", "plan": "basic"}: refused, plan: is given more than once, where the parser kept
                // the last and the call granted basic (decided 2026-12-12, round-24 feedback)
                List<Violation> duplicates = JsonDuplicates.violations(JsonDuplicates.find(bodyText), List.of());
                if (!duplicates.isEmpty()) {
                    answerArgumentErrors(ctx, def, operation, new ArgumentErrors(duplicates));
                    return;
                }
                // a JSON body carries JSON types: no text forms; a query string is not read, and so rejected in STRICT;
                // violations in the order of the body's keys, then the query's, the missing last (round-7 feedback)
                Map<String, Object> body = args;
                respond(ctx, operation, args, key -> false, def,
                        violations -> queryViolations(ctx, def, operation, body, violations), new ArrayList<>(args.keySet()));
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
                    Set<String> fromText = new HashSet<>();
                    try {
                        args = arguments(ctx, op, def, fromText);
                    } catch (ArgumentParser.BadArgument e) {
                        answerArgumentErrors(ctx, def, op, new ArgumentErrors(List.of(e.violation())));
                        return;
                    } catch (BadArguments e) {
                        answerArgumentErrors(ctx, def, op, new ArgumentErrors(e.violations));
                        return;
                    } catch (JacksonException e) {
                        answerError(ctx, def, op, StandardErrors.BAD_ARGUMENT, notJson(e));
                        return;
                    } catch (IllegalArgumentException e) {
                        answerError(ctx, def, op, StandardErrors.BAD_ARGUMENT, String.valueOf(e.getMessage()));
                        return;
                    }
                    respond(ctx, op, args, fromText::contains, def, violations -> violations, null);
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

        app.start(com.calpano.uniapi.adapter.Hosts.bind(host, "The REST server", port), port);
        return this;
    }

    /**
     * Negotiates, validates, runs and answers: the same for the uni-api route and an operation's own.
     *
     * @param fromText whether the argument of a key came as text (path, query, header, cookie), so that
     *                 its text forms count
     */
    private void respond(Context ctx, Operation operation, Map<String, Object> args, Predicate<String> fromText,
                         ApiDefinition def, java.util.function.UnaryOperator<List<Violation>> route,
                         @Nullable List<String> keyOrder) {
        OperationResult result = operation.result();
        ResultFormat format = null;
        if (result != null) {
            // Negotiate before running: an unacceptable Accept must not cause side effects
            format = FormatNegotiator.negotiate(ctx.header("Accept"), result.formats()).orElse(null);
            if (format == null) {
                answerError(ctx, def, operation, StandardErrors.NOT_ACCEPTABLE,
                        "Cannot answer with any media type the Accept header allows",
                        Map.of("available", result.formats().stream().map(ResultFormat::mediaType).toList()));
                return;
            }
            if (result.formats().size() > 1) ctx.header("Vary", "Accept");
        }
        Validation mode = executor.validation();
        args = Arguments.prepare(def, operation, args, mode, fromText);
        List<Violation> violations = route.apply(new ArrayList<>(ArgumentValidator.check(def, operation, args, mode, fromText)));
        String onlyFormat = oneFormatKey(def, operation, args, violations);
        if (onlyFormat != null) {
            // "format": "json" for a result whose one format is json: what it is answered in anyway, as MCP takes it
            violations.removeIf(v -> isUnknownArgument(v, onlyFormat));
            args = new java.util.LinkedHashMap<>(args);
            args.remove(onlyFormat);
        } else {
            violations = formatNotes(def, operation, args, violations);
        }
        if (keyOrder != null) violations = ArgumentValidator.inArgumentOrder(violations, keyOrder);
        if (!violations.isEmpty()) {
            answerArgumentErrors(ctx, def, operation, new ArgumentErrors(violations));
            return;
        }
        ExecutionOutcome outcome;
        try {
            outcome = format != null
                    ? executor.execute(operation, args, format)
                    : executor.execute(operation, args);
        } catch (RuntimeException e) {
            // an executor that throws is a server error, answered in the error shape as any other
            answerError(ctx, def, operation, StandardErrors.INTERNAL_ERROR,
                    operation.name() + " failed: " + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            return;
        }
        if (outcome instanceof ExecutionOutcome.Success success) {
            if (format == null) {
                ctx.status(204);
                return;
            }
            ResultOutput output;
            try {
                output = ResultOutput.of(operation, format, success.value(), def, ResultRenderer.Audience.PROGRAM);
            } catch (RuntimeException e) {
                answerError(ctx, def, operation, StandardErrors.RESULT_FORMAT, String.valueOf(e.getMessage()));
                return;
            }
            ctx.status(200);
            ctx.contentType(output.isText() ? output.mediaType() + "; charset=utf-8" : output.mediaType());
            ctx.result(output.asBytes());
        } else if (outcome instanceof ExecutionOutcome.Failure failure) {
            // a defaulted argument a message names says so: cardLevels (default 5)
            OperationError error = Arguments.markDefaults(failure.error(), args);
            if (error instanceof ArgumentErrors errors) answerArgumentErrors(ctx, def, operation, errors);
            else answer(ctx, executor.resolveError(operation, error), Map.of());
        }
    }

    /**
     * The arguments in the body of {@code POST /api/operations/{name}}: a JSON object; nothing, or
     * {@code null}, for none.
     *
     * @throws IllegalArgumentException with the message for the caller, when the body is no JSON object
     */
    private Map<String, Object> bodyArguments(@Nullable String body) {
        if (body == null || body.isBlank()) return new LinkedHashMap<>();
        if (body.startsWith(BOM)) throw new IllegalArgumentException(BOM_MESSAGE);
        JsonNode node;
        try {
            node = jsonMapper.readTree(body);
        } catch (JacksonException e) {
            throw new IllegalArgumentException(notJson(e));
        }
        // {…}&{"limit":0}, {…} {…}, {…}garbage: the rest was ignored (decided 2026-12-12, round-25 feedback)
        String more = moreAfter(JsonText.trailing(body));
        if (more != null) throw new IllegalArgumentException(more);
        if (node == null || node.isNull() || node.isMissingNode()) return new LinkedHashMap<>();
        if (!node.isObject())
            throw new IllegalArgumentException("The body must be a JSON object of arguments, got "
                    + ArgumentValidator.describe(jsonMapper.convertValue(node, Object.class)));
        return jsonMapper.convertValue(node, new TypeReference<LinkedHashMap<String, Object>>() {});
    }

    /**
     * The validator's violations of a call to {@code POST /api/operations/{name}}, which reads its arguments only from
     * the JSON body, with one for each query parameter in {@link Validation#STRICT}, rule {@code unknown}, as an
     * unknown property of the body is; none in the other modes, which ignore them as before. An operation's own route
     * reads its query parameters and ignores others (a browser's or a proxy's). Decided 2026-12-11 (round-6
     * feedback); what each is told, decided 2026-12-11 (round-7 feedback):
     * <ul>
     *   <li>a parameter of the operation that the body also has: {@code limit: is a query parameter, which POST
     *       /api/operations/search does not read; send it in the JSON body};</li>
     *   <li>one the body lacks: {@code path: was sent as a query parameter; send it in the JSON body}, and no
     *       {@code path: is required} besides;</li>
     *   <li>{@code format} or {@code output_format}, where the operation has no such parameter: to choose the result
     *       format with the {@code Accept} header, naming the media types;</li>
     *   <li>any other: what an unknown property of the body is told, {@code x: is not a parameter of readTree; the
     *       parameters are path, depth}, the parameters listed once per error.</li>
     * </ul>
     */
    private List<Violation> queryViolations(Context ctx, ApiDefinition def, Operation operation, Map<String, ?> body,
                                            List<Violation> violations) {
        if (executor.validation() != Validation.STRICT || ctx.queryParamMap().isEmpty()) return violations;
        List<String> keys = def.paramsOf(operation).stream().map(ArgumentValidator::keyOf).toList();
        boolean listed = violations.stream().anyMatch(v -> v.rule().equals("unknown"));
        String route = "POST /api/operations/" + operation.name();
        List<Violation> out = new ArrayList<>(violations);
        for (String key : ctx.queryParamMap().keySet()) {
            String message;
            // a parameter of the operation in the wrong place is rule location, not unknown (round-8 feedback)
            String rule = "unknown";
            if (keys.contains(key) && !body.containsKey(key)) {
                message = "was sent as a query parameter; send it in the JSON body";
                rule = "location";
                // the one thing wrong with it is where it was sent
                out.removeIf(v -> v.parameter().equals(key) && v.path().equals(key) && v.rule().equals("required"));
            } else if (keys.contains(key)) {
                message = "is a query parameter, which " + route + " does not read; send it in the JSON body";
                rule = "location";
            } else if (key.equals("format") || key.equals("output_format")) {
                message = "is a query parameter, which " + route + " does not read; "
                        + formatAdvice(operation, ctx.queryParam(key));
            } else {
                message = ArgumentValidator.unknownMessage(operation.name(), key, keys, "parameters", !listed);
                listed = true;
            }
            out.add(new Violation(key, key, rule, message));
        }
        return out;
    }

    /**
     * The argument {@code format} (or {@code output_format} where the operation has a parameter format) where it is
     * not a parameter of the operation and names the one format of its result, by name or media type, in any case:
     * {@code {"format": "json"}}. It asks for what the answer is in anyway, and is dropped, as MCP drops it (round 7).
     * Null for anything else. Decided 2026-12-12 (round-32 feedback): REST refused it as {@code format: is not a
     * parameter}, without a word of the format, while MCP took it.
     */
    private static @Nullable String oneFormatKey(ApiDefinition def, Operation operation, Map<String, Object> args,
                                                 List<Violation> violations) {
        OperationResult result = operation.result();
        if (result == null) return null;
        String key = formatKey(def, operation);
        if (key == null || violations.stream().noneMatch(v -> isUnknownArgument(v, key))) return null;
        // "format": null is no format, as null is no value of an optional parameter (round-33 feedback)
        if (args.containsKey(key) && args.get(key) == null) return key;
        if (result.formats().stream().map(f -> Formats.normalize(f.mediaType())).distinct().count() != 1
                || !(args.get(key) instanceof String asked)) return null;
        // its media type with parameters too, "application/json; charset=utf-8" (round-33 feedback)
        return FormatNegotiator.names(result.formats().get(0), asked) ? key : null;
    }

    /** The validator's {@code key: is not a parameter of …}, not a query parameter's violation of the same key. */
    private static boolean isUnknownArgument(Violation v, String key) {
        return v.rule().equals("unknown") && v.parameter().equals(key) && v.path().equals(key)
                && v.message().startsWith("is not a parameter of ");
    }

    /** {@code format}, or {@code output_format} where the operation has a parameter format; null where both are. */
    private static @Nullable String formatKey(ApiDefinition def, Operation operation) {
        String key = def.paramsOf(operation).stream().anyMatch(p -> p.name().equals("format")) ? "output_format" : "format";
        return def.paramsOf(operation).stream().anyMatch(p -> p.name().equals(key)) ? null : key;
    }

    /**
     * An unknown {@code format} or {@code output_format} argument, where the operation has none, with what is to be
     * said of the formats ({@link #formatAdvice}) as a note: {@code format: is not a parameter of tree (the result has
     * one format, json (application/json): "csv" is not available …)}, as MCP notes it. Decided 2026-12-12 (round-32
     * feedback).
     */
    private static List<Violation> formatNotes(ApiDefinition def, Operation operation, Map<String, Object> args,
                                               List<Violation> violations) {
        String key = formatKey(def, operation);
        if (key == null) return violations;
        List<Violation> out = new ArrayList<>(violations.size());
        for (Violation v : violations) {
            if (isUnknownArgument(v, key)) {
                Object asked = args.get(key);
                String note = formatAdvice(operation, asked);
                v = new Violation(v.parameter(), v.path(), v.rule(), ArgumentValidator.withNote(v.message(),
                        operation.name(), note), v.parameters());
            }
            out.add(v);
        }
        return out;
    }

    /**
     * What a {@code format} or {@code output_format} query parameter is told about the formats there are: the
     * {@code Accept} header and its media types; where the result has one format, that one, and that the one asked for
     * is not available ({@code "json" is not available: the result has one format, text (text/plain)}). Decided
     * 2026-12-11 (round-8 feedback).
     */
    static String formatAdvice(Operation operation, @Nullable Object asked) {
        return FormatNegotiator.advice(operation, asked);
    }

    /** That a body is not JSON, and where, without the parser's internals. */
    /**
     * {@code The body has more after its JSON value (line 1, column 9)}, for a body that goes on after its value; null
     * where nothing follows it. Decided 2026-12-12 (round-25 feedback).
     */
    private static @Nullable String moreAfter(JsonText.@Nullable Position at) {
        return at == null ? null : "The body has more after its JSON value " + at.where();
    }

    /** The byte-order mark as a decoded body starts with it. */
    private static final String BOM = "\uFEFF";

    /**
     * A JSON body that starts with a UTF-8 byte-order mark: refused with what it is, where it was {@code The body is not
     * valid JSON (line 1, column 2)} on {@code POST /api/operations/{name}}, and read on an operation's own route
     * without the checks for more after the value or a key given twice. Decided 2026-12-12 (round-27 feedback).
     */
    static final String BOM_MESSAGE = "The body starts with a byte-order mark; send UTF-8 without one";

    private static String notJson(JacksonException e) {
        var at = e.getLocation();
        return "The body is not valid JSON" + (at != null && at.getLineNr() > 0
                ? " (line " + at.getLineNr() + ", column " + at.getColumnNr() + ")" : "");
    }

    /** Answers one of uni-api's own errors, as the API declares it. */
    private void answerError(Context ctx, ApiDefinition def, @Nullable Operation op,
                                    OperationError standard, String message) {
        answerError(ctx, def, op, standard, message, Map.of());
    }

    private void answerError(Context ctx, ApiDefinition def, @Nullable Operation op,
                                    OperationError standard, String message, Map<String, Object> extra) {
        answer(ctx, executor.resolveError(op, ModelBuilder.error(standard.code(), message).build()), extra);
    }

    /** {@code BAD_ARGUMENT}, as the API declares it, with a {@code details} list of the violations. */
    private void answerArgumentErrors(Context ctx, ApiDefinition def, Operation op, ArgumentErrors errors) {
        List<Map<String, Object>> details = new ArrayList<>();
        for (Violation v : errors.violations()) {
            details.add(detail(v));
        }
        answer(ctx, executor.resolveError(op, errors), Map.of("details", details));
    }

    /**
     * One entry of {@code details}: {@code parameter}, {@code path}, {@code rule} and {@code message}, the message
     * with plain names. About several parameters: {@code parameters} lists all, {@code parameter} is the first of
     * them, for a client that reads one, and {@code path} is left out, since no one place is wrong. Where the
     * message names parameters with placeholders, {@code messageTemplate} keeps it with them, so that a client
     * ({@code RemoteRestExecutor}) names them its own way again.
     */
    public static Map<String, Object> detail(Violation v) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("parameter", v.parameter());
        if (v.parameters().size() <= 1) d.put("path", v.path());
        d.put("rule", v.rule());
        d.put("message", v.plainMessage());
        if (v.parameters().size() > 1) d.put("parameters", v.parameters());
        if (v.hasPlaceholders()) d.put("messageTemplate", v.message());
        return d;
    }

    /**
     * What a request no route takes is told where the path is uni-api's: under {@code /api/operations}, or near an
     * operation's own path (the same first segment, or a similar path): {@code No operation at GET /dirz; did you
     * mean GET /dirs?}. Null for any other path, which is the host's ({@link #noRoute}).
     */
    static @Nullable String unknownOperationAt(ApiDefinition def, String method, String path) {
        List<Operation> ops = new ArrayList<>();
        collectOperations(def.operations(), def.groups(), ops);
        List<String> routes = new ArrayList<>();
        Map<String, String> routeOf = new LinkedHashMap<>();
        boolean near = path.equals("/api/operations") || path.startsWith("/api/operations/");
        String first = firstSegment(path);
        for (Operation op : ops) {
            if (op.path() == null) continue;
            String opFirst = firstSegment(op.path());
            if (!first.isEmpty() && first.equals(opFirst) && !opFirst.contains("{")) near = true;
            routeOf.putIfAbsent(op.path(), HttpPaths.methodOf(op) + " " + op.path());
            routes.add(op.path());
        }
        List<String> similar = com.calpano.uniapi.validation.Suggestions.similar(path,
                routes.stream().distinct().toList());
        // /api/operation/issues, /api/operatons/issues: uni-api's route, misspelt
        String[] segments = path.startsWith("/") ? path.substring(1).split("/", -1) : new String[0];
        if (similar.isEmpty() && segments.length == 3 && !segments[2].isEmpty()
                && !(segments[0] + "/" + segments[1]).equals("api/operations")
                && !com.calpano.uniapi.validation.Suggestions.similar(segments[0] + "/" + segments[1],
                        List.of("api/operations")).isEmpty()) {
            List<String> names = new ArrayList<>();
            collectOperationNames(def.operations(), def.groups(), names);
            List<String> meant = names.contains(segments[2]) ? List.of(segments[2])
                    : com.calpano.uniapi.validation.Suggestions.similar(segments[2], names);
            return "No operation at " + method + " " + path + (meant.isEmpty()
                    ? "; operations are at POST /api/operations/{name}"
                    : "; did you mean " + String.join(", ", meant.stream().map(n -> "POST /api/operations/" + n).toList()) + "?");
        }
        // GET /listDir: an operation's name as a path
        if (similar.isEmpty() && segments.length == 1 && !segments[0].isEmpty()) {
            List<String> names = new ArrayList<>();
            collectOperationNames(def.operations(), def.groups(), names);
            List<String> meant = names.contains(segments[0]) ? List.of(segments[0])
                    : com.calpano.uniapi.validation.Suggestions.similar(segments[0], names);
            if (!meant.isEmpty())
                return "No operation at " + method + " " + path + "; did you mean " + String.join(", ", meant.stream()
                        .map(n -> routeOf(def, n)).toList()) + "?";
        }
        if (!near && similar.isEmpty()) return null;
        return "No operation at " + method + " " + path + (similar.isEmpty() ? ""
                : "; did you mean " + String.join(", ", similar.stream().map(routeOf::get).toList()) + "?");
    }

    /** Where an operation is called: {@code POST /api/operations/listDir}, or its own route where it has one. */
    private static String routeOf(ApiDefinition def, String name) {
        Operation op = findOperation(name, def.operations(), def.groups());
        return op != null && op.path() != null ? HttpPaths.methodOf(op) + " " + op.path() : "POST /api/operations/" + name;
    }

    /**
     * The request's path with its percent escapes decoded ({@code /api/operations/list Dir} for
     * {@code /api/operations/list%20Dir}), as Javalin decodes path parameters, so that a name is matched and quoted
     * as it was meant; the path as it came where it does not decode.
     */
    static String decodedPath(Context ctx) {
        return decodedPath(ctx.path());
    }

    /**
     * {@link #decodedPath(Context)} of a raw path. An encoded slash, {@code %2F}, stays encoded: decoded, it would
     * read as a separator, and {@code /files/a%2Fb} be quoted as the path {@code /files/a/b}, which it is not
     * (round-7 feedback).
     */
    static String decodedPath(String path) {
        if (!path.contains("%")) return path;
        try {
            List<String> parts = new ArrayList<>();
            for (String part : path.split("(?i)%2F", -1))
                parts.add(java.net.URLDecoder.decode(part.replace("+", "%2B"), StandardCharsets.UTF_8));
            return String.join("%2F", parts);
        } catch (IllegalArgumentException malformed) {
            return path;
        }
    }

    private static String firstSegment(String path) {
        String p = path.startsWith("/") ? path.substring(1) : path;
        int slash = p.indexOf('/');
        return slash < 0 ? p : p.substring(0, slash);
    }

    /** The path of the WebSocket handler that takes the upgrades no other handler takes, to refuse them. */
    private static final String NO_WEBSOCKET = "*";

    /**
     * A refused WebSocket upgrade, with the JSON body of the error: Javalin sends only the status of a handler before an
     * upgrade, so the body is written to the response itself (round 16), and no other handler runs.
     */
    private void refuseUpgrade(Context ctx, OperationError refused) throws java.io.IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", refused.code());
        body.put("message", refused.message());
        byte[] bytes = jsonMapper.writeValueAsBytes(body);
        ctx.status(refused.resolvedHttpStatus());
        ctx.res().setContentType("application/json");
        ctx.res().setContentLength(bytes.length);
        ctx.res().getOutputStream().write(bytes);
        ctx.res().flushBuffer();
        ctx.skipRemainingHandlers();
    }

    /**
     * A request no route takes, outside uni-api's paths: the host's {@link #notFound(Handler)}, else
     * {@code 404 NO_ROUTE} {@code No route at GET /x}, as JSON where the client accepts JSON, as HTML where it
     * accepts HTML (a browser), else as plain text.
     */
    private void noRoute(Context ctx) {
        ctx.status(404);
        if (notFound != null) {
            try {
                notFound.handle(ctx);
            } catch (Exception e) {
                throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
            }
            return;
        }
        answerByAccept(ctx, ModelBuilder.error(StandardErrors.NO_ROUTE.code(), "No route at " + ctx.method() + " "
                + decodedPath(ctx)).httpStatus(StandardErrors.NO_ROUTE.resolvedHttpStatus()).build());
    }

    /**
     * An error about a route on uni-api's paths (no such operation, a wrong method): the {@code {code, message}}
     * JSON body, which API clients read whatever they accept (also with no {@code Accept}, or {@code *}{@code /*});
     * a small HTML page only for a browser, whose {@code Accept} names {@code text/html} and no JSON. Decided
     * 2026-12-11 (round-6 feedback).
     */
    private static void answerOnUniApiPath(Context ctx, OperationError error) {
        String accept = ctx.header("Accept") == null ? "" : ctx.header("Accept").toLowerCase(java.util.Locale.ROOT);
        if (accept.contains("text/html") && !accept.contains("json")) answerByAccept(ctx, error);
        else answer(ctx, error, Map.of());
    }

    /**
     * An error about a route of the host's, not uni-api's: the {@code {code, message}} JSON body where the client's
     * {@code Accept} names JSON, a small HTML page where it names {@code text/html} (a browser), else plain text.
     */
    private static void answerByAccept(Context ctx, OperationError error) {
        String accept = ctx.header("Accept") == null ? "" : ctx.header("Accept").toLowerCase(java.util.Locale.ROOT);
        int status = error.resolvedHttpStatus();
        if (accept.contains("json")) {
            answer(ctx, error, Map.of());
            return;
        }
        ctx.status(status);
        String message = error.message();
        if (accept.contains("text/html")) {
            String title = status + " " + (status == 404 ? "Not Found" : status == 405 ? "Method Not Allowed" : "Error");
            ctx.contentType("text/html; charset=utf-8");
            ctx.result("<!DOCTYPE html><html><head><title>" + title + "</title></head><body><h1>" + title + "</h1><p>"
                    + message.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;") + "</p></body></html>");
        } else {
            ctx.contentType("text/plain; charset=utf-8");
            ctx.result(message);
        }
    }

    /** The name in {@code /api/operations/{name}}; null for any other path. */
    private static @Nullable String operationNameIn(String path) {
        String prefix = "/api/operations/";
        if (!path.startsWith(prefix)) return null;
        String name = path.substring(prefix.length());
        return name.isEmpty() || name.contains("/") ? null : name;
    }

    /**
     * Whether a path is uni-api's: its spec ({@code /openapi.json}, {@code /openapi.yaml}), {@code /api/operations}
     * and below, or an operation's own path.
     */
    static boolean isUniApiPath(ApiDefinition def, String path) {
        if (path.equals("/openapi.json") || path.equals("/openapi.yaml") || path.equals("/api/operations")
                || path.startsWith("/api/operations/")) return true;
        List<Operation> ops = new ArrayList<>();
        collectOperations(def.operations(), def.groups(), ops);
        for (Operation op : ops) {
            if (op.path() == null) continue;
            StringBuilder regex = new StringBuilder();
            for (String part : op.path().split("\\{[^}/]+}", -1)) {
                if (!regex.isEmpty()) regex.append("[^/]+");
                regex.append(java.util.regex.Pattern.quote(part));
            }
            if (path.matches(regex.toString())) return true;
        }
        return false;
    }

    /**
     * The code of the answer to a known route called with another method: 405, with {@code Allow}; the code of
     * {@link StandardErrors#METHOD_NOT_ALLOWED}, reserved with {@link StandardErrors#ROUTES}.
     */
    public static final String METHOD_NOT_ALLOWED = StandardErrors.METHOD_NOT_ALLOWED.code();

    /** The methods Javalin found for the path, from the details of its 405. */
    private static List<String> allowedMethods(Map<String, String> details) {
        String methods = details.getOrDefault("availableMethods", details.get("Available methods"));
        if (methods == null || methods.isBlank()) return List.of();
        List<String> out = new ArrayList<>();
        for (String m : methods.split(",")) if (!m.isBlank()) out.add(m.strip().toUpperCase(java.util.Locale.ROOT));
        return out;
    }

    /** {@code {"code", "message"}} and any extra fields, with the error's HTTP status. */
    private static void answer(Context ctx, OperationError error, Map<String, Object> extra) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("code", error.code());
        body.put("message", error.message());
        body.putAll(extra);
        ctx.status(error.resolvedHttpStatus());
        ctx.json(body);
    }

    /**
     * The arguments of a call on an operation's own route: each from where its binding says.
     *
     * @param fromText gets the keys of the arguments that came as text: all but a JSON body
     */
    private Map<String, Object> arguments(Context ctx, Operation op, ApiDefinition def, Set<String> fromText)
            throws Exception {
        Map<String, Object> args = new HashMap<>();
        for (Parameter p : def.paramsOf(op)) {
            ParameterType type = typeOf(p);
            ParameterBinding binding = HttpPaths.bindingOf(p);
            if (binding != ParameterBinding.BODY) fromText.add(p.name());
            switch (binding) {
                case PATH -> args.put(p.name(), ArgumentParser.parse(p.name(), ctx.pathParam(p.name()), type, def));
                case QUERY -> {
                    List<String> values = ctx.queryParams(p.name());
                    if (values.isEmpty()) continue;
                    boolean many = p instanceof ListParam || def.resolve(type) instanceof ArrayType;
                    if (many) {
                        List<Object> list = new ArrayList<>();
                        for (String v : split(p, values)) list.add(ArgumentParser.parse(p.name(), v, type, def));
                        args.put(p.name(), list);
                    } else {
                        args.put(p.name(), ArgumentParser.parse(p.name(), values.get(0), type, def));
                    }
                }
                case HEADER -> {
                    String v = ctx.header(p.name());
                    if (v != null) args.put(p.name(), textValue(p, v, type, def));
                }
                case COOKIE_ENV_VAR -> {
                    String v = ctx.cookie(p.name());
                    if (v != null) args.put(p.name(), textValue(p, v, type, def));
                }
                case BODY -> {
                    byte[] body = ctx.bodyAsBytes();
                    if (body.length == 0) continue;
                    ParameterType resolved = def.resolve(type);
                    String contentType = ctx.contentType() != null ? Formats.normalize(ctx.contentType()) : "application/json";
                    if (resolved instanceof BinaryType) args.put(p.name(), body);
                    else if (Formats.renderingOf(contentType) == Formats.Rendering.JSON) {
                        // the parser skips it, the checks for what follows and for keys given twice did not
                        // (round-27 feedback)
                        if (body.length >= 3 && (body[0] & 0xFF) == 0xEF && (body[1] & 0xFF) == 0xBB
                                && (body[2] & 0xFF) == 0xBF) throw new IllegalArgumentException(BOM_MESSAGE);
                        // decoded strictly, in the charset the request names: invalid UTF-8 is refused as such, and
                        // a body in ISO-8859-1 that says so is read in it (round-29 feedback)
                        String text = com.calpano.uniapi.adapter.BodyText.of(ctx);
                        if (text.startsWith(BOM)) throw new IllegalArgumentException(BOM_MESSAGE);
                        Object value = jsonMapper.readValue(text, Object.class);
                        // a body that goes on after its value (round-25 feedback)
                        String more = moreAfter(JsonText.trailing(text));
                        if (more != null) throw new IllegalArgumentException(more);
                        // a key given twice in the body: refused, with where (round-24 feedback)
                        List<Violation> duplicates = new ArrayList<>();
                        for (List<Object> d : JsonDuplicates.find(text))
                            duplicates.add(new Violation(p.name(), JsonDuplicates.path(p.name(), d), "duplicate",
                                    "is given more than once"));
                        if (!duplicates.isEmpty()) throw new BadArguments(duplicates);
                        args.put(p.name(), value);
                    }
                    else {
                        args.put(p.name(), com.calpano.uniapi.adapter.BodyText.of(ctx));
                        fromText.add(p.name());   // a text body is text
                    }
                }
            }
        }
        return args;
    }

    /** Violations found while reading the arguments, before validation: a key given twice, a value with no item. */
    private static final class BadArguments extends RuntimeException {
        final List<Violation> violations;

        BadArguments(List<Violation> violations) {
            super(ArgumentErrors.message(violations, Violation::path), null, false, false);
            this.violations = List.copyOf(violations);
        }
    }

    /** A header or cookie value: a list for a {@link ListParam} that splits, else the one value. */
    private static Object textValue(Parameter p, String v, ParameterType type, ApiDefinition def) {
        if (!(p instanceof ListParam lp) || lp.split() == null) return ArgumentParser.parse(p.name(), v, type, def);
        List<Object> list = new ArrayList<>();
        for (String item : split(p, List.of(v))) list.add(ArgumentParser.parse(p.name(), item, type, def));
        return list;
    }

    /**
     * The values, each split at the separator of a {@link ListParam} that has one ({@link ListParam#split()}): its
     * items trimmed, empty ones at the end dropped, as the CLI reads them; a value with no item ({@code ?prio=,}) is
     * refused, {@code prio: has no item, got ","} ({@link SplitItems}, decided 2026-12-12, round-24 feedback).
     */
    private static List<String> split(Parameter p, List<String> values) {
        if (!(p instanceof ListParam lp) || lp.split() == null || lp.split().isEmpty()) return values;
        List<String> out = new ArrayList<>();
        for (String v : values) {
            if (SplitItems.hasNoItem(v, lp.split()))
                throw new BadArguments(List.of(new Violation(p.name(), p.name(), "type",
                        SplitItems.noItemMessage(v, false))));
            out.addAll(SplitItems.of(v, lp.split()));
        }
        return out;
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

    private static void collectOperationNames(List<Operation> ops, List<OperationGroup> groups, List<String> names) {
        for (Operation op : ops) names.add(op.name());
        for (OperationGroup group : groups) {
            collectOperationNames(group.operations(), group.nested(), names);
        }
    }

    private static Operation findOperation(String name, List<Operation> ops, List<OperationGroup> groups) {
        for (Operation op : ops) {
            if (op.name().equals(name)) return op;
        }
        for (OperationGroup group : groups) {
            Operation found = findOperation(name, group.operations(), group.nested());
            if (found != null) return found;
        }
        return null;
    }

    /**
     * Jetty's answer to a request it refuses before any route, such as a {@code Host} header that is no host and
     * port ({@code "Bad HostPort"}): {@code {"code": "BAD_REQUEST", "message": "…"}} as JSON, as uni-api answers
     * every other error, instead of Jetty's HTML page. A status other than 400 keeps its number in the code,
     * {@code HTTP_431}. The MCP servers that start their own Javalin use {@link #jsonRpc()}, the same in a JSON-RPC
     * envelope; an application with a Javalin of its own can: {@code config.jetty.modifyServer(s ->
     * s.setErrorHandler(new UniApiRestServer.JsonErrorHandler()))}, or give the body itself, {@code new
     * JsonErrorHandler((status, message) -> …)}. Decided 2026-12-11 (round-13 feedback; round 14: no longer final,
     * the body a function, Jetty's {@code : Bad HostPort} left out of the message; round 15: the media type is the
     * handler's, {@code application/problem+json} for {@link #problemDetails()}, and the body may depend on the
     * request's path, {@link Body}).
     */
    public static class JsonErrorHandler extends org.eclipse.jetty.server.handler.ErrorHandler {
        private static final ObjectMapper JSON = new ObjectMapper();

        /**
         * The body of a refusal from the request's path (null where Jetty has none), the HTTP status and the message
         * in words ({@link #describe}): a map, a list or a Jackson node, written as JSON. Decided 2026-12-11
         * (round-15 feedback): a server that mounts MCP at {@code /mcp} answers there in JSON-RPC, elsewhere not.
         */
        @FunctionalInterface
        public interface Body {
            Object apply(@Nullable String path, int status, String message);
        }

        private final String contentType;
        private final Body body;

        /** {@code {"code": "BAD_REQUEST", "message": "…"}}. */
        public JsonErrorHandler() {
            this((status, message) -> plain(status, message));
        }

        /**
         * The body as {@code body} makes it from the HTTP status and the message in words ({@link #describe}),
         * written as JSON: a map, a list or a Jackson node. Decided 2026-12-11 (round-14 feedback): MCP answers in a
         * JSON-RPC envelope ({@link #jsonRpc()}), and an application may have its own.
         */
        public JsonErrorHandler(java.util.function.BiFunction<Integer, String, Object> body) {
            this("application/json", (path, status, message) -> body.apply(status, message));
        }

        /**
         * The body from the request's path besides ({@link Body}), sent as {@code contentType}, such as {@code
         * application/problem+json} for an RFC 9457 body. Decided 2026-12-11 (round-15 feedback): the media type was
         * {@code application/json} whatever the body.
         */
        public JsonErrorHandler(String contentType, Body body) {
            this.contentType = java.util.Objects.requireNonNull(contentType, "contentType");
            this.body = java.util.Objects.requireNonNull(body, "body");
        }

        /** {@code {"code": "BAD_REQUEST", "message": "…"}}, the body of {@link #JsonErrorHandler()}. */
        public static Map<String, Object> plain(int status, String message) {
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("code", codeOf(status));
            m.put("message", message);
            return m;
        }

        /**
         * The handler of the MCP servers: a JSON-RPC error, as they answer a refused origin or media type, {@code
         * {"jsonrpc": "2.0", "id": null, "error": {"code": -32600, "message": "…", "data": {"code": "BAD_REQUEST"}}}}.
         * Decided 2026-12-11 (round-14 feedback; was the REST body).
         */
        public static JsonErrorHandler jsonRpc() {
            return new JsonErrorHandler((status, message) -> jsonRpcBody(status, message));
        }

        /** The body of {@link #jsonRpc()}. */
        public static Map<String, Object> jsonRpcBody(int status, String message) {
            Map<String, Object> error = new java.util.LinkedHashMap<>();
            error.put("code", status == 400 ? -32600 : -32000);
            error.put("message", message);
            error.put("data", Map.of("code", codeOf(status)));
            Map<String, Object> m = new java.util.LinkedHashMap<>();
            m.put("jsonrpc", "2.0");
            m.put("id", null);
            m.put("error", error);
            return m;
        }

        /**
         * RFC 9457 problem details, sent as {@code application/problem+json}: {@code {"type": "about:blank", "title":
         * "Bad Request", "status": 400, "detail": "…", "code": "BAD_REQUEST"}}. Decided 2026-12-11 (round-15
         * feedback).
         */
        public static JsonErrorHandler problemDetails() {
            return new JsonErrorHandler("application/problem+json", (path, status, message) -> {
                Map<String, Object> m = new java.util.LinkedHashMap<>();
                m.put("type", "about:blank");
                m.put("title", titleOf(status));
                m.put("status", status);
                m.put("detail", message);
                m.put("code", codeOf(status));
                if (path != null) m.put("instance", path);
                return m;
            });
        }

        /** The media type the body is sent as. */
        public String contentType() {
            return contentType;
        }

        private static String titleOf(int status) {
            org.eclipse.jetty.http.HttpStatus.Code c = org.eclipse.jetty.http.HttpStatus.getCode(status);
            return c == null ? "HTTP " + status : c.getMessage();
        }

        /** {@code BAD_REQUEST} for 400, else {@code HTTP_<status>}. */
        public static String codeOf(int status) {
            return status == 400 ? "BAD_REQUEST" : "HTTP_" + status;
        }

        @Override
        protected void generateResponse(org.eclipse.jetty.server.Request request,
                                        org.eclipse.jetty.server.Response response, int code, String message,
                                        Throwable cause, org.eclipse.jetty.util.Callback callback)
                throws java.io.IOException {
            String path = null;
            try {
                if (request.getHttpURI() != null) path = request.getHttpURI().getPath();
            } catch (RuntimeException noPath) {
                // a request Jetty could not read has none
            }
            byte[] bytes = JSON.writeValueAsBytes(body.apply(path, code, describe(code, message)));
            response.getHeaders().put(org.eclipse.jetty.http.HttpHeader.CONTENT_TYPE, contentType);
            response.getHeaders().put(org.eclipse.jetty.http.HttpHeader.CONTENT_LENGTH, String.valueOf(bytes.length));
            response.write(true, java.nio.ByteBuffer.wrap(bytes), callback);
        }

        /**
         * Jetty's reason in words: {@code Bad HostPort} says which header, and is left out, being Jetty's name for it
         * (round-14 feedback).
         */
        public static String describe(int code, @Nullable String message) {
            if (message == null || message.isBlank())
                return code == 400 ? "Bad request" : "The request was refused (" + code + ")";
            if (message.contains("HostPort")) return "The Host header is no host name or address with a port";
            return message;
        }
    }
}
