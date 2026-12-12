package com.github.denrzv.repertorytranslator.bootstrap.logging;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.StringWriter;
import org.junit.jupiter.api.Test;

class RedactingWriterTest {

    private static final String KEY = "sk-proj-ABCDEFGHIJKLMNOPQRSTUV";

    @Test
    void masksCompleteLines() {
        StringWriter target = new StringWriter();
        RedactingWriter writer = new RedactingWriter(target);

        writer.println("using " + KEY);
        writer.flush();

        assertThat(target.toString()).doesNotContain(KEY).contains("using " + Redactor.MARKER);
    }

    @Test
    void masksCredentialWrittenInFragmentsAcrossFlushes() {
        StringWriter target = new StringWriter();
        RedactingWriter writer = new RedactingWriter(target);

        writer.print("key sk-proj-ABCDEF");
        writer.flush();
        assertThat(target.toString()).as("partial line is held back on flush").isEmpty();
        writer.print('G');
        writer.write("HIJKLMNOPQRSTUV".toCharArray(), 0, 15);
        writer.println();
        writer.flush();

        assertThat(target.toString()).doesNotContain("ABCDEF").contains("key " + Redactor.MARKER);
    }

    @Test
    void drainEmitsPartialLineRedactedWithoutClosingTarget() {
        StringWriter target = new StringWriter();
        RedactingWriter writer = new RedactingWriter(target);

        writer.print("trailing " + KEY);
        writer.drain();
        writer.print(" more");
        writer.close();

        assertThat(target.toString()).isEqualTo("trailing " + Redactor.MARKER + " more");
    }

    @Test
    void masksFormattedOutput() {
        StringWriter target = new StringWriter();
        RedactingWriter writer = new RedactingWriter(target);

        writer.printf("Authorization: Bearer %s%n", "abc123SECRETxyz");
        writer.flush();

        assertThat(target.toString()).doesNotContain("abc123SECRETxyz");
    }
}
