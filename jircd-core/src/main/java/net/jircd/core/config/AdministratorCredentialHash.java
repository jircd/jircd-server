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

import java.util.Base64;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Strict syntax and work-bound validation for administrator password hashes. */
final class AdministratorCredentialHash {

    static final int MIN_BCRYPT_COST = 4;
    static final int MAX_BCRYPT_COST = 16;
    static final int MAX_ARGON2_MEMORY_KIB = 1_048_576;
    static final int MAX_ARGON2_ITERATIONS = 10;
    static final int MAX_ARGON2_PARALLELISM = 16;

    private static final int MIN_ARGON2_ITERATIONS = 1;
    private static final int MIN_ARGON2_PARALLELISM = 1;
    private static final int SUPPORTED_ARGON2_VERSION = 19;
    private static final int BCRYPT_COST_DIGITS = 2;
    private static final int BCRYPT_PAYLOAD_LENGTH = 53;
    private static final int BCRYPT_SALT_PAYLOAD_LENGTH = 22;
    private static final int BCRYPT_SALT_UNUSED_BITS_MASK = 0x0f;
    private static final int BCRYPT_DIGEST_UNUSED_BITS_MASK = 0x03;
    private static final String BCRYPT_BASE64_ALPHABET =
            "./ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789";
    private static final int ARGON2_MIN_MEMORY_PER_LANE_KIB = 8;
    private static final int MIN_ARGON2_SALT_LENGTH_BYTES = 8;
    private static final int MAX_ARGON2_SALT_LENGTH_BYTES = 64;
    private static final int MIN_ARGON2_DIGEST_LENGTH_BYTES = 4;
    private static final int MAX_ARGON2_DIGEST_LENGTH_BYTES = 64;
    private static final String ARGON2ID_PREFIX = "$argon2id$";
    private static final String PARAMETER_SEPARATOR = ",";
    private static final String MEMORY_PARAMETER = "m=";
    private static final String ITERATION_PARAMETER = "t=";
    private static final String PARALLELISM_PARAMETER = "p=";

    private static final Pattern BCRYPT = Pattern.compile("\\$(2[aby])\\$([^$]*)\\$([^$]*)");
    private static final Pattern BCRYPT_COST = Pattern.compile("\\d{" + BCRYPT_COST_DIGITS + "}");
    private static final Pattern BCRYPT_PAYLOAD =
            Pattern.compile("[./A-Za-z0-9]{" + BCRYPT_PAYLOAD_LENGTH + "}");
    private static final Pattern PHC =
            Pattern.compile("\\$argon2id\\$v=(\\d+)\\$([^$]+)\\$([^$]*)\\$([^$]*)");
    private static final Pattern DECIMAL_INTEGER = Pattern.compile("0|[1-9]\\d*");
    private static final Pattern UNPADDED_BASE64 = Pattern.compile("[A-Za-z0-9+/]+");

    private AdministratorCredentialHash() {}

    static String validationError(String username, String hash) {
        if (hash.startsWith("$2a$") || hash.startsWith("$2b$") || hash.startsWith("$2y$")) {
            return validateBcrypt(username, hash);
        }
        if (hash.startsWith(ARGON2ID_PREFIX)) {
            return validateArgon2id(username, hash);
        }
        return credential(username, "must use bcrypt ($2a$, $2b$, $2y$) or Argon2id ($argon2id$)");
    }

    static Argon2Parameters argon2Parameters(String hash) {
        Matcher matcher = PHC.matcher(hash);
        if (!matcher.matches()) return null;
        String[] parameters = matcher.group(2).split(PARAMETER_SEPARATOR, -1);
        if (parameters.length != 3) return null;
        try {
            return new Argon2Parameters(
                    Integer.parseInt(parameters[0].substring(2)),
                    Integer.parseInt(parameters[1].substring(2)),
                    Integer.parseInt(parameters[2].substring(2)),
                    Base64.getDecoder().decode(matcher.group(4)).length);
        } catch (IllegalArgumentException _) {
            return null;
        }
    }

