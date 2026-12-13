package org.gestion.devis.service;

import org.gestion.devis.dto.DevisRequest;
import org.gestion.devis.dto.DevisResponse;
import org.gestion.devis.dto.EnvoiRequest;
import org.gestion.devis.dto.LigneDevisRequest;
import org.gestion.devis.dto.LigneDevisResponse;
import org.gestion.devis.dto.LigneServiceResponse;
import org.gestion.devis.dto.ServiceRequest;
import org.gestion.devis.dto.VersionDevisResponse;
import org.gestion.devis.model.Devis;
import org.gestion.devis.model.LigneDevis;
import org.gestion.devis.model.LigneService;
import org.gestion.devis.model.VersionDevis;
import org.gestion.devis.repository.DevisRepository;
import org.gestion.devis.repository.LigneDevisRepository;
import org.gestion.devis.repository.LigneServiceRepository;
import org.gestion.devis.repository.VersionDevisRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.LocalDateTime;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * Orchestration : charge les versions et les lignes, applique les règles du modèle, enregistre.
 * Un Mono vide signifie « devis (ou ligne) introuvable » : le handler renvoie 404.
 * IllegalArgumentException = données invalides (400), IllegalStateException = action interdite dans cet état (409).
 */
@Service
public class DevisService {

    private static final int VALIDITE_PAR_DEFAUT_JOURS = 30;

    private final DevisRepository devisRepository;
    private final VersionDevisRepository versionRepository;
    private final LigneDevisRepository ligneRepository;
    private final LigneServiceRepository serviceRepository;
    private final ProduitClient produitClient;

    public DevisService(DevisRepository devisRepository,
                        VersionDevisRepository versionRepository,
                        LigneDevisRepository ligneRepository,
                        LigneServiceRepository serviceRepository,
                        ProduitClient produitClient) {
        this.devisRepository = devisRepository;
        this.versionRepository = versionRepository;
        this.ligneRepository = ligneRepository;
        this.serviceRepository = serviceRepository;
        this.produitClient = produitClient;
    }

    // ------------------------------------------------------------------ lecture

    public Flux<DevisResponse> lister() {
        return devisRepository.findAll().concatMap(this::chargerDetail);
    }

    public Mono<DevisResponse> detail(Long devisId) {
        return devisRepository.findById(devisId).flatMap(this::chargerDetail);
    }

    // ------------------------------------------------------------------ écriture

    /** Crée le devis, sa référence DEV-année-id et une version 1 vide en brouillon. */
    @Transactional
    public Mono<DevisResponse> creer(DevisRequest request) {
        if (request == null || request.clientId() == null) {
            return Mono.error(new IllegalArgumentException("clientId obligatoire"));
        }
        Devis devis = new Devis(request.clientId(), LocalDateTime.now());
        return devisRepository.save(devis)
                .flatMap(d -> {
                    d.setReference(String.format("DEV-%d-%05d", d.getDateCreation().getYear(), d.getId()));
                    return devisRepository.save(d);
                })
                .flatMap(d -> versionRepository.save(VersionDevis.premiere(d.getId())).thenReturn(d))
                .flatMap(d -> detail(d.getId()));
    }

    /** Nouvelle version copiée de la dernière (qui passe en REMPLACEE si elle était envoyée). */
    @Transactional
    public Mono<DevisResponse> nouvelleVersion(Long devisId) {
        return derniereVersion(devisId)
                .flatMap(precedente -> {
                    VersionDevis suivante = VersionDevis.suivante(precedente);
                    return versionRepository.save(precedente)
                            .then(Mono.defer(() -> versionRepository.save(suivante)))
                            .flatMap(saved -> Flux.fromIterable(suivante.getLignes())
                                    .doOnNext(ligne -> ligne.setVersionId(saved.getId()))
                                    .concatMap(ligneRepository::save)
                                    .thenMany(Flux.fromIterable(suivante.getServices()))
                                    .doOnNext(service -> service.setVersionId(saved.getId()))
                                    .concatMap(serviceRepository::save)
                                    .then(Mono.defer(() -> detail(devisId))));
                });
    }

