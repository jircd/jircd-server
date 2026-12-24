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

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.io.IOException;
import java.net.SocketException;
import java.time.Duration;
import java.util.List;
import net.jircd.core.session.ConnectionHandler;
import net.jircd.protocol.Command;
import net.jircd.server.JircdServerTestAccess;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * A command handler that throws an {@code Error} ends its connection like any other disconnect: the
 * user's channels see a {@code QUIT}, and the nickname is free again (#209).
 */
final class HandlerErrorCleanupTest {

    private static final Duration WAIT = Duration.ofSeconds(5);

    @Test
    void errorEndsOnlyTheFailingConnectionAndCleansItUp() throws Exception {
        Logger logger = (Logger) LoggerFactory.getLogger(ConnectionHandler.class);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.list = new java.util.concurrent.CopyOnWriteArrayList<>();
        log.start();
        logger.addAppender(log);
        try (TestServer server = TestServer.start();
                RawIrcClient witness = connect(server);
                RawIrcClient ghost = connect(server)) {
            throwOn(server, Command.INFO);
            witness.registerAndAwaitWelcome("witness", "witness");
            ghost.registerAndAwaitWelcome("ghost", "ghost");
            witness.send("JOIN #a");
            witness.readUntil(" 366 ", WAIT);
            ghost.send("JOIN #a");
            witness.readUntil(" JOIN ", WAIT);

            ghost.send("INFO secret-text");

            assertThat(witness.readUntil(" QUIT ", WAIT)).endsWith("QUIT :Internal error");
            assertEnded(ghost);
            witness.send("NAMES #a");
            assertThat(witness.readUntil(" 353 ", WAIT)).doesNotContain("ghost");
            try (RawIrcClient successor = connect(server)) {
                successor.registerAndAwaitWelcome("ghost", "ghost");
            }
            assertThat(witness.readThroughPong(WAIT)).noneMatch(line -> line.contains(" QUIT "));
            assertThat(Polling.until(WAIT, () -> !failures(log).isEmpty())).isTrue();
            assertThat(failures(log))
                    .singleElement()
                    .satisfies(event ->
                            assertThat(event.getFormattedMessage())
                                    .contains("INFO")
                                    .contains("connection")
                                    .doesNotContain("secret-text"));
        } finally {
            logger.detachAppender(log);
        }
    }

    @Test
    void errorBeforeRegistrationReleasesTheNickname() throws Exception {
        try (TestServer server = TestServer.start();
                RawIrcClient early = connect(server);
                RawIrcClient successor = connect(server)) {
            throwOn(server, Command.PING);
            early.send("NICK early");
            early.send("PING now");
            assertEnded(early);

            successor.registerAndAwaitWelcome("early", "early");
        }
    }

    private static List<ILoggingEvent> failures(ListAppender<ILoggingEvent> log) {
        return log.list.stream().filter(event -> event.getLevel() == Level.ERROR).toList();
    }

    private static RawIrcClient connect(TestServer server) throws Exception {
        return RawIrcClient.connectPlaintext(server.plaintextPort());
    }

    private static void throwOn(TestServer server, Command command) {
        JircdServerTestAccess.connectionHandler(server.application)
                .registerHandler(
                        command,
                        (session, message) -> {
                            throw new AssertionError("handler failed");
                        });
    }

    /** The server closed the connection: end of stream, or a reset for unread input. */
    private static void assertEnded(RawIrcClient client) throws IOException {
        try {
            client.readUntil("never sent", WAIT);
        } catch (SocketException reset) {
            return;
        } catch (IOException end) {
            assertThat(end).hasMessageStartingWith("Connection closed");
        }
    }
}