    record Argon2Parameters(int memory, int iterations, int parallelism, int digestLength) {}

    private static String validateBcrypt(String username, String hash) {
        Matcher matcher = BCRYPT.matcher(hash);
        if (!matcher.matches()) {
            return credential(
                    username,
                    "bcrypt hash must contain a two-digit cost and exactly 53 bcrypt-base64 characters");
        }
        if (!BCRYPT_COST.matcher(matcher.group(2)).matches()) {
            return credential(
                    username,
                    "bcrypt cost must be a two-digit integer between "
                            + range(MIN_BCRYPT_COST, MAX_BCRYPT_COST));
        }
        int cost = Integer.parseInt(matcher.group(2));
        if (cost < MIN_BCRYPT_COST || cost > MAX_BCRYPT_COST) {
            return credential(
                    username,
                    "bcrypt cost must be between " + range(MIN_BCRYPT_COST, MAX_BCRYPT_COST));
        }
        if (!BCRYPT_PAYLOAD.matcher(matcher.group(3)).matches()) {
            return credential(
                    username, "bcrypt payload must be exactly 53 bcrypt-base64 characters");
        }
        String payload = matcher.group(3);
        int saltLastCharacter =
                BCRYPT_BASE64_ALPHABET.indexOf(payload.charAt(BCRYPT_SALT_PAYLOAD_LENGTH - 1));
        int digestLastCharacter =
                BCRYPT_BASE64_ALPHABET.indexOf(payload.charAt(BCRYPT_PAYLOAD_LENGTH - 1));
        if ((saltLastCharacter & BCRYPT_SALT_UNUSED_BITS_MASK) != 0
                || (digestLastCharacter & BCRYPT_DIGEST_UNUSED_BITS_MASK) != 0) {
            return credential(
                    username, "bcrypt payload must use canonical bcrypt-base64 trailing bits");
        }
        return null;
    }

    private static String validateArgon2id(String username, String hash) {
        Matcher matcher = PHC.matcher(hash);
        if (!matcher.matches()) {
            return credential(
                    username,
                    "Argon2id must use PHC form $argon2id$v=19$m=<m>,t=<t>,p=<p>$<salt>$<hash>");
        }
        if (!Integer.toString(SUPPORTED_ARGON2_VERSION).equals(matcher.group(1))) {
            return credential(
                    username,
                    "Argon2id version must be "
                            + SUPPORTED_ARGON2_VERSION
                            + " (v="
                            + SUPPORTED_ARGON2_VERSION
                            + ")");
        }

        String parameterError = validateParameterShape(username, matcher.group(2));
        if (parameterError != null) {
            return parameterError;
        }

        String[] parameters = matcher.group(2).split(PARAMETER_SEPARATOR, -1);
        Integer memory = parseParameter(parameters[0].substring(2));
        if (memory == null) {
            return credential(username, "Argon2id m must be a decimal integer");
        }
        Integer iterations = parseParameter(parameters[1].substring(2));
        if (iterations == null) {
            return credential(username, "Argon2id t must be a decimal integer");
        }
        Integer parallelism = parseParameter(parameters[2].substring(2));
        if (parallelism == null) {
            return credential(username, "Argon2id p must be a decimal integer");
        }

        String workError = validateWorkBounds(username, memory, iterations, parallelism);
        if (workError != null) {
            return workError;
        }
        String saltError =
                validateBase64Field(
                        username,
                        "salt",
                        matcher.group(3),
                        MIN_ARGON2_SALT_LENGTH_BYTES,
                        MAX_ARGON2_SALT_LENGTH_BYTES);
        if (saltError != null) {
            return saltError;
        }
        return validateBase64Field(
                username,
                "digest",
                matcher.group(4),
                MIN_ARGON2_DIGEST_LENGTH_BYTES,
                MAX_ARGON2_DIGEST_LENGTH_BYTES);
    }

