package com.calpano.uniapi.model;

import com.calpano.uniapi.model.auth.*;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.param.*;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static com.google.common.truth.Truth.assertThat;
import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.calpano.uniapi.model.AuthBuilder.*;

class ModelBuilderTest {

    // ── Type builders ─────────────────────────────────────────────────────────

    @Nested class StringTypeBuilderTest {
        @Test void defaults() {
            StringType t = stringType().build();
            assertThat(t.minLength()).isNull();
            assertThat(t.maxLength()).isNull();
            assertThat(t.pattern()).isNull();
            assertThat(t.format()).isNull();
            assertThat(t.enumValues()).isEmpty();
        }

        @Test void withAllFields() {
            StringType t = stringType()
                    .minLength(2).maxLength(10)
                    .pattern("^[a-z]+$").format("email")
                    .enumValues("a", "b")
                    .build();
            assertThat(t.minLength()).isEqualTo(2);
            assertThat(t.maxLength()).isEqualTo(10);
            assertThat(t.pattern()).isEqualTo("^[a-z]+$");
            assertThat(t.format()).isEqualTo("email");
            assertThat(t.enumValues()).containsExactly("a", "b").inOrder();
        }
    }

    @Nested class SecretTypeBuilderTest {
        @Test void withDelivery() {
            SecretType t = secretType()
                    .delivery(SecretDelivery.ENV_VAR, SecretDelivery.PROMPT)
                    .build();
            assertThat(t.delivery()).containsExactly(SecretDelivery.ENV_VAR, SecretDelivery.PROMPT).inOrder();
        }

        @Test void inheritsStringConstraints() {
            SecretType t = secretType().build();
            assertThat(t).isInstanceOf(SecretType.class);
        }
    }

    @Nested class NumberTypeBuilderTest {
        @Test void withRange() {
            NumberType t = numberType().minValue(0.0).maxValue(100.0).build();
            assertThat(t.minValue()).isEqualTo(0.0);
            assertThat(t.maxValue()).isEqualTo(100.0);
        }

        @Test void integerType_isIntegerType() {
            assertThat(integerType().build()).isInstanceOf(IntegerType.class);
        }
    }

    @Nested class ArrayTypeBuilderTest {
        @Test void withSizeConstraints() {
            ArrayType t = arrayType(stringType().build()).minItems(1).maxItems(5).build();
            assertThat(t.minItems()).isEqualTo(1);
            assertThat(t.maxItems()).isEqualTo(5);
        }
    }

    @Nested class ObjectTypeBuilderTest {
        @Test void withProperty() {
            ObjectType t = objectType().additionalProperties(true).property("key", stringType().build()).build();
            assertThat(t.additionalProperties()).isTrue();
            assertThat(t.properties()).hasSize(1);
        }
    }

    @Nested class BlobTypeBuilderTest {
        @Test void withEncodings() {
            BlobType t = blobType()
                    .encodings(BlobEncoding.BASE64, BlobEncoding.FILE_PATH)
                    .contentType("application/pdf")
                    .build();
            assertThat(t.encodings()).containsExactly(BlobEncoding.BASE64, BlobEncoding.FILE_PATH).inOrder();
            assertThat(t.contentType()).isEqualTo("application/pdf");
        }
    }

    // ── Parameter builders ────────────────────────────────────────────────────

    @Nested class FlagBuilderTest {
        @Test void defaults() {
            Flag f = flag("verbose").build();
            assertThat(f.name()).isEqualTo("verbose");
            assertThat(f.description()).isNull();
            assertThat(f.allowNull()).isFalse();
            assertThat(f.source()).isNull();
            assertThat(f.shortAlias()).isNull();
        }

        @Test void withOptionals() {
            Flag f = flag("debug")
                    .description("Enable debug mode")
                    .shortAlias("d")
                    .source(ParameterSource.AUTH)
                    .build();
            assertThat(f.description()).isEqualTo("Enable debug mode");
            assertThat(f.shortAlias()).isEqualTo("d");
            assertThat(f.source()).isEqualTo(ParameterSource.AUTH);
        }
    }

    @Nested class SingleBuilderTest {
        @Test void basic() {
            SingleParam s = single("branch", stringType().build()).build();
            assertThat(s.name()).isEqualTo("branch");
            assertThat(s.type()).isInstanceOf(StringType.class);
        }
    }

