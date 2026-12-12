#!/usr/bin/env bash
# Self-test for secret scanning (design D12 of openspec/changes/archive/2026-12-12-bootstrap-java-cli; spec openspec/specs/build-verification).
#
# Proves, in throwaway Git repositories under a temporary directory, that the repository's
# .gitleaks.toml with the pinned Gitleaks binary:
#   - keeps the default rules (format-valid credentials are detected);
#   - scans test sources and OpenSpec artifacts (no directory exclusions);
#   - finds a secret that was committed and later deleted (full-history scan);
#   - blocks a staged secret in pre-commit mode;
#   - redacts every secret value from console output and the JSON report;
#   - honours the documented, narrowly scoped exception forms, and only where they apply.
#
# Synthetic secrets are generated at random on every run, so this script contains none.
# It never touches the working repository.
#
# Usage: scripts/verify-secret-scanning.sh            (uses `gitleaks` from PATH)
#        GITLEAKS=/path/to/gitleaks scripts/verify-secret-scanning.sh
set -euo pipefail

GITLEAKS="${GITLEAKS:-gitleaks}"
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CONFIG="$REPO_ROOT/.gitleaks.toml"
LEAK_EXIT=3 # distinct from Gitleaks' error exit code 1, so a crash is never mistaken for a detection

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

fail() { echo "FAIL: $*" >&2; exit 1; }
pass() { echo "ok - $*"; }

# Random characters from a given set; finite input avoids SIGPIPE under pipefail.
random_chars() { head -c 8192 /dev/urandom | LC_ALL=C tr -dc "$1" | cut -c "1-$2"; }

