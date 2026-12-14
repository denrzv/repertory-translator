package com.github.denrzv.repertorytranslator.adapter.out.http;

import com.github.denrzv.repertorytranslator.application.provider.DestinationPolicy;
import com.github.denrzv.repertorytranslator.domain.provider.DeepLSettings;
import com.github.denrzv.repertorytranslator.domain.provider.Destination;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The only production destination policy (design D6): HTTPS on port 443 to the pinned official hosts with fixed
 * paths. Every official destination resolves to itself; settings cannot change a host, scheme, port or path.
 */
public final class OfficialDestinations implements DestinationPolicy {

    public static final String TRANSLATE_PATH = "/v2/translate";
    public static final String GLOSSARIES_PATH = "/v3/glossaries";
    public static final String RESPONSES_PATH = "/v1/responses";
    private static final Set<String> DEEPL_HOSTS = Set.of(DeepLSettings.PRO_HOST, DeepLSettings.FREE_HOST);
    private static final Pattern ENTRIES = Pattern.compile("/v3/glossaries/[A-Za-z0-9-]{1,64}/entries");
    private static final Pattern PAIR_QUERY = Pattern.compile("source_lang=[A-Z]{2}&target_lang=[A-Z]{2}");

    @Override
    public Destination resolve(Destination official) {
        return official;
    }

    @Override
    public boolean allows(Destination destination) {
        if (!Destination.HTTPS.equals(destination.scheme()) || destination.port() != Destination.HTTPS_PORT) {
            return false;
        }
        if (OpenAiSettings.HOST.equals(destination.host())) {
            return RESPONSES_PATH.equals(destination.path()) && destination.query() == null;
        }
        return DEEPL_HOSTS.contains(destination.host()) && deeplPath(destination);
    }

    private static boolean deeplPath(Destination destination) {
        if (ENTRIES.matcher(destination.path()).matches()) {
            return destination.query() != null && PAIR_QUERY.matcher(destination.query()).matches();
        }
        return destination.query() == null && (TRANSLATE_PATH.equals(destination.path())
                || GLOSSARIES_PATH.equals(destination.path()));
    }
}
