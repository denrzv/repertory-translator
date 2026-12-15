# Tasks

## 1. Offline quality review

Prerequisites: approved proposal and merged M5. Use synthetic fixtures only. Record test names and command results beside each completed task.

- [x] 1.1 Extend the snapshot read for Structural integrity. Test shared input fan-out, missing or mismatched rows, blank text, incomplete runs and bounded SQL reads.
  Evidence: RunCandidateReview checks candidates against the frozen context membership and live plan_item bindings in one read (RunCandidateReviewTest 11, BoundedExecutionReadsTest, RunCliTest export exit 3 without files); `./mvnw -B -ntp test -Dtest='RunCandidateReviewTest,BoundedExecutionReadsTest,RunCliTest,ArchitectureTest,RunOrchestratorTest,MemoryExecutionTest'` 72 passed, 0 failures.
- [x] 1.2 Implement Offline risk flags. Test each code, multiple findings, benign EN/DE cases and pilot counterexamples with synthetic pairs.
  Evidence: pure domain/quality QualityCheck with eight codes; QualityCheckTest 16 passed (each code, EN/DE restraint, Latin abbreviations, parent-supported anatomy/relief/side, relief/increase cues, multiple findings, determinism).
- [x] 1.3 Reuse the checks in run export. Verify deterministic qualityFlags, unchanged rights and evidence, no source leakage, no writes on invalid bindings and the existing atomic no-overwrite contract.
  Evidence: RunCandidateReview computes flags once; RunExportService.Row carries only codes to JsonlRunExportWriter (`qualityFlags` after `quality`); RunExportQualityTest (SIDE vs [], repeated MEMORY export identical with IMPORTED_UNVERIFIED and evidence, workspace bytes unchanged, no source/ancestor text) and RunCliTest passed; 60 targeted tests, 0 failures.
- [x] 1.4 Add run quality text and JSON output, help and a short example. Test limits 0 and 20, invalid input, mixed outcomes and counts against exported rows without workspace mutation or network access.
  Evidence: RunQualityService over RunCandidateReview; `run quality` text/JSON, help footer examples, docs/execution.md example; RunQualityServiceTest (25 flagged incl. one with two codes -> 20 IDs, 25 flagged, 26 occurrences; limit 0), RunCliTest (limits 0/21/-1, unknown run exit 2, mixed outcomes, report equals export tallies, database bytes unchanged), CliContractTest and CliCommandsTest passed.
- [x] 1.5 Exercise the example with the packaged JAR. Run ./mvnw -B -ntp clean verify, strict validation of this change and all specs, gitleaks git --redact . and a tracked-file audit before the draft PR.
  Evidence: credentials unset; `./mvnw -B -ntp clean verify` 1008 unit, 2 isolated JVM and 24 integration tests (2 opt-in skips), 0 failures. Packaged JAR on examples/rubrics.jsonl with mock: status, quality (3 checked, 3 SCRIPT), `--limit 0 --json` (empty sample, same totals), limit 21 and run 99 exit 2, workspace unchanged, export rows match the report, repeated export exit 2, blank candidate in a copied workspace exits 3 for quality and export without a file. Strict validation of the change and all 24 specs passed, gitleaks found no leaks, `git diff --check` was clean and no databases, logs or results are tracked.
