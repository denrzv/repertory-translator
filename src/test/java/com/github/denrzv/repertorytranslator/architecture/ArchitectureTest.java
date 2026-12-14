package com.github.denrzv.repertorytranslator.architecture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import java.io.IOException;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Evaluates the architecture rules against the complete production output, imported by path rather than by
 * package, so classes in unexpected packages are analyzed too (design D5).
 */
class ArchitectureTest {

    private static final ArchitectureRules RULES = new ArchitectureRules(ArchitectureRules.PRODUCTION_BASE);

    private static Path productionDir;
    private static JavaClasses production;

    @BeforeAll
    static void importProduction() {
        String dir = System.getProperty("architecture.classes.dir");
        assertThat(dir).as("system property architecture.classes.dir (set by Surefire)").isNotBlank();
        productionDir = Path.of(dir);
        production = importAndGuard(productionDir, RULES.entryPoint());
    }

    /** Imports every class under {@code dir} and fails if the result cannot be the real production output. */
    static JavaClasses importAndGuard(Path dir, String entryPoint) {
        if (!Files.isDirectory(dir)) {
            throw new IllegalStateException("Architecture input is not a directory: " + dir);
        }
        JavaClasses classes = new ClassFileImporter().importPath(dir);
        if (classes.isEmpty()) {
            throw new IllegalStateException("Architecture input contains no classes: " + dir);
        }
        if (!classes.contain(entryPoint)) {
            throw new IllegalStateException("Architecture input lacks the entry point " + entryPoint + ": " + dir);
        }
        return classes;
    }

    @Test
    void importCoversEveryCompiledProductionClass() throws IOException {
        Set<String> compiled;
        try (Stream<Path> files = Files.walk(productionDir)) {
            compiled = files.filter(file -> file.toString().endsWith(".class"))
                    .map(file -> productionDir.relativize(file).toString()
                            .replace(java.io.File.separatorChar, '.')
                            .replaceAll("\\.class$", ""))
                    .collect(Collectors.toSet());
        }
        Set<String> imported = production.stream().map(JavaClass::getName).collect(Collectors.toSet());

        assertThat(imported).containsExactlyInAnyOrderElementsOf(compiled);
        assertThat(imported).contains(RULES.entryPoint());
        assertThat(imported)
                .as("test fixtures must never be part of the production import")
                .noneMatch(name -> name.startsWith("fixtures.") || name.startsWith("misplaced.")
                        || name.startsWith("org.springframework.") || name.contains(".architecture."));
    }

    @Test
    void guardRejectsEmptyOrWrongInput(@TempDir Path empty) throws URISyntaxException {
        assertThatThrownBy(() -> importAndGuard(empty, RULES.entryPoint()))
                .hasMessageContaining("contains no classes");
        assertThatThrownBy(() -> importAndGuard(empty.resolve("missing"), RULES.entryPoint()))
                .hasMessageContaining("not a directory");
        // Via URI, not URL.getPath(): the path form keeps percent-escapes (spaces, non-ASCII) and breaks on Windows.
        Path testClasses = Path.of(ArchitectureTest.class.getProtectionDomain().getCodeSource().getLocation().toURI());
        assertThatThrownBy(() -> importAndGuard(testClasses, RULES.entryPoint()))
                .hasMessageContaining("lacks the entry point");
    }

    @Test
    void classesResideInKnownLayers() {
        RULES.packagePlacement().check(production);
    }

    @Test
    void dependenciesPointInward() {
        RULES.layeredArchitecture().check(production);
    }

    @Test
    void inboundAdaptersDoNotDependOnEachOther() {
        RULES.inboundAdaptersIndependent().check(production);
    }

    @Test
    void outboundAdaptersDoNotDependOnEachOther() {
        RULES.outboundAdaptersIndependent().check(production);
    }

    @Test
    void domainIsFrameworkFree() {
        RULES.frameworkFreeDomain().check(production);
    }

    @Test
    void networkClientsOnlyInOutboundAdapters() {
        RULES.networkOnlyInOutboundAdapters().check(production);
    }

    @Test
    void planningIsDownstream() {
        RULES.planningIsDownstream().check(production);
    }

    @Test
    void noSpring() {
        RULES.noSpring().check(production);
    }

    @Test
    void onlyEntryPointTouchesStandardStreams() {
        RULES.protectedDiagnosticChannel().check(production);
    }

    @Test
    void onlyTheGateIssuesPermitsAndAuthorizations() {
        RULES.onlyGateCreatesPermits().check(production);
        RULES.onlyGateCreatesAuthorized().check(production);
    }

    @Test
    void onlyTheRegistryConsumesPermits() {
        RULES.onlyRegistryConsumesPermits().check(production);
    }

    @Test
    void onlyTheResolverVerifiesGlossaries() {
        RULES.onlyResolverVerifiesGlossaries().check(production);
    }

    @Test
    void onlyTheOrchestratorCreatesExecutionValues() {
        RULES.onlyOrchestratorCreatesAttempts().check(production);
        RULES.onlyOrchestratorCreatesCandidates().check(production);
    }

    @Test
    void onlyReconcilersWriteAccountingEvents() {
        RULES.onlyReconcilersWriteAccountingEvents().check(production);
    }

    @Test
    void httpClientOnlyInProviderAdapters() {
        RULES.httpClientOnlyInProviderAdapters().check(production);
        RULES.mockUsesNoNetwork().check(production);
    }

    @Test
    void environmentOnlyInEnvironmentAdapter() {
        RULES.environmentOnlyInEnvironmentAdapter().check(production);
    }

    @Test
    void productionHasOnlyOfficialPolicyAndEnvironmentCredentials() {
        RULES.onlyOfficialDestinationPolicy().check(production);
        RULES.onlyEnvironmentCredentials().check(production);
    }

    @Test
    void noCustomTls() {
        RULES.noCustomTls().check(production);
    }
}
