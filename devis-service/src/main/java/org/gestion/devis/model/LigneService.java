package org.gestion.devis.model;

import org.springframework.data.annotation.Id;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Prestation d'une version de devis (pose, livraison, main-d'œuvre…), saisie à la main :
 * elle ne dépend d'aucun produit du catalogue. Table ligne_service.
 */
public class LigneService {

    private static final int LIBELLE_MAX = 255;
    private static final BigDecimal CENT = BigDecimal.valueOf(100);

    @Id
    private Long id;
    private Long versionId;
    private String libelle;
    private Integer quantite;
    private BigDecimal prixUnitaireHT;
    private BigDecimal tauxTVA;

    public LigneService() {
        // requis par Spring Data R2DBC pour relire la table ligne_service ; utiliser creer(...) dans le code métier
    }

    /** Valide et arrondit au centime le prix HT et le taux de TVA. */
    public static LigneService creer(String libelle, Integer quantite, BigDecimal prixUnitaireHT, BigDecimal tauxTVA) {
        if (libelle == null || libelle.isBlank()) throw new IllegalArgumentException("Désignation obligatoire");
        if (libelle.trim().length() > LIBELLE_MAX) throw new IllegalArgumentException("Désignation trop longue (255 caractères maximum)");
        if (prixUnitaireHT == null || prixUnitaireHT.signum() < 0) throw new IllegalArgumentException("Prix unitaire HT invalide");
        if (tauxTVA == null || tauxTVA.signum() < 0 || tauxTVA.compareTo(CENT) > 0) throw new IllegalArgumentException("Taux de TVA invalide");
        LigneService s = new LigneService();
        s.changerQuantite(quantite);
        s.libelle = libelle.trim();
        s.prixUnitaireHT = prixUnitaireHT.setScale(2, RoundingMode.HALF_UP);
        s.tauxTVA = tauxTVA.setScale(2, RoundingMode.HALF_UP);
        return s;
    }

    public void changerQuantite(Integer nouvelleQuantite) {
        if (nouvelleQuantite == null || nouvelleQuantite <= 0) throw new IllegalArgumentException("Quantité invalide");
        this.quantite = nouvelleQuantite;
    }

    /** Copie pour une nouvelle version : sans id ni version, ils seront attribués à l'enregistrement. */
    LigneService copie() {
        LigneService c = new LigneService();
        c.libelle = libelle;
        c.quantite = quantite;
        c.prixUnitaireHT = prixUnitaireHT;
        c.tauxTVA = tauxTVA;
        return c;
    }

    public BigDecimal getTotalLigneHT() {
        return prixUnitaireHT.multiply(BigDecimal.valueOf(quantite)).setScale(2, RoundingMode.HALF_UP);
    }

    public BigDecimal getMontantTVA() {
        return getTotalLigneHT().multiply(tauxTVA).divide(CENT, 2, RoundingMode.HALF_UP);
    }

    public BigDecimal getTotalLigneTTC() {
        return getTotalLigneHT().add(getMontantTVA());
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getVersionId() { return versionId; }
    public void setVersionId(Long versionId) { this.versionId = versionId; }

    public String getLibelle() { return libelle; }
    public void setLibelle(String libelle) { this.libelle = libelle; }

    public Integer getQuantite() { return quantite; }
    public void setQuantite(Integer quantite) { this.quantite = quantite; }

    public BigDecimal getPrixUnitaireHT() { return prixUnitaireHT; }
    public void setPrixUnitaireHT(BigDecimal prixUnitaireHT) { this.prixUnitaireHT = prixUnitaireHT; }

    public BigDecimal getTauxTVA() { return tauxTVA; }
    public void setTauxTVA(BigDecimal tauxTVA) { this.tauxTVA = tauxTVA; }
}
