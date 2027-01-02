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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import net.jircd.core.extension.capability.ReplyBudgetCatalog;
import net.jircd.protocol.MessageSerializer;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.MarkedYAMLException;
import org.yaml.snakeyaml.error.YAMLException;

/**
 * Loads and validates the YAML Server Configuration file (contracts/server-configuration.md),
 * rejecting any invalid value with a specific, actionable error naming the offending key (FR-012,
 * SC-008) — never a partially-applied result.
 */
public final class ConfigurationLoader {

    private record ParsedCredentials(
            List<ServerConfiguration.AdministratorCredential> credentials,
            Set<AdministratorCredentialHash.Argon2Parameters> parameterSets) {}

    private static final String WHO_MASK_ENABLED_KEY = "whoMaskEnabled";
    private static final String OPER_REQUIRE_TLS_KEY = "operRequireTls";
    private static final String SHORTEST_SERVER_NAME = ".";

    private final Set<String> knownCapabilityIds;
    private final Set<String> knownServerExtensionIds;
    private final Supplier<ReplyBudgetCatalog> discoveredReplyCatalog;
    private final long maxHeapBytes;
    private final Overrides overrides;
    private final Set<AdministratorCredentialHash.Argon2Parameters> seenArgon2Parameters =
            new HashSet<>();

    public ConfigurationLoader(
            Set<String> knownCapabilityIds, Set<String> knownServerExtensionIds) {
        this(knownCapabilityIds, knownServerExtensionIds, ReplyBudgetCatalog::empty);
    }

    /**
     * {@code discoveredReplyCatalog} supplies the reply decorations every installed provider could
     * apply, so startup and reload reserve them whether or not the provider is enabled now.
     */
    public ConfigurationLoader(
            Set<String> knownCapabilityIds,
            Set<String> knownServerExtensionIds,
            Supplier<ReplyBudgetCatalog> discoveredReplyCatalog) {
        this(knownCapabilityIds, knownServerExtensionIds, discoveredReplyCatalog, Overrides.NONE);
    }

    /**
     * As {@link #ConfigurationLoader(Set, Set, Supplier)}, applying {@code overrides} to whatever
     * is loaded, so that startup and every reload see them (spec 019 FR-013).
     */
    public ConfigurationLoader(
            Set<String> knownCapabilityIds,
            Set<String> knownServerExtensionIds,
            Supplier<ReplyBudgetCatalog> discoveredReplyCatalog,
            Overrides overrides) {
        this(
                knownCapabilityIds,
                knownServerExtensionIds,
                discoveredReplyCatalog,
                overrides,
                Runtime.getRuntime().maxMemory());
    }

    ConfigurationLoader(
            Set<String> knownCapabilityIds,
            Set<String> knownServerExtensionIds,
            Supplier<ReplyBudgetCatalog> discoveredReplyCatalog,
            long maxHeapBytes) {
        this(
                knownCapabilityIds,
                knownServerExtensionIds,
                discoveredReplyCatalog,
                Overrides.NONE,
                maxHeapBytes);
    }

    private ConfigurationLoader(
            Set<String> knownCapabilityIds,
            Set<String> knownServerExtensionIds,
            Supplier<ReplyBudgetCatalog> discoveredReplyCatalog,
            Overrides overrides,
            long maxHeapBytes) {
        this.knownCapabilityIds = knownCapabilityIds;
        this.knownServerExtensionIds = knownServerExtensionIds;
        this.discoveredReplyCatalog = discoveredReplyCatalog;
        this.overrides = overrides;
        this.maxHeapBytes = maxHeapBytes;
    }

    /**
     * Checks the reply budgets against the running server prefix and the widths of every installed
     * provider. Startup, reload and runtime enable all use this same bound arithmetic.
     */
    public void checkReplyBudgets(
            String serverName, int nicknameMaxLength, int channelNameMaxLength)
            throws ConfigurationException {
        validateReplyBudgets(
                serverName, nicknameMaxLength, channelNameMaxLength, discoveredReplyCatalog.get());
    }

