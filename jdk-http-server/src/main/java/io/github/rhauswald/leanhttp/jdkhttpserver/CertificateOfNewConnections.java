package io.github.rhauswald.leanhttp.jdkhttpserver;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLContextSpi;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSessionContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;

/**
 * The JDK's HTTPS server takes one {@code SSLContext} when it is set up and makes the TLS engine of every new
 * connection from it. The context it is given here makes each engine from the context of the certificate served
 * now. Every certificate gets a context of its own, and with it its own TLS sessions and session tickets, so a
 * connection made after a change cannot resume a session that showed the certificate before.
 */
final class CertificateOfNewConnections {
    /** The key store lives only in memory; PKCS12 cannot do without a password. */
    private static final char[] PASSWORD_OF_THE_KEY_STORE_IN_MEMORY = "in-memory".toCharArray();
    private static final String NAME_IN_THE_KEY_STORE = "certificate";

    private record ContextServingACertificate(CertificateAndKey certificate, SSLContext context) {
    }

    private volatile ContextServingACertificate now;

    CertificateOfNewConnections(CertificateAndKey first) {
        now = contextServing(first);
    }

    SSLContext contextForTheJdkServer() {
        return new SSLContext(new EnginesMadeWithTheCertificateOfNow(), null, "TLS") {
        };
    }

    /** @throws IllegalArgumentException when HTTPS cannot be served with it; the certificate of now stays */
    void change(CertificateAndKey newCertificate) {
        now = contextServing(newCertificate);
    }

    boolean isShownOnTheConnectionOf(SSLSession session) {
        Certificate[] shown = session.getLocalCertificates();
        return shown != null && shown.length > 0 && shown[0].equals(now.certificate().serverCertificate());
    }

    private static ContextServingACertificate contextServing(CertificateAndKey certificate) {
        try {
            KeyStore keyAndCertificate = KeyStore.getInstance("PKCS12");
            keyAndCertificate.load(null, null);
            keyAndCertificate.setKeyEntry(NAME_IN_THE_KEY_STORE, certificate.privateKey(),
                    PASSWORD_OF_THE_KEY_STORE_IN_MEMORY, certificate.chain().toArray(Certificate[]::new));
            KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(keyAndCertificate, PASSWORD_OF_THE_KEY_STORE_IN_MEMORY);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(keys.getKeyManagers(), null, null);
            return new ContextServingACertificate(certificate, context);
        } catch (GeneralSecurityException | IOException cannotBeServed) {
            throw new IllegalArgumentException("HTTPS cannot be served with this certificate and key.",
                    cannotBeServed);
        }
    }

    private final class EnginesMadeWithTheCertificateOfNow extends SSLContextSpi {

        @Override
        protected void engineInit(KeyManager[] keys, TrustManager[] trust, SecureRandom random) {
            throw new UnsupportedOperationException("The certificate is set by the server.");
        }

        @Override
        protected SSLSocketFactory engineGetSocketFactory() {
            return now.context().getSocketFactory();
        }

        @Override
        protected SSLServerSocketFactory engineGetServerSocketFactory() {
            return now.context().getServerSocketFactory();
        }

        @Override
        protected SSLEngine engineCreateSSLEngine() {
            return now.context().createSSLEngine();
        }

        @Override
        protected SSLEngine engineCreateSSLEngine(String host, int port) {
            return now.context().createSSLEngine(host, port);
        }

        @Override
        protected SSLSessionContext engineGetServerSessionContext() {
            return now.context().getServerSessionContext();
        }

        @Override
        protected SSLSessionContext engineGetClientSessionContext() {
            return now.context().getClientSessionContext();
        }

        @Override
        protected SSLParameters engineGetDefaultSSLParameters() {
            return now.context().getDefaultSSLParameters();
        }

        @Override
        protected SSLParameters engineGetSupportedSSLParameters() {
            return now.context().getSupportedSSLParameters();
        }
    }
}
