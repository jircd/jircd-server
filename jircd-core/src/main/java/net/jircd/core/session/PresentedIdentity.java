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
package net.jircd.core.session;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import net.jircd.core.config.ServerConfiguration;
import net.jircd.core.extension.Extension;
import net.jircd.core.extension.ExtensionRegistry;
import net.jircd.core.extension.HostnameDisplayExtension;
import net.jircd.core.extension.ServerExtension;
import net.jircd.protocol.Hostmask;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves a session's display hostmask by live-checking current {@code cloak} {@link
 * ServerExtension} state, never cached, with no cloak extension enabled, the display value is
 * simply the real hostname. Each call is a live sample. A caller may reuse one sample briefly:
 * JOIN's ban check uses the identity sampled just before it takes the membership monitors, so a
 * JOIN racing an administrator's cloak toggle is checked against the earlier identity.
 *
 * <p>A hostname an extension returns is cut to {@link ServerConfiguration#PRESENTED_HOST_MAX_BYTES}
 * bytes, the host term the configuration's reply budget assumes. An extension that throws, or
 * returns no usable value, never fails the caller: the host shown is {@code hidden.invalid}. The
 * fallback is never the real hostname. Authorized {@code WHOIS}/{@code WHOWAS} replies may send the
 * session's stored real address separately under their command-specific access rules.
 */
public final class PresentedIdentity {

    private static final Logger LOG = LoggerFactory.getLogger(PresentedIdentity.class);

    private static final long WARN_INTERVAL_NANOS = 60_000_000_000L;

    /** Shown when the extension fails; a reserved name (RFC 2606) that no real host has. */
    private static final String PLACEHOLDER = "hidden.invalid";

    /** Nanotime of the last over-long warning; zero until the first one. */
    private static final AtomicLong LAST_WARNED_OVERLONG = new AtomicLong();

    /** Nanotime of the last failed-lookup warning; zero until the first one. */
    private static final AtomicLong LAST_WARNED_FAILED = new AtomicLong();

    private static final AtomicReference<LongSupplier> NANO_CLOCK =
            new AtomicReference<>(System::nanoTime);

    private PresentedIdentity() {}

    /** The hostname to show for {@code session}; {@link #PLACEHOLDER} when the lookup fails. */
    public static String displayHostname(
            ClientSession session, ExtensionRegistry extensionRegistry) {
        String host = lookup(session, extensionRegistry);
        return host == null ? PLACEHOLDER : host;
    }

    public static String presentedForm(ClientSession session, ExtensionRegistry extensionRegistry) {
        return Hostmask.format(
                session.nickname(), session.ident(), displayHostname(session, extensionRegistry));
    }

    /**
     * As {@link #presentedForm}, but empty when the lookup fails. Access decisions use this: the
     * placeholder matches no ban, so matching against it would let a banned user past.
     */
    public static Optional<String> resolvedForm(
            ClientSession session, ExtensionRegistry extensionRegistry) {
        return Optional.ofNullable(lookup(session, extensionRegistry))
                .map(host -> Hostmask.format(session.nickname(), session.ident(), host));
    }

    /** The displayed hostname, or {@code null} when the extension fails to give a usable one. */
    private static String lookup(ClientSession session, ExtensionRegistry extensionRegistry) {
        for (Extension extension : extensionRegistry.enabled()) {
            // The type tests come first: no other extension's extensionPoint() matters here.
            if (extension instanceof ServerExtension serverExtension
                    && extension instanceof HostnameDisplayExtension cloak) {
                try {
                    if ("hostname-display".equals(serverExtension.extensionPoint())) {
                        return ask(cloak, session.realHostname(), extension);
                    }
                } catch (RuntimeException | LinkageError e) {
                    // It may be the cloak, so the real hostname must not be shown.
                    warnFailed(extension, e.getClass().getSimpleName());
                    return null;
                }
            }
        }
        return session.realHostname();
    }

    private static String ask(HostnameDisplayExtension cloak, String real, Extension extension) {
        String host;
        try {
            host = cloak.display(real);
        } catch (RuntimeException | LinkageError e) {
            // Only the type: the message may carry the hostname.
            warnFailed(extension, e.getClass().getSimpleName());
            return null;
        }
        String shown = host == null ? "" : bounded(host, extension);
        if (shown.isEmpty()
                || shown.startsWith(":")
                || shown.codePoints().anyMatch(PresentedIdentity::breaksLine)) {
            warnFailed(extension, "unusable value");
            return null;
        }
        return shown;
    }

    private static boolean breaksLine(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isISOControl(codePoint);
    }

    /**
     * Cuts {@code host} to the byte cap on a code-point boundary, warning at most once a minute.
     * One pass counts each code point's UTF-8 bytes without encoding, and stops at the first one
     * past the cap, so a huge value costs work proportional to the cap.
     */
    private static String bounded(String host, Extension extension) {
        int cap = ServerConfiguration.PRESENTED_HOST_MAX_BYTES;
        int used = 0;
        int end = 0;
        while (end < host.length()) {
            int codePoint = host.codePointAt(end);
            int bytes = utf8Bytes(codePoint);
            if (used + bytes > cap) {
                warnOverlong(extension);
                return host.substring(0, end);
            }
            used += bytes;
            end += Character.charCount(codePoint);
        }
        return host;
    }

    private static int utf8Bytes(int codePoint) {
        if (codePoint < 0x80) {
            return 1;
        }
        if (codePoint < 0x800) {
            return 2;
        }
        return codePoint < 0x10000 ? 3 : 4;
    }

    private static void warnOverlong(Extension extension) {
        if (LOG.isWarnEnabled() && due(LAST_WARNED_OVERLONG)) {
            LOG.warn(
                    "Extension {} presented a hostname over {} bytes; truncating it",
                    nameOf(extension),
                    ServerConfiguration.PRESENTED_HOST_MAX_BYTES);
        }
    }

    private static void warnFailed(Extension extension, String failure) {
        if (LOG.isWarnEnabled() && due(LAST_WARNED_FAILED)) {
            LOG.warn(
                    "Extension {} failed to present a hostname ({}); showing {}",
                    nameOf(extension),
                    failure,
                    PLACEHOLDER);
        }
    }

    /** The extension's id for a warning, or its class name when {@code id()} itself fails. */
    private static String nameOf(Extension extension) {
        try {
            return extension.id();
        } catch (RuntimeException | LinkageError _) {
            return extension.getClass().getName();
        }
    }

    /** Whether a warning may be logged now, at most one a minute per {@code lastWarned}. */
    private static boolean due(AtomicLong lastWarned) {
        long now = NANO_CLOCK.get().getAsLong();
        long last = lastWarned.get();
        return (last == 0 || now - last >= WARN_INTERVAL_NANOS)
                && lastWarned.compareAndSet(last, now);
    }

    /** Swaps the throttles' clock and restarts their windows; tests only. */
    static void useClockForTest(LongSupplier clock) {
        NANO_CLOCK.set(clock);
        LAST_WARNED_OVERLONG.set(0);
        LAST_WARNED_FAILED.set(0);
    }
}
