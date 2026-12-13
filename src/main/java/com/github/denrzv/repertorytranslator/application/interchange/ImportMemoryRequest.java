package com.github.denrzv.repertorytranslator.application.interchange;

import java.nio.file.Path;

/** {@code repertory memory import}. {@code narrowScope} is {@code dataset:<id>} or null. */
public record ImportMemoryRequest(Path input, String narrowScope, Path workspace) {
}
