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
package net.jircd.serverextensions.cloak;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Measures the keyed cloak on the message path after warm-up. */
@Tag("load")
class CloakLoadTest {

    // 5 µs is about 10x the roughly 0.5 µs laptop single-thread measurement, leaving CI headroom
    // while catching substantially more expensive per-call work such as a password KDF.
    private static final long MAX_NANOS_PER_CALL = 5_000;
    private static final int THREADS = 8;
    private static final int WARM_UP = 25_000;
    private static final int MEASURED = 100_000;
    private static final List<String> ADDRESSES =
            java.util.stream.IntStream.rangeClosed(0, 255)
                    .mapToObj(index -> "192.0.2." + index)
                    .toList();

    private final CloakExtension extension = new CloakExtension();

    @Test
    void displayStaysWithinBudgetOnOneAndSeveralThreads() throws Exception {
        long singleThreadNanosPerCall = measureSingleThread();
        long concurrentNanosPerCall = measureConcurrent();

        System.out.printf(
                "CloakLoadTest: addresses=%d singleNsPerCall=%d threads=%d concurrentNsPerCall=%d budgetNsPerCall=%d%n",
                ADDRESSES.size(),
                singleThreadNanosPerCall,
                THREADS,
                concurrentNanosPerCall,
                MAX_NANOS_PER_CALL);

        assertThat(singleThreadNanosPerCall)
                .as("single-thread average cloak time in nanoseconds")
                .isLessThan(MAX_NANOS_PER_CALL);
        assertThat(concurrentNanosPerCall)
                .as("concurrent average cloak time in nanoseconds")
                .isLessThan(MAX_NANOS_PER_CALL);
    }

    private long measureSingleThread() {
        long checksum = measureCalls(0, WARM_UP);
        long started = System.nanoTime();
        checksum += measureCalls(0, MEASURED);
        long elapsed = System.nanoTime() - started;
        assertThat(checksum).isPositive();
        return elapsed / MEASURED;
    }

    private long measureConcurrent() throws Exception {
        try (var executor = Executors.newFixedThreadPool(THREADS)) {
            var ready = new CountDownLatch(THREADS);
            var start = new CountDownLatch(1);
            var calls =
                    java.util.stream.IntStream.range(0, THREADS)
                            .mapToObj(worker ->
                                    executor.submit(() -> {
                                        long checksum = measureCalls(worker, WARM_UP);
                                        ready.countDown();
                                        if (!start.await(10, TimeUnit.SECONDS)) {
                                            throw new IllegalStateException(
                                                    "cloak benchmark start timed out");
                                        }
                                        return checksum + measureCalls(worker, MEASURED);
                                    }))
                            .toList();
            try {
                assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
                long started = System.nanoTime();
                start.countDown();
                long checksum = 0;
                for (var call : calls) {
                    checksum += call.get(30, TimeUnit.SECONDS);
                }
                long elapsed = System.nanoTime() - started;
                assertThat(checksum).isPositive();
                return elapsed / ((long) THREADS * MEASURED);
            } finally {
                start.countDown();
            }
        }
    }

    private long measureCalls(int worker, int count) {
        long checksum = 0;
        for (int call = 0; call < count; call++) {
            String address = ADDRESSES.get((worker + call) % ADDRESSES.size());
            checksum += extension.display(address).length();
        }
        return checksum;
    }
}
