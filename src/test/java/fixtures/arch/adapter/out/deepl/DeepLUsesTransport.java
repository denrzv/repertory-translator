package fixtures.arch.adapter.out.deepl;

import fixtures.arch.adapter.out.http.TrustsEverything;

/** Architecture fixture: a provider adapter that depends on the shared HTTP adapter, which is allowed. */
public final class DeepLUsesTransport {
    public TrustsEverything transport() {
        return new TrustsEverything();
    }
}
