package org.gestion.devis.dto;

import java.math.BigDecimal;

/** Prestation forfaitaire (sans quantité). */
public record LigneServiceResponse(
        Long id,
        String libelle,
        BigDecimal montantHT,
        BigDecimal tauxTVA,
        BigDecimal montantTTC
) {
}
