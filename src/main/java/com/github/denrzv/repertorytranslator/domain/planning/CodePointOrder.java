package com.github.denrzv.repertorytranslator.domain.planning;

import com.github.denrzv.repertorytranslator.domain.source.TypedValue;
import java.util.Comparator;

/** Code-point order of texts, and the native-ID order: integers numerically, before all texts. */
public final class CodePointOrder {

    /** Compares texts by Unicode code point, not by UTF-16 code unit. */
    public static final Comparator<String> TEXT = CodePointOrder::compare;

    /** Integers ascending, then texts in code-point order; NULL last. */
    public static final Comparator<TypedValue> NATIVE_ID = CodePointOrder::compareNativeIds;

    private CodePointOrder() {
    }

    public static int compare(String left, String right) {
        int i = 0;
        int j = 0;
        while (i < left.length() && j < right.length()) {
            int a = left.codePointAt(i);
            int b = right.codePointAt(j);
            if (a != b) {
                return Integer.compare(a, b);
            }
            i += Character.charCount(a);
            j += Character.charCount(b);
        }
        return Integer.compare(left.length() - i, right.length() - j);
    }

    private static int compareNativeIds(TypedValue left, TypedValue right) {
        int rank = Integer.compare(rank(left), rank(right));
        if (rank != 0) {
            return rank;
        }
        return switch (left) {
            case TypedValue.Int(long a) -> Long.compare(a, ((TypedValue.Int) right).value());
            case TypedValue.Text(String a) -> compare(a, ((TypedValue.Text) right).value());
            case TypedValue.Null ignored -> 0;
        };
    }

    private static int rank(TypedValue value) {
        return switch (value) {
            case TypedValue.Int ignored -> 0;
            case TypedValue.Text ignored -> 1;
            case TypedValue.Null ignored -> 2;
        };
    }

    /** Renders a native ID as the text a selector compares with: digits for integers, the text itself otherwise. */
    public static String render(TypedValue value) {
        return switch (value) {
            case TypedValue.Int(long number) -> Long.toString(number);
            case TypedValue.Text(String text) -> text;
            case TypedValue.Null ignored -> "";
        };
    }
}
