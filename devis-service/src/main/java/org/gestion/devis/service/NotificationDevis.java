package org.gestion.devis.service;

import org.gestion.devis.dto.DevisResponse;
import org.gestion.devis.dto.VersionDevisResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.Comparator;

/**
 * Prévient le client qu'un devis lui a été envoyé. Ne fait jamais échouer l'envoi du devis : le résultat
 * est un code lu par le front (en-tête X-Devis-Email) :
 *   envoye             e-mail parti
 *   client-sans-email  le client n'a pas d'adresse dans client-service
 *   client-introuvable le client n'existe plus dans client-service
 *   echec              client-service ou le serveur SMTP n'a pas répondu (détail dans les logs)
 */
@Component
public class NotificationDevis {

    private static final Logger LOG = LoggerFactory.getLogger(NotificationDevis.class);
    private static final Duration DELAI = Duration.ofSeconds(20);

    private final ClientClient clientClient;
    private final MailDevis mailDevis;

    public NotificationDevis(ClientClient clientClient, MailDevis mailDevis) {
        this.clientClient = clientClient;
        this.mailDevis = mailDevis;
    }

    public Mono<String> notifier(DevisResponse devis, String authorization) {
        VersionDevisResponse version = devis.versions().stream()
                .max(Comparator.comparing(VersionDevisResponse::numeroVersion))
                .orElse(null);
        if (version == null) {
            return Mono.just("echec");
        }
        return clientClient.getClient(devis.clientId(), authorization)
                .flatMap(client -> {
                    if (client.mail() == null || client.mail().isBlank()) {
                        LOG.warn("Devis {} : client {} sans adresse e-mail, aucun e-mail envoyé", devis.reference(), devis.clientId());
                        return Mono.just("client-sans-email");
                    }
                    return mailDevis.envoyer(client.mail().trim(), client.nomComplet(), devis, version)
                            .doOnSuccess(v -> LOG.info("Devis {} v{} envoyé par e-mail au client {}",
                                    devis.reference(), version.numeroVersion(), devis.clientId()))
                            .thenReturn("envoye");
                })
                .switchIfEmpty(Mono.fromSupplier(() -> {
                    LOG.warn("Devis {} : client {} introuvable dans client-service", devis.reference(), devis.clientId());
                    return "client-introuvable";
                }))
                .timeout(DELAI)
                .onErrorResume(e -> {
                    LOG.error("Devis {} : e-mail non envoyé ({})", devis.reference(), e.toString());
                    return Mono.just("echec");
                });
    }
}
