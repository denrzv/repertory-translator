# Tasks

## 1. Workflow and docs (prerequisite: none)

- [ ] 1.1 In `.github/workflows/ci.yml`, add `workflow_dispatch` and make the matrix Linux-only for `pull_request` events and Linux plus macOS otherwise ("Continuous integration on supported platforms"). Verify: the YAML parses, and this change's own draft PR shows only the Linux verify job.
- [x] 1.2 Update the README platform table and verification notes, and `docs/development-workflow.md`, to describe the new schedule and the local macOS verify recorded in PRs. Verify: no document still claims macOS CI on every pull request.
- [x] 1.3 Run full verification. Verify: `./mvnw -B -ntp clean verify` passes locally on macOS, `openspec validate ci-macos-on-main --strict` and `openspec validate --all --strict` pass, and `gitleaks git --redact .` and `git diff --check` are clean.

## Workflow follow-up

- Draft PR with `Refs #29`, then Codex review, then owner acceptance. After that, archive the change and sync `build-verification`. After merge, confirm that the push to `main` runs both platforms.
