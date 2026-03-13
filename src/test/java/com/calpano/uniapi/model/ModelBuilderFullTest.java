package com.calpano.uniapi.model;

import com.calpano.uniapi.model.auth.*;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.*;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static com.google.common.truth.Truth.assertThat;
import static com.calpano.uniapi.model.ModelBuilder.*;

/**
 * Exercises every ModelBuilder feature, serializes the result, and stores
 * the golden JSON file under src/test/resources/complete-api.json.
 */
class ModelBuilderFullTest {

    /** Builds a UniApiDefinition that uses every type, parameter, and auth variant. */
    static UniApiDefinition buildCompleteApi() {
        // ── Auth schemes ─────────────────────────────────────────────────────
        BearerAuth   bearerScheme = bearerAuth()
                .issuer("https://auth.example.com")
                .audience("my-api")
                .build();
        ApiKeyAuth   apiKeyScheme = apiKey()
                .headerName("X-Api-Key")
                .queryParam("api_key")
                .build();
        OAuthScheme  oauthScheme  = oauth("https://auth.example.com/authorize",
                                          "https://auth.example.com/token")
                .scope("read:users")
                .scope("write:users")
                .pkce(true)
                .build();
        EnvVarAuth   envVarScheme = envVarAuth("MY_SERVICE_TOKEN");
        MtlsAuth     mtlsScheme   = mtls().truststore("/etc/ssl/my.truststore.jks").build();

        // ── Argument types ───────────────────────────────────────────────────
        StringType  nameType    = stringType()
                .minLength(1).maxLength(64)
                .pattern("^[a-zA-Z0-9_-]+$")
                .build();
        StringType  statusType  = stringType()
                .enumValues("active", "inactive", "pending")
                .build();
        // delivery() must come before minLength/maxLength: parent methods return StringTypeBuilder,
        // which would break the chain before reaching SecretTypeBuilder.delivery()
        SecretType  tokenType   = secretType()
                .delivery(SecretDelivery.ENV_VAR, SecretDelivery.HEADER)
                .build();
        NumberType  scoreType   = numberType()
                .minValue(0.0).maxValue(100.0)
                .build();
        NumberType  ratingType  = numberType()
                .enumValues(1.0, 2.0, 3.0, 4.0, 5.0)
                .build();
        IntegerType countType   = integerType();
        BooleanType activeType  = booleanType();
        ArrayType   tagsType    = arrayType()
                .minItems(0).maxItems(20)
                .contents(positional(0, stringType().maxLength(32).build()).name("tag").build())
                .build();
        ObjectType  metaType    = objectType()
                .additionalProperties(true)
                .properties(
                        single("key",   stringType().build()).build(),
                        single("value", stringType().build()).build()
                ).build();
        BlobType    avatarType  = blobType()
                .encodings(BlobEncoding.BASE64, BlobEncoding.MULTIPART, BlobEncoding.FILE_PATH)
                .contentType("image/*")
                .build();
        StreamIn    stdinType   = streamIn();
        StreamOut   stdoutType  = streamOut();

        // ── Parameters ───────────────────────────────────────────────────────
        Flag    verboseFlag = flag("verbose")
                .shortAlias("v")
                .description("Enable verbose output")
                .source(ParameterSource.COMMAND)
                .build();
        Flag    dryRunFlag  = flag("dry-run")
                .description("Skip side effects")
                .build();
        Single  branchParam = single("branch", nameType)
                .shortAlias("b")
                .description("Target branch name")
                .allowNull(false)
                .build();
        Single  tokenParam  = single("token", tokenType)
                .source(ParameterSource.AUTH)
                .description("Bearer token")
                .build();
        Single  stdinParam  = single("stdin", stdinType)
                .source(ParameterSource.CONTEXT_INJECTED)
                .description("Standard input stream")
                .build();
        Single  stdoutParam = single("stdout", stdoutType)
                .source(ParameterSource.CONTEXT_INJECTED)
                .description("Standard output stream")
                .build();
        ListParam  tagsParam = list("tags", stringType().maxLength(32).build())
                .shortAlias("t")
                .description("One or more tags")
                .minSize(0).maxSize(10)
                .build();
        Positional srcArg   = positional(0, nameType)
                .name("source")
                .description("Source path or identifier")
                .build();
        Positional destArg  = positional(1, nameType)
                .name("dest")
                .description("Destination path or identifier")
                .build();

        // ── Results ──────────────────────────────────────────────────────────
        OperationResult listResult    = result(tagsType).build();
        OperationResult streamResult  = result(stringType().build())
                .streaming(true)
                .contentType("text/event-stream")
                .build();
        OperationResult blobResult    = result(avatarType)
                .contentType("image/png")
                .build();
        OperationResult scalarResult  = result(countType).build();

        // ── Errors ───────────────────────────────────────────────────────────
        OperationError notFound       = error("NOT_FOUND",        "Resource not found")
                .httpStatus(404).exitCode(1).build();
        OperationError unauthorized   = error("UNAUTHORIZED",     "Authentication required")
                .httpStatus(401).exitCode(2).mcpIsError(true).build();
        OperationError forbidden      = error("FORBIDDEN",        "Insufficient permissions")
                .httpStatus(403).exitCode(3).build();
        OperationError badRequest     = error("BAD_REQUEST",      "Invalid input")
                .httpStatus(400).exitCode(4).build();
        OperationError internalError  = error("INTERNAL_ERROR",   "Unexpected server error")
                .httpStatus(500).exitCode(128).mcpIsError(true).build();

        // ── Operations ───────────────────────────────────────────────────────
        Operation listUsers = operation("listUsers")
                .description("Return a paginated list of users")
                .param(flag("all").description("Include inactive users").build())
                .param(single("status", statusType).build())
                .param(tagsParam)
                .result(listResult)
                .error(unauthorized)
                .error(internalError)
                .build();

        Operation getUser = operation("getUser")
                .description("Fetch a single user by name")
                .param(single("name", nameType).shortAlias("n").build())
                .result(result(metaType).build())
                .error(notFound)
                .error(unauthorized)
                .build();

        Operation createUser = operation("createUser")
                .description("Create a new user account")
                .param(single("name",   nameType).build())
                .param(single("score",  scoreType).build())
                .param(single("rating", ratingType).build())
                .param(single("active", activeType).build())
                .param(single("meta",   metaType).build())
                .param(tagsParam)
                .result(result(nameType).build())
                .error(badRequest)
                .error(unauthorized)
                .error(forbidden)
                .error(internalError)
                .build();

        Operation uploadAvatar = operation("uploadAvatar")
                .description("Upload a user's avatar image")
                .param(single("name",   nameType).build())
                .param(single("avatar", avatarType).build())
                .result(blobResult)
                .error(notFound)
                .error(badRequest)
                .auth(apiKeyScheme)
                .build();

        Operation streamLogs = operation("streamLogs")
                .description("Stream log output for a user session")
                .param(verboseFlag)
                .param(dryRunFlag)
                .param(branchParam)
                .param(stdinParam)
                .param(stdoutParam)
                .param(srcArg)
                .param(destArg)
                .param(tokenParam)
                .result(streamResult)
                .error(unauthorized)
                .error(internalError)
                .auth(bearerScheme)
                .build();

        Operation countUsers = operation("countUsers")
                .description("Return the total user count")
                .result(scalarResult)
                .error(internalError)
                .build();

        // ── Groups (nested) ──────────────────────────────────────────────────
        OperationGroup adminGroup = group("admin")
                .description("Administrative operations requiring elevated permissions")
                .operation(createUser)
                .operation(uploadAvatar)
                .build();

        OperationGroup queryGroup = group("query")
                .description("Read-only query operations")
                .operation(listUsers)
                .operation(getUser)
                .operation(countUsers)
                .build();

        OperationGroup usersGroup = group("users")
                .description("All user-related operations")
                .nested(queryGroup)
                .nested(adminGroup)
                .operation(streamLogs)
                .build();

        // ── Top-level flat operation ─────────────────────────────────────────
        Operation ping = operation("ping")
                .description("Health check returning server status")
                .result(result(stringType().build()).contentType("text/plain").build())
                .build();

        // ── API definition ───────────────────────────────────────────────────
        return api("example-api", "1.0.0")
                .description("Full-featured example API exercising every ModelBuilder construct")
                .auth(oauthScheme)
                .group(usersGroup)
                .operation(ping)
                .build();
    }

