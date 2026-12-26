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

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Objects;

/**
 * The configuration file a server reads at startup and on every reload, and what its absence means
 * (spec 019).
 */
public record ConfigurationSource(Path path, WhenAbsent whenAbsent) {

    /** What to do when nothing exists at the path. */
    public enum WhenAbsent {
        /** A path the operator gave: the file is required. */
        REFUSE,
        /** The default path on a host: the built-in defaults are used. */
        DEFAULTS,
        /**
         * The default path of the container image: the built-in defaults are used unless the file's
         * folder exists, which means something was mounted there without the file.
         */
        DEFAULTS_UNLESS_FOLDER
    }

    public ConfigurationSource {
        Objects.requireNonNull(path);
        Objects.requireNonNull(whenAbsent);
    }

    /**
     * Whether the built-in defaults apply: absence is allowed and nothing exists at the path nor,
     * for the image default, at its folder. A dangling link at either exists, and a path whose
     * existence cannot be told is not absent, so both are read and refused as a given file would
     * be.
     */
    boolean isAbsent() {
        if (whenAbsent == WhenAbsent.REFUSE || !Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        // Only a root has no parent, and a root exists.
        return whenAbsent == WhenAbsent.DEFAULTS
                || Files.notExists(
                        Objects.requireNonNull(path.toAbsolutePath().getParent()),
                        LinkOption.NOFOLLOW_LINKS);
    }
}
