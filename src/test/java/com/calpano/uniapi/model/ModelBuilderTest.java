package com.calpano.uniapi.model;

import com.calpano.uniapi.model.auth.*;
import com.calpano.uniapi.model.core.*;
import com.calpano.uniapi.model.impl.*;
import com.calpano.uniapi.model.param.*;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.google.common.truth.Truth.assertThat;
import static com.calpano.uniapi.model.ModelBuilder.*;

class ModelBuilderTest {

    // ── Type builders ─────────────────────────────────────────────────────────

    @Nested class StringTypeBuilderTest {
        @Test void defaults() {
            StringType t = stringType().build();
            assertThat(t.minLength()).isEmpty();
            assertThat(t.maxLength()).isEmpty();
            assertThat(t.pattern()).isEmpty();
            assertThat(t.format()).isEmpty();
            assertThat(t.enumValues()).isEmpty();
        }

        @Test void withAllFields() {
            StringType t = stringType()
                    .minLength(2).maxLength(10)
                    .pattern("^[a-z]+$").format("email")
                    .enumValues("a", "b")
                    .build();
            assertThat(t.minLength()).hasValue(2);
            assertThat(t.maxLength()).hasValue(10);
            assertThat(t.pattern()).hasValue("^[a-z]+$");
            assertThat(t.format()).hasValue("email");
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
            // minLength/format return StringTypeBuilder, so build() yields StringType — verify via supertype
            StringType t = secretType().minLength(8).format("password").build();
            assertThat(t.minLength()).hasValue(8);
            assertThat(t.format()).hasValue("password");
        }
    }

    @Nested class NumberTypeBuilderTest {
        @Test void withRange() {
            NumberType t = numberType().minValue(0.0).maxValue(100.0).build();
            assertThat(t.minValue()).hasValue(0.0);
            assertThat(t.maxValue()).hasValue(100.0);
        }

        @Test void integerType_isNumberType() {
            assertThat(integerType()).isInstanceOf(NumberType.class);
            assertThat(integerType()).isInstanceOf(IntegerType.class);
        }
    }

    @Nested class ArrayTypeBuilderTest {
        @Test void withSizeConstraints() {
            Positional item = positional(0, stringType().build()).build();
            ArrayType t = arrayType().minItems(1).maxItems(5).contents(item).build();
            assertThat(t.minItems()).hasValue(1);
            assertThat(t.maxItems()).hasValue(5);
            assertThat(t.contents()).hasSize(1);
        }
    }

    @Nested class ObjectTypeBuilderTest {
        @Test void withProperty() {
            Single prop = single("key", stringType().build()).build();
            ObjectType t = objectType().additionalProperties(true).properties(prop).build();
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
            assertThat(t.contentType()).hasValue("application/pdf");
        }
    }

    // ── Parameter builders ────────────────────────────────────────────────────

    @Nested class FlagBuilderTest {
        @Test void defaults() {
            Flag f = flag("verbose").build();
            assertThat(f.name()).isEqualTo("verbose");
            assertThat(f.description()).isEmpty();
            assertThat(f.allowNull()).isFalse();
            assertThat(f.source()).isEqualTo(ParameterSource.COMMAND);
            assertThat(f.shortAlias()).isEmpty();
        }

        @Test void withOptionals() {
            Flag f = flag("debug")
                    .description("Enable debug mode")
                    .shortAlias("d")
                    .source(ParameterSource.CONTEXT_INJECTED)
                    .build();
            assertThat(f.description()).hasValue("Enable debug mode");
            assertThat(f.shortAlias()).hasValue("d");
            assertThat(f.source()).isEqualTo(ParameterSource.CONTEXT_INJECTED);
        }
    }

    @Nested class SingleBuilderTest {
        @Test void basic() {
            Single s = single("branch", stringType().build()).build();
            assertThat(s.name()).isEqualTo("branch");
            assertThat(s.type()).isInstanceOf(StringType.class);
        }
    }

    @Nested class ListParamBuilderTest {
        @Test void withSizeConstraints() {
            ListParam lp = list("files", stringType().build()).minSize(1).maxSize(10).build();
            assertThat(lp.name()).isEqualTo("files");
            assertThat(lp.minSize()).hasValue(1);
            assertThat(lp.maxSize()).hasValue(10);
        }
    }

