package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.model.HttpPaths;
import com.calpano.uniapi.model.ErrorLookup;
import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BinaryType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.core.ErrorCategory;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.core.ResultFormat;
import org.jspecify.annotations.Nullable;
import com.calpano.uniapi.io.OpenApiImporter;
import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.validation.ArgumentErrors;
import com.calpano.uniapi.validation.TextArguments;
import com.calpano.uniapi.validation.Violation;
import com.calpano.uniapi.validation.TextForms;
import com.calpano.uniapi.validation.Validation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Collection;

/**
 * An {@link IExecutor} that forwards each call as an HTTP request to a remote server, as the
 * {@link ApiDefinition} describes it.
 *
 * <h2>Mapping rules</h2>
 * <ul>
 *   <li>Method and path: {@link HttpPaths#methodOf} and {@link Operation#path()}, relative to the base URL</li>
 *   <li>An operation without a path: {@code POST /api/operations/{name}} with every argument in a JSON
 *       object, as {@code UniApiRestServer} serves it</li>
 *   <li>Each argument where its binding says ({@link HttpPaths#bindingOf}): substituted into the path,
 *       a query parameter (a list repeats it), a header, a cookie, or the request body</li>
 *   <li>The body argument is the whole body: JSON, or the bytes of a binary parameter. A string for an
 *       object or array type is taken as JSON text, as the CLI and MCP pass it</li>
 *   <li>HTTP 2xx → {@link ExecutionOutcome.Success} with the parsed value, or the body as
 *       {@link Rendered} for a format the server produces</li>
 *   <li>HTTP 4xx/5xx → {@link ExecutionOutcome.Failure}. A body {@code {"code", "message"}}, as
 *       uni-api's server writes it, gives code and message; problem details ({@code title},
 *       {@code detail}) give the message; else the code is {@code HTTP_nnn} and the message the body.
 *       The declared error of that code where the operation sees it ({@link ApiDefinition#errorsOf}),
 *       else of that HTTP status ({@link ErrorLookup#byStatus}), gives exit code and category, so a
 *       remote error exits as a local one would</li>
 *   <li>No answer at all → {@link StandardErrors#UNREACHABLE}, naming the base URL; an answer that
 *       cannot be read → {@link StandardErrors#BAD_RESPONSE}; arguments a request cannot be built from →
 *       {@link StandardErrors#BAD_ARGUMENT}</li>
 *   <li>Arguments in JSON (the body, and every argument of {@code POST /api/operations/{name}}) are sent
 *       as they are. Only arguments that came as text, from the CLI ({@link TextArguments}), are sent as the
 *       JSON values their text forms stand for ({@link TextForms}): {@code "5"} from the CLI goes as
 *       {@code 5}, while {@code "5"} from MCP or Java goes as {@code "5"}, for the server to judge</li>
 * </ul>
 *
 * <p>{@link #validation()} is the server's mode: {@link ApiDefinition#validation()} (from the live spec's
 * {@code x-uniapi-validation}) when the definition says, else {@link Validation#STRICT} for a definition
 * and {@link Validation#LENIENT} for a spec given as text. The adapters in front of it check by it, so that
 * a call is rejected here with the message the server would give, and the MCP {@code inputSchema} says what
 * the server's says. See {@code doc/features/argument-validation.adoc}.
 *
 * <p>A subclass or wrapper that raises errors of its own, such as {@code NOT_RUNNING} for a server that is
 * down, declares them with {@link #clientErrors()}, and the standard ones it no longer raises with
 * {@link #replacedErrors()}: the CLI lists and resolves them, the server's API and OpenAPI never see them.
 * This class resolves its own failures through {@link #resolveError}, so a subclass's client errors apply
 * to them too. A server's {@code BAD_ARGUMENT} with {@code details} comes back as an
 * {@link ArgumentErrors}, so that an adapter in front names the arguments in its own way.
 */
public class RemoteRestExecutor implements IExecutor {

    /** The code of a failure without an answer: {@link StandardErrors#UNREACHABLE}. */
    public static final String UNREACHABLE = StandardErrors.UNREACHABLE.code();
    /** The code of a failure where the answer could not be read: {@link StandardErrors#BAD_RESPONSE}. */
    public static final String BAD_RESPONSE = StandardErrors.BAD_RESPONSE.code();

