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
package net.jircd.server;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.LockSupport;
import java.util.concurrent.locks.ReentrantLock;
import net.jircd.core.testing.LogCapture;
import net.jircd.core.testing.LogCapture.CapturedEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The shutdown budget (spec 016 FR-009) against a lifecycle that is busy. */
class JircdServerApplicationShutdownTest {

    @TempDir Path dir;

    @Test
    void whowasCleanupThreadStartsAndStopsWithTheServer() throws Exception {
        JircdServerApplication application = application();
        try {
            application.start();
            assertThat(awaitCleanupThread(true, Duration.ofSeconds(2))).isTrue();
            application.stop();
            assertThat(awaitCleanupThread(false, Duration.ofSeconds(2))).isTrue();
            application.start();
            assertThat(awaitCleanupThread(true, Duration.ofSeconds(2))).isTrue();
        } finally {
            application.stop();
        }
        assertThat(awaitCleanupThread(false, Duration.ofSeconds(2))).isTrue();
    }

    @Test
    void failedStartDoesNotLeaveAWhowasCleanupThread() throws Exception {
        try (ServerSocket occupied = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            Path config =
                    Files.writeString(
                            dir.resolve("occupied.yaml"),
                            "serverName: test.jircd.local\nlisteners:\n  - port: "
                                    + occupied.getLocalPort()
                                    + "\n    bindAddress: 127.0.0.1\n    tls: false\n");
            AtomicInteger factoryCalls = new AtomicInteger();
            ThreadFactory threadFactory =
                    task -> {
                        factoryCalls.incrementAndGet();
                        Thread thread = new Thread(task, "jircd-whowas-cleanup");
                        thread.setDaemon(true);
                        return thread;
                    };
            JircdServerApplication application =
                    new JircdServerApplication(config, System::nanoTime, threadFactory);
            try {
                assertThatThrownBy(application::start).isInstanceOf(IOException.class);
                assertThat(factoryCalls).hasValue(1);
                assertThat(awaitCleanupThread(false, Duration.ofMillis(100))).isTrue();
            } finally {
                application.stop();
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void cleanupStartFailureLeavesNoListenerAndCanBeRetried(boolean error) throws Exception {
        Path config =
                Files.writeString(
                        dir.resolve("retry.yaml"),
                        "serverName: test.jircd.local\nlisteners:\n  - port: 0\n    bindAddress: 127.0.0.1\n    tls: false\n");
        AtomicInteger factoryCalls = new AtomicInteger();
        ThreadFactory threadFactory =
                task -> {
                    if (factoryCalls.getAndIncrement() == 0) {
                        if (error) throw new AssertionError("factory failure");
                        throw new IllegalStateException("factory failure");
                    }
                    Thread thread = new Thread(task, "jircd-whowas-cleanup");
                    thread.setDaemon(true);
                    return thread;
                };
        JircdServerApplication application =
                new JircdServerApplication(config, System::nanoTime, threadFactory);
        try {
            assertThatThrownBy(application::start)
                    .isInstanceOf(error ? AssertionError.class : IllegalStateException.class);
            assertThat(application.ownedListenerCountForTesting()).isZero();
            assertThat(awaitCleanupThread(false, Duration.ofMillis(100))).isTrue();
            application.start();
            assertThat(application.ownedListenerCountForTesting()).isEqualTo(1);
            assertThat(awaitCleanupThread(true, Duration.ofSeconds(2))).isTrue();
        } finally {
            application.stop();
        }
        assertThat(awaitCleanupThread(false, Duration.ofSeconds(2))).isTrue();
    }

    @Test
    void failingSecondStartKeepsExistingWhowasCleanup() throws Exception {
        int port;
        try (ServerSocket available = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            port = available.getLocalPort();
        }
        Path config =
                Files.writeString(
                        dir.resolve("second-start.yaml"),
                        "serverName: test.jircd.local\nlisteners:\n  - port: "
                                + port
                                + "\n    bindAddress: 127.0.0.1\n    tls: false\n");
        JircdServerApplication application = new JircdServerApplication(config);
        try {
            application.start();
            assertThatThrownBy(application::start).isInstanceOf(IOException.class);
            assertThat(awaitCleanupThread(true, Duration.ofSeconds(2))).isTrue();
        } finally {
            application.stop();
        }
        assertThat(awaitCleanupThread(false, Duration.ofSeconds(2))).isTrue();
    }

    @Test
    void shutdownStopsTheWhowasCleanupThread() throws Exception {
        JircdServerApplication application = application();
        try {
            application.start();
            assertThat(awaitCleanupThread(true, Duration.ofSeconds(2))).isTrue();
            application.shutdown("test shutdown", Duration.ofSeconds(2));
            assertThat(awaitCleanupThread(false, Duration.ofSeconds(2))).isTrue();
        } finally {
            application.stop();
        }
    }

    @Test
    void aSlowStartDoesNotPushShutdownPastItsBudget() throws Exception {
        Path config =
                Files.writeString(
                        dir.resolve("jircd.yaml"),
                        """
                        serverName: test.jircd.local
                        listeners:
                          - port: 0
                            bindAddress: 127.0.0.1
                            tls: false
                        """);
        JircdServerApplication application = new JircdServerApplication(config);
        ReentrantLock lifecycle = application.lifecycleLockForTesting();
        CountDownLatch held = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        // Stands in for a start() that is still bringing listeners up.
        Thread slowStart =
                Thread.ofPlatform()
                        .start(() -> {
                            lifecycle.lock();
                            try {
                                held.countDown();
                                release.await();
                            } catch (InterruptedException _) {
                                Thread.currentThread().interrupt();
                            } finally {
                                lifecycle.unlock();
                            }
                        });
        try {
            assertThat(held.await(10, TimeUnit.SECONDS)).isTrue();
            Duration budget = Duration.ofMillis(800);
            long begun = System.nanoTime();

            CompletableFuture<Integer> shutdown =
                    CompletableFuture.supplyAsync(() -> application.shutdown("bye", budget));

            // It must finish on its own while start() still holds the lifecycle.
            assertThat(shutdown.get(5, TimeUnit.SECONDS)).isZero();
            assertThat(Duration.ofNanos(System.nanoTime() - begun))
                    .isLessThan(budget.plus(Duration.ofSeconds(2)));
        } finally {
            release.countDown();
            slowStart.join();
        }
    }

    private JircdServerApplication application() throws Exception {
        Path config =
                Files.writeString(
                        dir.resolve("jircd.yaml"),
                        """
                        serverName: test.jircd.local
                        listeners:
                          - port: 0
                            bindAddress: 127.0.0.1
                            tls: false
                        """);
        return new JircdServerApplication(config);
    }

    private static boolean awaitCleanupThread(boolean expected, Duration timeout)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (hasCleanupThread() != expected && deadline - System.nanoTime() > 0) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
            if (Thread.interrupted()) throw new InterruptedException();
        }
        return hasCleanupThread() == expected;
    }

    private static boolean hasCleanupThread() {
        return Thread.getAllStackTraces().keySet().stream()
                .anyMatch(thread ->
                        thread.isAlive() && thread.getName().equals("jircd-whowas-cleanup"));
    }

    /**
     * Runs start() until it reaches {@code pauseAt}, lets a shutdown with a short budget finish
     * meanwhile, then lets start() go on. Returns the application once start() has returned.
     */
    private JircdServerApplication startPausedAcrossAShutdown(
            JircdServerApplication.StartPhase pauseAt) throws Exception {
        JircdServerApplication application = application();
        CountDownLatch paused = new CountDownLatch(1);
        CountDownLatch resume = new CountDownLatch(1);
        application.onStartPhaseForTesting(phase -> {
            if (phase != pauseAt) return;
            paused.countDown();
            try {
                resume.await();
            } catch (InterruptedException _) {
                Thread.currentThread().interrupt();
            }
        });
        CompletableFuture<Void> start =
                CompletableFuture.runAsync(() -> {
                    try {
                        application.start();
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                });
        try {
            assertThat(paused.await(10, TimeUnit.SECONDS)).isTrue();
            // start() holds the lifecycle, so this shutdown drains, gives up waiting for the
            // lifecycle when its budget runs out, and returns before start() goes on.
            assertThat(application.shutdown("bye", Duration.ofMillis(300))).isZero();
        } finally {
            resume.countDown();
        }
        start.get(10, TimeUnit.SECONDS);
        return application;
    }

    @Test
    void aStartPausedAfterItsShutdownCheckCannotReopenAdmission() throws Exception {
        JircdServerApplication application =
                startPausedAcrossAShutdown(JircdServerApplication.StartPhase.CHECKED_FOR_SHUTDOWN);

        assertThat(application.connectionHandlerForTesting().isAccepting()).isFalse();
        assertThat(application.ownedListenerCountForTesting()).isZero();
    }

    @Test
    void aStartPausedBeforeOpeningListenersClosesThemOnceShutdownHasBegun() throws Exception {
        JircdServerApplication application =
                startPausedAcrossAShutdown(JircdServerApplication.StartPhase.ACCEPTING);
        try {
            assertThat(application.connectionHandlerForTesting().isAccepting()).isFalse();
            assertThat(application.ownedListenerCountForTesting()).isZero();
            assertThat(awaitCleanupThread(false, Duration.ofMillis(100))).isTrue();
        } finally {
            application.stop();
        }
    }

    @Test
    void aListenerThatFailsToCloseIsReportedAsIncompleteNotAsStopped() throws Exception {
        Path config =
                Files.writeString(
                        dir.resolve("jircd.yaml"),
                        """
                        serverName: test.jircd.local
                        listeners:
                          - port: 0
                            bindAddress: 127.0.0.1
                            tls: false
                        """);
        JircdServerApplication application = new JircdServerApplication(config);
        int[] attempts = new int[1];
        application
                .ownedListenersForTesting()
                .add(() -> {
                    if (attempts[0]++ == 0) throw new IOException("port stuck");
                });
        try (LogCapture logs = new LogCapture(JircdServerApplication.class)) {
            application.shutdown("bye", Duration.ofSeconds(2));

            assertThat(logs.events())
                    .extracting(CapturedEvent::message)
                    .noneMatch(message -> message.equals("jircd stopped"))
                    .anyMatch(message -> message.contains("listener cleanup was incomplete"));
            // The documented retry path: an explicit stop() closes what shutdown left open.
            application.stop();
            assertThat(attempts[0]).isEqualTo(2);
        }
    }

    @Test
    void aStopAfterAFinishedShutdownPastItsDeadlineDoesNotWarnAboutADrainThatEnded()
            throws Exception {
        JircdServerApplication application = application();
        int[] attempts = new int[1];
        application
                .ownedListenersForTesting()
                .add(() -> {
                    if (attempts[0]++ == 0) throw new IOException("port stuck");
                });
        try (LogCapture logs = new LogCapture(JircdServerApplication.class)) {
            // A budget of 1 ns: its deadline has passed by the time shutdown() returns, and an
            // idle server's drain still finishes.
            application.shutdown("bye", Duration.ofNanos(1));
            assertThat(application.shutdownDeadlinePassedForTesting())
                    .as("precondition: stop() below reaches the past-deadline branch")
                    .isTrue();

            application.stop();

            assertThat(attempts[0]).as("stop() retried the listener that stayed open").isEqualTo(2);
            assertThat(logs.events())
                    .extracting(CapturedEvent::message)
                    .noneMatch(message -> message.contains("graceful shutdown was still draining"));
        }
    }
}