    @Nested class PositionalBuilderTest {
        @Test void basic() {
            Positional p = positional(0, stringType().build()).name("src").build();
            assertThat(p.position()).isEqualTo(0);
            assertThat(p.name()).isEqualTo("src");
            assertThat(p.type()).isInstanceOf(StringType.class);
        }
    }

    // ── Auth builders ─────────────────────────────────────────────────────────

    @Nested class AuthBuilderTest {
        @Test void bearer() {
            BearerAuth a = bearerAuth().issuer("https://auth.example.com").audience("api").build();
            assertThat(a.issuer()).hasValue("https://auth.example.com");
            assertThat(a.audience()).hasValue("api");
        }

        @Test void apiKeyBuilder() {
            ApiKeyAuth a = apiKey().headerName("X-Api-Key").build();
            assertThat(a.headerName()).hasValue("X-Api-Key");
            assertThat(a.queryParam()).isEmpty();
        }

        @Test void oauthBuilder() {
            OAuthScheme a = oauth("https://auth/authorize", "https://auth/token")
                    .scope("read").scope("write").pkce(true).build();
            assertThat(a.authUrl()).isEqualTo("https://auth/authorize");
            assertThat(a.scopes()).containsExactly("read", "write").inOrder();
            assertThat(a.pkce()).isTrue();
        }

        @Test void envVar() {
            EnvVarAuth a = envVarAuth("MY_TOKEN");
            assertThat(a.varName()).isEqualTo("MY_TOKEN");
        }

        @Test void mtlsBuilder() {
            MtlsAuth a = mtls().truststore("/etc/ssl/truststore.jks").build();
            assertThat(a.truststore()).hasValue("/etc/ssl/truststore.jks");
        }
    }

    // ── Core builders ─────────────────────────────────────────────────────────

    @Nested class CoreBuilderTest {
        @Test void operationResult() {
            OperationResult r = result(stringType().build()).streaming(true).contentType("text/plain").build();
            assertThat(r.type()).isInstanceOf(StringType.class);
            assertThat(r.streaming()).isTrue();
            assertThat(r.contentType()).hasValue("text/plain");
        }

        @Test void operationError() {
            OperationError e = error("NOT_FOUND", "Resource not found")
                    .httpStatus(404).exitCode(1).mcpIsError(true).build();
            assertThat(e.code()).isEqualTo("NOT_FOUND");
            assertThat(e.message()).isEqualTo("Resource not found");
            assertThat(e.httpStatus()).hasValue(404);
            assertThat(e.exitCode()).hasValue(1);
            assertThat(e.mcpIsError()).isTrue();
        }

        @Test void operationBuilder() {
            Operation op = operation("getUser")
                    .description("Fetch user by ID")
                    .param(single("id", stringType().build()).build())
                    .result(result(stringType().build()).build())
                    .error(error("NOT_FOUND", "No such user").httpStatus(404).build())
                    .build();
            assertThat(op.name()).isEqualTo("getUser");
            assertThat(op.description()).hasValue("Fetch user by ID");
            assertThat(op.parameters()).hasSize(1);
            assertThat(op.errors()).hasSize(1);
            assertThat(op.authOverride()).isEmpty();
        }

        @Test void operationGroupNested() {
            OperationGroup inner = group("repos").build();
            OperationGroup outer = group("gh").nested(inner).build();
            assertThat(outer.nested()).hasSize(1);
            assertThat(outer.nested().get(0).name()).isEqualTo("repos");
        }

        @Test void fullApi() {
            UniApiDefinition api = api("my-api", "1.0")
                    .description("Test API")
                    .auth(bearerAuth().issuer("https://issuer").build())
                    .group(group("users")
                            .operation(operation("listUsers")
                                    .result(result(arrayType().build()).build())
                                    .build())
                            .build())
                    .build();
            assertThat(api.name()).isEqualTo("my-api");
            assertThat(api.version()).isEqualTo("1.0");
            assertThat(api.description()).hasValue("Test API");
            assertThat(api.defaultAuth()).isInstanceOf(BearerAuth.class);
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
            IntegerType original = integerType();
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
            StreamIn restored = roundTrip(streamIn(), StreamIn.class);
            assertThat(restored).isInstanceOf(StreamIn.class);
        }

