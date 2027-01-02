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

/** Isolated operator-only {@code WHOWAS} real-address replies. */
class WhowasRealAddressLineTest {

    @Test
    void operatorGetsRealAddressAfterPresentedWhowasLine() throws Exception {
        try (TestServer server = TestServer.start(TestServer.adminAndCloakEnabledYaml());
                RawIrcClient admin = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {
            admin.registerAndAwaitWelcome("admin", "admin");
            admin.send("OPER " + TestServer.ADMIN_USERNAME + " :" + TestServer.ADMIN_PASSWORD);
            admin.readUntil("381", Duration.ofSeconds(5));
            bob.registerAndAwaitWelcome("bob", "bob");

            String presentedHost;
            try (RawIrcClient carol = RawIrcClient.connectPlaintext(server.plaintextPort())) {
                carol.registerAndAwaitWelcome("carol", "carol");
                bob.send("WHOIS carol");
                String whoisUser = bob.readUntil("311", Duration.ofSeconds(5));
                presentedHost = whoisUser.split(" ")[5];
                bob.readUntil("318", Duration.ofSeconds(5));
                carol.send("QUIT :bye");
            }
            server.awaitNicknameReleased("carol");

            admin.send("WHOWAS carol");
            var replies = admin.readThroughPong(Duration.ofSeconds(5));
            String user =
                    replies.stream()
                            .filter(line -> line.contains(" 314 "))
                            .findFirst()
                            .orElseThrow();
            String address =
                    replies.stream()
                            .filter(line -> line.contains(" 378 "))
                            .findFirst()
                            .orElseThrow();
            assertThat(user).contains(presentedHost).doesNotContain("127.0.0.1");
            assertThat(address).contains(" 378 admin carol :was connecting from 127.0.0.1");
            assertThat(replies.indexOf(address)).isEqualTo(replies.indexOf(user) + 1);
        }
    }

    @Test
    void eachHistoricalEntryGetsItsOwnFollowingRealAddressLine() throws Exception {
        try (TestServer server = TestServer.start(TestServer.adminAndCloakEnabledYaml());
                RawIrcClient admin = RawIrcClient.connectPlaintext(server.plaintextPort())) {
            admin.registerAndAwaitWelcome("admin", "admin");
            admin.send("OPER " + TestServer.ADMIN_USERNAME + " :" + TestServer.ADMIN_PASSWORD);
            admin.readUntil("381", Duration.ofSeconds(5));

            for (int i = 0; i < 2; i++) {
                try (RawIrcClient target = RawIrcClient.connectPlaintext(server.plaintextPort())) {
                    target.registerAndAwaitWelcome("carol", "carol-" + i);
                    target.send("QUIT :bye");
                }
                server.awaitNicknameReleased("carol");
            }

            admin.send("WHOWAS carol");
            var replies = admin.readThroughPong(Duration.ofSeconds(5));
            var lookupLines =
                    replies.stream()
                            .filter(line -> line.contains(" 314 ") || line.contains(" 378 "))
                            .toList();
            assertThat(lookupLines).hasSize(4);
            assertThat(lookupLines.get(0))
                    .contains(" 314 admin carol ")
                    .containsAnyOf("carol-0", "carol-1");
            assertThat(lookupLines.get(1))
                    .contains(" 378 admin carol :was connecting from 127.0.0.1");
            assertThat(lookupLines.get(2))
                    .contains(" 314 admin carol ")
                    .containsAnyOf("carol-0", "carol-1");
            assertThat(lookupLines.get(3))
                    .contains(" 378 admin carol :was connecting from 127.0.0.1");
            assertThat(lookupLines.get(0).contains("carol-0"))
                    .isNotEqualTo(lookupLines.get(2).contains("carol-0"));
        }
    }
}
