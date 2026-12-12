# Development workflow — OpenSpec

## Decision
Use standard OpenSpec 2.x, the built-in spec-driven schema and core profile, with Codex and Claude Code. Do not fork the schema or replace upstream skills with custom copies. GitHub Issues remain the delivery backlog. Existing PRD, ADRs and architecture describe product intent and constraints; OpenSpec tracks change-level requirements and the delivered capability baseline.

## Setup on a developer machine
Install the official CLI (macOS: `brew install openspec`; if using npm, consult current Node requirements). Check `openspec --version`. From a clean checkout, on a dedicated branch:

```sh
openspec init --scope project --profile core --tools codex,claude
openspec list
git status --short
```

Project scope is intentional: share the generated skills across local and hosted agent environments. Commit the official generated project files and any tool links after inspecting the diff. Do not replace existing AGENTS.md or CLAUDE.md. OpenSpec config is already prepared; keep it. Restart agents to discover skills. Record the installed CLI version in the setup PR; teammates and CI should use the same release. The CLI is a development tool, not a Java runtime dependency.

## First change: GitHub issue #1 (M0)
Start with `bootstrap-java-cli` only. Let the official propose skill create the planning artifacts instead of copying the issue directly into code. No application capabilities are delivered yet; do not pre-populate main specs with future behavior.

In Codex, invoke:
```text
$openspec-propose bootstrap-java-cli
```
Then instruct it to read issue #1, README, AGENTS.md, PRD, architecture and ADR-001, limit scope to M0, and stop after drafting the proposal, delta specs, design and tasks. No implementation yet.

Inspect and validate:
```sh
openspec status --change bootstrap-java-cli
openspec validate bootstrap-java-cli --strict
```

Review the generated artifacts before approval. In the same branch, preferably a fresh agent session:
```text
$openspec-apply-change bootstrap-java-cli
```
Implement the approved tasks only, run `./mvnw verify`, check off tasks only with evidence, open a PR referencing issue #1. Keep the change active until independent review.

## Independent review and archive
Claude Code reads the PR diff, active change artifacts, acceptance criteria, AGENTS.md and ADRs. Request read-only review of completeness, correctness, coherence, tests and safety. The default core profile does not include the optional verify skill; ordinary review works without it. OpenSpec structural validation does not substitute for code review or test execution.

After corrections and owner approval, invoke `$openspec-archive-change bootstrap-java-cli` in Codex (or `/openspec-archive-change bootstrap-java-cli` in Claude Code). Sync delta specs into main capability specs, archive the completed change, validate again and commit the archive on the same PR branch. Review the final diff and CI; owner merges. Do not archive incomplete implementation merely to close a task.

## Source of truth
- GitHub Issues: scope, priority, acceptance and delivery status.
- docs/ and ADRs: product intent, constraints and architecture rationale.
- openspec/changes/: active proposal, spec deltas, design, tasks.
- openspec/specs/: current delivered behavior, populated by sync/archive.
- openspec/changes/archive/: historical changes.

If artifacts disagree with an accepted ADR or issue, resolve the conflict explicitly before apply. Do not duplicate every roadmap item in active changes.

## References
- https://openspec.dev/docs/setup
- https://openspec.dev/docs/skills
- https://openspec.dev/docs/cli
- https://github.com/Fission-AI/OpenSpec/releases

OpenSpec 2.x uses skills, not legacy /opsx:* commands. Check installed release documentation if syntax differs.
