package fixtures.arch.application.provider;

/** Architecture fixture: stands in for the credential port. */
public interface CredentialSource {
    boolean present(String provider);
}
