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
package net.jircd.core.session.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.jircd.core.extension.ExtensionRegistry;
import net.jircd.core.session.BanEntry;
import net.jircd.core.session.Channel;
import net.jircd.core.session.ChannelRegistry;
import net.jircd.core.session.ClientSession;
import net.jircd.core.session.CoreChannelModes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Every way channel {@code MODE} stops or skips a change, asserting the exact replies, the
 * resulting channel state and how often the pre-change seam ran.
 */
class ModeCommandExitsTest {

    private static final String ECHO = ":requester!requester@host.example MODE #c ";

    private final HandlerHarness harness = new HandlerHarness();
    private final ChannelRegistry registry = new ChannelRegistry();
    private final ClientSession requester = harness.register("requester");
    private final ClientSession target = harness.register("target");
    private final ClientSession outsider = harness.register("outsider");
    private final Channel channel =
            registry.join("#c", requester, ignored -> true).orElseThrow().channel();
    private final AtomicInteger changes = new AtomicInteger();
    private int maxModes = 20;
    private Runnable beforeSecondChange = () -> {};

    ModeCommandExitsTest() {
        registry.join("#c", target, ignored -> true);
    }

    private List<String> mode(String arguments) throws Exception {
        ModeCommandHandler handler =
                new ModeCommandHandler(
                        registry,
                        harness.nicknames,
                        new ExtensionRegistry(),
                        () -> "server",
                        () -> maxModes,
                        () -> {
                            if (changes.incrementAndGet() == 2) {
                                beforeSecondChange.run();
                            }
                        });
        return RawReplies.run(handler, requester, "MODE " + arguments);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "+mzn            | 472 requester z :is unknown mode char to me",
                "+mon            | 461 requester MODE :Not enough parameters",
                "+mon nobody     | 401 requester nobody :No such nick/channel",
                "+mon outsider   | 441 requester outsider :They aren't on that channel",
                "+mkn            | 461 requester MODE :Not enough parameters",
                "+mbn            | 461 requester MODE :Not enough parameters",
                "+mln            | 461 requester MODE :Not enough parameters",
            })
    void anErrorStopsTheCommandAndTheEarlierChangesAreEchoedAfterIt(String arguments, String error)
            throws Exception {
        assertThat(mode("#c " + arguments)).containsExactly(":server " + error, ECHO + "+m");
        assertThat(channel.activeModes()).containsExactly(CoreChannelModes.MODERATED);
        assertThat(channel.operators()).containsExactly(requester);
        assertThat(channel.key()).isNull();
        assertThat(channel.memberLimit()).isZero();
        assertThat(channel.bans()).isEmpty();
        assertThat(changes).hasValue(1);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "+mln many",
                "+mln 0",
                "+mln -3",
                "+mkn :",
                "+mkn :has space",
            })
    void anUnusableValueStopsTheCommandSilently(String arguments) throws Exception {
        assertThat(mode("#c " + arguments)).containsExactly(ECHO + "+m");
        assertThat(channel.activeModes()).containsExactly(CoreChannelModes.MODERATED);
        assertThat(channel.key()).isNull();
        assertThat(channel.memberLimit()).isZero();
        assertThat(changes).hasValue(1);
    }

    @Test
    void anUnusableFirstValueProducesNoReplyAtAll() throws Exception {
        assertThat(mode("#c +lm many")).isEmpty();
        assertThat(channel.activeModes()).isEmpty();
        assertThat(changes).hasValue(0);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "+kkm one two",
                // The limit is checked before the missing parameter, so there is no 461.
                "+kkm one",
                "+kom one",
                "+kbm one",
                "+klm one",
            })
    void theParameterLimitStopsTheCommandSilently(String arguments) throws Exception {
        maxModes = 1;
        assertThat(mode("#c " + arguments)).containsExactly(ECHO + "+k one");
        assertThat(channel.key()).isEqualTo("one");
        assertThat(channel.activeModes()).isEmpty();
        assertThat(channel.operators()).containsExactly(requester);
        assertThat(channel.bans()).isEmpty();
        assertThat(changes).hasValue(1);
    }

    @Test
    void flagsWithoutAParameterDoNotCountTowardsTheLimit() throws Exception {
        maxModes = 1;
        channel.setMemberLimit(5);
        assertThat(mode("#c +m-l+kn key")).containsExactly(ECHO + "+m-l+kn key");
        assertThat(channel.activeModes())
                .containsExactlyInAnyOrder(
                        CoreChannelModes.MODERATED, CoreChannelModes.MEMBERS_ONLY);
        assertThat(channel.memberLimit()).isZero();
        assertThat(channel.key()).isEqualTo("key");
    }

    @Test
    void everyKindAppliesAndEchoesItsParameterInOrder() throws Exception {
        assertThat(mode("#c +movlkbe-n TARGET target 5 key bad worse"))
                .containsExactly(ECHO + "+movlkbe-n target target 5 key bad!*@* worse!*@*");
        assertThat(channel.activeModes()).containsExactly(CoreChannelModes.MODERATED);
        assertThat(channel.operators()).containsExactlyInAnyOrder(requester, target);
        assertThat(channel.voiced()).containsExactly(target);
        assertThat(channel.memberLimit()).isEqualTo(5);
        assertThat(channel.key()).isEqualTo("key");
        assertThat(channel.bans()).extracting(BanEntry::mask).containsExactly("bad!*@*");

        assertThat(mode("#c -ovlkb target target whatever bad"))
                .containsExactly(ECHO + "-ovlkb target target whatever bad!*@*");
        assertThat(channel.operators()).containsExactly(requester);
        assertThat(channel.voiced()).isEmpty();
        assertThat(channel.memberLimit()).isZero();
        assertThat(channel.key()).isNull();
        assertThat(channel.bans()).isEmpty();
    }

    @Test
    void aFullListStopsTheCommandWith478() throws Exception {
        for (int i = 0; i < Channel.MAX_BANS; i++) {
            channel.addBan(new BanEntry("m" + i + "!*@*", "requester", Instant.now()));
        }
        assertThat(mode("#c +mbn extra"))
                .containsExactly(
                        ":server 478 requester #c extra!*@* :Channel list is full (+b)",
                        ECHO + "+m");
        assertThat(channel.bans()).hasSize(Channel.MAX_BANS);
        assertThat(channel.activeModes()).containsExactly(CoreChannelModes.MODERATED);
        assertThat(changes).hasValue(2);
    }

    @ParameterizedTest
    @CsvSource({
        "+mnt,",
        "+m-ln,",
        "+mon, target",
        "+mln, 5",
        "+mkn, key",
        "-mkn, key",
        "+mbn, bad",
        "+m-bn, bad",
    })
    void losingOperatorStatusMidCommandEchoesOnlyTheEarlierChange(String flags, String parameter)
            throws Exception {
        String first = flags.substring(0, 2);
        boolean unsettingModerated = first.equals("-m");
        boolean removingKey = flags.equals("-mkn");
        boolean removingBan = flags.equals("+m-bn");
        channel.setMemberLimit(9);
        if (unsettingModerated) {
            channel.setMode(CoreChannelModes.MODERATED);
        }
        if (removingKey) {
            channel.setKey("key");
        }
        if (removingBan) {
            channel.addBan(new BanEntry("bad!*@*", "requester", Instant.now()));
        }
        beforeSecondChange = () -> channel.revokeOperator(requester);

        List<String> replies = mode("#c " + flags + (parameter == null ? "" : " " + parameter));

        assertThat(channel.activeModes())
                .containsExactlyElementsOf(
                        unsettingModerated ? List.of() : List.of(CoreChannelModes.MODERATED));
        assertThat(channel.operators()).isEmpty();
        assertThat(channel.memberLimit()).isEqualTo(9);
        assertThat(channel.key()).isEqualTo(removingKey ? "key" : null);
        assertThat(channel.bans())
                .extracting(BanEntry::mask)
                .containsExactlyElementsOf(removingBan ? List.of("bad!*@*") : List.of());
        assertThat(replies)
                .containsExactly(
                        ":server 482 requester #c :You're not channel operator", ECHO + first);
        assertThat(changes).hasValue(2);
    }

    @Test
    void aTargetLeavingMidCommandGets441AfterTheEarlierChange() throws Exception {
        beforeSecondChange = () -> registry.part(channel, target).orElseThrow();
        assertThat(mode("#c +mon target"))
                .containsExactly(
                        ":server 441 requester target :They aren't on that channel", ECHO + "+m");
        assertThat(channel.operators()).containsExactly(requester);
        assertThat(channel.activeModes()).containsExactly(CoreChannelModes.MODERATED);
    }

    @Test
    void channelModeIsReportsEverySettingAndNoListOrMemberModes() throws Exception {
        mode("#c +mnovlkb target target 5 key bad");
        List<String> replies = mode("#c");
        assertThat(replies).hasSize(2);
        List<String> fields = new ArrayList<>(List.of(replies.getFirst().split(" ")));
        assertThat(fields).startsWith(":server", "324", "requester", "#c").hasSize(7);
        String letters = fields.get(4);
        assertThat(letters).startsWith("+");
        assertThat(letters.substring(1).split("")).containsExactlyInAnyOrder("m", "n", "l", "k");
        // Values follow the order their letters appear in; the catalog order is not fixed.
        assertThat(fields.subList(5, 7))
                .containsExactlyElementsOf(
                        letters.indexOf('l') < letters.indexOf('k')
                                ? List.of("5", "key")
                                : List.of("key", "5"));
        assertThat(replies.get(1))
                .isEqualTo(":server 329 requester #c " + channel.createdAt().getEpochSecond());
    }

    @Test
    void channelModeIsIsABarePlusWhenNothingIsSet() throws Exception {
        assertThat(mode("#c"))
                .containsExactly(
                        ":server 324 requester #c +",
                        ":server 329 requester #c " + channel.createdAt().getEpochSecond());
    }

    @Test
    void channelModeIsHidesASecretChannelFromANonMember() throws Exception {
        mode("#c +s");
        ModeCommandHandler handler =
                new ModeCommandHandler(
                        registry,
                        harness.nicknames,
                        new ExtensionRegistry(),
                        () -> "server",
                        () -> maxModes);
        assertThat(RawReplies.run(handler, outsider, "MODE #c"))
                .containsExactly(":server 403 outsider #c :No such channel");
    }

    @Test
    void channelModeIsStaysConsistentWhileTheKeyAndLimitChange() throws Exception {
        AtomicBoolean done = new AtomicBoolean();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch firstCycle = new CountDownLatch(1);
        Thread toggler =
                new Thread(() -> {
                    try {
                        while (!done.get()) {
                            channel.setKey("key");
                            channel.setMemberLimit(5);
                            channel.setKey(null);
                            channel.setMemberLimit(0);
                            firstCycle.countDown();
                        }
                    } catch (Throwable t) {
                        failure.set(t);
                    }
                });
        toggler.setDaemon(true);
        toggler.start();
        Set<String> seen = new HashSet<>();
        try {
            assertThat(firstCycle.await(5, TimeUnit.SECONDS)).isTrue();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);
            for (int i = 0; i < 200_000 && System.nanoTime() < deadline; i++) {
                String letters = assertConsistentChannelModeIs(mode("#c"));
                seen.add(letters.contains("k") ? "k set" : "k unset");
                seen.add(letters.contains("l") ? "l set" : "l unset");
            }
        } finally {
            done.set(true);
            toggler.join(TimeUnit.SECONDS.toMillis(5));
        }
        assertThat(toggler.isAlive()).isFalse();
        assertThat(failure.get()).isNull();
        // The queries saw the other thread's changes, not one unchanging state.
        assertThat(seen).containsExactlyInAnyOrder("k set", "k unset", "l set", "l unset");
    }

    // Returns the mode letters of the 324 reply.
    private static String assertConsistentChannelModeIs(List<String> replies) {
        assertThat(replies).hasSize(2);
        assertThat(replies.get(0)).startsWith(":server 324 requester #c +");
        assertThat(replies.get(1)).startsWith(":server 329 requester #c ");
        String[] fields = replies.get(0).split(" ");
        String letters = fields[4].substring(1);
        List<String> expected = new ArrayList<>();
        for (char letter : letters.toCharArray()) {
            expected.add(letter == 'l' ? "5" : "key");
        }
        assertThat(List.of(fields).subList(5, fields.length)).isEqualTo(expected);
        return letters;
    }
}
