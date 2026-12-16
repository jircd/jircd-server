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

import com.password4j.Argon2Function;
import com.password4j.BcryptFunction;
import com.password4j.Password;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.BooleanSupplier;
import net.jircd.core.config.ServerConfiguration;

/**
 * Verifies {@code OPER} credentials against {@code ServerConfiguration.administratorCredentials}
 * (FR-034), the same salted, computationally-expensive hashing approach FR-024's account
 * credentials use (research.md "Administrator credential storage") — never plain text. Supports
 * bcrypt (`$2a$`/`$2b$`/`$2y$`) and Argon2id (`$argon2id$`) hashes, both verified via Password4j
 * (008-argon2-admin-verification research.md "Password hashing library choice").
 */
public final class AdminCredentialVerifier {

    private static final ReentrantLock ARGON2_VERIFICATION_LOCK = new ReentrantLock(true);

    private AdminCredentialVerifier() {}

    public static boolean verify(
            List<ServerConfiguration.AdministratorCredential> credentials,
            String username,
            String password) {
        for (ServerConfiguration.AdministratorCredential credential : credentials) {
            if (credential.username().equals(username)) {
                return verifyHash(password, credential.hashedPassword());
            }
        }
        return false;
    }

    private static boolean verifyHash(String password, String hashedPassword) {
        try {
            if (hashedPassword.startsWith("$2a$")
                    || hashedPassword.startsWith("$2b$")
                    || hashedPassword.startsWith("$2y$")) {
                return Password.check(password, hashedPassword)
                        .with(BcryptFunction.getInstanceFromHash(hashedPassword));
            }
            if (hashedPassword.startsWith("$argon2id$")) {
                return withArgon2Verification(() ->
                        Password.check(password, hashedPassword)
                                .with(Argon2Function.getInstanceFromHash(hashedPassword)));
            }
            return false;
        } catch (RuntimeException _) {
            return false;
        }
    }

    static boolean withArgon2Verification(BooleanSupplier verification) {
        ARGON2_VERIFICATION_LOCK.lock();
        try {
            return verification.getAsBoolean();
        } finally {
            ARGON2_VERIFICATION_LOCK.unlock();
        }
    }

    static boolean isArgon2VerificationQueued(Thread thread) {
        return ARGON2_VERIFICATION_LOCK.hasQueuedThread(thread);
    }
}
