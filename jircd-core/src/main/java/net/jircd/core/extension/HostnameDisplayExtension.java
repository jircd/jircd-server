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

/**
 * Optional capability a {@link ServerExtension} claiming the {@code hostname-display} extension
 * point (e.g. {@code cloak}, FR-031) may implement to transform a client's real hostname into the
 * obfuscated value shown to other clients.
 *
 * <p>If {@link #display} throws a {@code RuntimeException} or a {@code LinkageError}, or returns
 * {@code null}, an empty string or a value with whitespace or control characters, the server shows
 * {@code hidden.invalid}, never the real hostname. A channel with any ban then refuses the user's
 * JOIN and messages, and no invite exception applies.
 *
 * <p>A longer value is first cut to 63 UTF-8 bytes; the whitespace and control character check
 * applies to what is left.
 */
@FunctionalInterface
public interface HostnameDisplayExtension {

    String display(String realHostname);
}
