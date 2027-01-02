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

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import net.jircd.core.session.ClientSession;
import net.jircd.core.session.RateLimitBucket;
import net.jircd.core.session.SessionWriter;
import net.jircd.core.session.TagRenderer;
import net.jircd.core.session.WhowasEntry;
import net.jircd.core.session.WhowasHistory;
import net.jircd.protocol.MessageParser;
import org.junit.jupiter.api.Test;

class WhowasCommandHandlerAddressPairTest {

    @Test
    void expiredRecordUsesUnknownNicknameReply() throws Exception {
        AtomicLong now = new AtomicLong(0);
        WhowasHistory history = new WhowasHistory(() -> 10, () -> 60, now::get);
        history.add(new WhowasEntry("carol", "carol", "host", "host", "Carol", Instant.EPOCH));
        now.set(60_000_000_000L);
        ClientSession requester =
                new ClientSession("requester", "127.0.0.1", RateLimitBucket.withDefaults());
        requester.setNickname("requester");
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        requester.attachWriter(new SessionWriter(requester, output, TagRenderer.NONE));

        new WhowasCommandHandler(history, () -> "irc.example")
                .handle(requester, MessageParser.parse("WHOWAS carol"));
        requester.writer().close();

        assertThat(output.toString(StandardCharsets.UTF_8).lines())
                .containsExactly(
                        ":irc.example 406 requester carol :There was no such nickname",
                        ":irc.example 369 requester carol :End of WHOWAS");
    }

    @Test
    void each314IsImmediatelyFollowedByTheMatchingRealAddress378() throws Exception {
        WhowasHistory history = new WhowasHistory(() -> 10);
        history.add(
                new WhowasEntry(
                        "carol",
                        "carol0",
                        "192.0.2.10",
                        "cloak-old",
                        "Older record",
                        Instant.parse("2026-11-01T10:00:00Z")));
        history.add(
                new WhowasEntry(
                        "carol",
                        "carol1",
                        "198.51.100.20",
                        "cloak-new",
                        "Newer record",
                        Instant.parse("2026-11-01T10:01:00Z")));

        ClientSession requester =
                new ClientSession("requester", "127.0.0.1", RateLimitBucket.withDefaults());
        requester.setNickname("requester");
        requester.grantAdministratorPrivilege();
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        requester.attachWriter(new SessionWriter(requester, output, TagRenderer.NONE));

        new WhowasCommandHandler(history, () -> "irc.example")
                .handle(requester, MessageParser.parse("WHOWAS carol"));
        requester.writer().close();

        var lookupLines =
                output.toString(StandardCharsets.UTF_8)
                        .lines()
                        .filter(line -> line.contains(" 314 ") || line.contains(" 378 "))
                        .toList();
        assertThat(lookupLines)
                .containsExactly(
                        ":irc.example 314 requester carol carol1 cloak-new * :Newer record",
                        ":irc.example 378 requester carol :was connecting from 198.51.100.20",
                        ":irc.example 314 requester carol carol0 cloak-old * :Older record",
                        ":irc.example 378 requester carol :was connecting from 192.0.2.10");
    }
}
