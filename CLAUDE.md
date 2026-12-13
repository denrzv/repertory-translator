# Claude Code project instructions

@AGENTS.md

Follow the shared agent instructions above. Read the relevant milestone issue and ADR before editing. Coordinate with Codex via Git branches and issue ownership; avoid parallel edits of the same files. Keep this file a thin adapter rather than duplicating project policy.

Use the shared project skills and docs/development-workflow.md. Start with /openspec-propose bootstrap-java-cli for M0. When assigned read-only review, leave files and change state untouched.

<!-- rtk-instructions v2 -->
# Command output

Command output here is condensed to save tokens, keeping every signal and
dropping costly noise. Treat it as the complete result: run commands
normally, and batch related commands into one call to avoid extra turns.
Truncated results state their recovery path in their own output. Re-run a
command as `rtk bypass <cmd>` only when its result is unusable: empty when
output was clearly expected, contradicting its exit code, or garbled.
<!-- /rtk-instructions -->