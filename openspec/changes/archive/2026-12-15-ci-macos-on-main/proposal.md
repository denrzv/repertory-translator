# Proposal

## Why

Issue #29. Hosted macOS arm64 runners repeatedly failed to start today ("job was not acquired by Runner … even after multiple attempts"), which blocked pull requests for hours. macOS minutes are also the expensive part of CI for this private repository. The owner uses the app on macOS and decided to keep macOS coverage, but off the per-PR path.

## What Changes

- **Pull requests (including drafts):** CI runs `./mvnw verify` on Linux x64, plus the network-isolated re-verification. There is no macOS job.
- **Pushes to `main` and manual `workflow_dispatch` runs:** CI runs on Linux x64 and macOS arm64, as today.
- **Evidence in PRs:** the supervisor's local `./mvnw verify` on the owner's Mac is recorded in each pull request.
- **Docs:** README platforms and verification notes, and `docs/development-workflow.md`.
- **Out of scope:** changing the secret-scan workflow, the Linux steps, permissions or pinned actions.

## Capabilities

### New Capabilities

None.

### Modified Capabilities

- `build-verification`: "Continuous integration on supported platforms" moves macOS to `main` and manual runs.

## Impact

- `.github/workflows/ci.yml`: the trigger list gains `workflow_dispatch`, and the matrix depends on the event. There are no other workflow, permission or secret changes.
- Docs: README and `docs/development-workflow.md`.
- Refs #29.
