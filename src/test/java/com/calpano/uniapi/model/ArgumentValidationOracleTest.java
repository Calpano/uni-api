package com.calpano.uniapi.model;

import com.calpano.uniapi.io.OpenApiExporter;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BinaryType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SecretType;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StringType;
import com.calpano.uniapi.model.param.TypeRef;
import com.calpano.uniapi.validation.ArgumentValidator;
import com.calpano.uniapi.validation.Validation;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaLocation;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SchemaRegistryConfig;
import com.networknt.schema.SpecificationVersion;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static com.calpano.uniapi.model.ParamBuilder.*;
import static com.google.common.truth.Truth.assertThat;

/**
 * Oracle: for every parameter of the kitchen-sink API (and a recursive named type), a set of valid
 * and invalid JSON values, checked by {@link ArgumentValidator} in STRICT and by networknt against
 * {@link OpenApiExporter}'s schema for the same type, with format assertions on. The verdicts must agree,
 * except where the design says they differ:
 * <ul>
 *   <li>additional properties of an object type that declares properties and says nothing: STRICT
 *       rejects them, JSON Schema allows them;</li>
 *   <li>text forms ({@code "5"} for an integer) from text transports: STRICT accepts them there, JSON
 *       Schema never; checked separately below;</li>
 *   <li>a JSON number or boolean where a string is declared: STRICT accepts it as its text (decided
 *       2026-12-11), JSON Schema rejects it.</li>
 * </ul>
 */
class ArgumentValidationOracleTest {

    static final ObjectMapper JSON = JsonMapper.builder().build();
    static final String DOC = "https://oracle.uniapi.test/openapi.json";

    record Case(String where, ParameterType type, Object value, boolean extraPropertyOfUnsaidObject,
                boolean scalarForString) {
        Case(String where, ParameterType type, Object value, boolean extraPropertyOfUnsaidObject) {
            this(where, type, value, extraPropertyOfUnsaidObject, false);
        }
    }

    @Test
    void verdictsAgreeWithJsonSchema() {
        ApiDefinition sink = KitchenSinkApiTest.buildApi();
        // every parameter's type as a named type of its own, so that the exporter writes its schema
        ModelBuilder.ApiDefinitionBuilder b = ModelBuilder.api("oracle", "1");
        sink.types().forEach(b::type);
        b.type("Node", objectType()
                .property("value", integerType().minValue(0L).build())
                .property("children", arrayType(typeRef("Node")).maxItems(2).build())
                .required("value")
                .build());
        Map<String, ParameterType> types = new LinkedHashMap<>();
        types.put("Node", typeRef("Node"));
        for (Operation op : allOperations(sink))
            for (Parameter p : op.params()) {
                ParameterType t = typeOf(p);
                if (t != null && !(sink.resolve(t) instanceof BinaryType) && !(sink.resolve(t) instanceof SecretType))
                    types.put(op.name() + "." + p.name(), t);
            }
        Map<String, String> schemaNames = new HashMap<>();
        int i = 0;
        for (var e : types.entrySet()) {
            String name = "P" + i++;
            schemaNames.put(e.getKey(), name);
            b.type(name, e.getValue());
        }
        ApiDefinition def = b.build();

        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12, rb -> rb
                .schemas(Map.of(DOC, OpenApiExporter.toJson(def)))
                .schemaRegistryConfig(SchemaRegistryConfig.builder().formatAssertionsEnabled(true).build()));

