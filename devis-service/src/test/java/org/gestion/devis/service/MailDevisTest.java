package org.gestion.devis.service;

import org.gestion.devis.dto.ClientInfo;
import org.gestion.devis.dto.DevisResponse;
import org.gestion.devis.dto.LigneDevisResponse;
import org.gestion.devis.dto.VersionDevisResponse;
import org.gestion.devis.model.StatutVersion;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MailDevisTest {

    private static VersionDevisResponse version(int numero, String commentaire) {
        LigneDevisResponse ligne = new LigneDevisResponse(1L, 102L, "Effervescent <Saulnes>", 1,
                new BigDecimal("5.83"), new BigDecimal("20.00"), new BigDecimal("5.83"), new BigDecimal("7.00"));
        return new VersionDevisResponse(10L, numero, StatutVersion.ENVOYEE,
                LocalDate.of(2026, 12, 12), LocalDate.of(2027, 1, 11), commentaire,
                new BigDecimal("5.83"), new BigDecimal("1.17"), new BigDecimal("7.00"), List.of(ligne));
    }

    private static DevisResponse devis(VersionDevisResponse v) {
        return new DevisResponse(1L, "DEV-2026-00001", 7L, LocalDateTime.of(2026, 12, 12, 10, 0), List.of(v));
    }

    @Test
    void corps_contientReferenceTotauxEtValidite() {
        VersionDevisResponse v = version(1, null);
        String html = MailDevis.corps("Vincent Courtois", devis(v), v);

        assertTrue(html.contains("DEV-2026-00001"));
        assertTrue(html.contains("11/01/2027"));
        assertTrue(html.contains("Bonjour Vincent Courtois"));
        assertTrue(html.contains(MailDevis.euros(new BigDecimal("7.00"))));
        assertTrue(html.contains("20 %"));
        assertFalse(html.contains("version 1"));
    }

    @Test
    void corps_echappeLesTextesVenusDesDonnees() {
        VersionDevisResponse v = version(2, "<script>alert(1)</script>");
        String html = MailDevis.corps("<b>Pirate</b>", devis(v), v);

        assertFalse(html.contains("<script>"));
        assertFalse(html.contains("<b>Pirate</b>"));
        assertTrue(html.contains("&lt;script&gt;"));
        assertTrue(html.contains("Effervescent &lt;Saulnes&gt;"));
        assertTrue(html.contains("version 2"));
    }

    @Test
    void sujet_mentionneLaVersionAPartirDeLaDeuxieme() {
        assertEquals("Votre devis DEV-2026-00001", MailDevis.sujet(devis(version(1, null)), version(1, null)));
        assertEquals("Votre devis DEV-2026-00001 (version 3)", MailDevis.sujet(devis(version(3, null)), version(3, null)));
    }

    @Test
    void euros_formatFrancais() {
        assertEquals("1 234,50 €", MailDevis.euros(new BigDecimal("1234.5")));
        assertEquals("—", MailDevis.euros(null));
    }

    @Test
    void nomComplet_repliSiAucunNom() {
        assertEquals("Anne Haller", new ClientInfo(1L, "Anne", "Haller", null, "a@b.c", null, null).nomComplet());
        assertEquals("Madame, Monsieur", new ClientInfo(1L, null, " ", null, "a@b.c", null, null).nomComplet());
    }
}
