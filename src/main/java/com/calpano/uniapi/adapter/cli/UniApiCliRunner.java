package com.calpano.uniapi.adapter.cli;

import com.calpano.uniapi.executor.ExecutionOutcome;
import com.calpano.uniapi.executor.IExecutor;
import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.core.OperationGroup;
import com.calpano.uniapi.model.core.OperationResult;
import com.calpano.uniapi.model.core.ResultFormat;
import com.calpano.uniapi.model.Formats;
import com.calpano.uniapi.format.FormatNegotiator;
import com.calpano.uniapi.format.ResultOutput;
import com.calpano.uniapi.format.ResultRenderer;
import com.calpano.uniapi.model.param.ArrayType;
import com.calpano.uniapi.model.param.BlobType;
import com.calpano.uniapi.model.param.BooleanType;
import com.calpano.uniapi.model.param.Flag;
import com.calpano.uniapi.model.param.IntegerType;
import com.calpano.uniapi.model.param.ListParam;
import com.calpano.uniapi.model.param.NumberType;
import com.calpano.uniapi.model.param.ObjectType;
import com.calpano.uniapi.model.param.Parameter;
import com.calpano.uniapi.model.param.ParameterType;
import com.calpano.uniapi.model.param.PositionalParam;
import com.calpano.uniapi.model.param.SecretDelivery;
import com.calpano.uniapi.model.param.SecretType;
import com.calpano.uniapi.model.param.SingleParam;
import com.calpano.uniapi.model.param.StreamInType;
import com.calpano.uniapi.model.param.StreamOutType;
import com.calpano.uniapi.model.param.StringType;
import picocli.AutoComplete;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.IGetter;
import picocli.CommandLine.Model.ISetter;
import picocli.CommandLine.Model.OptionSpec;
import picocli.CommandLine.Model.PositionalParamSpec;

import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import org.jspecify.annotations.Nullable;

public class UniApiCliRunner {

    private final IExecutor executor;
    private final PrintWriter out;
    private final PrintWriter err;
    /** Used to resolve {@code -} (stdin sentinel) for {@link StreamInType} parameters. */
    private final InputStream in;
    /** Whether {@code out} is a terminal: then results are shown for people, else for programs. */
    private final boolean terminal;
    /** Where binary results go; {@code out} is a character stream and would corrupt them. */
    private final @Nullable OutputStream bytesOut;

    /** On {@code System.in}, with {@code out} a terminal when this JVM has a console. */
    public UniApiCliRunner(IExecutor executor, PrintWriter out, PrintWriter err) {
        this(executor, out, err, System.in);
    }

    public UniApiCliRunner(IExecutor executor, PrintWriter out, PrintWriter err, InputStream in) {
        this(executor, out, err, in, System.console() != null, null);
    }

    /**
     * @param terminal whether {@code out} is a terminal; decides the default view of a result, see
     *                 {@link #resultFormatFor}
     * @param bytesOut where binary results go, the stream under {@code out}; without it the CLI
     *                 refuses binary results
     */
    public UniApiCliRunner(IExecutor executor, PrintWriter out, PrintWriter err, InputStream in,
                           boolean terminal, @Nullable OutputStream bytesOut) {
        this.executor = executor;
        this.out = out;
        this.err = err;
        this.in = in;
        this.terminal = terminal;
        this.bytesOut = bytesOut;
    }

    /** A runner on {@code System.in}, {@code System.out} and {@code System.err}, as a {@code main} method wants it. */
    public static UniApiCliRunner forSystem(IExecutor executor) {
        return new UniApiCliRunner(executor, new PrintWriter(System.out, true), new PrintWriter(System.err, true),
                System.in, System.console() != null, System.out);
    }

    public int run(String... args) {
        ApiDefinition def = executor.definition();
        CommandSpec rootSpec = CommandSpec.create();
        rootSpec.name(def.name()).mixinStandardHelpOptions(true);
        rootSpec.version(def.name() + " " + def.version());
        if (def.description() != null) rootSpec.usageMessage().description(def.description());

        addOperationsToSpec(def, rootSpec, def.operations());
        addGroupsToSpec(def, rootSpec, def.groups());

        CommandLine cl = new CommandLine(rootSpec);
        cl.setOut(out);
        cl.setErr(err);

        if (args.length == 1 && "--generate-completion".equals(args[0])) {
            out.println(AutoComplete.bash(def.name(), cl));
            out.flush();
            return 0;
        }

        return cl.execute(args);
    }

