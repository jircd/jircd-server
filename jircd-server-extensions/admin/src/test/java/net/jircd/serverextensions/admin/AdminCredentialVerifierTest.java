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
package net.jircd.serverextensions.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import com.password4j.Argon2Function;
import com.password4j.BcryptFunction;
import com.password4j.Password;
import com.password4j.types.Argon2;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import net.jircd.core.config.ConfigurationException;
import net.jircd.core.config.ConfigurationLoader;
import net.jircd.core.config.ServerConfiguration;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

class AdminCredentialVerifierTest {

    private static final String USERNAME = "admin";
    private static final String PASSWORD = "correct horse battery staple";
    // Public Openwall test vector: plaintext U*U, bcrypt $2a$, cost 05.
    private static final String OPENWALL_HASH =
            "$2a$05$CCCCCCCCCCCCCCCCCCCCC.E5YPO9kmyuRGyh0XouQYb4YMJKvyOeW";
    // Made by Apache htpasswd -B -C 5 from PASSWORD, without its "$2y$" prefix.
    private static final String HTPASSWD_HASH_BODY =
            "05$GgSFRPyjZrWprbCafL3pA.jlBOu6Y7Ogvvl6P3pJiQ3JWrZkOtlou";

    @Test
    void verifiesBcryptHashesUsingStoredCost() {
        for (int cost : new int[] {4, 12}) {
            String hash =
                    Password.hash(PASSWORD).with(BcryptFunction.getInstance(cost)).getResult();

            for (String prefix : new String[] {"$2a$", "$2b$", "$2y$"}) {
                String prefixedHash = prefix + hash.substring(4);
                assertThat(verify(prefixedHash, PASSWORD)).isTrue();
                assertThat(verify(prefixedHash, "wrong password")).isFalse();
            }
        }
    }

    @Test
    void verifiesArgon2idHashesUsingStoredParameters() {
        String hash =
                Password.hash(PASSWORD)
                        .with(Argon2Function.getInstance(8192, 2, 2, 48, Argon2.ID))
                        .getResult();

        assertThat(verify(hash, PASSWORD)).isTrue();
        assertThat(verify(hash, "wrong password")).isFalse();
    }

    @Test
    void verifiesDefaultParameterHashes() {
        assertThat(verify(Password.hash(PASSWORD).withBcrypt().getResult(), PASSWORD)).isTrue();
        assertThat(verify(Password.hash(PASSWORD).withArgon2().getResult(), PASSWORD)).isTrue();
    }

    @Test
    void malformedHashesWithRecognizedPrefixFailClosed() {
        assertThat(verify("$2b$not-a-bcrypt-hash", PASSWORD)).isFalse();
        assertThat(verify("$argon2id$not-an-argon2-hash", PASSWORD)).isFalse();
        String zeroParallelismHash = "$argon2id$v=19$m=8,t=1,p=0$c2FsdHNhbHQ$aGFzaA";
        assertThatCode(() -> verify(zeroParallelismHash, PASSWORD)).doesNotThrowAnyException();
        assertThat(verify(zeroParallelismHash, PASSWORD)).isFalse();
        String validHash = argon2Hash();
        assertThat(verify(validHash, PASSWORD)).isTrue();
    }

