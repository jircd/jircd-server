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
package net.jircd.core.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import net.jircd.core.extension.ExtensionRegistry;
import net.jircd.core.extension.HostnameDisplayExtension;
import net.jircd.core.extension.ServerContext;
import net.jircd.core.extension.ServerExtension;
import org.junit.jupiter.api.Test;

/**
 * Two disconnect triggers can race for the same session (a client-sent {@code QUIT} racing an
 * abrupt TCP-level close of the same socket, surfaced by a flaky CI failure recording three {@code
 * WhowasEntry} values for only two disconnects) — {@link DisconnectCleanup#cleanup} MUST run its
 * full body exactly once per session, no matter how many times it's called.
 */
class DisconnectCleanupTest {

    private ClientSession registeredSession() {
        ClientSession session =
                new ClientSession("c1", "host.example", RateLimitBucket.withDefaults());
        session.setNickname("erin");
        session.setIdent("erin");
        session.setRealname("erin");
        return session;
    }

    @Test
    void secondCleanupCallForTheSameSessionIsANoOp() {
        WhowasHistory whowasHistory = new WhowasHistory(() -> 100);
        DisconnectCleanup cleanup =
                new DisconnectCleanup(
                        new NicknameRegistry(),
                        new ChannelRegistry(),
                        whowasHistory,
                        new ExtensionRegistry());
        ClientSession session = registeredSession();

        cleanup.cleanup(session, "first trigger");
        cleanup.cleanup(session, "second, racing trigger");

        assertThat(whowasHistory.mostRecentNFor("erin", 0)).hasSize(1);
    }

    @Test
    void anAnnouncementThatThrowsStillLetsTheCleanupReleaseTheSession() {
        NicknameRegistry nicknames = new NicknameRegistry();
        DisconnectCleanup cleanup =
                new DisconnectCleanup(
                        nicknames,
                        new ChannelRegistry(),
                        new WhowasHistory(() -> 100),
                        new ExtensionRegistry());
        ClientSession session = registeredSession();
        nicknames.claim("erin", session);

        boolean claimed =
                cleanup.cleanup(
                        session,
                        "reason",
                        () -> {
                            throw new IllegalStateException("announce failed");
                        });

        assertThat(claimed).isTrue();
        assertThat(nicknames.lookup("erin")).isEmpty();
    }

    /** The ERROR is the last line: whatever another task queues after it is dropped. */
    @Test
    void lineQueuedAfterTheErrorIsDropped() {
        ClientSession session = registeredSession();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (SessionWriter writer = new SessionWriter(session, out, TagRenderer.NONE)) {
            session.attachWriter(writer);
            DisconnectCleanup cleanup =
                    new DisconnectCleanup(
                            new NicknameRegistry(),
                            new ChannelRegistry(),
                            new WhowasHistory(() -> 100),
                            new ExtensionRegistry(),
                            () ->
                                    writer.enqueueRaw(
                                            net.jircd.protocol.Message.of(
                                                    net.jircd.protocol.Command.PING, "late")));

            cleanup.disconnectWithError(session, "bye", "bye");
        }
        assertThat(out.toString(StandardCharsets.UTF_8)).isEqualTo("ERROR bye\r\n");
    }

    @Test
    void firstCleanupCallClaimsTheClosingTransition() {
        DisconnectCleanup cleanup =
                new DisconnectCleanup(
                        new NicknameRegistry(),
                        new ChannelRegistry(),
                        new WhowasHistory(() -> 100),
                        new ExtensionRegistry());
        ClientSession session = registeredSession();

        cleanup.cleanup(session, "reason");

        assertThat(session.lifecycle().isClosing()).isTrue();
    }

