# Test fixtures

All fixtures are synthetic. They contain no record content from any real repertory dataset. Fixture files
keep LF line endings (`.gitattributes`), so their input digests are identical on every platform.

Golden values are asserted by `JsonlGoldenTest` and `SynthesisGoldenTest`. A change to a fixture, the
`canon-v1` encoding (design D7) or an adapter contract changes these values; update this table and the test
together, and explain why in the commit.

- **Input digest:** SHA-256 of the file bytes. It is part of the snapshot identity and reference.
- **Content digest:** `canon-v1` digest of the logical content (design D7). It excludes the input digest,
  file name, rights, edition and import time, so it is the same in any workspace and clone path.

## JSONL fixtures (`fixtures/jsonl/`)

| File | Dataset | Rows | Other-dataset records | Anomalies | Quarantined rows | Why |
|---|---|---:|---:|---:|---:|---|
| `examples/rubrics.jsonl` | `synthetic-tree` | 3 | 6 | 0 | 0 | Spec example: `Day` → `Weather` → `Rain` |
| `examples/rubrics.jsonl` | `synthetic-flat` | 1 | 8 | 0 | 0 | Flat path that is never split |
| `tree.jsonl` | `demo` | 4 | 0 | 0 | 0 | Supplied label, comment and tag; nested metadata; decomposed and padded text; whitespace-only label |
| `children-first.jsonl` | `demo` | 3 | 0 | 0 | 0 | Children precede their parents |
| `flat.jsonl` | `demo` | 2 | 0 | 0 | 0 | One labeled and one unlabeled flat row |
| `anomalies.jsonl` | `demo` | 7 | 0 | 4 | 6 | Duplicate native ID, ambiguous and missing parent, level mismatch, descendant quarantine |
| `scope.jsonl` | `a` | 1 | 1 | 1 | 1 | Parent exists only in dataset `b` (`PARENT_OUT_OF_SCOPE`) |

| File | Dataset | Input digest | Content digest |
|---|---|---|---|
| `examples/rubrics.jsonl` | `synthetic-tree` | `257e9b1a63f3fc1a92f8ef8a42f6ae34235f113b79c182ecee59e0b84a7c823c` | `b1d663bcb9da551f93379dee6bd799885894081828734348f64a3a70ac1c56a5` |
| `examples/rubrics.jsonl` | `synthetic-flat` | `257e9b1a63f3fc1a92f8ef8a42f6ae34235f113b79c182ecee59e0b84a7c823c` | `fd6a57969c1d671e2607f7d238b91e4a46f12bb5623c20d32c2319e64c04298d` |
| `tree.jsonl` | `demo` | `d61747a8910e1ce7327488f9dd0a6fa2dd0f96cff2acf7e32abe0672960c3a9e` | `b26b550603578c6aed328859b72b3a25873540beaf8d9a635023332a959f5df5` |
| `children-first.jsonl` | `demo` | `1a44f584b7ceada30b2b53f08051928984b27f7cb4ad93a425a48eec976e6832` | `201ff3056f66b766306788fc9e1518f23a19c12ac7ac3cb94fb4c7cc2746dd7e` |
| `flat.jsonl` | `demo` | `a19c2eb8e89b0a4999dc78e41f65143f380fad69f296d1ce7059bc16a4301dfa` | `5ee58187a06172d7bed58cea711646dc040bd89bd33529b2cf99f0f7984c7845` |
| `anomalies.jsonl` | `demo` | `e46d36b36536796de687b66692a7cde98999f8270a68c42f7084c33bb0fdf7c5` | `5e8414b12bb7480d9587ea683ec29e68ff5359ed6feb92967176bb0630f8e6bb` |

The `error-*.jsonl` files each trigger one hard error and are asserted by `JsonlImportTest`. Cases that need
bytes a text file cannot hold reliably (a byte order mark, invalid UTF-8 at line 7, CRLF endings) are built in
the test itself.

## Synthesis fixture (`fixtures/synthesis/`)

`base.sql` mirrors the verified declared schema of design D4, including its three views and indexes, plus one
table outside the allowlist. `SynthesisFixture` builds it into a `@TempDir` (page size 4096, `user_version` 0,
UTF-8); the database file itself is never committed. Each script in `patches/` applies one drift or data error
on top of the base script and is asserted by `SynthesisImportTest`. The exception is `patches/memory.sql`, the
translation-memory variant (M2): it adds chapter 5 and labeled rows in chapters 1, 5 and 43, a quarantined
labeled row (missing parent), a label of only a no-break space, upstream tags and flag cases (identical label,
Latin letter inside a Cyrillic word), and is used by the memory tests (see `src/test/resources/memory/README.md`).
The golden values below are those of the unpatched base fixture.

| Value | Golden |
|---|---:|
| Rubric rows | 16 |
| Chapters | 4 (1, 2, 3, 43) |
| Remedy links | 7 |
| Reference records | 8 (2 authors, 2 notes, 3 remedies, 1 image) |
| Anomalies | 1 each of `DUPLICATE_NATIVE_ID`, `LEVEL_MISMATCH`, `CHAPTER_MISMATCH`, `AMBIGUOUS_REFERENCE`, `MISSING_REFERENCE`, `GRADE_OUT_OF_RANGE` |
| Quarantined rows / links | 6 / 3 |
| Main scope labels (rows, labeled, gaps) | 13, 9, 4 |
| Schema fingerprint (contract version 1) | `1e73dd22c24b87c0589bae1c24ddbcd5cf9a70cf40f9d246d4478a7fd168131f` |
| Content digest | `e3097578e0732ab95c23f2d3888f899d5e22c98b24d7cbba3134c6bdd8b706c1` |

The input digest is not golden: SQLite file bytes depend on the library version that builds the fixture. A
build with `page_size=8192` and `user_version=7` has a different input digest and snapshot reference but the
same content digest (`SynthesisGoldenTest`).
