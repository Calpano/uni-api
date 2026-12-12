package com.calpano.uniapi.validation;

import java.util.ArrayList;
import java.util.List;

/**
 * The list {@link Arguments#prepare} makes of a single value sent where a list or array that
 * {@code acceptSingle()} is declared: an ordinary one-item {@code List} for the executor, which tells the
 * validator to report a violation of the item where the value was sent ({@code status: …}), not at an index
 * the caller never wrote ({@code status[0]: …}).
 */
final class SingleValueList extends ArrayList<Object> {

    SingleValueList(List<Object> items) {
        super(items);
    }
}
