package com.github.denrzv.repertorytranslator.architecture;

import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.EvaluationResult;
import fixtures.arch.UnlayeredClass;
import fixtures.arch.adapter.in.batch.BatchAdapter;
import fixtures.arch.adapter.in.cli.InboundUsesOutbound;
import fixtures.arch.adapter.in.watch.WatchUsesBatch;
import fixtures.arch.adapter.out.alpha.AlphaAdapter;
import fixtures.arch.adapter.out.beta.BetaAdapter;
import fixtures.arch.application.ApplicationUsesHttp;
import fixtures.arch.application.ApplicationUsesSpring;
import fixtures.arch.application.ApplicationWritesStreams;
import fixtures.arch.domain.DomainUsesAdapter;
import fixtures.arch.domain.DomainUsesCliLibrary;
import fixtures.arch.unknown.StrayClass;
import fixtures.arch.adapter.out.alpha.ForgesGateValues;
import fixtures.arch.adapter.out.alpha.LoopbackPolicy;
import fixtures.arch.adapter.out.alpha.ReadsEnvironment;
import fixtures.arch.adapter.out.deepl.DeepLUsesTransport;
import fixtures.arch.adapter.out.http.TrustsEverything;
import fixtures.arch.adapter.out.mock.MockUsesNetwork;
import fixtures.arch.application.provider.CredentialSource;
import fixtures.arch.application.provider.DestinationPolicy;
import fixtures.arch.domain.provider.Authorized;
import fixtures.arch.domain.provider.ConsumedPermit;
import fixtures.arch.domain.provider.DispatchPermit;
import fixtures.arch.application.accounting.ReservationLedger;
import fixtures.arch.application.execution.ForgesAccounting;
import fixtures.arch.application.execution.ForgesExecutionValues;
import fixtures.arch.domain.execution.Attempt;
import fixtures.arch.domain.execution.TranslationCandidate;
import fixtures.arch.domain.provider.VerifiedGlossary;
import misplaced.fixture.MisplacedClass;
import org.junit.jupiter.api.Test;

/**
 * Proves that each architecture rule can fail: every rule is evaluated against a deliberately violating fixture.
 * Fixtures live under the test-only base package {@code fixtures.arch}, plus {@code misplaced.fixture}.
 */
class ArchitectureRulesNonVacuityTest {

    private static final ArchitectureRules PRODUCTION_RULES = new ArchitectureRules(ArchitectureRules.PRODUCTION_BASE);
    private static final ArchitectureRules FIXTURE_RULES = new ArchitectureRules("fixtures.arch");

    private static JavaClasses fixtures(Class<?>... classes) {
        return new ClassFileImporter().importClasses(classes);
    }

    private static void assertViolates(ArchRule rule, JavaClasses classes, String expectedFragment) {
        EvaluationResult result = rule.evaluate(classes);
        assertThat(result.hasViolation()).as("rule must report a violation: %s", rule.getDescription()).isTrue();
        assertThat(result.getFailureReport().getDetails()).anyMatch(detail -> detail.contains(expectedFragment));
    }

    @Test
    void placementDetectsClassOutsideProductionBasePackage() {
        assertViolates(PRODUCTION_RULES.packagePlacement(), fixtures(MisplacedClass.class),
                MisplacedClass.class.getName());
    }

    @Test
    void placementDetectsClassInBasePackageOrUnknownSubPackage() {
        JavaClasses classes = fixtures(UnlayeredClass.class, StrayClass.class);
        assertViolates(FIXTURE_RULES.packagePlacement(), classes, UnlayeredClass.class.getName());
        assertViolates(FIXTURE_RULES.packagePlacement(), classes, StrayClass.class.getName());
    }

    @Test
    void layeringDetectsDomainDependingOnAdapter() {
        assertViolates(FIXTURE_RULES.layeredArchitecture(), fixtures(DomainUsesAdapter.class, BetaAdapter.class),
                DomainUsesAdapter.class.getName());
    }

    @Test
    void layeringDetectsInboundAdapterDependingOnOutboundAdapter() {
        assertViolates(FIXTURE_RULES.layeredArchitecture(), fixtures(InboundUsesOutbound.class, BetaAdapter.class),
                InboundUsesOutbound.class.getName());
    }

    @Test
    void sliceRuleDetectsInboundAdaptersDependingOnEachOther() {
        assertViolates(FIXTURE_RULES.inboundAdaptersIndependent(), fixtures(WatchUsesBatch.class, BatchAdapter.class),
                WatchUsesBatch.class.getName());
    }

    @Test
    void sliceRuleDetectsOutboundAdaptersDependingOnEachOther() {
        assertViolates(FIXTURE_RULES.outboundAdaptersIndependent(), fixtures(AlphaAdapter.class, BetaAdapter.class),
                AlphaAdapter.class.getName());
    }

    @Test
    void domainRuleDetectsCliLibrary() {
        assertViolates(FIXTURE_RULES.frameworkFreeDomain(), fixtures(DomainUsesCliLibrary.class),
                DomainUsesCliLibrary.class.getName());
    }

