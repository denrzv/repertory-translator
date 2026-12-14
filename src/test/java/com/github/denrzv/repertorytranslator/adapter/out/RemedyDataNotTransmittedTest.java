package com.github.denrzv.repertorytranslator.adapter.out;

import static org.assertj.core.api.Assertions.assertThat;

import com.github.denrzv.repertorytranslator.adapter.out.deepl.DeepLProvider;
import com.github.denrzv.repertorytranslator.adapter.out.http.OfficialDestinations;
import com.github.denrzv.repertorytranslator.adapter.out.mock.MockProvider;
import com.github.denrzv.repertorytranslator.adapter.out.openai.OpenAiProvider;
import com.github.denrzv.repertorytranslator.application.importing.ImportRequest;
import com.github.denrzv.repertorytranslator.application.provider.PlanDispatchContext;
import com.github.denrzv.repertorytranslator.application.provider.RequestBuilder;
import com.github.denrzv.repertorytranslator.application.provider.TranslationProvider;
import com.github.denrzv.repertorytranslator.domain.provider.DispatchSettings;
import com.github.denrzv.repertorytranslator.domain.provider.OpenAiSettings;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderFixtures;
import com.github.denrzv.repertorytranslator.domain.provider.ProviderRequest;
import com.github.denrzv.repertorytranslator.support.ProviderPlans;
import com.github.denrzv.repertorytranslator.support.RecordingCredentials;
import com.github.denrzv.repertorytranslator.support.SynthesisFixture;
import com.github.denrzv.repertorytranslator.support.TestImports;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Clock;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Task 2.3: "Remedy data never transmitted" — no payload carries remedies, grades, native IDs or row keys. */
class RemedyDataNotTransmittedTest {

    private static final String SYNTHESIS = "synthesis";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    /** Settings numbers the OpenAI body states; every other number would be data. */
    private static final Set<String> NUMERIC_SETTINGS = Set.of("max_output_tokens", "temperature");

    @TempDir
    Path data;
    @TempDir
    Path workspace;

    @Test
    void remedyDataNeverTransmitted() throws SQLException {
        Path fixture = SynthesisFixture.base().buildIn(data);
        TestImports.importService().importSnapshot(new ImportRequest(SYNTHESIS, SYNTHESIS, fixture, workspace, null,
                null, List.of(ProviderPlans.PERMITTED)));
        ProviderPlans.Stored plan = ProviderPlans.create(SYNTHESIS, workspace, ProviderPlans.EXAMPLE_PROFILE);
        PlanDispatchContext context = ProviderPlans.context(workspace, plan.planId());
        Set<String> forbidden = forbidden(fixture);
        context.items().forEach(i -> forbidden.add(i.item().rowKey()));
        assertThat(forbidden).contains("Rem-a.", "Remedium alpha", "200");
        assertThat(context.items()).isNotEmpty();

        OfficialDestinations official = new OfficialDestinations();
        RecordingCredentials credentials = new RecordingCredentials();
        List<TranslationProvider> providers = List.of(new MockProvider(DispatchSettings.DEFAULT),
                new DeepLProvider(ProviderFixtures.deepl(), DispatchSettings.DEFAULT, official, credentials,
                        Clock.systemUTC()),
                new OpenAiProvider(new OpenAiSettings("example-model", 2000, 50, 200_000, null, null, null, null, 1,
                        1, 2, 1_048_576), DispatchSettings.DEFAULT, official, credentials, Clock.systemUTC()));

        for (TranslationProvider provider : providers) {
            List<ProviderRequest> requests = new RequestBuilder(provider).build(context).requests();
            assertThat(requests).as(provider.contract().contractVersion()).isNotEmpty();
            for (ProviderRequest request : requests) {
                byte[] body = provider.prepare(request, null).body();
                String text = new String(body, StandardCharsets.UTF_8);
                List<String> values = new ArrayList<>();
                collect(MAPPER.readTree(body), null, values);
                assertThat(values).as(provider.contract().contractVersion()).doesNotContainAnyElementsOf(forbidden);
                assertThat(text.toLowerCase(java.util.Locale.ROOT)).doesNotContain("remed", "grade", "rem-");
            }
        }
        assertThat(credentials.reads()).as("preparing reads no credential").isZero();
    }

    /** Every remedy code, abbreviation and name, every grade and every native rubric ID of the source. */
    private static Set<String> forbidden(Path fixture) throws SQLException {
        Set<String> values = new HashSet<>();
        try (Connection connection = DriverManager.getConnection("jdbc:sqlite:" + fixture);
                Statement statement = connection.createStatement()) {
            read(statement, "SELECT code, abbreviation, full_name FROM remedy", values);
            read(statement, "SELECT remedy_code, grade FROM rubric_remedy", values);
            read(statement, "SELECT id FROM rubric", values);
        }
        values.remove(null);
        return values;
    }

    private static void read(Statement statement, String sql, Set<String> values) throws SQLException {
        try (ResultSet rows = statement.executeQuery(sql)) {
            int columns = rows.getMetaData().getColumnCount();
            while (rows.next()) {
                for (int i = 1; i <= columns; i++) {
                    values.add(rows.getString(i));
                }
            }
        }
    }

    /** Collects scalar values; numbers only outside the stated settings; nested JSON text is parsed too. */
    private static void collect(JsonNode node, String field, List<String> values) {
        if (node.isObject()) {
            for (Map.Entry<String, JsonNode> e : node.properties()) {
                collect(e.getValue(), e.getKey(), values);
            }
        } else if (node.isArray()) {
            node.forEach(n -> collect(n, field, values));
        } else if (node.isNumber()) {
            assertThat(NUMERIC_SETTINGS).as("number in field " + field).contains(field);
        } else if (node.isString()) {
            String value = node.stringValue();
            values.add(value);
            if (value.startsWith("{")) {
                collect(MAPPER.readTree(value), field, values);
            }
        }
    }
}
