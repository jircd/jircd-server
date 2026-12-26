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

import net.jircd.integration.RawIrcClient;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The image with nothing mounted serves with built-in defaults and says so (spec 019). */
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
}