    @Test
    void argon2VerificationDoesNotOverlap() throws Exception {
        AtomicInteger active = new AtomicInteger();
        AtomicInteger maximumActive = new AtomicInteger();
        CountDownLatch firstEntered = new CountDownLatch(1);
        CountDownLatch releaseFirst = new CountDownLatch(1);
        CountDownLatch secondStarted = new CountDownLatch(1);
        CountDownLatch secondCompleted = new CountDownLatch(1);
        String validHash = argon2Hash();
        AtomicReference<Boolean> secondResult = new AtomicReference<>();
        AtomicReference<Throwable> workerFailure = new AtomicReference<>();
        Thread first =
                Thread.ofVirtual()
                        .start(() ->
                                capture(
                                        workerFailure,
                                        () ->
                                                AdminCredentialVerifier.withArgon2Verification(
                                                        () -> {
                                                            enter(active, maximumActive);
                                                            firstEntered.countDown();
                                                            try {
                                                                await(releaseFirst);
                                                            } finally {
                                                                active.decrementAndGet();
                                                            }
                                                            return true;
                                                        })));
        Thread second = null;
        boolean firstFinished = false;
        boolean secondFinished = false;
        try {
            await(firstEntered);
            second =
                    Thread.ofVirtual()
                            .start(() -> {
                                secondStarted.countDown();
                                try {
                                    capture(
                                            workerFailure,
                                            () -> secondResult.set(verify(validHash, PASSWORD)));
                                } finally {
                                    secondCompleted.countDown();
                                }
                            });
            await(secondStarted);
            awaitSecondWaitingOrEntered(second, secondCompleted);
            assertThat(secondCompleted.getCount()).isEqualTo(1);
        } finally {
            releaseFirst.countDown();
            firstFinished = first.join(Duration.ofSeconds(5));
            if (second != null) {
                secondFinished = second.join(Duration.ofSeconds(5));
            }
        }
        assertThat(firstFinished).isTrue();
        assertThat(secondFinished).isTrue();
        assertThat(first.isAlive()).isFalse();
        assertThat(second).isNotNull();
        assertThat(second.isAlive()).isFalse();
        assertThat(secondCompleted.await(5, TimeUnit.SECONDS)).isTrue();
        assertThat(secondResult.get()).isTrue();
        assertThat(maximumActive.get()).isEqualTo(1);
        assertThat(workerFailure.get()).isNull();
    }

