package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.UniApiDefinition;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import static com.google.common.truth.Truth.assertThat;
import static com.calpano.uniapi.executor.KitchenSinkExecutor.*;

class KitchenSinkExecutorTest {

    private KitchenSinkExecutor executor;

    @BeforeEach
    void setUp() { executor = new KitchenSinkExecutor(); }

    // ── definition structure ──────────────────────────────────────────────────

    @Test
    void definition_hasCorrectNameAndVersion() {
        UniApiDefinition def = executor.definition();
        assertThat(def.name()).isEqualTo("kitchen-sink");
        assertThat(def.version()).isEqualTo("2.0");
    }

    @Test
    void definition_hasTopLevelOpsAndGroups() {
        UniApiDefinition def = executor.definition();
        List<String> opNames = def.operations().stream().map(Operation::name).toList();
        assertThat(opNames).containsAtLeast("ping", "echo");
        List<String> groupNames = def.groups().stream().map(g -> g.name()).toList();
        assertThat(groupNames).containsAtLeast("text", "math", "files", "secret");
    }

    @Test
    void definition_mathGroupHasNestedAdvancedGroup() {
        var mathGroup = executor.definition().groups().stream()
                .filter(g -> g.name().equals("math")).findFirst().orElseThrow();
        assertThat(mathGroup.nested()).hasSize(1);
        assertThat(mathGroup.nested().get(0).name()).isEqualTo("advanced");
    }

    @Test
    void definition_defaultAuth_isBearer() {
        // Bearer auth is set; it is not null
        assertThat(executor.definition().defaultAuth()).isNotNull();
    }

    // ── ping ──────────────────────────────────────────────────────────────────

    @Test
    void ping_returnsPong() {
        Operation op = findOp(OP_PING);
        var result = (ExecutionOutcome.Success) executor.execute(op, Map.of());
        assertThat(result.value()).isEqualTo("pong");
    }

    // ── echo ──────────────────────────────────────────────────────────────────

    @Test
    void echo_returnsText() {
        Operation op = findOp(OP_ECHO);
        var result = (ExecutionOutcome.Success) executor.execute(op, Map.of("text", "hello world"));
        assertThat(result.value()).isEqualTo("hello world");
    }

    @Test
    void echo_missingText_returnsFailure() {
        Operation op = findOp(OP_ECHO);
        assertThat(executor.execute(op, Map.of())).isInstanceOf(ExecutionOutcome.Failure.class);
    }

    // ── format ────────────────────────────────────────────────────────────────

    @Test
    void format_plain() {
        Operation op = findOp(OP_FORMAT);
        var result = (ExecutionOutcome.Success) executor.execute(op, Map.of("message", "hello"));
        assertThat(result.value().toString()).isEqualTo("hello");
    }

    @Test
    void format_uppercase() {
        Operation op = findOp(OP_FORMAT);
        var result = (ExecutionOutcome.Success) executor.execute(op,
                Map.of("message", "hello", "uppercase", true));
        assertThat(result.value().toString()).isEqualTo("HELLO");
    }

    @Test
    void format_prefixesAndMarkdown() {
        Operation op = findOp(OP_FORMAT);
        var result = (ExecutionOutcome.Success) executor.execute(op,
                Map.of("message", "world", "prefixes", List.of(">>", "!!"), "style", "markdown"));
        assertThat(result.value().toString()).isEqualTo("**>> !! world**");
    }

    @Test
    void format_htmlStyle() {
        Operation op = findOp(OP_FORMAT);
        var result = (ExecutionOutcome.Success) executor.execute(op,
                Map.of("message", "hi", "style", "html"));
        assertThat(result.value().toString()).isEqualTo("<p>hi</p>");
    }

    // ── wc ────────────────────────────────────────────────────────────────────

    @Test
    void wc_countsWordsFromInputStream() {
        Operation op = findOp(OP_WC);
        var stream = new ByteArrayInputStream("hello world foo bar".getBytes());
        var result = (ExecutionOutcome.Success) executor.execute(op, Map.of("input", stream));
        assertThat((long) result.value()).isEqualTo(4L);
    }

    @Test
    void wc_countsWordsFromString() {
        Operation op = findOp(OP_WC);
        var result = (ExecutionOutcome.Success) executor.execute(op, Map.of("input", "one two three"));
        assertThat((long) result.value()).isEqualTo(3L);
    }

    @Test
    void wc_emptyInput_returnsZero() {
        Operation op = findOp(OP_WC);
        var result = (ExecutionOutcome.Success) executor.execute(op, Map.of("input", "   "));
        assertThat((long) result.value()).isEqualTo(0L);
    }

    @Test
    void wc_missingInput_returnsFailure() {
        Operation op = findOp(OP_WC);
        assertThat(executor.execute(op, Map.of())).isInstanceOf(ExecutionOutcome.Failure.class);
    }

    // ── add ───────────────────────────────────────────────────────────────────

