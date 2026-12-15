# Proposal

## Why

The [M7 pilot](../../../docs/deepl-pilot.md) found stronger claims of relief and added anatomy even among structurally valid translations. M6 Lite ([#5](https://github.com/denrzv/repertory-translator/issues/5)) lets the owner locate risky results before using a run.

## What Changes

- Provide an offline report with complete counts and an optional bounded list of candidate IDs.
- Include unresolved flags in the existing local JSONL export. Preserve the original quality and evidence.
- Exclude corrections, verification services, supplied-label audits, review workflows and new storage.

## Capabilities

### New Capabilities

- `localization-quality` — check candidate integrity and identify detectable translation risks.

### Modified Capabilities

- `cli-contract` — expose the report and add flags to successful export rows.

## Impact

Reuse the existing run read transaction, plan bindings and export writer. Export consumers must tolerate an additional JSON field and different file digests. No provider, schema, dependency or authorization changes.
