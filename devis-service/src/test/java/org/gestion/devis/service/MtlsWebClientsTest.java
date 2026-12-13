package org.gestion.devis.service;

import org.junit.jupiter.api.Test;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.boot.ssl.SslManagerBundle;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.TrustManagerFactory;
import java.security.KeyStore;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MtlsWebClientsTest {

    @Test
    void sansBundle_httpSimple() {
        SslBundles bundles = mock(SslBundles.class);
        assertNotNull(MtlsWebClients.builder("http://client-service:8083", " ", bundles, "client-service").build());
        assertNotNull(MtlsWebClients.builder("http://client-service:8083", null, bundles, "client-service").build());
        verify(bundles, never()).getBundle(" ");
    }

    @Test
    void avecBundle_contexteTlsClient() throws Exception {
        KeyStore vide = KeyStore.getInstance("PKCS12");
        vide.load(null, null);
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(vide, new char[0]);
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(vide);
        SslBundle bundle = mock(SslBundle.class);
        when(bundle.getManagers()).thenReturn(SslManagerBundle.of(kmf, tmf));
        SslBundles bundles = mock(SslBundles.class);
        when(bundles.getBundle("mtls")).thenReturn(bundle);

        assertNotNull(MtlsWebClients.builder("https://client-service:8445", "mtls", bundles, "client-service").build());
        assertTrue(MtlsWebClients.sslContext(bundle, "client-service").isClient());
    }
}
