package fixtures.arch.application;

import java.net.http.HttpClient;

/** Architecture fixture: application code that uses an HTTP client. */
public final class ApplicationUsesHttp {
    public HttpClient client() {
        return HttpClient.newHttpClient();
    }
}
