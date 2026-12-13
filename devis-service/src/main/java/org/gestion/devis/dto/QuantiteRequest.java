package org.gestion.devis.dto;

/** Nouvelle quantité d'une ligne de devis (PATCH /api/devis/{id}/lignes/{ligneId}). */
public record QuantiteRequest(Integer quantite) {
}
