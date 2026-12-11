package org.gestion.gateway;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.web.reactive.server.WebTestClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.mockJwt;
import static org.springframework.security.test.web.reactive.server.SecurityMockServerConfigurers.springSecurity;

/**
 * Règles d'accès de la gateway (SecurityConfig), sans Keycloak ni Eureka :
 * les services en aval sont absents, une requête autorisée finit donc en 503 (aucune instance),
 * jamais en 401 / 403.
 */
// Eureka désactivé : le client de découverte « simple » reste actif, sans aucune instance
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK, properties = "eureka.client.enabled=false")
class GatewaySecurityTest {

    @Autowired
    private ApplicationContext context;

    private WebTestClient client;

    @BeforeEach
    void setUp() {
        // URL absolues : Spring compare l'origine CORS au schéma et à l'hôte de la requête, et rejette
        // comme « malformée » une requête sans hôte (URL relative), ce qui fausserait les tests CORS.
        client = WebTestClient.bindToApplicationContext(context)
                .apply(springSecurity())
                .configureClient()
                .baseUrl("http://localhost:8090")
                .build();
    }

    @Test
    void commandesClientsEtDevisSansJwtSontRefuses() {
        for (String uri : new String[]{"/api/commandes", "/api/commandes/1", "/api/clients", "/api/devis/1"}) {
            client.get().uri(uri).exchange().expectStatus().isUnauthorized();
        }
    }

    @Test
    void commandesAvecJwtPassentLaSecurite() {
        client.mutateWith(mockJwt()).get().uri("/api/commandes").exchange()
                .expectStatus().value(status -> assertThat(status).isNotIn(401, 403));
    }

    @Test
    void catalogueAccessibleSansJwt() {
        client.get().uri("/api/products").exchange()
                .expectStatus().value(status -> assertThat(status).isNotIn(401, 403));
    }

    @Test
    void cheminNonPrevuRefuseMemeAvecJwt() {
        client.mutateWith(mockJwt()).get().uri("/autre-chose").exchange().expectStatus().isForbidden();
    }

    @Test
    void cheminNonPrevuSansJwtRefuse() {
        client.get().uri("/autre-chose").exchange().expectStatus().isUnauthorized();
    }

    @Test
    void corsAutoriseLeFrontLocal() {
        client.options().uri("/api/commandes")
                .header("Origin", "http://localhost:30080")
                .header("Access-Control-Request-Method", "GET")
                .exchange()
                .expectHeader().valueEquals("Access-Control-Allow-Origin", "http://localhost:30080");
    }

    @Test
    void corsRefuseUneOrigineInconnue() {
        client.options().uri("/api/commandes")
                .header("Origin", "https://site-inconnu.example")
                .header("Access-Control-Request-Method", "GET")
                .exchange()
                .expectStatus().isForbidden();
    }
}
