package org.gestion.produit.dto;

import java.math.BigDecimal;

/**
 * Données envoyées pour créer ou modifier un produit (pas d'id : c'est le serveur qui le gère).
 * catalogue : regroupement libre (Miel, Vin, Boulangerie…) utilisé pour filtrer le back-office ; facultatif.
 */
public record ProduitRequest(
        String name,
        String description,
        BigDecimal price,
        BigDecimal tauxTVA,
        String catalogue
) {
    /** Produit sans catalogue. */
    public ProduitRequest(String name, String description, BigDecimal price, BigDecimal tauxTVA) {
        this(name, description, price, tauxTVA, null);
    }
}
