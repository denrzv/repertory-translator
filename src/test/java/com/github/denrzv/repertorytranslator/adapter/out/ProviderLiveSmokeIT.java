package com.github.denrzv.repertorytranslator.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import com.github.denrzv.repertorytranslator.adapter.out.deepl.DeepLProvider;
import com.github.denrzv.repertorytranslator.adapter.out.environment.EnvironmentCredentials;
import com.github.denrzv.repertorytranslator.adapter.out.filesystem.JsonProfileReader;
import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.adapter.out.openai.OpenAiProvider;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.provider.AuthorizationRequest;
import com.github.denrzv.repertorytranslator.application.provider.DispatchGate;
import com.github.denrzv.repertorytranslator.application.provider.DispatchService;
import com.github.denrzv.repertorytranslator.application.provider.PermitRegistry;
import com.github.denrzv.repertorytranslator.application.provider.PlanContextLoader;
import com.github.denrzv.repertorytranslator.application.provider.ProviderBinding;
import com.github.denrzv.repertorytranslator.application.provider.RequestBuilder;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.application.provider.WorkspacePlanContexts;
import com.github.denrzv.repertorytranslator.domain.provider.BudgetReservation;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Operation;
import com.github.denrzv.repertorytranslator.domain.provider.OptIn;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderOutcome;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.support.InMemoryReservationLedger;
import com.github.denrzv.repertorytranslator.support.LiveSmokeConfig;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.SmokeTree;
import com.github.denrzv.repertorytranslator.support.TestImports;
import com.github.denrzv.repertorytranslator.support.TestMemory;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The optional live smoke test (design D11). It is skipped unless the provider property, the owner-set
 * authorization property, the key variable and a budget are all present; credentials alone never enable it. It
 * checks the budget cap and the pinned fixtures before building any request, sends at most
 * {@value LiveSmokeConfig#MAX_REQUESTS_PER_PROVIDER} translation requests through the real gate, registry and
 * adapters, creates no glossary and prints counts, usage, the model and the verified date only. Agents never set
 * the authorization property; the owner does, for a specific run.
 */
class ProviderLiveSmokeIT {

    @TempDir
    Path directory;

    @Test
    void liveSmoke() throws IOException {
        LiveSmokeConfig.Decision decision = LiveSmokeConfig.decide(System::getProperty, System::getenv);
        assumeTrue(decision.kind() != LiveSmokeConfig.Decision.Kind.SKIP, () -> "skipped: " + decision.reason());
        if (decision.kind() == LiveSmokeConfig.Decision.Kind.FAIL) {
            fail("live smoke test refused before building any request: " + decision.reason());
        }
        String fixture = LiveSmokeConfig.fixtureProblem(SmokeTree.Part::bytes);
        if (fixture != null) {
            fail("live smoke test refused before building any request: " + fixture);
        }
        run(decision);
    }

    private void run(LiveSmokeConfig.Decision decision) throws IOException {
        Path workspace = directory.resolve("ws");
        Path profile = Files.writeString(directory.resolve("profile.json"), profile(decision));
        Clock clock = Clock.systemUTC();
        TranslationProvider provider = provider(decision, clock);
        BigDecimal share = decision.budget().divide(BigDecimal.valueOf(SmokeTree.PARTS.size()), 6,
                RoundingMode.DOWN);
        int sent = 0;
        for (SmokeTree.Part part : SmokeTree.PARTS) {
            Path tree = Files.write(directory.resolve(part.dataset() + ".jsonl"), part.bytes());
            TestImports.importService().importSnapshot(new ImportRequest("jsonl", part.dataset(), tree, workspace,
                    null, null, List.of(ProviderPlans.PERMITTED)));
            ProviderPlans.Stored plan = ProviderPlans.create(part.dataset(), workspace, profile);
            List<ProviderRequest> requests = new RequestBuilder(provider)
                    .build(ProviderPlans.context(workspace, plan.planId())).requests();
            for (ProviderRequest request : requests) {
                if (sent == LiveSmokeConfig.MAX_REQUESTS_PER_PROVIDER) {
                    break;
                }
                sent++;
                send(decision, provider, plan, request, share, workspace, clock);
            }
        }
        System.out.println("live smoke: provider=" + decision.provider().id() + " contract="
                + provider.contract().contractVersion() + " verifiedOn=" + provider.contract().verifiedOn()
                + " requests=" + sent);
    }

    private static void send(LiveSmokeConfig.Decision decision, TranslationProvider provider,
            ProviderPlans.Stored plan, ProviderRequest request, BigDecimal share, Path workspace, Clock clock) {
        String reservation = "smoke-" + plan.planId();
        InMemoryReservationLedger ledger = new InMemoryReservationLedger().reserve(new BudgetReservation(reservation,
                new BudgetReservation.Scope(plan.planId(), plan.digest(), decision.provider(), Operation.TRANSLATE),
                decision.currency(), share));
        PermitRegistry registry = new PermitRegistry(clock);
        DispatchGate gate = new DispatchGate(new WorkspacePlanContexts(TestMemory.STORAGE,
                new PlanContextLoader(new JsonProfileReader()), workspace), new ProviderBinding(provider, null),
                new EnvironmentCredentials(), ledger, registry, clock, DispatchSettings.DEFAULT);
        OptIn optIn = new OptIn(decision.provider(), plan.planId(), plan.digest(), EnumSet.of(Operation.TRANSLATE));
        DispatchGate.Decision authorized = gate.authorize(AuthorizationRequest.translate(plan.planId(),
                plan.digest(), request.requestId(), optIn, reservation));
        assertThat(authorized.issued()).as(String.valueOf(authorized.refusal())).isTrue();

        ProviderOutcome outcome = new DispatchService(gate, registry, clock).translate(authorized.authorized(),
                provider);

        assertThat(outcome).as(String.valueOf(outcome)).isInstanceOf(ProviderOutcome.Translated.class);
        ProviderOutcome.Translated translated = (ProviderOutcome.Translated) outcome;
        assertThat(translated.translations()).hasSize(request.items().size());
        assertThat(authorized.authorized().prepared().settingsFingerprint()).isEqualTo(provider.settingsFingerprint());
        System.out.println("live smoke request: items=" + request.items().size() + " usage=" + translated.usage());
    }

    private static TranslationProvider provider(LiveSmokeConfig.Decision decision, Clock clock) {
        EnvironmentCredentials credentials = new EnvironmentCredentials();
        OfficialDestinations official = new OfficialDestinations();
        if (decision.provider() == ProviderName.DEEPL) {
            String key = System.getenv(EnvironmentCredentials.DEEPL_VARIABLE);
            DeepLSettings.Plan plan = key.endsWith(":fx") ? DeepLSettings.Plan.FREE : DeepLSettings.Plan.PRO;
            return new DeepLProvider(new DeepLSettings(plan, "quality_optimized", DeepLSettings.MAX_TEXTS,
                    DeepLSettings.MAX_BYTES, false, 1, 10, 30, 60, 1_048_576), DispatchSettings.DEFAULT, official,
                    credentials, clock);
        }
        return new OpenAiProvider(new OpenAiSettings(decision.model(), 1000, 10, 50_000, 50L, null, null, null, 10,
                120, 180, 1_048_576), DispatchSettings.DEFAULT, official, credentials, clock);
    }

    private static String profile(LiveSmokeConfig.Decision decision) {
        String date = LocalDate.now(Clock.systemUTC()).toString();
        String head = "{\"format\":\"repertory-estimate-profile\",\"formatVersion\":1,\"roles\":{\"translation\":{";
        if (decision.provider() == ProviderName.DEEPL) {
            return head + "\"provider\":\"deepl\",\"model\":\"quality_optimized\",\"price\":{\"unit\":\"CHARACTER\","
                    + "\"currency\":\"" + decision.currency() + "\",\"effectiveDate\":\"" + date + "\",\"perMillion\":\""
                    + decision.price() + "\"},\"billedComponents\":[\"SOURCE\"]}}}";
        }
        String[] prices = decision.price().split(":");
        return head + "\"provider\":\"openai\",\"model\":\"" + decision.model() + "\",\"price\":{\"unit\":\"TOKEN\","
                + "\"currency\":\"" + decision.currency() + "\",\"effectiveDate\":\"" + date + "\",\"inputPerMillion\":\""
                + prices[0] + "\",\"outputPerMillion\":\"" + prices[1] + "\"},\"tokens\":{\"codePointsPerToken\":\"1\","
                + "\"requestOverheadTokens\":50,\"itemOverheadTokens\":10,\"outputTokensPerItem\":50}}}}";
    }
}
