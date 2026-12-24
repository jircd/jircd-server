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

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;
import net.jircd.core.config.ServerConfiguration;
import net.jircd.core.extension.ExtensionRegistry;
import net.jircd.protocol.Command;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Whatever ends a connection's threads, the disconnect cleanup runs exactly once and the socket
 * closes (#209).
 */
// The fake sockets and streams hold nothing to release, and their closed flag is what is asserted.
@SuppressWarnings("PMD.CloseResource")
final class ConnectionFailureCleanupTest {

    /** One entry per session whose cleanup ran. */
    private final List<String> cleanups = new CopyOnWriteArrayList<>();

    /** The connection threads started, so a test can wait for one without closing its socket. */
    private final List<Thread> threads = new CopyOnWriteArrayList<>();

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failureWhileReadingRunsCleanup(boolean error) throws InterruptedException {
        InputStream failing =
                new InputStream() {
                    @Override
                    public int read() {
                        fail(error);
                        return -1;
                    }
                };

        FakeSocket socket = serve(handler(() -> 60, cleanup(() -> {})), failing);

        assertThat(cleanups).hasSize(1);
        assertThat(socket.isClosed()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void failureBeforeTheReadLoopRunsCleanup(boolean error) throws InterruptedException {
        Supplier<Integer> keepAlive =
                () -> {
                    fail(error);
                    return 60;
                };

        FakeSocket socket =
                serve(handler(keepAlive, cleanup(() -> {})), InputStream.nullInputStream());

        assertThat(cleanups).hasSize(1);
        assertThat(socket.isClosed()).isTrue();
    }

    @Test
    void errorAfterAnotherDisconnectClaimedTheSessionDoesNotCleanUpAgain()
            throws InterruptedException {
        DisconnectCleanup cleanup = cleanup(() -> {});
        ConnectionHandler handler = handler(() -> 60, cleanup);
        handler.registerHandler(
                Command.PING,
                (session, message) -> {
                    cleanup.cleanup(session, "Killed first");
                    throw new AssertionError("after the claim");
                });

        serve(handler, line("PING x"));

        assertThat(cleanups).hasSize(1);
    }

    @Test
    void cleanupThatFailsStillClosesTheSocket() throws InterruptedException {
        DisconnectCleanup cleanup =
                cleanup(() -> {
                    throw new AssertionError("cleanup failed");
                });
        ConnectionHandler handler = handler(() -> 60, cleanup);
        handler.registerHandler(
                Command.PING,
                (session, message) -> {
                    throw new AssertionError("handler failed");
                });

        FakeSocket socket = serve(handler, line("PING x"));

        assertThat(cleanups).hasSize(1);
        assertThat(socket.isClosed()).isTrue();
    }

    @Test
    void failureInTheLivenessLoopRunsCleanupAndClosesTheSocket() {
        ClientSession session =
                new ClientSession(
                        "c1",
                        "127.0.0.1",
                        new RateLimitBucket(10, 10, Clock.systemUTC()),
                        false,
                        null);
        LivenessMonitor monitor =
                new LivenessMonitor(
                        session,
                        cleanup(() -> {}),
                        Duration.ofSeconds(60),
                        Duration.ofSeconds(10),
                        null,
                        Instant.now(),
                        new FailingClock());
        FakeSocket socket = new FakeSocket(InputStream.nullInputStream());

        assertThatThrownBy(() -> ConnectionHandler.runLivenessLoop(session, monitor, socket))
                .isInstanceOf(AssertionError.class);

        assertThat(cleanups).hasSize(1);
        assertThat(socket.isClosed()).isTrue();
    }

    @Test
    void cleanupFailureInTheLivenessLoopIsSuppressedOnTheLoopFailure() {
        ClientSession session =
                new ClientSession(
                        "c1",
                        "127.0.0.1",
                        new RateLimitBucket(10, 10, Clock.systemUTC()),
                        false,
                        null);
        LivenessMonitor monitor =
                new LivenessMonitor(
                        session,
                        cleanup(() -> {
                            throw new IllegalStateException("cleanup failed");
                        }),
                        Duration.ofSeconds(60),
                        Duration.ofSeconds(10),
                        null,
                        Instant.now(),
                        new FailingClock());
        FakeSocket socket = new FakeSocket(InputStream.nullInputStream());

        assertThatThrownBy(() -> ConnectionHandler.runLivenessLoop(session, monitor, socket))
                .hasMessage("clock failed")
                .satisfies(failure ->
                        assertThat(failure.getSuppressed())
                                .extracting(Throwable::getMessage)
                                .containsExactly("cleanup failed"));
        assertThat(socket.isClosed()).isTrue();
    }

    private static void fail(boolean error) {
        if (error) {
            throw new AssertionError("failed");
        }
        throw new IllegalStateException("failed");
    }

    private static InputStream line(String text) {
        return new ByteArrayInputStream((text + "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    private DisconnectCleanup cleanup(Runnable afterCounting) {
        return new DisconnectCleanup(
                new NicknameRegistry(),
                new ChannelRegistry(),
                new WhowasHistory(() -> 100),
                new ExtensionRegistry(),
                () -> {
                    cleanups.add("cleanup");
                    afterCounting.run();
                });
    }

    private ConnectionHandler handler(Supplier<Integer> keepAlive, DisconnectCleanup cleanup) {
        return new ConnectionHandler(
                new ExtensionRegistry(),
                cleanup,
                () -> "test.local",
                new ConnectionHandler.Settings(
                        () -> new ServerConfiguration.RateLimit(100, 100),
                        keepAlive,
                        () -> 524288,
                        () -> new ServerConfiguration.ConnectionLimits(10, 10)),
                socket -> {},
                task -> {
                    Thread thread = Thread.ofVirtual().unstarted(task);
                    threads.add(thread);
                    return thread;
                });
    }

    private FakeSocket serve(ConnectionHandler handler, InputStream input)
            throws InterruptedException {
        FakeSocket socket = new FakeSocket(input);
        handler.accept(socket);
        assertThat(threads.getFirst().join(Duration.ofSeconds(5))).isTrue();
        assertThat(handler.unregisteredConnectionCount()).isZero();
        return socket;
    }

    /** Fails every time it is asked, after the monitor has been built. */
    private static final class FailingClock extends Clock {
        @Override
        public Instant instant() {
            throw new AssertionError("clock failed");
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    private static final class FakeSocket extends Socket {
        private final InputStream input;
        private volatile boolean closed;

        FakeSocket(InputStream input) {
            this.input = input;
        }

        @Override
        public InetAddress getInetAddress() {
            return InetAddress.ofLiteral("127.0.0.1");
        }

        @Override
        public OutputStream getOutputStream() {
            return new ByteArrayOutputStream();
        }

        @Override
        public InputStream getInputStream() {
            return input;
        }

        @Override
        public void close() {
            closed = true;
        }

        @Override
        public boolean isClosed() {
            return closed;
        }
    }
}
