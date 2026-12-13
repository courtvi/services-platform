package org.gestion.devis.dto;

import java.time.LocalDate;

/** Client tel que renvoyé par client-service (GET /api/clients/{id}) : sert à adresser l'e-mail du devis. */
public record ClientInfo(
        Long id,
        String firstName,
        String lastName,
        String telephone,
        String mail,
        LocalDate dateNaissance,
        String adresse
) {
    /** Nom affiché dans l'e-mail : prénom et nom, ou « Madame, Monsieur » si aucun n'est connu. */
    public String nomComplet() {
        String nom = ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).trim();
        return nom.isEmpty() ? "Madame, Monsieur" : nom;
    }
}
