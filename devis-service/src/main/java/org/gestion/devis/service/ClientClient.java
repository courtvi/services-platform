package org.gestion.devis.service;

import org.gestion.devis.dto.ClientInfo;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * Lecture d'un client dans client-service (GET /api/clients/{id}), pour adresser l'e-mail d'un devis.
 * client-service exige le rôle ADMIN : le jeton de l'administrateur qui envoie le devis est transmis tel quel.
 * En profil mtls (app.client-service.ssl-bundle), l'appel présente le certificat de devis-service.
 */
@Component
public class ClientClient {

    private final WebClient webClient;

    @Autowired
    public ClientClient(@Value("${app.client-service.url}") String baseUrl,
                        @Value("${app.client-service.ssl-bundle:}") String sslBundleName,
                        SslBundles sslBundles) {
        this(MtlsWebClients.builder(baseUrl, sslBundleName, sslBundles, "client-service").build());
    }

    ClientClient(WebClient webClient) {
        this.webClient = webClient;
    }

    /** Vide si le client n'existe pas (404) ; erreur pour tout autre statut non 2xx. */
    public Mono<ClientInfo> getClient(Long clientId, String authorization) {
        return webClient.get()
                .uri("/api/clients/{id}", clientId)
                .headers(h -> {
                    if (authorization != null && !authorization.isBlank()) {
                        h.set(HttpHeaders.AUTHORIZATION, authorization);
                    }
                })
                .exchangeToMono(ClientClient::lire);
    }

    private static Mono<ClientInfo> lire(ClientResponse response) {
        if (response.statusCode().value() == HttpStatus.NOT_FOUND.value()) {
            return Mono.empty();
        }
        if (response.statusCode().is2xxSuccessful()) {
            return response.bodyToMono(ClientInfo.class);
        }
        return response.createError();
    }
}
