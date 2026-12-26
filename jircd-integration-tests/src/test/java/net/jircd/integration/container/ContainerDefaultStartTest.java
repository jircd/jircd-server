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
package net.jircd.integration.container;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import net.jircd.integration.RawIrcClient;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The image with nothing mounted serves with built-in defaults and says so, and takes basic
 * settings from the environment (spec 019).
 */
@Tag("container")
class ContainerDefaultStartTest {

    private static final String WARNING =
            "No configuration file at "
                    + ContainerFixture.CONFIG_PATH
                    + "; using built-in defaults. Plaintext (unencrypted) listener open on port"
                    + " 6667.";

    @Test
    void nothingMountedStartsWithDefaults() throws Exception {
        try (JircdContainer jircd = JircdContainer.startWithoutMount();
                RawIrcClient client = RawIrcClient.connectPlaintext(jircd.plaintextPort())) {
            client.registerAndAwaitWelcome("plain", "plain");
            assertThat(jircd.logs()).contains(WARNING);
        }
    }

    @Test
    void aPathPassedAsTheCommandIsUsed() throws Exception {
        try (JircdContainer jircd = JircdContainer.startWithoutMount("/dev/null");
                RawIrcClient client = RawIrcClient.connectPlaintext(jircd.plaintextPort())) {
            client.registerAndAwaitWelcome("given", "given");
            assertThat(jircd.logs()).doesNotContain("No configuration file at");
        }
    }

    @Test
    void theEnvironmentSetsTheServerNameAndPort() throws Exception {
        Map<String, String> environment =
                Map.of("JIRCD_SERVER_NAME", "env.example.org", "JIRCD_LISTEN_PORT", "7000");
        try (JircdContainer jircd = JircdContainer.startWithoutMount(environment, 7000);
                RawIrcClient client = RawIrcClient.connectPlaintext(jircd.mappedPort(7000))) {
            client.send("NICK env");
            client.send("USER env 0 * :env");
            assertThat(client.readUntil(" 001 ", Duration.ofSeconds(5)))
                    .startsWith(":env.example.org 001 ");
            assertThat(jircd.logs()).contains("listener open on port 7000.");
        }
    }

    @Test
    void aMissingPathInTheConfigVariableRefuses() throws Exception {
        JircdContainer.Exited exited =
                JircdContainer.runToExit(
                        null,
                        List.of("JIRCD_CONFIG=" + ContainerFixture.CONFIG_PATH),
                        JircdContainer.STARTUP_TIMEOUT);

        assertThat(exited.exitCode()).isEqualTo(1);
        assertThat(exited.logs())
                .contains(
                        "Refusing to start: Configuration file not found: "
                                + ContainerFixture.CONFIG_PATH);
    }

    @Test
    void aBadPortRefusesNamingOnlyTheVariable() throws Exception {
        JircdContainer.Exited exited =
                JircdContainer.runToExit(
                        null,
                        List.of("JIRCD_LISTEN_PORT=secretvalue"),
                        JircdContainer.STARTUP_TIMEOUT);

        assertThat(exited.exitCode()).isEqualTo(1);
        assertThat(exited.logs())
                .contains(
                        "Refusing to start: JIRCD_LISTEN_PORT must be a whole number from 0 to"
                                + " 65535")
                .doesNotContain("secretvalue", "configuration file");
    }
}
