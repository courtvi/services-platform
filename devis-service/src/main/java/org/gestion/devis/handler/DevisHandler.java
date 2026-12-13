package org.gestion.devis.handler;

import org.gestion.devis.dto.DevisRequest;
import org.gestion.devis.dto.DevisResponse;
import org.gestion.devis.dto.EnvoiRequest;
import org.gestion.devis.dto.LigneDevisRequest;
import org.gestion.devis.dto.QuantiteRequest;
import org.gestion.devis.dto.ServiceRequest;
import org.gestion.devis.service.DevisService;
import org.gestion.devis.service.NotificationDevis;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import reactor.util.function.Tuple2;

import java.net.URI;

/**
 * Traduction HTTP : vide → 404, IllegalArgumentException → 400, IllegalStateException → 409.
 */
@Component
public class DevisHandler {

    /** Résultat de l'e-mail au client après un envoi (voir NotificationDevis), lu par le front. */
    public static final String EN_TETE_EMAIL = "X-Devis-Email";
    private static final String CORPS_MANQUANT = "Corps de requête manquant";

    private final DevisService devisService;
    private final NotificationDevis notificationDevis;

    public DevisHandler(DevisService devisService, NotificationDevis notificationDevis) {
        this.devisService = devisService;
        this.notificationDevis = notificationDevis;
    }

    public Mono<ServerResponse> getDevis(ServerRequest request) {
        return ServerResponse.ok()
                .contentType(MediaType.APPLICATION_JSON)
                .body(devisService.lister(), DevisResponse.class);
    }

    public Mono<ServerResponse> getDevisById(ServerRequest request) {
        return repondre(lireId(request, "id").flatMap(devisService::detail));
    }

    public Mono<ServerResponse> createDevis(ServerRequest request) {
        return request.bodyToMono(DevisRequest.class)
                .switchIfEmpty(Mono.error(new IllegalArgumentException(CORPS_MANQUANT)))
                .flatMap(devisService::creer)
                .flatMap(devis -> ServerResponse
                        .created(URI.create("/api/devis/" + devis.id()))
                        .bodyValue(devis))
                .onErrorResume(IllegalArgumentException.class, e -> erreur(HttpStatus.BAD_REQUEST, e))
                .onErrorResume(IllegalStateException.class, e -> erreur(HttpStatus.CONFLICT, e));
    }

    public Mono<ServerResponse> nouvelleVersion(ServerRequest request) {
        return repondre(lireId(request, "id").flatMap(devisService::nouvelleVersion));
    }

    public Mono<ServerResponse> ajouterLigne(ServerRequest request) {
        return repondre(lireId(request, "id")
                .flatMap(id -> request.bodyToMono(LigneDevisRequest.class)
                        .switchIfEmpty(Mono.error(new IllegalArgumentException(CORPS_MANQUANT)))
                        .flatMap(body -> devisService.ajouterLigne(id, body))));
    }

    public Mono<ServerResponse> supprimerLigne(ServerRequest request) {
        return repondre(lireIds(request, "ligneId")
                .flatMap(ids -> devisService.supprimerLigne(ids.getT1(), ids.getT2())));
    }

    public Mono<ServerResponse> modifierQuantite(ServerRequest request) {
        return repondre(lireIds(request, "ligneId")
                .flatMap(ids -> lireQuantite(request)
                        .flatMap(quantite -> devisService.modifierQuantite(ids.getT1(), ids.getT2(), quantite))));
    }

    public Mono<ServerResponse> ajouterService(ServerRequest request) {
        return repondre(lireId(request, "id")
                .flatMap(id -> request.bodyToMono(ServiceRequest.class)
                        .switchIfEmpty(Mono.error(new IllegalArgumentException(CORPS_MANQUANT)))
                        .flatMap(body -> devisService.ajouterService(id, body))));
    }

    public Mono<ServerResponse> supprimerService(ServerRequest request) {
        return repondre(lireIds(request, "serviceId")
                .flatMap(ids -> devisService.supprimerService(ids.getT1(), ids.getT2())));
    }

    public Mono<ServerResponse> modifierQuantiteService(ServerRequest request) {
        return repondre(lireIds(request, "serviceId")
                .flatMap(ids -> lireQuantite(request)
                        .flatMap(quantite -> devisService.modifierQuantiteService(ids.getT1(), ids.getT2(), quantite))));
    }

    /**
     * Envoie la version brouillon, puis prévient le client par e-mail. L'envoi du devis est enregistré
     * même si l'e-mail échoue : le résultat de l'e-mail est donné dans l'en-tête X-Devis-Email.
     */
    public Mono<ServerResponse> envoyer(ServerRequest request) {
        String authorization = request.headers().firstHeader(HttpHeaders.AUTHORIZATION);
        return lireId(request, "id")
                .flatMap(id -> request.bodyToMono(EnvoiRequest.class)
                        .defaultIfEmpty(new EnvoiRequest(null, null))
                        .flatMap(body -> devisService.envoyer(id, body)))
                .flatMap(devis -> notificationDevis.notifier(devis, authorization)
                        .flatMap(statut -> ServerResponse.ok().header(EN_TETE_EMAIL, statut).bodyValue(devis)))
                .switchIfEmpty(ServerResponse.notFound().build())
                .onErrorResume(IllegalArgumentException.class, e -> erreur(HttpStatus.BAD_REQUEST, e))
                .onErrorResume(IllegalStateException.class, e -> erreur(HttpStatus.CONFLICT, e));
    }

    public Mono<ServerResponse> accepter(ServerRequest request) {
        return repondre(lireId(request, "id").flatMap(devisService::accepter));
    }

    public Mono<ServerResponse> refuser(ServerRequest request) {
        return repondre(lireId(request, "id").flatMap(devisService::refuser));
    }

    private Mono<ServerResponse> repondre(Mono<DevisResponse> resultat) {
        return resultat
                .flatMap(devis -> ServerResponse.ok().bodyValue(devis))
                .switchIfEmpty(ServerResponse.notFound().build())
                .onErrorResume(IllegalArgumentException.class, e -> erreur(HttpStatus.BAD_REQUEST, e))
                .onErrorResume(IllegalStateException.class, e -> erreur(HttpStatus.CONFLICT, e));
    }

    /** NumberFormatException hérite d'IllegalArgumentException : un id non numérique donne 400. */
    private Mono<Long> lireId(ServerRequest request, String nom) {
        return Mono.fromCallable(() -> Long.parseLong(request.pathVariable(nom)));
    }

    /** Identifiant du devis et de l'élément (ligne ou prestation) désigné dans le chemin. */
    private Mono<Tuple2<Long, Long>> lireIds(ServerRequest request, String nomElement) {
        return lireId(request, "id").zipWith(lireId(request, nomElement));
    }

    private Mono<Integer> lireQuantite(ServerRequest request) {
        return request.bodyToMono(QuantiteRequest.class)
                .switchIfEmpty(Mono.error(new IllegalArgumentException(CORPS_MANQUANT)))
                .flatMap(body -> body.quantite() == null
                        ? Mono.error(new IllegalArgumentException("Quantité obligatoire"))
                        : Mono.just(body.quantite()));
    }

    private Mono<ServerResponse> erreur(HttpStatus status, RuntimeException e) {
        return ServerResponse.status(status).bodyValue(e.getMessage());
    }
}
