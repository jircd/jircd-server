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
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.nio.file.Path;
import java.util.Map;
import net.jircd.core.config.ConfigurationException;
import net.jircd.core.config.ConfigurationSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Where the configuration file is, and whether it may be absent (spec 019 FR-001). */
class LaunchSettingsTest {

    private static final String IMAGE_PATH = "/etc/jircd/jircd.yaml";

    @Test
    void anArgumentIsAGivenPath() throws Exception {
        assertThat(source(new String[] {"a.yaml"}, Map.of())).isEqualTo(refusing("a.yaml"));
    }

    @Test
    void noArgumentMeansTheWorkingDirectoryDefault() throws Exception {
        assertThat(source(new String[0], Map.of()))
                .isEqualTo(
                        new ConfigurationSource(
                                Path.of("jircd.yaml"), ConfigurationSource.WhenAbsent.DEFAULTS));
    }

    @Test
    void theImageVariableGivesTheDefaultPathWithTheFolderRule() throws Exception {
        assertThat(source(new String[0], Map.of("JIRCD_IMAGE_CONFIG", IMAGE_PATH)))
                .isEqualTo(
                        new ConfigurationSource(
                                Path.of(IMAGE_PATH),
                                ConfigurationSource.WhenAbsent.DEFAULTS_UNLESS_FOLDER));
    }

    @Test
    void anEmptyImageVariableCountsAsUnset() throws Exception {
        assertThat(source(new String[0], Map.of("JIRCD_IMAGE_CONFIG", "")))
                .isEqualTo(source(new String[0], Map.of()));
    }

    @Test
    void anArgumentEqualToTheImagePathIsGiven() throws Exception {
        assertThat(source(new String[] {IMAGE_PATH}, Map.of("JIRCD_IMAGE_CONFIG", IMAGE_PATH)))
                .isEqualTo(refusing(IMAGE_PATH));
    }

    @Test
    void theConfigVariableIsAGivenPathAheadOfTheImageDefault() throws Exception {
        assertThat(
                        source(
                                new String[0],
                                Map.of("JIRCD_CONFIG", "b.yaml", "JIRCD_IMAGE_CONFIG", IMAGE_PATH)))
                .isEqualTo(refusing("b.yaml"));
        assertThat(
                        source(
                                new String[0],
                                Map.of(
                                        "JIRCD_CONFIG", IMAGE_PATH,
                                        "JIRCD_IMAGE_CONFIG", IMAGE_PATH)))
                .isEqualTo(refusing(IMAGE_PATH));
    }

    @Test
    void anArgumentWinsOverTheConfigVariable() throws Exception {
        assertThat(source(new String[] {"a.yaml"}, Map.of("JIRCD_CONFIG", "b.yaml")))
                .isEqualTo(refusing("a.yaml"));
    }

    @Test
    void emptyVariablesCountAsUnset() throws Exception {
        LaunchSettings settings =
                LaunchSettings.resolve(
                        new String[0],
                        Map.of(
                                "JIRCD_CONFIG", "",
                                "JIRCD_SERVER_NAME", "",
                                "JIRCD_LISTEN_PORT", ""));

        assertThat(settings.source()).isEqualTo(source(new String[0], Map.of()));
        assertThat(settings.overrides().serverName()).isNull();
        assertThat(settings.overrides().listenPort()).isNull();
    }

    @Test
    void theServerNameAndPortVariablesBecomeOverrides() throws Exception {
        LaunchSettings settings =
                LaunchSettings.resolve(
                        new String[0],
                        Map.of(
                                "JIRCD_SERVER_NAME",
                                "irc.example.org",
                                "JIRCD_LISTEN_PORT",
                                "7000"));

        assertThat(settings.overrides().serverName()).isEqualTo("irc.example.org");
        assertThat(settings.overrides().listenPort()).isEqualTo(7000);
    }

    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "JIRCD_SERVER_NAME|secretvalue|JIRCD_SERVER_NAME must contain a '.'",
                "JIRCD_SERVER_NAME|:secret.value|JIRCD_SERVER_NAME must not contain whitespace or control characters or start with ':'",
                "JIRCD_SERVER_NAME|secret value.org|JIRCD_SERVER_NAME must not contain whitespace or control characters or start with ':'",
                "JIRCD_LISTEN_PORT|secretvalue|JIRCD_LISTEN_PORT must be a whole number from 0 to 65535",
                "JIRCD_LISTEN_PORT|65536|JIRCD_LISTEN_PORT must be a whole number from 0 to 65535",
                "JIRCD_LISTEN_PORT|tcp://10.0.0.1:6667|JIRCD_LISTEN_PORT must be a whole number from 0 to 65535"
            })
    void anInvalidValueRefusesWithoutShowingIt(String variable, String value, String message) {
        Map<String, String> environment = Map.of(variable, value);
        String[] args = new String[0];

        ConfigurationException refused =
                catchThrowableOfType(
                        ConfigurationException.class,
                        () -> LaunchSettings.resolve(args, environment));

        assertThat(refused).hasMessage(message).hasNoCause();
        assertThat(refused.messageNaming(Path.of("jircd.yaml"))).isEqualTo(message);
    }

    @Test
    void aConfigVariableThatIsNoPathRefusesWithoutShowingIt() {
        Map<String, String> environment = Map.of("JIRCD_CONFIG", "secret\u0000value");
        String[] args = new String[0];

        assertThatThrownBy(() -> LaunchSettings.resolve(args, environment))
                .isInstanceOf(ConfigurationException.class)
                .hasMessage("JIRCD_CONFIG is not a valid file path")
                .hasNoCause();
    }

    private static ConfigurationSource source(String[] args, Map<String, String> environment)
            throws ConfigurationException {
        return LaunchSettings.resolve(args, environment).source();
    }

    private static ConfigurationSource refusing(String path) {
        return new ConfigurationSource(Path.of(path), ConfigurationSource.WhenAbsent.REFUSE);
    }
}
