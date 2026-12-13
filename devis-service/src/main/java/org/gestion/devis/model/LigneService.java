package org.gestion.devis.model;

import org.springframework.data.annotation.Id;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Prestation forfaitaire d'une version de devis (pose, livraison, main-d'œuvre…), saisie à la main :
 * une désignation, un montant HT et un taux de TVA, sans quantité ni lien avec le catalogue. Table ligne_service.
 */
public class LigneService {

    private static final int LIBELLE_MAX = 255;
    private static final BigDecimal CENT = BigDecimal.valueOf(100);

    @Id
    private Long id;
    private Long versionId;
    private String libelle;
    private BigDecimal montantHT;
    private BigDecimal tauxTVA;

    public LigneService() {
        // requis par Spring Data R2DBC pour relire la table ligne_service ; utiliser creer(...) dans le code métier
    }

    /** Valide et arrondit au centime le montant HT et le taux de TVA. */
    public static LigneService creer(String libelle, BigDecimal montantHT, BigDecimal tauxTVA) {
        if (libelle == null || libelle.isBlank()) throw new IllegalArgumentException("Désignation obligatoire");
        if (libelle.trim().length() > LIBELLE_MAX) throw new IllegalArgumentException("Désignation trop longue (255 caractères maximum)");
        if (montantHT == null || montantHT.signum() < 0) throw new IllegalArgumentException("Montant HT invalide");
        if (tauxTVA == null || tauxTVA.signum() < 0 || tauxTVA.compareTo(CENT) > 0) throw new IllegalArgumentException("Taux de TVA invalide");
        LigneService s = new LigneService();
        s.libelle = libelle.trim();
        s.montantHT = montantHT.setScale(2, RoundingMode.HALF_UP);
        s.tauxTVA = tauxTVA.setScale(2, RoundingMode.HALF_UP);
        return s;
    }

    /** Copie pour une nouvelle version : sans id ni version, ils seront attribués à l'enregistrement. */
    LigneService copie() {
        LigneService c = new LigneService();
        c.libelle = libelle;
        c.montantHT = montantHT;
        c.tauxTVA = tauxTVA;
        return c;
    }

    public BigDecimal getMontantTVA() {
        return montantHT.multiply(tauxTVA).divide(CENT, 2, RoundingMode.HALF_UP);
    }

    public BigDecimal getMontantTTC() {
        return montantHT.add(getMontantTVA());
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public Long getVersionId() { return versionId; }
    public void setVersionId(Long versionId) { this.versionId = versionId; }

    public String getLibelle() { return libelle; }
    public void setLibelle(String libelle) { this.libelle = libelle; }

    public BigDecimal getMontantHT() { return montantHT; }
    public void setMontantHT(BigDecimal montantHT) { this.montantHT = montantHT; }

    public BigDecimal getTauxTVA() { return tauxTVA; }
    public void setTauxTVA(BigDecimal tauxTVA) { this.tauxTVA = tauxTVA; }
}
