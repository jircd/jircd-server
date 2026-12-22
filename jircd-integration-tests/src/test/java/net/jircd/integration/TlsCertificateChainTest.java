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
package net.jircd.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.X509Certificate;
import net.jircd.core.config.ConfigurationException;
import net.jircd.core.config.TlsCertificateLoader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * #167: a PEM {@code certPath} holding a chain (leaf first, then intermediates) presents the whole
 * chain, not only its first certificate.
 */
@Timeout(60)
class TlsCertificateChainTest {

    @TempDir static Path dir;

    private static TestPki pki;
    private static Path keyFile;

    @BeforeAll
    static void generatePki() throws Exception {
        pki = TestPki.generate(dir);
        keyFile = Files.writeString(dir.resolve("leaf-key.pem"), pki.leafKeyPem);
    }

    private static String yaml(Path certFile) {
        return "serverName: test.jircd.local\n"
                + "listeners:\n"
                + "  - port: 0\n"
                + "    bindAddress: 127.0.0.1\n"
                + "    tls: true\n"
                + "    certPath: \""
                + certFile
                + "\"\n"
                + "    keyPath: \""
                + keyFile
                + "\"\n";
    }

    private static Path chainFile(String name, String... pems) throws Exception {
        return Files.writeString(dir.resolve(name), String.join("\n", pems));
    }

    @Test
    void theKeyEntryHoldsEveryCertificateOfTheFileInOrderLeafFirst() throws Exception {
        Path chain = chainFile("full.pem", pki.leafPem, pki.intermediatePem, pki.rootPem);
        KeyStore keyStore = TlsCertificateLoader.load(listener(chain));

        var loaded = keyStore.getCertificateChain("jircd");
        assertThat(loaded).hasSize(3);
        assertThat(((X509Certificate) loaded[0]).getSubjectX500Principal().getName())
                .isEqualTo("CN=localhost");
        assertThat(((X509Certificate) loaded[1]).getSubjectX500Principal().getName())
                .isEqualTo("CN=Test Intermediate");
        assertThat(((X509Certificate) loaded[2]).getSubjectX500Principal().getName())
                .isEqualTo("CN=Test Root");
    }

    @Test
    void theServerPresentsTheWholeChainOnTheWire() throws Exception {
        Path chain = chainFile("wire.pem", pki.leafPem, pki.intermediatePem);
        try (TestServer server = TestServer.start(yaml(chain));
                RawIrcClient client = RawIrcClient.connectTls(server.tlsPort())) {
            var presented = client.peerCertificateChain();
            assertThat(presented).hasSize(2);
            assertThat(((X509Certificate) presented[0]).getSubjectX500Principal().getName())
                    .isEqualTo("CN=localhost");
            assertThat(((X509Certificate) presented[1]).getSubjectX500Principal().getName())
                    .isEqualTo("CN=Test Intermediate");
        }
    }

    @Test
    void aSingleCertificateFileStillWorks() throws Exception {
        Path single = chainFile("single.pem", pki.leafPem);
        try (TestServer server = TestServer.start(yaml(single));
                RawIrcClient client = RawIrcClient.connectTls(server.tlsPort())) {
            assertThat(client.peerCertificateChain()).hasSize(1);
        }
    }

    @Test
    void aKeyThatMatchesOnlyALaterCertificateIsRejected() throws Exception {
        // CA first, leaf second: the key belongs to the second certificate, so serving the file
        // would present the CA as the server certificate with a key that can't sign for it.
        Path wrongOrder = chainFile("wrong-order.pem", pki.intermediatePem, pki.leafPem);
        assertThatThrownBy(() -> TestServer.start(yaml(wrongOrder)))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("does not match the first certificate");
    }

    @Test
    void anRsaKeyForAnEcLeafIsReportedAsAMismatchWithItsCause() throws Exception {
        var generator = java.security.KeyPairGenerator.getInstance("RSA");
        generator.initialize(2048);
        byte[] der = generator.generateKeyPair().getPrivate().getEncoded();
        Path rsaKey = Files.writeString(dir.resolve("rsa-key.pem"), TestPki.pkcs8Pem(der));
        Path chain = chainFile("rsa-mismatch.pem", pki.leafPem, pki.intermediatePem);
        var listener =
                new net.jircd.core.config.ServerConfiguration.Listener(
                        0,
                        true,
                        java.net.InetAddress.getLoopbackAddress(),
                        chain.toString(),
                        rsaKey.toString(),
                        null,
                        null,
                        50);
        assertThatThrownBy(() -> TlsCertificateLoader.load(listener))
                .hasMessageContaining("does not match the first certificate");
    }

