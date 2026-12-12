package com.github.denrzv.repertorytranslator.bootstrap.logging;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.joran.JoranConfigurator;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.Appender;
import ch.qos.logback.core.ConsoleAppender;
import ch.qos.logback.core.FileAppender;
import ch.qos.logback.core.joran.spi.JoranException;
import ch.qos.logback.core.status.Status;
import ch.qos.logback.core.status.StatusUtil;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/** Behavior of the packaged {@code logback.xml} (spec {@code diagnostic-logging}). */
class LoggingBehaviourTest {

    private static final String LEVEL_PROPERTY = "repertory.log.level";

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();
    private PrintStream originalOut;
    private PrintStream originalErr;

    @BeforeEach
    void captureStreams() throws JoranException {
        originalOut = System.out;
        originalErr = System.err;
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(err, true, StandardCharsets.UTF_8));
        System.clearProperty(LEVEL_PROPERTY);
        reconfigure();
    }

    @AfterEach
    void restore() throws JoranException {
        System.setOut(originalOut);
        System.setErr(originalErr);
        System.clearProperty(LEVEL_PROPERTY);
        reconfigure();
    }

    private static LoggerContext reconfigure() throws JoranException {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();
        context.reset();
        JoranConfigurator configurator = new JoranConfigurator();
        configurator.setContext(context);
        configurator.doConfigure(LoggingBehaviourTest.class.getResource("/logback.xml"));
        return context;
    }

    private String stdout() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String stderr() {
        return err.toString(StandardCharsets.UTF_8);
    }

    @Test
    void configurationLoadsWithoutWarnings() {
        LoggerContext context = (LoggerContext) LoggerFactory.getILoggerFactory();

        assertThat(new StatusUtil(context).getHighestLevel(0)).isLessThan(Status.WARN);
    }

    @Test
    void warningGoesToStderrOnly() {
        LoggerFactory.getLogger("test").warn("disk almost full");

        assertThat(stderr()).contains("disk almost full");
        assertThat(stdout()).isEmpty();
    }

    @Test
    void infoIsSuppressedByDefault() {
        LoggerFactory.getLogger("test").info("routine progress");

        assertThat(stderr()).isEmpty();
        assertThat(stdout()).isEmpty();
    }

    @Test
    void debugIsEnabledBySystemProperty() throws JoranException {
        System.setProperty(LEVEL_PROPERTY, "DEBUG");
        reconfigure();

        LoggerFactory.getLogger("test").debug("detailed diagnostics");

        assertThat(stderr()).contains("detailed diagnostics");
        assertThat(stdout()).isEmpty();
    }

    @Test
    void credentialsAreMaskedInMessages() {
        LoggerFactory.getLogger("test").warn("request header Authorization: Bearer abc123SECRETxyz");
        LoggerFactory.getLogger("test").warn("key {} configured", "sk-proj-ABCDEFGHIJKLMNOPQRSTUV");

        assertThat(stderr()).doesNotContain("abc123SECRETxyz")
                .doesNotContain("sk-proj-ABCDEFGHIJKLMNOPQRSTUV")
                .contains(Redactor.MARKER);
    }

    @Test
    void quotedCredentialsAreMaskedInMessages() {
        // Regression for review finding MAJOR-01.
        LoggerFactory.getLogger("test").warn("request headers {\"Authorization\": \"Basic dXNlcjpwYXNz\"}");
        LoggerFactory.getLogger("test").warn("config password='correct horse'");

        assertThat(stderr()).doesNotContain("dXNlcjpwYXNz")
                .doesNotContain("correct")
                .doesNotContain("horse")
                .contains(Redactor.MARKER);
    }

    @Test
    void credentialsAreMaskedInStackTracesAtDebug() throws JoranException {
        System.setProperty(LEVEL_PROPERTY, "DEBUG");
        reconfigure();
        IllegalStateException failure = new IllegalStateException(
                "rejected DeepL-Auth-Key 0123abcd-0000-0000-0000-000000000000:fx",
                new IllegalArgumentException("cause with Bearer abc123SECRETxyz"));

        LoggerFactory.getLogger("test").debug("provider call failed", failure);

        assertThat(stderr()).contains("IllegalStateException")
                .contains("\tat ")
                .doesNotContain("0123abcd-0000-0000-0000-000000000000")
                .doesNotContain("abc123SECRETxyz");
    }

    @Test
    void onlyConsoleAppendersOnStderrAreConfigured() {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        List<Appender<ILoggingEvent>> appenders = new ArrayList<>();
        root.iteratorForAppenders().forEachRemaining(appenders::add);

        assertThat(appenders).isNotEmpty().allSatisfy(appender -> {
            assertThat(appender).isInstanceOf(ConsoleAppender.class).isNotInstanceOf(FileAppender.class);
            assertThat(((ConsoleAppender<ILoggingEvent>) appender).getTarget()).isEqualTo("System.err");
        });
    }
}
