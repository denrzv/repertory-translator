# Start with OpenSpec, Codex and Claude Code

## One-time setup

Use a checkout containing this guide. The official OpenSpec 2.4.0 project skills and relative Claude links are tracked. Use Node.js 22.20+ or a compatible newer release, and JDK 25 for implementation. From the repository root on macOS or Linux run

```sh
npm install -g @fission-ai/openspec@2.4.0
openspec --version
openspec list --json
git status --short
git switch -c feature/bootstrap-java-cli
```

An empty change list is expected before the first proposal. If the branch exists, switch to it instead. Open the repository root in the agent after checkout. No initialization is needed on a normal clone. For deliberate regeneration only, run `openspec init --scope project --profile core --tools codex,claude` with the pinned CLI and inspect the diff. Keep the existing config and agent instructions.

## Propose M0

Choose one agent to own edits. In Codex Desktop select openspec-propose in Skills. In Codex CLI use the first line below. In Claude Code replace the first line with `/openspec-propose bootstrap-java-cli`.

```text
$openspec-propose bootstrap-java-cli
Read AGENTS.md, README.md, docs/PRD.md, docs/architecture.md, ADR-001 and GitHub issue #1.
Use the M0 acceptance criteria in docs/roadmap.md if issue access is unavailable.
Discovery is complete. Scope only the Java 25 CLI bootstrap, offline test foundations and CI.
Write the proposal, delta specs, design and tasks in English. Validate strictly.
Stop for owner review before implementation.
```

```sh
openspec status --change bootstrap-java-cli
openspec validate bootstrap-java-cli --strict
```

## Apply and review

After owner approval, stay on the same feature branch. Select openspec-apply-change in Desktop, use `$openspec-apply-change bootstrap-java-cli` in Codex CLI or `/openspec-apply-change bootstrap-java-cli` in Claude Code. Run `./mvnw verify` locally and record the results. Commit the implementation on the branch that holds the active change.

CI runs on pull requests, not on feature-branch pushes. To get CI evidence before review:

1. Push the branch and open a **draft** pull request that references #1. CI runs `./mvnw verify` on Linux and macOS, plus a network-isolated re-verification on Linux.
2. Record the CI run URL and per-job results in the pull request description. Each later push re-runs CI.
3. Give the second agent the draft pull request branch and this read-only prompt:

```text
Review the current diff and bootstrap-java-cli artifacts against issue #1, M0, ADR-001 and AGENTS.md.
Check acceptance coverage, actual test and CI evidence, network isolation and scope creep.
Report findings with file locations and severity. Do not edit, archive or merge.
```

4. Resolve the findings on the same branch.
5. After owner approval, use openspec-archive-change with the change name and sync the deltas into main specs, using openspec-sync-specs when needed. Verify the resulting specs, run `openspec validate --all --strict`, rerun Maven verification, and commit and push the archive on the same branch. CI re-runs on the archived state.
6. The owner marks the pull request ready for review and merges after review and green CI.

Network isolation is enforced only in the Linux CI job. Local runs, and the macOS and Windows runs, are credential-free but not network-isolated.

## Source of truth

GitHub issues track delivery. ADRs record accepted design decisions. Active artifacts live under openspec/changes. Main specs describe delivered behavior only. Keep future milestones in the roadmap until work begins. For later stages use the linked issue and change name in the roadmap. Keep one writer per change.