    @Test
    void aFileWithNoCertificateIsRejected() throws Exception {
        Path empty = chainFile("empty.pem", "not a certificate\n");
        assertThatThrownBy(() -> TestServer.start(yaml(empty)))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("invalid TLS certificate configuration");
    }

    @Test
    void anEmptyCertificateFileIsRejected() throws Exception {
        Path empty = Files.writeString(dir.resolve("zero.pem"), "");
        assertThatThrownBy(() -> TestServer.start(yaml(empty)))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("contains no certificate");
    }

    private static Path pkcs12(String name, java.security.PrivateKey key, String... certPems)
            throws Exception {
        var factory = java.security.cert.CertificateFactory.getInstance("X.509");
        var chain = new java.security.cert.Certificate[certPems.length];
        for (int i = 0; i < certPems.length; i++) {
            chain[i] =
                    factory.generateCertificate(
                            new java.io.ByteArrayInputStream(
                                    certPems[i].getBytes(
                                            java.nio.charset.StandardCharsets.US_ASCII)));
        }
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        if (key != null) {
            // setKeyEntry does not check that the key belongs to the chain's first certificate.
            store.setKeyEntry("jircd", key, "changeit".toCharArray(), chain);
        } else {
            store.setCertificateEntry("jircd", chain[0]);
        }
        Path file = dir.resolve(name);
        try (var out = Files.newOutputStream(file)) {
            store.store(out, "changeit".toCharArray());
        }
        return file;
    }

    private static net.jircd.core.config.ServerConfiguration.Listener keystoreListener(Path file) {
        return new net.jircd.core.config.ServerConfiguration.Listener(
                0,
                true,
                java.net.InetAddress.getLoopbackAddress(),
                null,
                null,
                file.toString(),
                "changeit",
                50);
    }

