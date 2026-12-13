package org.gestion.produit.dto;

import java.math.BigDecimal;

public record ProduitResponse(
        Long id,
        String name,
        String description,
        BigDecimal price,
        BigDecimal tauxTVA,
        String catalogue
) {
    /** Produit sans catalogue. */
    public ProduitResponse(Long id, String name, String description, BigDecimal price, BigDecimal tauxTVA) {
        this(id, name, description, price, tauxTVA, null);
    }
}
