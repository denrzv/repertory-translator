package com.github.denrzv.repertorytranslator.domain.execution;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.domain.provider.BillingCertainty;
import com.github.denrzv.repertorytranslator.domain.provider.FailureKind;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.source.RowKey;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Task 1.1: run, work item, attempt, context, candidate and selection values. */
class ExecutionValuesTest {

    private static final String DIGEST = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-12-14T10:00:00Z");

    private static Run run() {
        return new Run(4, DIGEST, ProviderName.MOCK, "{}", DIGEST, "mock-v1", 4, 3, "retry-v1", 0, 0, DIGEST,
                RunState.ACTIVE);
    }

    @Test
    void runValidatesBounds() {
        assertThat(run().concurrency()).isEqualTo(4);
        assertThat(run()).isEqualTo(run()).hasSameHashCodeAs(run());
        assertThatThrownBy(() -> new Run(4, DIGEST, ProviderName.MOCK, "{}", DIGEST, "mock-v1", 0, 3, "retry-v1", 0,
                0, DIGEST, RunState.ACTIVE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Run(4, DIGEST, ProviderName.MOCK, "{}", DIGEST, "mock-v1", 4, 17, "retry-v1", 0,
                0, DIGEST, RunState.ACTIVE)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void workItemKindsAndStatesAreDisjointValues() {
        WorkItem item = new WorkItem(1, WorkItemKind.DISPATCH, "rq-1", WorkItemState.PENDING);
        assertThat(item).isEqualTo(new WorkItem(1, WorkItemKind.DISPATCH, "rq-1", WorkItemState.PENDING));
        assertThat(item).isNotEqualTo(new WorkItem(1, WorkItemKind.APPLY, "rq-1", WorkItemState.PENDING));
        assertThatThrownBy(() -> new WorkItem(0, WorkItemKind.DISPATCH, "rq-1", WorkItemState.PENDING))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(WorkItemState.values()).contains(WorkItemState.RETRY_WAIT);
    }

    @Test
    void attemptBindsOperationAndOutcome() {
        Attempt attempt = new Attempt(1, AttemptState.IN_FLIGHT, Operation.TRANSLATE, "rq-1", "r1", null, null, null,
                BillingCertainty.UNKNOWN, 0, null, null, null);
        assertThat(attempt.operation()).isEqualTo(Operation.TRANSLATE);
        Attempt failed = new Attempt(1, AttemptState.FAILED, Operation.TRANSLATE, "rq-1", "r1", null,
                FailureKind.REJECTED, "HTTP_400", BillingCertainty.UNKNOWN, 0, null, null, null);
        assertThat(failed.failureKind()).isEqualTo(FailureKind.REJECTED);
        assertThatThrownBy(() -> new Attempt(0, AttemptState.IN_FLIGHT, Operation.TRANSLATE, "rq-1", null, null, null,
                null, BillingCertainty.UNKNOWN, 0, null, null, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Attempt(1, AttemptState.IN_FLIGHT, Operation.TRANSLATE, "rq-1", null, null, null,
                null, BillingCertainty.UNKNOWN, -1, null, null, null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void contextNeverShowsItsSerializedBody() {
        ExecutionContext context = new ExecutionContext(4, DIGEST, "{\"source\":\"Sleep\"}", DIGEST);
        assertThat(context.toString()).doesNotContain("Sleep").contains("contextDigest");
        assertThat(context.planId()).isEqualTo(4);
        assertThatThrownBy(() -> new ExecutionContext(4, "bad", "{}", DIGEST)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ExecutionContext(4, DIGEST, "{}", "bad")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void candidateRedactsItsTranslation() {
        TranslationCandidate candidate = new TranslationCandidate(4, DIGEST, 1, 1, 1, "rq-1", ProviderName.MOCK,
                "mock-v1", DIGEST, "mock", "ei-1", "u-1", 7, new RowKey("r1"), "Сон", CandidateQuality.MACHINE_TRANSLATED,
                NOW, List.of());
        assertThat(candidate.toString()).doesNotContain("Сон").contains("<redacted>");
        assertThat(candidate.quality()).isEqualTo(CandidateQuality.MACHINE_TRANSLATED);
        assertThat(candidate.evidenceIds()).isEmpty();
        assertThatThrownBy(() -> new TranslationCandidate(4, DIGEST, 1, 1, 1, "rq-1", ProviderName.MOCK, "mock-v1",
                DIGEST, "mock", "ei-1", "u-1", 7, new RowKey("r1"), "Сон", CandidateQuality.FAILED, NOW,
                null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void selectionAllowsARevertToNone() {
        ActiveSelection selection = new ActiveSelection(7, new RowKey("r1"), "ru", 2, null, 1, NOW);
        assertThat(selection.candidateId()).isNull();
        assertThat(new ActiveSelection(7, new RowKey("r1"), "ru", 1, "c1", 1, NOW)).isNotEqualTo(selection);
        assertThatThrownBy(() -> new ActiveSelection(7, new RowKey("r1"), "ru", 0, "c1", 1, NOW))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