    @Test
    void bcryptVerificationDoesNotWaitForArgon2Lock() throws Exception {
        CountDownLatch argonEntered = new CountDownLatch(1);
        CountDownLatch releaseArgon = new CountDownLatch(1);
        CountDownLatch bcryptFinished = new CountDownLatch(1);
        String bcryptHash = Password.hash(PASSWORD).withBcrypt().getResult();
        AtomicReference<Boolean> bcryptResult = new AtomicReference<>();
        AtomicReference<Throwable> workerFailure = new AtomicReference<>();
        Thread argon =
                Thread.ofVirtual()
                        .start(() ->
                                capture(
                                        workerFailure,
                                        () ->
                                                AdminCredentialVerifier.withArgon2Verification(
                                                        () -> {
                                                            argonEntered.countDown();
                                                            await(releaseArgon);
                                                            return true;
                                                        })));
        Thread bcrypt = null;
        boolean argonFinished = false;
        boolean bcryptFinishedJoining = false;
        try {
            await(argonEntered);
            bcrypt =
                    Thread.ofVirtual()
                            .start(() -> {
                                try {
                                    capture(
                                            workerFailure,
                                            () -> bcryptResult.set(verify(bcryptHash, PASSWORD)));
                                } finally {
                                    bcryptFinished.countDown();
                                }
                            });
            assertThat(bcryptFinished.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            releaseArgon.countDown();
            argonFinished = argon.join(Duration.ofSeconds(5));
            if (bcrypt != null) {
                bcryptFinishedJoining = bcrypt.join(Duration.ofSeconds(5));
            }
        }
        assertThat(argonFinished).isTrue();
        assertThat(bcryptFinishedJoining).isTrue();
        assertThat(argon.isAlive()).isFalse();
        assertThat(bcrypt).isNotNull();
        assertThat(bcrypt.isAlive()).isFalse();
        assertThat(bcryptResult.get()).isTrue();
        assertThat(workerFailure.get()).isNull();
    }

    @Test
    void releasesArgon2LockWhenSupplierThrowsRuntimeException() throws Exception {
        assertThatCode(() ->
                        AdminCredentialVerifier.withArgon2Verification(() -> {
                            throw new IllegalStateException("runtime test failure");
                        }))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("runtime test failure");

        assertSubsequentArgon2CallCompletes();
    }

    @Test
    void releasesArgon2LockWhenSupplierThrowsError() throws Exception {
        assertThatCode(() ->
                        AdminCredentialVerifier.withArgon2Verification(() -> {
                            throw new AssertionError("error test failure");
                        }))
                .isInstanceOf(AssertionError.class)
                .hasMessage("error test failure");

        assertSubsequentArgon2CallCompletes();
    }

    @Test
    void verifiesPublishedOpenwallBcryptVector() {
        String hash = OPENWALL_HASH;

        assertThat(verify(hash, "U*U")).isTrue();
        assertThat(verify(hash, "wrong password")).isFalse();
        String nonCanonicalSalt = hash.substring(0, 28) + "/" + hash.substring(29);
        assertThat(verify(nonCanonicalSalt, "U*U")).isFalse();
    }

    @ParameterizedTest
    @MethodSource("documentedHashPrefixes")
    void loadsAndVerifiesEveryDocumentedHashPrefix(String hash, String password)
            throws ConfigurationException {
        String yaml =
                "serverName: test.jircd.local\n"
                        + "administratorCredentials:\n"
                        + "  - username: "
                        + USERNAME
                        + "\n"
                        + "    hashedPassword: '"
                        + hash
                        + "'\n";
        List<ServerConfiguration.AdministratorCredential> loaded =
                new ConfigurationLoader(Set.of(), Set.of())
                        .load(new ByteArrayInputStream(yaml.getBytes(StandardCharsets.UTF_8)))
                        .administratorCredentials();

        assertThat(AdminCredentialVerifier.verify(loaded, USERNAME, password)).isTrue();
        assertThat(AdminCredentialVerifier.verify(loaded, USERNAME, "wrong password")).isFalse();
        assertThat(AdminCredentialVerifier.verify(loaded, "nobody", password)).isFalse();
    }

    static Stream<Arguments> documentedHashPrefixes() {
        return Stream.of(
                Arguments.of(Named.of("$2a$ (Openwall vector)", OPENWALL_HASH), "U*U"),
                Arguments.of(
                        Named.of("$2y$ (Apache htpasswd)", "$2y$" + HTPASSWD_HASH_BODY), PASSWORD),
                // $2b$ and $2y$ are the same algorithm, so the htpasswd hash is valid under both.
                Arguments.of(
                        Named.of("$2b$ (htpasswd hash relabelled)", "$2b$" + HTPASSWD_HASH_BODY),
                        PASSWORD),
                // Argon2 reference implementation vector, also confirmed with OpenSSL.
                Arguments.of(
                        Named.of(
                                "$argon2id$ (reference vector)",
                                "$argon2id$v=19$m=65536,t=2,p=1$c29tZXNhbHQ"
                                        + "$CTFhFdXPJO1aFaMaO6Mm5c8y7cJHAph8ArZWb2GRPPc"),
                        "password"));
    }

    private static boolean verify(String hash, String password) {
        return AdminCredentialVerifier.verify(
                List.of(new ServerConfiguration.AdministratorCredential(USERNAME, hash)),
                USERNAME,
                password);
    }

    private static String argon2Hash() {
        return Password.hash(PASSWORD)
                .with(Argon2Function.getInstance(8, 1, 1, 32, Argon2.ID))
                .getResult();
    }

    private static void enter(AtomicInteger active, AtomicInteger maximumActive) {
        int current = active.incrementAndGet();
        maximumActive.accumulateAndGet(current, Math::max);
    }

    private static void capture(AtomicReference<Throwable> failure, Runnable action) {
        try {
            action.run();
        } catch (Throwable thrown) {
            failure.compareAndSet(null, thrown);
        }
    }

    private static void assertSubsequentArgon2CallCompletes() throws InterruptedException {
        CountDownLatch completed = new CountDownLatch(1);
        AtomicReference<Throwable> workerFailure = new AtomicReference<>();
        Thread secondCall =
                Thread.ofVirtual()
                        .start(() ->
                                capture(
                                        workerFailure,
                                        () ->
                                                AdminCredentialVerifier.withArgon2Verification(
                                                        () -> {
                                                            completed.countDown();
                                                            return true;
                                                        })));

        assertThat(secondCall.join(Duration.ofSeconds(5))).isTrue();
        assertThat(secondCall.isAlive()).isFalse();
        assertThat(completed.getCount()).isZero();
        assertThat(workerFailure.get()).isNull();
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw new AssertionError("Timed out waiting for a test latch");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError("Interrupted while waiting for a test latch", e);
        }
    }

    private static void awaitSecondWaitingOrEntered(Thread second, CountDownLatch secondEntered) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (second.getState() != Thread.State.WAITING
                && secondEntered.getCount() != 0
                && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        assertThat(second.getState()).isEqualTo(Thread.State.WAITING);
    }
}
