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
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Stream;
import net.jircd.core.extension.ExtensionRegistry;
import net.jircd.core.extension.capability.ReplyBudgetCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class ConfigurationLoaderTest {

    @Test
    void whowasAgeDefaultsAndAcceptsTheConfiguredBounds() throws Exception {
        assertThat(load("").whowasMaxAgeSeconds())
                .isEqualTo(ServerConfiguration.DEFAULT_WHOWAS_MAX_AGE_SECONDS);
        assertThat(load("whowasMaxAgeSeconds: 60").whowasMaxAgeSeconds()).isEqualTo(60);
        assertThat(load("whowasMaxAgeSeconds: 604800").whowasMaxAgeSeconds()).isEqualTo(604800);
    }

    @ParameterizedTest
    @ValueSource(strings = {"59", "604801", "true", "wrong"})
    void whowasAgeRejectsOutOfRangeAndWrongTypes(String value) {
        assertThatThrownBy(() -> load("whowasMaxAgeSeconds: " + value))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void whowasAgeReloadAppliesValidValuesAndKeepsCurrentValueAfterRejection() throws Exception {
        Path file = directory.resolve("whowas-age.yaml");
        Files.writeString(file, "whowasMaxAgeSeconds: 60\n");
        ConfigurationLoader loader = loader();
        var initial = loader.load(file);
        var reloader = new ConfigurationReloader(file, loader, new ExtensionRegistry(), initial);

        Files.writeString(file, "whowasMaxAgeSeconds: 120\n");
        assertThat(reloader.reload().whowasMaxAgeSeconds()).isEqualTo(120);
        Files.writeString(file, "whowasMaxAgeSeconds: 59\n");
        assertThatThrownBy(reloader::reload).isInstanceOf(ConfigurationException.class);
        assertThat(reloader.current().whowasMaxAgeSeconds()).isEqualTo(120);
    }

    @TempDir Path directory;

    private static final Set<String> CAPABILITY_IDS =
            Set.of("message-tags", "server-time", "echo-message");
    private static final Set<String> SERVER_EXTENSION_IDS = Set.of("cloak", "admin");
    private static final String CANONICAL_BCRYPT_VECTOR =
            "$2a$05$CCCCCCCCCCCCCCCCCCCCC.E5YPO9kmyuRGyh0XouQYb4YMJKvyOeW";

    private ConfigurationLoader loader() {
        return new ConfigurationLoader(CAPABILITY_IDS, SERVER_EXTENSION_IDS);
    }

    private ServerConfiguration load(String yaml) throws ConfigurationException {
        return loader().load(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void connectionLimitsDefaultWhenUnset() throws Exception {
        assertThat(load("").maxConnections()).isEqualTo(10000);
        assertThat(load("").maxConnectionsPerIp()).isEqualTo(20);
        assertThat(load("").ipv6ConnectionLimitPrefix()).isEqualTo(64);
        assertThat(load("").connectionLimitOverrides()).isEmpty();
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 10000, Integer.MAX_VALUE})
    void connectionLimitsAcceptPositiveIntegers(int value) throws Exception {
        ServerConfiguration config =
                load("maxConnections: " + value + "\nmaxConnectionsPerIp: " + value);
        assertThat(config.maxConnections()).isEqualTo(value);
        assertThat(config.maxConnectionsPerIp()).isEqualTo(value);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"0", "-1", "big", "1.5", "null", "'20'", "true", "2147483648", "[]", "{}"})
    void connectionLimitsRejectInvalidValues(String value) {
        for (String key : java.util.List.of("maxConnections", "maxConnectionsPerIp")) {
            assertThatThrownBy(() -> load(key + ": " + value))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining(key);
        }
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 64, 128})
    void acceptsIpv6ConnectionLimitPrefix(int prefix) throws Exception {
        assertThat(load("ipv6ConnectionLimitPrefix: " + prefix).ipv6ConnectionLimitPrefix())
                .isEqualTo(prefix);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"0", "129", "-1", "null", "true", "1.5", "'64'", "2147483648"})
    void rejectsInvalidIpv6ConnectionLimitPrefix(String value) {
        assertThatThrownBy(() -> load("ipv6ConnectionLimitPrefix: " + value))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("ipv6ConnectionLimitPrefix");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {
                "example.com/24",
                "203.0.113/24",
                "203.0.113.256/24",
                "203.0.113.0",
                "203.0.113.0/33",
                "2001:db8::/129",
                "203.0.113.1/24",
                "2001:db8::1/64",
                "203.0.113.0/-1",
                "203.0.113.0/x",
                "203.0.113.0/24/1",
                "[2001:db8::]/32",
                "fe80::%en0/64",
                "::ffff:203.0.113.0/80"
            })
    void rejectsInvalidConnectionOverrideCidr(String cidr) {
        assertThatThrownBy(() ->
                        load(
                                "connectionLimitOverrides: [{cidr: '"
                                        + cidr
                                        + "', maxConnectionsPerIp: 200}]"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("connectionLimitOverrides[0].cidr");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {
                "null",
                "{}",
                "[null]",
                "[{}]",
                "[{cidr: 12, maxConnectionsPerIp: 1}]",
                "[{cidr: '203.0.113.0/24'}]",
                "[{cidr: '203.0.113.0/24', maxConnectionsPerIp: 0}]",
                "[{cidr: '203.0.113.0/24', maxConnectionsPerIp: -1}]",
                "[{cidr: '203.0.113.0/24', maxConnectionsPerIp: 1.5}]",
                "[{cidr: '203.0.113.0/24', maxConnectionsPerIp: null}]",
                "[{cidr: '203.0.113.0/24', maxConnectionsPerIp: '200'}]"
            })
    void rejectsMalformedConnectionOverrides(String value) {
        assertThatThrownBy(() -> load("connectionLimitOverrides: " + value))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("connectionLimitOverrides");
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource(
            delimiter = ';',
            value = {
                "203.0.113.0/24;203.0.113.0/24",
                "2001:db8::/64;2001:0db8:0:0::/64",
                "203.0.113.0/24;::ffff:203.0.113.0/120"
            })
    void rejectsDuplicateConnectionOverrideRanges(String first, String second) {
        assertThatThrownBy(() ->
                        load(
                                "connectionLimitOverrides: [{cidr: '"
                                        + first
                                        + "', maxConnectionsPerIp: 1}, {cidr: '"
                                        + second
                                        + "', maxConnectionsPerIp: 2}]"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("connectionLimitOverrides[1].cidr")
                .hasMessageContaining("duplicate");
    }

    @Test
    void acceptsIpv4AndIpv6OverridesAndLargeExemptions() throws Exception {
        ServerConfiguration config =
                load(
                        "connectionLimitOverrides: [{cidr: '203.0.113.0/24', maxConnectionsPerIp: 200}, {cidr: '2001:db8::/32', maxConnectionsPerIp: 1000000}]");
        assertThat(config.connectionLimitOverrides()).hasSize(2);
        assertThat(config.connectionLimitOverrides().get(1).maxConnectionsPerIp())
                .isEqualTo(1000000);
    }

    @Test
    void listenerBacklogDefaultsWhenUnset() throws Exception {
        assertThat(load("listeners: [{port: 6667}]").listeners().getFirst().backlog())
                .isEqualTo(1024);
        assertThat(new ServerConfiguration.Listener(6667, false).backlog()).isEqualTo(1024);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 2048, Integer.MAX_VALUE})
    void listenerBacklogAcceptsPositiveIntegers(int value) throws Exception {
        assertThat(
                        load("listeners: [{port: 6667, backlog: " + value + "}]")
                                .listeners()
                                .getFirst()
                                .backlog())
                .isEqualTo(value);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"0", "-1", "big", "1.5", "null", "'1024'", "true", "2147483648", "[]", "{}"})
    void listenerBacklogRejectsInvalidValues(String value) {
        assertThatThrownBy(() -> load("listeners: [{port: 6667, backlog: " + value + "}]"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("listeners[0].backlog must be a positive integer")
                .hasMessageContaining("got:");
    }

    @Test
    void defaultSendqLimitStaysWithinBounds() {
        assertThat(ServerConfiguration.DEFAULT_SENDQ_LIMIT_BYTES)
                .isBetween(
                        ServerConfiguration.MIN_SENDQ_LIMIT_BYTES,
                        ServerConfiguration.SENDQ_LIMIT_CEILING_BYTES);
    }

    @Test
    void sendqLimitDefaultsWhenUnset() throws Exception {
        assertThat(load("").sendqLimitBytes()).isEqualTo(524288);
    }

    @Test
    void registrationTimeoutDefaultsToSixtySeconds() throws Exception {
        assertThat(load("").registrationTimeoutSeconds()).isEqualTo(60);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {1, 30, 3600})
    void registrationTimeoutAcceptsPositiveValues(int value) throws Exception {
        assertThat(load("registrationTimeoutSeconds: " + value).registrationTimeoutSeconds())
                .isEqualTo(value);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"0", "-1", "3601", "soon", "1.5", "null", "'30'"})
    void registrationTimeoutRejectsInvalidValues(String value) {
        assertThatThrownBy(() -> load("registrationTimeoutSeconds: " + value))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("registrationTimeoutSeconds");
    }

    @Test
    void motdAndAdminSettingsAreOptionalAndBlankMeansUnset() throws Exception {
        ServerConfiguration unset = load("adminName: '  '\nmotdPath: ''");

        assertThat(unset.motdPath()).isNull();
        assertThat(unset.adminContact().isEmpty()).isTrue();
    }

    @Test
    void motdAndAdminSettingsAreRead() throws Exception {
        ServerConfiguration configuration =
                load(
                        """
                        motdPath: /etc/jircd/motd.txt
                        adminName: Jane
                        adminLocation: Earth
                        adminEmail: jane@example.org
                        """);

        assertThat(configuration.motdPath()).isEqualTo("/etc/jircd/motd.txt");
        assertThat(configuration.adminContact())
                .isEqualTo(
                        new ServerConfiguration.AdminContact("Jane", "Earth", "jane@example.org"));
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"motdPath", "adminName", "adminLocation", "adminEmail"})
    void motdAndAdminSettingsMustBeStrings(String key) {
        assertThatThrownBy(() -> load(key + ": 42"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining(key);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints = {16384, 524288, 2097152})
    void sendqLimitAcceptsValuesWithinBounds(int value) throws Exception {
        assertThat(load("sendqLimitBytes: " + value).sendqLimitBytes()).isEqualTo(value);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {
                "16383",
                "2097153",
                "0",
                "-1",
                "big",
                "1.5",
                "null",
                "'16384'",
                "true",
                "2147483648"
            })
    void sendqLimitRejectsInvalidValues(String value) {
        assertThatThrownBy(() -> load("sendqLimitBytes: " + value))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("sendqLimitBytes");
    }

    @ParameterizedTest
    @MethodSource("malformedConfigurations")
    void rejectsMalformedConfigurationWithKey(String yaml, String key) {
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining(key);
    }

    @ParameterizedTest
    @MethodSource("secretConfigurations")
    void validationMessagesDoNotExposeSecrets(String yaml, String key, String expectedType) {
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining(key)
                .hasMessageContaining(expectedType)
                .hasMessageNotContaining("987654321");
    }

    static Stream<Arguments> secretConfigurations() {
        return Stream.of(
                Arguments.of(
                        "listeners: [{port: 6667, keystorePassword: 987654321}]",
                        "listeners[0].keystorePassword",
                        "string"),
                Arguments.of(
                        "administratorCredentials: [{username: admin, hashedPassword: 987654321}]",
                        "administratorCredentials[0].hashedPassword",
                        "string"),
                Arguments.of("listeners: {keystorePassword: 987654321}", "listeners", "list"),
                Arguments.of(
                        "listeners: !!set { ? {hashedPassword: 987654321} : null }",
                        "listeners",
                        "list"),
                Arguments.of("!!set { ? {hashedPassword: 987654321} : null }", "root", "mapping"),
                Arguments.of(
                        "listeners: &loop {self: *loop, keystorePassword: 987654321}",
                        "listeners",
                        "list"),
                Arguments.of(
                        "[{administratorCredentials: [{hashedPassword: 987654321}]}]",
                        "root",
                        "mapping"),
                Arguments.of(
                        "listeners: [{port: 6667, keystorePassword: 987654321]", "root", "YAML"));
    }

    @ParameterizedTest
    @MethodSource("nonSecretConfigurations")
    void nonSecretValidationMessagesIncludeValues(String yaml, String key, String value) {
        assertThatThrownBy(() -> load(yaml))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining(key)
                .hasMessageContaining("got: " + value);
    }

    static Stream<Arguments> nonSecretConfigurations() {
        return Stream.of(
                Arguments.of("rateLimit: {bucketSize: -7}", "rateLimit.bucketSize", "-7"),
                Arguments.of(
                        "rateLimit: {refillRatePerSecond: nope}",
                        "rateLimit.refillRatePerSecond",
                        "nope"),
                Arguments.of(
                        "keepAliveFrequencySeconds: 3601", "keepAliveFrequencySeconds", "3601"),
                Arguments.of("listeners: [{port: 65536}]", "listeners[0].port", "65536"),
                Arguments.of(
                        "listeners: [{port: 6667, bindAddress: localhost}]",
                        "listeners[0].bindAddress",
                        "localhost"),
                Arguments.of(
                        "capabilities: {message-tags: nope}", "capabilities.message-tags", "nope"),
                Arguments.of("serverName: 42", "serverName", "42"),
                Arguments.of("whoMaskEnabled: nope", "whoMaskEnabled", "nope"),
                Arguments.of("listeners: nope", "listeners", "nope"),
                Arguments.of("rateLimit: nope", "rateLimit", "nope"),
                Arguments.of("{42: value}", "root", "42"));
    }

    @Test
    void syntaxErrorsIncludeLocationWithoutSourceText() {
        assertThatThrownBy(() ->
                        load(
                                "serverName: irc.example.net\nlisteners:\n  - keystorePassword: [987654321}\n"))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("invalid YAML at line 3, column 33")
                .hasMessageNotContaining("987654321")
                .hasMessageNotContaining("keystorePassword");
    }

    static Stream<Arguments> malformedConfigurations() {
        Stream.Builder<Arguments> cases = Stream.builder();
        for (String root : new String[] {"[]", "42", "true", "hello", "{42: value}"}) {
            cases.add(Arguments.of(root, "root"));
        }
        for (String section : new String[] {"listeners", "administratorCredentials"}) {
            for (String shape :
                    new String[] {"{}", "nope", "42", "[null]", "[nope]", "[{42: value}]"}) {
                cases.add(Arguments.of(section + ": " + shape, section));
            }
        }
        for (String section : new String[] {"rateLimit", "capabilities", "server-extensions"}) {
            for (String shape : new String[] {"[]", "nope", "42", "{42: value}"}) {
                cases.add(Arguments.of(section + ": " + shape, section));
            }
        }
        for (String value : new String[] {"[]", "{}", "42", "true"}) {
            cases.add(Arguments.of("serverName: " + value, "serverName"));
            cases.add(
                    Arguments.of(
                            "administratorCredentials: [{username: "
                                    + value
                                    + ", hashedPassword: '$2b$hash'}]",
                            "administratorCredentials[0].username"));
            cases.add(
                    Arguments.of(
                            "administratorCredentials: [{username: admin, hashedPassword: "
                                    + value
                                    + "}]",
                            "administratorCredentials[0].hashedPassword"));
            for (String field :
                    new String[] {"certPath", "keyPath", "keystorePath", "keystorePassword"}) {
                cases.add(
                        Arguments.of(
                                "listeners: [{port: 6667, " + field + ": " + value + "}]",
                                "listeners[0]." + field));
            }
        }
        for (String value : new String[] {"[]", "{}", "nope", "1", "null", "'true'"}) {
            cases.add(Arguments.of("whoMaskEnabled: " + value, "whoMaskEnabled"));
            cases.add(
                    Arguments.of(
                            "listeners: [{port: 6667, tls: " + value + "}]", "listeners[0].tls"));
        }
        for (String value :
                new String[] {
                    "nope", "null", "[]", "{}", "true", ".nan", ".inf", "-.inf", "0", "-1"
                }) {
            cases.add(
                    Arguments.of(
                            "rateLimit: {refillRatePerSecond: " + value + "}",
                            "rateLimit.refillRatePerSecond"));
        }
        for (String value :
                new String[] {
                    "-1", "65536", "1.5", "'6667'", "null", "[]", "true", "999999999999999999999"
                }) {
            cases.add(Arguments.of("listeners: [{port: " + value + "}]", "listeners[0].port"));
        }
        for (String tls : new String[] {"false", "true"}) {
            cases.add(
                    Arguments.of(
                            "listeners: [{port: 6667}, {port: 6667, tls: " + tls + "}]",
                            "listeners[1].port"));
        }
        for (String value :
                new String[] {
                    "localhost",
                    "irc.example.net",
                    "'256.0.0.1'",
                    "''",
                    "'::1::'",
                    "42",
                    "true",
                    "[]",
                    "{}",
                    // Present but null is not the same as omitted (the wildcard).
                    "null",
                    "~"
                }) {
            cases.add(
                    Arguments.of(
                            "listeners: [{port: 6667, bindAddress: " + value + "}]",
                            "listeners[0].bindAddress"));
        }
        // Same port: equal addresses, or the wildcard on either side (omitted, 0.0.0.0 or ::).
        for (String[] addresses :
                new String[][] {
                    {"127.0.0.1", "127.0.0.1"},
                    {"'::1'", "'::1'"},
                    {"127.0.0.1", "'::ffff:127.0.0.1'"},
                    {null, "127.0.0.1"},
                    {"127.0.0.1", null},
                    {"0.0.0.0", "127.0.0.1"},
                    {"'::1'", "'::'"}
                }) {
            cases.add(
                    Arguments.of(
                            "listeners: ["
                                    + listenerOn(6667, addresses[0])
                                    + ", "
                                    + listenerOn(6667, addresses[1])
                                    + "]",
                            "listeners[1].port"));
        }
        cases.add(
                Arguments.of(
                        "administratorCredentials: [{}]", "administratorCredentials[0].username"));
        cases.add(
                Arguments.of(
                        "administratorCredentials: [{username: admin}]",
                        "administratorCredentials[0].hashedPassword"));
        cases.add(Arguments.of("capabilities: {message-tags: []}", "capabilities.message-tags"));
        cases.add(Arguments.of("server-extensions: {admin: true}", "server-extensions.admin"));
        cases.add(Arguments.of("listeners: [", "root"));
        return cases.build();
    }

    @Test
    void acceptsListenerPortBoundariesAndFiniteRates() throws Exception {
        ServerConfiguration config =
                load(
                        "listeners: [{port: 0}, {port: 0}, {port: 1}, {port: 65535}]\n"
                                + "rateLimit: {bucketSize: 1, refillRatePerSecond: 0.5}");
        assertThat(config.listeners())
                .extracting(ServerConfiguration.Listener::port)
                .containsExactly(0, 0, 1, 65535);
        assertThat(config.rateLimit().refillRatePerSecond()).isEqualTo(0.5);
    }

    @Test
    void bindAddressIsAnOptionalLiteralIpAddress() throws Exception {
        ServerConfiguration config =
                load(
                        "listeners: [{port: 6667}, {port: 6668, bindAddress: 127.0.0.1},"
                                + " {port: 6669, bindAddress: '::1'}]");
        assertThat(config.listeners())
                .extracting(ServerConfiguration.Listener::bindAddress)
                .containsExactly(
                        null, InetAddress.ofLiteral("127.0.0.1"), InetAddress.ofLiteral("::1"));
    }

    @Test
    void samePortOnDifferentSpecificAddressesDoesNotConflict() throws Exception {
        ServerConfiguration config =
                load(
                        "listeners: ["
                                + listenerOn(6667, "127.0.0.1")
                                + ", "
                                + listenerOn(6667, "'::1'")
                                + ", "
                                + listenerOn(0, null)
                                + ", "
                                + listenerOn(0, "127.0.0.1")
                                + ", "
                                + listenerOn(0, "127.0.0.1")
                                + "]");
        assertThat(config.listeners())
                .extracting(ServerConfiguration.Listener::port)
                .containsExactly(6667, 6667, 0, 0, 0);
    }

    private static String listenerOn(int port, String bindAddress) {
        return "{port: "
                + port
                + (bindAddress == null ? "" : ", bindAddress: " + bindAddress)
                + "}";
    }

    @Test
    void loadsDefaultsWhenEmpty() throws Exception {
        ServerConfiguration config = load("{}");
        assertThat(config.nicknameMaxLength()).isEqualTo(9);
        assertThat(config.channelNameMaxLength()).isEqualTo(50);
        assertThat(config.topicMaxLength()).isEqualTo(390);
        assertThat(config.maxModesPerCommand()).isEqualTo(6);
        assertThat(config.operFailureThreshold()).isEqualTo(5);
        assertThat(config.whoMaskEnabled()).isTrue();
    }

    @Test
    void unknownExtensionIdIsRejected() {
        assertThatThrownBy(() -> load("capabilities:\n  nonexistent: enabled\n"))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void sectionKindMismatchIsRejected() {
        assertThatThrownBy(() -> load("capabilities:\n  cloak: enabled\n"))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> load("server-extensions:\n  message-tags: enabled\n"))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void malformedListenerIsRejected() {
        assertThatThrownBy(() -> load("listeners:\n  - tls: false\n"))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void malformedRateLimitIsRejected() {
        assertThatThrownBy(() -> load("rateLimit:\n  bucketSize: -1\n"))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void dotFreeServerNameIsRejected() {
        assertThatThrownBy(() -> load("serverName: localhost\n"))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void outOfRangeLengthValuesAreRejected() {
        assertThatThrownBy(() -> load("nicknameMaxLength: 0\n"))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> load("channelNameMaxLength: 401\n"))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> load("topicMaxLength: -5\n"))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void outOfRangeOperFailureThresholdIsRejected() {
        assertThatThrownBy(() -> load("operFailureThreshold: 0\n"))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> load("operFailureThreshold: 21\n"))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void validKeepAliveFrequencyParsesCleanly() throws Exception {
        ServerConfiguration config = load("keepAliveFrequencySeconds: 60\n");
        assertThat(config.keepAliveFrequencySeconds()).isEqualTo(60);
    }

    @Test
    void keepAliveFrequencyDefaultsWhenUnset() throws Exception {
        ServerConfiguration config = load("");
        assertThat(config.keepAliveFrequencySeconds())
                .isEqualTo(ServerConfiguration.DEFAULT_KEEP_ALIVE_FREQUENCY_SECONDS);
    }

    @Test
    void outOfRangeKeepAliveFrequencyIsRejected() {
        assertThatThrownBy(() -> load("keepAliveFrequencySeconds: 0\n"))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> load("keepAliveFrequencySeconds: -5\n"))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() -> load("keepAliveFrequencySeconds: 3601\n"))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void plainTextCredentialIsRejected() {
        assertThatThrownBy(() ->
                        load(
                                "administratorCredentials:\n  - username: root\n    hashedPassword: hunter2\n"))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void unsupportedArgon2VariantIsRejected() {
        assertThatThrownBy(() ->
                        load(
                                """
                                administratorCredentials:
                                  - username: root
                                    hashedPassword: "$argon2i$v=19$m=65536,t=3,p=4$c2FsdHNhbHQ$aGFzaA"
                                """))
                .isInstanceOf(ConfigurationException.class);
        assertThatThrownBy(() ->
                        load(
                                """
                                administratorCredentials:
                                  - username: root
                                    hashedPassword: "$argon2d$v=19$m=65536,t=3,p=4$c2FsdHNhbHQ$aGFzaA"
                                """))
                .isInstanceOf(ConfigurationException.class);
    }

    @Test
    void argon2idCredentialParsesCleanly() throws Exception {
        ServerConfiguration config =
                load(
                        """
                        administratorCredentials:
                          - username: root
                            hashedPassword: "$argon2id$v=19$m=65536,t=3,p=4$c2FsdHNhbHQ$aGFzaA"
                        """);
        assertThat(config.administratorCredentials()).hasSize(1);
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {
                "$2b$03$CCCCCCCCCCCCCCCCCCCCC.E5YPO9kmyuRGyh0XouQYb4YMJKvyOeW",
                "$2b$17$CCCCCCCCCCCCCCCCCCCCC.E5YPO9kmyuRGyh0XouQYb4YMJKvyOeW",
                "$2b$xx$CCCCCCCCCCCCCCCCCCCCC.E5YPO9kmyuRGyh0XouQYb4YMJKvyOeW",
                "$2b$05$short",
                "$2b$05$CCCCCCCCCCCCCCCCCCCCC.E5YPO9kmyuRGyh0XouQYb4YMJKvyO!W",
                "$argon2id$v=19$m=8,t=1,p=0$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=136,t=1,p=17$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=08,t=1,p=1$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=8,t=01,p=1$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=8,t=1,p=01$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=8,t=0,p=1$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=8,t=11,p=1$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=1048577,t=1,p=1$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=7,t=1,p=1$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=1024,t=1$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=8,t=1,p=1,x=2$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=18$m=8,t=1,p=1$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$m=8,t=1,p=1$c2FsdHNhbHQ$aGFzaA",
                "$argon2id$v=19$m=8,t=1,p=1$!$aGFzaA",
                "$argon2id$v=19$m=8,t=1,p=1$c2FsdHNhbHQ$!",
                "$argon2id$v=19$m=8,t=1,p=1$AAAAAAAAAAB$AAAAAA"
            })
    void rejectsMalformedOrOutOfBoundsCredentialHashes(String hash) {
        assertThatThrownBy(() -> load(credentialYaml(hash)))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("administratorCredentials.root.hashedPassword")
                .hasMessageNotContaining(hash);
    }

    @Test
    void acceptsBcryptCostsWithinSupportedBounds() throws Exception {
        String vector = "$2a$05$CCCCCCCCCCCCCCCCCCCCC.E5YPO9kmyuRGyh0XouQYb4YMJKvyOeW";
        for (int cost : new int[] {4, 12, 16}) {
            assertThat(
                            load(credentialYaml(
                                            "$2b$"
                                                    + String.format(Locale.ROOT, "%02d", cost)
                                                    + "$"
                                                    + vector.substring(7)))
                                    .administratorCredentials())
                    .hasSize(1);
        }
    }

    @Test
    void acceptsCanonicalBcryptPayload() throws Exception {
        assertThat(load(credentialYaml(CANONICAL_BCRYPT_VECTOR)).administratorCredentials())
                .hasSize(1);
    }

    @ParameterizedTest(name = "rejects noncanonical bcrypt payload: {0}")
    @MethodSource("nonCanonicalBcryptPayloads")
    void rejectsNonCanonicalBcryptTrailingBits(
            String caseName, int payloadIndex, char replacement) {
        String hash = withBcryptPayloadCharacter(payloadIndex, replacement);
        String yaml = credentialYaml(hash);
        assertThatThrownBy(() -> load(yaml))
                .as(caseName)
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining(
                        "bcrypt payload must use canonical bcrypt-base64 trailing bits")
                .hasMessageNotContaining(hash);
    }

    static Stream<Arguments> nonCanonicalBcryptPayloads() {
        return Stream.of(
                Arguments.of("salt low unused bit", 21, '/'),
                Arguments.of("digest low unused bit", 52, 'X'),
                Arguments.of("salt higher unused bit", 21, 'A'),
                Arguments.of("digest second unused bit", 52, 'A'));
    }

    @Test
    void acceptsSaltTailWithFirstUsedBitSet() throws Exception {
        String hash = withBcryptPayloadCharacter(21, 'O');
        assertThat(load(credentialYaml(hash)).administratorCredentials()).hasSize(1);
    }

    @Test
    void acceptsArgon2idAtSupportedBoundsWithoutAllocatingFunction() throws Exception {
        var permissiveHeap =
                new ConfigurationLoader(
                        CAPABILITY_IDS,
                        SERVER_EXTENSION_IDS,
                        ReplyBudgetCatalog::empty,
                        8L * 1024 * 1024 * 1024);
        for (String hash :
                new String[] {
                    "$argon2id$v=19$m=8,t=1,p=1$c2FsdHNhbHQ$aGFzaA",
                    "$argon2id$v=19$m=1048576,t=10,p=16$"
                            + Base64.getEncoder().withoutPadding().encodeToString(new byte[64])
                            + "$"
                            + Base64.getEncoder().withoutPadding().encodeToString(new byte[64])
                }) {
            assertThat(
                            permissiveHeap
                                    .load(
                                            new ByteArrayInputStream(
                                                    credentialYaml(hash)
                                                            .getBytes(StandardCharsets.UTF_8)))
                                    .administratorCredentials())
                    .hasSize(1);
        }
    }

    @Test
    void argonMemoryBudgetCountsDistinctParameterSetsAcrossLoads() throws Exception {
        var budgeted =
                new ConfigurationLoader(
                        CAPABILITY_IDS,
                        SERVER_EXTENSION_IDS,
                        ReplyBudgetCatalog::empty,
                        40L * 1024 * 1024);
        String first = "$argon2id$v=19$m=8192,t=1,p=1$c2FsdHNhbHQ$aGFzaA";
        String second = "$argon2id$v=19$m=8192,t=2,p=1$c2FsdHNhbHQ$aGFzaA";
        assertThat(
                        budgeted.load(
                                new ByteArrayInputStream(
                                        credentialYaml(first).getBytes(StandardCharsets.UTF_8))))
                .isNotNull();
        assertThatThrownBy(() ->
                        budgeted.load(
                                new ByteArrayInputStream(
                                        credentialYaml(second).getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("administratorCredentials")
                .hasMessageContaining("20971520")
                .hasMessageNotContaining(second);
    }

    @Test
    void argonMemoryBudgetAcceptsWorkingSetUnderHalfHeap() throws Exception {
        var budgeted =
                new ConfigurationLoader(
                        CAPABILITY_IDS,
                        SERVER_EXTENSION_IDS,
                        ReplyBudgetCatalog::empty,
                        64L * 1024 * 1024);
        String hash = "$argon2id$v=19$m=8192,t=1,p=1$c2FsdHNhbHQ$aGFzaA";
        assertThat(
                        budgeted.load(
                                new ByteArrayInputStream(
                                        credentialYaml(hash).getBytes(StandardCharsets.UTF_8))))
                .isNotNull();
    }

    @Test
    void argonMemoryBudgetRejectsOversizedStartupAndReloadWithoutChangingCurrentConfig()
            throws Exception {
        var budgeted =
                new ConfigurationLoader(
                        CAPABILITY_IDS,
                        SERVER_EXTENSION_IDS,
                        ReplyBudgetCatalog::empty,
                        40L * 1024 * 1024);
        String first = "$argon2id$v=19$m=8192,t=1,p=1$c2FsdHNhbHQ$aGFzaA";
        String second = "$argon2id$v=19$m=8192,t=2,p=1$c2FsdHNhbHQ$aGFzaA";
        String oversized =
                "administratorCredentials:\n  - username: a\n    hashedPassword: '"
                        + first
                        + "'\n  - username: b\n    hashedPassword: '"
                        + second
                        + "'\n";
        assertThatThrownBy(() ->
                        budgeted.load(
                                new ByteArrayInputStream(
                                        oversized.getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(ConfigurationException.class);

        Path file = directory.resolve("server.yaml");
        Files.writeString(file, credentialYaml(first));
        var initial = budgeted.load(file);
        var reloader = new ConfigurationReloader(file, budgeted, new ExtensionRegistry(), initial);
        Files.writeString(file, credentialYaml(second));
        assertThatThrownBy(reloader::reload).isInstanceOf(ConfigurationException.class);
        assertThat(reloader.current()).isSameAs(initial);
    }

    @Test
    void rejectedReloadDoesNotRetainArgonParametersInHeapBudget() throws Exception {
        var budgeted =
                new ConfigurationLoader(
                        CAPABILITY_IDS,
                        SERVER_EXTENSION_IDS,
                        ReplyBudgetCatalog::empty,
                        40L * 1024 * 1024);
        Path file = directory.resolve("server.yaml");
        Files.writeString(file, "{}");
        var initial = budgeted.load(file);
        var reloader = new ConfigurationReloader(file, budgeted, new ExtensionRegistry(), initial);

        String rejectedHash = "$argon2id$v=19$m=8192,t=1,p=1$c2FsdHNhbHQ$aGFzaA";
        Files.writeString(file, "maxConnections: 0\n" + credentialYaml(rejectedHash));
        assertThatThrownBy(reloader::reload).isInstanceOf(ConfigurationException.class);
        assertThat(reloader.current()).isSameAs(initial);

        String acceptedHash = "$argon2id$v=19$m=8192,t=2,p=1$c2FsdHNhbHQ$aGFzaA";
        Files.writeString(file, credentialYaml(acceptedHash));
        assertThat(reloader.reload().administratorCredentials())
                .extracting(ServerConfiguration.AdministratorCredential::hashedPassword)
                .containsExactly(acceptedHash);
    }

    @Test
    void acceptsSaltAndDigestLengthBoundsAndRejectsValuesOutsideThem() throws Exception {
        for (int length : new int[] {8, 64}) {
            String encoded = Base64.getEncoder().withoutPadding().encodeToString(new byte[length]);
            String hash = "$argon2id$v=19$m=8,t=1,p=1$" + encoded + "$" + encoded;
            assertThat(load(credentialYaml(hash)).administratorCredentials()).hasSize(1);
        }

        for (int saltLength : new int[] {7, 65}) {
            String salt = Base64.getEncoder().withoutPadding().encodeToString(new byte[saltLength]);
            String hash = "$argon2id$v=19$m=8,t=1,p=1$" + salt + "$" + "aGFzaA";
            assertThatThrownBy(() -> load(credentialYaml(hash)))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining(
                            "Argon2id salt must be unpadded base64 encoding 8 to 64 bytes")
                    .hasMessageNotContaining(hash);
        }

        for (int digestLength : new int[] {3, 65}) {
            String digest =
                    Base64.getEncoder().withoutPadding().encodeToString(new byte[digestLength]);
            String hash = "$argon2id$v=19$m=8,t=1,p=1$c2FsdHNhbHQ$" + digest;
            assertThatThrownBy(() -> load(credentialYaml(hash)))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining(
                            "Argon2id digest must be unpadded base64 encoding 4 to 64 bytes")
                    .hasMessageNotContaining(hash);
        }

        for (String salt : new String[] {"A".repeat(10), "A".repeat(87)}) {
            String hash = "$argon2id$v=19$m=8,t=1,p=1$" + salt + "$aGFzaA";
            assertThatThrownBy(() -> load(credentialYaml(hash)))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("Argon2id salt must be unpadded base64 encoding");
        }
        for (String digest : new String[] {"A".repeat(5), "A".repeat(87)}) {
            String hash = "$argon2id$v=19$m=8,t=1,p=1$c2FsdHNhbHQ$" + digest;
            assertThatThrownBy(() -> load(credentialYaml(hash)))
                    .isInstanceOf(ConfigurationException.class)
                    .hasMessageContaining("Argon2id digest must be unpadded base64 encoding");
        }
    }

    @Test
    void credentialErrorsNameTheUsernameAndRejectedParameterWithoutTheHash() {
        String expensiveBcrypt = "$2b$17$CCCCCCCCCCCCCCCCCCCCC.E5YPO9kmyuRGyh0XouQYb4YMJKvyOeW";
        assertThatThrownBy(() -> load(credentialYaml(expensiveBcrypt)))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("administratorCredentials.root.hashedPassword")
                .hasMessageContaining("bcrypt cost must be between 4 and 16")
                .hasMessageNotContaining(expensiveBcrypt);

        String invalidParallelism = "$argon2id$v=19$m=8,t=1,p=0$c2FsdHNhbHQ$aGFzaA";
        assertThatThrownBy(() -> load(credentialYaml(invalidParallelism)))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("administratorCredentials.root.hashedPassword")
                .hasMessageContaining("Argon2id p must be between 1 and 16")
                .hasMessageNotContaining(invalidParallelism);
    }

    private static String credentialYaml(String hash) {
        return "administratorCredentials:\n  - username: root\n    hashedPassword: \""
                + hash
                + "\"\n";
    }

    private static String withBcryptPayloadCharacter(int payloadIndex, char character) {
        int hashIndex = 7 + payloadIndex;
        return CANONICAL_BCRYPT_VECTOR.substring(0, hashIndex)
                + character
                + CANONICAL_BCRYPT_VECTOR.substring(hashIndex + 1);
    }

    @Test
    void validConfigurationParsesCleanly() throws Exception {
        String yaml =
                """
                serverName: irc.example.net
                nicknameMaxLength: 5
                listeners:
                  - port: 6667
                    tls: false
                capabilities:
                  message-tags: enabled
                server-extensions:
                  admin: enabled
                administratorCredentials:
                  - username: root-admin
                    hashedPassword: "$2b$10$CCCCCCCCCCCCCCCCCCCCC.E5YPO9kmyuRGyh0XouQYb4YMJKvyOeW"
                """;
        ServerConfiguration config = load(yaml);
        assertThat(config.serverName()).isEqualTo("irc.example.net");
        assertThat(config.nicknameMaxLength()).isEqualTo(5);
        assertThat(config.listeners())
                .containsExactly(new ServerConfiguration.Listener(6667, false));
        assertThat(config.capabilityStates()).containsEntry("message-tags", true);
        assertThat(config.serverExtensionStates()).containsEntry("admin", true);
        assertThat(config.administratorCredentials()).hasSize(1);
    }

    @Test
    void operSecuritySettingsAreValidated() throws Exception {
        var defaults = load("{}");
        assertThat(defaults.operLockoutSeconds()).isEqualTo(300);
        assertThat(defaults.operRequireTls()).isFalse();
        var configured = load("operLockoutSeconds: 60\noperRequireTls: true\n");
        assertThat(configured.operLockoutSeconds()).isEqualTo(60);
        assertThat(configured.operRequireTls()).isTrue();
        for (String value : new String[] {"0", "-1", "86401", "1.5", "wrong"}) {
            assertThatThrownBy(() -> load("operLockoutSeconds: " + value))
                    .isInstanceOf(ConfigurationException.class);
        }
        assertThatThrownBy(() -> load("operRequireTls: wrong"))
                .isInstanceOf(ConfigurationException.class);
    }
}