    private static String validateParameterShape(String username, String value) {
        String[] parameters = value.split(PARAMETER_SEPARATOR, -1);
        if (parameters.length == 2
                && parameters[0].startsWith(MEMORY_PARAMETER)
                && parameters[1].startsWith(ITERATION_PARAMETER)) {
            return credential(
                    username,
                    "Argon2id p parameter is required ("
                            + MIN_ARGON2_PARALLELISM
                            + " through "
                            + MAX_ARGON2_PARALLELISM
                            + ")");
        }
        if (parameters.length != 3
                || !parameters[0].startsWith(MEMORY_PARAMETER)
                || !parameters[1].startsWith(ITERATION_PARAMETER)
                || !parameters[2].startsWith(PARALLELISM_PARAMETER)) {
            return credential(
                    username, "Argon2id parameters must be exactly m, t, p in that order");
        }
        return null;
    }

    private static String validateWorkBounds(
            String username, int memory, int iterations, int parallelism) {
        if (parallelism < MIN_ARGON2_PARALLELISM || parallelism > MAX_ARGON2_PARALLELISM) {
            return credential(
                    username,
                    "Argon2id p must be between "
                            + range(MIN_ARGON2_PARALLELISM, MAX_ARGON2_PARALLELISM));
        }
        if (iterations < MIN_ARGON2_ITERATIONS || iterations > MAX_ARGON2_ITERATIONS) {
            return credential(
                    username,
                    "Argon2id t must be between "
                            + range(MIN_ARGON2_ITERATIONS, MAX_ARGON2_ITERATIONS));
        }
        int minimumMemory = ARGON2_MIN_MEMORY_PER_LANE_KIB * parallelism;
        if (memory < minimumMemory || memory > MAX_ARGON2_MEMORY_KIB) {
            return credential(
                    username,
                    "Argon2id m must be between "
                            + range(minimumMemory, MAX_ARGON2_MEMORY_KIB)
                            + " KiB (8*p minimum)");
        }
        return null;
    }

    private static Integer parseParameter(String value) {
        if (!DECIMAL_INTEGER.matcher(value).matches()) {
            return null;
        }
        try {
            return Integer.valueOf(value);
        } catch (NumberFormatException _) {
            return null;
        }
    }

    private static String validateBase64Field(
            String username, String field, String value, int minimumLength, int maximumLength) {
        int minimumEncodedLength = (4 * minimumLength + 2) / 3;
        int maximumEncodedLength = (4 * maximumLength + 2) / 3;
        if (value.length() < minimumEncodedLength || value.length() > maximumEncodedLength) {
            return base64LengthError(username, field, minimumLength, maximumLength);
        }
        if (!UNPADDED_BASE64.matcher(value).matches()) {
            return base64LengthError(username, field, minimumLength, maximumLength);
        }
        try {
            byte[] decoded = Base64.getDecoder().decode(value);
            if (!Base64.getEncoder().withoutPadding().encodeToString(decoded).equals(value)) {
                return base64LengthError(username, field, minimumLength, maximumLength);
            }
            int decodedLength = decoded.length;
            if (decodedLength < minimumLength || decodedLength > maximumLength) {
                return base64LengthError(username, field, minimumLength, maximumLength);
            }
        } catch (IllegalArgumentException _) {
            return base64LengthError(username, field, minimumLength, maximumLength);
        }
        return null;
    }

    private static String base64LengthError(
            String username, String field, int minimumLength, int maximumLength) {
        return credential(
                username,
                "Argon2id "
                        + field
                        + " must be unpadded base64 encoding "
                        + minimumLength
                        + " to "
                        + maximumLength
                        + " bytes");
    }

    private static String credential(String username, String message) {
        return "administratorCredentials." + username + ".hashedPassword " + message;
    }

    private static String range(int minimum, int maximum) {
        return minimum + " and " + maximum;
    }
}
