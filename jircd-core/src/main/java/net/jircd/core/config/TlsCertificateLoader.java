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

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.Signature;
import java.security.SignatureException;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.interfaces.RSAKey;
import java.security.spec.InvalidKeySpecException;
import java.security.spec.MGF1ParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.PSSParameterSpec;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;

/**
 * Loads a {@link ServerConfiguration.Listener}'s explicitly configured certificate — a PEM
 * certificate/chain and private key pair, or a PKCS12 keystore — into a {@link KeyStore}
 * (004-fix-tls-certificate FR-001, FR-002, FR-005). Lives in {@code config}, not {@code session},
 * so both {@link ConfigurationLoader} (eager startup validation, FR-006) and {@code
 * net.jircd.core.session.TlsSupport} (actual {@code SSLContext} construction) can depend on it
 * without introducing a {@code config}→{@code session} package cycle.
 */
public final class TlsCertificateLoader {

    private static final String RSASSA_PSS = "RSASSA-PSS";
    private static final String PEM_KEY_HEADER = "-----BEGIN PRIVATE KEY-----";
    private static final String PEM_KEY_FOOTER = "-----END PRIVATE KEY-----";
    private static final String ENCRYPTED_PEM_KEY_HEADER = "-----BEGIN ENCRYPTED PRIVATE KEY-----";
    private static final String LEGACY_PEM_KEY_HEADER = "-----BEGIN RSA PRIVATE KEY-----";

    /** The password used for the in-memory {@link KeyStore} entry the PEM form builds. */
    public static final char[] PEM_KEY_PASSWORD = new char[0];

    private TlsCertificateLoader() {}

    /**
     * @return {@code listener.keystorePassword()} as a char array. No default is substituted —
     *     {@code "changeit"}-style well-known defaults are exactly the kind of credential that
     *     defeats a PKCS12 keystore's own password-based encryption of its private key entry;
     *     {@link ConfigurationLoader} already guarantees a {@code keystorePath} listener has a
     *     non-null password before this is ever called.
     */
    public static char[] keystorePassword(ServerConfiguration.Listener listener) {
        return listener.keystorePassword().toCharArray();
    }

    /**
     * Loads {@code listener}'s configured certificate — {@link
     * ServerConfiguration.Listener#keystorePath()} if present, otherwise the PEM pair — into a
     * {@link KeyStore}. Callers already know exactly one form is present (validated by {@link
     * ConfigurationLoader#load}) before this is ever called.
     */
    public static KeyStore load(ServerConfiguration.Listener listener)
            throws GeneralSecurityException, IOException {
        return listener.keystorePath() != null
                ? loadPkcs12Keystore(listener.keystorePath(), keystorePassword(listener))
                : buildPemKeyStore(listener.certPath(), listener.keyPath());
    }

