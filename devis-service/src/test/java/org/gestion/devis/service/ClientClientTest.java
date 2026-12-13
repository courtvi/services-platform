package org.gestion.devis.service;

import org.gestion.devis.dto.ClientInfo;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.reactive.function.client.ClientRequest;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientResponseException;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class ClientClientTest {

    private final AtomicReference<ClientRequest> requete = new AtomicReference<>();

    private ClientClient client(HttpStatus statut, String json) {
        WebClient webClient = WebClient.builder()
                .baseUrl("http://client-service")
                .exchangeFunction(req -> {
                    requete.set(req);
                    return Mono.just(ClientResponse.create(statut)
                            .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                            .body(json)
                            .build());
                })
                .build();
        return new ClientClient(webClient);
    }

    @Test
    void getClient_litLeClientEtTransmetLeJeton() {
        ClientClient clientClient = client(HttpStatus.OK,
                "{\"id\":7,\"firstName\":\"Vincent\",\"lastName\":\"Courtois\",\"mail\":\"v@exemple.fr\"}");

        StepVerifier.create(clientClient.getClient(7L, "Bearer jeton"))
                .expectNextMatches(c -> "v@exemple.fr".equals(c.mail()) && "Vincent Courtois".equals(c.nomComplet()))
                .verifyComplete();
        assertEquals("/api/clients/7", requete.get().url().getPath());
        assertEquals("Bearer jeton", requete.get().headers().getFirst(HttpHeaders.AUTHORIZATION));
    }

    @Test
    void getClient_sansJeton_aucunEnTeteAuthorization() {
        ClientClient clientClient = client(HttpStatus.OK, "{\"id\":7}");

        StepVerifier.create(clientClient.getClient(7L, " "))
                .expectNextMatches(c -> c.mail() == null)
                .verifyComplete();
        assertNull(requete.get().headers().getFirst(HttpHeaders.AUTHORIZATION));
    }

    @Test
    void getClient_404_vide() {
        StepVerifier.create(client(HttpStatus.NOT_FOUND, "{}").getClient(7L, null))
                .verifyComplete();
    }

    @Test
    void getClient_autreErreur_propagee() {
        StepVerifier.create(client(HttpStatus.FORBIDDEN, "{}").getClient(7L, null))
                .expectError(WebClientResponseException.class)
                .verify();
    }

    @Test
    void nomComplet_sansNom() {
        assertEquals("Madame, Monsieur", new ClientInfo(1L, null, null, null, null, null, null).nomComplet());
    }
}
