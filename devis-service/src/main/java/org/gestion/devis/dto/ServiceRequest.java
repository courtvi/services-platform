package org.gestion.devis.dto;

import java.math.BigDecimal;

/** Ajout d'une prestation forfaitaire saisie à la main : désignation, montant HT et taux de TVA (en %). */
public record ServiceRequest(String libelle, BigDecimal montantHT, BigDecimal tauxTVA) {
}
