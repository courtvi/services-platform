package org.gestion.devis.dto;

import java.math.BigDecimal;

/**
 * Ajout d'une ligne, de deux façons :
 *  - produit du catalogue : produitId et quantite ; le prix, le nom et la TVA sont lus dans produit-service,
 *    jamais envoyés par l'appelant ;
 *  - service saisi à la main (produitId absent) : libelle, prixUnitaireHT, tauxTVA et quantite.
 */
public record LigneDevisRequest(Long produitId, Integer quantite, String libelle,
                                BigDecimal prixUnitaireHT, BigDecimal tauxTVA) {

    /** Ligne d'un produit du catalogue. */
    public LigneDevisRequest(Long produitId, Integer quantite) {
        this(produitId, quantite, null, null, null);
    }

    public boolean estSaisieManuelle() {
        return produitId == null;
    }
}
