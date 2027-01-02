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

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import java.util.function.LongSupplier;
import net.jircd.core.testing.LogCapture;
import org.junit.jupiter.api.Test;

class WhowasCleanupTest {

    @Test
    void periodicallyRemovesExpiredRecordsWithoutLookupAndDoubleStartKeepsOneThread()
            throws Exception {
        AtomicLong now = new AtomicLong();
        WhowasHistory history = new WhowasHistory(() -> 10, () -> 1, now::get);
        history.add(entry("erin"));
        now.set(TimeUnit.SECONDS.toNanos(1));

        try (WhowasCleanup cleanup = new WhowasCleanup(history, Duration.ofMillis(10))) {
            cleanup.start();
            cleanup.start();
            assertThat(awaitCleanupThreadCount(1, Duration.ofSeconds(2))).isTrue();
            assertThat(awaitRetainedCount(history, 0, Duration.ofSeconds(2))).isTrue();
            cleanup.close();
            cleanup.close();
            assertThat(awaitCleanupThreadCount(0, Duration.ofSeconds(2))).isTrue();
        }
    }

    @Test
    void aFailingRunIsRetriedAndLogsOnlyTheExceptionClass() throws Exception {
        AtomicLong now = new AtomicLong();
        AtomicInteger readings = new AtomicInteger();
        LongSupplier clock =
                () -> {
                    if (readings.incrementAndGet() == 2) {
                        throw new IllegalStateException("sensitive address 203.0.113.42");
                    }
                    return now.get();
                };
        WhowasHistory history = new WhowasHistory(() -> 10, () -> 1, clock);
        history.add(entry("erin"));
        now.set(TimeUnit.SECONDS.toNanos(1));

        try (LogCapture logs = new LogCapture(WhowasCleanup.class);
                WhowasCleanup cleanup = new WhowasCleanup(history, Duration.ofMillis(10))) {
            cleanup.start();
            assertThat(awaitRetainedCount(history, 0, Duration.ofSeconds(2))).isTrue();
            assertThat(readings.get()).isGreaterThanOrEqualTo(3);
            String message =
                    logs.awaitMessage(
                            value -> value.contains("IllegalStateException"),
                            Duration.ofSeconds(2));
            assertThat(message)
                    .isEqualTo("WHOWAS cleanup failed with java.lang.IllegalStateException");
            assertThat(logs.events())
                    .singleElement()
                    .satisfies(event -> assertThat(event.throwableMessage()).isNull());
            assertThat(logs.messages())
                    .hasSize(1)
                    .noneMatch(value -> value.contains("203.0.113.42"));
        }
    }

    @Test
    void anErrorIsLoggedAndDoesNotCancelLaterRuns() throws Exception {
        AtomicLong now = new AtomicLong();
        AtomicInteger readings = new AtomicInteger();
        LongSupplier clock =
                () -> {
                    if (readings.incrementAndGet() == 2) {
                        throw new AssertionError("sensitive address 203.0.113.42");
                    }
                    return now.get();
                };
        WhowasHistory history = new WhowasHistory(() -> 10, () -> 1, clock);
        history.add(entry("erin"));
        now.set(TimeUnit.SECONDS.toNanos(1));

        try (LogCapture logs = new LogCapture(WhowasCleanup.class);
                WhowasCleanup cleanup = new WhowasCleanup(history, Duration.ofMillis(10))) {
            cleanup.start();
            assertThat(awaitRetainedCount(history, 0, Duration.ofSeconds(2))).isTrue();
            assertThat(readings.get()).isGreaterThanOrEqualTo(3);
            assertThat(logs.messages()).containsExactly("WHOWAS cleanup did not complete");
            assertThat(logs.events())
                    .singleElement()
                    .satisfies(event -> assertThat(event.throwableMessage()).isNull());
        }
    }

    @Test
    void closeDuringARunDoesNotRescheduleOrLogAFailure() throws Exception {
        AtomicLong now = new AtomicLong();
        AtomicInteger readings = new AtomicInteger();
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        LongSupplier clock =
                () -> {
                    if (readings.incrementAndGet() == 2) {
                        entered.countDown();
                        while (release.getCount() != 0) {
                            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(1));
                            Thread.interrupted();
                        }
                    }
                    return now.get();
                };
        WhowasHistory history = new WhowasHistory(() -> 10, () -> 1, clock);
        history.add(entry("erin"));
        now.set(TimeUnit.SECONDS.toNanos(1));

        try (LogCapture logs = new LogCapture(WhowasCleanup.class);
                WhowasCleanup cleanup = new WhowasCleanup(history, Duration.ofMillis(10))) {
            cleanup.start();
            try {
                assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
                cleanup.close();
            } finally {
                release.countDown();
            }
            assertThat(awaitCleanupThreadCount(0, Duration.ofSeconds(2))).isTrue();
            assertThat(logs.messages()).isEmpty();
        }
    }

    @Test
    void productionIntervalIsThirtySeconds() {
        WhowasHistory history = new WhowasHistory(() -> 10);
        try (WhowasCleanup cleanup = new WhowasCleanup(history)) {
            assertThat(cleanup.interval()).isEqualTo(Duration.ofSeconds(30));
        }
    }

    private static boolean awaitRetainedCount(WhowasHistory history, int expected, Duration timeout)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (history.retainedCount() != expected && deadline - System.nanoTime() > 0) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
            if (Thread.interrupted()) throw new InterruptedException();
        }
        return history.retainedCount() == expected;
    }

    private static boolean awaitCleanupThreadCount(int expected, Duration timeout)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (cleanupThreadCount() != expected && deadline - System.nanoTime() > 0) {
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(5));
            if (Thread.interrupted()) throw new InterruptedException();
        }
        return cleanupThreadCount() == expected;
    }

    private static int cleanupThreadCount() {
        return Math.toIntExact(
                Thread.getAllStackTraces().keySet().stream()
                        .filter(thread ->
                                thread.isAlive() && thread.getName().equals("jircd-whowas-cleanup"))
                        .count());
    }

    private static WhowasEntry entry(String nickname) {
        return new WhowasEntry(nickname, "ident", "host", "host", "Real Name", Instant.EPOCH);
    }
}
