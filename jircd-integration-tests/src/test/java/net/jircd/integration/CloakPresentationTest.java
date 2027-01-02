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
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class CloakPresentationTest {

    @Test
    void nonAdministratorSeesCloakedPresentedHostnameNeverReal() throws Exception {
        try (TestServer server = TestServer.start(TestServer.CLOAK_ENABLED_YAML);
                RawIrcClient alice = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {

            alice.registerAndAwaitWelcome("alice", "alice");
            bob.registerAndAwaitWelcome("bob", "bob");

            var replies = whoisReplies(alice, "bob");
            assertThat(hostFrom311(replies)).matches("user-[0-9a-f]{16}");
            assertThat(replies).noneMatch(line -> line.contains(" 378 "));
            assertThat(replies).anyMatch(line -> line.contains(" 318 "));
            assertThat(replies).noneMatch(line -> line.contains("127.0.0.1"));
        }
    }

    @Test
    void withoutCloakThePresentedValueIsSimplyTheRealValue() throws Exception {
        try (TestServer server = TestServer.start();
                RawIrcClient alice = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {

            alice.registerAndAwaitWelcome("alice", "alice");
            bob.registerAndAwaitWelcome("bob", "bob");

            var replies = whoisReplies(alice, "bob");
            assertThat(hostFrom311(replies)).isEqualTo("127.0.0.1");
            assertThat(replies).noneMatch(line -> line.contains(" 378 "));
        }
    }

    @Test
    void selfAndOperatorWhoisAndOperatorWhowasOmitDuplicateRealAddressLinesWithoutCloak()
            throws Exception {
        try (TestServer server = TestServer.start(TestServer.adminEnabledYaml());
                RawIrcClient root = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {
            root.registerAndAwaitWelcome("root", "root");
            root.send("OPER " + TestServer.ADMIN_USERNAME + " :" + TestServer.ADMIN_PASSWORD);
            root.readUntil("381", Duration.ofSeconds(5));
            bob.registerAndAwaitWelcome("bob", "bob");

            assertWhoisShowsRealAddressWithoutSeparateReply(query(root, "WHOIS root"), "root");
            assertWhoisShowsRealAddressWithoutSeparateReply(query(root, "WHOIS bob"), "bob");

            bob.send("QUIT :bye");
            server.awaitNicknameReleased("bob");
            var whowas = query(root, "WHOWAS bob");
            assertThat(whowas).anyMatch(line -> line.contains(" 314 "));
            assertNoWhoishost(whowas);
        }
    }

    @Test
    void liveDisableAndEnablePreserveTheCloakForAnAddress() throws Exception {
        try (TestServer server = TestServer.start(TestServer.adminAndCloakEnabledYaml());
                RawIrcClient root = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient alice = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {
            root.registerAndAwaitWelcome("root", "root");
            alice.registerAndAwaitWelcome("alice", "alice");
            bob.registerAndAwaitWelcome("bob", "bob");
            root.send("OPER " + TestServer.ADMIN_USERNAME + " :" + TestServer.ADMIN_PASSWORD);
            root.readUntil("381", Duration.ofSeconds(5));

            String before = hostFrom311(whoisReplies(alice, "bob"));
            assertThat(before).matches("user-[0-9a-f]{16}");
            root.send("EXTENSION DISABLE cloak");
            assertThat(root.readUntil("NOTICE", Duration.ofSeconds(5)))
                    .contains("cloak is now disabled");
            assertThat(hostFrom311(whoisReplies(alice, "bob"))).isEqualTo("127.0.0.1");
            root.send("EXTENSION ENABLE cloak");
            assertThat(root.readUntil("NOTICE", Duration.ofSeconds(5)))
                    .contains("cloak is now enabled");

            String after = hostFrom311(whoisReplies(alice, "bob"));
            assertThat(after).matches("user-[0-9a-f]{16}").isEqualTo(before);
        }
    }

    @Test
    void rehashDisableAndEnablePreserveTheCloakForAnAddress() throws Exception {
        try (TestServer server = TestServer.start(TestServer.adminAndCloakEnabledYaml());
                RawIrcClient root = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient alice = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {
            root.registerAndAwaitWelcome("root", "root");
            alice.registerAndAwaitWelcome("alice", "alice");
            bob.registerAndAwaitWelcome("bob", "bob");
            root.send("OPER " + TestServer.ADMIN_USERNAME + " :" + TestServer.ADMIN_PASSWORD);
            root.readUntil("381", Duration.ofSeconds(5));
            String before = hostFrom311(whoisReplies(alice, "bob"));
            assertThat(before).matches("user-[0-9a-f]{16}");

            reloadCloak(server, root, false);
            assertThat(hostFrom311(whoisReplies(alice, "bob"))).isEqualTo("127.0.0.1");
            reloadCloak(server, root, true);

            String after = hostFrom311(whoisReplies(alice, "bob"));
            assertThat(after).matches("user-[0-9a-f]{16}").isEqualTo(before);
        }
    }

    private static void reloadCloak(TestServer server, RawIrcClient root, boolean enabled)
            throws Exception {
        String extraConfig =
                TestServer.adminAndCloakEnabledYaml()
                        .replace("cloak: enabled", "cloak: " + (enabled ? "enabled" : "disabled"));
        Files.writeString(server.configPath, TestServer.baseYaml() + extraConfig);
        root.send("REHASH");
        root.readUntil("382", Duration.ofSeconds(5));
    }

    private static java.util.List<String> whoisReplies(RawIrcClient requester, String target)
            throws Exception {
        requester.send("WHOIS " + target);
        return requester.readThroughPong(Duration.ofSeconds(5));
    }

    private static String hostFrom311(java.util.List<String> replies) {
        String reply =
                replies.stream().filter(line -> line.contains(" 311 ")).findFirst().orElseThrow();
        String[] fields = reply.split("\\s+", 7);
        assertThat(fields).hasSizeGreaterThan(5);
        return fields[5];
    }

    private static java.util.List<String> query(RawIrcClient requester, String command)
            throws Exception {
        requester.send(command);
        return requester.readThroughPong(Duration.ofSeconds(5));
    }

    private static void assertNoWhoishost(java.util.List<String> replies) {
        assertThat(replies).noneMatch(line -> line.contains(" 378 "));
    }

    private static void assertWhoisShowsRealAddressWithoutSeparateReply(
            List<String> replies, String target) {
        assertThat(replies)
                .anyMatch(line ->
                        line.contains(" 311 root " + target + " ") && line.contains("127.0.0.1"));
        assertThat(replies).anyMatch(line -> line.contains(" 318 root " + target + " "));
        assertNoWhoishost(replies);
    }
}
