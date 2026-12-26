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
import java.security.cert.X509Certificate;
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
    private final KeyStore serverKeys;
    private final char[] password;

    private ThrowawayCertificate(KeyStore serverKeys, char[] password) {
        this.serverKeys = serverKeys;
        this.password = password;
    }

    /** {@code name} tells several certificates in one directory apart. */
    static ThrowawayCertificate madeIn(Path directory, String name) throws Exception {
        char[] password = randomPassword();
        Path keyStoreFile = directory.resolve(name + ".p12");
        Path log = directory.resolve(name + "-keytool.log");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        Process keytoolRun = new ProcessBuilder(List.of(keytool.toString(), "-genkeypair",
                "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=" + name, "-ext", "SAN=ip:127.0.0.1,dns:localhost", "-validity", "1",
                "-storetype", "PKCS12", "-keystore", keyStoreFile.toString(),
                "-storepass", new String(password), "-keypass", new String(password)))
                .redirectErrorStream(true)
                .redirectOutput(log.toFile())
                .start();
        assertTrue(keytoolRun.waitFor(60, TimeUnit.SECONDS), "keytool finished");
        assertEquals(0, keytoolRun.exitValue(), () -> read(log));
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keyStoreFile)) {
            keyStore.load(in, password);
        }
        return new ThrowawayCertificate(keyStore, password);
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
        return CertificateAndKey.of(certificate(), (PrivateKey) serverKeys.getKey("server", password));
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
        KeyStore trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("server", serverKeys.getCertificate("server"));
        TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(trusted);
        SSLContext tls = SSLContext.getInstance("TLS");
        tls.init(null, trustManagers.getTrustManagers(), null);
        return tls;
    }
}
