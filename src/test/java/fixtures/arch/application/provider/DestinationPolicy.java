package fixtures.arch.application.provider;

/** Architecture fixture: stands in for the destination policy port. */
public interface DestinationPolicy {
    boolean allows(String destination);
}
