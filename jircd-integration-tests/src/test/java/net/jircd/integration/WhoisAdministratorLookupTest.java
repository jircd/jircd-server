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

import java.time.Duration;
import org.junit.jupiter.api.Test;

class WhoisAdministratorLookupTest {

    @Test
    void administratorLookupOfAnotherClientReturnsRealHostnameConsistentWithWhohost()
            throws Exception {
        try (TestServer server = TestServer.start(TestServer.adminAndCloakEnabledYaml());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient root = RawIrcClient.connectPlaintext(server.plaintextPort())) {

            bob.registerAndAwaitWelcome("bob", "bob");
            root.registerAndAwaitWelcome("root", "root");
            root.send("OPER " + TestServer.ADMIN_USERNAME + " :" + TestServer.ADMIN_PASSWORD);
            root.readUntil("381", Duration.ofSeconds(5));

            root.send("WHOHOST bob");
            String whohostNotice = root.readUntil("NOTICE", Duration.ofSeconds(5));
            String realHost =
                    whohostNotice.substring(whohostNotice.indexOf("connecting from ") + 16).trim();

            root.send("WHOIS bob");
            var replies = root.readThroughPong(Duration.ofSeconds(5));
            String whoisUser =
                    replies.stream()
                            .filter(line -> line.contains(" 311 "))
                            .findFirst()
                            .orElseThrow();
            String whoisHost =
                    replies.stream()
                            .filter(line -> line.contains(" 378 "))
                            .findFirst()
                            .orElseThrow();
            assertThat(whoisUser).contains("user-").doesNotContain(realHost);
            assertThat(whoisHost).contains(" 378 root bob :is connecting from " + realHost);
            assertThat(replies.indexOf(whoisHost)).isEqualTo(replies.indexOf(whoisUser) + 1);
        }
    }
}