    /** Ajoute un produit du catalogue : prix, nom et TVA lus dans produit-service au moment de l'ajout. */
    @Transactional
    public Mono<DevisResponse> ajouterLigne(Long devisId, LigneDevisRequest request) {
        if (request == null || request.produitId() == null) {
            return Mono.error(new IllegalArgumentException("produitId obligatoire"));
        }
        return derniereVersion(devisId)
                .flatMap(version -> {
                    version.verifierModifiable();
                    return produitClient.getProduit(request.produitId())
                            .map(produit -> new LigneDevis(produit, request.quantite()))
                            .map(ligne -> {
                                version.ajouterLigne(ligne);
                                ligne.setVersionId(version.getId());
                                return ligne;
                            })
                            .flatMap(ligneRepository::save)
                            .then(Mono.defer(() -> detail(devisId)));
                });
    }

    /** Ajoute une prestation saisie à la main (table ligne_service), sans lien avec le catalogue. */
    @Transactional
    public Mono<DevisResponse> ajouterService(Long devisId, ServiceRequest request) {
        if (request == null) {
            return Mono.error(new IllegalArgumentException("Corps de requête manquant"));
        }
        return derniereVersion(devisId)
                .flatMap(version -> {
                    version.verifierModifiable();
                    LigneService service = LigneService.creer(request.libelle(), request.quantite(),
                            request.prixUnitaireHT(), request.tauxTVA());
                    version.ajouterService(service);
                    service.setVersionId(version.getId());
                    return serviceRepository.save(service).then(Mono.defer(() -> detail(devisId)));
                });
    }

    /** Retire un produit de la version brouillon. Vide si la ligne n'appartient pas à cette version. */
    @Transactional
    public Mono<DevisResponse> supprimerLigne(Long devisId, Long ligneId) {
        return surElementBrouillon(devisId, VersionDevis::getLignes, LigneDevis::getId, ligneId,
                ligneRepository::delete);
    }

    /** Change la quantité d'un produit de la version brouillon. */
    @Transactional
    public Mono<DevisResponse> modifierQuantite(Long devisId, Long ligneId, Integer quantite) {
        return surElementBrouillon(devisId, VersionDevis::getLignes, LigneDevis::getId, ligneId, ligne -> {
            ligne.changerQuantite(quantite);
            return ligneRepository.save(ligne);
        });
    }

    /** Retire une prestation de la version brouillon. */
    @Transactional
    public Mono<DevisResponse> supprimerService(Long devisId, Long serviceId) {
        return surElementBrouillon(devisId, VersionDevis::getServices, LigneService::getId, serviceId,
                serviceRepository::delete);
    }

    /** Change la quantité d'une prestation de la version brouillon. */
    @Transactional
    public Mono<DevisResponse> modifierQuantiteService(Long devisId, Long serviceId, Integer quantite) {
        return surElementBrouillon(devisId, VersionDevis::getServices, LigneService::getId, serviceId, service -> {
            service.changerQuantite(quantite);
            return serviceRepository.save(service);
        });
    }

    /** Envoie la version brouillon : fige les dates et les totaux. */
    @Transactional
    public Mono<DevisResponse> envoyer(Long devisId, EnvoiRequest request) {
        int jours = request == null || request.joursValidite() == null
                ? VALIDITE_PAR_DEFAUT_JOURS
                : request.joursValidite();
        String commentaire = request == null ? null : request.commentaire();
        return modifierDerniereVersion(devisId, version -> version.envoyer(jours, commentaire));
    }

    @Transactional
    public Mono<DevisResponse> accepter(Long devisId) {
        return modifierDerniereVersion(devisId, VersionDevis::accepter);
    }

