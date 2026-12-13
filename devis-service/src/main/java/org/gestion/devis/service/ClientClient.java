package org.gestion.devis.service;

import io.netty.handler.ssl.SslContext;
import io.netty.handler.ssl.SslContextBuilder;
import org.gestion.devis.dto.ClientInfo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundle;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

import javax.net.ssl.SSLException;

/**
 * Lecture d'un client dans client-service (GET /api/clients/{id}), pour adresser l'e-mail d'un devis.
 * client-service exige le rôle ADMIN : le jeton de l'administrateur qui envoie le devis est transmis tel quel.
 * Si app.client-service.ssl-bundle est renseigné (profil mtls), l'appel se fait en HTTPS en présentant le
 * certificat de ce service : client-service exige un certificat client.
 */
@Component
public class ClientClient {

    private final WebClient webClient;

    public ClientClient(@Value("${app.client-service.url}") String baseUrl,
                        @Value("${app.client-service.ssl-bundle:}") String sslBundleName,
                        SslBundles sslBundles) {
        WebClient.Builder builder = WebClient.builder().baseUrl(baseUrl);
        if (!sslBundleName.isBlank()) {
            SslContext sslContext = sslContext(sslBundles.getBundle(sslBundleName));
            HttpClient httpClient = HttpClient.create().secure(spec -> spec.sslContext(sslContext));
            builder.clientConnector(new ReactorClientHttpConnector(httpClient));
        }
        this.webClient = builder.build();
    }

    private static SslContext sslContext(SslBundle bundle) {
        try {
            return SslContextBuilder.forClient()
                    .keyManager(bundle.getManagers().getKeyManagerFactory())      // notre certificat
                    .trustManager(bundle.getManagers().getTrustManagerFactory())  // la CA commune
                    .build();
        } catch (SSLException e) {
            throw new IllegalStateException("Configuration mTLS invalide pour client-service", e);
        }
    }

    /** Vide si le client n'existe pas (404). */
    public Mono<ClientInfo> getClient(Long clientId, String authorization) {
        return webClient.get()
                .uri("/api/clients/{id}", clientId)
                .headers(h -> {
                    if (authorization != null && !authorization.isBlank()) {
                        h.set(HttpHeaders.AUTHORIZATION, authorization);
                    }
                })
                .exchangeToMono(response -> response.statusCode().value() == 404
                        ? Mono.<ClientInfo>empty()
                        : response.statusCode().is2xxSuccessful()
                            ? response.bodyToMono(ClientInfo.class)
                            : response.createError());
    }
}
