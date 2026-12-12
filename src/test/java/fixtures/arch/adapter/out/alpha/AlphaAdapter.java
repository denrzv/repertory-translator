package fixtures.arch.adapter.out.alpha;

import fixtures.arch.adapter.out.beta.BetaAdapter;

/** Architecture fixture: an outbound adapter that depends on another outbound adapter. */
public final class AlphaAdapter {
    public BetaAdapter peer() {
        return new BetaAdapter();
    }
}
