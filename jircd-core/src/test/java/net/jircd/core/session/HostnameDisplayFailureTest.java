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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.stream.Stream;
import net.jircd.core.extension.ExtensionRegistry;
import net.jircd.core.extension.HostnameDisplayExtension;
import net.jircd.core.extension.ServerContext;
import net.jircd.core.extension.ServerExtension;
import net.jircd.core.session.command.JoinCommandHandler;
import net.jircd.core.session.command.MessageCommandHandler;
import net.jircd.protocol.MalformedMessageException;
import net.jircd.protocol.MessageParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

/**
 * A hostname-display extension that fails must not fail the command, reveal the real hostname, or
 * let a user past a ban (#211).
 */
class HostnameDisplayFailureTest {

    private static final String REAL = "203.0.113.9";
    private static final String PLACEHOLDER = "hidden.invalid";

    private final SwitchableCloak cloak = new SwitchableCloak();
    private final ExtensionRegistry extensions = new ExtensionRegistry();
    private final ChannelRegistry channels = new ChannelRegistry();
    private final NicknameRegistry nicknames = new NicknameRegistry();
    private final ClientSession owner = session("owner");
    private final ClientSession joiner = session("joiner");
    private final ByteArrayOutputStream ownerOut = new ByteArrayOutputStream();
    private final ByteArrayOutputStream joinerOut = new ByteArrayOutputStream();
    private final SessionWriter ownerWriter = new SessionWriter(owner, ownerOut, TagRenderer.NONE);
    private final SessionWriter joinerWriter =
            new SessionWriter(joiner, joinerOut, TagRenderer.NONE);

    HostnameDisplayFailureTest() {
        extensions.register(cloak);
        extensions.enable("switchable-cloak");
        owner.attachWriter(ownerWriter);
        joiner.attachWriter(joinerWriter);
        nicknames.claim("owner", owner);
        nicknames.claim("joiner", joiner);
    }

    @AfterEach
    void close() {
        ownerWriter.close();
        joinerWriter.close();
        PresentedIdentity.useClockForTest(System::nanoTime);
    }

    static Stream<Arguments> failures() {
        return Stream.of(
                failure(
                        "runtime exception",
                        () -> {
                            throw new IllegalStateException("display failed for " + REAL);
                        }),
                failure(
                        "linkage error",
                        () -> {
                            throw new NoClassDefFoundError("gone " + REAL);
                        }),
                failure("null", () -> null),
                failure("empty", () -> ""),
                failure("space", () -> "two words"),
                failure("line break", () -> "a\r\nQUIT"),
                failure("control character", () -> "a\u0001b"));
    }

