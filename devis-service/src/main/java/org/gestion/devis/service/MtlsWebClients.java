package org.gestion.devis.service;

import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.netty.http.client.HttpClient;

import javax.net.ssl.SSLException;

/**
 * WebClient vers un autre service de la plateforme (produit-service, client-service).
 * Si un ssl-bundle est indiqué (profil mtls), l'appel se fait en HTTPS en présentant le certificat de
 * devis-service : les services appelés exigent un certificat client signé par la CA commune.
 */
final class MtlsWebClients {

    private MtlsWebClients() {
    }

    static WebClient.Builder builder(String baseUrl, String sslBundleName, SslBundles sslBundles, String service) {
        WebClient.Builder builder = WebClient.builder().baseUrl(baseUrl);
        if (sslBundleName != null && !sslBundleName.isBlank()) {
            SslContext sslContext = sslContext(sslBundles.getBundle(sslBundleName), service);
            HttpClient httpClient = HttpClient.create().secure(spec -> spec.sslContext(sslContext));
            builder.clientConnector(new ReactorClientHttpConnector(httpClient));
        }
        return builder;
    }

    static SslContext sslContext(SslBundle bundle, String service) {
        try {
            return SslContextBuilder.forClient()
                    .keyManager(bundle.getManagers().getKeyManagerFactory())      // notre certificat
                    .trustManager(bundle.getManagers().getTrustManagerFactory())  // la CA commune
                    .build();
        } catch (SSLException e) {
            throw new IllegalStateException("Configuration mTLS invalide pour " + service, e);
        }
    }
}
