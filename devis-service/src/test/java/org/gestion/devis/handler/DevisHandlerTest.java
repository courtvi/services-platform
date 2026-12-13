package org.gestion.devis.handler;

import org.gestion.devis.dto.DevisResponse;
import org.gestion.devis.dto.EnvoiRequest;
import org.gestion.devis.dto.QuantiteRequest;
import org.gestion.devis.dto.ServiceRequest;
import org.gestion.devis.service.DevisService;
import org.gestion.devis.service.NotificationDevis;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.reactive.function.server.MockServerRequest;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.time.Month;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DevisHandlerTest {

    private static final String JETON = "Bearer jeton";

    @Mock DevisService devisService;
    @Mock NotificationDevis notificationDevis;

    private DevisHandler handler;
    private final DevisResponse devis =
            new DevisResponse(5L, "DEV-2026-00001", 7L, LocalDateTime.of(2026, Month.DECEMBER, 13, 10, 0), List.of());

    @BeforeEach
    void setUp() {
        handler = new DevisHandler(devisService, notificationDevis);
    }

    private static MockServerRequest envoi(String id, Mono<EnvoiRequest> corps) {
        return MockServerRequest.builder()
                .pathVariable("id", id)
                .header(HttpHeaders.AUTHORIZATION, JETON)
                .body(corps);
    }

    @Test
    void envoyer_200_avecLeResultatDeLEmail() {
        when(devisService.envoyer(eq(5L), any())).thenReturn(Mono.just(devis));
        when(notificationDevis.notifier(devis, JETON)).thenReturn(Mono.just("envoye"));

        StepVerifier.create(handler.envoyer(envoi("5", Mono.just(new EnvoiRequest(15, "Merci")))))
                .expectNextMatches(r -> r.statusCode().value() == 200
                        && "envoye".equals(r.headers().getFirst(DevisHandler.EN_TETE_EMAIL)))
                .verifyComplete();
    }

    @Test
    void envoyer_sansCorps_validiteParDefaut() {
        when(devisService.envoyer(5L, new EnvoiRequest(null, null))).thenReturn(Mono.just(devis));
        when(notificationDevis.notifier(devis, JETON)).thenReturn(Mono.just("client-sans-email"));

        StepVerifier.create(handler.envoyer(envoi("5", Mono.empty())))
                .expectNextMatches(r -> "client-sans-email".equals(r.headers().getFirst(DevisHandler.EN_TETE_EMAIL)))
                .verifyComplete();
    }

    @Test
    void envoyer_devisInconnu_404() {
        when(devisService.envoyer(eq(9L), any())).thenReturn(Mono.empty());

        StepVerifier.create(handler.envoyer(envoi("9", Mono.empty())))
                .expectNextMatches(r -> r.statusCode().value() == 404)
                .verifyComplete();
        verify(notificationDevis, never()).notifier(any(), any());
    }

    @Test
    void envoyer_versionDejaEnvoyee_409() {
        when(devisService.envoyer(eq(5L), any())).thenReturn(Mono.error(new IllegalStateException("déjà envoyée")));

        StepVerifier.create(handler.envoyer(envoi("5", Mono.empty())))
                .expectNextMatches(r -> r.statusCode().value() == 409)
                .verifyComplete();
    }

    @Test
    void envoyer_idNonNumerique_400() {
        StepVerifier.create(handler.envoyer(envoi("abc", Mono.empty())))
                .expectNextMatches(r -> r.statusCode().value() == 400)
                .verifyComplete();
    }

    @Test
    void modifierQuantite_200() {
        when(devisService.modifierQuantite(5L, 10L, 3)).thenReturn(Mono.just(devis));
        MockServerRequest requete = MockServerRequest.builder()
                .pathVariable("id", "5").pathVariable("ligneId", "10")
                .body(Mono.just(new QuantiteRequest(3)));

        StepVerifier.create(handler.modifierQuantite(requete))
                .expectNextMatches(r -> r.statusCode().value() == 200)
                .verifyComplete();
    }

    @Test
    void modifierQuantite_sansCorps_400() {
        MockServerRequest requete = MockServerRequest.builder()
                .pathVariable("id", "5").pathVariable("ligneId", "10")
                .body(Mono.empty());

        StepVerifier.create(handler.modifierQuantite(requete))
                .expectNextMatches(r -> r.statusCode().value() == 400)
                .verifyComplete();
    }

    @Test
    void modifierQuantite_quantiteAbsente_400() {
        MockServerRequest requete = MockServerRequest.builder()
                .pathVariable("id", "5").pathVariable("ligneId", "10")
                .body(Mono.just(new QuantiteRequest(null)));

        StepVerifier.create(handler.modifierQuantite(requete))
                .expectNextMatches(r -> r.statusCode().value() == 400)
                .verifyComplete();
    }

    @Test
    void supprimerLigne_200() {
        when(devisService.supprimerLigne(5L, 10L)).thenReturn(Mono.just(devis));
        MockServerRequest requete = MockServerRequest.builder()
                .pathVariable("id", "5").pathVariable("ligneId", "10").build();

        StepVerifier.create(handler.supprimerLigne(requete))
                .expectNextMatches(r -> r.statusCode().value() == 200)
                .verifyComplete();
    }

    @Test
    void ajouterService_200() {
        ServiceRequest pose = new ServiceRequest("Pose", 1, BigDecimal.TEN, BigDecimal.ZERO);
        when(devisService.ajouterService(5L, pose)).thenReturn(Mono.just(devis));
        MockServerRequest requete = MockServerRequest.builder().pathVariable("id", "5").body(Mono.just(pose));

        StepVerifier.create(handler.ajouterService(requete))
                .expectNextMatches(r -> r.statusCode().value() == 200)
                .verifyComplete();
    }

    @Test
    void ajouterService_sansCorps_400() {
        MockServerRequest requete = MockServerRequest.builder().pathVariable("id", "5").body(Mono.empty());

        StepVerifier.create(handler.ajouterService(requete))
                .expectNextMatches(r -> r.statusCode().value() == 400)
                .verifyComplete();
    }

    @Test
    void modifierEtSupprimerService_200() {
        when(devisService.modifierQuantiteService(5L, 20L, 2)).thenReturn(Mono.just(devis));
        when(devisService.supprimerService(5L, 20L)).thenReturn(Mono.just(devis));

        StepVerifier.create(handler.modifierQuantiteService(MockServerRequest.builder()
                        .pathVariable("id", "5").pathVariable("serviceId", "20")
                        .body(Mono.just(new QuantiteRequest(2)))))
                .expectNextMatches(r -> r.statusCode().value() == 200)
                .verifyComplete();
        StepVerifier.create(handler.supprimerService(MockServerRequest.builder()
                        .pathVariable("id", "5").pathVariable("serviceId", "20").build()))
                .expectNextMatches(r -> r.statusCode().value() == 200)
                .verifyComplete();
    }
}