    @Test void serializeAndStoreGoldenFile() throws IOException, URISyntaxException {
        UniApiDefinition api = buildCompleteApi();
        String json = toJson(api);

        // Write golden file next to the test resources directory
        Path resourcesDir = Paths.get("src/test/resources");
        Path goldenFile = resourcesDir.resolve("complete-api.json");
        Files.writeString(goldenFile, json);

        assertThat(json).contains("example-api");
        assertThat(json).contains("1.0.0");
    }

    @Test void roundTripFromGoldenFile() throws IOException, URISyntaxException {
        // Ensure golden file exists (run serializeAndStoreGoldenFile first, or build it inline)
        Path goldenFile = Paths.get("src/test/resources/complete-api.json");
        if (!Files.exists(goldenFile)) {
            // Generate on-the-fly so the round-trip test is self-contained
            Files.writeString(goldenFile, toJson(buildCompleteApi()));
        }

        String json = Files.readString(goldenFile);
        UniApiDefinition api = fromJson(json, UniApiDefinition.class);

        assertThat(api.name()).isEqualTo("example-api");
        assertThat(api.version()).isEqualTo("1.0.0");
        assertThat(api.description()).hasValue("Full-featured example API exercising every ModelBuilder construct");

        // default auth is OAuthScheme
        assertThat(api.defaultAuth()).isInstanceOf(OAuthScheme.class);
        OAuthScheme oauth = (OAuthScheme) api.defaultAuth();
        assertThat(oauth.scopes()).containsExactly("read:users", "write:users").inOrder();
        assertThat(oauth.pkce()).isTrue();

        // top-level groups and operations
        assertThat(api.groups()).hasSize(1);
        assertThat(api.operations()).hasSize(1);
        assertThat(api.operations().get(0).name()).isEqualTo("ping");

        OperationGroup usersGroup = api.groups().get(0);
        assertThat(usersGroup.name()).isEqualTo("users");
        assertThat(usersGroup.nested()).hasSize(2);
        assertThat(usersGroup.operations()).hasSize(1); // streamLogs

        // nested groups
        OperationGroup queryGroup = usersGroup.nested().get(0);
        assertThat(queryGroup.name()).isEqualTo("query");
        assertThat(queryGroup.operations()).hasSize(3);

        OperationGroup adminGroup = usersGroup.nested().get(1);
        assertThat(adminGroup.name()).isEqualTo("admin");
        assertThat(adminGroup.operations()).hasSize(2);

        // streamLogs: all param kinds + authOverride
        Operation streamLogs = usersGroup.operations().get(0);
        assertThat(streamLogs.name()).isEqualTo("streamLogs");
        assertThat(streamLogs.authOverride()).isPresent();
        assertThat(streamLogs.authOverride().get()).isInstanceOf(BearerAuth.class);
        assertThat(streamLogs.parameters()).hasSize(8);

        // verify param subtypes survived the round-trip
        assertThat(streamLogs.parameters().get(0)).isInstanceOf(Flag.class);
        assertThat(streamLogs.parameters().get(2)).isInstanceOf(Single.class);
        assertThat(streamLogs.parameters().get(5)).isInstanceOf(Positional.class);

        // streaming result
        OperationResult logsResult = streamLogs.result();
        assertThat(logsResult.streaming()).isTrue();
        assertThat(logsResult.contentType()).hasValue("text/event-stream");

        // createUser: verify all argument type subtypes
        Operation createUser = adminGroup.operations().get(0);
        assertThat(createUser.name()).isEqualTo("createUser");
        // score → NumberType
        assertThat(((Single) createUser.parameters().get(1)).type()).isInstanceOf(NumberType.class);
        // active → BooleanType
        assertThat(((Single) createUser.parameters().get(3)).type()).isInstanceOf(BooleanType.class);
        // meta → ObjectType
        assertThat(((Single) createUser.parameters().get(4)).type()).isInstanceOf(ObjectType.class);

        // uploadAvatar: blob type + apiKey auth override
        Operation uploadAvatar = adminGroup.operations().get(1);
        assertThat(uploadAvatar.name()).isEqualTo("uploadAvatar");
        assertThat(uploadAvatar.authOverride().get()).isInstanceOf(ApiKeyAuth.class);
        Single avatarParam = (Single) uploadAvatar.parameters().get(1);
        assertThat(avatarParam.type()).isInstanceOf(BlobType.class);
        BlobType blob = (BlobType) avatarParam.type();
        assertThat(blob.encodings()).containsExactly(
                BlobEncoding.BASE64, BlobEncoding.MULTIPART, BlobEncoding.FILE_PATH).inOrder();
        assertThat(blob.contentType()).hasValue("image/*");

        // token param: SecretType with delivery
        Single tokenParam = (Single) streamLogs.parameters().get(7);
        assertThat(tokenParam.source()).isEqualTo(ParameterSource.AUTH);
        assertThat(tokenParam.type()).isInstanceOf(SecretType.class);
        SecretType secret = (SecretType) tokenParam.type();
        assertThat(secret.delivery()).containsExactly(SecretDelivery.ENV_VAR, SecretDelivery.HEADER).inOrder();

        // listUsers: list param
        Operation listUsers = queryGroup.operations().get(0);
        ListParam tagsParam = (ListParam) listUsers.parameters().get(2);
        assertThat(tagsParam.name()).isEqualTo("tags");
        assertThat(tagsParam.minSize()).hasValue(0);
        assertThat(tagsParam.maxSize()).hasValue(10);

        // errors: verify httpStatus, exitCode, mcpIsError survived
        OperationError internalError = createUser.errors().get(3);
        assertThat(internalError.code()).isEqualTo("INTERNAL_ERROR");
        assertThat(internalError.httpStatus()).hasValue(500);
        assertThat(internalError.exitCode()).hasValue(128);
        assertThat(internalError.mcpIsError()).isTrue();
    }
}
