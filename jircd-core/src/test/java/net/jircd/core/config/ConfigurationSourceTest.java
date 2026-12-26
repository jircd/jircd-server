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
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** When an absent file means built-in defaults, and what is refused (spec 019). */
class ConfigurationSourceTest {

    @TempDir Path dir;

    private final ConfigurationLoader loader = new ConfigurationLoader(Set.of(), Set.of());

    @ParameterizedTest
    @EnumSource(
            value = ConfigurationSource.WhenAbsent.class,
            names = {"REFUSE", "DEFAULTS_UNLESS_FOLDER"})
    void anAbsentFileInAnExistingFolderIsRefused(ConfigurationSource.WhenAbsent whenAbsent) {
        Path file = dir.resolve("jircd.yaml");
        assertRefused(file, whenAbsent, "Configuration file not found: " + file);
    }

    @ParameterizedTest
    @EnumSource(ConfigurationSource.WhenAbsent.class)
    void anAbsentFileAndFolderAreRefusedOnlyForAGivenPath(ConfigurationSource.WhenAbsent whenAbsent)
            throws Exception {
        Path file = dir.resolve("etc").resolve("jircd.yaml");
        if (whenAbsent == ConfigurationSource.WhenAbsent.REFUSE) {
            assertRefused(file, whenAbsent, "Configuration file not found: " + file);
        } else {
            assertDefaults(file, whenAbsent);
        }
    }

    @Test
    void anAbsentFileInAnExistingFolderGivesDefaultsOnAHost() throws Exception {
        assertDefaults(dir.resolve("jircd.yaml"), ConfigurationSource.WhenAbsent.DEFAULTS);
    }

    @ParameterizedTest
    @EnumSource(ConfigurationSource.WhenAbsent.class)
    void aDirectoryIsRefused(ConfigurationSource.WhenAbsent whenAbsent) throws Exception {
        Path file = Files.createDirectory(dir.resolve("jircd.yaml"));
        assertRefused(file, whenAbsent, "Could not read configuration file: " + file);
    }

    @ParameterizedTest
    @EnumSource(ConfigurationSource.WhenAbsent.class)
    void aDanglingLinkIsRefused(ConfigurationSource.WhenAbsent whenAbsent) throws Exception {
        Path file = Files.createSymbolicLink(dir.resolve("jircd.yaml"), dir.resolve("nowhere"));
        assertRefused(file, whenAbsent, "Configuration file not found: " + file);
    }

    @Test
    void aDanglingLinkAtTheImageFolderIsRefused() throws Exception {
        Path folder = Files.createSymbolicLink(dir.resolve("etc"), dir.resolve("nowhere"));
        Path file = folder.resolve("jircd.yaml");
        assertRefused(
                file,
                ConfigurationSource.WhenAbsent.DEFAULTS_UNLESS_FOLDER,
                "Configuration file not found: " + file);
    }

    @ParameterizedTest
    @EnumSource(ConfigurationSource.WhenAbsent.class)
    void anUnreadableFileIsRefused(ConfigurationSource.WhenAbsent whenAbsent) throws Exception {
        Path file = Files.writeString(dir.resolve("jircd.yaml"), "serverName: a.local\n");
        Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("---------"));
        assumeTrue(!Files.isReadable(file), "this user reads every file");
        assertRefused(file, whenAbsent, "Configuration file not readable by this user: " + file);
    }

    @ParameterizedTest
    @EnumSource(ConfigurationSource.WhenAbsent.class)
    void anInvalidFileIsRefused(ConfigurationSource.WhenAbsent whenAbsent) throws Exception {
        Path file = Files.writeString(dir.resolve("jircd.yaml"), "serverName: [unclosed\n");
        assertRefused(file, whenAbsent, "root contains invalid YAML");
    }

    @ParameterizedTest
    @EnumSource(ConfigurationSource.WhenAbsent.class)
    void aPathUnderAnUnsearchableFolderIsRefused(ConfigurationSource.WhenAbsent whenAbsent)
            throws Exception {
        Path folder = Files.createDirectory(dir.resolve("closed"));
        Path file = folder.resolve("jircd.yaml");
        Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("---------"));
        try {
            assumeTrue(!Files.isExecutable(folder), "this user searches every folder");
            assertRefused(
                    file, whenAbsent, "Configuration file not readable by this user: " + file);
        } finally {
            Files.setPosixFilePermissions(folder, PosixFilePermissions.fromString("rwx------"));
        }
    }

    private void assertDefaults(Path file, ConfigurationSource.WhenAbsent whenAbsent)
            throws ConfigurationException, IOException {
        ConfigurationLoader.Loaded loaded = loader.load(new ConfigurationSource(file, whenAbsent));
        assertThat(loaded.fromFile()).isFalse();
        assertThat(loaded.configuration().listeners()).isEmpty();
        assertThat(loaded.configuration().serverName()).contains(".");
    }

    private void assertRefused(
            Path file, ConfigurationSource.WhenAbsent whenAbsent, String message) {
        ConfigurationSource source = new ConfigurationSource(file, whenAbsent);
        assertThatThrownBy(() -> loader.load(source))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageStartingWith(message);
    }
}
