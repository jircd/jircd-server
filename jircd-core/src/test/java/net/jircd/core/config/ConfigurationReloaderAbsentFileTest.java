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
package net.jircd.core.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import net.jircd.core.extension.ExtensionRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Reload with an absent file: allowed until a file has been loaded (spec 019 FR-014). */
class ConfigurationReloaderAbsentFileTest {

    @TempDir Path dir;

    private final ConfigurationLoader loader = new ConfigurationLoader(Set.of(), Set.of());

    @Test
    void aFileThatAppearsIsApplied() throws Exception {
        Path file = dir.resolve("jircd.yaml");
        ConfigurationReloader reloader = reloader(file, ConfigurationSource.WhenAbsent.DEFAULTS);
        assertThat(reloader.reload().listeners()).isEmpty();
        assertThat(reloader.fileLoaded()).isFalse();

        Files.writeString(file, "topicMaxLength: 123\n");

        assertThat(reloader.reload().topicMaxLength()).isEqualTo(123);
        assertThat(reloader.fileLoaded()).isTrue();
    }

    @Test
    void anInvalidFileThatAppearsIsRejected() throws Exception {
        Path file = dir.resolve("jircd.yaml");
        ConfigurationReloader reloader = reloader(file, ConfigurationSource.WhenAbsent.DEFAULTS);
        ServerConfiguration running = reloader.current();

        Files.writeString(file, "serverName: [unclosed\n");

        assertThatThrownBy(reloader::reload).hasMessageStartingWith("root contains invalid YAML");
        assertThat(reloader.current()).isSameAs(running);
        assertThat(reloader.fileLoaded()).isFalse();
    }

    @Test
    void theImageDefaultFolderAppearingEmptyIsRejected() throws Exception {
        Path folder = dir.resolve("etc");
        Path file = folder.resolve("jircd.yaml");
        ConfigurationReloader reloader =
                reloader(file, ConfigurationSource.WhenAbsent.DEFAULTS_UNLESS_FOLDER);
        reloader.reload();
        ServerConfiguration running = reloader.current();

        Files.createDirectory(folder);

        assertThatThrownBy(reloader::reload).hasMessage("Configuration file not found: " + file);
        assertThat(reloader.current()).isSameAs(running);
    }

    @Test
    void aFileLoadedByAReloadThenRemovedIsRejected() throws Exception {
        Path file = dir.resolve("jircd.yaml");
        ConfigurationReloader reloader = reloader(file, ConfigurationSource.WhenAbsent.DEFAULTS);
        Files.writeString(file, "topicMaxLength: 123\n");
        reloader.reload();

        assertRemovalRejected(reloader, file);
    }

    @Test
    void aFileLoadedAtStartupThenRemovedIsRejected() throws Exception {
        Path file = Files.writeString(dir.resolve("jircd.yaml"), "topicMaxLength: 123\n");
        ConfigurationReloader reloader = reloader(file, ConfigurationSource.WhenAbsent.DEFAULTS);
        assertThat(reloader.fileLoaded()).isTrue();

        assertRemovalRejected(reloader, file);
    }

    @Test
    void aGivenPathKeepsTheFileRequired() throws Exception {
        Path file = Files.writeString(dir.resolve("jircd.yaml"), "topicMaxLength: 123\n");
        ConfigurationReloader reloader =
                new ConfigurationReloader(file, loader, new ExtensionRegistry(), loader.load(file));
        assertThat(reloader.configPath()).isEqualTo(file);

        assertRemovalRejected(reloader, file);
    }

    @Test
    void aRejectedFileThenRemovedLeavesDefaults() throws Exception {
        Path file = dir.resolve("jircd.yaml");
        // A running name so long that lengths valid for a short one exceed the reply budgets:
        // the file passes its own checks and is rejected only by the reload.
        String longName = "a".repeat(100) + ".local";
        ServerConfiguration running =
                loader.load(
                        new ByteArrayInputStream(
                                ("serverName: " + longName + "\n")
                                        .getBytes(StandardCharsets.UTF_8)));
        ConfigurationReloader reloader =
                new ConfigurationReloader(
                        new ConfigurationSource(file, ConfigurationSource.WhenAbsent.DEFAULTS),
                        loader,
                        new ExtensionRegistry(),
                        new ConfigurationLoader.Loaded(running, false));
        Files.writeString(file, "serverName: a.b\nchannelNameMaxLength: 200\n");
        assertThatThrownBy(reloader::reload).isInstanceOf(ConfigurationException.class);
        assertThat(reloader.fileLoaded()).isFalse();

        Files.delete(file);

        assertThat(reloader.reload().listeners()).isEmpty();
    }

    private ConfigurationReloader reloader(Path file, ConfigurationSource.WhenAbsent whenAbsent)
            throws ConfigurationException, IOException {
        ConfigurationSource source = new ConfigurationSource(file, whenAbsent);
        return new ConfigurationReloader(
                source, loader, new ExtensionRegistry(), loader.load(source));
    }

    private static void assertRemovalRejected(ConfigurationReloader reloader, Path file)
            throws IOException {
        ServerConfiguration running = reloader.current();
        Files.delete(file);
        assertThatThrownBy(reloader::reload).hasMessage("Configuration file not found: " + file);
        assertThat(reloader.current()).isSameAs(running);
    }
}
