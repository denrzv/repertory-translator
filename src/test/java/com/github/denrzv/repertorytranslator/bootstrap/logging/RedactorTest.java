package com.github.denrzv.repertorytranslator.bootstrap.logging;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class RedactorTest {

    @ParameterizedTest(name = "masks {1} in: {0}")
    @CsvSource(delimiter = '|', value = {
        "Authorization: Bearer abc123SECRETxyz                            | abc123SECRETxyz",
        "authorization=Basic dXNlcjpwYXNzd29yZA==                         | dXNlcjpwYXNzd29yZA==",
        "Authorization: DeepL-Auth-Key 0123abcd-0000-0000-0000-000000000000:fx | 0123abcd-0000-0000-0000-000000000000:fx",
        "sending bearer tok3n-VALUE-123 upstream                          | tok3n-VALUE-123",
        "header DeepL-Auth-Key k3y-value-xyz was rejected                 | k3y-value-xyz",
        "key sk-proj-ABCDEFGHIJKLMNOPQRSTUV in config                     | sk-proj-ABCDEFGHIJKLMNOPQRSTUV",
        "key sk-ABCDEFGHIJKLMNOPQRSTUVWX                                  | sk-ABCDEFGHIJKLMNOPQRSTUVWX",
        "free key 0123abcd-0000-0000-0000-000000000000:fx                 | 0123abcd-0000-0000-0000-000000000000:fx",
        "GET /v2/translate?auth_key=s3cr3t&text=x                         | s3cr3t",
        "--api-key=hunter2                                                | hunter2",
        "api_key: \"quoted-secret\"                                       | quoted-secret",
        "password=correct-horse                                           | correct-horse",
        "access_token=eyJhbGciOi.payload.sig                              | eyJhbGciOi.payload.sig",
    })
    void masksCredentialValues(String text, String secret) {
        String redacted = Redactor.redact(text);

        assertThat(redacted).doesNotContain(secret).contains(Redactor.MARKER);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Sleep, restless, after midnight",
        "Schlaf; unruhig, nach Mitternacht",
        "Сон, беспокойный, после полуночи",
        "/home/user/data/synthesis.sqlite",
        "C:\\data\\Kent DE\\repertory.db",
        "Unknown option: '--api-key'",
        "run 7f3e2a10-5b6c-4d7e-8f90-a1b2c3d4e5f6 finished",
        "task-sk-1 skipped",
        "Usage: repertory [-hV]",
    })
    void leavesOrdinaryTextUnchanged(String text) {
        assertThat(Redactor.redact(text)).isEqualTo(text);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "plain"})
    void handlesTrivialInput(String text) {
        assertThat(Redactor.redact(text)).isEqualTo(text);
    }
}
