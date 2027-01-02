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

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import net.jircd.core.extension.HostnameDisplayExtension;
import net.jircd.core.extension.ServerContext;
import net.jircd.core.extension.ServerExtension;
import org.junit.jupiter.api.Test;

/**
 * The reproduction of #211: a hostname-display extension starts failing, and a user who disconnects
 * is still seen to quit and is still answered by {@code WHOWAS}, without their real hostname.
 */
final class HostnameDisplayFailureTest {

    private static final Duration WAIT = Duration.ofSeconds(5);
    static final AtomicBoolean FAILING = new AtomicBoolean();

    @Test
    void quitAndWhowasShowThePlaceholderWhenTheDisplayFails() throws Exception {
        FAILING.set(false);
        try (TestServer server =
                        DiscoveredProbes.startServerExtension(
                                "server-extensions:\n  flaky-cloak: enabled\n", FlakyCloak.class);
                RawIrcClient alice = connect(server);
                RawIrcClient bob = connect(server)) {
            alice.registerAndAwaitWelcome("alice", "alice");
            bob.registerAndAwaitWelcome("bob", "bob");
            alice.send("JOIN #a");
            alice.readUntil(" 366 ", WAIT);
            bob.send("JOIN #a");
            bob.readUntil(" 366 ", WAIT);

            FAILING.set(true);
            alice.send("QUIT :bye");

            String quit = bob.readUntil(" QUIT ", WAIT);
            assertThat(quit).startsWith(":alice!alice@hidden.invalid QUIT ");
            // The server closes alice's connection only after the departure is recorded.
            alice.awaitClose(WAIT);
            bob.send("WHOWAS alice");
            List<String> whowas = bob.readThroughPong(WAIT);
            assertThat(whowas)
                    .anySatisfy(line ->
                            assertThat(line).contains(" 314 bob alice alice hidden.invalid "));
            assertThat(whowas).noneMatch(HostnameDisplayFailureTest::namesTheRealHost);
            assertThat(namesTheRealHost(quit)).isFalse();
        }
    }

    @Test
    void whoisSelfShowsPlaceholderAndKeepsRealAddressOnAuthorizedLine() throws Exception {
        FAILING.set(false);
        try (TestServer server =
                        DiscoveredProbes.startServerExtension(
                                "server-extensions:\n  flaky-cloak: enabled\n", FlakyCloak.class);
                RawIrcClient alice = connect(server)) {
            alice.registerAndAwaitWelcome("alice", "alice");
            FAILING.set(true);

            alice.send("WHOIS alice");
            var replies = alice.readThroughPong(WAIT);
            String user =
                    replies.stream()
                            .filter(line -> line.contains(" 311 "))
                            .findFirst()
                            .orElseThrow();
            String address =
                    replies.stream()
                            .filter(line -> line.contains(" 378 "))
                            .findFirst()
                            .orElseThrow();
            assertThat(user).contains(" hidden.invalid ").doesNotContain("127.0.0.1");
            assertThat(address).contains(" 378 alice alice :is connecting from 127.0.0.1");
            assertThat(replies.indexOf(address)).isEqualTo(replies.indexOf(user) + 1);
        }
    }

    private static boolean namesTheRealHost(String line) {
        return line.contains("127.0.0.1") || line.contains("localhost");
    }

    private static RawIrcClient connect(TestServer server) throws IOException {
        return RawIrcClient.connectPlaintext(server.plaintextPort());
    }

    /** Shows every host as {@code cloaked.example} until the test makes it fail. */
    public static final class FlakyCloak implements ServerExtension, HostnameDisplayExtension {
        @Override
        public String id() {
            return "flaky-cloak";
        }

        @Override
        public String extensionPoint() {
            return "hostname-display";
        }

        @Override
        public void start(ServerContext context) {
            // Stateless test extension: nothing to set up.
        }

        @Override
        public void stop() {
            // Stateless test extension: nothing to release.
        }

        @Override
        public String display(String hostname) {
            if (FAILING.get()) {
                throw new IllegalStateException("display failed for " + hostname);
            }
            return "cloaked.example";
        }
    }
}