    /**
     * Reads and validates the configuration file at {@code configPath}. A missing file and one this
     * process may not read are reported apart, by path (spec 016 FR-010): in a container the second
     * usually means the file is not readable by the image's user.
     */
    public ServerConfiguration load(Path configPath) throws ConfigurationException, IOException {
        InputStream in;
        try {
            in = Files.newInputStream(configPath);
        } catch (NoSuchFileException _) {
            throw new ConfigurationException(ConfigurationException.NOT_FOUND + configPath);
        } catch (AccessDeniedException _) {
            throw new ConfigurationException(ConfigurationException.NOT_READABLE + configPath);
        } catch (IOException e) {
            throw couldNotRead(configPath, e);
        }
        byte[] content;
        try (in) {
            // Read here so an I/O failure is told apart from invalid YAML, which wraps it.
            content = in.readAllBytes();
        } catch (IOException e) {
            throw couldNotRead(configPath, e);
        }
        return load(new ByteArrayInputStream(content), configPath);
    }

    private static ConfigurationException couldNotRead(Path configPath, IOException cause) {
        ConfigurationException e =
                new ConfigurationException(ConfigurationException.COULD_NOT_READ + configPath);
        e.initCause(cause);
        return e;
    }

    /** A loaded configuration, and whether it was read from a file or is the built-in defaults. */
    public record Loaded(ServerConfiguration configuration, boolean fromFile) {}

    /**
     * Loads the configuration of {@code source}: the built-in defaults when its file is absent and
     * it allows that, otherwise the file, as {@link #load(Path)} does. A file that disappears after
     * it was found present is refused as not found.
     */
    public Loaded load(ConfigurationSource source) throws ConfigurationException, IOException {
        if (source.isAbsent()) {
            return new Loaded(load(InputStream.nullInputStream(), source.path()), false);
        }
        return new Loaded(load(source.path()), true);
    }

    public ServerConfiguration load(InputStream yamlInput) throws ConfigurationException {
        return load(yamlInput, null);
    }

