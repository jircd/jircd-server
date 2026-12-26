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
package net.jircd.integration;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import net.jircd.core.config.Overrides;
import net.jircd.server.JircdServerApplication;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** A client sees the server name and port set from the environment (spec 019 FR-008, FR-013). */
class EnvironmentOverrideTest {

    @TempDir Path dir;

    @Test
    void theOverridesHoldFromStartupAcrossAReload() throws Exception {
        Path file = Files.writeString(dir.resolve("jircd.yaml"), "serverName: file.example.org\n");
        JircdServerApplication application =
                new JircdServerApplication(file, Overrides.of("env.example.org", "0"));
        try {
            application.start();
            assertWelcomedBy(application, "first", "env.example.org");

            Files.writeString(file, "serverName: other.example.org\ntopicMaxLength: 123\n");
            application.reloader().reload();

            assertThat(application.reloader().current().topicMaxLength()).isEqualTo(123);
            assertThat(application.reloader().current().serverName()).isEqualTo("env.example.org");
            assertWelcomedBy(application, "second", "env.example.org");
        } finally {
            application.stop();
        }
    }

    private static void assertWelcomedBy(
            JircdServerApplication application, String nickname, String serverName)
            throws Exception {
        try (RawIrcClient client = RawIrcClient.connectPlaintext(application.plaintextPort())) {
            client.send("NICK " + nickname);
            client.send("USER " + nickname + " 0 * :" + nickname);
            assertThat(client.readUntil(" 001 ", Duration.ofSeconds(5)))
                    .startsWith(":" + serverName + " 001 ");
        }
    }
}
