package org.gestion.devis.dto;

import java.math.BigDecimal;

/** Ajout d'une prestation saisie à la main : désignation, quantité, prix unitaire HT et taux de TVA (en %). */
public record ServiceRequest(String libelle, Integer quantite, BigDecimal prixUnitaireHT, BigDecimal tauxTVA) {
}
