package com.github.denrzv.repertorytranslator.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaConstructorCall;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.lang.ArchRule;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;
import java.nio.channels.SocketChannel;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.Set;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.KeyManager;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;

/**
 * Architecture rules, parameterized by base package so the same rule definitions are evaluated against the
 * production code and against violating fixtures (design D5).
 */
final class ArchitectureRules {

    static final String PRODUCTION_BASE = "com.github.denrzv.repertorytranslator";
    private static final String HTTP_ADAPTER = "adapter.out.http";
    private static final String ENVIRONMENT_ADAPTER = "adapter.out.environment";
    private static final String PROVIDER_DOMAIN = "domain.provider.";
    private static final String PROVIDER_APPLICATION = "application.provider.";
    private static final String EXECUTION_DOMAIN = "domain.execution.";
    private static final String EXECUTION_APPLICATION = "application.execution.";
    private static final String ACCOUNTING_LEDGER = "application.accounting.ReservationLedger";
    private static final Set<String> ACCOUNTING_WRITES = Set.of("reconcileNotTransmitted", "reconcileSettled",
            "reconcileHeld", "ownerSettle", "ownerRelease");

    private final String base;

    ArchitectureRules(String base) {
        this.base = base;
    }

    private String pkg(String layer) {
        return base + "." + layer + "..";
    }

    String entryPoint() {
        return base + ".bootstrap.Main";
    }

    /** Rule 0: every class resides in a known layer. */
    ArchRule packagePlacement() {
        return classes()
                .should().resideInAnyPackage(
                        pkg("domain"), pkg("application"), pkg("adapter.in"), pkg("adapter.out"), pkg("bootstrap"))
                .as("every production class resides in a known layer under " + base);
    }

    /** Rule 1: inward dependency direction between layers. */
    ArchRule layeredArchitecture() {
        return com.tngtech.archunit.library.Architectures.layeredArchitecture()
                .consideringOnlyDependenciesInLayers()
                .withOptionalLayers(true)
                .layer("Domain").definedBy(pkg("domain"))
                .layer("Application").definedBy(pkg("application"))
                .layer("InboundAdapters").definedBy(pkg("adapter.in"))
                .layer("OutboundAdapters").definedBy(pkg("adapter.out"))
                .layer("Bootstrap").definedBy(pkg("bootstrap"))
                .whereLayer("Domain").mayNotAccessAnyLayer()
                .whereLayer("Application").mayOnlyAccessLayers("Domain")
                .whereLayer("InboundAdapters").mayOnlyAccessLayers("Application", "Domain")
                .whereLayer("OutboundAdapters").mayOnlyAccessLayers("Application", "Domain")
                .whereLayer("Bootstrap").mayNotBeAccessedByAnyLayer();
    }

    /** Rule 2a: distinct inbound adapters (sub-packages of {@code adapter.in}) do not depend on each other. */
    ArchRule inboundAdaptersIndependent() {
        return adaptersIndependent("adapter.in");
    }

    /**
     * Rule 2b: distinct outbound adapters (sub-packages of {@code adapter.out}) do not depend on each other, except
     * on the shared, hardened HTTP transport in {@code adapter.out.http} (add-translation-providers, design D1).
     */
    ArchRule outboundAdaptersIndependent() {
        return slices().matching(base + ".adapter.out.(*)..")
                .namingSlices("adapter.out adapter '$1'")
                .should().notDependOnEachOther()
                .ignoreDependency(com.tngtech.archunit.base.DescribedPredicate.alwaysTrue(),
                        resideInAnyPackage(pkg(HTTP_ADAPTER)))
                .allowEmptyShould(true)
                .as("distinct adapter.out adapters do not depend on each other, except on adapter.out.http");
    }

    private ArchRule adaptersIndependent(String side) {
        return slices().matching(base + "." + side + ".(*)..")
                .namingSlices(side + " adapter '$1'")
                .should().notDependOnEachOther()
                .allowEmptyShould(true)
                .as("distinct " + side + " adapters do not depend on each other");
    }

