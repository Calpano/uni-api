package com.calpano.uniapi.validation;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.param.ParameterSource;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.SecretDelivery;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.calpano.uniapi.model.ModelBuilder.*;
import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;

/** {@link ArgumentValidator}: each rule on its boundary, text forms, nesting, secrets, modes. */
class ArgumentValidatorTest {

    static final ApiDefinition EMPTY = api("t", "1").build();

    /** The violations of one value against a type, in STRICT, as JSON. */
    static List<Violation> json(ParameterType type, Object value) {
        return ArgumentValidator.checkValue(EMPTY, type, value, "x", Validation.STRICT, false);
    }

    static List<Violation> text(ParameterType type, Object value) {
        return ArgumentValidator.checkValue(EMPTY, type, value, "x", Validation.STRICT, true);
    }

    static List<Violation> lenient(ParameterType type, Object value) {
        return ArgumentValidator.checkValue(EMPTY, type, value, "x", Validation.LENIENT, false);
    }

    static List<String> rules(List<Violation> violations) {
        return violations.stream().map(Violation::rule).toList();
    }

    static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put((String) kv[i], kv[i + 1]);
        return m;
    }

    @Nested
    class Integers {
        final ParameterType quantity = integerType().minValue(1L).maxValue(10L).build();

        @Test void minimumIsInclusive() {
            assertThat(json(quantity, 1)).isEmpty();
            List<Violation> v = json(quantity, 0);
            assertThat(rules(v)).containsExactly("minimum");
            assertThat(v.get(0).message()).isEqualTo("must be at least 1, got 0");
            assertThat(v.get(0).toString()).isEqualTo("x: must be at least 1, got 0");
        }

        @Test void maximumIsInclusive() {
            assertThat(json(quantity, 10L)).isEmpty();
            assertThat(json(quantity, 11L).get(0).message()).isEqualTo("must be at most 10, got 11");
        }

        @Test void enumValues() {
            ParameterType t = integerType().enumValues(1L, 2L).build();
            assertThat(json(t, 2)).isEmpty();
            assertThat(json(t, 3).get(0).message()).isEqualTo("must be one of 1, 2; got 3");
        }

        @Test void aWholeDoubleIsAnInteger() {
            assertThat(json(quantity, 5.0)).isEmpty();
            assertThat(rules(json(quantity, 5.5))).containsExactly("type");
        }

        @Test void textOnlyFromText() {
            assertThat(text(quantity, "5")).isEmpty();
            assertThat(text(quantity, " 5 ")).isEmpty();
            // JSON has types: the message names them (decided 2026-12-11); text keeps the plain wording
            assertThat(json(quantity, "5").get(0).message()).isEqualTo("must be a JSON integer, got the string \"5\"");
            assertThat(text(quantity, "five").get(0).message()).isEqualTo("must be an integer, got \"five\"");
            assertThat(rules(text(quantity, "0"))).containsExactly("minimum");
        }

        @Test void lenientTakesTextEverywhere() {
            assertThat(lenient(quantity, "5")).isEmpty();
            assertThat(rules(lenient(quantity, "0"))).containsExactly("minimum");
            assertThat(rules(lenient(quantity, "five"))).containsExactly("type");
        }

        @Test void beyond64BitsIsNotAnInteger() {
            // too large, said so (round-28 feedback; it was rule type, "must be a JSON integer")
            assertThat(rules(json(integerType().build(), new java.math.BigInteger("99999999999999999999")))).containsExactly("maximum");
        }
    }

    @Nested
    class Numbers {
        final ParameterType ratio = numberType().minValue(0.5).maxValue(1.5).build();

        @Test void bounds() {
            assertThat(json(ratio, 0.5)).isEmpty();
            assertThat(json(ratio, 1)).isEmpty();
            assertThat(json(ratio, 0.4).get(0).message()).isEqualTo("must be at least 0.5, got 0.4");
            assertThat(json(ratio, 2).get(0).message()).isEqualTo("must be at most 1.5, got 2");
        }

        @Test void enumAndText() {
            ParameterType t = numberType().enumValues(1.0, 2.5).build();
            assertThat(json(t, 1)).isEmpty();
            assertThat(json(t, 2.5)).isEmpty();
            assertThat(rules(json(t, 2))).containsExactly("enum");
            assertThat(text(t, "2.5")).isEmpty();
            assertThat(rules(json(t, "2.5"))).containsExactly("type");
        }

        @Test void notFinite() {
            assertThat(rules(json(ratio, Double.NaN))).containsExactly("type");
            assertThat(rules(text(ratio, "Infinity"))).containsExactly("type");
        }
    }

    @Nested
    class Booleans {
        @Test void realAndText() {
            ParameterType b = booleanType();
            assertThat(json(b, true)).isEmpty();
            assertThat(text(b, "false")).isEmpty();
            assertThat(text(b, "TRUE")).isEmpty();
            assertThat(rules(json(b, "true"))).containsExactly("type");
            assertThat(text(b, "maybe").get(0).message()).isEqualTo("must be true or false, got \"maybe\"");
        }
    }

    @Nested
    class Strings {
        @Test void lengthsCountCodePoints() {
            ParameterType t = stringType().minLength(2).maxLength(3).build();
            assertThat(json(t, "😀😀")).isEmpty();       // 4 chars, 2 code points
            assertThat(json(t, "😀😀😀")).isEmpty();
            assertThat(rules(json(t, "😀"))).containsExactly("minLength");
            assertThat(rules(json(t, "abcd"))).containsExactly("maxLength");
            assertThat(json(t, "a").get(0).message()).isEqualTo("must be at least 2 characters long, got \"a\"");
        }

        @Test void patternIsUnanchored() {
            ParameterType t = stringType().pattern("[0-9]+").build();
            assertThat(json(t, "abc123")).isEmpty();
            assertThat(json(t, "abc").get(0).message()).isEqualTo("does not match the pattern [0-9]+, got \"abc\"");
            ParameterType anchored = stringType().pattern("^[0-9]+$").build();
            assertThat(rules(json(anchored, "abc123"))).containsExactly("pattern");
        }

        @Test void aPatternJavaCannotCompile() {
            ParameterType t = stringType().pattern("(?<").build();
            assertThat(rules(json(t, "x"))).containsExactly("pattern");
            assertThat(lenient(t, "x")).isEmpty();
        }

        @Test void enumIsExact() {
            ParameterType plan = stringType().enumValues("basic", "pro").build();
            assertThat(json(plan, "pro")).isEmpty();
            assertThat(json(plan, "Pro").get(0).message()).isEqualTo("must be one of basic, pro; got \"Pro\"; did you mean pro?");
        }

        @Test void notAString() {
            // a JSON number or boolean where a string is declared stands for its text (decided 2026-12-11)
            assertThat(json(stringType().build(), 5)).isEmpty();
            assertThat(json(stringType().build(), true)).isEmpty();
            assertThat(json(stringType().maxLength(2).build(), 12345).get(0).message())
                    .isEqualTo("must be at most 2 characters long, got \"12345\"");
            assertThat(json(stringType().build(), Map.of("a", 1)).get(0).message()).isEqualTo("must be a JSON string, got an object");
            assertThat(lenient(stringType().build(), Map.of("a", 1))).isEmpty();   // no type check where a string is declared
        }

        @Test void longValuesAreCut() {
            String value = "y".repeat(50);
            String message = json(stringType().maxLength(3).build(), value).get(0).message();
            assertThat(message).isEqualTo("must be at most 3 characters long, got \"" + "y".repeat(40) + "…\"");
        }
    }

    @Nested
    class Formats {
        void valid(String format, String... values) {
            for (String v : values) assertThat(json(stringType().format(format).build(), v)).isEmpty();
        }

        void invalid(String format, String... values) {
            for (String v : values) assertThat(rules(json(stringType().format(format).build(), v))).containsExactly("format");
        }

        @Test void each() {
            valid("date", "2026-12-11");
            invalid("date", "2026-13-01", "11.12.2026");
            valid("date-time", "2026-12-11T10:15:30Z", "2026-12-11T10:15:30.5+01:00");
            invalid("date-time", "2026-12-11T10:15:30", "2026-12-11");
            valid("time", "10:15:30Z", "10:15:30+01:00");
            invalid("time", "25:00:00Z");
            valid("email", "max@example.com");
            invalid("email", "max", "max@localhost", "a@b@c.de", "@example.com");
            valid("uri", "https://example.com/a?b=c");
            invalid("uri", "/relative", "http://exa mple.com");
            valid("uri-reference", "/relative", "#frag");
            valid("uuid", "123e4567-e89b-12d3-a456-426614174000");
            invalid("uuid", "123e4567e89b12d3a456426614174000");
            valid("ipv4", "192.168.0.1");
            invalid("ipv4", "256.1.1.1", "1.2.3");
            valid("ipv6", "::1", "2001:db8::8a2e:370:7334");
            invalid("ipv6", "2001:db8::g", "example.com", "1.2.3.4");
            valid("hostname", "example.com", "a-b.example");
            invalid("hostname", "-a.com", "a..b", "a_b.com");
            valid("int32", "2147483647");
            invalid("int32", "2147483648", "x");
            valid("int64", "-9223372036854775808");
            valid("byte", "aGVsbG8=");
            invalid("byte", "not base64!");
            valid("password", "anything");      // not checked
            valid("made-up", "anything");
        }

        @Test void lenientChecksNone() {
            assertThat(lenient(stringType().format("email").build(), "nope")).isEmpty();
        }
    }

    @Nested
    class Composites {
        final ParameterType item = objectType()
                .property("plan", stringType().enumValues("basic", "pro").build())
                .property("seats", integerType().minValue(1L).build())
                .required("plan")
                .build();
        final ParameterType order = objectType()
                .property("items", arrayType(item).minItems(1).maxItems(3).build())
                .build();

        @Test void nestedPaths() {
            Object value = Map.of("items", List.of(
                    Map.of("plan", "pro"), Map.of("plan", "pro", "seats", 2), Map.of("plan", "gold", "seats", 0)));
            List<Violation> v = json(order, value);
            assertThat(v.stream().map(Violation::toString).toList()).containsExactly(
                    "x.items[2].plan: must be one of basic, pro; got \"gold\"",
                    "x.items[2].seats: must be at least 1, got 0");
            assertThat(v.get(0).parameter()).isEqualTo("x");
        }

        @Test void arraySizes() {
            assertThat(rules(json(order, Map.of("items", List.of())))).containsExactly("minItems");
            List<Object> four = List.of(Map.of("plan", "pro"), Map.of("plan", "pro"), Map.of("plan", "pro"), Map.of("plan", "pro"));
            assertThat(json(order, Map.of("items", four)).get(0).message()).isEqualTo("must have at most 3 items, got 4");
        }

        @Test void requiredProperties() {
            List<Violation> v = json(item, Map.of("seats", 1));
            assertThat(v.get(0).toString()).isEqualTo("x.plan: is required");
            assertThat(v.get(0).rule()).isEqualTo("required");
        }

        @Test void nullInsideIsAViolation() {
            Map<String, Object> m = new HashMap<>();
            m.put("plan", null);
            assertThat(json(item, m).get(0).toString()).isEqualTo("x.plan: must not be null");
        }

        @Test void jsonTextFromText() {
            assertThat(text(item, "{\"plan\":\"pro\",\"seats\":3}")).isEmpty();
            assertThat(rules(json(item, "{\"plan\":\"pro\"}"))).containsExactly("type");
            // inside JSON text, values are JSON: "3" is no integer there
            assertThat(rules(text(item, "{\"plan\":\"pro\",\"seats\":\"3\"}"))).containsExactly("type");
            assertThat(text(arrayType(integerType().build()).build(), "[1,2]")).isEmpty();
            assertThat(rules(text(arrayType(integerType().build()).build(), "[1,"))).containsExactly("type");
        }

        @Test void oddPropertyNamesAreQuoted() {
            ParameterType t = objectType().property("a b", integerType().build()).build();
            assertThat(json(t, Map.of("a b", "x")).get(0).path()).isEqualTo("x[\"a b\"]");
        }
    }

    @Nested
    class AdditionalProperties {
        final ParameterType declared = objectType().property("a", integerType().build()).build();
        final ParameterType forbidden = objectType().property("a", integerType().build()).additionalProperties(false).build();
        final ParameterType allowed = objectType().property("a", integerType().build()).additionalProperties(true).build();
        final ParameterType anyObject = objectType().build();
        final ParameterType noneAllowed = objectType().additionalProperties(false).build();

        @Test void asTheTableSays() {
            Map<String, Object> extra = Map.of("a", 1, "b", 2);
            assertThat(json(allowed, extra)).isEmpty();
            assertThat(rules(json(forbidden, extra))).containsExactly("additionalProperties");
            assertThat(rules(json(declared, extra))).containsExactly("additionalProperties");
            assertThat(json(declared, extra).get(0).toString()).isEqualTo("x.b: is not allowed; the properties are a");
            assertThat(json(anyObject, Map.of("anything", 1))).isEmpty();
            assertThat(rules(json(noneAllowed, Map.of("b", 1)))).containsExactly("additionalProperties");
        }

        @Test void lenientAllowsThem() {
            assertThat(lenient(forbidden, Map.of("a", 1, "b", 2))).isEmpty();
            assertThat(lenient(declared, Map.of("a", 1, "b", 2))).isEmpty();
        }
    }

    @Nested
    class TypeRefs {
        final ApiDefinition def = api("t", "1")
                .type("Node", objectType()
                        .property("value", integerType().minValue(0L).build())
                        .property("children", arrayType(typeRef("Node")).build())
                        .build())
                .build();

        @Test void recursiveTypesTerminate() {
            Object tree = Map.of("value", 1, "children", List.of(
                    Map.of("value", 2, "children", List.of(Map.of("value", -1)))));
            List<Violation> v = ArgumentValidator.checkValue(def, typeRef("Node"), tree, "tree", Validation.STRICT, false);
            assertThat(v.stream().map(Violation::toString).toList())
                    .containsExactly("tree.children[0].children[0].value: must be at least 0, got -1");
        }
    }

    @Nested
    class Operations {
        final Operation grant = operation("grant")
                .param(single("user", stringType().build()).required(true).build())
                .param(single("quantity", integerType().minValue(1L).build()).build())
                .param(single("note", stringType().build()).allowNull(true).build())
                .param(single("token", secretType().delivery(SecretDelivery.ENV_VAR).build()).required(true).build())
                .param(single("session", stringType().build()).required(true).source(ParameterSource.AUTH).build())
                .param(flag("force").required(true).build())
                .param(list("tags", stringType().maxLength(3).build()).minSize(1).maxSize(2).build())
                .param(positional(0, stringType().build()).build())
                .build();
        final ApiDefinition def = api("t", "1").operation(grant).build();

        List<Violation> check(Map<String, Object> args, Validation mode) {
            return ArgumentValidator.check(def, grant, args, mode);
        }

        @Test void requiredExemptsAuthAndSecrets() {
            List<Violation> v = check(args("#0", "p"), Validation.STRICT);
            assertThat(v.stream().map(Violation::toString).toList())
                    .containsExactly("user: is required", "force: is required");
        }

        @Test void aFlagLeftOutOfTextIsFalse() {
            List<Violation> v = ArgumentValidator.check(def, grant, args("user", "u", "#0", "p"), Validation.STRICT, k -> true);
            assertThat(v).isEmpty();
        }

        @Test void nullOnlyWhereAllowed() {
            // null for a parameter that need not be given means "not given" (decided 2026-12-11)
            Map<String, Object> a = args("user", "u", "force", true, "#0", "p", "note", null, "quantity", null);
            assertThat(check(a, Validation.STRICT)).isEmpty();
            Map<String, Object> b = args("user", null, "force", true, "#0", "p");
            assertThat(check(b, Validation.STRICT).stream().map(Violation::toString).toList())
                    .containsExactly("user: must not be null");
        }

        @Test void listParamSizesAndItems() {
            Map<String, Object> a = args("user", "u", "force", true, "#0", "p", "tags", List.of("a", "b", "long"));
            List<Violation> v = check(a, Validation.STRICT);
            assertThat(v.stream().map(Violation::toString).toList()).containsExactly(
                    "tags: must have at most 2 items, got 3",
                    "tags[2]: must be at most 3 characters long, got \"long\"");
            assertThat(rules(check(args("user", "u", "force", true, "#0", "p", "tags", List.of()), Validation.STRICT)))
                    .containsExactly("minItems");
        }

        @Test void unknownArgumentsOnlyInStrict() {
            Map<String, Object> a = args("user", "u", "force", true, "#0", "p", "quantitiy", 2);
            List<Violation> v = check(a, Validation.STRICT);
            assertThat(rules(v)).containsExactly("unknown");
            assertThat(v.get(0).toString()).startsWith("quantitiy: is not a parameter of grant; did you mean quantity? the parameters are user, quantity");
            assertThat(check(a, Validation.LENIENT)).isEmpty();
        }

        @Test void allViolationsAtOnceAndOffChecksNothing() {
            Map<String, Object> a = args("quantity", 0, "tags", List.of(), "extra", 1);
            assertThat(rules(check(a, Validation.STRICT)))
                    .containsExactly("required", "minimum", "required", "minItems", "required", "unknown").inOrder();
            assertThat(check(a, Validation.OFF)).isEmpty();
        }

        @Test void atMostTwenty() {
            Operation many = operation("many").param(list("n", integerType().minValue(10L).build()).build()).build();
            List<Object> values = new ArrayList<>();
            for (int i = 0; i < 30; i++) values.add(i % 10);
            List<Violation> v = ArgumentValidator.check(api("t", "1").operation(many).build(), many,
                    Map.of("n", values), Validation.STRICT);
            assertThat(v).hasSize(ArgumentValidator.MAX_VIOLATIONS);
            assertThat(new ArgumentErrors(v).message()).startsWith("20 or more invalid arguments:\n");
        }

        @Test void binaryOnlyPresence() {
            Operation up = operation("up").param(single("data", streamIn()).required(true).build()).build();
            ApiDefinition d = api("t", "1").operation(up).build();
            assertThat(ArgumentValidator.check(d, up, Map.of("data", new ByteArrayInputStream(new byte[0])), Validation.STRICT)).isEmpty();
            assertThat(rules(ArgumentValidator.check(d, up, Map.of(), Validation.STRICT))).containsExactly("required");
        }
    }

    @Nested
    class Secrets {
        final Operation login = operation("login")
                .param(single("pin", secretType().build()).build())
                .param(single("creds", objectType()
                        .property("password", secretType().build())
                        .build()).build())
                .build();
        final ApiDefinition def = api("t", "1").operation(login).build();

        @Test void noSecretValueInAnyMessage() {
            List<Violation> v = ArgumentValidator.check(def, login,
                    args("pin", List.of(123456), "creds", Map.of("password", Map.of("x", 987654))), Validation.STRICT);
            assertThat(v.stream().map(Violation::toString).toList())
                    .containsExactly("pin: must be a JSON string, got an array", "creds.password: must be a JSON string, got an object");
            String message = new ArgumentErrors(v).message();
            assertThat(message).doesNotContain("123456");
            assertThat(message).doesNotContain("987654");
        }

        @Test void secretListItemsAreRedactedToo() {
            Operation op = operation("keys").param(list("keys", secretType().build()).build()).build();
            List<Violation> v = ArgumentValidator.check(api("t", "1").operation(op).build(), op,
                    Map.of("keys", List.of(List.of(42))), Validation.STRICT);
            assertThat(v.get(0).message()).isEqualTo("must be a JSON string, got an array");
        }
    }

    @Nested
    class Messages {
        @Test void oneLineOrACount() {
            Violation a = new Violation("quantity", "quantity", "minimum", "must be at least 1, got 0");
            Violation b = new Violation("order", "order.items[2].plan", "enum", "must be one of basic, pro; got \"gold\"");
            assertThat(new ArgumentErrors(List.of(a)).message()).isEqualTo("quantity: must be at least 1, got 0");
            assertThat(new ArgumentErrors(List.of(a, b)).message()).isEqualTo("""
                    2 invalid arguments:
                    quantity: must be at least 1, got 0
                    order.items[2].plan: must be one of basic, pro; got "gold\"""");
            ArgumentErrors e = new ArgumentErrors(List.of(a));
            assertThat(e.code()).isEqualTo("BAD_ARGUMENT");
            assertThat(e.httpStatus()).isNull();
            assertThat(e.exitCode()).isNull();
            assertThat(e.resolvedHttpStatus()).isEqualTo(400);
            assertThat(e.resolvedExitCode()).isEqualTo(2);
        }
    }

    @Nested
    class TextFormsToJson {
        @Test void convertsWhatParses() {
            Operation op = operation("o")
                    .param(single("n", integerType().build()).build())
                    .param(single("b", booleanType()).build())
                    .param(single("o", objectType().property("x", integerType().build()).build()).build())
                    .param(list("l", numberType().build()).build())
                    .param(single("bad", integerType().build()).build())
                    .build();
            ApiDefinition d = api("t", "1").operation(op).build();
            Map<String, Object> json = TextForms.toJson(d, op,
                    args("n", "5", "b", "true", "o", "{\"x\":1}", "l", List.of("1.5"), "bad", "five"));
            assertThat(json).containsExactly("n", 5, "b", true, "o", Map.of("x", 1), "l", List.of(1.5), "bad", "five");
        }
    }
}
