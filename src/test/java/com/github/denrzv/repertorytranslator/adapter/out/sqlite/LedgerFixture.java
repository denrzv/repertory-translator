package com.github.denrzv.repertorytranslator.adapter.out.sqlite;

import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.report.JsonReportCodec;
import com.github.denrzv.repertorytranslator.application.accounting.AccountingStorage;
import com.github.denrzv.repertorytranslator.application.execution.RunRepository;
import com.github.denrzv.repertorytranslator.application.planning.PlanRequest;
import com.github.denrzv.repertorytranslator.application.planning.PlanService;
import com.github.denrzv.repertorytranslator.domain.estimate.Money;
import com.github.denrzv.repertorytranslator.domain.execution.AttemptRef;
import com.github.denrzv.repertorytranslator.domain.execution.ExecutionContext;
import com.github.denrzv.repertorytranslator.domain.execution.Run;
import com.github.denrzv.repertorytranslator.domain.execution.RunState;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItem;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemKind;
import com.github.denrzv.repertorytranslator.domain.execution.WorkItemState;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.function.Function;

/** Seeds published plans, runs, work items and attempts for SQLite ledger tests. */
final class LedgerFixture {

    static final String DATABASE = "workspace.sqlite";
    static final String PLAN = "plan";
    static final Path TREE = Path.of("src/test/resources/planning/plan-tree.jsonl");
    static final Path DEEPL_400_EUR = Path.of("src/test/resources/ledger/profile-deepl-400-eur.json");
    static final Path DEEPL_100_EUR = Path.of("src/test/resources/ledger/profile-deepl-100-eur.json");
    static final Path DEEPL_100_USD = Path.of("src/test/resources/ledger/profile-deepl-100-usd.json");
    static final Path OPENAI_1_4_USD = Path.of("src/test/resources/ledger/profile-openai-1-4-usd.json");
    private static final String FINGERPRINT = "a".repeat(64);
    private static final String CONTEXT_JSON = "{\"requests\":[]}";

    private LedgerFixture() {
    }

    record Seed(long planId, String planDigest, long runId, List<String> requestIds) {

        AttemptRef ref(int position, int sequence) {
            return new AttemptRef(runId, position, sequence, Operation.TRANSLATE);
        }
    }

    static Money money(String amount, String currency) {
        return new Money(new BigDecimal(amount), currency);
    }

    static BudgetReservation.Scope scope(Seed seed, ProviderName provider, Operation operation) {
        return new BudgetReservation.Scope(seed.planId(), seed.planDigest(), provider, operation);
    }

    static Seed seed(Path workspace, ProviderName provider, List<String> requestIds) throws SQLException {
        return seed(workspace, provider, requestIds, defaultProfile(provider));
    }