    @Nested class ListParamBuilderTest {
        @Test void withSizeConstraints() {
            ListParam lp = list("files", stringType().build()).minSize(1).maxSize(10).build();
            assertThat(lp.name()).isEqualTo("files");
            assertThat(lp.minSize()).isEqualTo(1);
            assertThat(lp.maxSize()).isEqualTo(10);
        }
    }

    @Nested class PositionalBuilderTest {
        @Test void basic() {
            PositionalParam p = positional(0, stringType().build()).name("src").build();
            assertThat(p.index()).isEqualTo(0);
            assertThat(p.name()).isEqualTo("src");
            assertThat(p.type()).isInstanceOf(StringType.class);
        }
    }

    // ── Auth builders ─────────────────────────────────────────────────────────

    @Nested class AuthBuilderTest {
        @Test void bearer() {
            BearerAuth a = bearerAuth().issuer("https://auth.example.com").audience("api").build();
            assertThat(a.issuer()).isEqualTo("https://auth.example.com");
            assertThat(a.audience()).isEqualTo("api");
        }

        @Test void apiKeyBuilder() {
            ApiKeyAuth a = apiKey("X-Api-Key").build();
            assertThat(a.headerName()).isEqualTo("X-Api-Key");
            assertThat(a.queryParamName()).isNull();
        }

        @Test void oauthBuilder() {
            OAuthAuth a = oauthAuth()
                    .flow(oauthFlow(OAuthFlowType.AUTHORIZATION_CODE_PKCE, "https://auth/token")
                            .authorizationUrl("https://auth/authorize")
                            .scope("read", "")
                            .scope("write", "")
                            .build())
                    .requiredScope("read")
                    .requiredScope("write")
                    .build();
            assertThat(a.flows()).hasSize(1);
            assertThat(a.requiredScopes()).containsExactly("read", "write").inOrder();
        }

        @Test void envVar() {
            EnvVarAuth a = envVarAuth("MY_TOKEN");
            assertThat(a.envVarName()).isEqualTo("MY_TOKEN");
        }

        @Test void mtlsBuilder() {
            MTLSAuth a = mtls().trustStore("/etc/ssl/truststore.jks").build();
            assertThat(a.trustStore()).isEqualTo("/etc/ssl/truststore.jks");
        }
    }

    // ── Core builders ─────────────────────────────────────────────────────────

    @Nested class CoreBuilderTest {
        @Test void operationResult() {
            OperationResult r = result(stringType().build()).streaming(true).contentType("text/plain").build();
            assertThat(r.type()).isInstanceOf(StringType.class);
            assertThat(r.streaming()).isTrue();
            assertThat(r.contentType()).isEqualTo("text/plain");
        }

        @Test void operationError_explicitFields() {
            OperationError e = error("NOT_FOUND", "Resource not found")
                    .httpStatus(404).exitCode(1).build();
            assertThat(e.code()).isEqualTo("NOT_FOUND");
            assertThat(e.message()).isEqualTo("Resource not found");
            assertThat(e.httpStatus()).isEqualTo(404);
            assertThat(e.exitCode()).isEqualTo(1);
            assertThat(e.category()).isNull();
            assertThat(e.resolvedHttpStatus()).isEqualTo(404);
            assertThat(e.resolvedExitCode()).isEqualTo(1);
        }

        @Test void operationError_categoryDefaults() {
            OperationError e = error("NOT_FOUND", "Resource not found")
                    .category(ErrorCategory.NOT_FOUND).build();
            assertThat(e.httpStatus()).isNull();
            assertThat(e.exitCode()).isNull();
            assertThat(e.resolvedHttpStatus()).isEqualTo(404);
            assertThat(e.resolvedExitCode()).isEqualTo(1);
        }

        @Test void operationError_explicitOverridesCategory() {
            OperationError e = error("RATE_LIMITED", "Slow down")
                    .category(ErrorCategory.RATE_LIMITED).httpStatus(503).exitCode(2).build();
            // explicit fields override category defaults
            assertThat(e.resolvedHttpStatus()).isEqualTo(503);
            assertThat(e.resolvedExitCode()).isEqualTo(2);
        }

        @Test void operationError_fallbackWithNoCategory() {
            OperationError e = error("GENERIC", "Something went wrong").build();
            assertThat(e.resolvedHttpStatus()).isEqualTo(500);
            assertThat(e.resolvedExitCode()).isEqualTo(1);
        }

