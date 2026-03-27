package com.calpano.uniapi.demo;

import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.ModelBuilder2;
import com.calpano.uniapi.model.ParamBuilder;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.core.ErrorCategory;
import com.calpano.uniapi.model.param.SecretDelivery;

import java.math.BigInteger;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.List;
import java.util.Map;

/**
 * Runnable demo executor that covers the main uniapi model concepts:
 * groups, nested groups, flags, lists, enums, blob (base64), secrets, and errors.
 *
 * <p>Operations:
 * <ul>
 *   <li>{@code ping} — no args, returns "pong"</li>
 *   <li>{@code echo} — positional text, echoes it back</li>
 *   <li>text → {@code format} — message + uppercase flag + prefix list + style enum</li>
 *   <li>math → {@code add} — two positional numbers</li>
 *   <li>math → advanced → {@code power} — base/exp integers</li>
 *   <li>data → {@code hash} — base64 blob + algorithm enum → hex digest</li>
 *   <li>data → {@code upload} — base64 blob + filename → byte count</li>
 *   <li>secret → {@code validate} — secret token + scope enum</li>
 * </ul>
 */
public class KitchenSinkExecutor implements IExecutor {

    private final ApiDefinition definition;

    public KitchenSinkExecutor() {
        var stringType  = ParamBuilder.stringType().build();
        var numberType  = ParamBuilder.numberType().build();
        var intType     = ParamBuilder.integerType().build();
        var styleType   = ParamBuilder.stringType().enumValues("plain", "markdown", "html").build();
        var algType     = ParamBuilder.stringType().enumValues("md5", "sha1", "sha256").build();
        var blobType    = ParamBuilder.blobType().build();
        var secretType  = ParamBuilder.secretType().delivery(SecretDelivery.PROMPT, SecretDelivery.ENV_VAR).build();

        Operation ping = ModelBuilder2.operation("ping")
                .description("Returns 'pong' — use this to verify connectivity")
                .result(ModelBuilder2.result(stringType).contentType("text/plain").build())
                .build();

        Operation echo = ModelBuilder2.operation("echo")
                .description("Echoes the positional text argument back to the caller")
                .param(ParamBuilder.positional(0, stringType).name("text").description("Text to echo").build())
                .result(ModelBuilder2.result(stringType).contentType("text/plain").build())
                .build();

        Operation format = ModelBuilder2.operation("format")
                .description("Formats a message: optional uppercase, prefix list, and output style")
                .param(ParamBuilder.single("message", stringType).shortAlias("m").description("Text to format").build())
                .param(ParamBuilder.flag("uppercase").shortAlias("u").description("Convert to upper case").build())
                .param(ParamBuilder.list("prefixes", stringType).shortAlias("p").description("Strings to prepend").build())
                .param(ParamBuilder.single("style", styleType).shortAlias("s").description("Output style: plain, markdown, html").build())
                .result(ModelBuilder2.result(stringType).contentType("text/plain").build())
                .build();

        Operation add = ModelBuilder2.operation("add")
                .description("Adds two numbers")
                .param(ParamBuilder.positional(0, numberType).name("a").description("First operand").build())
                .param(ParamBuilder.positional(1, numberType).name("b").description("Second operand").build())
                .result(ModelBuilder2.result(numberType).contentType("text/plain").build())
                .build();

        Operation power = ModelBuilder2.operation("power")
                .description("Raises base to exp (integer exponentiation)")
                .param(ParamBuilder.single("base", intType).description("Base value").build())
                .param(ParamBuilder.single("exp", intType).description("Exponent (default 1)").build())
                .result(ModelBuilder2.result(intType).contentType("text/plain").build())
                .build();

        Operation hash = ModelBuilder2.operation("hash")
                .description("Hashes base64-encoded bytes using the given algorithm")
                .param(ParamBuilder.single("data", blobType).description("Base64-encoded bytes to hash").build())
                .param(ParamBuilder.single("algorithm", algType).description("Hash algorithm: md5, sha1, sha256").build())
                .result(ModelBuilder2.result(stringType).contentType("text/plain").build())
                .build();

        Operation upload = ModelBuilder2.operation("upload")
                .description("Simulates uploading base64-encoded content with a filename")
                .param(ParamBuilder.single("content", blobType).description("Base64-encoded file content").build())
                .param(ParamBuilder.single("filename", stringType).description("Target filename").build())
                .result(ModelBuilder2.result(stringType).contentType("text/plain").build())
                .build();

        Operation validate = ModelBuilder2.operation("validate")
                .description("Validates that a secret token grants the requested scope")
                .param(ParamBuilder.single("token", secretType).description("Secret token to validate").build())
                .param(ParamBuilder.single("scope", stringType).description("Required scope").build())
                .result(ModelBuilder2.result(stringType).contentType("text/plain").build())
                .error(ModelBuilder2.error("AUTH_FAILED", "Token does not grant scope")
                        .category(ErrorCategory.UNAUTHORIZED).build())
                .build();

        definition = ModelBuilder2.api("kitchen-sink", "2.0")
                .description("Runnable demo of uniapi: groups, types, blobs, secrets, errors")
                .operation(ping)
                .operation(echo)
                .group(ModelBuilder2.group("text").description("Text manipulation")
                        .operation(format)
                        .build())
                .group(ModelBuilder2.group("math").description("Arithmetic operations")
                        .operation(add)
                        .nested(ModelBuilder2.group("advanced").description("Advanced math")
                                .operation(power)
                                .build())
                        .build())
                .group(ModelBuilder2.group("data").description("Binary data operations")
                        .operation(hash)
                        .operation(upload)
                        .build())
                .group(ModelBuilder2.group("secret").description("Auth and secret validation")
                        .operation(validate)
                        .build())
                .build();
    }

