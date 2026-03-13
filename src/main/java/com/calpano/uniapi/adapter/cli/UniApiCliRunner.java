package com.calpano.uniapi.adapter.cli;

import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.core.UniApiDefinition;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.NamedParameter;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.Positional;
import com.calpano.uniapi.model.param.SecretDelivery;
import com.calpano.uniapi.model.param.SecretType;
import com.calpano.uniapi.model.param.Single;
import com.calpano.uniapi.model.param.StreamIn;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.ISetter;
import picocli.CommandLine.Model.OptionSpec;
import picocli.CommandLine.Model.PositionalParamSpec;

import java.io.FileInputStream;
import java.io.InputStream;
import java.io.PrintWriter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class UniApiCliRunner {

    private final IExecutor executor;
    private final PrintWriter out;
    private final PrintWriter err;
    /** Used to resolve {@code -} (stdin sentinel) for {@link StreamIn} parameters. */
    private final InputStream in;

    public UniApiCliRunner(IExecutor executor, PrintWriter out, PrintWriter err) {
        this(executor, out, err, System.in);
    }

    public UniApiCliRunner(IExecutor executor, PrintWriter out, PrintWriter err, InputStream in) {
        this.executor = executor;
        this.out = out;
        this.err = err;
        this.in = in;
    }

    public int run(String... args) {
        UniApiDefinition def = executor.definition();
        CommandSpec rootSpec = CommandSpec.create();
        rootSpec.name(def.name()).mixinStandardHelpOptions(true);

        addOperationsToSpec(rootSpec, def.operations());
        addGroupsToSpec(rootSpec, def.groups());

        CommandLine cl = new CommandLine(rootSpec);
        cl.setOut(out);
        cl.setErr(err);
        return cl.execute(args);
    }

    private void addOperationsToSpec(CommandSpec parentSpec, List<Operation> operations) {
        for (Operation op : operations) {
            CommandSpec subSpec = buildSubcommand(op);
            parentSpec.addSubcommand(op.name(), new CommandLine(subSpec));
        }
    }

    private void addGroupsToSpec(CommandSpec parentSpec, List<OperationGroup> groups) {
        for (OperationGroup group : groups) {
            CommandSpec groupSpec = CommandSpec.create();
            groupSpec.name(group.name()).mixinStandardHelpOptions(true);
            addOperationsToSpec(groupSpec, group.operations());
            addGroupsToSpec(groupSpec, group.nested());
            parentSpec.addSubcommand(group.name(), new CommandLine(groupSpec));
        }
    }

    private CommandSpec buildSubcommand(Operation op) {
        Map<String, Object> argsMap = new HashMap<>();

        Runnable runnable = () -> {
            ExecutionOutcome outcome = executor.execute(op, argsMap);
            if (outcome instanceof ExecutionOutcome.Success success) {
                out.println(success.value().toString());
                out.flush();
            } else if (outcome instanceof ExecutionOutcome.Failure failure) {
                OperationError error = failure.error();
                err.println("Error [" + error.code() + "]: " + error.message());
                err.flush();
            }
        };

        CommandSpec subSpec = CommandSpec.wrapWithoutInspection(runnable);
        subSpec.name(op.name()).mixinStandardHelpOptions(true);

        for (Parameter param : op.parameters()) {
            if (param instanceof Flag flag) {
                ISetter setter = buildSetter(argsMap, flag.name());
                OptionSpec.Builder builder = OptionSpec.builder("--" + flag.name())
                        .type(Boolean.class)
                        .arity("0")
                        .setter(setter);
                flag.shortAlias().ifPresent(alias -> builder.names("--" + flag.name(), "-" + alias));
                subSpec.add(builder.build());

            } else if (param instanceof Single single) {
                if (single.type() instanceof StreamIn) {
                    // Accept a file path or "-" for stdin; resolve to InputStream in the setter.
                    subSpec.add(OptionSpec.builder("--" + single.name())
                            .type(String.class)
                            .paramLabel("<file|->")
                            .description("Path to input file, or - to read from stdin")
                            .setter(buildStreamSetter(argsMap, single.name()))
                            .build());
                } else {
                    boolean isPromptSecret = single.type() instanceof SecretType secret
                            && secret.delivery().contains(SecretDelivery.PROMPT);
                    OptionSpec.Builder builder = OptionSpec.builder("--" + single.name())
                            .type(String.class)
                            .setter(isPromptSecret
                                    ? buildPasswordSetter(argsMap, single.name())
                                    : buildSetter(argsMap, single.name()));
                    if (isPromptSecret) {
                        builder.paramLabel("<value|->")
                               .description("Secret value, or - to read masked from stdin");
                    }
                    single.shortAlias().ifPresent(alias ->
                            builder.names("--" + single.name(), "-" + alias));
                    subSpec.add(builder.build());
                }

            } else if (param instanceof ListParam listParam) {
                ISetter setter = buildSetter(argsMap, listParam.name());
                OptionSpec.Builder builder = OptionSpec.builder("--" + listParam.name())
                        .type(String[].class)
                        .arity("0..*")
                        .setter(setter);
                listParam.shortAlias().ifPresent(alias ->
                        builder.names("--" + listParam.name(), "-" + alias));
                subSpec.add(builder.build());

            } else if (param instanceof Positional positional) {
                String key = positional.name().isEmpty()
                        ? "#" + positional.position()
                        : positional.name();
                if (positional.type() instanceof StreamIn) {
                    subSpec.add(PositionalParamSpec.builder()
                            .paramLabel("<file|->")
                            .index(String.valueOf(positional.position()))
                            .type(String.class)
                            .setter(buildStreamSetter(argsMap, key))
                            .build());
                } else {
                    subSpec.add(PositionalParamSpec.builder()
                            .paramLabel(positional.name().isEmpty() ? "#" + positional.position() : positional.name())
                            .index(String.valueOf(positional.position()))
                            .type(String.class)
                            .setter(buildSetter(argsMap, key))
                            .build());
                }
            }
        }

        return subSpec;
    }

    private ISetter buildSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T set(T value) throws Exception {
                if (value != null) argsMap.put(key, value);
                return value;
            }
        };
    }

    /**
     * Setter for {@link SecretType} parameters with {@link SecretDelivery#PROMPT} delivery.
     * Accepts an inline value or {@code "-"} to read from {@link #in}.
     * When reading from a real terminal {@code in} should be the raw stdin, and the caller
     * is responsible for disabling echo (e.g. via {@code stty -echo}).  In tests, pass a
     * {@link java.io.ByteArrayInputStream} containing the secret followed by a newline.
     */
    private ISetter buildPasswordSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T set(T value) throws Exception {
                if (value != null) {
                    String raw = value.toString();
                    if ("-".equals(raw)) {
                        // Read one line from the injected stream (terminal echo disabled externally).
                        String secret = new java.io.BufferedReader(
                                new java.io.InputStreamReader(in)).readLine();
                        if (secret != null) argsMap.put(key, secret);
                    } else {
                        argsMap.put(key, raw);
                    }
                }
                return value;
            }
        };
    }

    /**
     * Setter for {@link StreamIn} parameters. Accepts a file path or {@code "-"} (stdin).
     * Resolves the string to an {@link InputStream} stored in {@code argsMap}.
     */
    private ISetter buildStreamSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T set(T value) throws Exception {
                if (value != null) {
                    String path = value.toString();
                    InputStream stream = "-".equals(path) ? in : new FileInputStream(path);
                    argsMap.put(key, stream);
                }
                return value;
            }
        };
    }
}
