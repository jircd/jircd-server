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
package net.jircd.core.extension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import net.jircd.core.config.ConfigurationException;
import net.jircd.core.config.ConfigurationLoader;
import net.jircd.core.config.ConfigurationReloader;
import net.jircd.core.config.ServerConfiguration;
import net.jircd.core.session.ChannelMode;
import net.jircd.core.session.ChannelRegistry;
import net.jircd.core.session.DisconnectCleanup;
import net.jircd.core.session.GateAction;
import net.jircd.core.session.NicknameRegistry;
import net.jircd.core.session.WhowasHistory;
import net.jircd.core.session.command.CommandHandler;
import net.jircd.core.testing.LogCapture;
import net.jircd.protocol.Command;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.event.Level;

class ExtensionRegistryTest {

    private static class FakeServerExtension implements ServerExtension {
        private final String id;
        private final String extensionPoint;
        boolean started;
        boolean stopped;

        FakeServerExtension(String id, String extensionPoint) {
            this.id = id;
            this.extensionPoint = extensionPoint;
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public String extensionPoint() {
            return extensionPoint;
        }

        @Override
        public void start(ServerContext context) {
            started = true;
        }

        @Override
        public void stop() {
            stopped = true;
        }
    }

    private ExtensionRegistry newRegistry() {
        ExtensionRegistry registry = new ExtensionRegistry();
        NicknameRegistry nicknameRegistry = new NicknameRegistry();
        ChannelRegistry channelRegistry = new ChannelRegistry();
        ServerConfiguration configuration =
                new ServerConfiguration(
                        Map.of(),
                        Map.of(),
                        List.of(),
                        new ServerConfiguration.RateLimit(10, 1.0),
                        List.of(),
                        "test.jircd.local",
                        ServerConfiguration.DEFAULT_NICKNAME_MAX_LENGTH,
                        ServerConfiguration.DEFAULT_CHANNEL_NAME_MAX_LENGTH,
                        ServerConfiguration.DEFAULT_TOPIC_MAX_LENGTH,
                        true,
                        ServerConfiguration.DEFAULT_MAX_MODES_PER_COMMAND,
                        ServerConfiguration.DEFAULT_OPER_FAILURE_THRESHOLD,
                        ServerConfiguration.DEFAULT_OPER_LOCKOUT_SECONDS,
                        false,
                        ServerConfiguration.DEFAULT_WHOWAS_HISTORY_SIZE,
                        ServerConfiguration.DEFAULT_KEEP_ALIVE_FREQUENCY_SECONDS,
                        ServerConfiguration.DEFAULT_SENDQ_LIMIT_BYTES,
                        ServerConfiguration.DEFAULT_MAX_CONNECTIONS,
                        ServerConfiguration.DEFAULT_MAX_CONNECTIONS_PER_IP,
                        ServerConfiguration.DEFAULT_IPV6_CONNECTION_LIMIT_PREFIX,
                        List.of(),
                        ServerConfiguration.DEFAULT_REGISTRATION_TIMEOUT_SECONDS,
                        null,
                        null,
                        null,
                        null,
                        ServerConfiguration.Logging.DEFAULT);
        registry.attachContext(
                new ServerContext(
                        nicknameRegistry,
                        channelRegistry,
                        registry,
                        () -> "test.jircd.local",
                        new ConfigurationReloader(
                                Path.of("unused.yaml"),
                                new ConfigurationLoader(Set.of(), Set.of()),
                                registry,
                                configuration),
                        new DisconnectCleanup(
                                nicknameRegistry,
                                channelRegistry,
                                new WhowasHistory(() -> 100),
                                registry),
                        new CommandRegistrar() {
                            @Override
                            public void register(Command command, CommandHandler handler) {
                                // Not exercised.
                            }

                            @Override
                            public boolean isRegistered(Command command) {
                                return false;
                            }

                            @Override
                            public void unregister(Command command, CommandHandler installed) {
                                // Not exercised.
                            }
                        },
                        registry.capabilityServices()));
        return registry;
    }

    @Test
    void invalidSendqReloadKeepsPreviousConfiguration(@TempDir Path directory) throws Exception {
        ConfigurationLoader loader = new ConfigurationLoader(Set.of(), Set.of());
        ServerConfiguration initial =
                loader.load(
                        new ByteArrayInputStream(
                                "sendqLimitBytes: 32768".getBytes(StandardCharsets.UTF_8)));
        Path configPath = directory.resolve("reload.yaml");
        ConfigurationReloader reloader =
                new ConfigurationReloader(configPath, loader, newRegistry(), initial);
        Files.writeString(configPath, "sendqLimitBytes: 65536");
        ServerConfiguration valid = reloader.reload();
        assertThat(valid.sendqLimitBytes()).isEqualTo(65536);
        Files.writeString(configPath, "sendqLimitBytes: 16383");

        assertThatThrownBy(reloader::reload)
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("sendqLimitBytes");
        assertThat(reloader.current()).isSameAs(valid);
        assertThat(reloader.current().sendqLimitBytes()).isEqualTo(65536);
    }

