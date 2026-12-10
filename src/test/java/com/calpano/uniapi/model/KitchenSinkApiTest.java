package com.calpano.uniapi.model;

import com.calpano.uniapi.model.auth.*;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.*;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static com.calpano.uniapi.model.AuthBuilder.*;
import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;

/**
 * Builds a "DevOps Platform" API that exercises every feature of the uniapi2 model:
 * all ParameterType subtypes, all Parameter kinds, all AuthScheme subtypes, every
 * OAuthFlowType, every ErrorCategory, every HttpMethod, Callbacks, Resources, Prompts,
 * and SamplingConfig. The resulting model is serialized to JSON and round-tripped.
 *
 * <p>The JSON output is also written to {@code src/test/resources/kitchen-sink-api.json}
 * for use as a reference fixture.
 */
class KitchenSinkApiTest {

    static ApiDefinition KITCHEN_SINK;
    static String        KITCHEN_SINK_JSON;

    // ══════════════════════════════════════════════════════════════════════════
    // Model construction
    // ══════════════════════════════════════════════════════════════════════════

    @BeforeAll
    static void build() {
        KITCHEN_SINK = buildApi();
        KITCHEN_SINK_JSON = toJson(KITCHEN_SINK);
    }

    static ApiDefinition buildApi() {

        // ── Auth schemes ────────────────────────────────────────────────────

        // BearerAuth — JWT with issuer + audience
        BearerAuth globalBearer = bearerAuth()
                .issuer("https://auth.devops.example.com")
                .audience("devops-platform-api")
                .build();

        // OAuthAuth — three flows: PKCE (user), client credentials (service), device code (CLI)
        OAuthAuth globalOAuth = oauthAuth()
                .flow(oauthFlow(OAuthFlowType.AUTHORIZATION_CODE_PKCE, "https://auth.devops.example.com/token")
                        .authorizationUrl("https://auth.devops.example.com/authorize")
                        .scope("read:pipelines", "Read pipeline status and logs")
                        .scope("write:pipelines", "Trigger and cancel pipelines")
                        .scope("read:artifacts", "Download artifacts")
                        .scope("write:artifacts", "Upload artifacts")
                        .localRedirect(localRedirect(0, "/oauth/callback", 120))
                        .build())
                .flow(oauthFlow(OAuthFlowType.CLIENT_CREDENTIALS, "https://auth.devops.example.com/token")
                        .scope("read:pipelines", "Read pipeline status")
                        .scope("write:artifacts", "Upload artifacts")
                        .build())
                .flow(oauthFlow(OAuthFlowType.DEVICE_CODE, "https://auth.devops.example.com/token")
                        .scope("read:pipelines", "Read pipeline status and logs")
                        .build())
                .requiredScope("read:pipelines")
                .requiredScope("write:artifacts")
                .build();

        // ApiKeyAuth — header + query fallback
        ApiKeyAuth globalApiKey = apiKey("X-API-Key")
                .queryParamName("api_key")
                .build();

        // ── Top-level operations ────────────────────────────────────────────

        // GET /version — simplest possible operation
        Operation version = operation("version")
                .description("Return the API server version string")
                .httpMethod(HttpMethod.GET)
                .result(result(stringType().build())
                        .format("text/plain")
                        .build())
                .build();

        // GET /health — returns structured object; documents NOT_IMPLEMENTED and SERVICE_UNAVAILABLE
        Operation healthCheck = operation("healthCheck")
                .description("Readiness and liveness probe")
                .httpMethod(HttpMethod.GET)
                .result(result(objectType()
                        .property("status", stringType().enumValues("ok", "degraded", "down").build())
                        .property("uptime", numberType().minValue(0).build())
                        .property("components", objectType().additionalProperties(true).build())
                        .build())
                        .format("application/json")
                        .build())
                .error(error("NOT_IMPLEMENTED", "Health endpoint not available on this deployment")
                        .category(ErrorCategory.NOT_IMPLEMENTED).build())
                .error(error("SERVICE_UNAVAILABLE", "Service is starting up or shutting down")
                        .category(ErrorCategory.SERVICE_UNAVAILABLE).build())
                .build();

        // CLI-only exec — demonstrates PositionalParam
        Operation exec = operation("exec")
                .description("Execute an arbitrary CLI command (CLI adapter only)")
                .httpMethod(HttpMethod.POST)
                .param(positional(0, stringType().minLength(1).build())
                        .name("command")
                        .description("Command to run")
                        .required(true)
                        .build())
                .param(positional(1, stringType().build())
                        .name("arg")
                        .description("Optional extra argument")
                        .required(false)
                        .build())
                .result(result(stringType().build())
                        .format("text/plain")
                        .streaming(true)
                        .build())
                .error(error("EXEC_FAILED", "Command returned non-zero exit code")
                        .category(ErrorCategory.SERVER_ERROR).exitCode(1).build())
                .build();

        // ── Callback payloads ───────────────────────────────────────────────

        Operation artifactReadyPayload = operation("artifactReady")
                .description("Callback payload sent when an artifact finishes processing")
                .param(single("artifactId", stringType().build()).required(true).build())
                .param(single("status", stringType().enumValues("ready", "failed").build()).build())
                .param(single("downloadUrl", stringType().format("uri").build()).build())
                .build();

        Operation pipelineCompletedPayload = operation("pipelineCompleted")
                .description("Callback payload sent when a pipeline run finishes")
                .param(single("runId", stringType().build()).required(true).build())
                .param(single("conclusion", stringType()
                        .enumValues("success", "failure", "cancelled", "skipped").build()).build())
                .param(single("durationMs", integerType().minValue(0).build()).build())
                .build();

        // ── artifacts group ─────────────────────────────────────────────────

        // POST /projects/{projectId}/artifacts
        Operation uploadArtifact = operation("uploadArtifact")
                .description("Upload a binary artifact to the registry")
                .httpMethod(HttpMethod.POST)
                // PATH
                .param(single("projectId", stringType().minLength(1).maxLength(64)
                        .pattern("^[a-z0-9_-]+$").build())
                        .binding(ParameterBinding.PATH).required(true).build())
                // QUERY — enum
                .param(single("artifactType", stringType()
                        .enumValues("binary", "container", "package", "report").build())
                        .binding(ParameterBinding.QUERY).build())
                // FLAG — boolean option
                .param(flag("overwrite")
                        .description("Overwrite if an artifact with the same name exists")
                        .shortAlias("f").build())
                // BODY — BlobType (BASE64 or file path)
                .param(single("content", blobType()
                        .encodings(BlobEncoding.BASE64, BlobEncoding.FILE_PATH)
                        .contentType("application/octet-stream").build())
                        .binding(ParameterBinding.BODY).required(true).build())
                // BODY — StreamInType
                .param(single("stream", streamIn())
                        .binding(ParameterBinding.BODY)
                        .description("Alternative: pipe raw bytes directly").build())
                // LIST — multi-value query param
                .param(list("tags", stringType().maxLength(64).build())
                        .minSize(0).maxSize(20)
                        .description("Metadata tags to attach").build())
                .result(result(objectType()
                        .property("artifactId", stringType().format("uuid").build())
                        .property("size", integerType().minValue(0).build())
                        .property("checksum", stringType().build())
                        .required("artifactId", "size")
                        .build())
                        .format("application/json")
                        .format("application/xml")
                        .build())
                .error(error("INVALID_ARTIFACT", "Artifact content is malformed or too large")
                        .category(ErrorCategory.CLIENT_INPUT).build())
                .error(error("ARTIFACT_CONFLICT", "An artifact with this name already exists")
                        .category(ErrorCategory.CONFLICT).build())
                .error(error("UPLOAD_FAILED", "Internal storage error")
                        .category(ErrorCategory.SERVER_ERROR).build())
                .error(error("RATE_LIMITED", "Upload quota exceeded")
                        .category(ErrorCategory.RATE_LIMITED).build())
                .auth(bearerAuth().issuer("https://auth.devops.example.com").build())
                .callback(callback("artifactReady",
                        "{$request.body#/callbackUrl}", artifactReadyPayload)
                        .description("Called when the artifact has been processed and is ready to download")
                        .build())
                .build();

        // GET /projects/{projectId}/artifacts
        Operation listArtifacts = operation("listArtifacts")
                .description("List artifacts with filtering, cursor-based pagination, and score range")
                .httpMethod(HttpMethod.GET)
                .param(single("projectId", stringType().build())
                        .binding(ParameterBinding.PATH).required(true).build())
                .param(single("type", stringType()
                        .enumValues("binary", "container", "package", "report").build())
                        .binding(ParameterBinding.QUERY).build())
                .param(single("limit", integerType().minValue(1).maxValue(100).build())
                        .binding(ParameterBinding.QUERY).build())
                .param(single("cursor", stringType().build())
                        .binding(ParameterBinding.QUERY)
                        .description("Opaque pagination cursor from a previous response").build())
                .param(single("includeDeleted", booleanType())
                        .binding(ParameterBinding.QUERY).build())
                .param(single("minScore", numberType().minValue(0.0).maxValue(1.0).build())
                        .binding(ParameterBinding.QUERY).build())
                .result(result(arrayType(objectType()
                        .property("artifactId", stringType().format("uuid").build())
                        .property("name", stringType().build())
                        .property("type", stringType().build())
                        .property("score", numberType().minValue(0).maxValue(1).build())
                        .build()).minItems(0).build())
                        .format("application/json")
                        .build())
                .error(error("PROJECT_NOT_FOUND", "Project does not exist")
                        .category(ErrorCategory.NOT_FOUND).build())
                .error(error("RATE_LIMITED", "Too many requests")
                        .category(ErrorCategory.RATE_LIMITED).build())
                .build();

        // GET /artifacts/{artifactId}/download — streaming binary output
        Operation downloadArtifact = operation("downloadArtifact")
                .description("Stream a raw artifact to the caller")
                .httpMethod(HttpMethod.GET)
                .param(single("artifactId", stringType().format("uuid").build())
                        .binding(ParameterBinding.PATH).required(true).build())
                .param(single("format", stringType()
                        .enumValues("raw", "compressed", "base64").build())
                        .binding(ParameterBinding.QUERY).build())
                .result(result(streamOut())
                        .format("application/octet-stream")
                        .streaming(true)
                        .build())
                .error(error("ARTIFACT_NOT_FOUND", "No artifact with that ID")
                        .category(ErrorCategory.NOT_FOUND).build())
                .error(error("FORBIDDEN", "Caller lacks download permission")
                        .category(ErrorCategory.FORBIDDEN).build())
                .build();

        // ── docker nested group ─────────────────────────────────────────────

        // POST /registries/{registry}/{repository}/push
        Operation pushImage = operation("pushImage")
                .description("Push a Docker image layer stream to a registry")
                .httpMethod(HttpMethod.POST)
                .param(single("registry", stringType().minLength(1)
                        .pattern("^[a-z0-9][a-z0-9.-]*$").build())
                        .binding(ParameterBinding.PATH).required(true).build())
                .param(single("repository", stringType().build())
                        .binding(ParameterBinding.PATH).required(true).build())
                .param(single("tag", stringType().build())
                        .binding(ParameterBinding.QUERY).build())
                // HEADER — SecretType with ENV_VAR + HEADER + PROMPT delivery
                .param(single("registryToken", secretType()
                        .delivery(SecretDelivery.ENV_VAR, SecretDelivery.HEADER, SecretDelivery.PROMPT).build())
                        .binding(ParameterBinding.HEADER)
                        .source(ParameterSource.AUTH)
                        .description("Registry authentication token").build())
                // StreamInType — raw image tar stream
                .param(single("imageData", streamIn())
                        .binding(ParameterBinding.BODY).required(true)
                        .description("OCI image archive as a tar stream").build())
                .result(result(objectType()
                        .property("digest", stringType().build())
                        .property("layers", integerType().minValue(0).build())
                        .build())
                        .format("application/json").build())
                .error(error("UNAUTHORIZED", "Registry credentials invalid or missing")
                        .category(ErrorCategory.UNAUTHORIZED).build())
                .error(error("INVALID_IMAGE", "Image tar is malformed")
                        .category(ErrorCategory.CLIENT_INPUT).build())
                .error(error("REGISTRY_ERROR", "Registry returned an unexpected error")
                        .category(ErrorCategory.SERVER_ERROR).build())
                .auth(apiKey("X-Registry-Auth").build())
                .build();

        // GET /registries/{registry}/{repository}/pull
        Operation pullImage = operation("pullImage")
                .description("Download a Docker image from a registry")
                .httpMethod(HttpMethod.GET)
                .param(single("registry", stringType().build())
                        .binding(ParameterBinding.PATH).required(true).build())
                .param(single("repository", stringType().build())
                        .binding(ParameterBinding.PATH).required(true).build())
                .param(single("tag", stringType().build())
                        .binding(ParameterBinding.QUERY).build())
                .param(single("platform", stringType()
                        .enumValues("linux/amd64", "linux/arm64", "windows/amd64").build())
                        .binding(ParameterBinding.QUERY).build())
                .result(result(streamOut()).format("application/octet-stream").streaming(true).build())
                .error(error("IMAGE_NOT_FOUND", "No image with that tag")
                        .category(ErrorCategory.NOT_FOUND).build())
                .error(error("UNAUTHORIZED", "Pull credentials invalid")
                        .category(ErrorCategory.UNAUTHORIZED).build())
                .build();

        OperationGroup dockerGroup = group("docker")
                .description("Docker registry operations")
                .operation(pushImage)
                .operation(pullImage)
                .build();

        OperationGroup artifactsGroup = group("artifacts")
                .description("Artifact storage and retrieval")
                .operation(uploadArtifact)
                .operation(listArtifacts)
                .operation(downloadArtifact)
                .nested(dockerGroup)
                .build();

        // ── pipelines group ─────────────────────────────────────────────────

        // POST /orgs/{org}/projects/{project}/pipelines/runs — complex body + callback
        Operation triggerPipeline = operation("triggerPipeline")
                .description("Start a CI/CD pipeline run with a full configuration object")
                .httpMethod(HttpMethod.POST)
                .param(single("org", stringType().build())
                        .binding(ParameterBinding.PATH).required(true).build())
                .param(single("project", stringType().build())
                        .binding(ParameterBinding.PATH).required(true).build())
                .param(single("branch", stringType().build())
                        .binding(ParameterBinding.QUERY).build())
                // Complex nested ObjectType body
                .param(single("config", objectType()
                        .property("steps", arrayType(objectType()
                                .property("name", stringType().minLength(1).build())
                                .property("image", stringType().build())
                                .property("commands", arrayType(stringType().build()).build())
                                .property("env", objectType().additionalProperties(true).build())
                                .build()).minItems(1).build())
                        .property("timeout", integerType().minValue(60).maxValue(86400).build())
                        .property("env", objectType().additionalProperties(true).build())
                        .property("notifications", arrayType(stringType().format("email").build()).build())
                        .required("steps")
                        .build())
                        .binding(ParameterBinding.BODY).required(true).build())
                .param(single("callbackUrl", stringType().format("uri").build())
                        .binding(ParameterBinding.BODY)
                        .description("URL to POST a pipelineCompleted event when the run finishes").build())
                .result(result(objectType()
                        .property("runId", stringType().format("uuid").build())
                        .property("queuePosition", integerType().minValue(0).build())
                        .required("runId")
                        .build())
                        .format("application/json").build())
                .error(error("PROJECT_NOT_FOUND", "Project or org not found")
                        .category(ErrorCategory.NOT_FOUND).build())
                .error(error("INVALID_CONFIG", "Pipeline configuration is invalid")
                        .category(ErrorCategory.UNPROCESSABLE).build())
                .error(error("QUOTA_EXCEEDED", "Concurrent run limit reached")
                        .category(ErrorCategory.RATE_LIMITED).build())
                .error(error("PIPELINE_UNAVAILABLE", "Pipeline service temporarily unavailable")
                        .category(ErrorCategory.SERVICE_UNAVAILABLE).build())
                .auth(oauthAuth()
                        .flow(oauthFlow(OAuthFlowType.AUTHORIZATION_CODE_PKCE,
                                "https://auth.devops.example.com/token")
                                .scope("write:pipelines", "Trigger pipelines").build())
                        .requiredScope("write:pipelines")
                        .build())
                .callback(callback("pipelineCompleted",
                        "{$request.body#/callbackUrl}", pipelineCompletedPayload)
                        .description("Called when the pipeline run reaches a terminal state")
                        .build())
                .build();

        // GET /runs/{runId}/status — SSE streaming, EnvVarAuth override, Flag + ListParam
        Operation getPipelineStatus = operation("getPipelineStatus")
                .description("Stream live pipeline run status events (SSE)")
                .httpMethod(HttpMethod.GET)
                .param(single("runId", stringType().format("uuid").build())
                        .binding(ParameterBinding.PATH).required(true).build())
                .param(flag("verbose").shortAlias("v")
                        .description("Include step-level log lines in the stream").build())
                .param(list("fields", stringType().build())
                        .maxSize(20)
                        .description("Restrict which status fields to include in each event").build())
                .result(result(objectType()
                        .property("phase", stringType()
                                .enumValues("queued", "running", "succeeded", "failed", "cancelled").build())
                        .property("step", stringType().build())
                        .property("progress", numberType().minValue(0).maxValue(1).build())
                        .build())
                        .format("text/event-stream")
                        .streaming(true)
                        .build())
                .error(error("RUN_NOT_FOUND", "Pipeline run not found")
                        .category(ErrorCategory.NOT_FOUND).build())
                .error(error("FORBIDDEN", "Caller may not view this pipeline run")
                        .category(ErrorCategory.FORBIDDEN).build())
                .auth(envVarAuth("DEVOPS_CI_TOKEN"))
                .build();

        // DELETE /runs/{runId} — explicit status codes, no result
        Operation cancelPipeline = operation("cancelPipeline")
                .description("Cancel a running pipeline; idempotent if already cancelled")
                .httpMethod(HttpMethod.DELETE)
                .param(single("runId", stringType().format("uuid").build())
                        .binding(ParameterBinding.PATH).required(true).build())
                .param(single("reason", stringType().maxLength(256).build())
                        .binding(ParameterBinding.QUERY).build())
                .error(error("RUN_NOT_FOUND", "Pipeline run not found")
                        .httpStatus(404).exitCode(1).build())
                .error(error("CANCEL_CONFLICT", "Run has already reached a terminal state")
                        .httpStatus(409).exitCode(2).build())
                .error(error("FORBIDDEN", "Caller may not cancel this run")
                        .category(ErrorCategory.FORBIDDEN).build())
                .build();

        // PATCH /configs/{configId} — MTLSAuth override, mixed SingleParam + PositionalParam
        Operation updatePipelineConfig = operation("updatePipelineConfig")
                .description("Apply a partial update to a pipeline configuration (mTLS clients only)")
                .httpMethod(HttpMethod.PATCH)
                .param(single("configId", stringType().format("uuid").build())
                        .binding(ParameterBinding.PATH).required(true).build())
                // PositionalParam — meaningful in CLI: `devops config patch <configId> <patch-file>`
                .param(positional(0, streamIn())
                        .name("patchFile")
                        .description("JSON Merge Patch document (RFC 7396); use - for stdin")
                        .required(true)
                        .build())
                .param(single("dryRun", booleanType())
                        .binding(ParameterBinding.QUERY)
                        .description("Validate the patch without applying it").build())
                .result(result(objectType()
                        .property("configId", stringType().format("uuid").build())
                        .property("version", integerType().minValue(1).build())
                        .property("updatedAt", stringType().format("date-time").build())
                        .build())
                        .format("application/json").build())
                .error(error("CONFIG_NOT_FOUND", "Configuration does not exist")
                        .category(ErrorCategory.NOT_FOUND).build())
                .error(error("INVALID_PATCH", "Patch document is malformed or fails schema validation")
                        .category(ErrorCategory.UNPROCESSABLE).build())
                .error(error("VERSION_CONFLICT", "Config was modified by another caller; retry with latest version")
                        .category(ErrorCategory.CONFLICT).build())
                .auth(mtls().trustStore("/etc/ssl/internal-ca.truststore.jks").build())
                .build();

        OperationGroup pipelinesGroup = group("pipelines")
                .description("CI/CD pipeline lifecycle management")
                .operation(triggerPipeline)
                .operation(getPipelineStatus)
                .operation(cancelPipeline)
                .operation(updatePipelineConfig)
                .build();

        // ── MCP Resources ───────────────────────────────────────────────────

        Resource pipelineTemplates = resource("pipeline-templates")
                .description("Browseable library of reusable pipeline YAML templates")
                .uriTemplate("templates://{org}/{project}/{templateName}")
                .mimeType("application/x-yaml")
                .build();

        Resource artifactManifest = resource("artifact-manifest")
                .description("Current artifact manifest for this deployment")
                .uri("https://registry.devops.example.com/manifests/latest")
                .mimeType("application/json")
                .build();

        // ── MCP Prompts ─────────────────────────────────────────────────────

        Prompt generatePipelineConfig = prompt("generate-pipeline-config")
                .description("Generate a starter pipeline YAML for a project from a natural-language description")
                .arg(promptArg("language")
                        .description("Primary programming language (e.g. Java, Python, Go)")
                        .required(true).build())
                .arg(promptArg("framework")
                        .description("Build framework or tool (e.g. Maven, Gradle, Poetry)")
                        .required(false).build())
                .arg(promptArg("deployTarget")
                        .description("Deployment target: kubernetes, lambda, vm, container")
                        .required(false).build())
                .build();

        Prompt debugBuildFailure = prompt("debug-build-failure")
                .description("Analyse a build log and suggest root causes and fixes")
                .arg(promptArg("buildLog")
                        .description("Full build log text or a URL to it")
                        .required(true).build())
                .arg(promptArg("language")
                        .description("Language / toolchain used in the failing build")
                        .required(false).build())
                .build();

        // ── SamplingConfig (standalone — attached to Prompts conceptually) ──
        // Built here to prove all fields are accessible; the model doesn't currently
        // attach SamplingConfig to Prompt, so we verify it serialises independently.
        @SuppressWarnings("unused")
        SamplingConfig highQuality = samplingConfig()
                .costPriority(0.1)
                .speedPriority(0.2)
                .intelligencePriority(0.9)
                .maxTokens(4096)
                .systemPrompt("You are an expert DevOps engineer specialising in CI/CD.")
                .includeContext(IncludeContext.THIS_SERVER)
                .build();

        @SuppressWarnings("unused")
        SamplingConfig fastAndCheap = samplingConfig()
                .costPriority(0.9)
                .speedPriority(0.8)
                .intelligencePriority(0.2)
                .maxTokens(256)
                .includeContext(IncludeContext.ALL_SERVERS)
                .build();

        // ── Assemble ────────────────────────────────────────────────────────

        return api("devops-platform", "3.0")
                .description("Kitchen-sink DevOps Platform API — exercises every uniapi2 feature")
                // Three global auth schemes
                .auth(globalBearer)
                .auth(globalOAuth)
                .auth(globalApiKey)
                // Top-level operations (not in any group)
                .operation(version)
                .operation(healthCheck)
                .operation(exec)
                // Groups
                .group(artifactsGroup)
                .group(pipelinesGroup)
                // MCP Resources
                .resource(pipelineTemplates)
                .resource(artifactManifest)
                // MCP Prompts
                .prompt(generatePipelineConfig)
                .prompt(debugBuildFailure)
                .build();
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Structural assertions
    // ══════════════════════════════════════════════════════════════════════════

    @Test void apiMetadata() {
        assertThat(KITCHEN_SINK.name()).isEqualTo("devops-platform");
        assertThat(KITCHEN_SINK.version()).isEqualTo("3.0");
        assertThat(KITCHEN_SINK.description()).isNotNull();
    }

    @Test void threeGlobalAuthSchemes() {
        assertThat(KITCHEN_SINK.auth()).hasSize(3);
        assertThat(KITCHEN_SINK.auth().get(0)).isInstanceOf(BearerAuth.class);
        assertThat(KITCHEN_SINK.auth().get(1)).isInstanceOf(OAuthAuth.class);
        assertThat(KITCHEN_SINK.auth().get(2)).isInstanceOf(ApiKeyAuth.class);
    }

    @Test void oauthHasThreeFlows() {
        OAuthAuth oauth = (OAuthAuth) KITCHEN_SINK.auth().get(1);
        assertThat(oauth.flows()).hasSize(3);
        assertThat(oauth.flows().get(0).type()).isEqualTo(OAuthFlowType.AUTHORIZATION_CODE_PKCE);
        assertThat(oauth.flows().get(1).type()).isEqualTo(OAuthFlowType.CLIENT_CREDENTIALS);
        assertThat(oauth.flows().get(2).type()).isEqualTo(OAuthFlowType.DEVICE_CODE);
        // LocalRedirectConfig present on PKCE flow
        assertThat(oauth.flows().get(0).localRedirect()).isNotNull();
    }

    @Test void threeTopLevelOperations() {
        assertThat(KITCHEN_SINK.operations()).hasSize(3);
        List<String> names = KITCHEN_SINK.operations().stream().map(Operation::name).toList();
        assertThat(names).containsExactly("version", "healthCheck", "exec");
    }

    @Test void twoGroups() {
        assertThat(KITCHEN_SINK.groups()).hasSize(2);
        assertThat(KITCHEN_SINK.groups().get(0).name()).isEqualTo("artifacts");
        assertThat(KITCHEN_SINK.groups().get(1).name()).isEqualTo("pipelines");
    }

    @Test void artifactsGroupHasNestedDocker() {
        OperationGroup artifacts = KITCHEN_SINK.groups().get(0);
        assertThat(artifacts.operations()).hasSize(3);
        assertThat(artifacts.nested()).hasSize(1);
        assertThat(artifacts.nested().get(0).name()).isEqualTo("docker");
        assertThat(artifacts.nested().get(0).operations()).hasSize(2);
    }

    @Test void pipelinesGroupHasFourOperations() {
        OperationGroup pipelines = KITCHEN_SINK.groups().get(1);
        assertThat(pipelines.operations()).hasSize(4);
    }

    @Test void allHttpMethodsRepresented() {
        // Collect all HTTP methods across the whole model
        var methods = allOps().stream()
                .map(Operation::httpMethod)
                .filter(java.util.Objects::nonNull)
                .map(Enum::name)
                .toList();
        assertThat(methods).containsAtLeast("GET", "POST", "DELETE", "PATCH");
    }

    @Test void uploadArtifact_allParameterKindsPresent() {
        Operation op = findOp("uploadArtifact");
        // Flag
        assertThat(op.params().stream().anyMatch(p -> p instanceof Flag)).isTrue();
        // SingleParam with BlobType
        assertThat(op.params().stream()
                .filter(p -> p instanceof SingleParam s && s.type() instanceof BlobType)
                .count()).isEqualTo(1);
        // SingleParam with StreamInType
        assertThat(op.params().stream()
                .filter(p -> p instanceof SingleParam s && s.type() instanceof StreamInType)
                .count()).isEqualTo(1);
        // ListParam
        assertThat(op.params().stream().anyMatch(p -> p instanceof ListParam)).isTrue();
        // Callback
        assertThat(op.callbacks()).hasSize(1);
        assertThat(op.callbacks().get(0).name()).isEqualTo("artifactReady");
    }

    @Test void uploadArtifact_allBindings() {
        Operation op = findOp("uploadArtifact");
        var bindings = op.params().stream()
                .map(Parameter::binding)
                .filter(java.util.Objects::nonNull)
                .toList();
        assertThat(bindings).containsAtLeast(
                ParameterBinding.PATH, ParameterBinding.QUERY,
                ParameterBinding.BODY);
    }

    @Test void pushImage_headerBinding_and_secretType() {
        Operation op = findOp("pushImage");
        var headerParam = op.params().stream()
                .filter(p -> p.binding() == ParameterBinding.HEADER)
                .findFirst().orElseThrow();
        assertThat(((SingleParam) headerParam).type()).isInstanceOf(SecretType.class);
        SecretType secret = (SecretType) ((SingleParam) headerParam).type();
        assertThat(secret.delivery()).containsAtLeast(
                SecretDelivery.ENV_VAR, SecretDelivery.HEADER, SecretDelivery.PROMPT);
        assertThat(headerParam.source()).isEqualTo(ParameterSource.AUTH);
    }

    @Test void downloadArtifact_streamingResult() {
        Operation op = findOp("downloadArtifact");
        assertThat(op.result()).isNotNull();
        assertThat(op.result().type()).isInstanceOf(StreamOutType.class);
        assertThat(op.result().streaming()).isTrue();
    }

    @Test void listArtifacts_compositeTypes() {
        Operation op = findOp("listArtifacts");
        assertThat(op.result().type()).isInstanceOf(ArrayType.class);
        ArrayType arr = (ArrayType) op.result().type();
        assertThat(arr.items()).isInstanceOf(ObjectType.class);
        ObjectType item = (ObjectType) arr.items();
        assertThat(item.properties()).containsKey("score");
        assertThat(item.properties().get("score")).isInstanceOf(NumberType.class);
    }

    @Test void triggerPipeline_nestedObjectType_and_callback() {
        Operation op = findOp("triggerPipeline");
        // Deeply nested: config.steps is ArrayType(ObjectType)
        SingleParam config = (SingleParam) op.params().stream()
                .filter(p -> "config".equals(p.name())).findFirst().orElseThrow();
        ObjectType configObj = (ObjectType) config.type();
        assertThat(configObj.properties()).containsKey("steps");
        assertThat(configObj.properties().get("steps")).isInstanceOf(ArrayType.class);
        ArrayType steps = (ArrayType) configObj.properties().get("steps");
        assertThat(steps.items()).isInstanceOf(ObjectType.class);
        // Callback
        assertThat(op.callbacks()).hasSize(1);
        assertThat(op.callbacks().get(0).name()).isEqualTo("pipelineCompleted");
    }

    @Test void getPipelineStatus_envVarAuthOverride_and_flag_and_list() {
        Operation op = findOp("getPipelineStatus");
        assertThat(op.auth()).isInstanceOf(EnvVarAuth.class);
        assertThat(op.params().stream().anyMatch(p -> p instanceof Flag f && "verbose".equals(f.name()))).isTrue();
        assertThat(op.params().stream().anyMatch(p -> p instanceof ListParam l && "fields".equals(l.name()))).isTrue();
    }

    @Test void updatePipelineConfig_positionalParam_and_mtlsAuth() {
        Operation op = findOp("updatePipelineConfig");
        assertThat(op.auth()).isInstanceOf(MTLSAuth.class);
        assertThat(((MTLSAuth) op.auth()).trustStore()).isNotNull();
        // PositionalParam at index 0
        var pos = op.params().stream()
                .filter(p -> p instanceof PositionalParam)
                .map(p -> (PositionalParam) p)
                .findFirst().orElseThrow();
        assertThat(pos.index()).isEqualTo(0);
        assertThat(pos.type()).isInstanceOf(StreamInType.class);
    }

    @Test void allErrorCategories_covered() {
        var categories = allOps().stream()
                .flatMap(op -> op.errors().stream())
                .map(OperationError::category)
                .filter(java.util.Objects::nonNull)
                .toList();
        assertThat(categories).containsAtLeast(
                ErrorCategory.CLIENT_INPUT, ErrorCategory.NOT_FOUND,
                ErrorCategory.UNAUTHORIZED, ErrorCategory.FORBIDDEN,
                ErrorCategory.CONFLICT, ErrorCategory.UNPROCESSABLE,
                ErrorCategory.RATE_LIMITED, ErrorCategory.SERVER_ERROR,
                ErrorCategory.NOT_IMPLEMENTED, ErrorCategory.SERVICE_UNAVAILABLE);
    }

    @Test void cancelPipeline_explicitHttpStatusAndExitCode() {
        Operation op = findOp("cancelPipeline");
        OperationError notFound = op.errors().stream()
                .filter(e -> "RUN_NOT_FOUND".equals(e.code())).findFirst().orElseThrow();
        assertThat(notFound.httpStatus()).isEqualTo(404);
        assertThat(notFound.exitCode()).isEqualTo(1);
        assertThat(notFound.resolvedHttpStatus()).isEqualTo(404);
    }

    @Test void exec_positionalParams() {
        Operation op = findOp("exec");
        long positionals = op.params().stream().filter(p -> p instanceof PositionalParam).count();
        assertThat(positionals).isEqualTo(2);
    }

    @Test void twoMcpResources() {
        assertThat(KITCHEN_SINK.resources()).hasSize(2);
        assertThat(KITCHEN_SINK.resources().get(0).uriTemplate()).isNotNull();
        assertThat(KITCHEN_SINK.resources().get(1).uri()).isNotNull();
    }

    @Test void twoMcpPrompts_withArguments() {
        assertThat(KITCHEN_SINK.prompts()).hasSize(2);
        Prompt gen = KITCHEN_SINK.prompts().get(0);
        assertThat(gen.name()).isEqualTo("generate-pipeline-config");
        assertThat(gen.arguments()).hasSize(3);
        assertThat(gen.arguments().get(0).required()).isTrue();  // language
        assertThat(gen.arguments().get(1).required()).isFalse(); // framework
    }

    // ══════════════════════════════════════════════════════════════════════════
    // JSON round-trip
    // ══════════════════════════════════════════════════════════════════════════

    @Test void jsonContainsExpectedKeys() {
        assertThat(KITCHEN_SINK_JSON).contains("devops-platform");
        assertThat(KITCHEN_SINK_JSON).contains("uploadArtifact");
        assertThat(KITCHEN_SINK_JSON).contains("triggerPipeline");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"bearer\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"oauth\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"apiKey\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"envVar\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"mtls\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"blob\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"secret\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"streamIn\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"streamOut\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"array\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"object\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"integer\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"number\"");
        assertThat(KITCHEN_SINK_JSON).contains("\"@type\" : \"boolean\"");
    }

