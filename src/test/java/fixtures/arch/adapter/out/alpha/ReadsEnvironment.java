package fixtures.arch.adapter.out.alpha;

import fixtures.arch.application.provider.CredentialSource;
import java.net.http.HttpClient;

/** Architecture fixture: reads the environment and uses the HTTP client outside the permitted adapters. */
public final class ReadsEnvironment implements CredentialSource {
    @Override
    public boolean present(String provider) {
        return System.getenv(provider) != null && !System.getenv().isEmpty();
    }

    public HttpClient client() {
        return HttpClient.newHttpClient();
    }
}