    private void addOperationsToSpec(ApiDefinition def, CommandSpec parentSpec, List<Operation> operations) {
        for (Operation op : operations) {
            CommandSpec subSpec = buildSubcommand(def, op);
            parentSpec.addSubcommand(op.name(), new CommandLine(subSpec));
        }
    }

    private void addGroupsToSpec(ApiDefinition def, CommandSpec parentSpec, List<OperationGroup> groups) {
        for (OperationGroup group : groups) {
            CommandSpec groupSpec = CommandSpec.create();
            groupSpec.name(group.name()).mixinStandardHelpOptions(true);
            if (group.description() != null) groupSpec.usageMessage().description(group.description());
            addOperationsToSpec(def, groupSpec, group.operations());
            addGroupsToSpec(def, groupSpec, group.nested());
            parentSpec.addSubcommand(group.name(), new CommandLine(groupSpec));
        }
    }

    private CommandSpec buildSubcommand(ApiDefinition def, Operation op) {
        Map<String, Object> argsMap = new HashMap<>();
        String[] formatName = {null};   // --format or --json; kept apart from the operation's arguments
        CommandSpec[] self = {null};

        Callable<Integer> command = () -> {
            ResultFormat format = null;
            if (op.result() != null) {
                List<ResultFormat> formats = cliFormats(op.result());
                format = formatName[0] == null ? resultFormatFor(op.result())
                        : FormatNegotiator.byName(formatName[0], formats).orElseThrow(() ->
                                new CommandLine.ParameterException(self[0].commandLine(), "Unknown format '"
                                        + formatName[0] + "'; choose one of: " + names(formats)));
                if (terminal && !Formats.isText(format.mediaType()))
                    throw new CommandLine.ParameterException(self[0].commandLine(), "The " + format.name()
                            + " result is binary and would garble the terminal: redirect it to a file (> out."
                            + format.name() + ")");
            }
            ExecutionOutcome outcome = format != null
                    ? executor.execute(op, argsMap, format)
                    : executor.execute(op, argsMap);
            if (outcome instanceof ExecutionOutcome.Failure(OperationError error)) {
                err.println("Error [" + error.code() + "]: " + error.message());
                err.flush();
                return error.resolvedExitCode();
            }
            Object value = ((ExecutionOutcome.Success) outcome).value();
            if (format == null) {
                if (value != null) writeResult(value.toString());
                out.flush();
                return 0;
            }
            ResultOutput output = ResultOutput.of(op, format, value, def,
                    terminal ? ResultRenderer.Audience.TERMINAL : ResultRenderer.Audience.PROGRAM);
            if (output.isText()) {
                writeResult(output.text());
                out.flush();
            } else {
                if (bytesOut == null) {
                    err.println("Error: the " + format.name() + " result is binary, and this CLI writes only text");
                    err.flush();
                    return 1;
                }
                out.flush();
                bytesOut.write(output.bytes());
                bytesOut.flush();
            }
            return 0;
        };

        CommandSpec subSpec = CommandSpec.wrapWithoutInspection(command);
        self[0] = subSpec;
        subSpec.name(op.name()).mixinStandardHelpOptions(true);
        if (op.description() != null) subSpec.usageMessage().description(op.description());

        for (Parameter param : op.params()) {
            if (param instanceof Flag flag) {
                ISetter setter = buildSetter(argsMap, flag.name());
                OptionSpec.Builder builder = OptionSpec.builder("--" + flag.name())
                        .type(Boolean.class)
                        .arity("0")
                        .setter(setter);
                if (flag.shortAlias() != null) builder.names("--" + flag.name(), "-" + flag.shortAlias());
                if (flag.description() != null) builder.description(flag.description());
                subSpec.add(builder.build());

            } else if (param instanceof SingleParam single) {
                ParameterType type = def.resolve(single.type());
                if (type instanceof StreamInType) {
                    OptionSpec.Builder builder = OptionSpec.builder("--" + single.name())
                            .type(String.class)
                            .paramLabel("<file|->")
                            .setter(buildStreamSetter(argsMap, single.name()));
                    String desc = (single.description() != null ? single.description() : def.descriptionOf(single.type()));
                    if (desc == null) desc = "Path to input file, or - to read from stdin";
                    builder.description(desc);
                    subSpec.add(builder.build());
                } else {
                    boolean isPromptSecret = type instanceof SecretType secret
                            && secret.delivery().contains(SecretDelivery.PROMPT);
                    OptionSpec.Builder builder = OptionSpec.builder("--" + single.name())
                            .type(String.class)
                            .paramLabel(isPromptSecret ? "<secret|->" : typeLabel(type))
                            .setter(isPromptSecret
                                    ? buildPasswordSetter(argsMap, single.name())
                                    : buildSetter(argsMap, single.name()));
                    if (single.shortAlias() != null) builder.names("--" + single.name(), "-" + single.shortAlias());
                    String desc = (single.description() != null ? single.description() : def.descriptionOf(single.type()));
                    if (desc != null) builder.description(desc);
                    if (type instanceof StringType st && !st.enumValues().isEmpty()) {
                        builder.completionCandidates(st.enumValues());
                    }
                    subSpec.add(builder.build());
                }

            } else if (param instanceof ListParam listParam) {
                ParameterType itemType = def.resolve(listParam.itemType());
                OptionSpec.Builder builder = OptionSpec.builder("--" + listParam.name())
                        .type(String[].class)
                        .arity("0..*")
                        .paramLabel(typeLabel(itemType))
                        .getter(buildListGetter(argsMap, listParam.name()))
                        .setter(buildListSetter(argsMap, listParam.name()));
                if (listParam.shortAlias() != null) builder.names("--" + listParam.name(), "-" + listParam.shortAlias());
                String desc = (listParam.description() != null ? listParam.description() : def.descriptionOf(listParam.itemType()));
                if (desc != null) builder.description(desc);
                if (itemType instanceof StringType st && !st.enumValues().isEmpty()) {
                    builder.completionCandidates(st.enumValues());
                }
                subSpec.add(builder.build());

            } else if (param instanceof PositionalParam positional) {
                String key = positional.name().isEmpty() ? "#" + positional.index() : positional.name();
                String label = positional.name().isEmpty() ? "arg" + positional.index() : positional.name();
                if (def.resolve(positional.type()) instanceof StreamInType) {
                    PositionalParamSpec.Builder builder = PositionalParamSpec.builder()
                            .paramLabel("<file|->")
                            .index(String.valueOf(positional.index()))
                            .type(String.class)
                            .setter(buildStreamSetter(argsMap, key));
                    String desc = (positional.description() != null ? positional.description() : def.descriptionOf(positional.type()));
                    if (desc != null) builder.description(desc);
                    subSpec.add(builder.build());
                } else {
                    PositionalParamSpec.Builder builder = PositionalParamSpec.builder()
                            .paramLabel("<" + label + ">")
                            .index(String.valueOf(positional.index()))
                            .type(String.class)
                            .setter(buildSetter(argsMap, key));
                    String desc = (positional.description() != null ? positional.description() : def.descriptionOf(positional.type()));
                    if (desc != null) builder.description(desc);
                    subSpec.add(builder.build());
                }
            }
        }

        if (op.result() != null) addFormatOptions(subSpec, op, formatName);
        return subSpec;
    }