    private synchronized ServerConfiguration load(InputStream yamlInput, Path configPath)
            throws ConfigurationException {
        Object rootObj;
        try {
            rootObj = new Yaml().load(yamlInput);
        } catch (YAMLException e) {
            String location = "";
            if (e instanceof MarkedYAMLException marked && marked.getProblemMark() != null) {
                var mark = marked.getProblemMark();
                location =
                        " at line " + (mark.getLine() + 1) + ", column " + (mark.getColumn() + 1);
            }
            throw new ConfigurationException("root contains invalid YAML" + location);
        }
        Map<String, Object> root = rootObj == null ? Map.of() : asMap(rootObj, "root");

        String serverName = asString(root.get("serverName"), "serverName");
        if (serverName != null && !serverName.contains(".")) {
            throw new ConfigurationException("serverName must contain a '.': " + serverName);
        }

        int nicknameMaxLength =
                positiveIntWithinCeiling(
                        root,
                        "nicknameMaxLength",
                        ServerConfiguration.DEFAULT_NICKNAME_MAX_LENGTH,
                        ServerConfiguration.LENGTH_CEILING);
        int channelNameMaxLength =
                positiveIntWithinCeiling(
                        root,
                        "channelNameMaxLength",
                        ServerConfiguration.DEFAULT_CHANNEL_NAME_MAX_LENGTH,
                        ServerConfiguration.LENGTH_CEILING);
        serverName = effectiveServerName(serverName, nicknameMaxLength, channelNameMaxLength);

        int topicMaxLength =
                positiveIntWithinCeiling(
                        root,
                        "topicMaxLength",
                        ServerConfiguration.DEFAULT_TOPIC_MAX_LENGTH,
                        ServerConfiguration.LENGTH_CEILING);
        int maxModesPerCommand =
                positiveIntWithinCeiling(
                        root,
                        "maxModesPerCommand",
                        ServerConfiguration.DEFAULT_MAX_MODES_PER_COMMAND,
                        ServerConfiguration.MAX_MODES_CEILING);
        int operFailureThreshold =
                positiveIntWithinCeiling(
                        root,
                        "operFailureThreshold",
                        ServerConfiguration.DEFAULT_OPER_FAILURE_THRESHOLD,
                        ServerConfiguration.OPER_FAILURE_THRESHOLD_CEILING);
        int whowasHistorySize =
                positiveIntWithinCeiling(
                        root,
                        "whowasHistorySize",
                        ServerConfiguration.DEFAULT_WHOWAS_HISTORY_SIZE,
                        ServerConfiguration.WHOWAS_HISTORY_SIZE_CEILING);
        int whowasMaxAgeSeconds =
                intWithinBounds(
                        root,
                        "whowasMaxAgeSeconds",
                        ServerConfiguration.DEFAULT_WHOWAS_MAX_AGE_SECONDS,
                        ServerConfiguration.WHOWAS_MAX_AGE_SECONDS_FLOOR,
                        ServerConfiguration.WHOWAS_MAX_AGE_SECONDS_CEILING);
        int keepAliveFrequencySeconds =
                positiveIntWithinCeiling(
                        root,
                        "keepAliveFrequencySeconds",
                        ServerConfiguration.DEFAULT_KEEP_ALIVE_FREQUENCY_SECONDS,
                        ServerConfiguration.KEEP_ALIVE_FREQUENCY_CEILING_SECONDS);

        int sendqLimitBytes =
                intWithinBounds(
                        root,
                        "sendqLimitBytes",
                        ServerConfiguration.DEFAULT_SENDQ_LIMIT_BYTES,
                        ServerConfiguration.MIN_SENDQ_LIMIT_BYTES,
                        ServerConfiguration.SENDQ_LIMIT_CEILING_BYTES);

        boolean whoMaskEnabled =
                !root.containsKey(WHO_MASK_ENABLED_KEY)
                        || asBoolean(root.get(WHO_MASK_ENABLED_KEY), WHO_MASK_ENABLED_KEY);

        List<ServerConfiguration.Listener> listeners =
                effectiveListeners(parseListeners(root.get("listeners")));

        ServerConfiguration.RateLimit rateLimit = parseRateLimit(root.get("rateLimit"));

        Map<String, Boolean> capabilityStates =
                parseExtensionStates(
                        root.get("capabilities"),
                        knownCapabilityIds,
                        knownServerExtensionIds,
                        "capabilities");
        Map<String, Boolean> serverExtensionStates =
                parseExtensionStates(
                        root.get("server-extensions"),
                        knownServerExtensionIds,
                        knownCapabilityIds,
                        "server-extensions");

        ParsedCredentials parsedCredentials =
                parseCredentials(root.get("administratorCredentials"));

        ServerConfiguration configuration =
                new ServerConfiguration(
                        capabilityStates,
                        serverExtensionStates,
                        listeners,
                        rateLimit,
                        parsedCredentials.credentials(),
                        serverName,
                        nicknameMaxLength,
                        channelNameMaxLength,
                        topicMaxLength,
                        whoMaskEnabled,
                        maxModesPerCommand,
                        operFailureThreshold,
                        positiveIntWithinCeiling(
                                root,
                                "operLockoutSeconds",
                                ServerConfiguration.DEFAULT_OPER_LOCKOUT_SECONDS,
                                ServerConfiguration.OPER_LOCKOUT_SECONDS_CEILING),
                        root.containsKey(OPER_REQUIRE_TLS_KEY)
                                && asBoolean(root.get(OPER_REQUIRE_TLS_KEY), OPER_REQUIRE_TLS_KEY),
                        whowasHistorySize,
                        whowasMaxAgeSeconds,
                        keepAliveFrequencySeconds,
                        sendqLimitBytes,
                        positiveIntWithinCeiling(
                                root,
                                "maxConnections",
                                ServerConfiguration.DEFAULT_MAX_CONNECTIONS,
                                Integer.MAX_VALUE),
                        positiveIntWithinCeiling(
                                root,
                                "maxConnectionsPerIp",
                                ServerConfiguration.DEFAULT_MAX_CONNECTIONS_PER_IP,
                                Integer.MAX_VALUE),
                        positiveIntWithinCeiling(
                                root,
                                "ipv6ConnectionLimitPrefix",
                                ServerConfiguration.DEFAULT_IPV6_CONNECTION_LIMIT_PREFIX,
                                128),
                        parseConnectionLimitOverrides(root),
                        positiveIntWithinCeiling(
                                root,
                                "registrationTimeoutSeconds",
                                ServerConfiguration.DEFAULT_REGISTRATION_TIMEOUT_SECONDS,
                                ServerConfiguration.REGISTRATION_TIMEOUT_CEILING_SECONDS),
                        optionalText(root, "motdPath"),
                        optionalText(root, "adminName"),
                        optionalText(root, "adminLocation"),
                        optionalText(root, "adminEmail"),
                        LoggingSection.parse(root, configPath));
        seenArgon2Parameters.addAll(parsedCredentials.parameterSets());
        return configuration;
    }

