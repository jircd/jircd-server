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
package net.jircd.server;

import java.nio.file.Path;
import java.util.Map;
import net.jircd.core.config.ConfigurationSource;

/** What the command line and the environment say about how to start (spec 019). */
record LaunchSettings(ConfigurationSource source) {

    /** Set by the container image, not by operators: the image's default configuration path. */
    private static final String IMAGE_CONFIG = "JIRCD_IMAGE_CONFIG";

    /**
     * A path passed as the first argument is required; otherwise the image's default path applies,
     * and without one {@code jircd.yaml} in the working directory. An empty variable counts as
     * unset.
     */
    static LaunchSettings resolve(String[] args, Map<String, String> environment) {
        if (args.length > 0) {
            return of(args[0], ConfigurationSource.WhenAbsent.REFUSE);
        }
        String imagePath = environment.getOrDefault(IMAGE_CONFIG, "");
        return imagePath.isEmpty()
                ? of("jircd.yaml", ConfigurationSource.WhenAbsent.DEFAULTS)
                : of(imagePath, ConfigurationSource.WhenAbsent.DEFAULTS_UNLESS_FOLDER);
    }

    private static LaunchSettings of(String path, ConfigurationSource.WhenAbsent whenAbsent) {
        return new LaunchSettings(new ConfigurationSource(Path.of(path), whenAbsent));
    }
}