    private static java.security.PrivateKey leafKey() throws Exception {
        String base64 =
                pki.leafKeyPem
                        .replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "")
                        .replaceAll("\\s", "");
        return java.security.KeyFactory.getInstance("EC")
                .generatePrivate(
                        new java.security.spec.PKCS8EncodedKeySpec(
                                java.util.Base64.getDecoder().decode(base64)));
    }

    @Test
    void aPkcs12KeyThatDoesNotMatchItsCertificateIsRejected() throws Exception {
        var other = java.security.KeyPairGenerator.getInstance("EC");
        other.initialize(256);
        Path file = pkcs12("mismatch.p12", other.generateKeyPair().getPrivate(), pki.leafPem);
        assertThatThrownBy(() -> TlsCertificateLoader.load(keystoreListener(file)))
                .hasMessageContaining("does not match the first certificate")
                .hasMessageContaining("mismatch.p12");
    }

    @Test
    void aValidPkcs12KeystoreStillLoads() throws Exception {
        Path file = pkcs12("valid.p12", leafKey(), pki.leafPem, pki.intermediatePem);
        KeyStore loaded = TlsCertificateLoader.load(keystoreListener(file));
        assertThat(loaded.getCertificateChain("jircd")).hasSize(2);
    }

    @Test
    void aPkcs12KeystoreWithNoKeyEntryIsRejected() throws Exception {
        Path file = pkcs12("no-key.p12", null, pki.leafPem);
        assertThatThrownBy(() -> TlsCertificateLoader.load(keystoreListener(file)))
                .hasMessageContaining("no private key entry")
                .hasMessageContaining("no-key.p12");
    }

    @Test
    void aMatchingEd25519Pkcs12KeystoreStillLoads() throws Exception {
        var id = TestPki.generateSelfSigned(dir, "ed-valid", "Ed25519");
        Path file = pkcs12("ed-valid-ks.p12", id.key(), id.certPem());
        KeyStore loaded = TlsCertificateLoader.load(keystoreListener(file));
        assertThat(loaded.getCertificateChain("jircd")).hasSize(1);
    }

    @Test
    void anEd25519KeyForAnotherEd25519CertificateIsRejected() throws Exception {
        var a = TestPki.generateSelfSigned(dir, "ed-a", "Ed25519");
        var b = TestPki.generateSelfSigned(dir, "ed-b", "Ed25519");
        Path file = pkcs12("ed-mismatch.p12", a.key(), b.certPem());
        assertThatThrownBy(() -> TlsCertificateLoader.load(keystoreListener(file)))
                .hasMessageContaining("does not match the first certificate")
                .hasMessageContaining("ed-mismatch.p12");
    }

    @Test
    void aMatchingRsassaPssPkcs12KeystoreStillLoads() throws Exception {
        var id = TestPki.generateSelfSigned(dir, "pss-valid", "RSASSA-PSS");
        Path file = pkcs12("pss-valid-ks.p12", id.key(), id.certPem());
        KeyStore loaded = TlsCertificateLoader.load(keystoreListener(file));
        assertThat(loaded.getCertificateChain("jircd")).hasSize(1);
    }

    @Test
    void anRsassaPssKeyForAnotherRsassaPssCertificateIsRejected() throws Exception {
        var a = TestPki.generateSelfSigned(dir, "pss-a", "RSASSA-PSS");
        var b = TestPki.generateSelfSigned(dir, "pss-b", "RSASSA-PSS");
        Path file = pkcs12("pss-mismatch.p12", a.key(), b.certPem());
        var listener = keystoreListener(file);
        assertThatThrownBy(() -> TlsCertificateLoader.load(listener))
                .hasMessageContaining("does not match the first certificate")
                .hasMessageContaining("pss-mismatch.p12");
    }

    /**
     * The fixture's key is restricted to SHA-384, which keytool cannot make. It was generated in
     * {@code src/test/resources/tls} with:
     *
     * <pre>
     * openssl genpkey -algorithm RSA-PSS -pkeyopt rsa_keygen_bits:2048 \
     *     -pkeyopt rsa_pss_keygen_md:sha384 -pkeyopt rsa_pss_keygen_mgf1_md:sha384 \
     *     -pkeyopt rsa_pss_keygen_saltlen:48 -out pss.key
     * openssl req -x509 -new -key pss.key -sha384 -subj /CN=localhost -days 36500 -out pss.crt
     * openssl pkcs12 -export -inkey pss.key -in pss.crt -name jircd \
     *     -passout pass:changeit -out rsassa-pss-sha384.p12
     * rm pss.key pss.crt
     * </pre>
     */
    @Test
    void aMatchingSha384RestrictedRsassaPssKeystoreStillLoads() throws Exception {
        Path file = Path.of(getClass().getResource("/tls/rsassa-pss-sha384.p12").toURI());
        KeyStore loaded = TlsCertificateLoader.load(keystoreListener(file));
        assertThat(loaded.getCertificateChain("jircd")).hasSize(1);
    }

    /** Same modulus, so a signature would verify, but TLS refuses the pair on every handshake. */
    @Test
    void anRsassaPssKeyForAPlainRsaCertificateOfTheSameModulusIsRejected() throws Exception {
        var rsa = TestPki.generateSelfSigned(dir, "pss-rsa", "RSA");
        var crt = (java.security.interfaces.RSAPrivateCrtKey) rsa.key();
        var pssKey = rsassaPssKey(crt, null);
        Path file = pkcs12("pss-rsa-cert.p12", pssKey, rsa.certPem());
        var listener = keystoreListener(file);
        assertThatThrownBy(() -> TlsCertificateLoader.load(listener))
                .hasMessageContaining("does not match the first certificate")
                .hasMessageContaining("pss-rsa-cert.p12");
    }

    /** The same RSA key as an RSASSA-PSS key with the given restrictions, or none. */
    private static java.security.PrivateKey rsassaPssKey(
            java.security.interfaces.RSAPrivateCrtKey crt,
            java.security.spec.PSSParameterSpec restriction)
            throws Exception {
        return java.security.KeyFactory.getInstance("RSASSA-PSS")
                .generatePrivate(
                        new java.security.spec.RSAPrivateCrtKeySpec(
                                crt.getModulus(),
                                crt.getPublicExponent(),
                                crt.getPrivateExponent(),
                                crt.getPrimeP(),
                                crt.getPrimeQ(),
                                crt.getPrimeExponentP(),
                                crt.getPrimeExponentQ(),
                                crt.getCrtCoefficient(),
                                restriction));
    }

    /**
     * A keystore of the SHA-384 fixture, its certificate (minimum salt 48) and its re-salted key.
     */
    private Path resaltedSha384Keystore(int minimumSalt) throws Exception {
        KeyStore fixture = KeyStore.getInstance("PKCS12");
        try (var in = getClass().getResourceAsStream("/tls/rsassa-pss-sha384.p12")) {
            fixture.load(in, "changeit".toCharArray());
        }
        var key =
                (java.security.interfaces.RSAPrivateCrtKey)
                        fixture.getKey("jircd", "changeit".toCharArray());
        var restriction =
                new java.security.spec.PSSParameterSpec(
                        "SHA-384",
                        "MGF1",
                        java.security.spec.MGF1ParameterSpec.SHA384,
                        minimumSalt,
                        java.security.spec.PSSParameterSpec.TRAILER_FIELD_BC);
        String certPem =
                "-----BEGIN CERTIFICATE-----\n"
                        + java.util.Base64.getMimeEncoder()
                                .encodeToString(fixture.getCertificate("jircd").getEncoded())
                        + "\n-----END CERTIFICATE-----\n";
        return pkcs12("pss-salt-" + minimumSalt + ".p12", rsassaPssKey(key, restriction), certPem);
    }

    /** TLS signs with a salt as long as the digest, so a lower minimum on the key is harmless. */
    @ParameterizedTest
    @ValueSource(ints = {20, 32})
    void anRsassaPssKeyWithALowerMinimumSaltThanItsCertificateStillLoads(int minimumSalt)
            throws Exception {
        Path file = resaltedSha384Keystore(minimumSalt);
        KeyStore loaded = TlsCertificateLoader.load(keystoreListener(file));
        assertThat(loaded.getCertificateChain("jircd")).hasSize(1);
    }

    @Test
    void anRsassaPssKeyWhoseMinimumSaltExceedsTheDigestLengthIsRejected() throws Exception {
        var listener = keystoreListener(resaltedSha384Keystore(64));
        assertThatThrownBy(() -> TlsCertificateLoader.load(listener))
                .hasMessageContaining("does not match the first certificate");
    }

    @Test
    void aKeystoreHoldingOnlyASecretKeyIsRejected() throws Exception {
        Path file = dir.resolve("secret-only.p12");
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        store.setEntry(
                "secret",
                new KeyStore.SecretKeyEntry(
                        new javax.crypto.spec.SecretKeySpec(new byte[16], "AES")),
                new KeyStore.PasswordProtection("changeit".toCharArray()));
        try (var out = Files.newOutputStream(file)) {
            store.store(out, "changeit".toCharArray());
        }
        assertThatThrownBy(() -> TlsCertificateLoader.load(keystoreListener(file)))
                .hasMessageContaining("has no private key entry")
                .hasMessageContaining("secret-only.p12");
    }

    @Test
    void aSecretKeyEntryNextToAPrivateKeyEntryStillLoads() throws Exception {
        Path file = dir.resolve("mixed.p12");
        KeyStore store = KeyStore.getInstance("PKCS12");
        store.load(null, null);
        var factory = java.security.cert.CertificateFactory.getInstance("X.509");
        var leaf =
                factory.generateCertificate(
                        new java.io.ByteArrayInputStream(
                                pki.leafPem.getBytes(java.nio.charset.StandardCharsets.US_ASCII)));
        store.setKeyEntry(
                "jircd",
                leafKey(),
                "changeit".toCharArray(),
                new java.security.cert.Certificate[] {leaf});
        store.setEntry(
                "secret",
                new KeyStore.SecretKeyEntry(
                        new javax.crypto.spec.SecretKeySpec(new byte[16], "AES")),
                new KeyStore.PasswordProtection("changeit".toCharArray()));
        try (var out = Files.newOutputStream(file)) {
            store.store(out, "changeit".toCharArray());
        }
        assertThat(TlsCertificateLoader.load(keystoreListener(file)).getCertificateChain("jircd"))
                .hasSize(1);
    }

    private static net.jircd.core.config.ServerConfiguration.Listener listener(Path certFile) {
        return new net.jircd.core.config.ServerConfiguration.Listener(
                0,
                true,
                java.net.InetAddress.getLoopbackAddress(),
                certFile.toString(),
                keyFile.toString(),
                null,
                null,
                50);
    }
}