    static Seed seed(Path workspace, ProviderName provider, List<String> requestIds, Path profile)
            throws SQLException {
        TestImports.importFile("jsonl", PLAN, TREE, workspace);
        PlanService service = new PlanService(TestMemory.mutation(), TestMemory.STORAGE, new JsonProfileReader(),
                new JsonReportCodec());
        PlanService.Created created = service.create(new PlanRequest(PLAN, null, new PlanRequest.Filters(false,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), List.of()), null,
                false, null, null, null, null, profile, null, workspace));
        long planId = created.planId();
        String digest = created.plan().digest();
        String profileDigest = profile == null ? null
                : new JsonProfileReader().read(profile).sha256();
        try (RunRepository runs = TestMemory.STORAGE.openRunForWrite(workspace)) {
            long runId = runs.stage(new Run(planId, digest, provider, settingsJson(provider), FINGERPRINT,
                    provider.id() + "-v1", 4, 3, "retry-v1", 0, 0, profileDigest, RunState.ACTIVE),
                    new ExecutionContext(planId, digest, CONTEXT_JSON, sha256(CONTEXT_JSON)));
            List<WorkItem> items = new ArrayList<>();
            for (int i = 0; i < requestIds.size(); i++) {
                items.add(new WorkItem(i + 1, WorkItemKind.DISPATCH, requestIds.get(i), WorkItemState.PENDING));
            }
            runs.writeWorkItems(runId, items);
            runs.publish(runId);
            return new Seed(planId, digest, runId, requestIds);
        }
    }

    private static Path defaultProfile(ProviderName provider) {
        return switch (provider) {
            case DEEPL -> DEEPL_400_EUR;
            case OPENAI -> OPENAI_1_4_USD;
            case MOCK -> null;
        };
    }

    private static String settingsJson(ProviderName provider) {
        return switch (provider) {
            case DEEPL -> "{\"format\":\"repertory-provider-settings\",\"formatVersion\":1,"
                    + "\"deepl\":{\"plan\":\"PRO\",\"modelType\":\"quality_optimized\"}}";
            case OPENAI -> "{\"format\":\"repertory-provider-settings\",\"formatVersion\":1,"
                    + "\"openai\":{\"model\":\"example-model\",\"maxOutputTokens\":1000}}";
            case MOCK -> "{}";
        };
    }

    static void addAttempt(Path workspace, long runId, int position, int sequence, Operation operation,
            String requestId, String reservationId, Long reservedMinor) throws SQLException {
        try (Connection connection = new SqliteWorkspace(TestImports.CLOCK).openForWrite(workspace);
                PreparedStatement s = connection.prepareStatement("INSERT INTO translation_attempt (run_id, position,"
                        + " sequence, state, operation, request_id, contract_version, settings_fingerprint,"
                        + " payload_digest, reservation_id, reserved_amount_minor, billing_certainty, retry_count)"
                        + " VALUES (?, ?, ?, 'IN_FLIGHT', ?, ?, (SELECT contract_version FROM translation_run"
                        + " WHERE run_id = ?), (SELECT settings_fingerprint FROM translation_run WHERE run_id = ?),"
                        + " ?, ?, ?, 'UNKNOWN', 0)")) {
            s.setLong(1, runId);
            s.setInt(2, position);
            s.setInt(3, sequence);
            s.setString(4, operation.name());
            s.setString(5, requestId);
            s.setLong(6, runId);
            s.setLong(7, runId);
            s.setString(8, "p".repeat(64));
            s.setString(9, reservationId);
            if (reservedMinor == null) {
                s.setNull(10, java.sql.Types.INTEGER);
            } else {
                s.setLong(10, reservedMinor);
            }
            s.executeUpdate();
        }
    }

    static void addAttempts(Path workspace, long runId, List<String> requestIds, long reservedMinor)
            throws SQLException {
        try (Connection connection = new SqliteWorkspace(TestImports.CLOCK).openForWrite(workspace);
                PreparedStatement s = connection.prepareStatement("INSERT INTO translation_attempt (run_id, position,"
                        + " sequence, state, operation, request_id, contract_version, settings_fingerprint,"
                        + " payload_digest, reservation_id, reserved_amount_minor, billing_certainty, retry_count)"
                        + " VALUES (?, ?, 1, 'IN_FLIGHT', 'TRANSLATE', ?, (SELECT contract_version FROM"
                        + " translation_run WHERE run_id = ?), (SELECT settings_fingerprint FROM translation_run"
                        + " WHERE run_id = ?), ?, 'res-1', ?, 'UNKNOWN', 0)")) {
            for (int i = 0; i < requestIds.size(); i++) {
                s.setLong(1, runId);
                s.setInt(2, i + 1);
                s.setString(3, requestIds.get(i));
                s.setLong(4, runId);
                s.setLong(5, runId);
                s.setString(6, "p".repeat(64));
                s.setLong(7, reservedMinor);
                s.addBatch();
            }
            s.executeBatch();
        }
    }

    static <T> T tx(AccountingStorage storage, Path workspace, Function<com.github.denrzv.repertorytranslator.application.accounting.ReservationLedger, T> work) {
        return storage.inTransaction(workspace, work::apply);
    }

    static void run(AccountingStorage storage, Path workspace,
            java.util.function.Consumer<com.github.denrzv.repertorytranslator.application.accounting.ReservationLedger> work) {
        storage.inTransaction(workspace, ledger -> {
            work.accept(ledger);
            return null;
        });
    }

    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