    private static Arguments failure(String name, Supplier<String> display) {
        return Arguments.of(name, display);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("failures")
    void aFailedDisplayShowsThePlaceholderAndResolvesNothing(
            String name, Supplier<String> display) {
        cloak.behaviour.set(display);

        assertThat(PresentedIdentity.displayHostname(joiner, extensions)).isEqualTo(PLACEHOLDER);
        assertThat(PresentedIdentity.presentedForm(joiner, extensions))
                .isEqualTo("joiner!joiner@" + PLACEHOLDER);
        assertThat(PresentedIdentity.resolvedForm(joiner, extensions)).isEmpty();
    }

    @Test
    void aWorkingDisplayResolves() {
        assertThat(PresentedIdentity.resolvedForm(joiner, extensions))
                .contains("joiner!joiner@cloaked.example");
    }

    @Test
    void theFailureWarningNamesOnlyTheExtensionAndTypeOncePerMinute() {
        AtomicLong now = new AtomicLong(1_000_000_000L);
        PresentedIdentity.useClockForTest(now::get);
        cloak.fail();
        Logger logger = (Logger) LoggerFactory.getLogger(PresentedIdentity.class);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        logger.addAppender(log);
        try {
            PresentedIdentity.displayHostname(joiner, extensions);
            now.addAndGet(59_000_000_000L);
            PresentedIdentity.resolvedForm(joiner, extensions);
            assertThat(log.list)
                    .singleElement()
                    .satisfies(event -> {
                        assertThat(event.getLevel()).isEqualTo(Level.WARN);
                        assertThat(event.getFormattedMessage())
                                .contains("switchable-cloak")
                                .contains("IllegalStateException")
                                .doesNotContain(REAL)
                                .doesNotContain("display failed");
                        assertThat(event.getThrowableProxy()).isNull();
                    });

            now.addAndGet(2_000_000_000L);
            PresentedIdentity.displayHostname(joiner, extensions);
            assertThat(log.list).hasSize(2);
        } finally {
            logger.detachAppender(log);
        }
    }

    @Test
    void aUserWhoseDisplayedIdentityIsBannedStaysOutWhenTheDisplayFails()
            throws MalformedMessageException {
        Channel channel = ownedChannel();
        channel.addBan(ban("*!*@cloaked.example"));
        cloak.fail();

        join();

        assertThat(joinerText()).contains(" 474 joiner #c :Cannot join channel (+b)");
        assertThat(channel.members()).containsExactly(owner);
        assertThat(joiner.channelMemberships()).isEmpty();
    }

    @Test
    void aJoinWithoutBansUsesThePlaceholder() throws MalformedMessageException {
        Channel channel = ownedChannel();
        cloak.fail();

        join();

        assertThat(channel.members()).containsExactlyInAnyOrder(owner, joiner);
        assertThat(ownerText())
                .contains(":joiner!joiner@" + PLACEHOLDER + " JOIN #c")
                .doesNotContain(REAL);
    }

    @Test
    void aFailedDisplayGrantsNoInviteException() throws MalformedMessageException {
        Channel channel = ownedChannel();
        channel.setMode(CoreChannelModes.INVITE_ONLY);
        channel.applyAsOperator(
                owner,
                new ChannelModeChange.ListAdd(
                        CoreChannelModes.INVITE_EXCEPTION, ban("*!*@" + PLACEHOLDER)));
        cloak.fail();

        join();

        assertThat(joinerText()).contains(" 473 joiner #c :Cannot join channel (+i)");
        assertThat(channel.members()).containsExactly(owner);
    }

    @Test
    void aBannedChannelRefusesMessagesWhenTheDisplayFails() throws MalformedMessageException {
        Channel channel = ownedChannel();
        channels.join("#c", joiner, ignored -> true);
        channel.addBan(ban("*!*@cloaked.example"));
        cloak.fail();

        send("PRIVMSG #c :evasion");
        send("NOTICE #c :evasion");

        assertThat(joinerText())
                .containsOnlyOnce(" 404 joiner #c :Cannot send to channel")
                .doesNotContain("NOTICE");
        assertThat(ownerText()).doesNotContain("evasion");
    }

    @Test
    void aChannelWithoutBansDeliversFromThePlaceholder() throws MalformedMessageException {
        ownedChannel();
        channels.join("#c", joiner, ignored -> true);
        cloak.fail();

        send("PRIVMSG #c :hello");

        assertThat(ownerText())
                .contains(":joiner!joiner@" + PLACEHOLDER + " PRIVMSG #c hello")
                .doesNotContain(REAL);
    }

    private Channel ownedChannel() {
        return channels.join("#c", owner, ignored -> true).orElseThrow().channel();
    }

    private void join() throws MalformedMessageException {
        new JoinCommandHandler(channels, extensions, () -> "server", () -> 50)
                .handle(joiner, MessageParser.parse("JOIN #c"));
    }

    private void send(String line) throws MalformedMessageException {
        new MessageCommandHandler(
                        channels, nicknames, extensions, () -> "server", line.startsWith("NOTICE"))
                .handle(joiner, MessageParser.parse(line));
    }

    private String joinerText() {
        joinerWriter.close();
        return joinerOut.toString(StandardCharsets.UTF_8);
    }

    private String ownerText() {
        ownerWriter.close();
        return ownerOut.toString(StandardCharsets.UTF_8);
    }

    private static BanEntry ban(String mask) {
        return new BanEntry(mask, "owner", Instant.EPOCH);
    }

    private static ClientSession session(String nick) {
        ClientSession session = new ClientSession(nick, REAL, RateLimitBucket.withDefaults());
        session.setNickname(nick);
        session.setIdent(nick);
        return session;
    }

    private static final class SwitchableCloak
            implements ServerExtension, HostnameDisplayExtension {
        final AtomicReference<Supplier<String>> behaviour =
                new AtomicReference<>(() -> "cloaked.example");

        void fail() {
            behaviour.set(() -> {
                throw new IllegalStateException("display failed for " + REAL);
            });
        }

        @Override
        public String id() {
            return "switchable-cloak";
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
            return behaviour.get().get();
        }
    }
}
