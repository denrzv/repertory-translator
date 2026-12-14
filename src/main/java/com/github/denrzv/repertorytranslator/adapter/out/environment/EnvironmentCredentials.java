package com.github.denrzv.repertorytranslator.adapter.out.environment;

import com.github.denrzv.repertorytranslator.application.provider.CredentialSource;
import com.github.denrzv.repertorytranslator.domain.provider.Credential;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.util.Optional;
import java.util.function.UnaryOperator;

/**
 * Reads {@code DEEPL_AUTH_KEY} and {@code OPENAI_API_KEY} from the environment, only when asked. The mock has no
 * credential. Values are never logged or rendered.
 */
public final class EnvironmentCredentials implements CredentialSource {

    public static final String DEEPL_VARIABLE = "DEEPL_AUTH_KEY";
    public static final String OPENAI_VARIABLE = "OPENAI_API_KEY";

    private final UnaryOperator<String> environment;

    public EnvironmentCredentials() {
        this(System::getenv);
    }

    /** With another environment, for tests. */
    public EnvironmentCredentials(UnaryOperator<String> environment) {
        this.environment = environment;
    }

    /** The variable that holds a provider's credential, if it has one. */
    public static Optional<String> variable(ProviderName provider) {
        return switch (provider) {
            case DEEPL -> Optional.of(DEEPL_VARIABLE);
            case OPENAI -> Optional.of(OPENAI_VARIABLE);
            case MOCK -> Optional.empty();
        };
    }

    @Override
    public boolean present(ProviderName provider) {
        return read(provider).isPresent();
    }

    @Override
    public Optional<Credential> read(ProviderName provider) {
        return variable(provider).map(environment).filter(v -> !v.isEmpty()).map(Credential::new);
    }
}
