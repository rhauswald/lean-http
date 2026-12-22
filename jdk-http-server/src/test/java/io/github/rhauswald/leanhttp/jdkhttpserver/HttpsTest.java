package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.LeanHttp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.TimeUnit;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** HTTPS with a throwaway certificate made by the JDK's keytool for this test run only. */
class HttpsTest {

    private static char[] randomPassword() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return HexFormat.of().formatHex(bytes).toCharArray();
    }

    private static KeyStore throwawayKeyStore(Path directory, char[] password) throws Exception {
        Path keyStoreFile = directory.resolve("throwaway.p12");
        Path keytool = Path.of(System.getProperty("java.home"), "bin", "keytool");
        Process keytoolRun = new ProcessBuilder(List.of(keytool.toString(), "-genkeypair",
                "-alias", "server", "-keyalg", "EC", "-groupname", "secp256r1",
                "-dname", "CN=localhost", "-ext", "SAN=ip:127.0.0.1,dns:localhost", "-validity", "1",
                "-storetype", "PKCS12", "-keystore", keyStoreFile.toString(),
                "-storepass", new String(password), "-keypass", new String(password)))
                .redirectErrorStream(true)
                .redirectOutput(directory.resolve("keytool.log").toFile())
                .start();
        assertTrue(keytoolRun.waitFor(60, TimeUnit.SECONDS), "keytool finished");
        assertEquals(0, keytoolRun.exitValue(), () -> readLog(directory));
        KeyStore keyStore = KeyStore.getInstance("PKCS12");
        try (InputStream in = Files.newInputStream(keyStoreFile)) {
            keyStore.load(in, password);
        }
        return keyStore;
    }

    private static String readLog(Path directory) {
        try {
            return Files.readString(directory.resolve("keytool.log"));
        } catch (java.io.IOException unreadable) {
            return "keytool failed, no log";
        }
    }

    @Test
    void r11_the_jdk_server_answers_over_https(@TempDir Path directory) throws Exception {
        char[] password = randomPassword();
        KeyStore serverKeys = throwawayKeyStore(directory, password);
        KeyManagerFactory keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        keyManagers.init(serverKeys, password);
        SSLContext serverTls = SSLContext.getInstance("TLS");
        serverTls.init(keyManagers.getKeyManagers(), null, null);
        KeyStore trusted = KeyStore.getInstance("PKCS12");
        trusted.load(null, null);
        trusted.setCertificateEntry("server", serverKeys.getCertificate("server"));
        TrustManagerFactory trustManagers = TrustManagerFactory.getInstance(
                TrustManagerFactory.getDefaultAlgorithm());
        trustManagers.init(trusted);
        SSLContext clientTls = SSLContext.getInstance("TLS");
        clientTls.init(null, trustManagers.getTrustManagers(), null);

        try (JdkHttpServer server = JdkHttpServer.startHttps(LeanHttp.forCallersOfType(String.class)
                        .withFeatures(new Transfers())
                        .convertingResultsWith(new NumbersAsText())
                        .get("/secret").allowedFor(anyone()).returning(String.class)
                        .calling(Transfers.class, (transfers, call) -> "over TLS")
                        .build(),
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), serverTls)) {
            HttpsURLConnection connection = (HttpsURLConnection) Client.open("https", server, "GET", "/secret");
            connection.setSSLSocketFactory(clientTls.getSocketFactory());

            assertEquals(200, connection.getResponseCode());
            assertTrue(connection.getCipherSuite().startsWith("TLS_"), connection.getCipherSuite());
            assertEquals("over TLS", Client.bodyText(connection));
        }
    }
}
