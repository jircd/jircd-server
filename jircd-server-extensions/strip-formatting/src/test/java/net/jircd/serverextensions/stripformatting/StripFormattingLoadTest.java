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
package net.jircd.serverextensions.stripformatting;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.Set;
import net.jircd.core.session.ChannelMode;
import net.jircd.core.session.GateAction;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Spec 018 SC-003: stripping a maximum-length message takes under 5 µs at the median. */
@Tag("load")
class StripFormattingLoadTest {

    private static final long BUDGET_NANOS = 5_000;
    private static final int WARM_UP = 50_000;
    private static final int MEASURED = 100_000;

    /** The bytes of a 512-byte line left after {@code PRIVMSG #channel :} and CRLF. */
    private static final int TEXT_LENGTH = 491;

    private static final ChannelMode C =
            new ChannelMode(
                    "strip-formatting",
                    'c',
                    ChannelMode.Kind.BOOLEAN,
                    Set.of(GateAction.SEND),
                    "strip-formatting");

    private final StripFormattingExtension extension = new StripFormattingExtension();

    @Test
    void aMessageFullOfCodesIsStrippedWithinTheBudget() {
        measure("codes", "\u000304,12a\u0002b\u0004FF0000,00FF00c\u001Fd ");
    }

    @Test
    void aCleanMessagePassesWithinTheBudget() {
        measure("clean", "an ordinary sentence of text ");
    }

    private void measure(String label, String unit) {
        String text = unit.repeat(TEXT_LENGTH / unit.length() + 1).substring(0, TEXT_LENGTH);
        long[] nanos = new long[MEASURED];
        long length = 0;
        for (int i = -WARM_UP; i < MEASURED; i++) {
            long start = System.nanoTime();
            String result = extension.transformChannelMessage(C, text);
            long elapsed = System.nanoTime() - start;
            length += result.length();
            if (i >= 0) nanos[i] = elapsed;
        }
        Arrays.sort(nanos);
        long median = nanos[MEASURED / 2];
        System.out.printf(
                "StripFormattingLoadTest: text=%s p50Nanos=%d p99Nanos=%d%n",
                label, median, nanos[MEASURED * 99 / 100]);

        assertThat(length).isPositive();
        assertThat(median).isLessThan(BUDGET_NANOS);
    }
}
