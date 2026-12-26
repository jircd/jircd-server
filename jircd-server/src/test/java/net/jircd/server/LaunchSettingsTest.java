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

import java.nio.file.Path;
import java.util.Map;
import net.jircd.core.config.ConfigurationSource;
import org.junit.jupiter.api.Test;

/** Where the configuration file is, and whether it may be absent (spec 019 FR-001). */
class LaunchSettingsTest {

    private static final String IMAGE_PATH = "/etc/jircd/jircd.yaml";

    @Test
    void anArgumentIsAGivenPath() {
        assertThat(source(new String[] {"a.yaml"}, Map.of())).isEqualTo(refusing("a.yaml"));
    }

    @Test
    void noArgumentMeansTheWorkingDirectoryDefault() {
        assertThat(source(new String[0], Map.of()))
                .isEqualTo(
                        new ConfigurationSource(
                                Path.of("jircd.yaml"), ConfigurationSource.WhenAbsent.DEFAULTS));
    }

    @Test
    void theImageVariableGivesTheDefaultPathWithTheFolderRule() {
        assertThat(source(new String[0], Map.of("JIRCD_IMAGE_CONFIG", IMAGE_PATH)))
                .isEqualTo(
                        new ConfigurationSource(
                                Path.of(IMAGE_PATH),
                                ConfigurationSource.WhenAbsent.DEFAULTS_UNLESS_FOLDER));
    }

    @Test
    void anEmptyImageVariableCountsAsUnset() {
        assertThat(source(new String[0], Map.of("JIRCD_IMAGE_CONFIG", "")))
                .isEqualTo(source(new String[0], Map.of()));
    }

    @Test
    void anArgumentEqualToTheImagePathIsGiven() {
        assertThat(source(new String[] {IMAGE_PATH}, Map.of("JIRCD_IMAGE_CONFIG", IMAGE_PATH)))
                .isEqualTo(refusing(IMAGE_PATH));
    }

    private static ConfigurationSource source(String[] args, Map<String, String> environment) {
        return LaunchSettings.resolve(args, environment).source();
    }

    private static ConfigurationSource refusing(String path) {
        return new ConfigurationSource(Path.of(path), ConfigurationSource.WhenAbsent.REFUSE);
    }
}