    private static KeyStore loadPkcs12Keystore(String path, char[] password)
            throws GeneralSecurityException, IOException {
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(Path.of(path))) {
            keyStore.load(in, password);
        }
        boolean hasKeyEntry = false;
        for (String alias : Collections.list(keyStore.aliases())) {
            if (!keyStore.entryInstanceOf(alias, KeyStore.PrivateKeyEntry.class)) {
                continue;
            }
            hasKeyEntry = true;
            Key key = keyStore.getKey(alias, password);
            Certificate[] chain = keyStore.getCertificateChain(alias);
            if (key instanceof PrivateKey privateKey && chain != null && chain.length > 0) {
                requireKeyMatchesLeaf(privateKey, chain[0], path, "");
            }
        }
        if (!hasKeyEntry) {
            throw new GeneralSecurityException(
                    "PKCS12 keystore at " + path + " has no private key entry");
        }
        return keyStore;
    }

    /**
     * Parses the certificate and private key directly from their PEM files and assembles an
     * in-memory PKCS12 {@link KeyStore} — no temp file is ever written.
     */
    private static KeyStore buildPemKeyStore(String certPath, String keyPath)
            throws GeneralSecurityException, IOException {
        Collection<? extends Certificate> certificates;
        try (InputStream in = Files.newInputStream(Path.of(certPath))) {
            certificates = CertificateFactory.getInstance("X.509").generateCertificates(in);
        }
        if (certificates.isEmpty()) {
            throw new GeneralSecurityException(
                    "PEM certificate file at " + certPath + " contains no certificate");
        }
        // File order is kept, no path building: the file must list the leaf first, then its
        // intermediates (certbot's fullchain.pem layout).
        Certificate[] chain = certificates.toArray(new Certificate[0]);
        PrivateKey privateKey = readPemPrivateKey(Path.of(keyPath));
        requireKeyMatchesLeaf(
                privateKey,
                chain[0],
                certPath,
                " — the file must list the server certificate first, then its intermediates");

        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        keyStore.load(null, null);
        keyStore.setKeyEntry("jircd", privateKey, PEM_KEY_PASSWORD, chain);
        return keyStore;
    }

    private static String probeAlgorithm(PrivateKey privateKey) {
        return switch (privateKey.getAlgorithm()) {
            case "EC" -> "SHA256withECDSA";
            case "RSA" -> "SHA256withRSA";
            case RSASSA_PSS -> RSASSA_PSS;
            case "EdDSA", "Ed25519", "Ed448" -> "EdDSA";
            default -> null;
        };
    }

    /**
     * The parameters to probe an RSASSA-PSS key with. A key can be restricted to one hash, so its
     * own parameters come first, then the certificate's; unrestricted keys take any. The salt is
     * always as long as the digest, as in TLS: a restriction's salt length is only a minimum, and
     * one above the digest length fails the probe as it would every handshake.
     */
    private static PSSParameterSpec pssParameters(PrivateKey privateKey, PublicKey publicKey)
            throws NoSuchAlgorithmException {
        PSSParameterSpec chosen =
                new PSSParameterSpec(
                        "SHA-256",
                        "MGF1",
                        MGF1ParameterSpec.SHA256,
                        32,
                        PSSParameterSpec.TRAILER_FIELD_BC);
        if (privateKey instanceof RSAKey key && key.getParams() instanceof PSSParameterSpec own) {
            chosen = own;
        } else if (publicKey instanceof RSAKey key
                && key.getParams() instanceof PSSParameterSpec certified) {
            chosen = certified;
        }
        return new PSSParameterSpec(
                chosen.getDigestAlgorithm(),
                chosen.getMGFAlgorithm(),
                chosen.getMGFParameters(),
                MessageDigest.getInstance(chosen.getDigestAlgorithm()).getDigestLength(),
                chosen.getTrailerField());
    }

    /**
     * Rejects a key (PEM or PKCS12 entry) that cannot sign for the first (leaf) certificate, by
     * signing a probe with the key and verifying it with the certificate's public key. Without this
     * a file that lists a CA before the leaf would load and then fail every handshake.
     */
    private static void requireKeyMatchesLeaf(
            PrivateKey privateKey, Certificate leaf, String file, String hint)
            throws GeneralSecurityException {
        String algorithm = probeAlgorithm(privateKey);
        if (algorithm == null) {
            // A key type we cannot probe generically is not checked.
            return;
        }
        byte[] probe = {1, 2, 3, 4};
        String mismatch = "private key does not match the first certificate in " + file + hint;
        boolean pss = RSASSA_PSS.equals(algorithm);
        // TLS fails every handshake of an RSASSA-PSS key with a plain RSA certificate, although
        // a probe signature verifies when both have the same modulus.
        if (pss && !RSASSA_PSS.equals(leaf.getPublicKey().getAlgorithm())) {
            throw new GeneralSecurityException(mismatch);
        }
        // A missing algorithm or another setup failure propagates with its own message. Only
        // the outcomes of an incompatible key and certificate count as a mismatch.
        Signature signer = Signature.getInstance(algorithm);
        Signature verifier = Signature.getInstance(algorithm);
        if (pss) {
            PSSParameterSpec parameters = pssParameters(privateKey, leaf.getPublicKey());
            signer.setParameter(parameters);
            verifier.setParameter(parameters);
        }
        try {
            signer.initSign(privateKey);
            signer.update(probe);
            byte[] signature = signer.sign();
            verifier.initVerify(leaf.getPublicKey());
            verifier.update(probe);
            if (!verifier.verify(signature)) {
                throw new GeneralSecurityException(mismatch);
            }
        } catch (InvalidKeyException | SignatureException e) {
            throw new GeneralSecurityException(mismatch, e);
        }
    }

    /**
     * Reads a PKCS#8-encoded, unencrypted private key (the format Let's Encrypt/certbot's own
     * {@code privkey.pem} uses by default, research.md "PEM parsing") — a passphrase-encrypted key
     * or the legacy PKCS#1 format are both out of scope, but rejected with a specific, actionable
     * message rather than a generic parse failure.
     */
    private static PrivateKey readPemPrivateKey(Path path)
            throws GeneralSecurityException, IOException {
        String pem = Files.readString(path);
        if (pem.contains(ENCRYPTED_PEM_KEY_HEADER)) {
            throw new GeneralSecurityException(
                    "PEM private key at "
                            + path
                            + " is passphrase-encrypted, which jircd does not support — decrypt it first,"
                            + " e.g. 'openssl pkcs8 -in <key> -topk8 -nocrypt -out <output>'");
        }
        if (pem.contains(LEGACY_PEM_KEY_HEADER)) {
            throw new GeneralSecurityException(
                    "PEM private key at "
                            + path
                            + " is in the legacy PKCS#1 format, which jircd does not support — convert it"
                            + " first, e.g. 'openssl pkcs8 -in <key> -topk8 -nocrypt -out <output>'");
        }
        if (!pem.contains(PEM_KEY_HEADER)) {
            throw new GeneralSecurityException(
                    "PEM private key at " + path + " is not in a recognized PKCS#8 PEM format");
        }

        String base64 =
                pem.replace(PEM_KEY_HEADER, "").replace(PEM_KEY_FOOTER, "").replaceAll("\\s", "");
        byte[] der = Base64.getDecoder().decode(base64);
        PKCS8EncodedKeySpec keySpec = new PKCS8EncodedKeySpec(der);
        try {
            return KeyFactory.getInstance("RSA").generatePrivate(keySpec);
        } catch (InvalidKeySpecException _) {
            return KeyFactory.getInstance("EC").generatePrivate(keySpec);
        }
    }
}
