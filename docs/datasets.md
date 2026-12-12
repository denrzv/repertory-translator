# Dataset contracts

Discovery is complete. These counts describe the inspected files only. On registration record the source digest, adapter version, edition if known, encoding, license evidence and distinct decisions for external processing, reuse across datasets and redistribution. Default unknown rights to local-only analysis without cross-source reuse.

| Source | Model | Default | Evidence |
|---|---|---|---|
| Synthesis EN with supplied RU | EXPLICIT_PARENT | Fill gaps in chapters 2–42 | [Synthesis](discovery/synthesis.md) |
| Publicum EN and Kent DE | FLAT_PATH | Full paths, separate source scopes | [OOREP](discovery/oorep.md) |
| Boericke EN | Section prose | Deferred | [OOREP](discovery/oorep.md) |

Use stable read-only snapshots, isolated workspace storage and allowlisted tables. Fail on schema drift, invalid encoding or unexpected mutation. Record anomalies without silently merging rows. Keep original Unicode and ordering metadata. Derived sorting must be explicit. Test with synthetic fixtures only. Do not copy account or case content.