    /** Rule 3: the domain depends only on the Java standard library (minus networking, SQL and desktop APIs). */
    ArchRule frameworkFreeDomain() {
        return classes().that().resideInAPackage(pkg("domain"))
                .should().onlyDependOnClassesThat(
                        resideInAnyPackage("java..", pkg("domain"))
                                .and(not(resideInAnyPackage("java.net..", "java.sql..", "java.awt..", "javax.swing.."))))
                .allowEmptyShould(true);
    }

    /** Rule 4: network client APIs are used only in outbound adapters. */
    ArchRule networkOnlyInOutboundAdapters() {
        return noClasses().that().resideOutsideOfPackage(pkg("adapter.out"))
                .should().dependOnClassesThat().resideInAnyPackage("java.net.http..")
                .orShould().dependOnClassesThat().belongToAnyOf(
                        Socket.class, ServerSocket.class, DatagramSocket.class, SocketChannel.class,
                        URLConnection.class, HttpURLConnection.class)
                .orShould().callMethod(URL.class, "openConnection")
                .orShould().callMethod(URL.class, "openStream")
                .as("network client APIs are used only in outbound adapters");
    }

    /** Rule 4b: memory and glossary never depend on planning, which consumes them (translation-planning). */
    ArchRule planningIsDownstream() {
        return noClasses().that().resideInAnyPackage(pkg("application.memory"), pkg("application.glossary"))
                .should().dependOnClassesThat().resideInAPackage(pkg("application.planning"))
                .as("application.memory and application.glossary do not depend on application.planning");
    }

    /** Rule 5: no Spring. */
    ArchRule noSpring() {
        return noClasses().should().dependOnClassesThat().resideInAnyPackage("org.springframework..")
                .as("no class depends on Spring (ADR-001)");
    }

    /** Rule 6: only the entry point touches the standard streams; nobody prints stack traces (design D4a). */
    ArchRule protectedDiagnosticChannel() {
        return noClasses().that().doNotHaveFullyQualifiedName(entryPoint())
                .should(ACCESS_STANDARD_STREAMS)
                .orShould().callMethod(System.class, "console")
                .as("only " + entryPoint() + " accesses System.out/System.err/System.console() or prints stack traces");
    }

    private String type(String relativeName) {
        return base + "." + relativeName;
    }

    private static DescribedPredicate<JavaConstructorCall> constructs(String typeName) {
        return DescribedPredicate.describe("a constructor of " + typeName,
                call -> call.getTargetOwner().getName().equals(typeName));
    }

    private ArchRule onlyCreatedBy(String created, String creator) {
        String createdName = type(created);
        String creatorName = type(creator);
        return noClasses().that().doNotHaveFullyQualifiedName(creatorName)
                .and().doNotHaveFullyQualifiedName(createdName)
                .should().callConstructorWhere(constructs(createdName))
                .as("only " + creatorName + " creates " + createdName);
    }

    /** Rule 7a: only the dispatch gate issues permits (add-translation-providers, design D1). */
    ArchRule onlyGateCreatesPermits() {
        return onlyCreatedBy(PROVIDER_DOMAIN + "DispatchPermit", PROVIDER_APPLICATION + "DispatchGate");
    }

    /** Rule 7b: only the dispatch gate creates the authorized pair. */
    ArchRule onlyGateCreatesAuthorized() {
        return onlyCreatedBy(PROVIDER_DOMAIN + "Authorized", PROVIDER_APPLICATION + "DispatchGate");
    }

    /** Rule 7c: only the permit registry consumes permits. */
    ArchRule onlyRegistryConsumesPermits() {
        return onlyCreatedBy(PROVIDER_DOMAIN + "ConsumedPermit", PROVIDER_APPLICATION + "PermitRegistry");
    }

    /** Rule 7d: only the glossary resolver verifies DeepL glossaries. */
    ArchRule onlyResolverVerifiesGlossaries() {
        return onlyCreatedBy(PROVIDER_DOMAIN + "VerifiedGlossary", PROVIDER_APPLICATION + "GlossaryResolver");
    }

    /** Rule 7e: only the run orchestrator creates persisted attempts (execute-translation-runs, design D1). */
    ArchRule onlyOrchestratorCreatesAttempts() {
        return onlyCreatedBy(EXECUTION_DOMAIN + "Attempt", EXECUTION_APPLICATION + "RunOrchestrator");
    }