    @Test
    void listModeContributionIsRejectedBeforeRegistration() {
        ExtensionRegistry registry = newRegistry();
        FakeServerExtension extension =
                new FakeServerExtension("list-mode", null) {
                    @Override
                    public Set<ChannelMode> contributedChannelModes() {
                        return Set.of(
                                new ChannelMode(
                                        "custom-list", 'X', ChannelMode.Kind.LIST, Set.of(), id()));
                    }
                };

        assertThatThrownBy(() -> registry.register(extension))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("list-mode")
                .hasMessageContaining("LIST")
                .hasMessageContaining("X");
        assertThat(registry.find(extension.id())).isEmpty();
        assertThat(registry.stateOf(extension.id())).isNull();
        assertThat(extension.started).isFalse();
    }

    @Test
    void booleanModeContributionCanStillBeRegisteredAndEnabled() {
        ExtensionRegistry registry = newRegistry();
        ChannelMode mode =
                new ChannelMode(
                        "custom-flag", 'X', ChannelMode.Kind.BOOLEAN, Set.of(), "flag-mode");
        FakeServerExtension extension =
                new FakeServerExtension("flag-mode", null) {
                    @Override
                    public Set<ChannelMode> contributedChannelModes() {
                        return Set.of(mode);
                    }
                };
        registry.register(extension);
        registry.enable(extension.id());

        assertThat(registry.recognizedChannelModes(Set.of())).containsExactly(mode);
    }

    @Test
    void aChannelModeLetterAnotherExtensionContributesIsRejected() {
        ExtensionRegistry registry = newRegistry();
        registry.register(
                new TransformingExtension(
                        "first-owner", (m, t) -> t, sendFlag('X', "first-owner")));
        FakeServerExtension second =
                new TransformingExtension(
                        "second-owner", (m, t) -> t, sendFlag('X', "second-owner"));

        assertThatThrownBy(() -> registry.register(second))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mode X")
                .hasMessageContaining("first-owner")
                .hasMessageContaining("second-owner");
        assertThat(registry.find("second-owner")).isEmpty();
        assertThat(registry.stateOf("second-owner")).isNull();
    }

    @Test
    void aCoreChannelModeLetterIsRejected() {
        ExtensionRegistry registry = newRegistry();
        FakeServerExtension extension =
                new TransformingExtension("taker", (m, t) -> t, sendFlag('m', "taker"));

        assertThatThrownBy(() -> registry.register(extension))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("mode m")
                .hasMessageContaining("taker")
                .hasMessageContaining("core");
        assertThat(registry.find("taker")).isEmpty();
    }

    @Test
    void registeringTheSameExtensionAgainKeepsItsChannelModes() {
        ExtensionRegistry registry = newRegistry();
        FakeServerExtension extension =
                new TransformingExtension("owner", (m, t) -> t, sendFlag('X', "owner"));
        registry.register(extension);
        registry.register(extension);

        assertThat(registry.all()).containsExactly(extension);
    }

    @Test
    void supportedFeaturesListsContributedFlagsOnlyWhileTheirExtensionIsEnabled() {
        ExtensionRegistry registry = newRegistry();
        FakeServerExtension extension =
                new TransformingExtension("owner", (m, t) -> t, sendFlag('c', "owner"));
        registry.register(extension);
        String core = registry.supportedFeatures().chanModes();
        String prefix = registry.supportedFeatures().prefix();

        registry.enable("owner");
        registry.updateConfiguredLengths(12, 60, 400, 4);
        assertThat(registry.supportedFeatures().chanModes())
                .isEqualTo(core.replace(",imnpst", ",cimnpst"));
        assertThat(registry.supportedFeatures().prefix()).isEqualTo(prefix);
        assertThat(registry.supportedFeatures().nicknameMaxLength()).isEqualTo(12);

        registry.disable("owner");
        assertThat(registry.supportedFeatures().chanModes()).isEqualTo(core);
    }

