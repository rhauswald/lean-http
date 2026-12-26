package io.github.rhauswald.leanhttp.jdkhttpserver;

import javax.net.ssl.KeyManager;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLContextSpi;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.SSLException;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLServerSocketFactory;
import javax.net.ssl.SSLSession;
import javax.net.ssl.SSLSessionContext;
import javax.net.ssl.SSLSocketFactory;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509ExtendedTrustManager;
import java.io.IOException;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.util.List;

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
    /** A handshake takes some dozens of steps; this only keeps a handshake that goes wrong from going on for ever. */
    private static final int MOST_STEPS_OF_A_HANDSHAKE = 1000;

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

    /** With the whole chain of now: a connection that showed the same certificate with another chain is an old one. */
    boolean isShownOnTheConnectionOf(SSLSession session) {
        Certificate[] shown = session.getLocalCertificates();
        return shown != null && List.<Certificate>copyOf(now.certificate().chain()).equals(List.of(shown));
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
            requireAHandshakeThatShows(certificate, context);
            return new ContextServingACertificate(certificate, context);
        } catch (GeneralSecurityException | IOException cannotBeServed) {
            throw new IllegalArgumentException("HTTPS cannot be served with this certificate and key.",
                    cannotBeServed);
        }
    }

    /**
     * A key store and a context take a key that does not belong to its certificate, and a key of a kind TLS
     * cannot use, without a word; every client's handshake fails afterwards. So one handshake is done here, in
     * memory, with a client that trusts any certificate.
     */
    private static void requireAHandshakeThatShows(CertificateAndKey certificate, SSLContext ofTheServer)
            throws GeneralSecurityException, SSLException {
        SSLContext trustingAnyCertificate = SSLContext.getInstance("TLS");
        trustingAnyCertificate.init(null, new TrustManager[] {new TrustingAnyCertificate()}, null);
        SSLEngine client = trustingAnyCertificate.createSSLEngine();
        client.setUseClientMode(true);
        SSLEngine server = ofTheServer.createSSLEngine();
        server.setUseClientMode(false);
        ByteBuffer fromClientToServer = ByteBuffer.allocate(4 * client.getSession().getPacketBufferSize());
        ByteBuffer fromServerToClient = ByteBuffer.allocate(4 * server.getSession().getPacketBufferSize());
        client.beginHandshake();
        server.beginHandshake();
        for (int step = 0; step < MOST_STEPS_OF_A_HANDSHAKE && (isHandshaking(client) || isHandshaking(server));
             step++) {
            takeAStepOfTheHandshake(client, fromServerToClient, fromClientToServer);
            takeAStepOfTheHandshake(server, fromClientToServer, fromServerToClient);
        }
        if (isHandshaking(client) || isHandshaking(server)) {
            throw new SSLException("The TLS handshake with this certificate and key does not come to an end.");
        }
        if (!List.<Certificate>copyOf(certificate.chain()).equals(List.of(client.getSession().getPeerCertificates()))) {
            throw new SSLException("The TLS handshake showed another chain than the one given.");
        }
    }

    private static boolean isHandshaking(SSLEngine engine) {
        return engine.getHandshakeStatus() != SSLEngineResult.HandshakeStatus.NOT_HANDSHAKING;
    }

    private static void takeAStepOfTheHandshake(SSLEngine engine, ByteBuffer fromThePeer, ByteBuffer toThePeer)
            throws SSLException {
        switch (engine.getHandshakeStatus()) {
            case NEED_WRAP -> engine.wrap(ByteBuffer.allocate(0), toThePeer);
            case NEED_UNWRAP, NEED_UNWRAP_AGAIN -> {
                fromThePeer.flip();
                engine.unwrap(fromThePeer, ByteBuffer.allocate(engine.getSession().getApplicationBufferSize()));
                fromThePeer.compact();
            }
            case NEED_TASK -> {
                for (Runnable task = engine.getDelegatedTask(); task != null; task = engine.getDelegatedTask()) {
                    task.run();
                }
            }
            case NOT_HANDSHAKING, FINISHED -> {
            }
        }
    }

    private static final class TrustingAnyCertificate extends X509ExtendedTrustManager {
        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType) {
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, Socket socket) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, Socket socket) {
        }

        @Override
        public void checkClientTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
        }

        @Override
        public void checkServerTrusted(X509Certificate[] chain, String authType, SSLEngine engine) {
        }

        @Override
        public X509Certificate[] getAcceptedIssuers() {
            return new X509Certificate[0];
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
