package com.calpano.uniapi.validation;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * The items of one text value of a list that {@code split()}s, as every transport reads them: the CLI ({@code --prio
 * "A, B"}), a query parameter, header or cookie, and the "send an array" hint for a lone JSON string. Decided
 * 2026-12-12 (round-24 feedback):
 * <ul>
 *   <li>each item is trimmed: {@code -H "java, dir"} hides {@code java} and {@code dir} (was {@code " dir"}, which
 *       no type is), {@code --prio "A, B"} is {@code [A, B]} (was {@code must be one of A, B; got " B"}). Safe where a
 *       list declares {@code split}: its items are words or values a person types after a separator, and none had
 *       been found to start or end with a space on purpose;</li>
 *   <li>empty items at the end are dropped, so that a trailing separator ({@code A,}) is accepted, as the CLI's
 *       parser (picocli) did; an empty item before another one ({@code ,A}, {@code A,,B}) stays, and the item type
 *       judges it, at its index since round 25 ({@code prio[0]: must be one of A, B; got an empty item});</li>
 *   <li>a value that is not empty but has no item ({@code ","}, {@code ",,"}, {@code " "}) is refused, {@code has no
 *       item, got ","}, where it was an empty list that did nothing; the empty value itself ({@code --prio=}) is one
 *       empty item, judged by the item type, as before.</li>
 * </ul>
 */
public final class SplitItems {

    private SplitItems() {}

    /**
     * The items of {@code value} split at {@code separator}, trimmed, without empty items at the end; empty where the
     * value has no item ({@link #hasNoItem}); {@code [""]} for the empty value.
     */
    public static List<String> of(String value, String separator) {
        if (value.isEmpty() || separator.isEmpty()) return new ArrayList<>(List.of(value.strip()));
        List<String> items = new ArrayList<>();
        for (String item : value.split(Pattern.quote(separator), -1)) items.add(item.strip());
        while (!items.isEmpty() && items.getLast().isEmpty()) items.removeLast();
        return items;
    }

    /** Whether {@code value} is not empty and yet has no item: {@code ","}, {@code ", ,"}, {@code " "}. */
    public static boolean hasNoItem(@Nullable String value, @Nullable String separator) {
        return value != null && !value.isEmpty() && separator != null && !separator.isEmpty()
                && of(value, separator).isEmpty();
    }

    /** What a value without an item is told: {@code has no item, got ","}; without the value for a secret. */
    public static String noItemMessage(String value, boolean secret) {
        return "has no item" + (secret ? "" : ", got " + ArgumentValidator.show(value));
    }
}
