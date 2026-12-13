package com.github.denrzv.repertorytranslator.domain.estimate;

import java.util.EnumSet;
import java.util.Set;

/** A code-point component of a request input. */
public enum Component {
    SOURCE,
    CONTEXT,
    GLOSSARY,
    HINTS,
    CANDIDATE;

    /** The input components of a role. */
    public static Set<Component> inputsOf(RoleName role) {
        return switch (role) {
            case TRANSLATION -> EnumSet.of(SOURCE, CONTEXT, GLOSSARY, HINTS);
            case VERIFICATION -> EnumSet.of(SOURCE, CONTEXT, GLOSSARY, CANDIDATE);
            case REPAIR -> EnumSet.allOf(Component.class);
        };
    }
}