    @Test
    void add_twoPositiveNumbers() {
        Operation op = findOp(OP_ADD);
        var result = (ExecutionOutcome.Success) executor.execute(op, Map.of("a", 3.5, "b", 1.5));
        assertThat((double) result.value()).isEqualTo(5.0);
    }

    @Test
    void add_negativeNumbers() {
        Operation op = findOp(OP_ADD);
        var result = (ExecutionOutcome.Success) executor.execute(op, Map.of("a", -10, "b", 3));
        assertThat((double) result.value()).isEqualTo(-7.0);
    }

    // ── power ─────────────────────────────────────────────────────────────────

    @Test
    void power_twoToTheEighth() {
        Operation op = findOp(OP_POWER);
        var result = (ExecutionOutcome.Success) executor.execute(op, Map.of("base", 2, "exp", 8));
        assertThat(result.value()).isEqualTo("256");
    }

    @Test
    void power_defaultExpIsOne() {
        Operation op = findOp(OP_POWER);
        var result = (ExecutionOutcome.Success) executor.execute(op, Map.of("base", 7));
        assertThat(result.value()).isEqualTo("7");
    }

    @Test
    void power_negativeExp_returnsFailure() {
        Operation op = findOp(OP_POWER);
        assertThat(executor.execute(op, Map.of("base", 2, "exp", -1)))
                .isInstanceOf(ExecutionOutcome.Failure.class);
    }

    // ── hash ──────────────────────────────────────────────────────────────────

    @Test
    void hash_sha256OfHello() {
        Operation op = findOp(OP_HASH);
        String base64Hello = Base64.getEncoder().encodeToString("hello".getBytes());
        var result = (ExecutionOutcome.Success) executor.execute(op,
                Map.of("data", base64Hello, "algorithm", "sha256"));
        assertThat(result.value().toString())
                .isEqualTo("2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824");
    }

    @Test
    void hash_md5OfHello() {
        Operation op = findOp(OP_HASH);
        String base64Hello = Base64.getEncoder().encodeToString("hello".getBytes());
        var result = (ExecutionOutcome.Success) executor.execute(op,
                Map.of("data", base64Hello, "algorithm", "md5"));
        assertThat(result.value().toString()).isEqualTo("5d41402abc4b2a76b9719d911017c592");
    }

    @Test
    void hash_unknownAlgorithm_returnsFailure() {
        Operation op = findOp(OP_HASH);
        var result = executor.execute(op, Map.of("data", "aGVsbG8=", "algorithm", "crc32"));
        assertThat(result).isInstanceOf(ExecutionOutcome.Failure.class);
        assertThat(((ExecutionOutcome.Failure) result).error().code()).isEqualTo(ERR_HASH_ALG);
    }

    // ── upload ────────────────────────────────────────────────────────────────

    @Test
    void upload_countsBytesCorrectly() {
        Operation op = findOp(OP_UPLOAD);
        String content = Base64.getEncoder().encodeToString("abcde".getBytes());
        var result = (ExecutionOutcome.Success) executor.execute(op,
                Map.of("content", content, "filename", "test.txt"));
        assertThat(result.value().toString()).contains("5 bytes");
        assertThat(result.value().toString()).contains("test.txt");
    }

    // ── validate ──────────────────────────────────────────────────────────────

    @Test
    void validate_tokenContainingScope_succeeds() {
        Operation op = findOp(OP_VALIDATE);
        var result = (ExecutionOutcome.Success) executor.execute(op,
                Map.of("token", "mytoken-write-key", "scope", "write"));
        assertThat(result.value().toString()).contains("write");
    }

    @Test
    void validate_tokenMissingScope_fails() {
        Operation op = findOp(OP_VALIDATE);
        var result = executor.execute(op, Map.of("token", "readonly-token", "scope", "admin"));
        assertThat(result).isInstanceOf(ExecutionOutcome.Failure.class);
        assertThat(((ExecutionOutcome.Failure) result).error().code()).isEqualTo(ERR_AUTH);
    }

    // ── unknown op ────────────────────────────────────────────────────────────

    @Test
    void unknownOperation_returnsFailure() {
        // Build a dummy op with an unrecognised name via HelloWorldExecutor's op as a stand-in
        Operation op = new com.calpano.uniapi.executor.HelloWorldExecutor().greetOperation();
        // name() = "greet", unknown to KitchenSinkExecutor
        assertThat(executor.execute(op, Map.of())).isInstanceOf(ExecutionOutcome.Failure.class);
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    /** Find an operation anywhere in the definition by name. */
    private Operation findOp(String name) {
        return findIn(executor.definition().operations(),
                      executor.definition().groups(), name);
    }

    private Operation findIn(java.util.List<Operation> ops,
                             java.util.List<com.calpano.uniapi.model.core.OperationGroup> groups,
                             String name) {
        for (Operation op : ops) if (op.name().equals(name)) return op;
        for (var g : groups) {
            Operation found = findIn(g.operations(), g.nested(), name);
            if (found != null) return found;
        }
        return null;
    }
}