    /** Rule 7f: only the run orchestrator creates persisted translation candidates. */
    ArchRule onlyOrchestratorCreatesCandidates() {
        return onlyCreatedBy(EXECUTION_DOMAIN + "TranslationCandidate",
                EXECUTION_APPLICATION + "RunOrchestrator");
    }

    /**
     * Rule 7g: only the usage reconciler and owner reconciliation service write accounting events through the
     * persistent reservation ledger (execute-translation-runs, design D1). Initial reservation seeding is a
     * separate reservation operation handled by the run orchestrator.
     */
    ArchRule onlyReconcilersWriteAccountingEvents() {
        String ledgerName = type(ACCOUNTING_LEDGER);
        DescribedPredicate<JavaMethodCall> writes = DescribedPredicate.describe(
                "calls an accounting-event write on " + ledgerName,
                call -> call.getTargetOwner().getName().equals(ledgerName)
                        && ACCOUNTING_WRITES.contains(call.getName()));
        return noClasses().that().doNotHaveFullyQualifiedName(type("application.accounting.UsageReconciler"))
                .and().doNotHaveFullyQualifiedName(type(EXECUTION_APPLICATION + "ReconcileService"))
                .should().callMethodWhere(writes)
                .as("only UsageReconciler and ReconcileService write accounting events");
    }

    /** Rule 8a: the JDK HTTP client is used only by the shared transport and the DeepL and OpenAI adapters. */
    ArchRule httpClientOnlyInProviderAdapters() {
        return noClasses().that().resideOutsideOfPackages(pkg(HTTP_ADAPTER), pkg("adapter.out.deepl"),
                        pkg("adapter.out.openai"))
                .should().dependOnClassesThat().resideInAnyPackage("java.net.http..")
                .allowEmptyShould(true)
                .as("java.net.http is used only in adapter.out.http, adapter.out.deepl and adapter.out.openai");
    }

    /** Rule 8b: the mock adapter uses no network API at all. */
    ArchRule mockUsesNoNetwork() {
        return noClasses().that().resideInAPackage(pkg("adapter.out.mock"))
                .should().dependOnClassesThat().resideInAnyPackage("java.net..", "javax.net..")
                .allowEmptyShould(true)
                .as("adapter.out.mock uses no network API");
    }

    /** Rule 9: only the environment adapter reads environment variables. */
    ArchRule environmentOnlyInEnvironmentAdapter() {
        return noClasses().that().resideOutsideOfPackage(pkg(ENVIRONMENT_ADAPTER))
                .should().callMethod(System.class, "getenv")
                .orShould().callMethod(System.class, "getenv", String.class)
                .as("System.getenv is called only in adapter.out.environment");
    }

    /** Rule 10a: production code has no destination policy but the official one, so no loopback policy. */
    ArchRule onlyOfficialDestinationPolicy() {
        return classes().that().implement(type(PROVIDER_APPLICATION + "DestinationPolicy"))
                .should().haveFullyQualifiedName(type(HTTP_ADAPTER + ".OfficialDestinations"))
                .allowEmptyShould(true)
                .as("OfficialDestinations is the only production DestinationPolicy");
    }

    /** Rule 10b: the environment reader is the only production credential source. */
    ArchRule onlyEnvironmentCredentials() {
        return classes().that().implement(type(PROVIDER_APPLICATION + "CredentialSource"))
                .should().resideInAPackage(pkg(ENVIRONMENT_ADAPTER))
                .allowEmptyShould(true)
                .as("the environment reader is the only production CredentialSource");
    }

    /** Rule 11: no custom trust manager, hostname verifier or SSL context. */
    ArchRule noCustomTls() {
        return noClasses().should().dependOnClassesThat().areAssignableTo(TrustManager.class)
                .orShould().dependOnClassesThat().areAssignableTo(HostnameVerifier.class)
                .orShould().callMethod(SSLContext.class, "init", KeyManager[].class, TrustManager[].class,
                        SecureRandom.class)
                .orShould().callMethod(java.net.http.HttpClient.Builder.class, "sslContext", SSLContext.class)
                .orShould().callMethod(javax.net.ssl.TrustManagerFactory.class, "init", KeyStore.class)
                .as("production code has no custom trust manager, hostname verifier or SSL context");
    }
}
