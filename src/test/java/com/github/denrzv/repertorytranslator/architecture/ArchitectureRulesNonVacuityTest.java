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
}