    @Transactional
    public Mono<DevisResponse> refuser(Long devisId) {
        return modifierDerniereVersion(devisId, VersionDevis::refuser);
    }

    // ------------------------------------------------------------------ interne

    private Mono<DevisResponse> modifierDerniereVersion(Long devisId, Consumer<VersionDevis> action) {
        return derniereVersion(devisId)
                .flatMap(version -> {
                    action.accept(version);
                    return versionRepository.save(version);
                })
                .flatMap(version -> detail(devisId));
    }

    private Mono<VersionDevis> derniereVersion(Long devisId) {
        return versionRepository.findFirstByDevisIdOrderByNumeroVersionDesc(devisId)
                .flatMap(this::chargerLignes);
    }

    /**
     * Applique une action à une ligne (produit ou prestation) de la version brouillon, puis renvoie le devis.
     * Vide si le devis n'existe pas ou si l'élément n'appartient pas à la dernière version.
     */
    private <T> Mono<DevisResponse> surElementBrouillon(Long devisId,
                                                       Function<VersionDevis, List<T>> elements,
                                                       ToLongFunction<T> identifiant,
                                                       Long id,
                                                       Function<T, Mono<?>> action) {
        return derniereVersion(devisId)
                .flatMap(version -> {
                    version.verifierModifiable();
                    return Mono.justOrEmpty(elements.apply(version).stream()
                                    .filter(element -> identifiant.applyAsLong(element) == id)
                                    .findFirst())
                            .flatMap(element -> action.apply(element)
                                    .then(Mono.defer(() -> detail(devisId))));
                });
    }

    private Mono<VersionDevis> chargerLignes(VersionDevis version) {
        return ligneRepository.findByVersionId(version.getId())
                .collectList()
                .zipWith(serviceRepository.findByVersionId(version.getId()).collectList())
                .map(lignesEtServices -> {
                    version.setLignes(lignesEtServices.getT1());
                    version.setServices(lignesEtServices.getT2());
                    return version;
                });
    }

    private Mono<DevisResponse> chargerDetail(Devis devis) {
        return versionRepository.findByDevisIdOrderByNumeroVersionAsc(devis.getId())
                .concatMap(this::chargerLignes)
                .map(this::toVersionResponse)
                .collectList()
                .map(versions -> new DevisResponse(
                        devis.getId(),
                        devis.getReference(),
                        devis.getClientId(),
                        devis.getDateCreation(),
                        versions));
    }

    /** Totaux figés si la version a été envoyée, sinon calculés à la volée sur les lignes. */
    private VersionDevisResponse toVersionResponse(VersionDevis version) {
        VersionDevis.Totaux totaux = version.getTotalHT() != null
                ? new VersionDevis.Totaux(version.getTotalHT(), version.getTotalTVA(), version.getTotalTTC())
                : version.calculerTotaux();
        List<LigneDevisResponse> lignes = version.getLignes().stream()
                .map(ligne -> new LigneDevisResponse(
                        ligne.getId(),
                        ligne.getProduitId(),
                        ligne.getName(),
                        ligne.getQuantite(),
                        ligne.getPrixUnitaireHT(),
                        ligne.getTauxTVA(),
                        ligne.getTotalLigneHT(),
                        ligne.getTotalLigneTTC()))
                .toList();
        List<LigneServiceResponse> services = version.getServices().stream()
                .map(service -> new LigneServiceResponse(
                        service.getId(),
                        service.getLibelle(),
                        service.getQuantite(),
                        service.getPrixUnitaireHT(),
                        service.getTauxTVA(),
                        service.getTotalLigneHT(),
                        service.getTotalLigneTTC()))
                .toList();
        return new VersionDevisResponse(
                version.getId(),
                version.getNumeroVersion(),
                version.getStatut(),
                version.getDateEmission(),
                version.getDateValidite(),
                version.getCommentaire(),
                totaux.ht(),
                totaux.tva(),
                totaux.ttc(),
                lignes,
                services);
    }
}