    @Test
    void enableDisableLifecycle() {
        ExtensionRegistry registry = newRegistry();
        FakeServerExtension extension = new FakeServerExtension("cloak", "hostname-display");
        registry.register(extension);

        assertThat(registry.stateOf("cloak")).isEqualTo(Extension.State.DISABLED);
        registry.enable("cloak");
        assertThat(extension.started).isTrue();
        assertThat(registry.stateOf("cloak")).isEqualTo(Extension.State.ENABLED);

        registry.disable("cloak");
        assertThat(extension.stopped).isTrue();
        assertThat(registry.stateOf("cloak")).isEqualTo(Extension.State.DISABLED);
    }

    @Test
    void failedStartTransitionsToFailedWithoutAffectingOtherExtensions() {
        ExtensionRegistry registry = newRegistry();
        FakeServerExtension healthy = new FakeServerExtension("admin", null);
        FakeServerExtension broken =
                new FakeServerExtension("broken", null) {
                    @Override
                    public void start(ServerContext context) {
                        throw new RuntimeException("boom");
                    }
                };
        registry.register(healthy);
        registry.register(broken);

        registry.enable("admin");
        assertThatThrownBy(() -> registry.enable("broken")).isInstanceOf(RuntimeException.class);

        assertThat(registry.stateOf("broken")).isEqualTo(Extension.State.FAILED);
        assertThat(registry.stateOf("admin")).isEqualTo(Extension.State.ENABLED);
    }

    // --- channel message transformation (spec 018) ---

    private static ChannelMode sendFlag(char flag, String owner) {
        return new ChannelMode(
                "flag-" + flag, flag, ChannelMode.Kind.BOOLEAN, Set.of(GateAction.SEND), owner);
    }

    private static class TransformingExtension extends FakeServerExtension {
        private final Set<ChannelMode> modes;
        private final BiFunction<ChannelMode, String, String> transform;
        final List<Character> asked = new ArrayList<>();

        TransformingExtension(
                String id,
                BiFunction<ChannelMode, String, String> transform,
                ChannelMode... modes) {
            super(id, null);
            this.modes = Set.of(modes);
            this.transform = transform;
        }

        @Override
        public Set<ChannelMode> contributedChannelModes() {
            return modes;
        }

        @Override
        public String transformChannelMessage(ChannelMode mode, String text) {
            asked.add(mode.flag());
            return transform.apply(mode, text);
        }
    }

    private void enable(ExtensionRegistry registry, ServerExtension extension) {
        registry.register(extension);
        registry.enable(extension.id());
    }

    @Test
    void aFlagsOwnerIsAskedOnlyForItsOwnActiveSendFlagWhileEnabled() {
        ExtensionRegistry registry = newRegistry();
        ChannelMode flag = sendFlag('X', "owner");
        ChannelMode ungated =
                new ChannelMode("quiet", 'q', ChannelMode.Kind.BOOLEAN, Set.of(), "owner");
        TransformingExtension owner =
                new TransformingExtension("owner", (m, t) -> t.replace("!", ""), flag, ungated);
        registry.register(owner);

        assertThat(registry.transformChannelMessage(Set.of(flag), "hi!")).isEqualTo("hi!");
        registry.enable("owner");
        assertThat(registry.transformChannelMessage(Set.of(), "hi!")).isEqualTo("hi!");
        assertThat(registry.transformChannelMessage(Set.of(ungated), "hi!")).isEqualTo("hi!");
        assertThat(registry.transformChannelMessage(Set.of(sendFlag('m', ChannelMode.CORE)), "hi!"))
                .isEqualTo("hi!");
        assertThat(registry.transformChannelMessage(Set.of(sendFlag('Y', "owner")), "hi!"))
                .isEqualTo("hi!");
        assertThat(owner.asked).isEmpty();

        assertThat(registry.transformChannelMessage(Set.of(flag, ungated), "hi!")).isEqualTo("hi");
        assertThat(owner.asked).containsExactly('X');

        registry.disable("owner");
        assertThat(registry.transformChannelMessage(Set.of(flag), "hi!")).isEqualTo("hi!");
        assertThat(owner.asked).containsExactly('X');
    }

    @Test
    void onlyDeletionsAreAccepted() {
        String input = "ab 😀 cd";
        assertThat(transformed(input, "ab 😀 cd".replace(" ", ""))).isEqualTo("ab😀cd");
        assertThat(transformed(input, "")).isEmpty();
        assertThat(transformed(input, "a😀d")).isEqualTo("a😀d");
        for (String refused :
                new String[] {
                    null,
                    input + "!",
                    "ba 😀 cd",
                    "xx 😀 cd",
                    "ab\r 😀 cd",
                    "ab\n",
                    "a\0",
                    "ab \uD83D cd",
                    "ab \uDE00 cd"
                }) {
            assertThat(transformed(input, refused)).as("result %s", refused).isSameAs(input);
        }
    }