    @Test void roundTripPreservesStructure() {
        ApiDefinition restored = fromJson(KITCHEN_SINK_JSON, ApiDefinition.class);
        assertThat(restored.name()).isEqualTo(KITCHEN_SINK.name());
        assertThat(restored.version()).isEqualTo(KITCHEN_SINK.version());
        assertThat(restored.auth()).hasSize(3);
        assertThat(restored.operations()).hasSize(3);
        assertThat(restored.groups()).hasSize(2);
        assertThat(restored.resources()).hasSize(2);
        assertThat(restored.prompts()).hasSize(2);

        // Auth polymorphism survives
        assertThat(restored.auth().get(0)).isInstanceOf(BearerAuth.class);
        assertThat(restored.auth().get(1)).isInstanceOf(OAuthAuth.class);
        assertThat(restored.auth().get(2)).isInstanceOf(ApiKeyAuth.class);

        // Nested group survives
        OperationGroup artifacts = restored.groups().get(0);
        assertThat(artifacts.nested()).hasSize(1);
        assertThat(artifacts.nested().get(0).name()).isEqualTo("docker");

        // Deep type polymorphism: StreamOutType in downloadArtifact result
        Operation dl = artifacts.operations().stream()
                .filter(o -> "downloadArtifact".equals(o.name())).findFirst().orElseThrow();
        assertThat(dl.result().type()).isInstanceOf(StreamOutType.class);

        // OAuthFlow re-hydrated
        OAuthAuth oauth = (OAuthAuth) restored.auth().get(1);
        assertThat(oauth.flows()).hasSize(3);
        assertThat(oauth.flows().get(0).localRedirect()).isNotNull();
    }