    /**
     * The server name to run with, checked against the reply budgets. The file's own name is
     * checked even when the environment overrides it (spec 019): an invalid file stays refused.
     */
    private String effectiveServerName(
            String configured, int nicknameMaxLength, int channelNameMaxLength)
            throws ConfigurationException {
        String overriding = overrides.serverName();
        if (overriding == null) {
            String name = resolveServerName(configured);
            checkReplyBudgets(name, nicknameMaxLength, channelNameMaxLength);
            return name;
        }
        if (configured != null) {
            checkReplyBudgets(configured, nicknameMaxLength, channelNameMaxLength);
        }
        try {
            checkReplyBudgets(overriding, nicknameMaxLength, channelNameMaxLength);
        } catch (ConfigurationException e) {
            // Lengths that not even the shortest name fits are not the variable's doing.
            checkReplyBudgets(SHORTEST_SERVER_NAME, nicknameMaxLength, channelNameMaxLength);
            throw Overrides.refusedServerName(
                    "is too long for the reply limits: " + e.getMessage());
        }
        return overriding;
    }

    /** The file's listeners, or the one the port variable asks for when it defines none. */
    private List<ServerConfiguration.Listener> effectiveListeners(
            List<ServerConfiguration.Listener> configured) throws ConfigurationException {
        Integer port = overrides.listenPort();
        if (port == null) {
            return configured;
        }
        if (!configured.isEmpty()) {
            throw Overrides.refusedListenPort(
                    "cannot be used when the configuration file defines listeners");
        }
        return List.of(new ServerConfiguration.Listener(port, false));
    }

