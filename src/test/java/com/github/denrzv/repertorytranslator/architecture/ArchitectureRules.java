package com.github.denrzv.repertorytranslator.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.not;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.GeneralCodingRules.ACCESS_STANDARD_STREAMS;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;

import com.tngtech.archunit.lang.ArchRule;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLConnection;
import java.nio.channels.SocketChannel;

/**
 * Architecture rules, parameterized by base package so the same rule definitions are evaluated against the
 * production code and against violating fixtures (design D5).
 */
final class ArchitectureRules {

    static final String PRODUCTION_BASE = "com.github.denrzv.repertorytranslator";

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

    /** Rule 2b: distinct outbound adapters (sub-packages of {@code adapter.out}) do not depend on each other. */
    ArchRule outboundAdaptersIndependent() {
        return adaptersIndependent("adapter.out");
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
}
