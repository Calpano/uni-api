package com.calpano.uniapi.validation;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * The arguments of a call as {@link Arguments#prepare} hands them on: an ordinary {@code Map}, which also knows
 * which keys it filled in from a declared default rather than from the caller ({@link #defaulted()}). An executor
 * that must tell "the user asked for 5" from "5 because nothing was given" reads it with
 * {@link Arguments#given(Map)} or {@link Arguments#isDefaulted(Map, String)}; one that does not need to never
 * sees the difference.
 *
 * <p>{@link TextArguments} is one, too. A wrapping executor that copies the arguments keeps the mark with
 * {@link #copyOf(Map)} (or {@link TextArguments#of(Map)}); a plain {@code new HashMap<>(args)} drops it, and then
 * every key counts as given.
 */
public class ArgumentMap extends LinkedHashMap<String, Object> {

    private final Set<String> defaulted = new LinkedHashSet<>();

    public ArgumentMap() {
        super();
    }

    /** A copy of {@code args}, with its defaulted keys where it is an {@code ArgumentMap}. */
    public ArgumentMap(Map<String, ?> args) {
        super(args);
        if (args instanceof ArgumentMap marked) defaulted.addAll(marked.defaulted);
    }

    /**
     * A copy of {@code args} that keeps the defaulted keys, as {@link #ArgumentMap(Map)}, and its kind: the copy of
     * a {@link TextArguments} is a {@code TextArguments}, so that a wrapping executor does not lose the mark that
     * the arguments came as text.
     */
    public static ArgumentMap copyOf(Map<String, ?> args) {
        return args instanceof TextArguments ? new TextArguments(args) : new ArgumentMap(args);
    }

    /**
     * The keys filled in from a declared default, still present with that value; an unmodifiable view. A key
     * that is put again or removed no longer counts as defaulted.
     */
    public Set<String> defaulted() {
        defaulted.retainAll(keySet());
        return java.util.Collections.unmodifiableSet(defaulted);
    }

    /** Puts a default: the value, marked as not given by the caller. */
    void putDefault(String key, Object value) {
        super.put(key, value);
        defaulted.add(key);
    }

    /** Marks these keys as defaulted, where present. */
    void markDefaulted(Collection<String> keys) {
        for (String k : keys) if (containsKey(k)) defaulted.add(k);
    }

    @Override
    public Object put(String key, Object value) {
        defaulted.remove(key);
        return super.put(key, value);
    }

    @Override
    public void putAll(Map<? extends String, ?> m) {
        defaulted.removeAll(m.keySet());
        super.putAll(m);
    }
}