    /** An optional string setting; absent, null or blank all mean "not configured". */
    private static String optionalText(Map<String, Object> root, String key)
            throws ConfigurationException {
        String value = asString(root.get(key), key);
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static List<ConnectionLimitPolicy.AddressOverride> parseConnectionLimitOverrides(
            Map<String, Object> root) throws ConfigurationException {
        String key = "connectionLimitOverrides";
        if (!root.containsKey(key)) return List.of();
        List<?> entries = asList(root.get(key), key);
        List<ConnectionLimitPolicy.AddressOverride> result = new ArrayList<>();
        Set<ConnectionLimitPolicy.Cidr> ranges = new HashSet<>();
        for (int i = 0; i < entries.size(); i++) {
            String path = key + "[" + i + "]";
            Map<String, Object> entry = asMap(entries.get(i), path);
            String rawCidr = requiredString(entry.get("cidr"), path + ".cidr");
            ConnectionLimitPolicy.Cidr cidr;
            try {
                cidr = ConnectionLimitPolicy.Cidr.parse(rawCidr);
            } catch (IllegalArgumentException invalid) {
                throw new ConfigurationException(
                        path + ".cidr is invalid: " + invalid.getMessage());
            }
            if (!ranges.add(cidr)) {
                throw new ConfigurationException(path + ".cidr is a duplicate range: " + cidr);
            }
            Object rawLimit = entry.get("maxConnectionsPerIp");
            if (!(rawLimit instanceof Integer limit) || limit <= 0) {
                throw new ConfigurationException(
                        path
                                + ".maxConnectionsPerIp must be a positive integer, got: "
                                + redactSecrets(rawLimit));
            }
            result.add(new ConnectionLimitPolicy.AddressOverride(cidr, limit));
        }
        return List.copyOf(result);
    }

    /**
     * Checks the NAMES replies, then every reply that embeds a hostmask, against the running server
     * prefix. Startup and reload both come through here.
     */
    static void validateReplyBudgets(
            String serverName, int nicknameMaxLength, int channelNameMaxLength)
            throws ConfigurationException {
        validateReplyBudgets(
                serverName, nicknameMaxLength, channelNameMaxLength, ReplyBudgetCatalog.empty());
    }

    static void validateReplyBudgets(
            String serverName,
            int nicknameMaxLength,
            int channelNameMaxLength,
            ReplyBudgetCatalog catalog)
            throws ConfigurationException {
        try {
            validateNamesBudget(serverName, nicknameMaxLength, channelNameMaxLength, catalog);
            validateHostmaskBudget(serverName, nicknameMaxLength, channelNameMaxLength, catalog);
        } catch (IllegalArgumentException e) {
            // A provider's reply bound that fails or leaves 0..512 at these limits.
            throw new ConfigurationException(
                    "A provider reply bound is invalid for the configured serverName, nicknameMaxLength and"
                            + " channelNameMaxLength: "
                            + e.getMessage());
        }
    }

    /**
     * Checks that the worst-case nick!user@host reply fits 512 bytes: the longest ident and
     * presented host the server can produce, with the configured server name, nickname and channel
     * limits.
     */
    static void validateHostmaskBudget(
            String serverName, int nicknameMaxLength, int channelNameMaxLength)
            throws ConfigurationException {
        validateHostmaskBudget(
                serverName, nicknameMaxLength, channelNameMaxLength, ReplyBudgetCatalog.empty());
    }

    static void validateHostmaskBudget(
            String serverName,
            int nicknameMaxLength,
            int channelNameMaxLength,
            ReplyBudgetCatalog catalog)
            throws ConfigurationException {
        int serverBytes = MessageSerializer.utf8Bytes(serverName);
        Map<String, Integer> worst =
                HostmaskReplyBudget.worstCaseBytes(
                        serverBytes, nicknameMaxLength, channelNameMaxLength, catalog);
        int maximum = MessageSerializer.MAX_COMMAND_BYTES;
        if (worst.values().stream().noneMatch(bytes -> bytes > maximum)) {
            return;
        }
        StringBuilder sizes = new StringBuilder();
        worst.forEach((reply, bytes) -> {
            if (!sizes.isEmpty()) {
                sizes.append(", ");
            }
            sizes.append(reply).append('=').append(bytes);
        });
        throw new ConfigurationException(
                "serverName (S="
                        + serverBytes
                        + " bytes), nicknameMaxLength (N="
                        + nicknameMaxLength
                        + "), channelNameMaxLength (Cmax="
                        + channelNameMaxLength
                        + " bytes) with a username of up to "
                        + ServerConfiguration.IDENT_MAX_BYTES
                        + " bytes and a presented host of up to "
                        + ServerConfiguration.PRESENTED_HOST_MAX_BYTES
                        + " bytes exceed the "
                        + maximum
                        + "-byte reply limit: "
                        + sizes
                        + ". Reduce serverName bytes, nicknameMaxLength or channelNameMaxLength.");
    }

    /** Checks complete NAMES items and their closing numeric against the running server prefix. */
    static void validateNamesBudget(
            String serverName, int nicknameMaxLength, int channelNameMaxLength)
            throws ConfigurationException {
        validateNamesBudget(
                serverName, nicknameMaxLength, channelNameMaxLength, ReplyBudgetCatalog.empty());
    }

    static void validateNamesBudget(
            String serverName,
            int nicknameMaxLength,
            int channelNameMaxLength,
            ReplyBudgetCatalog catalog)
            throws ConfigurationException {
        int serverBytes = MessageSerializer.utf8Bytes(serverName);
        Map<String, Integer> names =
                HostmaskReplyBudget.namesWorstCaseBytes(
                        serverBytes, nicknameMaxLength, channelNameMaxLength, catalog);
        int namesBytes = names.get("353");
        int endBytes = names.get("366");
        int maximum = MessageSerializer.MAX_COMMAND_BYTES;
        if (namesBytes > maximum || endBytes > maximum) {
            // Both numerics grow one byte per channel byte, so the channel budget is what is left.
            int channelBudget =
                    Math.min(
                            maximum - (namesBytes - channelNameMaxLength),
                            maximum - (endBytes - channelNameMaxLength));
            throw new ConfigurationException(
                    "serverName (S="
                            + serverBytes
                            + " bytes), nicknameMaxLength (N="
                            + nicknameMaxLength
                            + "), channelNameMaxLength (Cmax="
                            + channelNameMaxLength
                            + " bytes) exceed the "
                            + maximum
                            + "-byte reply limit: 353="
                            + namesBytes
                            + ", 366="
                            + endBytes
                            + "; channel byte budget="
                            + channelBudget
                            + ". Reduce nicknameMaxLength, channelNameMaxLength or serverName bytes.");
        }
    }

    private static String resolveServerName(String configured) {
        if (configured != null) {
            return configured;
        }
        try {
            return dottedServerName(InetAddress.getLocalHost().getHostName());
        } catch (UnknownHostException _) {
            return dottedServerName(null);
        }
    }

    /**
     * Falls back to {@code localhost} without a hostname and appends {@code .local} if undotted.
     */
    static String dottedServerName(String hostname) {
        String name = hostname == null ? "localhost" : hostname;
        return name.contains(".") ? name : name + ".local";
    }

    private static int positiveIntWithinCeiling(
            Map<String, Object> root, String key, int defaultValue, int ceiling)
            throws ConfigurationException {
        if (!root.containsKey(key)) {
            return defaultValue;
        }
        Object raw = root.get(key);
        if (!(raw instanceof Integer value) || value <= 0 || value > ceiling) {
            throw new ConfigurationException(
                    key
                            + " must be a positive integer no greater than "
                            + ceiling
                            + ", got: "
                            + redactSecrets(raw));
        }
        return value;
    }

    private static int intWithinBounds(
            Map<String, Object> root, String key, int defaultValue, int floor, int ceiling)
            throws ConfigurationException {
        if (!root.containsKey(key)) {
            return defaultValue;
        }
        Object raw = root.get(key);
        if (!(raw instanceof Integer value) || value < floor || value > ceiling) {
            throw new ConfigurationException(
                    key
                            + " must be an integer from "
                            + floor
                            + " to "
                            + ceiling
                            + ", got: "
                            + redactSecrets(raw));
        }
        return value;
    }

    private static List<ServerConfiguration.Listener> parseListeners(Object raw)
            throws ConfigurationException {
        if (raw == null) {
            return List.of();
        }
        List<ServerConfiguration.Listener> listeners = new ArrayList<>();
        for (Object entry : asList(raw, "listeners")) {
            String path = "listeners[" + listeners.size() + "]";
            Map<String, Object> map = asMap(entry, path);
            Object port = map.get("port");
            if (!(port instanceof Integer portValue) || portValue < 0 || portValue > 65535) {
                throw new ConfigurationException(
                        path
                                + ".port must be an integer from 0 to 65535, got: "
                                + redactSecrets(port));
            }
            boolean tls = map.containsKey("tls") && asBoolean(map.get("tls"), path + ".tls");
            InetAddress bindAddress = asBindAddress(map, path + ".bindAddress");
            Object rawBacklog =
                    map.getOrDefault("backlog", ServerConfiguration.DEFAULT_LISTENER_BACKLOG);
            if (!(rawBacklog instanceof Integer backlog) || backlog <= 0) {
                throw new ConfigurationException(
                        path
                                + ".backlog must be a positive integer, got: "
                                + redactSecrets(rawBacklog));
            }
            String certPath = asString(map.get("certPath"), path + ".certPath");
            String keyPath = asString(map.get("keyPath"), path + ".keyPath");
            String keystorePath = asString(map.get("keystorePath"), path + ".keystorePath");
            String keystorePassword =
                    asString(map.get("keystorePassword"), path + ".keystorePassword");

            ServerConfiguration.Listener listener =
                    new ServerConfiguration.Listener(
                            (Integer) port,
                            tls,
                            bindAddress,
                            certPath,
                            keyPath,
                            keystorePath,
                            keystorePassword,
                            backlog);
            rejectPortConflict(listeners, listener, path);

            // Cert fields on a tls: false listener are left untouched, not validated — the same
            // precedent this method already had of only reading recognized keys and ignoring
            // anything else present in a listener's map (004-fix-tls-certificate research.md
            // "Validation rules").
            if (tls) {
                validateAndLoadCertificate(listener);
            }
            listeners.add(listener);
        }
        return listeners;
    }

    private static void validateAndLoadCertificate(ServerConfiguration.Listener listener)
            throws ConfigurationException {
        boolean hasCertPath = listener.certPath() != null;
        boolean hasKeyPath = listener.keyPath() != null;
        boolean hasKeystorePath = listener.keystorePath() != null;

        if (hasCertPath != hasKeyPath) {
            throw new ConfigurationException(
                    "listener on port "
                            + listener.port()
                            + " requests TLS with an incomplete PEM certificate/key pair — both 'certPath'"
                            + " and 'keyPath' are required together");
        }
        boolean hasPemPair = hasCertPath && hasKeyPath;
        if (hasPemPair && hasKeystorePath) {
            throw new ConfigurationException(
                    "listener on port "
                            + listener.port()
                            + " requests TLS with both a PEM certificate/key pair and a 'keystorePath' —"
                            + " exactly one certificate source is allowed per listener");
        }
        if (!hasPemPair && !hasKeystorePath) {
            throw new ConfigurationException(
                    "listener on port "
                            + listener.port()
                            + " requests TLS but no certificate is configured — set 'certPath'/'keyPath' or"
                            + " 'keystorePath'");
        }
        if (hasKeystorePath && listener.keystorePassword() == null) {
            throw new ConfigurationException(
                    "listener on port "
                            + listener.port()
                            + " configures 'keystorePath' but no 'keystorePassword' — a password is required,"
                            + " no default is substituted");
        }
        try {
            TlsCertificateLoader.load(listener);
        } catch (GeneralSecurityException | IOException e) {
            throw new ConfigurationException(
                    "listener on port "
                            + listener.port()
                            + " has an invalid TLS certificate configuration: "
                            + e.getMessage());
        }
    }

    private static ServerConfiguration.RateLimit parseRateLimit(Object raw)
            throws ConfigurationException {
        if (raw == null) {
            return new ServerConfiguration.RateLimit(
                    ServerConfiguration.DEFAULT_RATE_LIMIT_BUCKET_SIZE,
                    ServerConfiguration.DEFAULT_RATE_LIMIT_REFILL_PER_SECOND);
        }
        Map<String, Object> map = asMap(raw, "rateLimit");
        Object bucketSize =
                map.getOrDefault("bucketSize", ServerConfiguration.DEFAULT_RATE_LIMIT_BUCKET_SIZE);
        Object refillRate =
                map.getOrDefault(
                        "refillRatePerSecond",
                        ServerConfiguration.DEFAULT_RATE_LIMIT_REFILL_PER_SECOND);
        if (!(bucketSize instanceof Integer bucketSizeInt) || bucketSizeInt <= 0) {
            throw new ConfigurationException(
                    "rateLimit.bucketSize must be a positive integer, got: "
                            + redactSecrets(bucketSize));
        }
        if (!(refillRate instanceof Number number)
                || !Double.isFinite(number.doubleValue())
                || number.doubleValue() <= 0) {
            throw new ConfigurationException(
                    "rateLimit.refillRatePerSecond must be finite and positive, got: "
                            + redactSecrets(refillRate));
        }
        return new ServerConfiguration.RateLimit(bucketSizeInt, number.doubleValue());
    }

    private static Map<String, Boolean> parseExtensionStates(
            Object raw, Set<String> ownKnownIds, Set<String> otherKindKnownIds, String sectionName)
            throws ConfigurationException {
        Map<String, Boolean> states = new LinkedHashMap<>();
        if (raw == null) {
            return states;
        }
        Map<String, Object> map = asMap(raw, sectionName);
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String id = entry.getKey();
            if (otherKindKnownIds.contains(id)) {
                throw new ConfigurationException(
                        "'"
                                + id
                                + "' is not a valid entry under '"
                                + sectionName
                                + "' — section/kind mismatch");
            }
            if (!ownKnownIds.contains(id)) {
                throw new ConfigurationException(
                        "Unknown extension id under '" + sectionName + "': " + id);
            }
            String value = String.valueOf(entry.getValue());
            if (!value.equals("enabled") && !value.equals("disabled")) {
                throw new ConfigurationException(
                        "'"
                                + sectionName
                                + "."
                                + id
                                + "' must be 'enabled' or 'disabled', got: "
                                + redactSecrets(entry.getValue()));
            }
            states.put(id, value.equals("enabled"));
        }
        return states;
    }