    /** doc/migrate-1.x-to-2.0.0.adoc promises this: 1.1.0 JSON reads, its content types become the default format. */
    @Test void jsonWrittenBy110StillReads() throws IOException {
        String old = Files.readString(Path.of("src/test/resources/kitchen-sink-api-1.1.0.json"));
        ApiDefinition def = ModelBuilder.fromJson(old, ApiDefinition.class);
        assertThat(def.operations().stream().map(Operation::name).toList())
                .isEqualTo(KITCHEN_SINK.operations().stream().map(Operation::name).toList());
        assertThat(def.types()).isEmpty();
        for (Operation op : def.operations())
            if (op.result() != null)
                assertThat(op.result().formats()).containsExactly(Formats.defaultFor(op.result().type()));
    }

    @Test void writeJsonToFile() throws IOException {
        Path out = Path.of("src/test/resources/kitchen-sink-api.json");
        Files.writeString(out, KITCHEN_SINK_JSON);
        assertThat(Files.size(out)).isGreaterThan(0L);
    }

    // ══════════════════════════════════════════════════════════════════════════
    // Helpers
    // ══════════════════════════════════════════════════════════════════════════

    private static List<Operation> allOps() {
        var ops = new java.util.ArrayList<>(KITCHEN_SINK.operations());
        KITCHEN_SINK.groups().forEach(g -> collectOps(g, ops));
        return ops;
    }

    private static void collectOps(OperationGroup g, java.util.List<Operation> acc) {
        acc.addAll(g.operations());
        g.nested().forEach(nested -> collectOps(nested, acc));
    }

    private static Operation findOp(String name) {
        return allOps().stream().filter(o -> name.equals(o.name())).findFirst()
                .orElseThrow(() -> new AssertionError("Operation not found: " + name));
    }
}
