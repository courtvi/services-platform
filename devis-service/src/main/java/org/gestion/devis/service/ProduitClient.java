package org.gestion.devis.service;

import org.gestion.devis.dto.ProduitInfo;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Mono;

/**
 * Lecture d'un produit dans produit-service (GET /api/products/{id}).
 * Si app.produit-service.ssl-bundle est renseigné (profil mtls), l'appel se fait en HTTPS
 * en présentant le certificat de ce service : produit-service exige un certificat client.
 */
@Component
public class ProduitClient {

    private final WebClient webClient;

    public ProduitClient(@Value("${app.produit-service.url}") String baseUrl,
                         @Value("${app.produit-service.ssl-bundle:}") String sslBundleName,
                         SslBundles sslBundles) {
        this.webClient = MtlsWebClients.builder(baseUrl, sslBundleName, sslBundles, "produit-service").build();
    }

    public Mono<ProduitInfo> getProduit(Long produitId) {
        return webClient.get()
                .uri("/api/products/{id}", produitId)
                .retrieve()
                .onStatus(status -> status.value() == HttpStatus.NOT_FOUND.value(),
                        response -> Mono.error(new IllegalArgumentException("Produit inconnu : " + produitId)))
                .bodyToMono(ProduitInfo.class);
    }
}
