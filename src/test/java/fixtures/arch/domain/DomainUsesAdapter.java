package fixtures.arch.domain;

import fixtures.arch.adapter.out.beta.BetaAdapter;

/** Architecture fixture: a domain class that depends on an adapter. */
public final class DomainUsesAdapter {
    public BetaAdapter adapter() {
        return new BetaAdapter();
    }
}
