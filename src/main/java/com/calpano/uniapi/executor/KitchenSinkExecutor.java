package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.ModelBuilder;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.core.UniApiDefinition;
import com.calpano.uniapi.model.param.BlobEncoding;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.SecretDelivery;

import java.io.InputStream;
import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;

/**
 * Exercises every ModelBuilder feature:
 * <ul>
 *   <li>All argument types: string (with constraints), secret, number, integer, boolean,
 *       array, object, blob, streamIn, streamOut</li>
 *   <li>All parameter kinds: Flag (shortAlias), Single (source, allowNull), List (min/maxSize),
 *       Positional (named)</li>
 *   <li>All auth schemes: Bearer (default), ApiKey, OAuth, EnvVar (per-operation), mTLS</li>
 *   <li>Operation groups with nested groups</li>
 *   <li>Multiple errors per operation (httpStatus, exitCode, mcpIsError)</li>
 *   <li>Result with streaming flag and contentType</li>
 * </ul>
 */
public class KitchenSinkExecutor implements IExecutor {

    // ── operation names ───────────────────────────────────────────────────────
    public static final String OP_PING     = "ping";
    public static final String OP_ECHO     = "echo";
    public static final String OP_FORMAT   = "format";
    public static final String OP_WC       = "wc";
    public static final String OP_ADD      = "add";
    public static final String OP_POWER    = "power";
    public static final String OP_HASH     = "hash";
    public static final String OP_UPLOAD   = "upload";
    public static final String OP_VALIDATE = "validate";

    // ── error codes ───────────────────────────────────────────────────────────
    public static final String ERR_UNKNOWN  = "UNKNOWN_OPERATION";
    public static final String ERR_INVALID  = "INVALID_ARGUMENT";
    public static final String ERR_HASH_ALG = "UNSUPPORTED_ALGORITHM";
    public static final String ERR_AUTH     = "AUTH_FAILED";

    private final UniApiDefinition definition;

