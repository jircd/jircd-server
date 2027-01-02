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
import java.util.List;
import org.junit.jupiter.api.Test;

class CloakedHostLookupTest {

    @Test
    void nonOperatorNeverGetsAnotherUsersRealAddressFromWhoisWhoUserhostOrWhowas()
            throws Exception {
        try (TestServer server = TestServer.start(TestServer.CLOAK_ENABLED_YAML);
                RawIrcClient alice = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {
            alice.registerAndAwaitWelcome("alice", "alice");
            bob.registerAndAwaitWelcome("bob", "bob");

            var selfWho = query(alice, "WHO alice", "315");
            assertPresentedWithoutRealAddress(selfWho, "352");
            var selfUserhost = query(alice, "USERHOST alice", "302");
            assertThat(selfUserhost)
                    .anyMatch(
                            line -> line.contains(" 302 ") && line.contains("alice=+alice@user-"));
            assertThat(selfUserhost).noneMatch(line -> line.contains("127.0.0.1"));

            var whois = query(alice, "WHOIS bob", "318");
            assertPresentedWithoutRealAddress(whois, "311");
            assertThat(whois).noneMatch(line -> line.contains(" 378 "));

            var who = query(alice, "WHO bob", "315");
            assertPresentedWithoutRealAddress(who, "352");
            assertThat(who).noneMatch(line -> line.contains(" 378 "));

            var userhost = query(alice, "USERHOST bob", "302");
            assertThat(userhost)
                    .anyMatch(line -> line.contains(" 302 ") && line.contains("@user-"));
            assertThat(userhost)
                    .noneMatch(line -> line.contains("127.0.0.1") || line.contains(" 378 "));

            bob.send("QUIT :bye");
            server.awaitNicknameReleased("bob");
            var whowas = query(alice, "WHOWAS bob", "369");
            assertPresentedWithoutRealAddress(whowas, "314");
            assertThat(whowas).noneMatch(line -> line.contains(" 378 "));
        }
    }

    @Test
    void operatorWhoAndUserhostAlsoUsePresentedHost() throws Exception {
        try (TestServer server = TestServer.start(TestServer.adminAndCloakEnabledYaml());
                RawIrcClient root = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {
            root.registerAndAwaitWelcome("root", "root");
            root.send("OPER " + TestServer.ADMIN_USERNAME + " :" + TestServer.ADMIN_PASSWORD);
            root.readUntil("381", Duration.ofSeconds(5));
            bob.registerAndAwaitWelcome("bob", "bob");

            var selfWho = query(root, "WHO root", "315");
            assertPresentedWithoutRealAddress(selfWho, "352");
            var selfUserhost = query(root, "USERHOST root", "302");
            assertThat(selfUserhost)
                    .anyMatch(line -> line.contains(" 302 ") && line.contains("root*=+root@user-"));
            assertThat(selfUserhost).noneMatch(line -> line.contains("127.0.0.1"));

            var who = query(root, "WHO bob", "315");
            assertPresentedWithoutRealAddress(who, "352");
            var userhost = query(root, "USERHOST bob", "302");
            assertThat(userhost)
                    .anyMatch(line -> line.contains(" 302 ") && line.contains("@user-"));
            assertThat(userhost).noneMatch(line -> line.contains("127.0.0.1"));
        }
    }

    @Test
    void aNewOrdinaryClientReusingNicknameGetsOnlyCloakedWhowasHost() throws Exception {
        try (TestServer server = TestServer.start(TestServer.CLOAK_ENABLED_YAML);
                RawIrcClient alice = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient oldBob = RawIrcClient.connectPlaintext(server.plaintextPort())) {
            alice.registerAndAwaitWelcome("alice", "alice");
            oldBob.registerAndAwaitWelcome("bob", "bob");

            var beforeDisconnect = query(alice, "WHOIS bob", "318");
            String presentedHost = hostFrom311(beforeDisconnect);
            assertThat(presentedHost).matches("user-[0-9a-f]{16}");

            oldBob.send("QUIT :bye");
            server.awaitNicknameReleased("bob");

            try (RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {
                bob.registerAndAwaitWelcome("bob", "bob");
                var replies = query(bob, "WHOWAS bob", "369");
                assertThat(replies)
                        .anyMatch(line -> line.contains(" 314 ") && line.contains(presentedHost));
                assertThat(replies).noneMatch(line -> line.contains(" 378 "));
                assertThat(replies).noneMatch(line -> line.contains("127.0.0.1"));
            }
        }
    }

    @Test
    void administratorWhoisAfterDroppingOperatorStatusHasNoRealAddressLine() throws Exception {
        try (TestServer server = TestServer.start(TestServer.adminAndCloakEnabledYaml());
                RawIrcClient root = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {
            root.registerAndAwaitWelcome("root", "root");
            root.send("OPER " + TestServer.ADMIN_USERNAME + " :" + TestServer.ADMIN_PASSWORD);
            root.readUntil("381", Duration.ofSeconds(5));
            bob.registerAndAwaitWelcome("bob", "bob");

            root.send("MODE root -o");
            query(root, "PING barrier", "PONG");
            var replies = query(root, "WHOIS bob", "318");
            assertPresentedWithoutRealAddress(replies, "311");
            assertThat(replies).noneMatch(line -> line.contains(" 378 "));
        }
    }

    private static List<String> query(RawIrcClient client, String command, String ending)
            throws Exception {
        client.send(command);
        List<String> replies = client.readThroughPong(Duration.ofSeconds(5));
        if (ending.equals("302")) {
            assertThat(replies).anyMatch(line -> line.contains(" 302 "));
        } else if (ending.equals("PONG")) {
            assertThat(replies).anyMatch(line -> line.startsWith("PONG "));
        } else {
            assertThat(replies).anyMatch(line -> line.contains(" " + ending + " "));
        }
        return replies;
    }

    private static void assertPresentedWithoutRealAddress(List<String> replies, String numeric) {
        assertThat(replies)
                .anyMatch(line -> line.contains(" " + numeric + " ") && line.contains("user-"));
        assertThat(replies).noneMatch(line -> line.contains("127.0.0.1"));
    }

    private static String hostFrom311(List<String> replies) {
        String reply =
                replies.stream().filter(line -> line.contains(" 311 ")).findFirst().orElseThrow();
        return reply.split("\\s+", 7)[5];
    }
}
