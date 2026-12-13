package com.github.denrzv.repertorytranslator.domain.planning;

/** How a unit is translated: a tree label with its ancestor context, or a flat path without ancestors. */
public enum Strategy {
    TREE_LABEL,
    FLAT_PATH
}