    public KitchenSinkExecutor() {

        // ── top-level: ping ───────────────────────────────────────────────────
        var pingOp = operation(OP_PING)
                .description("Health check — returns 'pong'")
                .result(result(booleanType())
                        .contentType("text/plain")
                        .build())
                .error(error(ERR_UNKNOWN, "No such operation")
                        .exitCode(1).mcpIsError(true).build())
                .build();

        // ── top-level: echo (positional string) ───────────────────────────────
        var echoOp = operation(OP_ECHO)
                .description("Echoes back the provided text")
                .param(positional(0, stringType().minLength(1).maxLength(1024).build())
                        .name("text")
                        .description("Text to echo back")
                        .build())
                .result(result(stringType().build())
                        .contentType("text/plain")
                        .build())
                .error(error(ERR_INVALID, "Text argument is required")
                        .httpStatus(400).exitCode(2).mcpIsError(true).build())
                .build();

        // ── group text: wc (StreamIn — word count from a stream) ─────────────
        var wcOp = operation(OP_WC)
                .description("Counts words read from a stream (file or stdin)")
                .param(single("input", streamIn())
                        .description("Input stream: file path or - for stdin")
                        .build())
                .result(result(integerType()).contentType("text/plain").build())
                .error(error(ERR_INVALID, "Could not read input stream")
                        .httpStatus(400).exitCode(2).mcpIsError(true).build())
                .build();

        // ── group text: format (flag, single w/ enum, list, allowNull) ────────
        var formatOp = operation(OP_FORMAT)
                .description("Formats a message with optional transformations")
                .param(single("message", stringType().minLength(1).maxLength(500).build())
                        .description("Message to format")
                        .shortAlias("m")
                        .build())
                .param(flag("uppercase")
                        .description("Convert message to uppercase")
                        .shortAlias("u")
                        .build())
                .param(list("prefixes", stringType().build())
                        .description("Strings prepended to the message (max 5)")
                        .shortAlias("p")
                        .minSize(0).maxSize(5)
                        .build())
                .param(single("style", stringType().enumValues("plain", "markdown", "html").build())
                        .description("Output style (default: plain)")
                        .allowNull(true)
                        .build())
                .result(result(stringType().build()).contentType("text/plain").build())
                .error(error(ERR_INVALID, "Invalid format arguments")
                        .httpStatus(400).exitCode(2).mcpIsError(true).build())
                .build();

        // ── group math: add (two named positionals, number type w/ bounds) ────
        var addOp = operation(OP_ADD)
                .description("Adds two numbers")
                .param(positional(0, numberType().minValue(-1_000_000).maxValue(1_000_000).build())
                        .name("a").description("First operand").build())
                .param(positional(1, numberType().minValue(-1_000_000).maxValue(1_000_000).build())
                        .name("b").description("Second operand").build())
                .result(result(numberType().build()).contentType("text/plain").build())
                .error(error(ERR_INVALID, "Operands must be numbers")
                        .httpStatus(400).exitCode(2).mcpIsError(true).build())
                .build();

        // ── group math/advanced: power (integer type, allowNull exp, per-op auth)
        var powerOp = operation(OP_POWER)
                .description("Raises an integer base to a non-negative integer exponent")
                .param(single("base", integerType())
                        .description("Base (integer)")
                        .build())
                .param(single("exp", integerType())
                        .description("Exponent (defaults to 1 if absent)")
                        .allowNull(true)
                        .build())
                .result(result(stringType().build()).contentType("text/plain").build())
                .error(error(ERR_INVALID, "base and exp must be non-negative integers")
                        .httpStatus(400).exitCode(2).mcpIsError(true).build())
                .auth(envVarAuth("MATH_KEY"))   // per-operation auth override
                .build();

        // ── group files: hash (blob type, string enum, multiple error codes) ──
        var hashOp = operation(OP_HASH)
                .description("Computes a hash of base64-encoded binary data")
                .param(single("data",
                        blobType()
                                .encodings(BlobEncoding.BASE64, BlobEncoding.MULTIPART)
                                .contentType("application/octet-stream")
                                .build())
                        .description("Base64-encoded bytes to hash")
                        .build())
                .param(single("algorithm",
                        stringType().enumValues("md5", "sha1", "sha256").build())
                        .description("Hash algorithm to use")
                        .build())
                .result(result(stringType().build()).contentType("text/plain").build())
                .error(error(ERR_HASH_ALG, "Unknown hash algorithm")
                        .httpStatus(400).exitCode(2).mcpIsError(true).build())
                .error(error(ERR_INVALID, "Invalid base64 data")
                        .httpStatus(400).exitCode(2).mcpIsError(true).build())
                .build();

        // ── group files: upload (blob file-path, string pattern) ──────────────
        var uploadOp = operation(OP_UPLOAD)
                .description("Accepts a base64-encoded file and a filename")
                .param(single("content",
                        blobType()
                                .encodings(BlobEncoding.BASE64, BlobEncoding.FILE_PATH)
                                .contentType("application/octet-stream")
                                .build())
                        .description("File content as base64")
                        .build())
                .param(single("filename",
                        stringType().pattern("[a-zA-Z0-9._-]+").maxLength(255).build())
                        .description("Target filename")
                        .build())
                .result(result(stringType().build()).contentType("text/plain").build())
                .error(error(ERR_INVALID, "Invalid content or filename")
                        .httpStatus(400).exitCode(2).mcpIsError(true).build())
                .build();

        // ── group secret: validate (secret delivery, source=AUTH, scope enum) ─
        var validateOp = operation(OP_VALIDATE)
                .description("Checks whether a secret token grants the requested scope")
                .param(single("token",
                        secretType()
                                .delivery(SecretDelivery.ENV_VAR, SecretDelivery.HEADER, SecretDelivery.PROMPT)
                                .build())
                        .description("Secret token (delivered via env-var, header, or prompt)")
                        .source(ParameterSource.AUTH)
                        .build())
                .param(single("scope",
                        stringType().enumValues("read", "write", "admin").build())
                        .description("Required access scope")
                        .source(ParameterSource.COMMAND)
                        .build())
                .result(result(stringType().build()).contentType("text/plain").build())
                .error(error(ERR_AUTH, "Token invalid or insufficient scope")
                        .httpStatus(401).exitCode(3).mcpIsError(true).build())
                .build();

        // ── assemble groups ───────────────────────────────────────────────────
        var advancedGroup = group("advanced")
                .description("Advanced math (nested group)")
                .operation(powerOp)
                .build();

        var mathGroup = group("math")
                .description("Mathematical operations")
                .operation(addOp)
                .nested(advancedGroup)
                .build();

        var textGroup = group("text")
                .description("Text processing")
                .operation(wcOp)
                .operation(formatOp)
                .build();

        var filesGroup = group("files")
                .description("File handling")
                .operation(hashOp)
                .operation(uploadOp)
                .build();

        var secretGroup = group("secret")
                .description("Secret / token validation")
                .operation(validateOp)
                .build();

        // ── API with default Bearer auth and all auth scheme examples ─────────
        definition = api("kitchen-sink", "2.0")
                .description("Kitchen-sink demo — exercises every ModelBuilder feature")
                .auth(bearerAuth()
                        .issuer("uni-api.example.com")
                        .audience("users")
                        .build())                                     // default Bearer auth
                .operation(pingOp)
                .operation(echoOp)
                .group(textGroup)
                .group(mathGroup)
                .group(filesGroup)
                .group(secretGroup)
                .build();
    }

