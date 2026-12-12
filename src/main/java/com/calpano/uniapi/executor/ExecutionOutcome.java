package com.calpano.uniapi.executor;

import com.calpano.uniapi.model.StandardErrors;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.validation.ArgumentErrors;
import com.calpano.uniapi.validation.Violation;

import java.util.List;

/**
 * Sealed return type of {@link IExecutor#execute}: either a successful value or an error.
 *
 * <p>{@code value} in {@link Success} is the raw Java object produced by the operation
 * (String, Number, Map, List, …). Callers cast or inspect it according to the
 * {@link com.calpano.uniapi.model.core.OperationResult#type()} declared in the definition.
 */
public sealed interface ExecutionOutcome permits ExecutionOutcome.Success, ExecutionOutcome.Failure {

    record Success(Object value) implements ExecutionOutcome {}

    record Failure(OperationError error) implements ExecutionOutcome {}

    /**
     * A failure with {@link StandardErrors#BAD_ARGUMENT}: the arguments are wrong in a way the declaration
     * cannot express, such as "from must be before to". Validation reports what the declaration says before
     * the executor runs; this is for the rest. Answered as validation answers: 400, exit code 2, unless the
     * API declares {@code BAD_ARGUMENT} otherwise. See {@code doc/features/api-wide-errors.adoc}.
     */
    static Failure badArgument(String message) {
        return new Failure(StandardErrors.badArgument(message));
    }

    /**
     * {@link #badArgument(String)} about one parameter: the message names it, {@code to: must be after from},
     * and REST lists it in {@code details}, as for a violation the validator finds. {@code {to} must be after from}
     * names it in its place instead ({@link Violation#placeholder}).
     */
    static Failure badArgument(String parameter, String message) {
        return new Failure(new ArgumentErrors(List.of(new Violation(parameter, parameter, "invalid", message))));
    }

    /**
     * {@link #badArgument(String)} about several parameters, each named as the transport names it. Where the
     * message has {@link Violation#PARAMETERS}, the names go there: {@code badArgument(List.of("other", "rev",
     * "model"), "Compare with one of {parameters}")} reads {@code Compare with one of --other, --rev or --model}
     * on the CLI and {@code Compare with one of other, rev or model} on REST and MCP. {@link Violation#PARAMETERS_AND}
     * joins them with "and" ({@code {parameters:and} are required}: {@code --name and --pointer are required}), and
     * {@link Violation#placeholder} names one in its place ({@code {cardLevels} must not be more than {levels}}).
     * Without a placeholder they come first: {@code --from or --to: give only one}. REST lists the violation in
     * {@code details} with all of them under {@code parameters}, and the message with its placeholders under
     * {@code messageTemplate}.
     */
    static Failure badArgument(List<String> parameters, String message) {
        return new Failure(new ArgumentErrors(List.of(Violation.about(parameters, "invalid", message))));
    }
}