    @Test
    void networkRuleDetectsHttpClientOutsideOutboundAdapters() {
        assertViolates(FIXTURE_RULES.networkOnlyInOutboundAdapters(), fixtures(ApplicationUsesHttp.class),
                ApplicationUsesHttp.class.getName());
    }

    @Test
    void planningRuleDetectsMemoryDependingOnPlanning() {
        assertViolates(FIXTURE_RULES.planningIsDownstream(),
                fixtures(fixtures.arch.application.memory.MemoryUsesPlanning.class,
                        fixtures.arch.application.planning.PlanningService.class),
                fixtures.arch.application.memory.MemoryUsesPlanning.class.getName());
    }

    @Test
    void springRuleDetectsSpringDependency() {
        assertViolates(FIXTURE_RULES.noSpring(), fixtures(ApplicationUsesSpring.class),
                ApplicationUsesSpring.class.getName());
    }

    @Test
    void channelRuleDetectsStandardStreamsAndPrintStackTrace() {
        JavaClasses classes = fixtures(ApplicationWritesStreams.class);
        assertViolates(FIXTURE_RULES.protectedDiagnosticChannel(), classes, "System.err");
        assertViolates(FIXTURE_RULES.protectedDiagnosticChannel(), classes, "printStackTrace");
    }

    @Test
    void sharedHttpTransportIsAnAllowedOutboundDependency() {
        assertThat(FIXTURE_RULES.outboundAdaptersIndependent().evaluate(fixtures(DeepLUsesTransport.class,
                TrustsEverything.class)).hasViolation()).isFalse();
    }

    @Test
    void creationRulesDetectForgedGateValues() {
        JavaClasses classes = fixtures(ForgesGateValues.class, DispatchPermit.class, Authorized.class,
                ConsumedPermit.class, VerifiedGlossary.class);
        assertViolates(FIXTURE_RULES.onlyGateCreatesPermits(), classes, DispatchPermit.class.getName());
        assertViolates(FIXTURE_RULES.onlyGateCreatesAuthorized(), classes, Authorized.class.getName());
        assertViolates(FIXTURE_RULES.onlyRegistryConsumesPermits(), classes, ConsumedPermit.class.getName());
        assertViolates(FIXTURE_RULES.onlyResolverVerifiesGlossaries(), classes, VerifiedGlossary.class.getName());
    }

    @Test
    void executionRulesDetectForgedAttemptsAndCandidates() {
        JavaClasses classes = fixtures(ForgesExecutionValues.class, Attempt.class, TranslationCandidate.class);
        assertViolates(FIXTURE_RULES.onlyOrchestratorCreatesAttempts(), classes, Attempt.class.getName());
        assertViolates(FIXTURE_RULES.onlyOrchestratorCreatesCandidates(), classes,
                TranslationCandidate.class.getName());
    }

    @Test
    void accountingRuleDetectsUnauthorizedEventWriter() {
        JavaClasses classes = fixtures(ForgesAccounting.class, ReservationLedger.class);
        assertViolates(FIXTURE_RULES.onlyReconcilersWriteAccountingEvents(), classes,
                ForgesAccounting.class.getName());
    }

    @Test
    void httpRuleDetectsClientOutsideProviderAdapters() {
        assertViolates(FIXTURE_RULES.httpClientOnlyInProviderAdapters(), fixtures(ReadsEnvironment.class),
                ReadsEnvironment.class.getName());
        assertThat(FIXTURE_RULES.httpClientOnlyInProviderAdapters().evaluate(fixtures(TrustsEverything.class))
                .hasViolation()).as("adapter.out.http may use the client").isFalse();
    }

    @Test
    void mockRuleDetectsNetworkApi() {
        assertViolates(FIXTURE_RULES.mockUsesNoNetwork(), fixtures(MockUsesNetwork.class),
                MockUsesNetwork.class.getName());
    }

    @Test
    void environmentRuleDetectsGetenvOutsideEnvironmentAdapter() {
        assertViolates(FIXTURE_RULES.environmentOnlyInEnvironmentAdapter(), fixtures(ReadsEnvironment.class),
                "getenv");
    }

    @Test
    void productionCodeHasNoLoopbackPolicy() {
        assertViolates(FIXTURE_RULES.onlyOfficialDestinationPolicy(), fixtures(LoopbackPolicy.class,
                DestinationPolicy.class), LoopbackPolicy.class.getName());
        assertViolates(FIXTURE_RULES.onlyEnvironmentCredentials(), fixtures(ReadsEnvironment.class,
                CredentialSource.class), ReadsEnvironment.class.getName());
    }

    @Test
    void tlsRuleDetectsCustomTrust() {
        JavaClasses classes = fixtures(TrustsEverything.class);
        assertViolates(FIXTURE_RULES.noCustomTls(), classes, "TrustManager");
        assertViolates(FIXTURE_RULES.noCustomTls(), classes, "HostnameVerifier");
        assertViolates(FIXTURE_RULES.noCustomTls(), classes, "SSLContext.init");
        assertViolates(FIXTURE_RULES.noCustomTls(), classes, "sslContext");
    }
}
