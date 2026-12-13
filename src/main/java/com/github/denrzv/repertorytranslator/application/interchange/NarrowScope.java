package com.github.denrzv.repertorytranslator.application.interchange;

import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.domain.memory.ReuseScope;
import com.github.denrzv.repertorytranslator.domain.source.DatasetId;
import java.util.Optional;

/** Parses {@code --narrow-scope dataset:<id>} and narrows scopes; scopes are never broadened. */
final class NarrowScope {

    private static final String PREFIX = "dataset:";

    private final DatasetId target;

    private NarrowScope(DatasetId target) {
        this.target = target;
    }

    static NarrowScope parse(String option) {
        if (option == null) {
            return new NarrowScope(null);
        }
        if (!option.startsWith(PREFIX)) {
            throw new InvalidRequest("--narrow-scope must be dataset:<id>");
        }
        try {
            return new NarrowScope(new DatasetId(option.substring(PREFIX.length())));
        } catch (IllegalArgumentException e) {
            throw new InvalidRequest("--narrow-scope names an invalid dataset ID");
        }
    }

    /** The scope after narrowing, or empty when the scope does not permit the target dataset. */
    Optional<ReuseScope> apply(ReuseScope scope) {
        return target == null ? Optional.of(scope) : scope.narrowTo(target);
    }
}
