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
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import net.jircd.core.extension.ExtensionRegistry;
import net.jircd.core.extension.HostnameDisplayExtension;
import net.jircd.core.extension.ServerContext;
import net.jircd.core.extension.ServerExtension;
import net.jircd.core.session.ClientSession;
import net.jircd.core.session.NicknameRegistry;
import net.jircd.core.session.RateLimitBucket;
import net.jircd.core.session.SessionWriter;
import net.jircd.core.session.TagRenderer;
import net.jircd.protocol.MessageParser;
import org.junit.jupiter.api.Test;

class WhoisTargetNicknameSnapshotTest {

    @Test
    void allReplyLinesKeepTheResolvedNicknameAcrossConcurrentRenames() throws Exception {
        ExtensionRegistry extensions = new ExtensionRegistry();
        extensions.register(new FixedCloak());
        extensions.enable("fixed-cloak");

        ClientSession requester = session("requester", "127.0.0.2");
        requester.grantAdministratorPrivilege();
        ClientSession target = session("target", "192.0.2.10");
        NicknameRegistry nicknames = new NicknameRegistry();
        assertThat(nicknames.claim(target.nickname(), target)).isTrue();

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        requester.attachWriter(new SessionWriter(requester, output, TagRenderer.NONE));

        CountDownLatch firstServerNameRead = new CountDownLatch(1);
        CountDownLatch firstRenameDone = new CountDownLatch(1);
        CountDownLatch secondServerNameRead = new CountDownLatch(1);
        CountDownLatch secondRenameDone = new CountDownLatch(1);
        CountDownLatch handlerDone = new CountDownLatch(1);
        AtomicInteger serverNameReads = new AtomicInteger();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        var serverName =
                (java.util.function.Supplier<String>)
                        () -> {
                            int read = serverNameReads.incrementAndGet();
                            if (read == 1) {
                                firstServerNameRead.countDown();
                                await(firstRenameDone);
                            } else if (read == 2) {
                                secondServerNameRead.countDown();
                                await(secondRenameDone);
                            }
                            return "irc.example";
                        };

        Thread handlerThread =
                Thread.ofVirtual()
                        .start(() -> {
                            try {
                                new WhoisCommandHandler(nicknames, extensions, serverName)
                                        .handle(requester, MessageParser.parse("WHOIS target"));
                            } catch (Throwable thrown) {
                                failure.set(thrown);
                            } finally {
                                handlerDone.countDown();
                            }
                        });
        try {
            assertThat(firstServerNameRead.await(5, TimeUnit.SECONDS)).isTrue();
            target.setNickname("renamed-one");
            firstRenameDone.countDown();

            assertThat(secondServerNameRead.await(5, TimeUnit.SECONDS)).isTrue();
            target.setNickname("renamed-two");
            secondRenameDone.countDown();

            assertThat(handlerDone.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            firstRenameDone.countDown();
            secondRenameDone.countDown();
            requester.writer().close();
            handlerThread.join(Duration.ofSeconds(5));
        }

        assertThat(failure.get()).isNull();
        var lines = output.toString(StandardCharsets.UTF_8).lines().toList();
        String user =
                lines.stream().filter(line -> line.contains(" 311 ")).findFirst().orElseThrow();
        String host =
                lines.stream().filter(line -> line.contains(" 378 ")).findFirst().orElseThrow();
        String end =
                lines.stream().filter(line -> line.contains(" 318 ")).findFirst().orElseThrow();
        assertThat(user).contains(" 311 requester target ident cloaked.example ");
        assertThat(host).contains(" 378 requester target :is connecting from 192.0.2.10");
        assertThat(end).contains(" 318 requester target ");
        assertThat(lines)
                .noneMatch(line -> line.contains("renamed-one") || line.contains("renamed-two"));
    }

    private static ClientSession session(String nickname, String hostname) {
        ClientSession session =
                new ClientSession(nickname, hostname, RateLimitBucket.withDefaults());
        session.setNickname(nickname);
        session.setIdent("ident");
        session.setRealname("Real Name");
        return session;
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for the deterministic rename");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(
                    "Interrupted during the deterministic rename", interrupted);
        }
    }

    private static final class FixedCloak implements ServerExtension, HostnameDisplayExtension {
        @Override
        public String id() {
            return "fixed-cloak";
        }

        @Override
        public String extensionPoint() {
            return "hostname-display";
        }

        @Override
        public void start(ServerContext context) {
            // Stateless test extension.
        }

        @Override
        public void stop() {
            // Stateless test extension.
        }

        @Override
        public String display(String realHostname) {
            return "cloaked.example";
        }
    }
}