    // ── IExecutor ─────────────────────────────────────────────────────────────

    @Override
    public UniApiDefinition definition() { return definition; }

    @Override
    public ExecutionOutcome execute(Operation op, Map<String, Object> args) {
        return switch (op.name()) {
            case OP_PING     -> new ExecutionOutcome.Success("pong");
            case OP_ECHO     -> execEcho(args);
            case OP_FORMAT   -> execFormat(args);
            case OP_WC       -> execWc(args);
            case OP_ADD      -> execAdd(args);
            case OP_POWER    -> execPower(args);
            case OP_HASH     -> execHash(args);
            case OP_UPLOAD   -> execUpload(args);
            case OP_VALIDATE -> execValidate(args);
            default          -> failure(ERR_UNKNOWN, "No operation named '" + op.name() + "'", 1);
        };
    }

    // ── operation implementations ─────────────────────────────────────────────

    private ExecutionOutcome execEcho(Map<String, Object> args) {
        Object text = args.get("text");
        if (text == null) return failure(ERR_INVALID, "text argument required", 2);
        return new ExecutionOutcome.Success(text.toString());
    }

    private ExecutionOutcome execFormat(Map<String, Object> args) {
        String message = (String) args.getOrDefault("message", "");
        boolean upper  = Boolean.TRUE.equals(args.get("uppercase"));
        Object  rawPfx = args.get("prefixes");
        String  style  = (String) args.getOrDefault("style", "plain");

        StringBuilder sb = new StringBuilder();
        if (rawPfx instanceof String[] arr) {
            for (String p : arr) sb.append(p).append(" ");
        } else if (rawPfx instanceof List<?> list) {
            for (Object p : list) sb.append(p).append(" ");
        }
        sb.append(upper ? message.toUpperCase() : message);

        String out = sb.toString();
        String result = switch (style) {
            case "markdown" -> "**" + out + "**";
            case "html"     -> "<p>" + out + "</p>";
            default         -> out;
        };
        return new ExecutionOutcome.Success(result);
    }

