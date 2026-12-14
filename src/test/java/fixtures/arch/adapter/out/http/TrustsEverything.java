package fixtures.arch.adapter.out.http;

import java.net.http.HttpClient;
import java.security.GeneralSecurityException;
import java.security.cert.X509Certificate;
import javax.net.ssl.HostnameVerifier;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSession;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

/** Architecture fixture: a custom trust manager, hostname verifier and SSL context. */
public final class TrustsEverything implements X509TrustManager, HostnameVerifier {
    @Override
    public void checkClientTrusted(X509Certificate[] chain, String authType) {
        // fixture: trusts everything
    }

    @Override
    public void checkServerTrusted(X509Certificate[] chain, String authType) {
        // fixture: trusts everything
    }

    @Override
    public X509Certificate[] getAcceptedIssuers() {
        return new X509Certificate[0];
    }

    @Override
    public boolean verify(String hostname, SSLSession session) {
        return true;
    }

    public HttpClient client() throws GeneralSecurityException {
        SSLContext context = SSLContext.getInstance("TLS");
        context.init(null, new TrustManager[] {this}, null);
        return HttpClient.newBuilder().sslContext(context).build();
    }
}