    private ParsedCredentials parseCredentials(Object raw) throws ConfigurationException {
        if (raw == null) {
            return new ParsedCredentials(List.of(), Set.of());
        }
        List<ServerConfiguration.AdministratorCredential> credentials = new ArrayList<>();
        Set<AdministratorCredentialHash.Argon2Parameters> configuredParameters = new HashSet<>();
        for (Object entry : asList(raw, "administratorCredentials")) {
            String path = "administratorCredentials[" + credentials.size() + "]";
            Map<String, Object> map = asMap(entry, path);
            String username = requiredString(map.get("username"), path + ".username");
            String hashedPassword =
                    requiredString(map.get("hashedPassword"), path + ".hashedPassword");
            String validationError =
                    AdministratorCredentialHash.validationError(username, hashedPassword);
            if (validationError != null) throw new ConfigurationException(validationError);
            var parameters = AdministratorCredentialHash.argon2Parameters(hashedPassword);
            if (parameters != null) configuredParameters.add(parameters);
            credentials.add(
                    new ServerConfiguration.AdministratorCredential(username, hashedPassword));
        }
        Set<AdministratorCredentialHash.Argon2Parameters> allParameters =
                new HashSet<>(seenArgon2Parameters);
        allParameters.addAll(configuredParameters);
        long totalMemoryKib =
                allParameters.stream()
                        .mapToLong(AdministratorCredentialHash.Argon2Parameters::memory)
                        .sum();
        long largestMemoryKib =
                allParameters.stream()
                        .mapToLong(AdministratorCredentialHash.Argon2Parameters::memory)
                        .max()
                        .orElse(0);
        long estimatedBytes = Math.multiplyExact(totalMemoryKib + largestMemoryKib, 1024L);
        if (estimatedBytes > maxHeapBytes / 2) {
            throw new ConfigurationException(
                    "administratorCredentials Argon2id cached memory plus one working copy exceeds half of the maximum heap ("
                            + (maxHeapBytes / 2)
                            + " bytes)");
        }
        return new ParsedCredentials(List.copyOf(credentials), Set.copyOf(configuredParameters));
    }

