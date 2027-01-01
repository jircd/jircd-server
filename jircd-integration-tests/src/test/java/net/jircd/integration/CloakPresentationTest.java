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
import org.junit.jupiter.api.Test;

class CloakPresentationTest {

    @Test
    void nonAdministratorSeesCloakedPresentedHostnameNeverReal() throws Exception {
        try (TestServer server = TestServer.start(TestServer.CLOAK_ENABLED_YAML);
                RawIrcClient alice = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {

            alice.registerAndAwaitWelcome("alice", "alice");
            bob.registerAndAwaitWelcome("bob", "bob");

            assertThat(whoisHost(alice, "bob")).matches("user-[0-9a-f]{16}");
        }
    }

    @Test
    void withoutCloakThePresentedValueIsSimplyTheRealValue() throws Exception {
        try (TestServer server = TestServer.start();
                RawIrcClient alice = RawIrcClient.connectPlaintext(server.plaintextPort());
                RawIrcClient bob = RawIrcClient.connectPlaintext(server.plaintextPort())) {

            alice.registerAndAwaitWelcome("alice", "alice");
            bob.registerAndAwaitWelcome("bob", "bob");

            assertThat(whoisHost(alice, "bob")).isEqualTo("127.0.0.1");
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

            String before = whoisHost(alice, "bob");
            assertThat(before).matches("user-[0-9a-f]{16}");
            root.send("EXTENSION DISABLE cloak");
            assertThat(root.readUntil("NOTICE", Duration.ofSeconds(5)))
                    .contains("cloak is now disabled");
            assertThat(whoisHost(alice, "bob")).isEqualTo("127.0.0.1");
            root.send("EXTENSION ENABLE cloak");
            assertThat(root.readUntil("NOTICE", Duration.ofSeconds(5)))
                    .contains("cloak is now enabled");

            String after = whoisHost(alice, "bob");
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
            String before = whoisHost(alice, "bob");
            assertThat(before).matches("user-[0-9a-f]{16}");

            reloadCloak(server, root, false);
            assertThat(whoisHost(alice, "bob")).isEqualTo("127.0.0.1");
            reloadCloak(server, root, true);

            String after = whoisHost(alice, "bob");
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

    private static String whoisHost(RawIrcClient requester, String target) throws Exception {
        requester.send("WHOIS " + target);
        String reply = requester.readUntil("311", Duration.ofSeconds(5));
        requester.readUntil("318", Duration.ofSeconds(5));
        String[] fields = reply.split("\\s+", 7);
        assertThat(fields).hasSizeGreaterThan(5);
        return fields[5];
    }
}
