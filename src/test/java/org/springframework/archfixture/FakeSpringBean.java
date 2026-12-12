package org.springframework.archfixture;

/**
 * Architecture fixture: stands in for a Spring type so the no-Spring rule can be proven non-vacuous without
 * adding Spring to the build. Test-only; Spring artifacts are banned by the enforcer.
 */
public final class FakeSpringBean {
}
