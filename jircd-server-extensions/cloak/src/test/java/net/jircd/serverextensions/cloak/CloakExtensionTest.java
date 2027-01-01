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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.Test;

class CloakExtensionTest {
    private static final String ADDRESS = "192.0.2.123";

    @Test
    void displayHasExistingShapeAndIsNotTheUnkeyedSha256Prefix() throws Exception {
        String display = new CloakExtension().display(ADDRESS);
        byte[] digest =
                MessageDigest.getInstance("SHA-256")
                        .digest(ADDRESS.getBytes(StandardCharsets.UTF_8));

        assertThat(display)
                .matches("user-[0-9a-f]{16}")
                .isNotEqualTo("user-" + HexFormat.of().formatHex(digest, 0, 8));
    }

    @Test
    void displayMatchesIndependentHmacSha256KnownAnswer() {
        byte[] keyBytes =
                HexFormat.of()
                        .parseHex(
                                "000102030405060708090a0b0c0d0e0f"
                                        + "101112131415161718191a1b1c1d1e1f");
        CloakExtension extension = new CloakExtension(new SecretKeySpec(keyBytes, "HmacSHA256"));

        assertThat(extension.display(ADDRESS)).isEqualTo("user-6b61eba0c79bb799");
    }

    @Test
    void displayFailureDoesNotExposeTheAddress() {
        Key invalidKey =
                new Key() {
                    @Override
                    public String getAlgorithm() {
                        return "HmacSHA256";
                    }

                    @Override
                    public String getFormat() {
                        return "RAW";
                    }

                    @Override
                    public byte[] getEncoded() {
                        return null;
                    }
                };
        CloakExtension extension = new CloakExtension(invalidKey);

        assertThatThrownBy(() -> extension.display(ADDRESS))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining(ADDRESS)
                .satisfies(error -> {
                    assertThat(error.getCause()).isNotNull();
                    assertThat(error.getCause().getMessage()).doesNotContain(ADDRESS);
                });
    }

    @Test
    void displayIsStableWithinAnInstanceAndDifferentAcrossInstances() {
        CloakExtension first = new CloakExtension();
        CloakExtension second = new CloakExtension();

        String firstDisplay = first.display(ADDRESS);
        String secondDisplay = second.display(ADDRESS);
        String otherAddressDisplay = first.display("192.0.2.124");

        assertThat(firstDisplay)
                .isEqualTo(first.display(ADDRESS))
                .isNotEqualTo(secondDisplay)
                .isNotEqualTo(otherAddressDisplay);
    }

    @Test
    void concurrentCallsAreStable() throws Exception {
        CloakExtension extension = new CloakExtension();
        List<String> addresses =
                java.util.stream.IntStream.rangeClosed(1, 64)
                        .mapToObj(index -> "192.0.2." + index)
                        .toList();
        Map<String, String> expected = new HashMap<>();
        for (String address : addresses) {
            expected.put(address, extension.display(address));
        }

        try (var executor = Executors.newFixedThreadPool(8)) {
            var barrier = new CyclicBarrier(8);
            var calls =
                    java.util.stream.IntStream.range(0, 8)
                            .mapToObj(worker ->
                                    executor.submit(() -> {
                                        barrier.await(5, TimeUnit.SECONDS);
                                        for (int call = 0; call < 3000; call++) {
                                            String address =
                                                    addresses.get(
                                                            (worker + call) % addresses.size());
                                            if (!expected.get(address)
                                                    .equals(extension.display(address))) {
                                                return false;
                                            }
                                        }
                                        return true;
                                    }))
                            .toList();
            for (var call : calls) {
                assertThat(call.get(30, TimeUnit.SECONDS)).isTrue();
            }
        }
    }
}