    @Override
    public ApiDefinition definition() {
        return definition;
    }

    @Override
    public ExecutionOutcome execute(Operation operation, Map<String, Object> args) {
        return switch (operation.name()) {
            case "ping"     -> success("pong");
            case "echo"     -> success(str(args, "text"));
            case "format"   -> runFormat(args);
            case "add"      -> success(num(args, "a") + num(args, "b"));
            case "power"    -> success(pow(args));
            case "hash"     -> runHash(args);
            case "upload"   -> runUpload(args);
            case "validate" -> runValidate(args);
            default         -> failure("UNKNOWN_OPERATION", "No operation: " + operation.name(), null);
        };
    }

    // ── operation implementations ─────────────────────────────────────────────

    private ExecutionOutcome runFormat(Map<String, Object> args) {
        String message = str(args, "message");
        boolean upper = bool(args, "uppercase");

        @SuppressWarnings("unchecked")
        List<String> prefixes = args.containsKey("prefixes") ? (List<String>) args.get("prefixes") : List.of();
        String style = args.containsKey("style") ? str(args, "style") : "plain";

        String text = prefixes.isEmpty() ? message : String.join(" ", prefixes) + " " + message;
        if (upper) text = text.toUpperCase();
        text = switch (style) {
            case "markdown" -> "**" + text + "**";
            case "html"     -> "<p>" + text + "</p>";
            default         -> text;
        };
        return success(text);
    }

    private ExecutionOutcome runHash(Map<String, Object> args) {
        byte[] bytes = decodeBlob(args, "data");
        String algorithm = str(args, "algorithm");
        try {
            String jdkAlg = switch (algorithm.toLowerCase()) {
                case "md5"    -> "MD5";
                case "sha1"   -> "SHA-1";
                case "sha256" -> "SHA-256";
                default       -> throw new IllegalArgumentException("Unknown algorithm: " + algorithm);
            };
            byte[] digest = MessageDigest.getInstance(jdkAlg).digest(bytes);
            return success(String.format("%0" + (digest.length * 2) + "x", new BigInteger(1, digest)));
        } catch (Exception e) {
            return failure("HASH_ERROR", e.getMessage(), null);
        }
    }

    private ExecutionOutcome runUpload(Map<String, Object> args) {
        byte[] bytes = decodeBlob(args, "content");
        String filename = str(args, "filename");
        return success("Accepted " + bytes.length + " bytes as '" + filename + "'");
    }

    private ExecutionOutcome runValidate(Map<String, Object> args) {
        String token = str(args, "token");
        String scope = str(args, "scope");
        if (token.contains(scope)) {
            return success("Token valid for scope: " + scope);
        }
        OperationError error = ModelBuilder2.error("AUTH_FAILED",
                        "Token does not grant scope: " + scope)
                .category(ErrorCategory.UNAUTHORIZED).build();
        return new ExecutionOutcome.Failure(error);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static ExecutionOutcome success(Object value) {
        return new ExecutionOutcome.Success(value);
    }

    private static ExecutionOutcome failure(String code, String message, ErrorCategory cat) {
        var b = ModelBuilder2.error(code, message);
        if (cat != null) b.category(cat);
        return new ExecutionOutcome.Failure(b.build());
    }

    private static String str(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v == null ? "" : v.toString();
    }

    private static boolean bool(Map<String, Object> args, String key) {
        Object v = args.get(key);
        if (v instanceof Boolean b) return b;
        return "true".equalsIgnoreCase(String.valueOf(v));
    }

    private static double num(Map<String, Object> args, String key) {
        Object v = args.get(key);
        return v instanceof Number n ? n.doubleValue() : Double.parseDouble(v.toString());
    }

    private static long pow(Map<String, Object> args) {
        long base = ((Number) args.getOrDefault("base", 1)).longValue();
        long exp  = ((Number) args.getOrDefault("exp",  1)).longValue();
        return (long) Math.pow(base, exp);
    }

    private static byte[] decodeBlob(Map<String, Object> args, String key) {
        String s = str(args, key);
        return Base64.getDecoder().decode(s);
    }
}
