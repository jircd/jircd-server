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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.List;
import java.util.Optional;
import java.util.function.IntSupplier;
import java.util.function.LongSupplier;

/**
 * A bounded, server-scoped, global deque of {@link WhowasEntry} values (002-extended-irc-commands
 * data-model.md "WhowasHistory", research.md "WHOWAS bounded history store") — not one bucket per
 * nickname. The server bounds it by capacity (applied on add) and monotonic age (applied on add,
 * lookup, and cleanup), using live settings. Thread-safe via one intrinsic lock; write volume is
 * inherently low (at most one entry per disconnection), so a whole-structure lock has no measurable
 * contention risk.
 */
public final class WhowasHistory {

    private record Retained(WhowasEntry entry, long addedAtNanos) {}

    private final Deque<Retained> entries = new ArrayDeque<>();
    private final IntSupplier capacity;
    private final LongSupplier maxAgeNanos;
    private final LongSupplier nanoTime;

    /** For callers that do not impose an age limit; the server uses the age-aware constructor. */
    public WhowasHistory(IntSupplier capacity) {
        this.capacity = capacity;
        this.maxAgeNanos = () -> Long.MAX_VALUE;
        this.nanoTime = System::nanoTime;
    }

    /**
     * Creates history using live capacity and age suppliers, read on each operation. The age is in
     * seconds and must be positive (the server configuration checks this); {@code nanoTime} must
     * return monotonic nanoseconds.
     */
    public WhowasHistory(IntSupplier capacity, LongSupplier maxAgeSeconds, LongSupplier nanoTime) {
        this.capacity = capacity;
        this.maxAgeNanos = () -> secondsToNanos(maxAgeSeconds.getAsLong());
        this.nanoTime = nanoTime;
    }

    public synchronized void add(WhowasEntry entry) {
        long now = nanoTime.getAsLong();
        purgeExpired(now, maxAgeNanos.getAsLong());
        int max = capacity.getAsInt();
        while (entries.size() >= max) {
            entries.removeFirst();
        }
        entries.addLast(new Retained(entry, now));
    }

    /** The most recent entry for {@code nickname} (rfc1459-casemapped), if any. */
    public synchronized Optional<WhowasEntry> mostRecentFor(String nickname) {
        return mostRecentNFor(nickname, 1).stream().findFirst();
    }

    /**
     * Up to {@code count} of the most recently retained entries for {@code nickname}
     * (rfc1459-casemapped), most recent first (006-complete-core-protocol FR-014/FR-015). A
     * non-positive {@code count} returns every retained match instead — RFC1459 §4.5.3/RFC2812
     * §3.6.3's own "if a non-positive number is passed... a full search is done" rule.
     */
    public synchronized List<WhowasEntry> mostRecentNFor(String nickname, int count) {
        purgeExpired(nanoTime.getAsLong(), maxAgeNanos.getAsLong());
        String folded = CaseMapping.fold(nickname);
        List<WhowasEntry> matches = new ArrayList<>();
        for (Retained retained : entries) {
            WhowasEntry candidate = retained.entry();
            if (CaseMapping.fold(candidate.nickname()).equals(folded)) {
                matches.add(candidate);
            }
        }
        matches.sort(Comparator.comparing(WhowasEntry::disconnectedAt).reversed());
        if (count > 0 && matches.size() > count) {
            return matches.subList(0, count);
        }
        return matches;
    }

    /** Removes every record at or beyond the current age limit. */
    public synchronized int cleanupExpired() {
        return purgeExpired(nanoTime.getAsLong(), maxAgeNanos.getAsLong());
    }

    synchronized int retainedCount() {
        return entries.size();
    }

    private int purgeExpired(long now, long maxAge) {
        if (maxAge == Long.MAX_VALUE) return 0;
        int removed = 0;
        while (!entries.isEmpty() && now - entries.peekFirst().addedAtNanos() >= maxAge) {
            entries.removeFirst();
            removed++;
        }
        return removed;
    }

    private static long secondsToNanos(long seconds) {
        return seconds >= Long.MAX_VALUE / 1_000_000_000L
                ? Long.MAX_VALUE
                : seconds * 1_000_000_000L;
    }
}
