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

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Periodically removes expired records from the server's WHOWAS history. */
public final class WhowasCleanup implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(WhowasCleanup.class);
    private static final Duration DEFAULT_INTERVAL = Duration.ofSeconds(30);
    private static final String THREAD_NAME = "jircd-whowas-cleanup";

    private final WhowasHistory history;
    private final Duration interval;
    private ScheduledExecutorService executor;

    /** Creates cleanup with the production 30-second interval. */
    public WhowasCleanup(WhowasHistory history) {
        this(history, DEFAULT_INTERVAL);
    }

    WhowasCleanup(WhowasHistory history, Duration interval) {
        this.history = Objects.requireNonNull(history);
        this.interval = Objects.requireNonNull(interval);
        if (interval.isZero() || interval.isNegative()) {
            throw new IllegalArgumentException("interval must be positive");
        }
    }

    /** Starts the daemon cleanup task once; calling this more than once is harmless. */
    @SuppressWarnings("PMD.CloseResource")
    public synchronized void start() {
        if (executor != null) return;
        ScheduledExecutorService created =
                Executors.newSingleThreadScheduledExecutor(task -> {
                    Thread thread = new Thread(task, THREAD_NAME);
                    thread.setDaemon(true);
                    return thread;
                });
        executor = created;
        try {
            scheduleNext(created);
        } catch (RuntimeException failure) {
            executor = null;
            created.shutdownNow();
            throw failure;
        }
    }

    @Override
    @SuppressWarnings("PMD.CloseResource")
    public synchronized void close() {
        ScheduledExecutorService current = executor;
        executor = null;
        if (current != null) current.shutdownNow();
    }

    Duration interval() {
        return interval;
    }

    private void runCleanup(ScheduledExecutorService owner) {
        boolean completed = false;
        boolean runtimeFailureLogged = false;
        try {
            history.cleanupExpired();
            completed = true;
        } catch (RuntimeException failure) {
            runtimeFailureLogged = true;
            LOG.warn("WHOWAS cleanup failed with {}", failure.getClass().getName());
        } finally {
            try {
                if (!completed && !runtimeFailureLogged) {
                    LOG.error("WHOWAS cleanup did not complete");
                }
            } finally {
                scheduleNext(owner);
            }
        }
    }

    private synchronized void scheduleNext(ScheduledExecutorService owner) {
        if (executor != owner) return;
        owner.schedule(() -> runCleanup(owner), interval.toNanos(), TimeUnit.NANOSECONDS);
    }
}