    // ── Result formats ────────────────────────────────────────────────────────

    /** The formats the CLI offers: the declared ones, and the text view, which every CLI result has. */
    static List<ResultFormat> cliFormats(OperationResult result) {
        List<ResultFormat> formats = new ArrayList<>(result.formats());
        if (formats.stream().noneMatch(f -> f.name().equals(Formats.TEXT.name())
                || f.mediaType().equals(Formats.TEXT.mediaType())))
            formats.add(Formats.TEXT);
        return formats;
    }

    /**
     * The format without {@code --format}, as {@code gh} and {@code kubectl} choose it: when uni-api
     * renders the default format, the text view, which is aligned for a terminal and tab-separated
     * for a pipe; otherwise the default format the operation produces, a Markdown report say.
     * {@code --json} is how a script asks for JSON.
     */
    private ResultFormat resultFormatFor(OperationResult result) {
        ResultFormat dflt = result.defaultFormat();
        if (dflt.producer() == ResultFormat.Producer.OPERATION) return dflt;
        return cliFormats(result).stream()
                .filter(f -> f.mediaType().equals(Formats.TEXT.mediaType()) || f.name().equals(Formats.TEXT.name()))
                .findFirst().orElse(dflt);
    }

    /**
     * {@code --format <name>} and {@code --json}. An operation parameter of the same name keeps it:
     * then the option is {@code --output-format}, and there is no {@code --json}.
     */
    private void addFormatOptions(CommandSpec spec, Operation op, String[] formatName) {
        List<ResultFormat> formats = cliFormats(op.result());
        if (formats.size() < 2) return;
        boolean formatTaken = op.params().stream().anyMatch(p -> p.name().equals("format"));
        boolean jsonTaken = op.params().stream().anyMatch(p -> p.name().equals("json"));
        String dflt = op.result().defaultFormat().producer() == ResultFormat.Producer.RENDERER
                ? "text (aligned on a terminal, tab-separated in a pipe)" : op.result().defaultFormat().name();
        spec.add(OptionSpec.builder(formatTaken ? "--output-format" : "--format")
                .type(String.class)
                .paramLabel("<format>")
                .completionCandidates(formats.stream().map(ResultFormat::name).toList())
                .description("Result format: " + names(formats) + ". Default: " + dflt + ".")
                .setter(new ISetter() {
                    @Override public <T> T set(T value) { formatName[0] = (String) value; return null; }
                })
                .build());
        if (!jsonTaken && formats.stream().anyMatch(f -> f.name().equals("json"))) {
            spec.add(OptionSpec.builder("--json")
                    .type(Boolean.class)
                    .arity("0")
                    .description("Same as --format json.")
                    .setter(new ISetter() {
                        @Override public <T> T set(T value) {
                            if (Boolean.TRUE.equals(value)) formatName[0] = "json";
                            return null;
                        }
                    })
                    .build());
        }
    }

