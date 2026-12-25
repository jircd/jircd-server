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

import java.io.IOException;
import java.net.URL;
import org.junit.jupiter.api.Test;

class ExtensionClassLoaderTest {

    @Test
    void aClassMissingFromThePluginClasspathComesFromTheParent()
            throws ClassNotFoundException, IOException {
        try (ExtensionClassLoader loader =
                new ExtensionClassLoader("empty", new URL[0], getClass().getClassLoader())) {
            assertThat(loader.loadClass(Test.class.getName())).isSameAs(Test.class);
        }
    }

    @Test
    void aClassNeitherHasIsNotFound() throws IOException {
        try (ExtensionClassLoader loader =
                new ExtensionClassLoader("empty", new URL[0], getClass().getClassLoader())) {
            assertThatThrownBy(() -> loader.loadClass("org.example.Missing"))
                    .isInstanceOf(ClassNotFoundException.class);
        }
    }
}
