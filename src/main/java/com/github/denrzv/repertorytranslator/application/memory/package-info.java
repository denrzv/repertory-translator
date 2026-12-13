/**
 * Translation memory use cases (build, lookup, decisions, policies, status, export and import) and their ports:
 * {@link com.github.denrzv.repertorytranslator.application.memory.MemoryStore} for writes under the lock, {@link com.github.denrzv.repertorytranslator.application.memory.MemoryQueries} for revision-bounded reads and
 * {@link com.github.denrzv.repertorytranslator.application.memory.SnapshotRowSource} for source rows.
 */
package com.github.denrzv.repertorytranslator.application.memory;
