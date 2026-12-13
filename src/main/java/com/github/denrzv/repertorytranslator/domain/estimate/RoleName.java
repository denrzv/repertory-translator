package com.github.denrzv.repertorytranslator.domain.estimate;

import java.util.Locale;

/** A priced role. */
public enum RoleName {
    TRANSLATION,
    VERIFICATION,
    REPAIR;

    /** The profile field name, such as {@code translation}. */
    public String fieldName() {
        return name().toLowerCase(Locale.ROOT);
    }
}
