package org.gestion.devis.service;

import org.gestion.devis.dto.ClientInfo;
import org.gestion.devis.dto.DevisResponse;
import org.gestion.devis.dto.LigneDevisResponse;
import org.gestion.devis.dto.LigneServiceResponse;
import org.gestion.devis.dto.VersionDevisResponse;
import org.gestion.devis.model.StatutVersion;
import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;
import org.junit.jupiter.api.Test;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import reactor.test.StepVerifier;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.Month;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class MailDevisTest {

    private static VersionDevisResponse version(int numero, String commentaire) {
        LigneDevisResponse ligne = new LigneDevisResponse(1L, 102L, "Effervescent <Saulnes>", 1,
                new BigDecimal("5.83"), new BigDecimal("20.00"), new BigDecimal("5.83"), new BigDecimal("7.00"));
        return new VersionDevisResponse(10L, numero, StatutVersion.ENVOYEE,
                LocalDate.of(2026, Month.DECEMBER, 12), LocalDate.of(2027, Month.JANUARY, 11), commentaire,
                new BigDecimal("5.83"), new BigDecimal("1.17"), new BigDecimal("7.00"), List.of(ligne),
                List.of(new LigneServiceResponse(2L, "Livraison & pose", new BigDecimal("15.00"),
                        new BigDecimal("20.00"), new BigDecimal("18.00"))));
    }

    private static DevisResponse devis(VersionDevisResponse v) {
        return new DevisResponse(1L, "DEV-2026-00001", 7L, LocalDateTime.of(2026, Month.DECEMBER, 12, 10, 0), List.of(v));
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
        assertTrue(html.contains("Livraison &amp; pose"), "les prestations figurent dans le tableau");
        assertTrue(html.contains("forfait"), "une prestation n'a ni quantité ni prix unitaire");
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

    @Test
    void envoyer_messageHtmlAuClient() throws Exception {
        JavaMailSender sender = mock(JavaMailSender.class);
        MimeMessage message = new MimeMessage((Session) null);
        when(sender.createMimeMessage()).thenReturn(message);
        VersionDevisResponse v = version(2, null);

        StepVerifier.create(new MailDevis(sender, "devis@lorrconnect.com").envoyer("v@exemple.fr", "Vincent", devis(v), v))
                .verifyComplete();

        verify(sender).send(message);
        assertEquals("Votre devis DEV-2026-00001 (version 2)", message.getSubject());
        assertEquals("v@exemple.fr", message.getAllRecipients()[0].toString());
        assertEquals("devis@lorrconnect.com", message.getFrom()[0].toString());
    }

    @Test
    void envoyer_echecSmtp_erreurExplicite() {
        JavaMailSender sender = mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenReturn(new MimeMessage((Session) null));
        doThrow(new MailSendException("SMTP indisponible")).when(sender).send(any(MimeMessage.class));
        VersionDevisResponse v = version(1, null);

        StepVerifier.create(new MailDevis(sender, "devis@lorrconnect.com").envoyer("v@exemple.fr", "Vincent", devis(v), v))
                .expectErrorMatches(e -> e instanceof IllegalStateException && e.getMessage().contains("SMTP indisponible"))
                .verify();
    }
}