    /**
     * The Step 1 join-between-removals interleaving is impossible with leaveAll's registry lock. An
     * admitted join serializes before cleanup and that joiner still receives the QUIT.
     */
    @Test
    void peerAdmittedBeforeCleanupReceivesQuit() throws Exception {
        ClientSession quitter = registeredSession();
        ClientSession newcomer =
                new ClientSession("newcomer", "host.example", RateLimitBucket.withDefaults());
        newcomer.setNickname("newcomer");
        ChannelRegistry registry = new ChannelRegistry();
        registry.join("#one", quitter, ignored -> true);
        registry.join("#two", quitter, ignored -> true);
        CountDownLatch claimed = new CountDownLatch(1);
        DisconnectCleanup cleanup =
                new DisconnectCleanup(
                        new NicknameRegistry(),
                        registry,
                        new WhowasHistory(() -> 100),
                        new ExtensionRegistry(),
                        claimed::countDown);
        CountDownLatch admitting = new CountDownLatch(1);
        CountDownLatch releaseAdmission = new CountDownLatch(1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (SessionWriter writer = new SessionWriter(newcomer, out, TagRenderer.NONE);
                var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            newcomer.attachWriter(writer);
            var joining =
                    executor.submit(() ->
                            registry.join(
                                    "#two",
                                    newcomer,
                                    channel -> {
                                        admitting.countDown();
                                        await(releaseAdmission);
                                        return true;
                                    }));
            var leaving =
                    executor.submit(() -> {
                        await(admitting);
                        cleanup.cleanup(quitter, "leaving");
                    });
            try {
                // Cleanup has claimed CLOSING and entered its body, while the admitted join still
                // holds the registry: the quitter keeps its memberships until the admission is
                // released.
                await(claimed);
                assertThat(quitter.lifecycle().isClosing()).isTrue();
                assertThat(quitter.channelMemberships()).hasSize(2);
                assertThat(leaving.isDone()).isFalse();
            } finally {
                releaseAdmission.countDown();
            }
            joining.get(5, TimeUnit.SECONDS);
            leaving.get(5, TimeUnit.SECONDS);
        }
        assertThat(out.toString(StandardCharsets.UTF_8))
                .isEqualTo(":erin!erin@host.example QUIT leaving\r\n");
        assertThat(quitter.channelMemberships()).isEmpty();
    }

    @Test
    void anErrorFromHostnameDisplayStillReleasesTheNicknameAndClosesTheWriter() {
        NicknameRegistry nicknames = new NicknameRegistry();
        ChannelRegistry channels = new ChannelRegistry();
        ExtensionRegistry extensions = new ExtensionRegistry();
        extensions.register(new FailingHostname());
        extensions.enable("failing-hostname");
        DisconnectCleanup cleanup =
                new DisconnectCleanup(
                        nicknames, channels, new WhowasHistory(() -> 100), extensions);
        ClientSession session = registeredSession();
        nicknames.claim("erin", session);
        channels.join("#one", session, ignored -> true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (SessionWriter writer = new SessionWriter(session, out, TagRenderer.NONE)) {
            session.attachWriter(writer);

            assertThatThrownBy(() -> cleanup.cleanup(session, "reason"))
                    .isInstanceOf(AssertionError.class)
                    .hasMessage("display failed");

            // Dropped by a closed writer; an open one would write it while closing below.
            writer.enqueueRaw(
                    net.jircd.protocol.Message.of(net.jircd.protocol.Command.PING, "late"));
        }
        assertThat(out.toString(StandardCharsets.UTF_8)).isEmpty();
        assertThat(nicknames.lookup("erin")).isEmpty();
        assertThat(session.channelMemberships()).isEmpty();
    }

    private static final class FailingHostname
            implements ServerExtension, HostnameDisplayExtension {
        @Override
        public String id() {
            return "failing-hostname";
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
            throw new AssertionError("display failed");
        }
    }

    @Test
    void aFailingHostnameDisplayIsAskedOnceForTheQuitAndTheWhowasEntry() {
        AtomicInteger lookups = new AtomicInteger();
        NicknameRegistry nicknames = new NicknameRegistry();
        ChannelRegistry channels = new ChannelRegistry();
        ExtensionRegistry extensions = new ExtensionRegistry();
        extensions.register(new CountingFailingHostname(lookups));
        extensions.enable("counting-failing-hostname");
        WhowasHistory whowas = new WhowasHistory(() -> 100);
        DisconnectCleanup cleanup = new DisconnectCleanup(nicknames, channels, whowas, extensions);
        ClientSession session = registeredSession();
        nicknames.claim("erin", session);
        ClientSession peer =
                new ClientSession("peer", "peer.example", RateLimitBucket.withDefaults());
        peer.setNickname("peer");
        peer.setIdent("peer");
        channels.join("#one", session, ignored -> true);
        channels.join("#one", peer, ignored -> true);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (SessionWriter writer = new SessionWriter(peer, out, TagRenderer.NONE)) {
            peer.attachWriter(writer);
            cleanup.cleanup(session, "gone");
        }

        assertThat(out.toString(StandardCharsets.UTF_8))
                .isEqualTo(":erin!erin@hidden.invalid QUIT gone\r\n");
        assertThat(whowas.mostRecentFor("erin"))
                .get()
                .extracting(WhowasEntry::presentedHostname)
                .isEqualTo("hidden.invalid");
        assertThat(lookups).hasValue(1);
    }

    private static final class CountingFailingHostname
            implements ServerExtension, HostnameDisplayExtension {
        private final AtomicInteger lookups;

        CountingFailingHostname(AtomicInteger lookups) {
            this.lookups = lookups;
        }

        @Override
        public String id() {
            return "counting-failing-hostname";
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
            lookups.incrementAndGet();
            throw new IllegalStateException("display failed");
        }
    }

    private static void await(CountDownLatch latch) {
        try {
            assertThat(latch.await(5, TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test
    void cleanupLeavesThreeChannelsNotifiesEachNeighborOnceAndIsIdempotent() {
        ClientSession quitter = registeredSession();
        ClientSession alice =
                new ClientSession("alice", "host.example", RateLimitBucket.withDefaults());
        alice.setNickname("alice");
        ClientSession bob =
                new ClientSession("bob", "host.example", RateLimitBucket.withDefaults());
        bob.setNickname("bob");
        ChannelRegistry registry = new ChannelRegistry();
        for (String name : List.of("#shared", "#also-shared", "#solo")) {
            registry.join(name, quitter, ignored -> true);
        }
        for (String name : List.of("#shared", "#also-shared")) {
            registry.join(name, alice, ignored -> true);
            registry.join(name, bob, ignored -> true);
        }
        List<Channel> channels = List.copyOf(quitter.channelMemberships());
        channels.forEach(channel -> channel.grantVoice(quitter));
        NicknameRegistry nicknames = new NicknameRegistry();
        assertThat(nicknames.claim("erin", quitter)).isTrue();
        WhowasHistory history = new WhowasHistory(() -> 100);
        DisconnectCleanup cleanup =
                new DisconnectCleanup(nicknames, registry, history, new ExtensionRegistry());
        ByteArrayOutputStream aliceOut = new ByteArrayOutputStream();
        ByteArrayOutputStream bobOut = new ByteArrayOutputStream();
        try (SessionWriter aliceWriter = new SessionWriter(alice, aliceOut, TagRenderer.NONE);
                SessionWriter bobWriter = new SessionWriter(bob, bobOut, TagRenderer.NONE)) {
            alice.attachWriter(aliceWriter);
            bob.attachWriter(bobWriter);
            cleanup.cleanup(quitter, "finished");
            assertThat(quitter.channelMemberships()).isEmpty();
            assertThat(registry.lookup("#solo")).isEmpty();
            assertThat(registry.all()).hasSize(2);
            for (Channel channel : channels) {
                assertThat(channel.members()).doesNotContain(quitter);
                assertThat(channel.operators()).doesNotContain(quitter);
                assertThat(channel.voiced()).doesNotContain(quitter);
            }
            cleanup.cleanup(quitter, "duplicate");
        }
        assertThat(aliceOut.toString(StandardCharsets.UTF_8))
                .isEqualTo(":erin!erin@host.example QUIT finished\r\n");
        assertThat(bobOut.toString(StandardCharsets.UTF_8))
                .isEqualTo(":erin!erin@host.example QUIT finished\r\n");
        assertThat(history.mostRecentNFor("erin", 0)).hasSize(1);
        assertThat(nicknames.claim("erin", alice)).isTrue();
    }

    @Test
    void aCleanupThatAnnouncesClaimsClosingBeforeItsAnnouncementRuns() {
        DisconnectCleanup cleanup =
                new DisconnectCleanup(
                        new NicknameRegistry(),
                        new ChannelRegistry(),
                        new WhowasHistory(() -> 100),
                        new ExtensionRegistry());
        ClientSession session = registeredSession();
        boolean[] closingWhenAnnounced = new boolean[1];

        boolean claimed =
                cleanup.cleanup(
                        session,
                        "Server shutting down",
                        () -> closingWhenAnnounced[0] = session.lifecycle().isClosing());

        // The read loop must see CLOSING before the final line exists (133.5).
        assertThat(claimed).isTrue();
        assertThat(closingWhenAnnounced[0]).isTrue();
    }

    @Test
    void aSessionAnotherTriggerAlreadyClaimedGetsNoAnnouncement() {
        DisconnectCleanup cleanup =
                new DisconnectCleanup(
                        new NicknameRegistry(),
                        new ChannelRegistry(),
                        new WhowasHistory(() -> 100),
                        new ExtensionRegistry());
        ClientSession session = registeredSession();
        cleanup.cleanup(session, "QUIT");
        boolean[] announced = new boolean[1];

        boolean claimed =
                cleanup.cleanup(session, "Server shutting down", () -> announced[0] = true);

        // The earlier disconnect keeps its outcome (133.4).
        assertThat(claimed).isFalse();
        assertThat(announced[0]).isFalse();
    }
}
