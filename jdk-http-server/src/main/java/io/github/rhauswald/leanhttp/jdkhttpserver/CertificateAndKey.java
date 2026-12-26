package io.github.rhauswald.leanhttp.jdkhttpserver;

import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.util.List;
import java.util.Objects;

/**
 * What an HTTPS server shows: its certificate with the private key it belongs to. The key must be one that can
 * be put into a key store; for a key that never leaves its hardware, start the server with an {@code SSLContext}.
 *
 * @param chain the server's own certificate first, then the certificates that vouch for it, each for the one
 *              before; a self-signed certificate is a chain of one
 */
public record CertificateAndKey(List<X509Certificate> chain, PrivateKey privateKey) {

    public CertificateAndKey {
        chain = List.copyOf(chain);
        Objects.requireNonNull(privateKey, "privateKey");
        if (chain.isEmpty()) {
            throw new IllegalArgumentException("A chain starts with the server's own certificate.");
        }
    }

    /** A certificate that nothing else vouches for, or whose issuer the clients know already. */
    public static CertificateAndKey of(X509Certificate certificate, PrivateKey privateKey) {
        return new CertificateAndKey(List.of(certificate), privateKey);
    }

    /** The server's own certificate, the first of the chain. */
    public X509Certificate serverCertificate() {
        return chain.getFirst();
    }

    /** Without the key. */
    @Override
    public String toString() {
        return "CertificateAndKey[" + serverCertificate().getSubjectX500Principal() + "]";
    }
}