    private String transformed(String input, String result) {
        ExtensionRegistry registry = newRegistry();
        ChannelMode flag = sendFlag('X', "owner");
        enable(registry, new TransformingExtension("owner", (m, t) -> result, flag));
        return registry.transformChannelMessage(Set.of(flag), input);
    }

    @Test
    void aThrowingTransformationKeepsTheText() {
        for (Throwable failure :
                new Throwable[] {
                    new IllegalStateException("boom"), new NoClassDefFoundError("x")
                }) {
            ExtensionRegistry registry = newRegistry();
            ChannelMode flag = sendFlag('X', "owner");
            enable(
                    registry,
                    new TransformingExtension(
                            "owner",
                            (m, t) -> {
                                if (failure instanceof Error error) throw error;
                                throw (RuntimeException) failure;
                            },
                            flag));

            assertThat(registry.transformChannelMessage(Set.of(flag), "text")).isEqualTo("text");
        }
    }

    @Test
    void severalFlagsApplyByLetterAndAFailureDoesNotStopTheOthers() {
        ExtensionRegistry registry = newRegistry();
        ChannelMode first = sendFlag('a', "zed");
        ChannelMode second = sendFlag('d', "alpha");
        ChannelMode third = sendFlag('f', "beta");
        List<String> order = new ArrayList<>();
        enable(registry, new TransformingExtension("beta", recording(order, "beta", "3"), third));
        enable(
                registry,
                new TransformingExtension("alpha", recording(order, "alpha", "2"), second));
        enable(registry, new TransformingExtension("zed", recording(order, "zed", "1"), first));

        assertThat(registry.transformChannelMessage(Set.of(third, second, first), "x123"))
                .isEqualTo("x");
        assertThat(order).containsExactly("zed", "alpha", "beta");

        ExtensionRegistry failing = newRegistry();
        ChannelMode broken = sendFlag('a', "broken");
        ChannelMode working = sendFlag('d', "working");
        enable(failing, new TransformingExtension("broken", (m, t) -> t + "!", broken));
        enable(
                failing,
                new TransformingExtension("working", (m, t) -> t.replace("1", ""), working));
        assertThat(failing.transformChannelMessage(Set.of(broken, working), "x1")).isEqualTo("x");
    }

    private static BiFunction<ChannelMode, String, String> recording(
            List<String> order, String name, String removed) {
        return (mode, text) -> {
            order.add(name);
            return text.replace(removed, "");
        };
    }

    @Test
    void aFailureIsWarnedOncePerEnableWithoutTheMessageText() {
        ExtensionRegistry registry = newRegistry();
        ChannelMode flag = sendFlag('X', "owner");
        enable(
                registry,
                new TransformingExtension(
                        "owner",
                        (m, t) -> {
                            throw new IllegalStateException(t);
                        },
                        flag));

        try (LogCapture logs = new LogCapture(ExtensionRegistry.class)) {
            registry.transformChannelMessage(Set.of(flag), "secret-text");
            registry.transformChannelMessage(Set.of(flag), "secret-text");
            assertThat(logs.events())
                    .extracting(LogCapture.CapturedEvent::level)
                    .containsExactly(Level.WARN, Level.DEBUG);

            registry.disable("owner");
            registry.enable("owner");
            registry.transformChannelMessage(Set.of(flag), "secret-text");
            assertThat(logs.events())
                    .filteredOn(e -> e.level() == Level.WARN)
                    .hasSize(2)
                    .allSatisfy(e -> assertThat(e.message()).contains("owner"));
            assertThat(logs.events())
                    .noneSatisfy(e ->
                            assertThat(e.message() + e.throwableMessage()).contains("secret-text"));
        }
    }

    @Test
    void conflictingExtensionPointClaimIsRejected() {
        ExtensionRegistry registry = newRegistry();
        FakeServerExtension first = new FakeServerExtension("cloak-a", "hostname-display");
        FakeServerExtension second = new FakeServerExtension("cloak-b", "hostname-display");
        registry.register(first);
        registry.register(second);

        registry.enable("cloak-a");
        assertThatThrownBy(() -> registry.enable("cloak-b"))
                .isInstanceOf(ExtensionRegistry.ExtensionPointConflictException.class);
        assertThat(registry.stateOf("cloak-b")).isEqualTo(Extension.State.DISABLED);

        registry.disable("cloak-a");
        registry.enable("cloak-b"); // now free to claim
        assertThat(registry.stateOf("cloak-b")).isEqualTo(Extension.State.ENABLED);
    }
}
