/*
 * Copyright 2026 JIRCD Maintainers
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or
 * implied. See the License for the specific language governing
 * permissions and limitations under the License.
 */
package net.jircd.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.jircd.core.config.ConfigurationSource;
import net.jircd.core.config.Overrides;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

/** A server without a configuration file says so, with the port it opened (spec 019 FR-006). */
class DefaultStartWarningTest {

    @TempDir Path dir;

    private final Logger log = (Logger) LoggerFactory.getLogger(JircdServerApplication.class);
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();
    private JircdServerApplication application;

    @BeforeEach
    void captureTheLog() {
        events.start();
        log.addAppender(events);
    }

    @AfterEach
    void stop() throws Exception {
        log.detachAppender(events);
        if (application != null) application.stop();
    }

    @Test
    void startupWithoutAFileWarnsAndSoDoesEachReload() throws Exception {
        Path file = dir.resolve("jircd.yaml");
        start(file);
        String expected =
                "No configuration file at "
                        + file
                        + "; using built-in defaults. Plaintext (unencrypted) listener open on port "
                        + application.plaintextPort()
                        + ".";

        assertThat(warnings()).containsExactly(expected);

        SighupReloadHandler.reload(application.reloader());

        assertThat(warnings()).containsExactly(expected, expected);
    }

    @Test
    void aLoadedFileIsNotWarnedAbout() throws Exception {
        Path file = Files.writeString(dir.resolve("jircd.yaml"), "listeners:\n  - port: 0\n");
        start(file);

        SighupReloadHandler.reload(application.reloader());

        assertThat(warnings()).isEmpty();
    }

    @Test
    void aFileThatAppearsStopsTheWarning() throws Exception {
        Path file = dir.resolve("jircd.yaml");
        start(file);
        events.list.clear();

        Files.writeString(file, "topicMaxLength: 123\n");
        SighupReloadHandler.reload(application.reloader());

        assertThat(application.reloader().current().topicMaxLength()).isEqualTo(123);
        assertThat(warnings()).isEmpty();
    }

    @Test
    void aReloadAfterStopDoesNotClaimAnOpenListener() throws Exception {
        start(dir.resolve("jircd.yaml"));
        application.stop();
        events.list.clear();

        SighupReloadHandler.reload(application.reloader());

        assertThat(warnings()).isEmpty();
    }

    @Test
    void aReloadAfterAGracefulShutdownDoesNotClaimAnOpenListener() throws Exception {
        start(dir.resolve("jircd.yaml"));
        application.shutdown("Server shutting down");
        events.list.clear();

        SighupReloadHandler.reload(application.reloader());

        assertThat(warnings()).isEmpty();
    }

    @Test
    void aReloadAfterAFailedStartDoesNotClaimAnOpenListener() throws Exception {
        application =
                new JircdServerApplication(
                        new ConfigurationSource(
                                dir.resolve("jircd.yaml"),
                                ConfigurationSource.WhenAbsent.DEFAULTS));
        try (ServerSocket taken = new ServerSocket(0)) {
            application.useDefaultListenerPortForTesting(taken.getLocalPort());
            assertThatThrownBy(application::start).isInstanceOf(IOException.class);
        }

        SighupReloadHandler.reload(application.reloader());

        assertThat(warnings()).isEmpty();
    }

    @Test
    void anOverriddenPortIsStillWarnedAboutWithTheBoundPort() throws Exception {
        Path file = dir.resolve("jircd.yaml");
        application =
                new JircdServerApplication(
                        new ConfigurationSource(file, ConfigurationSource.WhenAbsent.DEFAULTS),
                        Overrides.of(null, "0"));
        application.start();
        String expected =
                "No configuration file at "
                        + file
                        + "; using built-in defaults. Plaintext (unencrypted) listener open on port "
                        + application.plaintextPort()
                        + ".";

        SighupReloadHandler.reload(application.reloader());

        assertThat(application.plaintextPort()).isPositive();
        assertThat(warnings()).containsExactly(expected, expected);
    }

    private void start(Path file) throws Exception {
        application =
                new JircdServerApplication(
                        new ConfigurationSource(file, ConfigurationSource.WhenAbsent.DEFAULTS));
        application.useDefaultListenerPortForTesting(0);
        application.start();
    }

    private List<String> warnings() {
        return events.list.stream()
                .filter(e -> e.getLevel() == Level.WARN)
                .map(ILoggingEvent::getFormattedMessage)
                .toList();
    }
}
