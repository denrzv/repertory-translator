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

    /**
     * Regression for review finding MAJOR-01: quoted authorization values and single-quoted assignments leaked
     * fully or partly. Every space-separated part of the secret must be masked, and the quotes are kept.
     */
    @ParameterizedTest(name = "masks quoted {1} in: {0}")
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
        "Authorization: \"Bearer q9Z\"                                   | q9Z                   | Authorization: \"[REDACTED]\"",
        "Authorization: 'Bearer q9Z'                                     | q9Z                   | Authorization: '[REDACTED]'",
        "Authorization: \"Basic dXNlcjpwYXNz\"                           | dXNlcjpwYXNz          | Authorization: \"[REDACTED]\"",
        "{\"Authorization\": \"Basic dXNlcjpwYXNz\"}                       | dXNlcjpwYXNz          | {\"Authorization\": \"[REDACTED]\"}",
        "headers={'authorization': 'DeepL-Auth-Key k3y-1'}               | k3y-1                 | headers={'authorization': '[REDACTED]'}",
        "Authorization: Bearer \"q9Zx\"                                  | q9Zx                  | Authorization: Bearer \"[REDACTED]\"",
        "Authorization: Bearer 'q9Z'                                     | q9Z                   | Authorization: Bearer '[REDACTED]'",
        "password='hunter2'                                              | hunter2               | password='[REDACTED]'",
        "password = 'correct horse battery'                              | correct horse battery | password = '[REDACTED]'",
        "api_key: 'sq-secret'                                            | sq-secret             | api_key: '[REDACTED]'",
        "token='abc;def,ghi'                                             | abc;def,ghi           | token='[REDACTED]'",
        "{\"password\": \"q7x vv;w0rd\"}                                    | q7x vv;w0rd            | {\"password\": \"[REDACTED]\"}",
        "{\"secret\": \"a\\\"b-c\"} done                                   | a\\\"b-c                | {\"secret\": \"[REDACTED]\"} done",
        "password=\"unterminated-s3cret                                  | unterminated-s3cret   | password=\"[REDACTED]",
    })
    void masksQuotedCredentialValues(String text, String secret, String expected) {
        String redacted = Redactor.redact(text);

        for (String part : secret.split(" ")) {
            assertThat(redacted).doesNotContain(part);
        }
        assertThat(redacted).isEqualTo(expected);
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "Authorization: \"Bearer q9Z\" password='hunter2' key sk-proj-ABCDEFGHIJKLMNOPQRSTUV",
        "{\"api_key\": \"x y\", \"token\": 'z'} Bearer abcdef",
        "password=\"unterminated",
    })
    void redactionIsIdempotent(String text) {
        String once = Redactor.redact(text);

        assertThat(Redactor.redact(once)).isEqualTo(once);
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
        "the 'password' field is required",
        "Authorization header missing",
        "label \"Sleep, restless\" in 'chapter 2'",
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
