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
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import net.jircd.core.extension.ExtensionRegistry;
import net.jircd.core.extension.capability.ReplyBudgetCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The server name and default port set from the environment (spec 019 FR-008 to FR-013). */
class ConfigurationOverridesTest {

    private static final String NAME_RULE =
            "JIRCD_SERVER_NAME must not contain whitespace or control characters or start with ':'";
    private static final String PORT_RULE =
            "JIRCD_LISTEN_PORT must be a whole number from 0 to 65535";
    private static final String PORT_WITH_LISTENERS =
            "JIRCD_LISTEN_PORT cannot be used when the configuration file defines listeners";

    @TempDir Path dir;

    @Test
    void theyApplyWithoutAFile() throws Exception {
        ConfigurationLoader.Loaded loaded =
                loader(Overrides.of("irc.example.org", "7000")).load(source());

        assertThat(loaded.fromFile()).isFalse();
        assertThat(loaded.configuration().serverName()).isEqualTo("irc.example.org");
        assertThat(loaded.configuration().listeners())
                .containsExactly(new ServerConfiguration.Listener(7000, false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "listeners:\n", "listeners: []\n"})
    void theyApplyToAFileThatDefinesNoListener(String listeners) throws Exception {
        write("serverName: file.example.org\n" + listeners);

        ServerConfiguration configuration =
                loader(Overrides.of("irc.example.org", "0")).load(source()).configuration();

        assertThat(configuration.serverName()).isEqualTo("irc.example.org");
        assertThat(configuration.listeners())
                .containsExactly(new ServerConfiguration.Listener(0, false));
    }

    @Test
    void emptyValuesChangeNothing() throws Exception {
        write("serverName: file.example.org\nlisteners:\n  - port: 6000\n");

        ServerConfiguration configuration =
                loader(Overrides.of("", "")).load(source()).configuration();

        assertThat(configuration.serverName()).isEqualTo("file.example.org");
        assertThat(configuration.listeners())
                .containsExactly(new ServerConfiguration.Listener(6000, false));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "1", "65535", "00080", "000000000000000000000000000006667"})
    void aPortOfDecimalDigitsIsAccepted(String port) throws Exception {
        assertThat(Overrides.of(null, port).listenPort()).isEqualTo(Integer.parseInt(port));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "65536",
                "99999999999999999999",
                "4294967297",
                "-1",
                "+80",
                " 80",
                "80 ",
                "80\n",
                "0x50",
                "8_0",
                "\u0668\u0660",
                "\uff18\uff10",
                "tcp://10.0.0.1:6667"
            })
    void anythingElseIsNotAPort(String port) {
        assertThatThrownBy(() -> Overrides.of(null, port))
                .isInstanceOf(ConfigurationException.class)
                .hasMessage(PORT_RULE);
    }

    @Test
    void aVeryLongPortIsRefused() {
        String port = "9".repeat(1_000_000);

        assertThatThrownBy(() -> Overrides.of(null, port)).hasMessage(PORT_RULE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"secretvalue", " ", "\t"})
    void aServerNameWithoutADotIsRefused(String name) {
        assertThatThrownBy(() -> Overrides.of(name, null))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageStartingWith("JIRCD_SERVER_NAME must ")
                .message()
                .doesNotContain("secretvalue");
    }

    @Test
    void theMissingDotIsNamedAsTheRule() {
        assertThatThrownBy(() -> Overrides.of("secretvalue", null))
                .hasMessage("JIRCD_SERVER_NAME must contain a '.'");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                ":irc.example.org",
                "irc example.org",
                "irc.example.org ",
                "irc.example.org\t",
                "irc.example.org\r\n",
                "irc.\u0000example.org",
                "irc.\u007fexample.org",
                "irc.\u0085example.org",
                "irc.\u00a0example.org",
                "irc.\u2007example.org",
                "irc.\u202fexample.org",
                "irc.\u2028example.org",
                "irc.\u3000example.org"
            })
    void aServerNameThatWouldBreakTheProtocolIsRefused(String name) {
        assertThatThrownBy(() -> Overrides.of(name, null))
                .isInstanceOf(ConfigurationException.class)
                .hasMessage(NAME_RULE);
    }

    @Test
    void theOverridesDoNotShowTheirValues() throws Exception {
        assertThat(Overrides.of("secret.example.org", "7000")).hasToString("Overrides");
    }

    @Test
    void aServerNameOverTheReplyLimitsIsRefusedNamingTheVariable() throws Exception {
        String name = "secret." + "x".repeat(600);
        write("serverName: " + name + "\n");
        String budget =
                catchThrowableOfType(
                                ConfigurationException.class,
                                () -> loader(Overrides.NONE).load(source()))
                        .getMessage();
        Files.delete(source().path());
        ConfigurationLoader overridden = loader(Overrides.of(name, null));
        ConfigurationSource absent = source();

        ConfigurationException refused =
                catchThrowableOfType(ConfigurationException.class, () -> overridden.load(absent));

        assertThat(refused.getMessage())
                .isEqualTo("JIRCD_SERVER_NAME is too long for the reply limits: " + budget)
                .doesNotContain("secret");
        assertThat(refused.messageNaming(absent.path())).isEqualTo(refused.getMessage());
    }

    // At these limits the reply budget has room for the server name "." and not for "a.b".
    @Test
    void theNameIsBlamedWhenOnlyTheShortestOneFitsTheLimits() throws Exception {
        write("nicknameMaxLength: 174\nchannelNameMaxLength: 50\n");
        ConfigurationSource source = source();
        assertThat(loader(Overrides.of(".", null)).load(source).configuration().serverName())
                .isEqualTo(".");
        ConfigurationLoader overridden = loader(Overrides.of("irc.example.org", null));

        assertThatThrownBy(() -> overridden.load(source))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageStartingWith("JIRCD_SERVER_NAME is too long for the reply limits: ");
    }

    @Test
    void lengthsThatNoServerNameFitsAreNotBlamedOnIt() throws Exception {
        write("nicknameMaxLength: 400\nchannelNameMaxLength: 400\n");
        ConfigurationLoader overridden = loader(Overrides.of("irc.example.org", null));
        ConfigurationSource source = source();

        assertThatThrownBy(() -> overridden.load(source))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("reply limit")
                .hasMessageNotContaining("JIRCD_SERVER_NAME");
    }

    @ParameterizedTest
    @ValueSource(strings = {"serverName: nodot\n", "serverName: 7\n"})
    void anInvalidFileServerNameIsRefusedThoughOverridden(String yaml) throws Exception {
        write(yaml);
        ConfigurationLoader overridden = loader(Overrides.of("irc.example.org", null));
        ConfigurationSource source = source();

        assertThatThrownBy(() -> overridden.load(source))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageStartingWith("serverName must");
    }

    @Test
    void aFileServerNameOverTheReplyLimitsIsRefusedThoughOverridden() throws Exception {
        write("serverName: a." + "x".repeat(600) + "\n");
        ConfigurationLoader overridden = loader(Overrides.of("irc.example.org", null));
        ConfigurationSource source = source();

        assertThatThrownBy(() -> overridden.load(source))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("reply limit")
                .hasMessageNotContaining("JIRCD_SERVER_NAME");
    }

    @Test
    void aPortWithListenersInTheFileIsRefused() throws Exception {
        write("listeners:\n  - port: 6000\n");
        ConfigurationLoader overridden = loader(Overrides.of(null, "7000"));
        ConfigurationSource source = source();

        ConfigurationException refused =
                catchThrowableOfType(ConfigurationException.class, () -> overridden.load(source));

        assertThat(refused).hasMessage(PORT_WITH_LISTENERS);
        assertThat(refused.messageNaming(source.path())).isEqualTo(PORT_WITH_LISTENERS);
    }

    @Test
    void aReloadAppliesThem() throws Exception {
        Overrides overrides = Overrides.of("irc.example.org", "7000");
        ConfigurationReloader reloader = reloader(loader(overrides));

        write("serverName: other.example.org\ntopicMaxLength: 123\n");
        ServerConfiguration reloaded = reloader.reload();

        assertThat(reloaded.topicMaxLength()).isEqualTo(123);
        assertThat(reloaded.serverName()).isEqualTo("irc.example.org");
        assertThat(reloaded.listeners())
                .containsExactly(new ServerConfiguration.Listener(7000, false));
    }

    @Test
    void aReloadThatAddsListenersIsRejectedAndChangesNothing() throws Exception {
        write("topicMaxLength: 100\n");
        ConfigurationReloader reloader = reloader(loader(Overrides.of(null, "7000")));
        ServerConfiguration running = reloader.current();

        write("topicMaxLength: 123\nlisteners:\n  - port: 6000\n");

        assertThatThrownBy(reloader::reload).hasMessage(PORT_WITH_LISTENERS);
        assertThat(reloader.current()).isSameAs(running);
    }

    private ConfigurationReloader reloader(ConfigurationLoader loader) throws Exception {
        ConfigurationSource source = source();
        return new ConfigurationReloader(
                source, loader, new ExtensionRegistry(), loader.load(source));
    }

    private static ConfigurationLoader loader(Overrides overrides) {
        return new ConfigurationLoader(Set.of(), Set.of(), ReplyBudgetCatalog::empty, overrides);
    }

    private ConfigurationSource source() {
        return new ConfigurationSource(
                dir.resolve("jircd.yaml"), ConfigurationSource.WhenAbsent.DEFAULTS);
    }

    private void write(String yaml) throws Exception {
        Files.writeString(source().path(), yaml);
    }
}
