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

import java.time.Instant;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class WhowasHistoryTest {

    @Test
    void expiresAtAgeLimitAndCleanupRemovesStoredRecords() {
        AtomicLong now = new AtomicLong(100_000_000_000L);
        WhowasHistory history = new WhowasHistory(() -> 10, () -> 10, now::get);
        history.add(entry("erin", Instant.EPOCH));

        now.set(109_000_000_000L);
        assertThat(history.mostRecentFor("erin")).isPresent();
        now.set(110_000_000_000L);
        assertThat(history.cleanupExpired()).isEqualTo(1);
        assertThat(history.retainedCount()).isZero();
        assertThat(history.mostRecentFor("erin")).isEmpty();
    }

    @Test
    void expiresOldestRecordsAndAppliesChangedAgeLimitToRetainedRecords() {
        AtomicLong now = new AtomicLong(0);
        AtomicLong ageLimit = new AtomicLong(10);
        WhowasHistory history = new WhowasHistory(() -> 10, ageLimit::get, now::get);
        history.add(entry("old", Instant.MAX));
        now.set(5_000_000_000L);
        history.add(entry("young", Instant.MIN));
        now.set(10_000_000_000L);

        assertThat(history.mostRecentFor("old")).isEmpty();
        assertThat(history.mostRecentFor("young")).isPresent();
        ageLimit.set(5);
        assertThat(history.cleanupExpired()).isEqualTo(1);
        assertThat(history.retainedCount()).isZero();
        ageLimit.set(100);
        assertThat(history.mostRecentFor("old")).isEmpty();
        assertThat(history.mostRecentFor("young")).isEmpty();
    }

    @Test
    void appliesCapacityAndAgeLimitTogether() {
        AtomicLong now = new AtomicLong();
        WhowasHistory history = new WhowasHistory(() -> 2, () -> 10, now::get);
        history.add(entry("first", Instant.EPOCH));
        now.set(1_000_000_000L);
        history.add(entry("second", Instant.EPOCH));
        now.set(2_000_000_000L);
        history.add(entry("third", Instant.EPOCH));
        assertThat(history.retainedCount()).isEqualTo(2);
        assertThat(history.mostRecentFor("first")).isEmpty();
        now.set(11_000_000_000L);

        assertThat(history.mostRecentFor("second")).isEmpty();
        assertThat(history.mostRecentFor("third")).isPresent();
    }

    @Test
    void expiresCorrectlyWhenMonotonicClockWraps() {
        long start = Long.MAX_VALUE - 5_000_000_000L;
        AtomicLong now = new AtomicLong(start);
        WhowasHistory history = new WhowasHistory(() -> 10, () -> 10, now::get);
        history.add(entry("erin", Instant.EPOCH));

        now.set(Long.MIN_VALUE + 4_999_999_998L);
        assertThat(history.mostRecentFor("erin")).isPresent();
        now.incrementAndGet();
        assertThat(history.mostRecentFor("erin")).isEmpty();
    }

    @Test
    void doesNotUseWallClockDisconnectTimeForAge() {
        AtomicLong now = new AtomicLong();
        WhowasHistory history = new WhowasHistory(() -> 10, () -> 10, now::get);
        history.add(entry("past", Instant.MIN));
        history.add(entry("future", Instant.MAX));

        now.set(9_000_000_000L);
        assertThat(history.mostRecentFor("past")).isPresent();
        assertThat(history.mostRecentFor("future")).isPresent();
    }

    private static WhowasEntry entry(String nickname, Instant disconnectedAt) {
        return new WhowasEntry(
                nickname, "ident", "host.example", "host.example", "Real Name", disconnectedAt);
    }

    @Test
    void oldestEntryIsEvictedOnceCapacityIsReached() {
        WhowasHistory history = new WhowasHistory(() -> 2);
        Instant t0 = Instant.parse("2026-08-19T00:00:00Z");

        history.add(entry("alice", t0));
        history.add(entry("bob", t0.plusSeconds(1)));
        history.add(entry("carol", t0.plusSeconds(2))); // evicts alice's entry

        assertThat(history.mostRecentFor("alice")).isEmpty();
        assertThat(history.mostRecentFor("bob")).isPresent();
        assertThat(history.mostRecentFor("carol")).isPresent();
    }

    @Test
    void repeatedNicknameReturnsTheMostRecentEntry() {
        WhowasHistory history = new WhowasHistory(() -> 10);
        Instant t0 = Instant.parse("2026-08-19T00:00:00Z");

        history.add(new WhowasEntry("alice", "old-ident", "old.host", "old.host", "Old Name", t0));
        history.add(
                new WhowasEntry(
                        "alice",
                        "new-ident",
                        "new.host",
                        "new.host",
                        "New Name",
                        t0.plusSeconds(5)));

        assertThat(history.mostRecentFor("alice"))
                .isPresent()
                .get()
                .satisfies(e -> assertThat(e.ident()).isEqualTo("new-ident"));
    }

    @Test
    void noMatchReturnsEmpty() {
        WhowasHistory history = new WhowasHistory(() -> 10);
        assertThat(history.mostRecentFor("neverconnected")).isEmpty();
    }

    @Test
    void lookupIsCaseInsensitive() {
        WhowasHistory history = new WhowasHistory(() -> 10);
        history.add(entry("Alice", Instant.parse("2026-08-19T00:00:00Z")));

        assertThat(history.mostRecentFor("alice")).isPresent();
        assertThat(history.mostRecentFor("ALICE")).isPresent();
    }

    @Test
    void mostRecentNForReturnsUpToCountMostRecentEntriesFirst() {
        WhowasHistory history = new WhowasHistory(() -> 10);
        Instant t0 = Instant.parse("2026-08-19T00:00:00Z");

        history.add(entry("erin", t0));
        history.add(entry("erin", t0.plusSeconds(1)));
        history.add(entry("erin", t0.plusSeconds(2)));

        var result = history.mostRecentNFor("erin", 2);
        assertThat(result).hasSize(2);
        assertThat(result.get(0).disconnectedAt()).isEqualTo(t0.plusSeconds(2));
        assertThat(result.get(1).disconnectedAt()).isEqualTo(t0.plusSeconds(1));
    }

    @Test
    void mostRecentNForReturnsEveryRetainedEntryWhenCountIsZeroOrNegative() {
        WhowasHistory history = new WhowasHistory(() -> 10);
        Instant t0 = Instant.parse("2026-08-19T00:00:00Z");

        history.add(entry("erin", t0));
        history.add(entry("erin", t0.plusSeconds(1)));
        history.add(entry("erin", t0.plusSeconds(2)));

        assertThat(history.mostRecentNFor("erin", 0)).hasSize(3);
        assertThat(history.mostRecentNFor("erin", -1)).hasSize(3);
    }
}
