package org.gestion.devis.dto;

import java.math.BigDecimal;

public record LigneServiceResponse(
        Long id,
        String libelle,
        Integer quantite,
        BigDecimal prixUnitaireHT,
        BigDecimal tauxTVA,
        BigDecimal totalLigneHT,
        BigDecimal totalLigneTTC
) {
}