        @Test void operationBuilder() {
            Operation op = operation("getUser")
                    .description("Fetch user by ID")
                    .param(single("id", stringType().build()).build())
                    .result(result(stringType().build()).build())
                    .error(error("NOT_FOUND", "No such user").httpStatus(404).build())
                    .build();
            assertThat(op.name()).isEqualTo("getUser");
            assertThat(op.description()).isEqualTo("Fetch user by ID");
            assertThat(op.params()).hasSize(1);
            assertThat(op.errors()).hasSize(1);
            assertThat(op.auth()).isNull();
        }

        @Test void operationGroupNested() {
            OperationGroup inner = group("repos").build();
            OperationGroup outer = group("gh").nested(inner).build();
            assertThat(outer.nested()).hasSize(1);
            assertThat(outer.nested().get(0).name()).isEqualTo("repos");
        }

        @Test void fullApi() {
            ApiDefinition api = api("my-api", "1.0")
                    .description("Test API")
                    .auth(bearerAuth().issuer("https://issuer").build())
                    .group(group("users")
                            .operation(operation("listUsers")
                                    .result(result(arrayType(stringType().build()).build()).build())
                                    .build())
                            .build())
                    .build();
            assertThat(api.name()).isEqualTo("my-api");
            assertThat(api.version()).isEqualTo("1.0");
            assertThat(api.description()).isEqualTo("Test API");
            assertThat(api.auth().get(0)).isInstanceOf(BearerAuth.class);
            assertThat(api.groups()).hasSize(1);
            assertThat(api.groups().get(0).operations()).hasSize(1);
        }
    }

    // ── JSON round-trip ───────────────────────────────────────────────────────

    @Nested class JsonRoundTripTest {

        private <T> T roundTrip(T obj, Class<T> type) {
            String json = toJson(obj);
            return fromJson(json, type);
        }

        @Test void stringType_roundTrip() {
            StringType original = stringType().minLength(1).maxLength(50).pattern(".*").build();
            StringType restored = roundTrip(original, StringType.class);
            assertThat(restored.minLength()).isEqualTo(original.minLength());
            assertThat(restored.maxLength()).isEqualTo(original.maxLength());
            assertThat(restored.pattern()).isEqualTo(original.pattern());
        }

        @Test void secretType_roundTrip() {
            SecretType original = secretType().delivery(SecretDelivery.ENV_VAR).build();
            SecretType restored = roundTrip(original, SecretType.class);
            assertThat(restored.delivery()).isEqualTo(original.delivery());
        }

        @Test void integerType_roundTrip() {
            IntegerType original = integerType().build();
            IntegerType restored = roundTrip(original, IntegerType.class);
            assertThat(restored).isInstanceOf(IntegerType.class);
        }

        @Test void booleanType_roundTrip() {
            BooleanType original = booleanType();
            BooleanType restored = roundTrip(original, BooleanType.class);
            assertThat(restored).isInstanceOf(BooleanType.class);
        }

        @Test void blobType_roundTrip() {
            BlobType original = blobType()
                    .encodings(BlobEncoding.BASE64).contentType("image/png").build();
            BlobType restored = roundTrip(original, BlobType.class);
            assertThat(restored.encodings()).isEqualTo(original.encodings());
            assertThat(restored.contentType()).isEqualTo(original.contentType());
        }

        @Test void streamIn_roundTrip() {
            StreamInType restored = roundTrip(streamIn(), StreamInType.class);
            assertThat(restored).isInstanceOf(StreamInType.class);
        }

        @Test void flag_roundTrip() {
            Flag original = flag("verbose").description("Verbose output").shortAlias("v").build();
            Flag restored = roundTrip(original, Flag.class);
            assertThat(restored.name()).isEqualTo(original.name());
            assertThat(restored.description()).isEqualTo(original.description());
            assertThat(restored.shortAlias()).isEqualTo(original.shortAlias());
        }

        @Test void single_roundTrip() {
            SingleParam original = single("format", stringType().enumValues("json", "yaml").build())
                    .description("Output format").build();
            SingleParam restored = roundTrip(original, SingleParam.class);
            assertThat(restored.name()).isEqualTo(original.name());
            assertThat(restored.type()).isInstanceOf(StringType.class);
            assertThat(((StringType) restored.type()).enumValues()).containsExactly("json", "yaml");
        }

