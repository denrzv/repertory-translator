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

Install the secret-scanning pre-commit hook once per clone with `pre-commit install` (README "Secret scanning"). An empty change list is expected before the first proposal. If the branch exists, switch to it instead. Open the repository root in the agent after checkout. No initialization is needed on a normal clone. For deliberate regeneration only, run `openspec init --scope project --profile core --tools codex,claude` with the pinned CLI and inspect the diff. Keep the existing config and agent instructions.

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

1. Push the branch and open a **draft** pull request that references #1. CI runs `./mvnw verify` on Linux, plus a network-isolated re-verification. macOS runs on pushes to `main` and on manual runs, so record a local macOS `./mvnw verify` in the pull request.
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

## Troubleshooting environments

These notes are environment-specific. General build instructions live in the README.

- **Claude Code cloud environment.** The environment's setup script installs OpenJDK 25 and writes `/etc/mavenrc` pointing Maven at it, because the container inherits a `JAVA_HOME` for JDK 21. Maven and `./mvnw` read that file, so a `JAVA_HOME=... ./mvnw` override is ignored there unless you also set `MAVEN_SKIP_RC=true`.
- **JVM-wide proxies.** Some environments (cloud containers, corporate machines) set `JAVA_TOOL_OPTIONS` with proxy properties, and the JVM then prints `Picked up JAVA_TOOL_OPTIONS` to stderr. Tests bypass proxies explicitly for loopback stubs. The packaged-JAR integration tests clear the environment, so this line does not affect their stderr assertions.
- **Older-JDK check (optional).** To see the enforcer reject an older JDK, run it only where one is installed, for example `JAVA_HOME=/path/to/jdk-21 ./mvnw validate` (add `MAVEN_SKIP_RC=true` in the cloud environment). The expected result is a failure stating that Java 25 or newer is required. If no older JDK is available, record the check as not run.
- **Shade overlap warnings.** Running `./mvnw package` twice without `clean` re-shades the already shaded JAR and prints "overlapping classes" warnings. They are harmless. `./mvnw clean verify` produces none.

## Source of truth

GitHub issues track delivery. ADRs record accepted design decisions. Active artifacts live under openspec/changes. Main specs describe delivered behavior only. Keep future milestones in the roadmap until work begins. For later stages use the linked issue and change name in the roadmap. Keep one writer per change.
