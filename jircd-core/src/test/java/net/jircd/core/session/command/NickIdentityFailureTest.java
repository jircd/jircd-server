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
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import net.jircd.core.extension.ExtensionRegistry;
import net.jircd.core.extension.HostnameDisplayExtension;
import net.jircd.core.extension.ServerContext;
import net.jircd.core.extension.ServerExtension;
import net.jircd.core.session.ClientSession;
import net.jircd.core.session.NicknameRegistry;
import net.jircd.core.session.RateLimitBucket;
import net.jircd.core.session.UserStatistics;
import net.jircd.protocol.MalformedMessageException;
import net.jircd.protocol.MessageParser;
import org.junit.jupiter.api.Test;

/**
 * A hostname-display {@code Error} during a NICK change must not move the nickname claim; a lesser
 * failure lets the change go through under the placeholder.
 */
class NickIdentityFailureTest {

    @Test
    void anErrorFromTheIdentitySampleClaimsNothingAndKeepsTheOldNickname()
            throws MalformedMessageException {
        NicknameRegistry nicknames = new NicknameRegistry();
        ExtensionRegistry extensions = new ExtensionRegistry();
        extensions.register(new FailingHostname(true));
        extensions.enable("failing-hostname");
        NickCommandHandler handler =
                new NickCommandHandler(
                        nicknames,
                        () -> "server",
                        () -> 30,
                        new RegistrationCompletion(
                                () -> "server",
                                "test",
                                java.time.Instant.now(),
                                extensions,
                                new UserStatistics()),
                        extensions);
        ClientSession session = session("c1");
        nicknames.claim("old", session);
        session.setNickname("old");
        session.setIdent("user");
        session.lifecycle().completeRegistration();

        var nick = MessageParser.parse("NICK wanted");
        assertThatThrownBy(() -> handler.handle(session, nick)).isInstanceOf(AssertionError.class);

        assertThat(session.nickname()).isEqualTo("old");
        assertThat(nicknames.lookup("old")).containsSame(session);
        assertThat(nicknames.claim("wanted", session("c2"))).isTrue();
    }

    @Test
    void aFailedIdentitySampleStillChangesTheNickname() throws MalformedMessageException {
        NicknameRegistry nicknames = new NicknameRegistry();
        ExtensionRegistry extensions = new ExtensionRegistry();
        extensions.register(new FailingHostname(false));
        extensions.enable("failing-hostname");
        NickCommandHandler handler =
                new NickCommandHandler(
                        nicknames,
                        () -> "server",
                        () -> 30,
                        new RegistrationCompletion(
                                () -> "server",
                                "test",
                                java.time.Instant.now(),
                                extensions,
                                new UserStatistics()),
                        extensions);
        ClientSession session = session("c1");
        nicknames.claim("old", session);
        session.setNickname("old");
        session.setIdent("user");
        session.lifecycle().completeRegistration();

        handler.handle(session, MessageParser.parse("NICK wanted"));

        assertThat(session.nickname()).isEqualTo("wanted");
        assertThat(nicknames.lookup("wanted")).containsSame(session);
        assertThat(nicknames.lookup("old")).isEmpty();
    }

    private static ClientSession session(String id) {
        return new ClientSession(id, "host.example", RateLimitBucket.withDefaults());
    }

    private static final class FailingHostname
            implements ServerExtension, HostnameDisplayExtension {
        private final boolean error;

        FailingHostname(boolean error) {
            this.error = error;
        }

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
            if (error) {
                throw new AssertionError("display failed");
            }
            throw new IllegalStateException("display failed");
        }
    }
}
