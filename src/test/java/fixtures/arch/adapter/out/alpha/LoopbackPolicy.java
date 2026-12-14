package fixtures.arch.adapter.out.alpha;

import fixtures.arch.application.provider.DestinationPolicy;

/** Architecture fixture: a loopback destination policy outside test code. */
public final class LoopbackPolicy implements DestinationPolicy {
    @Override
    public boolean allows(String destination) {
        return destination.startsWith("http://127.0.0.1");
    }
}
