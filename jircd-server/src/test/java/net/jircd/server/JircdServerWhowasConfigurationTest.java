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

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.jircd.core.session.WhowasEntry;
import net.jircd.core.session.WhowasHistory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class JircdServerWhowasConfigurationTest {

    @TempDir Path directory;

    @Test
    void historyUsesConfiguredAgeAndReadsItAgainAfterReload() throws Exception {
        Path config =
                Files.writeString(
                        directory.resolve("jircd.yaml"),
                        "serverName: test.jircd.local\nwhowasMaxAgeSeconds: 60\n");
        AtomicLong now = new AtomicLong();
        JircdServerApplication application = new JircdServerApplication(config, now::get);
        WhowasHistory history = application.whowasHistoryForTesting();
        history.add(entry("initial"));
        now.set(TimeUnit.SECONDS.toNanos(60));
        assertThat(history.mostRecentFor("initial")).isEmpty();

        now.set(TimeUnit.SECONDS.toNanos(60));
        history.add(entry("reloaded"));
        Files.writeString(config, "serverName: test.jircd.local\nwhowasMaxAgeSeconds: 120\n");
        application.reloader().reload();
        now.set(TimeUnit.SECONDS.toNanos(120));
        assertThat(history.mostRecentFor("reloaded")).isPresent();
        now.set(TimeUnit.SECONDS.toNanos(180));
        assertThat(history.mostRecentFor("reloaded")).isEmpty();
    }

    private static WhowasEntry entry(String nickname) {
        return new WhowasEntry(nickname, "ident", "host", "host", "Real Name", Instant.EPOCH);
    }
}
