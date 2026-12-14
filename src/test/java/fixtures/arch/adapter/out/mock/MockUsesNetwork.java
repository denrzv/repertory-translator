package fixtures.arch.adapter.out.mock;

import java.net.URI;

/** Architecture fixture: a mock adapter that touches a network API. */
public final class MockUsesNetwork {
    public URI target() {
        return URI.create("https://example.invalid/");
    }
}
