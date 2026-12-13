package com.github.denrzv.repertorytranslator.domain.planning;

/**
 * Counts complete paths in a reporting scope by counting rows, never credits (design D3), so overlapping blocked
 * paths are never summed. It observes the graph's completions; read {@link #complete()} at any stage.
 */
public final class PathProjection {

    private final boolean[] inScope;
    private final boolean[] remedyLinked;
    private long complete;
    private long linkedComplete;

    /**
     * @param inScope whether each row is in the reporting scope
     * @param remedyLinked whether each row has a resolved, eligible remedy link
     */
    public PathProjection(PathGraph graph, boolean[] inScope, boolean[] remedyLinked) {
        this.inScope = inScope.clone();
        this.remedyLinked = remedyLinked.clone();
        for (int row = 0; row < graph.size(); row++) {
            if (graph.complete(row)) {
                count(row);
            }
        }
        graph.onComplete(this::count);
    }

    private void count(int row) {
        if (inScope[row]) {
            complete++;
            if (remedyLinked[row]) {
                linkedComplete++;
            }
        }
    }

    /** One stage: complete paths and complete remedy-linked paths. */
    public record Stage(long complete, long linkedComplete) {
    }

    public Stage stage() {
        return new Stage(complete, linkedComplete);
    }

    public long complete() {
        return complete;
    }
}
