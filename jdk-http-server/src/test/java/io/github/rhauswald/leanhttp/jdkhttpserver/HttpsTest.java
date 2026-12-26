package io.github.rhauswald.leanhttp.jdkhttpserver;

import io.github.rhauswald.leanhttp.LeanHttp;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.HttpsURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Path;

import static io.github.rhauswald.leanhttp.access.Rule.anyone;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** HTTPS with a throwaway certificate made by the JDK's keytool for this test run only. */
class HttpsTest {

    @Test
    void r11_the_jdk_server_answers_over_https(@TempDir Path directory) throws Exception {
        ThrowawayCertificate certificate = ThrowawayCertificate.madeIn(directory);

        try (JdkHttpServer server = JdkHttpServer.startHttps(LeanHttp.forCallersOfType(String.class)
                        .withFeatures(new Transfers())
                        .convertingResultsWith(new NumbersAsText())
                        .get("/secret").allowedFor(anyone()).returning(String.class)
                        .calling(Transfers.class, (transfers, call) -> "over TLS")
                        .build(),
                new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), certificate.forTheServer())) {
            HttpsURLConnection connection = (HttpsURLConnection) Client.open("https", server, "GET", "/secret");
            connection.setSSLSocketFactory(certificate.forAClientTrustingOnlyIt().getSocketFactory());

            assertEquals(200, connection.getResponseCode());
            assertTrue(connection.getCipherSuite().startsWith("TLS_"), connection.getCipherSuite());
            assertEquals("over TLS", Client.bodyText(connection));
        }
    }
}