    private static boolean isSecretKey(Object key) {
        return "keystorePassword".equals(key) || "hashedPassword".equals(key);
    }

    // Malformed containers may contain secrets even when their enclosing key is not secret.
    static Object redactSecrets(Object value) {
        return redactSecrets(value, new IdentityHashMap<>());
    }

    private static Object redactSecrets(Object value, Map<Object, Boolean> visiting) {
        if (!(value instanceof Map<?, ?>) && !(value instanceof Collection<?>)) {
            return value;
        }
        if (visiting.put(value, Boolean.TRUE) != null) {
            return "[recursive]";
        }
        try {
            if (value instanceof Map<?, ?> map) {
                Map<Object, Object> redacted = new LinkedHashMap<>();
                for (var entry : map.entrySet()) {
                    redacted.put(
                            redactSecrets(entry.getKey(), visiting),
                            isSecretKey(entry.getKey())
                                    ? "[redacted]"
                                    : redactSecrets(entry.getValue(), visiting));
                }
                return redacted;
            }
            return ((Collection<?>) value)
                    .stream().map(entry -> redactSecrets(entry, visiting)).toList();
        } finally {
            visiting.remove(value);
        }
    }

    private static Map<String, Object> asMap(Object value, String path)
            throws ConfigurationException {
        if (!(value instanceof Map<?, ?> map)) {
            throw new ConfigurationException(
                    path + " must be a mapping, got: " + redactSecrets(value));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        for (var entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String key)) {
                throw new ConfigurationException(
                        path + " must have string keys, got: " + redactSecrets(entry.getKey()));
            }
            result.put(key, entry.getValue());
        }
        return result;
    }

    private static List<?> asList(Object value, String path) throws ConfigurationException {
        if (!(value instanceof List<?> list)) {
            throw new ConfigurationException(
                    path + " must be a list, got: " + redactSecrets(value));
        }
        return list;
    }

    private static String asString(Object value, String path) throws ConfigurationException {
        return value == null ? null : requiredString(value, path);
    }

    private static String requiredString(Object value, String path) throws ConfigurationException {
        if (!(value instanceof String string)) {
            throw new ConfigurationException(
                    path
                            + " must be a string"
                            + (isSecretKey(path.substring(path.lastIndexOf('.') + 1))
                                    ? ""
                                    : ", got: " + redactSecrets(value)));
        }
        return string;
    }

    /**
     * A literal IPv4 or IPv6 address only: a hostname would need a DNS lookup at startup, and could
     * resolve differently from one start to the next.
     */
    private static InetAddress asBindAddress(Map<String, Object> listener, String path)
            throws ConfigurationException {
        // Only omission means the wildcard; an explicit null is rejected like any non-string.
        if (!listener.containsKey("bindAddress")) {
            return null;
        }
        String literal = requiredString(listener.get("bindAddress"), path);
        try {
            return InetAddress.ofLiteral(literal);
        } catch (IllegalArgumentException _) {
            throw new ConfigurationException(
                    path + " must be a literal IPv4 or IPv6 address, got: " + literal);
        }
    }

    /** Port zero is exempt: it asks the OS for a distinct ephemeral port on each bind. */
    private static void rejectPortConflict(
            List<ServerConfiguration.Listener> earlier,
            ServerConfiguration.Listener listener,
            String path)
            throws ConfigurationException {
        if (listener.port() == 0) {
            return;
        }
        for (ServerConfiguration.Listener other : earlier) {
            if (other.port() == listener.port() && sharesAnAddress(other, listener)) {
                throw new ConfigurationException(
                        path + ".port conflicts with another listener: " + listener.port());
            }
        }
    }

    /** Two listeners on one port collide on the same address, or when either takes them all. */
    private static boolean sharesAnAddress(
            ServerConfiguration.Listener first, ServerConfiguration.Listener second) {
        return first.bindsWildcard()
                || second.bindsWildcard()
                || first.bindAddress().equals(second.bindAddress());
    }

    private static boolean asBoolean(Object value, String path) throws ConfigurationException {
        if (!(value instanceof Boolean bool)) {
            throw new ConfigurationException(
                    path + " must be a boolean, got: " + redactSecrets(value));
        }
        return bool;
    }
}
