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
import com.calpano.uniapi.model.param.Single;
import picocli.CommandLine;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Model.ISetter;
import picocli.CommandLine.Model.OptionSpec;
import picocli.CommandLine.Model.PositionalParamSpec;

import java.io.PrintWriter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class UniApiCliRunner {

    private final IExecutor executor;
    private final PrintWriter out;
    private final PrintWriter err;

    public UniApiCliRunner(IExecutor executor, PrintWriter out, PrintWriter err) {
        this.executor = executor;
        this.out = out;
        this.err = err;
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
                ISetter setter = buildSetter(argsMap, single.name());
                OptionSpec.Builder builder = OptionSpec.builder("--" + single.name())
                        .type(String.class)
                        .setter(setter);
                single.shortAlias().ifPresent(alias -> builder.names("--" + single.name(), "-" + alias));
                subSpec.add(builder.build());

            } else if (param instanceof ListParam listParam) {
                ISetter setter = buildSetter(argsMap, listParam.name());
                OptionSpec.Builder builder = OptionSpec.builder("--" + listParam.name())
                        .type(String[].class)
                        .arity("0..*")
                        .setter(setter);
                listParam.shortAlias().ifPresent(alias -> builder.names("--" + listParam.name(), "-" + alias));
                subSpec.add(builder.build());

            } else if (param instanceof Positional positional) {
                String key = positional.name().isEmpty()
                        ? "#" + positional.position()
                        : positional.name();
                ISetter setter = buildSetter(argsMap, key);
                subSpec.add(PositionalParamSpec.builder()
                        .paramLabel(positional.name().isEmpty() ? "#" + positional.position() : positional.name())
                        .index(String.valueOf(positional.position()))
                        .type(String.class)
                        .setter(setter)
                        .build());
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
}
