package com.github.denrzv.repertorytranslator.adapter.out.environment;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.domain.provider.ProviderName;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Task 8.1: credentials come only from DEEPL_AUTH_KEY and OPENAI_API_KEY, read on demand, never shown. */
class EnvironmentCredentialsTest {

    @Test
    void readsOnlyTheProviderVariableOnDemand() {
        List<String> asked = new ArrayList<>();
        Map<String, String> environment = Map.of(EnvironmentCredentials.DEEPL_VARIABLE, "synthetic-deepl-value",
                EnvironmentCredentials.OPENAI_VARIABLE, "");
        EnvironmentCredentials credentials = new EnvironmentCredentials(name -> {
            asked.add(name);
            return environment.get(name);
        });

        assertThat(asked).isEmpty();
        assertThat(credentials.read(ProviderName.DEEPL)).hasValueSatisfying(c -> {
            assertThat(c.value()).isEqualTo("synthetic-deepl-value");
            assertThat(c.toString()).doesNotContain("synthetic");
        });
        assertThat(credentials.present(ProviderName.OPENAI)).as("empty is missing").isFalse();
        assertThat(credentials.read(ProviderName.MOCK)).isEmpty();
        assertThat(asked).containsExactly(EnvironmentCredentials.DEEPL_VARIABLE,
                EnvironmentCredentials.OPENAI_VARIABLE);
    }
}