AWS_KEY="AKIA$(random_chars 'A-Z2-7' 16)"
GITHUB_PAT="ghp_$(random_chars 'A-Za-z0-9' 36)"
[[ ${#AWS_KEY} -eq 20 && ${#GITHUB_PAT} -eq 40 ]] || fail "could not generate synthetic secrets"

new_repo() {
  local dir="$WORK/$1"
  git init -q "$dir"
  git -C "$dir" config user.name "secret-scan self-test"
  git -C "$dir" config user.email "self-test@example.invalid"
  git -C "$dir" config commit.gpgsign false
  echo "$dir"
}

commit_all() { git -C "$1" add -A && git -C "$1" commit -q -m "$2"; }

# Runs Gitleaks and stores its exit code in $status and its combined output in $output.
scan() {
  set +e
  output="$("$GITLEAKS" "$@" --redact --no-banner --exit-code "$LEAK_EXIT" 2>&1)"
  status=$?
  set -e
}

expect_status() { [[ $status -eq $1 ]] || { printf '%s\n' "$output" >&2; fail "$2 (exit $status, expected $1)"; }; }

assert_redacted() {
  local where="$1"; shift
  local secret
  for secret in "$AWS_KEY" "$GITHUB_PAT"; do
    if grep -qF -- "$secret" "$@"; then fail "secret value appears in $where"; fi
  done
}

command -v "$GITLEAKS" >/dev/null || fail "Gitleaks not found: $GITLEAKS (install it or set GITLEAKS)"
[[ -f "$CONFIG" ]] || fail "missing $CONFIG"
grep -Eq '^useDefault[[:space:]]*=[[:space:]]*true' "$CONFIG" || fail ".gitleaks.toml must extend the default rules"
if grep -Eq '^[[:space:]]*disabledRules' "$CONFIG"; then fail ".gitleaks.toml must not disable default rules"; fi
echo "Gitleaks $("$GITLEAKS" version)"

# 1. A clean repository passes.
repo="$(new_repo clean)"
echo "plain text" > "$repo/README.md"
commit_all "$repo" "initial"
scan git --config "$CONFIG" "$repo"
expect_status 0 "clean repository must pass"
pass "clean repository passes"

# 2. Secrets in test sources and OpenSpec artifacts are detected in history, even after deletion,
#    and are redacted from console output and the JSON report.
repo="$(new_repo history)"
mkdir -p "$repo/src/test/java/example" "$repo/openspec/changes/example"
echo "plain text" > "$repo/README.md"
commit_all "$repo" "initial"
printf 'class FakeTest { String key = "%s"; }\n' "$AWS_KEY" > "$repo/src/test/java/example/FakeTest.java"
printf 'token: %s\n' "$GITHUB_PAT" > "$repo/openspec/changes/example/notes.md"
commit_all "$repo" "add synthetic secrets"
git -C "$repo" rm -q -r src openspec
git -C "$repo" commit -q -m "delete synthetic secrets"
report="$WORK/history-report.json"
scan git --config "$CONFIG" --verbose --report-format json --report-path "$report" "$repo"
expect_status "$LEAK_EXIT" "secrets deleted from HEAD must still be found in history"
grep -qF '"RuleID": "aws-access-token"' "$report" || fail "default rule aws-access-token did not fire"
grep -qF '"RuleID": "github-pat"' "$report" || fail "default rule github-pat did not fire"
grep -qF 'src/test/java/example/FakeTest.java' "$report" || fail "test sources were not scanned"
grep -qF 'openspec/changes/example/notes.md' "$report" || fail "OpenSpec artifacts were not scanned"
grep -qF 'REDACTED' "$report" || fail "report does not mark redacted values"
assert_redacted "the JSON report" "$report"
assert_redacted "console output" <<< "$output"
pass "history scan detects deleted secrets in src/test and openspec with default rules, redacted"

# 3. Pre-commit mode blocks a staged secret, redacted.
repo="$(new_repo staged)"
echo "plain text" > "$repo/README.md"
commit_all "$repo" "initial"
printf 'key = "%s"\n' "$AWS_KEY" > "$repo/config.txt"
git -C "$repo" add config.txt
scan git --pre-commit --staged --verbose --config "$CONFIG" "$repo"
expect_status "$LEAK_EXIT" "staged secret must block the commit"
assert_redacted "pre-commit output" <<< "$output"
pass "pre-commit scan blocks a staged secret, redacted"

# 4. Inline exception: only the annotated line is exempt.
printf 'key = "%s" # synthetic test value gitleaks:allow\n' "$AWS_KEY" > "$repo/config.txt"
git -C "$repo" add config.txt
scan git --pre-commit --staged --config "$CONFIG" "$repo"
expect_status 0 "a line annotated with gitleaks:allow must pass"
printf 'key = "%s" # synthetic test value gitleaks:allow\nother = "%s"\n' "$AWS_KEY" "$AWS_KEY" > "$repo/config.txt"
git -C "$repo" add config.txt
scan git --pre-commit --staged --config "$CONFIG" "$repo"
expect_status "$LEAK_EXIT" "an unannotated line must still be detected"
pass "inline gitleaks:allow exempts only its own line"

# 5. Allowlist template from .gitleaks.toml: exact file AND exact value; nothing else is exempt.
scoped_config="$WORK/scoped.toml"
cat > "$scoped_config" <<EOF
[extend]
path = "$CONFIG"

[[allowlists]]
description = "self-test: synthetic value in one fixture file"
condition = "AND"
paths = ['''^fixtures/Allowed\\.java$''']
regexes = ['''^${AWS_KEY}$''']
EOF
repo="$(new_repo scoped)"
mkdir -p "$repo/fixtures"
printf 'String key = "%s";\n' "$AWS_KEY" > "$repo/fixtures/Allowed.java"
commit_all "$repo" "allowed fixture"
scan git --config "$scoped_config" "$repo"
expect_status 0 "the allowlisted value in the allowlisted file must pass"
printf 'String key = "%s";\n' "$AWS_KEY" > "$repo/fixtures/Other.java"
printf 'String key = "%s";\n' "$GITHUB_PAT" >> "$repo/fixtures/Allowed.java"
commit_all "$repo" "same value elsewhere and another value in the allowed file"
report="$WORK/scoped-report.json"
scan git --config "$scoped_config" --report-format json --report-path "$report" "$repo"
expect_status "$LEAK_EXIT" "the allowlist must not exempt other files or values"
grep -qF 'fixtures/Other.java' "$report" || fail "same value in another file was not detected"
grep -qF '"RuleID": "github-pat"' "$report" || fail "another value in the allowlisted file was not detected"
assert_redacted "the scoped-allowlist report" "$report"
pass "file-and-value allowlist exempts only the exact value in the exact file"

echo "secret-scanning self-test passed"
