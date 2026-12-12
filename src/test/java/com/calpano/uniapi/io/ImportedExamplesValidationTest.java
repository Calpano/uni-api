package com.calpano.uniapi.io;

import com.calpano.uniapi.model.HttpPaths;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterBinding;
import com.calpano.uniapi.validation.ArgumentValidator;
import com.calpano.uniapi.validation.Validation;
import com.calpano.uniapi.validation.Violation;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.parser.OpenAPIParser;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.parser.core.models.ParseOptions;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static com.google.common.truth.Truth.assertWithMessage;

/**
 * Argument validation against what published specs say themselves: every parameter {@code example} of the
 * OpenAPI fixtures, checked against the imported model as the native route would deliver it. STRICT's
 * rejections measure what LENIENT must forgive, and are printed (in 2.1.0: 5 of 785, all date-time examples
 * that are not RFC 3339); LENIENT must reject none.
 */
class ImportedExamplesValidationTest {

    static final ObjectMapper JSON = new ObjectMapper();

    record Sample(String spec, String where, Parameter param, Operation op, ApiDefinition def, Object value) {}

    @Test
    void lenientRejectsNoExampleAndStrictsRejectionsAreCounted() throws Exception {
        List<Sample> samples = new ArrayList<>();
        int specs = 0;
        for (Path file : OpenApiFixtures.specs(OpenApiMassRoundTripTest.DIR).sorted().toList()) {
            ApiDefinition def;
            OpenAPI oas;
            try {
                def = OpenApiImporter.fromFile(file, ImportOptions.addMissingPathParameters());
                ParseOptions options = new ParseOptions();
                options.setResolve(true);
                oas = new OpenAPIParser().readLocation(file.toUri().toString(), null, options).getOpenAPI();
            } catch (RuntimeException notImportable) {
                continue;
            }
            if (oas == null || oas.getPaths() == null) continue;
            specs++;
            Map<String, Operation> byRoute = new HashMap<>();
            for (Operation op : all(def))
                if (op.path() != null) byRoute.put(HttpPaths.methodOf(op).name() + " " + op.path(), op);
            for (var path : oas.getPaths().entrySet()) {
                for (var entry : path.getValue().readOperationsMap().entrySet()) {
                    Operation op = byRoute.get(entry.getKey().name() + " " + path.getKey());
                    if (op == null) continue;
                    List<io.swagger.v3.oas.models.parameters.Parameter> params = new ArrayList<>();
                    if (path.getValue().getParameters() != null) params.addAll(path.getValue().getParameters());
                    if (entry.getValue().getParameters() != null) params.addAll(entry.getValue().getParameters());
                    for (var p : params) {
                        Parameter declared = op.params().stream().filter(x -> x.name().equals(p.getName()))
                                .findFirst().orElse(null);
                        if (declared == null) continue;
                        for (Object example : examples(p)) {
                            Object value = plain(example);
                            if (value != null)
                                samples.add(new Sample(file.getFileName().toString(),
                                        op.name() + "." + p.getName(), declared, op, def, value));
                        }
                    }
                }
            }
        }

        int strictRejects = 0;
        Map<String, Integer> strictRules = new java.util.TreeMap<>();
        List<String> lenientRejects = new ArrayList<>();
        for (Sample s : samples) {
            // as the native route delivers it: text unless the parameter is the body
            boolean text = HttpPaths.bindingOf(s.param()) != ParameterBinding.BODY;
            Object value = text ? asText(s) : s.value();
            Map<String, Object> args = Map.of(ArgumentValidator.keyOf(s.param()), value);
            Operation alone = com.calpano.uniapi.model.ModelBuilder.operation(s.op().name()).param(s.param()).build();
            List<Violation> strict = ArgumentValidator.check(s.def(), alone, args, Validation.STRICT, k -> text);
            if (!strict.isEmpty()) {
                strictRejects++;
                for (Violation v : strict) strictRules.merge(v.rule(), 1, Integer::sum);
            }
            List<Violation> lenient = ArgumentValidator.check(s.def(), alone, args, Validation.LENIENT, k -> text);
            if (!lenient.isEmpty()) lenientRejects.add(s.spec() + " " + s.where() + " = " + s.value() + ": " + lenient);
        }
        System.out.println("Imported examples: " + samples.size() + " from " + specs + " specs; STRICT rejects "
                + strictRejects + " " + strictRules + "; LENIENT rejects " + lenientRejects.size());
        assertWithMessage("examples").that(samples.size()).isGreaterThan(500);
        assertWithMessage("LENIENT false rejections").that(lenientRejects).isEmpty();
    }

    /**
     * The example as a text transport delivers it: a repeated query parameter as a list of texts, any
     * other value as its text, JSON for a structured one.
     */
    static Object asText(Sample s) throws Exception {
        boolean many = s.param() instanceof com.calpano.uniapi.model.param.ListParam
                || (s.param() instanceof com.calpano.uniapi.model.param.SingleParam sp
                    && s.def().resolve(sp.type()) instanceof com.calpano.uniapi.model.param.ArrayType);
        if (many && s.value() instanceof List<?> list) {
            List<Object> texts = new ArrayList<>();
            for (Object item : list) texts.add(item instanceof Map || item instanceof List ? JSON.writeValueAsString(item) : String.valueOf(item));
            return texts;
        }
        if (many) return List.of(String.valueOf(s.value()));
        return s.value() instanceof Map || s.value() instanceof List ? JSON.writeValueAsString(s.value()) : String.valueOf(s.value());
    }

    static List<Object> examples(io.swagger.v3.oas.models.parameters.Parameter p) {
        List<Object> out = new ArrayList<>();
        if (p.getExample() != null) out.add(p.getExample());
        if (p.getExamples() != null)
            for (Example e : p.getExamples().values()) if (e != null && e.getValue() != null) out.add(e.getValue());
        if (p.getSchema() != null) {
            if (p.getSchema().getExample() != null) out.add(p.getSchema().getExample());
            if (p.getSchema().getExamples() != null) out.addAll(p.getSchema().getExamples().stream().filter(Objects::nonNull).toList());
        }
        return out;
    }

    /** A JSON value as Java: maps, lists, strings, numbers, booleans; null for what is none (dates). */
    static Object plain(Object example) {
        if (example instanceof JsonNode n) return n.isNull() ? null : JSON.convertValue(n, Object.class);
        if (example instanceof String || example instanceof Number || example instanceof Boolean
                || example instanceof Map || example instanceof List) return example;
        return null;
    }

    static List<Operation> all(ApiDefinition def) {
        List<Operation> ops = new ArrayList<>(def.operations());
        for (OperationGroup g : def.groups()) collect(g, ops);
        return ops;
    }

    static void collect(OperationGroup g, List<Operation> into) {
        into.addAll(g.operations());
        g.nested().forEach(n -> collect(n, into));
    }
}