    private final ApiDefinition definition;
    private final String baseUrl;
    private final HttpClient httpClient;
    private final ObjectMapper jsonMapper = new ObjectMapper();
    private final Validation validation;
    /** Whether the definition was imported from an OpenAPI spec given as text, which any server may serve. */
    private final boolean fromSpec;

    // ── constructors ──────────────────────────────────────────────────────────

    /** Imports {@code openApiSpec} (YAML or JSON); base URL from its first server. */
    public RemoteRestExecutor(String openApiSpec) {
        this(openApiSpec, null, HttpClient.newHttpClient());
    }

    /** Like {@link #RemoteRestExecutor(String)} but override the base URL from the spec. */
    public RemoteRestExecutor(String openApiSpec, @Nullable String baseUrlOverride) {
        this(openApiSpec, baseUrlOverride, HttpClient.newHttpClient());
    }

    /**
     * Full constructor; useful for testing (inject a custom {@link HttpClient}). Checks arguments as the
     * spec's {@code x-uniapi-validation} says, else {@link Validation#LENIENT}: a spec that does not say is
     * likely not from uni-api, and its import may say less than the spec.
     */
    public RemoteRestExecutor(String openApiSpec, @Nullable String baseUrlOverride, HttpClient httpClient) {
        this(importSpec(openApiSpec), baseUrlOverride, httpClient, null, Validation.LENIENT, true);
    }

    /** Calls the API that {@code definition} describes at {@code baseUrl}, else at its first server. */
    public RemoteRestExecutor(ApiDefinition definition, @Nullable String baseUrl) {
        this(definition, baseUrl, HttpClient.newHttpClient());
    }

    /**
     * Checks arguments as {@link ApiDefinition#validation()} says, else {@link Validation#STRICT}: a definition
     * in code is usually the one the server serves, and a uni-api server checks strictly by default.
     */
    public RemoteRestExecutor(ApiDefinition definition, @Nullable String baseUrl, HttpClient httpClient) {
        this(definition, baseUrl, httpClient, null, Validation.STRICT, false);
    }

    /**
     * Like {@link #RemoteRestExecutor(ApiDefinition, String, HttpClient)}, with the {@link #validation()}
     * that adapters in front of it use: that of the server, so that a call is rejected here as it would be
     * there; {@link Validation#OFF} leaves every check to the server. Null: as the definition says, else
     * {@link Validation#STRICT}.
     */
    public RemoteRestExecutor(ApiDefinition definition, @Nullable String baseUrl, HttpClient httpClient,
                              @Nullable Validation validation) {
        this(definition, baseUrl, httpClient, validation, Validation.STRICT, false);
    }

    private RemoteRestExecutor(ApiDefinition definition, @Nullable String baseUrl, HttpClient httpClient,
                               @Nullable Validation validation, Validation unsaid, boolean fromSpec) {
        this.definition = definition;
        this.fromSpec = fromSpec;
        this.validation = validation != null ? validation
                : definition.validation() != null ? definition.validation() : unsaid;
        this.httpClient = httpClient;
        String url = baseUrl != null && !baseUrl.isBlank() ? baseUrl
                : definition.servers().isEmpty() ? "" : definition.servers().get(0).url();
        this.baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
    }

    private static ApiDefinition importSpec(String openApiSpec) {
        try {
            return OpenApiImporter.fromString(openApiSpec);
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse OpenAPI spec: " + e.getMessage(), e);
        }
    }

    // ── IExecutor ─────────────────────────────────────────────────────────────

    @Override
    public ApiDefinition definition() { return definition; }

    /**
     * How the adapters in front of this executor check arguments: as the server does, so that a call is
     * rejected on this side with the same message, and the MCP {@code inputSchema} says the same; see the
     * constructors for the default.
     */
    @Override
    public Validation validation() { return validation; }

