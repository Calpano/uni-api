package com.calpano.uniapi.model;

import com.calpano.uniapi.model.core.ApiDefinition;
import com.calpano.uniapi.model.core.Operation;
import com.calpano.uniapi.model.core.OperationError;
import com.calpano.uniapi.model.impl.core.OperationErrorImpl;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The lookup behind {@link ApiDefinition#errorsOf}, {@link ApiDefinition#errorOf} and
 * {@link ApiDefinition#resolveError}: an operation's own errors, then the API's, then
 * {@link StandardErrors}. The first level that declares a code wins; what it leaves null
 * ({@code httpStatus}, {@code exitCode}, {@code category}) comes from the levels below.
 * See {@code doc/features/api-wide-errors.adoc}.
 */
public final class ErrorLookup {

    private ErrorLookup() {}

    /**
     * The levels in lookup order: the operation's errors (if any), the API's but those the operation leaves
     * out ({@link Operation#withoutErrors()}), the standard ones.
     */
    public static List<List<OperationError>> levels(ApiDefinition def, @Nullable Operation op) {
        return levels(def, op, List.of(), List.of());
    }

    /**
     * The levels in lookup order, with the errors an executor adds on the client side ({@code client}, see
     * {@link com.calpano.uniapi.executor.IExecutor#clientErrors()}) between the API's and the standard ones,
     * and without the standard errors it {@code replaced}.
     */
    public static List<List<OperationError>> levels(ApiDefinition def, @Nullable Operation op,
                                                    List<OperationError> client, Collection<String> replaced) {
        List<List<OperationError>> levels = new ArrayList<>(4);
        if (op != null) levels.add(op.errors());
        if (op == null || op.withoutErrors().isEmpty()) levels.add(def.errors());
        else levels.add(def.errors().stream().filter(e -> !op.leavesOut(e.code())).toList());
        if (!client.isEmpty()) levels.add(client);
        levels.add(replaced.isEmpty() ? StandardErrors.ALL
                : StandardErrors.ALL.stream().filter(e -> !replaced.contains(e.code())).toList());
        return levels;
    }

    /** One error per code: the operation's, then the API's, then the standard ones. */
    public static List<OperationError> errorsOf(ApiDefinition def, @Nullable Operation op) {
        return errorsOf(levels(def, op));
    }

    /** One error per code, the first level that declares it winning. */
    public static List<OperationError> errorsOf(List<List<OperationError>> levels) {
        Map<String, OperationError> byCode = new LinkedHashMap<>();
        for (List<OperationError> level : levels)
            for (OperationError e : level)
                byCode.merge(e.code(), e, ErrorLookup::fill);
        return List.copyOf(byCode.values());
    }

    /** The error declared for this code where the operation can see it, or null. */
    public static @Nullable OperationError errorOf(ApiDefinition def, @Nullable Operation op, String code) {
        return errorOf(levels(def, op), code);
    }

    /** The error declared for this code on these levels, or null. */
    public static @Nullable OperationError errorOf(List<List<OperationError>> levels, String code) {
        OperationError found = null;
        for (List<OperationError> level : levels)
            for (OperationError e : level)
                if (e.code().equals(code)) found = found == null ? e : fill(found, e);
        return found;
    }

    /** The raised error, with what it leaves null taken from the declaration of its code. */
    public static OperationError resolve(ApiDefinition def, @Nullable Operation op, OperationError raised) {
        return resolve(levels(def, op), raised);
    }

    /** The raised error, with what it leaves null taken from the declaration of its code on these levels. */
    public static OperationError resolve(List<List<OperationError>> levels, OperationError raised) {
        OperationError declared = errorOf(levels, raised.code());
        return declared == null ? raised : fill(raised, declared);
    }

    /**
     * The declared error for a failure that has only an HTTP status: level by level, the first level with
     * any error of that status decides, if it has exactly one. The standard errors are matched by code
     * only, never by status: a remote 404 is not {@code UNKNOWN_OPERATION}.
     */
    public static @Nullable OperationError byStatus(ApiDefinition def, @Nullable Operation op, int status) {
        List<List<OperationError>> levels = levels(def, op);
        for (List<OperationError> level : levels.subList(0, levels.size() - 1)) {
            List<OperationError> matching = new ArrayList<>();
            for (OperationError e : level) {
                OperationError effective = errorOf(def, op, e.code());
                if (effective != null && effective.resolvedHttpStatus() == status) matching.add(effective);
            }
            if (!matching.isEmpty()) return matching.size() == 1 ? matching.get(0) : null;
        }
        return null;
    }

    /** {@code over}, with the fields it leaves null taken from {@code under}; {@code over} itself if none. */
    public static OperationError fill(OperationError over, OperationError under) {
        if (over.httpStatus() != null && over.exitCode() != null && over.category() != null) return over;
        if (under.httpStatus() == null && under.exitCode() == null && under.category() == null) return over;
        return new OperationErrorImpl(over.code(), over.message(),
                over.httpStatus() != null ? over.httpStatus() : under.httpStatus(),
                over.exitCode() != null ? over.exitCode() : under.exitCode(),
                over.category() != null ? over.category() : under.category());
    }

    /**
     * Checks one level of declarations, the API's or an operation's: no code twice, and no standard
     * code with another HTTP status.
     *
     * @param where for the message, such as {@code "API 'x'"} or {@code "Operation 'y'"}
     * @throws IllegalArgumentException for the first violation
     */
    public static void checkLevel(String where, List<OperationError> errors) {
        Set<String> seen = new java.util.HashSet<>();
        for (OperationError e : errors) {
            if (!seen.add(e.code()))
                throw new IllegalArgumentException(where + " declares error " + e.code() + " twice");
            OperationError standard = StandardErrors.byCode(e.code());
            if (standard != null && (e.httpStatus() != null || e.category() != null)
                    && e.resolvedHttpStatus() != standard.resolvedHttpStatus())
                throw new IllegalArgumentException(where + " declares the standard error " + e.code()
                        + " with HTTP status " + e.resolvedHttpStatus() + "; it is always "
                        + standard.resolvedHttpStatus() + ", only its exit code and message may change");
        }
    }
}
