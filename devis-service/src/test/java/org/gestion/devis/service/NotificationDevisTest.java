package org.gestion.devis.service;

import org.gestion.devis.dto.ClientInfo;
import org.gestion.devis.dto.DevisResponse;
import org.gestion.devis.dto.VersionDevisResponse;
import org.gestion.devis.model.StatutVersion;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class NotificationDevisTest {

    private static final String JETON = "Bearer jeton";

    @Mock ClientClient clientClient;
    @Mock MailDevis mailDevis;

    private NotificationDevis notification;

    @BeforeEach
    void setUp() {
        notification = new NotificationDevis(clientClient, mailDevis);
    }

    private static VersionDevisResponse version(int numero) {
        return new VersionDevisResponse((long) numero, numero, StatutVersion.ENVOYEE,
                LocalDate.of(2026, Month.DECEMBER, 13), LocalDate.of(2027, Month.JANUARY, 12), null,
                BigDecimal.TEN, BigDecimal.ONE, new BigDecimal("11"), List.of(), List.of());
    }

    private static DevisResponse devis(List<VersionDevisResponse> versions) {
        return new DevisResponse(1L, "DEV-2026-00001", 7L, LocalDateTime.of(2026, Month.DECEMBER, 13, 10, 0), versions);
    }

    private static ClientInfo client(String mail) {
        return new ClientInfo(7L, "Vincent", "Courtois", null, mail, null, null);
    }

    @Test
    void envoieLaDerniereVersionALAdresseDuClient() {
        VersionDevisResponse v2 = version(2);
        DevisResponse devis = devis(List.of(version(1), v2));
        when(clientClient.getClient(7L, JETON)).thenReturn(Mono.just(client("  v@exemple.fr ")));
        when(mailDevis.envoyer("v@exemple.fr", "Vincent Courtois", devis, v2)).thenReturn(Mono.empty());

        StepVerifier.create(notification.notifier(devis, JETON)).expectNext("envoye").verifyComplete();
        verify(mailDevis).envoyer("v@exemple.fr", "Vincent Courtois", devis, v2);
    }

    @Test
    void clientSansAdresse() {
        when(clientClient.getClient(7L, JETON)).thenReturn(Mono.just(client(" ")));

        StepVerifier.create(notification.notifier(devis(List.of(version(1))), JETON))
                .expectNext("client-sans-email").verifyComplete();
        verify(mailDevis, never()).envoyer(anyString(), anyString(), any(), any());
    }

    @Test
    void clientAdresseNulle() {
        when(clientClient.getClient(7L, JETON)).thenReturn(Mono.just(client(null)));

        StepVerifier.create(notification.notifier(devis(List.of(version(1))), JETON))
                .expectNext("client-sans-email").verifyComplete();
    }

    @Test
    void clientIntrouvable() {
        when(clientClient.getClient(7L, JETON)).thenReturn(Mono.empty());

        StepVerifier.create(notification.notifier(devis(List.of(version(1))), JETON))
                .expectNext("client-introuvable").verifyComplete();
    }

    @Test
    void echecDeLEnvoi_neFaitPasEchouerLeDevis() {
        when(clientClient.getClient(7L, JETON)).thenReturn(Mono.just(client("v@exemple.fr")));
        when(mailDevis.envoyer(eq("v@exemple.fr"), anyString(), any(), any()))
                .thenReturn(Mono.error(new IllegalStateException("SMTP indisponible")));

        StepVerifier.create(notification.notifier(devis(List.of(version(1))), JETON))
                .expectNext("echec").verifyComplete();
    }

    @Test
    void devisSansVersion() {
        StepVerifier.create(notification.notifier(devis(List.of()), JETON))
                .expectNext("echec").verifyComplete();
        verifyNoInteractions(clientClient, mailDevis);
    }
}