        List<String> disagreements = new ArrayList<>();
        int checked = 0, valid = 0, invalid = 0, named = 0, rejectedByJsonSchema = 0, formats = 0, scalars = 0;
        for (var e : types.entrySet()) {
            Schema schema = registry.getSchema(SchemaLocation.of(DOC + "#/components/schemas/" + schemaNames.get(e.getKey())));
            for (Case c : cases(def, e.getKey(), e.getValue())) {
                boolean ours = ArgumentValidator.checkValue(def, c.type(), c.value(), c.where(), Validation.STRICT, false).isEmpty();
                boolean theirs = schema.validate(JSON.valueToTree(c.value())).isEmpty();
                checked++;
                if (ours) valid++; else invalid++;
                if (!theirs) rejectedByJsonSchema++;
                if (!ours && ArgumentValidator.checkValue(def, c.type(), c.value(), c.where(), Validation.STRICT, false)
                        .stream().anyMatch(v -> v.rule().equals("format"))) formats++;
                if (ours == theirs) continue;
                if (c.extraPropertyOfUnsaidObject() && !ours && theirs) {
                    named++;   // the additionalProperties exception
                    continue;
                }
                if (c.scalarForString() && ours && !theirs) {
                    scalars++;   // a JSON number or boolean where a string is declared stands for its text
                    continue;
                }
                disagreements.add(c.where() + " = " + c.value() + ": validator " + (ours ? "accepts" : "rejects")
                        + ", JSON Schema " + (theirs ? "accepts" : "rejects"));
            }
        }
        assertThat(disagreements).isEmpty();
        assertThat(checked).isGreaterThan(300);
        assertThat(valid).isGreaterThan(50);
        assertThat(invalid).isGreaterThan(100);
        assertThat(named).isGreaterThan(0);
        assertThat(scalars).isGreaterThan(0);
        assertThat(rejectedByJsonSchema).isGreaterThan(100);   // the oracle does reject
        assertThat(formats).isGreaterThan(5);                  // format assertions are on, and agree
        System.out.println("Oracle: " + checked + " values, " + valid + " valid, " + invalid + " invalid, "
                + formats + " by format, " + named + " extra properties of objects that say nothing");
    }

    /** The text-form exception: accepted from text transports, never by JSON Schema nor from JSON. */
    @Test
    void textFormsAreTheNamedException() {
        ApiDefinition def = ModelBuilder.api("t", "1").build();
        SchemaRegistry registry = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12);
        Map<ParameterType, Object> forms = new LinkedHashMap<>();
        forms.put(integerType().build(), "5");
        forms.put(numberType().build(), "2.5");
        forms.put(booleanType(), "true");
        forms.put(arrayType(integerType().build()).build(), "[1,2]");
        forms.put(objectType().property("a", integerType().build()).build(), "{\"a\":1}");
        for (var e : forms.entrySet()) {
            Map<String, Object> schema = new com.calpano.uniapi.io.JsonSchemas("#/$defs/").type(e.getKey());
            Schema s = registry.getSchema(JSON.valueToTree(schema));
            assertThat(s.validate(JSON.valueToTree(e.getValue()))).isNotEmpty();
            assertThat(ArgumentValidator.checkValue(def, e.getKey(), e.getValue(), "x", Validation.STRICT, false)).isNotEmpty();
            assertThat(ArgumentValidator.checkValue(def, e.getKey(), e.getValue(), "x", Validation.STRICT, true)).isEmpty();
        }
    }

    // ── Values ────────────────────────────────────────────────────────────────

    static List<Case> cases(ApiDefinition def, String where, ParameterType declared) {
        List<Case> out = new ArrayList<>();
        values(def, where, declared, out, 0);
        return out;
    }

    /** Valid and invalid values of a type: boundaries, wrong types, null, and each part varied inside a valid whole. */
    static void values(ApiDefinition def, String where, ParameterType declared, List<Case> out, int depth) {
        ParameterType t = def.resolve(declared);
        Object sample = sample(def, declared, depth);
        out.add(new Case(where, declared, sample, false));
        out.add(new Case(where, declared, null, false));
        switch (t) {
            case StringType st -> {
                out.add(new Case(where, declared, 5, false, true));
                out.add(new Case(where, declared, true, false, true));
                for (String v : st.enumValues()) out.add(new Case(where, declared, v, false));
                if (!st.enumValues().isEmpty()) out.add(new Case(where, declared, st.enumValues().get(0).toUpperCase() + "x", false));
                if (st.minLength() != null) {
                    out.add(new Case(where, declared, "a".repeat(Math.max(0, st.minLength() - 1)), false));
                    out.add(new Case(where, declared, "😀".repeat(st.minLength()), false));
                }
                if (st.maxLength() != null) {
                    out.add(new Case(where, declared, "b".repeat(st.maxLength()), false));
                    out.add(new Case(where, declared, "b".repeat(st.maxLength() + 1), false));
                    out.add(new Case(where, declared, "😀".repeat(st.maxLength()), false));
                }
                for (String v : List.of("abc", "ABC", "a.b-c", "-x", "x y", "1")) out.add(new Case(where, declared, v, false));
                if (st.format() != null)
                    for (String v : List.of("not a " + st.format(), "https://example.com/x", "123e4567-e89b-12d3-a456-426614174000",
                            "max@example.com", "2026-12-11T10:15:30Z", "2026-12-11"))
                        out.add(new Case(where, declared, v, false));
            }
            case IntegerType it -> {
                for (Object v : List.of(0, 1, -1, 1.5, 3.0, "5", true, Long.MAX_VALUE)) out.add(new Case(where, declared, v, false));
                if (it.minValue() != null) {
                    out.add(new Case(where, declared, it.minValue(), false));
                    out.add(new Case(where, declared, it.minValue() - 1, false));
                }
                if (it.maxValue() != null) {
                    out.add(new Case(where, declared, it.maxValue(), false));
                    out.add(new Case(where, declared, it.maxValue() + 1, false));
                }
                for (Long v : it.enumValues()) out.add(new Case(where, declared, v + 1000, false));
            }
            case NumberType nt -> {
                for (Object v : List.of(0, 0.5, -0.5, 1, 1.5, "1", false)) out.add(new Case(where, declared, v, false));
                if (nt.minValue() != null) {
                    out.add(new Case(where, declared, nt.minValue(), false));
                    out.add(new Case(where, declared, nt.minValue() - 0.25, false));
                }
                if (nt.maxValue() != null) {
                    out.add(new Case(where, declared, nt.maxValue(), false));
                    out.add(new Case(where, declared, nt.maxValue() + 0.25, false));
                }
            }
            case BooleanType ignored -> {
                for (Object v : List.of(true, false, "true", 1)) out.add(new Case(where, declared, v, false));
            }
            case ArrayType at -> {
                out.add(new Case(where, declared, "[]", false));
                out.add(new Case(where, declared, Map.of(), false));
                Object item = sample(def, at.items(), depth + 1);
                out.add(new Case(where, declared, List.of(), false));
                if (at.minItems() > 0) out.add(new Case(where, declared, Collections.nCopies(at.minItems() - 1, item), false));
                if (at.maxItems() != null) {
                    out.add(new Case(where, declared, Collections.nCopies(at.maxItems(), item), false));
                    out.add(new Case(where, declared, Collections.nCopies(at.maxItems() + 1, item), false));
                }
                if (depth < 3) {
                    List<Case> inner = new ArrayList<>();
                    values(def, where + "[0]", at.items(), inner, depth + 1);
                    for (Case c : inner) {
                        List<Object> list = new ArrayList<>(Collections.nCopies(Math.max(1, at.minItems()), item));
                        list.set(0, c.value());
                        out.add(new Case(where, declared, list, c.extraPropertyOfUnsaidObject(), c.scalarForString()));
                    }
                }
            }
            case ObjectType ot -> {
                @SuppressWarnings("unchecked")
                Map<String, Object> whole = (Map<String, Object>) sample;
                out.add(new Case(where, declared, List.of(), false));
                out.add(new Case(where, declared, "{}", false));
                for (String r : ot.required()) {
                    Map<String, Object> missing = new LinkedHashMap<>(whole);
                    missing.remove(r);
                    out.add(new Case(where, declared, missing, false));
                }
                Map<String, Object> extra = new LinkedHashMap<>(whole);
                extra.put("zzExtra", 1);
                out.add(new Case(where, declared, extra,
                        ot.additionalProperties() == null && !ot.properties().isEmpty()));
                if (depth < 3) {
                    for (var p : ot.properties().entrySet()) {
                        List<Case> inner = new ArrayList<>();
                        values(def, where + "." + p.getKey(), p.getValue(), inner, depth + 1);
                        for (Case c : inner) {
                            Map<String, Object> m = new LinkedHashMap<>(whole);
                            m.put(p.getKey(), c.value());
                            out.add(new Case(where, declared, m, c.extraPropertyOfUnsaidObject(), c.scalarForString()));
                        }
                    }
                }
            }
            default -> { }
        }
    }

    /** A valid value of a type. */
    static Object sample(ApiDefinition def, ParameterType declared, int depth) {
        ParameterType t = def.resolve(declared);
        return switch (t) {
            case StringType st -> {
                if (!st.enumValues().isEmpty()) yield st.enumValues().get(0);
                if (st.format() != null) yield switch (st.format()) {
                    case "uri" -> "https://example.com/a";
                    case "uuid" -> "123e4567-e89b-12d3-a456-426614174000";
                    case "email" -> "max@example.com";
                    case "date-time" -> "2026-12-11T10:15:30Z";
                    case "date" -> "2026-12-11";
                    default -> "x";
                };
                int min = st.minLength() != null ? st.minLength() : 0;
                for (String candidate : List.of("abc", "a1", "x", "abc".repeat(Math.max(1, min))))
                    if (candidate.length() >= min && (st.maxLength() == null || candidate.length() <= st.maxLength())
                            && (st.pattern() == null || Pattern.compile(st.pattern()).matcher(candidate).find()))
                        yield candidate;
                yield "abc";
            }
            case IntegerType it -> !it.enumValues().isEmpty() ? it.enumValues().get(0) : it.minValue() != null ? it.minValue() : 1L;
            case NumberType nt -> !nt.enumValues().isEmpty() ? nt.enumValues().get(0) : nt.minValue() != null ? nt.minValue() : 1.0;
            case BooleanType ignored -> true;
            case ArrayType at -> depth > 3 ? List.of()
                    : Collections.nCopies(at.minItems(), sample(def, at.items(), depth + 1));
            case ObjectType ot -> {
                Map<String, Object> m = new LinkedHashMap<>();
                for (var p : ot.properties().entrySet())
                    if (ot.required().contains(p.getKey()) || depth < 2) m.put(p.getKey(), sample(def, p.getValue(), depth + 1));
                yield m;
            }
            case SecretType ignored -> "secret";
            case BinaryType ignored -> "AAAA";
            case com.calpano.uniapi.model.param.AnyType ignored -> Map.of("any", 1);
            case TypeRef ignored -> throw new AssertionError("resolved");
        };
    }

    static ParameterType typeOf(Parameter p) {
        return switch (p) {
            case SingleParam s -> s.type();
            case PositionalParam pos -> pos.type();
            case ListParam l -> {
                var a = arrayType(l.itemType()).minItems(l.minSize());
                if (l.maxSize() != null) a.maxItems(l.maxSize());
                yield a.build();
            }
            case Flag ignored -> booleanType();
        };
    }

    static List<Operation> allOperations(ApiDefinition def) {
        List<Operation> ops = new ArrayList<>(def.operations());
        for (OperationGroup g : def.groups()) collect(g, ops);
        return ops;
    }

    static void collect(OperationGroup g, List<Operation> into) {
        into.addAll(g.operations());
        g.nested().forEach(n -> collect(n, into));
    }
}
