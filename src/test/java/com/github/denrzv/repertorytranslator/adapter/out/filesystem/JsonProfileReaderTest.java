package com.github.denrzv.repertorytranslator.adapter.out.filesystem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.denrzv.repertorytranslator.application.importing.InputRejected;
import com.github.denrzv.repertorytranslator.application.importing.InvalidRequest;
import com.github.denrzv.repertorytranslator.application.planning.ProfileReader;
import com.github.denrzv.repertorytranslator.domain.estimate.Component;
import com.github.denrzv.repertorytranslator.domain.estimate.EstimateProfile;
import com.github.denrzv.repertorytranslator.domain.estimate.RoleName;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Strict estimate profile reading (design D1, D6). */
class JsonProfileReaderTest {

    private static final Path EXAMPLE = Path.of("examples/estimate-profile.example.json");
    private static final Path FULL = Path.of("src/test/resources/planning/profile-full.json");
    private static final String HEAD = "{\"format\":\"repertory-estimate-profile\",\"formatVersion\":1";

    private final JsonProfileReader reader = new JsonProfileReader();

    @TempDir
    Path dir;

    @Test
    void exampleProfileParsesAndIsMarkedFictitious() throws IOException, NoSuchAlgorithmException {
        byte[] before = Files.readAllBytes(EXAMPLE);
        ProfileReader.LoadedProfile loaded = reader.read(EXAMPLE);

        assertThat(loaded.profile().note()).contains("FICTITIOUS");
        assertThat(loaded.profile().roles()).containsOnlyKeys(RoleName.values());
        assertThat(loaded.sha256()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(before)));
        assertThat(Files.readAllBytes(EXAMPLE)).as("input unchanged").isEqualTo(before);
        var full = reader.read(FULL).profile();
        var example = loaded.profile().roles();
        assertThat(example.get(RoleName.TRANSLATION).billedComponents())
                .as("DeepL bills source text only, not context or glossary terms").containsExactly(Component.SOURCE);
        assertThat(full.roles().get(RoleName.TRANSLATION).billedComponents())
                .containsExactlyInAnyOrder(Component.SOURCE, Component.CONTEXT);
        var translation = full.roles().get(RoleName.TRANSLATION);
        assertThat(example.get(RoleName.TRANSLATION)).isEqualTo(new EstimateProfile.Role(translation.provider(),
                translation.model(), translation.price(), java.util.EnumSet.of(Component.SOURCE),
                translation.tokens()));
        assertThat(example.get(RoleName.VERIFICATION)).isEqualTo(full.roles().get(RoleName.VERIFICATION));
        assertThat(example.get(RoleName.REPAIR)).isEqualTo(full.roles().get(RoleName.REPAIR));
        assertThat(full.assumptions()).isEqualTo(loaded.profile().assumptions());
        assertThat(full.batching()).isEqualTo(loaded.profile().batching());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "'{\"format\":\"repertory-estimate-profile\",\"format\":\"x\",\"formatVersion\":1}'|duplicate field",
        "'" + HEAD + ",\"extra\":1}'|unknown field extra",
        "'" + HEAD + ",\"assumptions\":{\"outputCodePointRatio\":1.3}}'|decimal string",
        "'" + HEAD + ",\"assumptions\":{\"maxRepairAttempts\":\"2\"}}'|must be an integer",
        "'{\"format\":\"other\",\"formatVersion\":1}'|format must be",
        "'" + HEAD + "} trailing'|not valid JSON",
        "'" + HEAD + ",\"assumptions\":{\"maxRepairAttempts\":3}}'|at most 2 repair attempts"})
    void malformedProfilesAreRejectedInput(String json, String fragment) throws IOException {
        Path file = dir.resolve("profile.json");
        Files.writeString(file, json, StandardCharsets.UTF_8);

        assertThatThrownBy(() -> reader.read(file)).isInstanceOf(InputRejected.class).hasMessageContaining(fragment)
                .hasMessageContaining("profile.json");
    }

    @Test
    void byteOrderMarkAndOversizedFilesAreRejected() throws IOException {
        Path bom = dir.resolve("bom.json");
        Files.write(bom, ("﻿" + HEAD + "}").getBytes(StandardCharsets.UTF_8));
        assertThatThrownBy(() -> reader.read(bom)).isInstanceOf(InputRejected.class)
                .hasMessageContaining("byte-order mark");

        Path large = dir.resolve("large.json");
        Files.write(large, new byte[JsonProfileReader.MAX_BYTES + 1]);
        assertThatThrownBy(() -> reader.read(large)).isInstanceOf(InputRejected.class)
                .hasMessageContaining("larger than 1 MiB");
    }

    @Test
    void missingFileIsAnInvalidRequest() {
        assertThatThrownBy(() -> reader.read(dir.resolve("missing.json"))).isInstanceOf(InvalidRequest.class)
                .hasMessageContaining("does not exist");
    }
}