    private static String names(List<ResultFormat> formats) {
        return String.join(", ", formats.stream().map(ResultFormat::name).toList());
    }

    /**
     * Writes a result, supplying the terminating newline only when the value lacks one.
     *
     * <p>An operation whose result is file content — a rendered document, a generated config — hands
     * back text that already ends with a newline, and {@code println} then writes a second. On a
     * terminal that is invisible. Redirected to a file it is a corrupt copy, and one that shows up
     * only in a byte comparison, which is a bad way to find out.
     */
    private void writeResult(String text) {
        if (text.endsWith("\n")) {
            out.print(text);
        } else {
            out.println(text);
        }
    }

    private static String typeLabel(ParameterType type) {
        return switch (type) {
            case StringType st when !st.enumValues().isEmpty() ->
                    "<" + String.join("|", st.enumValues()) + ">";
            case StringType ignored   -> "<text>";
            case IntegerType ignored  -> "<int>";
            case NumberType ignored   -> "<number>";
            case BooleanType ignored  -> "<bool>";
            case SecretType ignored   -> "<secret>";
            case BlobType ignored     -> "<base64>";
            case StreamInType ignored -> "<file|->";
            case StreamOutType ignored-> "<output>";
            case ArrayType ignored    -> "<item...>";
            case ObjectType ignored   -> "<json>";
            default                   -> "<value>";
        };
    }

    /**
     * Reads the values collected for a {@link ListParam} so far, as the {@code String[]} picocli
     * accumulates in.
     *
     * <p>This is one half of a pair with {@link #buildListSetter} and neither works alone: picocli
     * accumulates a repeated multi-value option by reading what it already has through the getter and
     * writing the merged array back through the setter. An option built with only a setter leaves the
     * getter as picocli's own default binding, which this setter never writes to, so picocli always
     * reads {@code null} as "nothing so far" and {@code --tag a --tag b} silently yields just
     * {@code [b]}.
     */
    private IGetter buildListGetter(Map<String, Object> argsMap, String key) {
        return new IGetter() {
            @Override
            @SuppressWarnings("unchecked")
            public <T> T get() {
                Object value = argsMap.get(key);
                return value == null ? null : (T) ((List<String>) value).toArray(String[]::new);
            }
        };
    }

    /**
     * Stores a {@link ListParam} value as a {@code List<String>} — the same type the REST and MCP
     * adapters put in the map for that parameter, so an {@link IExecutor} reads one type whatever
     * transport called it. The {@code String[]} picocli works in does not leave this class.
     *
     * <p>See {@link #buildListGetter} for why the getter half is required.
     */
    private ISetter buildListSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
            public <T> T set(T value) {
                if (value != null) argsMap.put(key, List.of((String[]) value));
                return value;
            }
        };
    }

    private ISetter buildSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
            public <T> T set(T value) throws Exception {
                if (value != null) argsMap.put(key, value);
                return value;
            }
        };
    }

    /**
     * Setter for {@link SecretType} parameters with {@link SecretDelivery#PROMPT} delivery.
     * Accepts an inline value or {@code "-"} to read from {@link #in}.
     */
    private ISetter buildPasswordSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
            public <T> T set(T value) throws Exception {
                if (value != null) {
                    String raw = value.toString();
                    if ("-".equals(raw)) {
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
     * Setter for {@link StreamInType} parameters. Accepts a file path or {@code "-"} (stdin).
     */
    private ISetter buildStreamSetter(Map<String, Object> argsMap, String key) {
        return new ISetter() {
            @Override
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