    /** Calls {@code op} for its default format: the same as {@link #execute(Operation, Map, ResultFormat)} with it. */
    @Override
    public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
        return send(op, args, op.result() != null ? op.result().defaultFormat() : null);
    }

    /**
     * For a format uni-api renders, asks the server for JSON and returns the parsed value, so that
     * the adapter can render it as CSV, a table, …. For one the server produces, asks for that media
     * type and returns the body as it came, as {@link Rendered}.
     */
    @Override
    public ExecutionOutcome execute(Operation op, Map<String, Object> args, ResultFormat format) {
        return send(op, args, format);
    }

    private ExecutionOutcome send(Operation op, Map<String, Object> given, @Nullable ResultFormat format) {
        Map<String, Object> args = withoutDefaults(op, given);
        // localhost:18283: no URL to call, which is no fault of the arguments (round-28 feedback)
        String badBase = badBaseUrl();
        if (badBase != null) return local(op, StandardErrors.UNREACHABLE, badBase);
        // half of a surrogate pair went as "?", and bcard wrote it into a file (decided 2026-12-12, round-30 feedback)
        // and in JSON text from the CLI, whose escape \ud83d is whole text until it is read: checked as it is sent
        // (decided 2026-12-12, round-31 feedback)
        Map<String, ?> sent = TextArguments.isText(args) ? TextForms.toJson(definition, op, args) : Map.of();
        for (Map.Entry<String, Object> e : args.entrySet()) {
            List<com.calpano.uniapi.validation.WholeCharacters.Half> halves =
                    com.calpano.uniapi.validation.WholeCharacters.find(e.getValue(), e.getKey(), 1);
            if (halves.isEmpty() && sent.containsKey(e.getKey()))
                halves = com.calpano.uniapi.validation.WholeCharacters.find(sent.get(e.getKey()), e.getKey(), 1);
            if (!halves.isEmpty()) return local(op, StandardErrors.BAD_ARGUMENT,
                    halves.getFirst().path() + ": " + halves.getFirst().message());
        }
        HttpRequest request;
        try {
            HttpRequest.Builder req = op.path() != null ? pathRequest(op, args) : rpcRequest(op, args);
            request = req.header("Accept", accept(op, format)).build();
        } catch (Exception e) {
            return local(op, StandardErrors.BAD_ARGUMENT, "Cannot build the request for " + op.name() + ": " + reason(e));
        }
        HttpResponse<byte[]> resp;
        try {
            resp = httpClient.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return local(op, StandardErrors.UNREACHABLE, "Interrupted calling " + baseUrl);
        } catch (Exception e) {
            return local(op, StandardErrors.UNREACHABLE, "No answer from " + baseUrl + ": " + reason(e));
        }
        String text = new String(resp.body(), StandardCharsets.UTF_8);
        if (resp.statusCode() < 200 || resp.statusCode() >= 300) return remoteError(op, request, resp, text);
        if (text.isEmpty() && resp.statusCode() == 204) return new ExecutionOutcome.Success(null);
        String mediaType = resp.headers().firstValue("Content-Type").map(Formats::normalize)
                .orElse(format != null ? format.mediaType() : "text/plain");
        // An operation that declares no result still gets what the server sends: JSON parsed, else text
        if (format == null || format.producer() == ResultFormat.Producer.RENDERER) {
            // The value, for the adapter to render; a server without JSON sends text, which is the value then
            if (text.isBlank()) return new ExecutionOutcome.Success(null);
            if (Formats.renderingOf(mediaType) != Formats.Rendering.JSON) return new ExecutionOutcome.Success(text);
            try {
                return new ExecutionOutcome.Success(jsonMapper.readValue(text, Object.class));
            } catch (Exception e) {
                return local(op, StandardErrors.BAD_RESPONSE,
                        baseUrl + " answered " + op.name() + " with JSON that does not parse: " + reason(e));
            }
        }
        return new ExecutionOutcome.Success(Formats.isText(mediaType)
                ? new Rendered(mediaType, text) : new Rendered(mediaType, resp.body()));
    }

    /**
     * A failure the server reported: code and message from a {@code {"code", "message"}} body, exit
     * code and category from the operation's declared error of that code, else of that status.
     */
    private ExecutionOutcome remoteError(Operation op, HttpRequest request, HttpResponse<byte[]> resp, String body) {
        int status = resp.statusCode();
        String code = "HTTP_" + status;
        boolean uniApiAnswer = false;
        boolean described = false;   // problem details: their title and detail
        String message = body.isBlank() ? "HTTP " + status : body.strip();
        try {
            if (body.stripLeading().startsWith("{")) {
                JsonNode node = jsonMapper.readTree(body);
                if (node.path("code").isTextual()) {
                    uniApiAnswer = true;
                    code = node.get("code").asText();
                    message = node.path("message").isTextual() ? node.get("message").asText() : code;
                    // the server has no such operation, which this API has: it is another API (round-28 feedback)
                    if (StandardErrors.UNKNOWN_OPERATION.code().equals(code) && defines(op))
                        return notThisApi(op, request, status + " " + code + ": " + message);
                    // the server's violations, so that a CLI in front names its options, as for a local check
                    ArgumentErrors violations = StandardErrors.BAD_ARGUMENT.code().equals(code)
                            ? violations(node.path("details")) : null;
                    // ids: is required, where this operation has no ids: the server checks another declaration, so
                    // it is another API (round-29 feedback)
                    if (violations != null && !fromSpec && strangeViolations(op, violations))
                        return notThisApi(op, request, status + " " + code + ": " + excerpt(message));
                    // resolved as a local check is, so that an API's exit code for BAD_ARGUMENT holds
                    if (violations != null) return new ExecutionOutcome.Failure(violations.resolvedBy(resolveError(op, violations)));
                    // a base URL that ends in /api: /api/api/operations/x has no route (round-29 feedback)
                    if (StandardErrors.NO_ROUTE.code().equals(code) && op.path() == null && baseEndsInApi())
                        message = message + "; leave /api out of the base URL";
                } else if (node.path("title").isTextual() || node.path("detail").isTextual()) {
                    // RFC 9457 problem details, as many servers write them
                    described = true;
                    String title = node.path("title").asText(""), detail = node.path("detail").asText("");
                    message = title.isEmpty() ? detail : detail.isEmpty() ? title : title + ": " + detail;
                }
            }
        } catch (Exception notJson) {
            // the body as it is
        }
        String type = resp.headers().firstValue("Content-Type").map(Formats::normalize).orElse(null);
        // an API defined in code is served by uni-api, whose every error has a {"code", "message"} body: an error
        // without one, short of a gateway's 5xx, came from another server (round-28 feedback); so does a 405 or 501
        // without one at uni-api's own route, which every uni-api server takes (round-29 feedback)
        if (!uniApiAnswer && (!fromSpec && status < 500 || op.path() == null && (status == 405 || status == 501))) {
            String shown = shortBody(type, body);
            return notThisApi(op, request, status + (type == null ? "" : " " + type) + (shown.isEmpty() ? "" : " " + shown));
        }
        // a page of HTML is no message: its title (round-29 feedback)
        if (!uniApiAnswer && !described && isHtml(type, body)) {
            String title = shortBody(type, body);
            message = title.isEmpty() ? "HTTP " + status : title.contains(String.valueOf(status)) ? title
                    : "HTTP " + status + " " + title;
        } else if (!uniApiAnswer && !described && !body.isBlank()) {
            message = excerpt(body);
        }
        OperationError declared = declaredError(op, code, status);
        var b = ModelBuilder.error(code, message).httpStatus(status);
        if (declared != null) {
            b.exitCode(declared.resolvedExitCode());
            if (declared.category() != null) b.category(declared.category());
        } else {
            ErrorCategory category = categoryOf(status);
            if (category != null) b.category(category);
        }
        return new ExecutionOutcome.Failure(b.build());
    }

    /**
     * {@link StandardErrors#BAD_RESPONSE}: {@code http://localhost:18281 is not this API: POST /api/operations/users
     * answered 404 text/plain Not Found}. Decided 2026-12-12 (round-28 feedback): it was the operation's declared
     * error of that status, {@code NOT_FOUND}, exit 2, as if the user did not exist.
     */
    private ExecutionOutcome notThisApi(Operation op, HttpRequest request, String answered) {
        URI uri = request.uri();
        String path = uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        return local(op, StandardErrors.BAD_RESPONSE, baseUrl + " is not this API: " + request.method() + " " + path
                + " answered " + answered);
    }

    /** Whether the definition has {@code op}, at the top or in a group. */
    private boolean defines(Operation op) {
        return defines(definition.operations(), definition.groups(), op);
    }

    private static boolean defines(List<Operation> operations,
                                   List<com.calpano.uniapi.model.core.OperationGroup> groups, Operation op) {
        if (operations.stream().anyMatch(o -> o.name().equals(op.name()))) return true;
        for (var g : groups) if (defines(g.operations(), g.nested(), op)) return true;
        return false;
    }

    /**
     * Whether a violation of the server's {@code BAD_ARGUMENT} shows that it checks another declaration: one of its
     * own checks ({@code required}, {@code type}, …, not an executor's {@code invalid}) about a parameter this operation
     * does not have (cardui's {@code ids: is required} to bcard's {@code cards}), or {@code is not a parameter} about
     * one it has. Decided 2026-12-12 (round-29 feedback).
     */
    private boolean strangeViolations(Operation op, ArgumentErrors errors) {
        java.util.Set<String> names = new java.util.HashSet<>();
        for (Parameter p : definition.paramsOf(op)) names.add(p.name());
        for (Violation v : errors.violations()) {
            if (v.rule().equals("unknown")) {
                if (names.contains(v.parameter())) return true;
                continue;
            }
            if (v.rule().equals("invalid")) continue;
            for (String p : v.parameters().isEmpty() ? List.of(v.parameter()) : v.parameters())
                if (!names.contains(p)) return true;
        }
        return false;
    }

    /** Whether the base URL's path ends in {@code /api}, which uni-api's route {@code /api/operations} repeats. */
    private boolean baseEndsInApi() {
        try {
            String path = new URI(baseUrl).getPath();
            return path != null && path.endsWith("/api");
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isHtml(@Nullable String type, String body) {
        if (type != null) return type.equals("text/html") || type.equals("application/xhtml+xml");
        String start = body.stripLeading().toLowerCase(java.util.Locale.ROOT);
        return start.startsWith("<!doctype html") || start.startsWith("<html");
    }

    private static final java.util.regex.Pattern TITLE =
            java.util.regex.Pattern.compile("(?is)<title[^>]*>(.*?)</title>");

    /**
     * What an error body says, short: the {@code <title>} of an HTML page (nothing where it has none), not the whole
     * page; else the start of the body on one line ({@link #excerpt}). Decided 2026-12-12 (round-29 feedback).
     */
    private static String shortBody(@Nullable String type, String body) {
        if (body.isBlank()) return "";
        if (!isHtml(type, body)) return excerpt(body);
        var m = TITLE.matcher(body);
        if (!m.find()) return "";
        String title = m.group(1).replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&#39;", "'").replace("&amp;", "&");
        return title.isBlank() ? "" : excerpt(title);
    }

    /** The start of a body, on one line: at most 120 characters. */
    private static String excerpt(String body) {
        String line = body.strip().replaceAll("\\s+", " ");
        return line.length() <= 120 ? line : line.substring(0, 119) + "…";
    }

    /**
     * Why the base URL cannot be called, or null where it can: an absolute {@code http} or {@code https} URL with a
     * host. {@code localhost:18283} was {@code BAD_ARGUMENT}, {@code Cannot build the request for users: unsupported
     * URI localhost:18283/api/operations/users}, with a {@code --help} line, as if the arguments were at fault.
     * Decided 2026-12-12 (round-28 feedback).
     */
    private @Nullable String badBaseUrl() {
        if (baseUrl.isBlank()) return "No base URL to call: none was given, and the definition names no server";
        try {
            URI uri = new URI(baseUrl);
            String scheme = uri.getScheme();
            if (scheme != null && (scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https"))
                    && uri.getHost() != null) return null;
        } catch (Exception notUri) {
            // told below
        }
        return "Cannot call " + com.calpano.uniapi.validation.ArgumentValidator.show(baseUrl) + ": the base URL must be an http:// or https:// URL "
                + "with a host";
    }

    /** The {@code details} of a {@code BAD_ARGUMENT} answer as violations; null if there are none or they do not parse. */
    private static @Nullable ArgumentErrors violations(JsonNode details) {
        if (!details.isArray() || details.isEmpty()) return null;
        List<Violation> violations = new ArrayList<>();
        for (JsonNode d : details) {
            if (!d.path("parameter").isTextual() || !d.path("message").isTextual()) return null;
            String parameter = d.get("parameter").asText();
            String message = d.get("message").asText();
            List<String> parameters = new ArrayList<>();
            for (JsonNode p : d.path("parameters")) if (p.isTextual()) parameters.add(p.asText());
            if (d.path("messageTemplate").isTextual()) {
                // the message with its placeholders, so that a client in front names the parameters its own way
                violations.add(new Violation(parameter, d.path("path").asText(parameter), d.path("rule").asText("invalid"),
                        d.get("messageTemplate").asText(), parameters.isEmpty() ? List.of(parameter) : parameters));
                continue;
            }
            if (parameters.size() > 1) {
                // the server named them plainly; a client in front names them its own way again
                String named = Violation.list(parameters);
                if (message.contains(named)) message = message.replace(named, Violation.PARAMETERS);
                violations.add(new Violation(parameters.get(0), d.path("path").asText(parameter),
                        d.path("rule").asText("invalid"), message, parameters));
                continue;
            }
            violations.add(new Violation(parameter, d.path("path").asText(parameter),
                    d.path("rule").asText("invalid"), message));
        }
        return new ArgumentErrors(violations);
    }

    /**
     * For a code of uni-api's own standard errors ({@link StandardErrors#isStandard}), that error as this executor
     * resolves it ({@link #resolveError}: the operation's, the API's or the executor's declaration of the code, else
     * the standard one), which is what the CLI's help lists; else the error declared for this code where the operation
     * sees it; else, level by level, the only error with this HTTP status
     * ({@link ErrorLookup#byStatus}).
     *
     * <p>Decided 2026-12-12 (round-34 feedback): a server's {@code NO_ROUTE} (404) was taken for the API's {@code
     * NOT_FOUND} by its status, exit 2, where the help listed {@code NO_ROUTE} under exit 1. A route that is not
     * there is not "no such item", which is why {@code NO_ROUTE} has a code of its own; the same holds for {@code
     * METHOD_NOT_ALLOWED}, {@code FORBIDDEN_ORIGIN}, {@code FORBIDDEN_HOST} and {@code UNSUPPORTED_MEDIA_TYPE}.
     */
    private @Nullable OperationError declaredError(Operation op, String code, int status) {
        OperationError standard = StandardErrors.byCode(code);
        if (standard != null)
            return ErrorLookup.fill(resolveError(op, ModelBuilder.error(code, standard.message()).build()), standard);
        OperationError byCode = definition.errorOf(op, code);
        return byCode != null ? byCode : ErrorLookup.byStatus(definition, op, status);
    }

    private static @Nullable ErrorCategory categoryOf(int status) {
        for (ErrorCategory c : ErrorCategory.values()) if (c.defaultHttpStatus() == status) return c;
        return status >= 500 ? ErrorCategory.SERVER_ERROR : null;
    }

    /** A failure on this side: no answer, or none that could be read; as the API declares that code. */
    private ExecutionOutcome local(Operation op, OperationError standard, String message) {
        return new ExecutionOutcome.Failure(resolveError(op, ModelBuilder.error(standard.code(), message).build()));
    }

    /** What went wrong, even for exceptions without a message, as {@code ConnectException} often is. */
    private static String reason(Throwable e) {
        Throwable t = e;
        while (t.getMessage() == null && t.getCause() != null) t = t.getCause();
        return t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName();
    }

    /**
     * The arguments without those an adapter in front filled in from a declared default
     * ({@link com.calpano.uniapi.validation.Arguments#defaulted}), except path variables, which a request cannot
     * leave out: the server fills in its own defaults, so that its executor can tell them from what the caller gave,
     * and a server that declares a default (OpenAPI {@code default}) applies it. The text mark stays.
     */
    private Map<String, Object> withoutDefaults(Operation op, Map<String, Object> args) {
        java.util.Set<String> defaulted = com.calpano.uniapi.validation.Arguments.defaulted(args);
        if (defaulted.isEmpty()) return args;
        Map<String, Object> out = TextArguments.isText(args) ? TextArguments.of(args) : new LinkedHashMap<>(args);
        for (Parameter p : definition.paramsOf(op)) {
            if (!defaulted.contains(p.name())) continue;
            if (op.path() != null && HttpPaths.bindingOf(p) == ParameterBinding.PATH) continue;
            out.remove(p.name());
        }
        return out;
    }

    /** The request for an operation with a path: each argument where its binding says. */
    private HttpRequest.Builder pathRequest(Operation op, Map<String, Object> args) throws Exception {
        String path = op.path();
        List<String> query = new ArrayList<>();
        List<String> cookies = new ArrayList<>();
        Map<String, String> headers = new LinkedHashMap<>();
        Parameter bodyParam = null;
        for (Parameter p : definition.paramsOf(op)) {
            Object value = args.get(p.name());
            ParameterBinding binding = HttpPaths.bindingOf(p);
            if (binding == ParameterBinding.BODY) { bodyParam = p; continue; }
            if (value == null) continue;
            switch (binding) {
                case PATH -> path = path.replace("{" + p.name() + "}", encode(text(value)));
                case QUERY -> {
                    for (Object v : value instanceof Collection<?> c ? c : List.of(value))
                        query.add(encode(p.name()) + "=" + encode(text(v)));
                }
                case HEADER -> headers.put(p.name(), text(value));
                case COOKIE_ENV_VAR -> cookies.add(p.name() + "=" + encode(text(value)));
                default -> { }
            }
        }
        String url = baseUrl + path + (query.isEmpty() ? "" : "?" + String.join("&", query));
        HttpRequest.Builder req = HttpRequest.newBuilder().uri(URI.create(url));
        headers.forEach(req::header);
        if (!cookies.isEmpty()) req.header("Cookie", String.join("; ", cookies));

        String method = HttpPaths.methodOf(op).name();
        Object body = bodyParam != null ? args.get(bodyParam.name()) : null;
        if (body == null) return req.method(method, HttpRequest.BodyPublishers.noBody());
        ParameterType type = bodyParam instanceof SingleParam sp ? definition.resolve(sp.type()) : null;
        if (type instanceof BinaryType) {
            byte[] bytes = body instanceof byte[] b ? b : text(body).getBytes(StandardCharsets.UTF_8);
            return req.header("Content-Type", "application/octet-stream")
                    .method(method, HttpRequest.BodyPublishers.ofByteArray(bytes));
        }
        // text forms only for arguments that came as text; JSON values go as they are
        Object value = type != null && TextArguments.isText(args) ? TextForms.toJson(definition, type, body) : body;
        // JSON text that does not parse goes as it is, for the server to reject
        String json = value instanceof String str && (type instanceof ObjectType || type instanceof ArrayType)
                ? str : jsonMapper.writeValueAsString(value);
        return req.header("Content-Type", "application/json")
                .method(method, HttpRequest.BodyPublishers.ofString(json));
    }

    /** The request for an operation without a path: uni-api's own {@code POST /api/operations/{name}}. */
    private HttpRequest.Builder rpcRequest(Operation op, Map<String, Object> args) throws Exception {
        return HttpRequest.newBuilder()
                .uri(URI.create(baseUrl + "/api/operations/" + encode(op.name())))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonMapper.writeValueAsString(
                        TextArguments.isText(args) ? TextForms.toJson(definition, op, args) : args)));
    }

    /**
     * Without a format, the operation's default; for one uni-api renders, JSON to render from, else
     * whatever the server has; for one the server produces, exactly that.
     */
    private static String accept(Operation op, @Nullable ResultFormat format) {
        if (format == null)
            return op.result() != null ? op.result().defaultFormat().mediaType() + ", */*;q=0.1" : "*/*";
        if (format.producer() == ResultFormat.Producer.RENDERER) return "application/json, */*;q=0.1";
        return format.mediaType();
    }

    private static String text(Object value) {
        return value.toString();
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static String encode(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8).replace("+", "%20");
    }

}
