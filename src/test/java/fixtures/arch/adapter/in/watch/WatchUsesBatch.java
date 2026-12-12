package fixtures.arch.adapter.in.watch;

import fixtures.arch.adapter.in.batch.BatchAdapter;

/** Architecture fixture: an inbound adapter that depends on another inbound adapter. */
public final class WatchUsesBatch {
    public BatchAdapter peer() {
        return new BatchAdapter();
    }
}