        @Test void flag_roundTrip() {
            Flag original = flag("verbose").description("Verbose output").shortAlias("v").build();
            Flag restored = roundTrip(original, Flag.class);
            assertThat(restored.name()).isEqualTo(original.name());
            assertThat(restored.description()).isEqualTo(original.description());
            assertThat(restored.shortAlias()).isEqualTo(original.shortAlias());
        }

        @Test void single_roundTrip() {
            Single original = single("format", stringType().enumValues("json", "yaml").build())
                    .description("Output format").build();
            Single restored = roundTrip(original, Single.class);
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
            Positional original = positional(1, integerType()).name("count").build();
            Positional restored = roundTrip(original, Positional.class);
            assertThat(restored.position()).isEqualTo(1);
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
            OAuthScheme original = oauth("https://auth/auth", "https://auth/token")
                    .scope("openid").pkce(true).build();
            OAuthScheme restored = roundTrip(original, OAuthScheme.class);
            assertThat(restored.scopes()).isEqualTo(original.scopes());
            assertThat(restored.pkce()).isTrue();
        }

        @Test void argumentType_polymorphism_viaInterface() {
            // Serialize/deserialize via the sealed supertype so the @type discriminator is exercised
            ArgumentType original = stringType().minLength(3).build();
            String json = toJson(original);
            assertThat(json).contains("\"@type\" : \"string\"");
            ArgumentType restored = fromJson(json, ArgumentType.class);
            assertThat(restored).isInstanceOf(StringType.class);
            assertThat(((StringType) restored).minLength()).hasValue(3);
        }

        @Test void parameter_polymorphism_viaInterface() {
            Parameter original = flag("dry-run").description("Skip writes").build();
            String json = toJson(original);
            assertThat(json).contains("\"@type\" : \"flag\"");
            Parameter restored = fromJson(json, Parameter.class);
            assertThat(restored).isInstanceOf(Flag.class);
            assertThat(((Flag) restored).description()).hasValue("Skip writes");
        }

        @Test void authScheme_polymorphism_viaInterface() {
            AuthScheme original = apiKey().headerName("X-Key").build();
            String json = toJson(original);
            assertThat(json).contains("\"@type\" : \"apiKey\"");
            AuthScheme restored = fromJson(json, AuthScheme.class);
            assertThat(restored).isInstanceOf(ApiKeyAuth.class);
            assertThat(((ApiKeyAuth) restored).headerName()).hasValue("X-Key");
        }

        @Test void fullApi_roundTrip() {
            UniApiDefinition original = api("git-cli", "2.0")
                    .description("Git command-line API")
                    .auth(bearerAuth().issuer("https://github.com").build())
                    .group(group("remote")
                            .operation(operation("list")
                                    .description("List remotes")
                                    .result(result(arrayType().build()).streaming(false).build())
                                    .error(error("PERMISSION_DENIED", "Access denied")
                                            .httpStatus(403).exitCode(128).build())
                                    .build())
                            .build())
                    .operation(operation("version")
                            .result(result(stringType().build()).build())
                            .build())
                    .build();

            String json = toJson(original);
            UniApiDefinition restored = fromJson(json, UniApiDefinition.class);

            assertThat(restored.name()).isEqualTo("git-cli");
            assertThat(restored.version()).isEqualTo("2.0");
            assertThat(restored.description()).hasValue("Git command-line API");
            assertThat(restored.defaultAuth()).isInstanceOf(BearerAuth.class);
            assertThat(restored.groups()).hasSize(1);

            OperationGroup remoteGroup = restored.groups().get(0);
            assertThat(remoteGroup.name()).isEqualTo("remote");
            assertThat(remoteGroup.operations()).hasSize(1);

            Operation listOp = remoteGroup.operations().get(0);
            assertThat(listOp.name()).isEqualTo("list");
            assertThat(listOp.errors()).hasSize(1);
            assertThat(listOp.errors().get(0).code()).isEqualTo("PERMISSION_DENIED");
            assertThat(listOp.errors().get(0).httpStatus()).hasValue(403);

            assertThat(restored.operations()).hasSize(1);
            assertThat(restored.operations().get(0).name()).isEqualTo("version");
        }

        @Test void json_omitsAbsentOptionals() {
            String json = toJson(flag("v").build());
            assertThat(json).doesNotContain("description");
            assertThat(json).doesNotContain("shortAlias");
        }
    }
}
