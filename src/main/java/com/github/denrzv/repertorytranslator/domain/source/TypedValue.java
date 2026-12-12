package com.github.denrzv.repertorytranslator.domain.source;

import java.util.Objects;

/**
 * A source value with its storage class. M1 contracts admit only NULL, INTEGER and TEXT values, so an integer
 * native ID and a text native ID with the same digits stay distinct.
 */
public sealed interface TypedValue permits TypedValue.Null, TypedValue.Int, TypedValue.Text {

    /** The single NULL value. */
    TypedValue NULL = new Null();

    /** Returns an INTEGER value, or NULL when {@code value} is null. */
    static TypedValue of(Long value) {
        return value == null ? NULL : new Int(value);
    }

    /** Returns a TEXT value, or NULL when {@code value} is null. */
    static TypedValue ofText(String value) {
        return value == null ? NULL : new Text(value);
    }

    /** Returns true for the NULL value. */
    default boolean isNull() {
        return this instanceof Null;
    }

    /** Returns the text of a TEXT value, or null for any other value. */
    default String textOrNull() {
        return this instanceof Text(String text) ? text : null;
    }

    /** Returns the number of an INTEGER value, or null for any other value. */
    default Long longOrNull() {
        return this instanceof Int(long number) ? number : null;
    }

    /** SQL NULL, or an absent JSON value. */
    record Null() implements TypedValue {
        @Override
        public String toString() {
            return "null";
        }
    }

    /** A 64-bit signed integer. */
    record Int(long value) implements TypedValue {
        @Override
        public String toString() {
            return Long.toString(value);
        }
    }

    /** Text, kept with its exact code points. */
    record Text(String value) implements TypedValue {
        public Text {
            Objects.requireNonNull(value, "value");
        }

        @Override
        public String toString() {
            return '"' + value + '"';
        }
    }
}