        @Test void listParam_roundTrip() {
            ListParam original = list("tags", stringType().build()).minSize(1).maxSize(5).build();
            ListParam restored = roundTrip(original, ListParam.class);
            assertThat(restored.minSize()).isEqualTo(original.minSize());
            assertThat(restored.maxSize()).isEqualTo(original.maxSize());
        }

        @Test void positional_roundTrip() {
            PositionalParam original = positional(1, integerType().build()).name("count").build();
            PositionalParam restored = roundTrip(original, PositionalParam.class);
            assertThat(restored.index()).isEqualTo(1);
            assertThat(restored.name()).isEqualTo("count");
            assertThat(restored.type()).isInstanceOf(IntegerType.class);
        }

        @Test void bearerAuth_roundTrip() {
            BearerAuth original = bearerAuth().issuer("https://i").audience("a").build();
            BearerAuth restored = roundTrip(original, BearerAuth.class);
            assertThat(restored.issuer()).isEqualTo(original.issuer());
            assertThat(restored.audience()).isEqualTo(original.audience());
        }

        @Test void oauth_roundTrip() {
            OAuthAuth original = oauthAuth()
                    .flow(oauthFlow(OAuthFlowType.CLIENT_CREDENTIALS, "https://auth/token").build())
                    .requiredScope("openid")
                    .build();
            OAuthAuth restored = roundTrip(original, OAuthAuth.class);
            assertThat(restored.requiredScopes()).isEqualTo(original.requiredScopes());
            assertThat(restored.flows()).hasSize(1);
        }

        @Test void parameterType_polymorphism_viaInterface() {
            // Serialize/deserialize via the sealed supertype so the @type discriminator is exercised
            ParameterType original = stringType().minLength(3).build();
            String json = toJson(original);
            assertThat(json).contains("\"@type\" : \"string\"");
            ParameterType restored = fromJson(json, ParameterType.class);
            assertThat(restored).isInstanceOf(StringType.class);
            assertThat(((StringType) restored).minLength()).isEqualTo(3);
        }

        @Test void parameter_polymorphism_viaInterface() {
            Parameter original = flag("dry-run").description("Skip writes").build();
            String json = toJson(original);
            assertThat(json).contains("\"@type\" : \"flag\"");
            Parameter restored = fromJson(json, Parameter.class);
            assertThat(restored).isInstanceOf(Flag.class);
            assertThat(((Flag) restored).description()).isEqualTo("Skip writes");
        }

        @Test void authScheme_polymorphism_viaInterface() {
            AuthScheme original = apiKey("X-Key").build();
            String json = toJson(original);
            assertThat(json).contains("\"@type\" : \"apiKey\"");
            AuthScheme restored = fromJson(json, AuthScheme.class);
            assertThat(restored).isInstanceOf(ApiKeyAuth.class);
            assertThat(((ApiKeyAuth) restored).headerName()).isEqualTo("X-Key");
        }

        @Test void fullApi_roundTrip() {
            ApiDefinition original = api("git-cli", "2.0")
                    .description("Git command-line API")
                    .auth(bearerAuth().issuer("https://github.com").build())
                    .group(group("remote")
                            .operation(operation("list")
                                    .description("List remotes")
                                    .result(result(arrayType(stringType().build()).build()).streaming(false).build())
                                    .error(error("PERMISSION_DENIED", "Access denied")
                                            .httpStatus(403).exitCode(128).build())
                                    .build())
                            .build())
                    .operation(operation("version")
                            .result(result(stringType().build()).build())
                            .build())
                    .build();

            String json = toJson(original);
            ApiDefinition restored = fromJson(json, ApiDefinition.class);

            assertThat(restored.name()).isEqualTo("git-cli");
            assertThat(restored.version()).isEqualTo("2.0");
            assertThat(restored.description()).isEqualTo("Git command-line API");
            assertThat(restored.auth().get(0)).isInstanceOf(BearerAuth.class);
            assertThat(restored.groups()).hasSize(1);

            OperationGroup remoteGroup = restored.groups().get(0);
            assertThat(remoteGroup.name()).isEqualTo("remote");
            assertThat(remoteGroup.operations()).hasSize(1);

            Operation listOp = remoteGroup.operations().get(0);
            assertThat(listOp.name()).isEqualTo("list");
            assertThat(listOp.errors()).hasSize(1);
            assertThat(listOp.errors().get(0).code()).isEqualTo("PERMISSION_DENIED");
            assertThat(listOp.errors().get(0).httpStatus()).isEqualTo(403);

            assertThat(restored.operations()).hasSize(1);
            assertThat(restored.operations().get(0).name()).isEqualTo("version");
        }

