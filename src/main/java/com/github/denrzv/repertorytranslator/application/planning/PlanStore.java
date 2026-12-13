package com.github.denrzv.repertorytranslator.application.planning;

import java.util.List;

/**
 * Plan writes under the workspace lock. A plan is staged, filled in batches of at most {@value #BATCH_SIZE} items
 * (units and effective inputs inserted if absent), each in its own short transaction, and published in one short
 * transaction.
 */
public interface PlanStore extends PlanQueries {

    int BATCH_SIZE = 5_000;

    /** Removes abandoned staging snapshots, memory revisions and plans; returns how many snapshots were removed. */
    int recoverAbandonedWork();

    /** Inserts a {@code STAGING} plan and returns its ID. */
    long stage(PlanRecord plan);

    /** Writes one batch of items of a staging plan in one transaction. */
    void writeItems(long planId, List<ItemRecord> items);

    /** Publishes a staging plan in one transaction. */
    void publish(long planId);
}
