package io.github.rhauswald.leanhttp.jdkhttpserver;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A certificate for 127.0.0.1 and localhost with its key, made by the JDK's keytool for one test run only, with a
 * random password and valid one day. Nothing of it is committed.
 */
final class ThrowawayCertificate {
    private final Path directory;
    private final String name;
    private final KeyStore serverKeys;
    private final char[] password;

    private ThrowawayCertificate(Path directory, String name, KeyStore serverKeys, char[] password) {
        this.directory = directory;
        this.name = name;
        this.serverKeys = serverKeys;
        this.password = password;
    }

    /** {@code name} tells several certificates in one directory apart. */
    static ThrowawayCertificate madeIn(Path directory, String name) throws Exception {
        char[] password = randomPassword();
        Path keyStoreFile = keyStoreFileOf(directory, name);
        runKeytool(directory.resolve(name + "-keytool.log"), "-genkeypair",
                "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=" + name, "-ext", "SAN=ip:127.0.0.1,dns:localhost", "-validity", "1",
                "-storetype", "PKCS12", "-keystore", keyStoreFile.toString(),
                "-storepass", new String(password), "-keypass", new String(password));
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keyStoreFile)) {
            keyStore.load(in, password);
        }
        return new ThrowawayCertificate(directory, name, keyStore, password);
    }

    private static Path keyStoreFileOf(Path directory, String name) {
        return directory.resolve(name + ".p12");
    }

    private static void runKeytool(Path log, String... arguments) throws Exception {
        List<String> command = new ArrayList<>();
        command.add(Path.of(System.getProperty("java.home"), "bin", "keytool").toString());
        command.addAll(List.of(arguments));
        Process keytoolRun = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        assertTrue(keytoolRun.waitFor(60, TimeUnit.SECONDS), "keytool finished");
        assertEquals(0, keytoolRun.exitValue(), () -> read(log));
    }

    static ThrowawayCertificate madeIn(Path directory) throws Exception {
        return madeIn(directory, "localhost");
    }

    private static char[] randomPassword() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes).toCharArray();
    }

    private static String read(Path log) {
        try {
            return Files.readString(log);
        } catch (IOException unreadable) {
            return "keytool failed, no log";
        }
    }

    X509Certificate certificate() throws Exception {
        return (X509Certificate) serverKeys.getCertificate("server");
    }

    CertificateAndKey withItsKey() throws Exception {
        return CertificateAndKey.of(certificate(), key());
    }

    PrivateKey key() throws Exception {
        return (PrivateKey) serverKeys.getKey("server", password);
    }

    /**
     * The same key with a certificate that {@code issuer} vouches for, and the issuer's own certificate after
     * it: a chain of two.
     */
    CertificateAndKey withItsKeyAndACertificateIssuedBy(ThrowawayCertificate issuer) throws Exception {
        Path request = directory.resolve(name + "-request.pem");
        Path issued = directory.resolve(name + "-issued-by-" + issuer.name + ".pem");
        runKeytool(directory.resolve(name + "-request-keytool.log"), "-certreq", "-alias", "server",
                "-keystore", keyStoreFileOf(directory, name).toString(), "-storepass", new String(password),
                "-file", request.toString());
        runKeytool(directory.resolve(name + "-issue-keytool.log"), "-gencert", "-alias", "server",
                "-keystore", keyStoreFileOf(issuer.directory, issuer.name).toString(),
                "-storepass", new String(issuer.password), "-infile", request.toString(),
                "-outfile", issued.toString(), "-rfc", "-validity", "1",
                "-ext", "SAN=ip:127.0.0.1,dns:localhost");
        try (InputStream in = Files.newInputStream(issued)) {
            X509Certificate issuedCertificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                    .generateCertificate(in);
            return new CertificateAndKey(List.of(issuedCertificate, issuer.certificate()), key());
        }
    }

    /** What a server that sets TLS up itself shows it with. */
    SSLContext forTheServer() throws Exception {
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(serverKeys, password);
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(keyManagers.getKeyManagers(), null, null);
        return tls;
    }

    /** What a client uses that trusts this certificate and no other. */
    SSLContext forAClientTrustingOnlyIt() throws Exception {
        return forAClientTrustingOnly(certificate());
    }

    static SSLContext forAClientTrustingOnly(X509Certificate certificate) throws Exception {
        KeyStore trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("server", certificate);
        TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(trusted);
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, trustManagers.getTrustManagers(), null);
        return tls;
    }
}
