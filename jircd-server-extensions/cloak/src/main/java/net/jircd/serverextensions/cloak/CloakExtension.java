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
package net.jircd.serverextensions.cloak;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Key;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.Objects;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import net.jircd.core.extension.HostnameDisplayExtension;
import net.jircd.core.extension.ServerContext;
import net.jircd.core.extension.ServerExtension;

/**
 * Replaces a client's real hostname/IP with an obfuscated value shown to other clients (FR-031),
 * claiming the {@code hostname-display} extension point (research.md "Cloak extension boundary") —
 * {@code jircd-core} always keeps the real value on {@code ClientSession} itself and only asks this
 * extension, when enabled, for the *display* value. `WHOIS`/`WHOWAS` use that presented value in
 * their ordinary identity lines and reveal the real value separately only to an authorized
 * requester. A runtime-generated secret keeps the displayed value stable for this extension
 * instance without exposing an unkeyed, guessable hash of the address.
 */
public final class CloakExtension implements ServerExtension, HostnameDisplayExtension {

    public static final String EXTENSION_ID = "cloak";
    private static final String MAC_ALGORITHM = "HmacSHA256";
    private final Key key;

    /**
     * Creates a fresh random key for this instance. Cloaked hosts stay stable while the server
     * runs, including across extension toggles, and differ after a restart.
     */
    public CloakExtension() {
        this(new RuntimeKey().create());
    }

    CloakExtension(Key key) {
        this.key = Objects.requireNonNull(key, "key");
    }

    @Override
    public String id() {
        return EXTENSION_ID;
    }

    @Override
    public String extensionPoint() {
        return "hostname-display";
    }

    @Override
    public void start(ServerContext context) {
        // The per-instance key is generated at construction and retained across toggles.
    }

    @Override
    public void stop() {
        // No external resources; the in-memory key remains for a later enable in this process.
    }

    /** Returns a stable per-instance keyed value that does not disclose the input address. */
    @Override
    public String display(String realHostname) {
        try {
            Mac mac = Mac.getInstance(MAC_ALGORITHM);
            mac.init(key);
            byte[] hash = mac.doFinal(realHostname.getBytes(StandardCharsets.UTF_8));
            return "user-" + HexFormat.of().formatHex(hash, 0, 8);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Unable to compute cloak HMAC", e);
        }
    }

    private static final class RuntimeKey {
        private final SecureRandom secureRandom = new SecureRandom();

        private SecretKeySpec create() {
            byte[] keyBytes = new byte[32];
            secureRandom.nextBytes(keyBytes);
            return new SecretKeySpec(keyBytes, MAC_ALGORITHM);
        }
    }
}