        @Test void json_omitsAbsentOptionals() {
            String json = toJson(flag("v").build());
            assertThat(json).doesNotContain("description");
            assertThat(json).doesNotContain("shortAlias");
        }
    }

    @Nested
    class NamedTypes {

        private ApiDefinition withTypes() {
            return api("tree", "1")
                    .type("Node", objectType()
                            .property("name", stringType().build())
                            .property("children", arrayType(typeRef("Node")).build())
                            .build())
                    .type("NodeAlias", typeRef("Node"))
                    .operation(operation("root").result(result(typeRef("NodeAlias")).build()).build())
                    .build();
        }

        @Test void resolveFollowsReferences() {
            ApiDefinition def = withTypes();
            assertThat(def.resolve(typeRef("NodeAlias"))).isInstanceOf(ObjectType.class);
            assertThat(def.resolve(stringType().build())).isInstanceOf(StringType.class);
            assertThat(def.types().keySet()).containsExactly("Node", "NodeAlias").inOrder();
        }

        @Test void danglingReferenceIsRejected() {
            var e = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                    api("x", "1").operation(operation("op")
                            .param(single("p", arrayType(typeRef("Missing")).build()).build()).build()).build());
            assertThat(e).hasMessageThat().contains("Missing");
        }

        @Test void referencesThatOnlyLoopAreRejected() {
            var e = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                    api("x", "1").type("A", typeRef("B")).type("B", typeRef("A")).build());
            assertThat(e).hasMessageThat().contains("cycle");
        }

        @Test void duplicateTypeNameIsRejected() {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () ->
                    api("x", "1").type("A", stringType().build()).type("A", stringType().build()));
        }

        @Test void jsonRoundTrip() {
            ApiDefinition original = withTypes();
            ApiDefinition restored = fromJson(toJson(original), ApiDefinition.class);
            assertThat(restored.types()).isEqualTo(original.types());
            assertThat(restored.operations().get(0).result().type()).isEqualTo(typeRef("NodeAlias"));
        }

        @Test void jsonWithoutTypesStillReads() {
            // JSON written before named types existed has no "types" member
            String json = """
                    {"name":"old","version":"1","operations":[],"groups":[],"auth":[],"resources":[],"prompts":[]}""";
            assertThat(fromJson(json, ApiDefinition.class).types()).isEmpty();
        }
    }

    @Nested
    class Metadata {

        private ApiDefinition withMetadata() {
            return api("meta", "1")
                    .server(new ServerInfo("https://api.example.com", "Production"))
                    .server("https://staging.example.com")
                    .contact(new ContactInfo("Team", "https://example.com", "team@example.com"))
                    .license(new LicenseInfo("Apache 2.0", "Apache-2.0", null))
                    .operation(operation("old").deprecated().build())
                    .operation(operation("current").build())
                    .build();
        }

        @Test
        void builderSetsServersContactLicenseAndDeprecated() {
            ApiDefinition def = withMetadata();
            assertThat(def.servers()).containsExactly(
                    new ServerInfo("https://api.example.com", "Production"),
                    new ServerInfo("https://staging.example.com", null)).inOrder();
            assertThat(def.contact().email()).isEqualTo("team@example.com");
            assertThat(def.license().identifier()).isEqualTo("Apache-2.0");
            assertThat(def.operations().get(0).deprecated()).isTrue();
            assertThat(def.operations().get(1).deprecated()).isFalse();
        }

        @Test
        void jsonRoundTrip() {
            ApiDefinition original = withMetadata();
            String json = toJson(original);
            assertThat(fromJson(json, ApiDefinition.class)).isEqualTo(original);
        }

        @Test
        void absentMetadataIsNotWritten() {
            String json = toJson(api("plain", "1").operation(operation("op").build()).build());
            assertThat(json).doesNotContain("servers");
            assertThat(json).doesNotContain("contact");
            assertThat(json).doesNotContain("license");
            assertThat(json).doesNotContain("deprecated");
        }

        @Test
        void serverUrlAndLicenseNameMustNotBeBlank() {
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new ServerInfo(" ", null));
            org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> new LicenseInfo("", null, null));
        }
    }
}
