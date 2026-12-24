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

import java.util.Set;
import net.jircd.core.session.ChannelMode;
import net.jircd.core.session.UserMode;

/**
 * An {@link Extension} with no client-negotiable {@link net.jircd.core.capability.Capability} —
 * administrator/operational concerns a client never sees exist directly (FR-032/FR-031). Lives
 * under {@code jircd-server-extensions/}.
 */
public interface ServerExtension extends Extension {

    /**
     * The named point this extension supplies a value/decision for (e.g. {@code cloak} claims
     * {@code hostname-display}; a future {@code gline} would claim {@code connection-admission},
     * FR-066), or {@code null} if this extension makes no such claim (data-model.md {@code
     * Extension .extensionPoint}).
     */
    default String extensionPoint() {
        return null;
    }

    /**
     * {@code BOOLEAN}-kind channel-mode flags this extension contributes. Empty by default. LIST
     * contributions are rejected by {@link ExtensionRegistry#register} because only core list modes
     * have storage and command handling. A letter names one mode: {@code register} also rejects a
     * letter that core or an already registered extension has.
     */
    default Set<ChannelMode> contributedChannelModes() {
        return Set.of();
    }

    /** User-mode flags this extension contributes. Empty by default. */
    default Set<UserMode> contributedUserModes() {
        return Set.of();
    }

    /**
     * Rewrites the text of a {@code PRIVMSG} or {@code NOTICE} to a channel that has {@code mode}
     * set. Called only for a flag this extension contributes that gates {@code SEND}, after the
     * sender passed the send gates, while the extension is enabled. The default keeps the text.
     *
     * <p>Implementations must be thread-safe, fast and non-blocking, must be safe to call after
     * {@link #stop()} (a disable may race a message), and must not keep the text.
     *
     * <p>The result may only remove code points from {@code text}; return {@code text} itself when
     * nothing is removed. A {@link RuntimeException}, a {@link LinkageError}, {@code null} or a
     * result that is more than deletions is ignored and the text stays as it was. Any other {@link
     * Error} is not treated as an extension failure and propagates, as for the server's other
     * extension calls. Core delivers nothing if the changed text is blank. With several such flags
     * set, they apply in flag-letter order, each to the previous result.
     *
     * @param mode the flag that is set on the target channel
     * @param text the sender's text, or the result of the flags applied before this one
     * @return the text to deliver
     */
    default String transformChannelMessage(ChannelMode mode, String text) {
        return text;
    }
}