    private ExecutionOutcome execWc(Map<String, Object> args) {
        Object input = args.get("input");
        if (input == null) return failure(ERR_INVALID, "input argument required", 2);
        try {
            String content = input instanceof InputStream stream
                    ? new String(stream.readAllBytes())
                    : input.toString();
            long words = java.util.Arrays.stream(content.trim().split("\\s+"))
                    .filter(s -> !s.isEmpty())
                    .count();
            return new ExecutionOutcome.Success(words);
        } catch (Exception e) {
            return failure(ERR_INVALID, "Failed to read input: " + e.getMessage(), 2);
        }
    }

    private ExecutionOutcome execAdd(Map<String, Object> args) {
        try {
            double a = toDouble(args.getOrDefault("a", 0));
            double b = toDouble(args.getOrDefault("b", 0));
            return new ExecutionOutcome.Success(a + b);
        } catch (NumberFormatException e) {
            return failure(ERR_INVALID, "Operands must be numeric: " + e.getMessage(), 2);
        }
    }

    private ExecutionOutcome execPower(Map<String, Object> args) {
        try {
            long base = toLong(args.getOrDefault("base", 1));
            long exp  = toLong(args.getOrDefault("exp",  1));
            if (exp < 0) return failure(ERR_INVALID, "Exponent must be non-negative", 2);
            return new ExecutionOutcome.Success(BigInteger.valueOf(base).pow((int) exp).toString());
        } catch (NumberFormatException e) {
            return failure(ERR_INVALID, "base and exp must be integers: " + e.getMessage(), 2);
        }
    }

    private ExecutionOutcome execHash(Map<String, Object> args) {
        try {
            String data64    = (String) args.getOrDefault("data", "");
            String algorithm = (String) args.getOrDefault("algorithm", "sha256");
            String jdkAlg = switch (algorithm) {
                case "md5"    -> "MD5";
                case "sha1"   -> "SHA-1";
                case "sha256" -> "SHA-256";
                default       -> null;
            };
            if (jdkAlg == null) return failure(ERR_HASH_ALG, "Unknown algorithm: " + algorithm, 2);
            byte[] bytes  = Base64.getDecoder().decode(data64);
            byte[] digest = MessageDigest.getInstance(jdkAlg).digest(bytes);
            StringBuilder hex = new StringBuilder();
            for (byte b : digest) hex.append(String.format("%02x", b));
            return new ExecutionOutcome.Success(hex.toString());
        } catch (Exception e) {
            return failure(ERR_INVALID, "Hash failed: " + e.getMessage(), 2);
        }
    }

    private ExecutionOutcome execUpload(Map<String, Object> args) {
        String content  = (String) args.getOrDefault("content",  "");
        String filename = (String) args.getOrDefault("filename", "unnamed");
        try {
            int bytes = Base64.getDecoder().decode(content).length;
            return new ExecutionOutcome.Success("Accepted " + bytes + " bytes as '" + filename + "'");
        } catch (Exception e) {
            return failure(ERR_INVALID, "content must be valid base64", 2);
        }
    }

    private ExecutionOutcome execValidate(Map<String, Object> args) {
        String token = (String) args.getOrDefault("token", "");
        String scope = (String) args.getOrDefault("scope", "read");
        if (token.contains(scope)) {
            return new ExecutionOutcome.Success("Token valid for scope: " + scope);
        }
        return failure(ERR_AUTH, "Token does not grant scope: " + scope, 3, 401);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private ExecutionOutcome failure(String code, String message, int exitCode) {
        OperationError err = ModelBuilder.error(code, message).exitCode(exitCode).mcpIsError(true).build();
        return new ExecutionOutcome.Failure(err);
    }

    private ExecutionOutcome failure(String code, String message, int exitCode, int httpStatus) {
        OperationError err = ModelBuilder.error(code, message)
                .exitCode(exitCode).httpStatus(httpStatus).mcpIsError(true).build();
        return new ExecutionOutcome.Failure(err);
    }

    private double toDouble(Object v) {
        if (v instanceof Number n) return n.doubleValue();
        return Double.parseDouble(v.toString());
    }

    private long toLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        return Long.parseLong(v.toString());
    }
}
