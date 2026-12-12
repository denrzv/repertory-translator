package fixtures.arch.application;

import org.springframework.archfixture.FakeSpringBean;

/** Architecture fixture: application code that depends on a (fake) Spring type. */
public final class ApplicationUsesSpring {
    public FakeSpringBean bean() {
        return new FakeSpringBean();
    }
}
