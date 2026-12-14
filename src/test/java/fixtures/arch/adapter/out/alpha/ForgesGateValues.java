package fixtures.arch.adapter.out.alpha;

import fixtures.arch.domain.provider.Authorized;
import fixtures.arch.domain.provider.ConsumedPermit;
import fixtures.arch.domain.provider.DispatchPermit;
import fixtures.arch.domain.provider.VerifiedGlossary;

/** Architecture fixture: an adapter that creates gate-issued values itself. */
public final class ForgesGateValues {
    public Object[] forge() {
        return new Object[] {new DispatchPermit(), new Authorized(), new ConsumedPermit(), new VerifiedGlossary()};
    }
}
