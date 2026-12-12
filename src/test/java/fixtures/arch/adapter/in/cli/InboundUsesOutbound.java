package fixtures.arch.adapter.in.cli;

import fixtures.arch.adapter.out.beta.BetaAdapter;

/** Architecture fixture: an inbound adapter that depends on an outbound adapter. */
public final class InboundUsesOutbound {
    public BetaAdapter outbound() {
        return new BetaAdapter();
    }
}
