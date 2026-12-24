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
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Spec 018: channel flag {@code +c} over real sockets. */
class StripFormattingModeTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    private static final String BOLD = "\u0002";
    private static final String COLOUR = "\u0003";
    private static final String CTCP = "\u0001";
    private static final String FORMATTED =
            BOLD + "bold" + "\u000F " + COLOUR + "04,12red\u001F under\u0007  ";
    private static final String PLAIN = "bold red under  ";

    private static final String ENABLED_YAML =
            "server-extensions:\n  strip-formatting: enabled\n"
                    + TestServer.ALL_CAPABILITIES_ENABLED_YAML
                    + "  away-notify: enabled\n";

    private static RawIrcClient register(TestServer server, String nick, String... capabilities)
            throws Exception {
        RawIrcClient client = RawIrcClient.connectPlaintext(server.plaintextPort());
        if (capabilities.length > 0) {
            client.send("CAP REQ :" + String.join(" ", capabilities));
            client.readUntil("ACK", TIMEOUT);
            client.send("CAP END");
        }
        client.registerAndAwaitWelcome(nick, nick);
        return client;
    }

    private static void join(RawIrcClient client, String channel) throws Exception {
        client.send("JOIN " + channel);
        client.readUntil("366", TIMEOUT);
    }

    /** Every line the client has received up to a PING barrier, without the PONG. */
    private static List<String> drain(RawIrcClient client) throws Exception {
        List<String> lines = new ArrayList<>(client.readThroughPong(TIMEOUT));
        lines.removeIf(line -> line.contains("PONG "));
        return lines;
    }

    private static List<String> messages(List<String> lines) {
        return lines.stream()
                .filter(line -> line.contains(" PRIVMSG ") || line.contains(" NOTICE "))
                .toList();
    }

    /** The trailing text of the next line holding {@code marker}. */
    private static String text(RawIrcClient client, String marker) throws Exception {
        String line = client.readUntil(marker, TIMEOUT);
        return line.substring(line.indexOf(marker) + marker.length());
    }

    /** {@code op} is channel operator of {@code #t}, {@code member} an ordinary member. */
    private static void channelPair(RawIrcClient op, RawIrcClient member) throws Exception {
        join(op, "#t");
        join(member, "#t");
        drain(op);
    }

    private static void setMode(RawIrcClient op, RawIrcClient member, String change)
            throws Exception {
        op.send("MODE #t " + change);
        op.readUntil("MODE #t " + change, TIMEOUT);
        member.readUntil("MODE #t " + change, TIMEOUT);
    }

    @Test
    void messagesArriveWithoutFormattingAndTheSenderGetsNoReply() throws Exception {
        try (TestServer server = TestServer.start(ENABLED_YAML);
                RawIrcClient op = register(server, "op");
                RawIrcClient member = register(server, "member")) {
            channelPair(op, member);
            setMode(op, member, "+c");

            member.send("PRIVMSG #t :" + FORMATTED);
            member.send("NOTICE #t :" + FORMATTED);
            member.send("PRIVMSG #t :" + CTCP + "ACTION " + BOLD + "waves" + CTCP);
            member.send("PRIVMSG #t :caf\u00e9 😀 plain  ");

            assertThat(text(op, "PRIVMSG #t :")).isEqualTo(PLAIN);
            assertThat(text(op, "NOTICE #t :")).isEqualTo(PLAIN);
            assertThat(text(op, "PRIVMSG #t :")).isEqualTo(CTCP + "ACTION waves" + CTCP);
            assertThat(text(op, "PRIVMSG #t :")).isEqualTo("caf\u00e9 😀 plain  ");
            assertThat(drain(member)).isEmpty();
        }
    }

    @Test
    void onlyAnOperatorSetsTheFlagAndWithoutItTheBytesAreUnchanged() throws Exception {
        try (TestServer server = TestServer.start(ENABLED_YAML);
                RawIrcClient op = register(server, "op");
                RawIrcClient member = register(server, "member")) {
            channelPair(op, member);

            member.send("PRIVMSG #t :" + FORMATTED);
            assertThat(text(op, "PRIVMSG #t :")).isEqualTo(FORMATTED);

            member.send("MODE #t +c");
            member.readUntil(" 482 ", TIMEOUT);
            op.send("MODE #t");
            assertThat(op.readUntil(" 324 ", TIMEOUT)).endsWith("#t +");

            setMode(op, member, "+c");
            op.send("MODE #t");
            assertThat(op.readUntil(" 324 ", TIMEOUT)).endsWith("+c");

            setMode(op, member, "-c");
            member.send("PRIVMSG #t :" + FORMATTED);
            assertThat(text(op, "PRIVMSG #t :")).isEqualTo(FORMATTED);
        }
    }

    @Test
    void aMessageWithNothingLeftReachesNobody() throws Exception {
        try (TestServer server = TestServer.start(ENABLED_YAML);
                RawIrcClient op = register(server, "op");
                RawIrcClient member = register(server, "member")) {
            channelPair(op, member);
            setMode(op, member, "+c");

            member.send("PRIVMSG #t :" + BOLD + " " + COLOUR + "04");
            member.send("NOTICE #t :" + BOLD);

            assertThat(drain(member)).singleElement().asString().contains(" 412 member ");
            assertThat(messages(drain(op))).isEmpty();
        }
    }

    @Test
    void operatorsAndVoicedMembersAreStrippedAndRestrictionsAnswerFirst() throws Exception {
        try (TestServer server = TestServer.start(ENABLED_YAML);
                RawIrcClient op = register(server, "op");
                RawIrcClient member = register(server, "member")) {
            channelPair(op, member);
            setMode(op, member, "+c");

            op.send("PRIVMSG #t :" + FORMATTED);
            assertThat(text(member, "PRIVMSG #t :")).isEqualTo(PLAIN);

            setMode(op, member, "+m");
            member.send("PRIVMSG #t :" + BOLD);
            assertThat(drain(member)).singleElement().asString().contains(" 404 ");
            assertThat(messages(drain(op))).isEmpty();

            op.send("MODE #t +v member");
            member.readUntil("+v member", TIMEOUT);
            member.send("PRIVMSG #t :" + FORMATTED);
            assertThat(text(op, "PRIVMSG #t :")).isEqualTo(PLAIN);
        }
    }

    @Test
    void theEchoCarriesTheStrippedText() throws Exception {
        try (TestServer server = TestServer.start(ENABLED_YAML);
                RawIrcClient op = register(server, "op");
                RawIrcClient member = register(server, "member", "echo-message")) {
            channelPair(op, member);
            setMode(op, member, "+c");

            member.send("PRIVMSG #t :" + FORMATTED);

            assertThat(member.readUntil("PRIVMSG #t :", TIMEOUT))
                    .startsWith(":member!")
                    .endsWith(" PRIVMSG #t :" + PLAIN);
            assertThat(op.readUntil("PRIVMSG #t :", TIMEOUT))
                    .startsWith(":member!")
                    .endsWith(" PRIVMSG #t :" + PLAIN);
        }
    }

    /** The flag group of {@code CHANMODES} in the {@code 005} lines. */
    private static String advertisedFlags(List<String> lines) {
        String isupport =
                lines.stream()
                        .filter(line -> line.contains("CHANMODES="))
                        .findFirst()
                        .orElseThrow();
        String chanModes = isupport.substring(isupport.indexOf("CHANMODES=")).split(" ")[0];
        return chanModes.substring(chanModes.lastIndexOf(',') + 1);
    }

    /** Registers {@code nick} and returns the channel modes of {@code 004} and {@code 005}. */
    private static List<String> advertisedOnRegistration(TestServer server, String nick)
            throws Exception {
        try (RawIrcClient client = RawIrcClient.connectPlaintext(server.plaintextPort())) {
            client.send("NICK " + nick);
            client.send("USER " + nick + " 0 * :" + nick);
            List<String> lines = drain(client);
            String myInfo =
                    lines.stream().filter(line -> line.contains(" 004 ")).findFirst().orElseThrow();
            return List.of(myInfo.split(" ")[6], advertisedFlags(lines));
        }
    }

    private static String serverYaml(boolean enabled) {
        return "server-extensions:\n  admin: enabled\n"
                + "  strip-formatting: "
                + (enabled ? "enabled\n" : "disabled\n")
                + TestServer.adminEnabledYaml()
                        .substring(
                                TestServer.adminEnabledYaml().indexOf("administratorCredentials:"));
    }

    private static void reload(TestServer server, RawIrcClient op, boolean enabled)
            throws Exception {
        Files.writeString(server.configPath, TestServer.baseYaml() + serverYaml(enabled));
        op.send("REHASH");
        op.readUntil(" 382 ", TIMEOUT);
    }

    @Test
    void theModeIsNotAvailableUnlessTheExtensionIsEnabled() throws Exception {
        try (TestServer server = TestServer.start();
                RawIrcClient op = register(server, "op")) {
            join(op, "#t");

            op.send("MODE #t +c");

            assertThat(op.readUntil(" 472 ", TIMEOUT))
                    .endsWith(" 472 op c :is unknown mode char to me");
            assertThat(advertisedOnRegistration(server, "new"))
                    .hasSize(2)
                    .allSatisfy(modes -> assertThat(modes).doesNotContain("c"));
        }
    }

    @Test
    void theModeFollowsTheExtensionThroughReloads() throws Exception {
        try (TestServer server = TestServer.start(serverYaml(true));
                RawIrcClient op = register(server, "op");
                RawIrcClient member = register(server, "member")) {
            op.send("OPER " + TestServer.ADMIN_USERNAME + " :" + TestServer.ADMIN_PASSWORD);
            op.readUntil(" 381 ", TIMEOUT);
            channelPair(op, member);
            setMode(op, member, "+c");
            assertThat(advertisedOnRegistration(server, "first"))
                    .hasSize(2)
                    .allSatisfy(modes -> assertThat(modes).contains("c"));
            op.send("VERSION");
            assertThat(advertisedFlags(drain(op))).contains("c");

            reload(server, op, true);
            member.send("PRIVMSG #t :" + FORMATTED);
            assertThat(text(op, "PRIVMSG #t :")).isEqualTo(PLAIN);

            reload(server, op, false);
            member.send("PRIVMSG #t :" + FORMATTED);
            assertThat(text(op, "PRIVMSG #t :")).isEqualTo(FORMATTED);
            op.send("MODE #t");
            assertThat(op.readUntil(" 324 ", TIMEOUT)).endsWith("#t +");
            op.send("MODE #t -c");
            assertThat(op.readUntil(" 472 ", TIMEOUT)).contains(" 472 op c ");
            assertThat(advertisedOnRegistration(server, "second"))
                    .hasSize(2)
                    .allSatisfy(modes -> assertThat(modes).doesNotContain("c"));
            op.send("VERSION");
            assertThat(advertisedFlags(drain(op))).doesNotContain("c");

            reload(server, op, true);
            op.send("MODE #t");
            assertThat(op.readUntil(" 324 ", TIMEOUT)).endsWith("#t +c");
            member.send("PRIVMSG #t :" + FORMATTED);
            assertThat(text(op, "PRIVMSG #t :")).isEqualTo(PLAIN);
        }
    }

    @Test
    void otherTextsAreNotChanged() throws Exception {
        String reason = BOLD + "why not";
        try (TestServer server = TestServer.start(ENABLED_YAML);
                RawIrcClient op = register(server, "op", "message-tags", "away-notify");
                RawIrcClient member = register(server, "member", "message-tags");
                RawIrcClient third = register(server, "third")) {
            channelPair(op, member);
            join(third, "#t");
            drain(op);
            drain(member);
            setMode(op, member, "+c");

            member.send("@+example=" + BOLD + "x TAGMSG #t");
            assertThat(op.readUntil("TAGMSG", TIMEOUT)).contains("+example=" + BOLD + "x");
            member.send("PRIVMSG op :" + reason);
            assertThat(text(op, "PRIVMSG op :")).isEqualTo(reason);
            member.send("AWAY :" + reason);
            assertThat(text(op, " AWAY :")).isEqualTo(reason);
            op.send("TOPIC #t :" + reason);
            assertThat(text(member, "TOPIC #t :")).isEqualTo(reason);
            member.send("PART #t :" + reason);
            assertThat(text(op, "PART #t :")).isEqualTo(reason);
            op.send("KICK #t third :" + reason);
            assertThat(text(third, "KICK #t third :")).isEqualTo(reason);
            join(member, "#t");
            drain(op);
            member.send("QUIT :" + reason);
            assertThat(op.readUntil("QUIT", TIMEOUT)).endsWith(reason);
        }
    }
}
