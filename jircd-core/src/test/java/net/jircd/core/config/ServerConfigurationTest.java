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

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class ServerConfigurationTest {

    @ParameterizedTest
    @ValueSource(
            ints = {
                ServerConfiguration.WHOWAS_MAX_AGE_SECONDS_FLOOR,
                ServerConfiguration.WHOWAS_MAX_AGE_SECONDS_CEILING
            })
    void canonicalConstructorAcceptsWhowasAgeBounds(int age) {
        assertThat(
                        configuration(Map.of(), Map.of(), List.of(), List.of(), age)
                                .whowasMaxAgeSeconds())
                .isEqualTo(age);
    }

    @ParameterizedTest
    @ValueSource(
            ints = {
                ServerConfiguration.WHOWAS_MAX_AGE_SECONDS_FLOOR - 1,
                ServerConfiguration.WHOWAS_MAX_AGE_SECONDS_CEILING + 1
            })
    void canonicalConstructorRejectsWhowasAgeOutsideBounds(int age) {
        assertThatThrownBy(() -> configuration(Map.of(), Map.of(), List.of(), List.of(), age))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void listenerRejectsNonpositiveBacklog(int backlog) {
        assertThatThrownBy(() ->
                        new ServerConfiguration.Listener(
                                6667, false, null, null, null, null, null, backlog))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("backlog must be a positive integer, got: " + backlog);
    }

    @ParameterizedTest
    @CsvSource({"0,1,64", "-1,1,64", "1,0,64", "1,-1,64", "1,1,0", "1,1,129"})
    void connectionLimitsRejectInvalidDirectConstruction(int total, int perIp, int prefix) {
        assertThatThrownBy(() ->
                        new ServerConfiguration.ConnectionLimits(total, perIp, prefix, List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void connectionLimitsRequireOverrides() {
        assertThatThrownBy(() -> new ServerConfiguration.ConnectionLimits(1, 1, 64, null))
                .isInstanceOf(NullPointerException.class)
                .hasMessageContaining("overrides");
    }

    @Test
    void laterChangesToTheCollectionsPassedInDoNotChangeTheConfiguration() {
        Map<String, Boolean> capabilities = new LinkedHashMap<>(Map.of("message-tags", true));
        Map<String, Boolean> extensions = new LinkedHashMap<>(Map.of("admin", true));
        List<ServerConfiguration.Listener> listeners = new ArrayList<>(List.of(listener(6667)));
        List<ServerConfiguration.AdministratorCredential> credentials =
                new ArrayList<>(List.of(credential("alice")));
        ServerConfiguration configuration =
                configuration(capabilities, extensions, listeners, credentials);

        capabilities.put("message-tags", false);
        capabilities.put("batch", true);
        extensions.clear();
        listeners.add(listener(6668));
        credentials.clear();

        assertThat(configuration.capabilityStates())
                .containsExactly(Map.entry("message-tags", true));
        assertThat(configuration.serverExtensionStates()).containsExactly(Map.entry("admin", true));
        assertThat(configuration.listeners()).containsExactly(listener(6667));
        assertThat(configuration.administratorCredentials()).containsExactly(credential("alice"));
    }

    @Test
    void theCollectionsRejectModification() {
        ServerConfiguration configuration =
                configuration(
                        new LinkedHashMap<>(Map.of("message-tags", true)),
                        new LinkedHashMap<>(Map.of("admin", true)),
                        new ArrayList<>(List.of(listener(6667))),
                        new ArrayList<>(List.of(credential("alice"))));
        Map<String, Boolean> capabilities = configuration.capabilityStates();
        Map<String, Boolean> extensions = configuration.serverExtensionStates();
        List<ServerConfiguration.Listener> listeners = configuration.listeners();
        List<ServerConfiguration.AdministratorCredential> credentials =
                configuration.administratorCredentials();

        assertThatThrownBy(() -> capabilities.put("batch", true))
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(extensions::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(listeners::clear).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(credentials::clear).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void stateMapsKeepTheirEntryOrder() {
        List<String> ids = List.of("echo-message", "batch", "server-time", "away-notify", "admin");
        Map<String, Boolean> states = new LinkedHashMap<>();
        ids.forEach(id -> states.put(id, true));

        ServerConfiguration configuration = configuration(states, states, List.of(), List.of());

        assertThat(configuration.capabilityStates().keySet()).containsExactlyElementsOf(ids);
        assertThat(configuration.serverExtensionStates().keySet()).containsExactlyElementsOf(ids);
    }

    private static ServerConfiguration.Listener listener(int port) {
        return new ServerConfiguration.Listener(port, false, null, null, null, null, null);
    }

    private static ServerConfiguration.AdministratorCredential credential(String username) {
        return new ServerConfiguration.AdministratorCredential(username, "hash");
    }

    private static ServerConfiguration configuration(
            Map<String, Boolean> capabilities,
            Map<String, Boolean> extensions,
            List<ServerConfiguration.Listener> listeners,
            List<ServerConfiguration.AdministratorCredential> credentials) {
        return configuration(
                capabilities,
                extensions,
                listeners,
                credentials,
                ServerConfiguration.DEFAULT_WHOWAS_MAX_AGE_SECONDS);
    }

    private static ServerConfiguration configuration(
            Map<String, Boolean> capabilities,
            Map<String, Boolean> extensions,
            List<ServerConfiguration.Listener> listeners,
            List<ServerConfiguration.AdministratorCredential> credentials,
            int whowasMaxAgeSeconds) {
        return new ServerConfiguration(
                capabilities,
                extensions,
                listeners,
                new ServerConfiguration.RateLimit(10, 1.0),
                credentials,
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
                whowasMaxAgeSeconds,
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
    }
}
