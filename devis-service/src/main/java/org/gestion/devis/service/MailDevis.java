package org.gestion.devis.service;

import jakarta.mail.internet.MimeMessage;
import org.gestion.devis.dto.DevisResponse;
import org.gestion.devis.dto.LigneDevisResponse;
import org.gestion.devis.dto.LigneServiceResponse;
import org.gestion.devis.dto.VersionDevisResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/**
 * E-mail d'un devis envoyé au client : référence, version, lignes, totaux, validité et commentaire.
 * Même serveur SMTP que les confirmations de commande (spring.mail.*, secret mail-secret dans k8s).
 */
@Service
public class MailDevis {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final String GAUCHE = "left";
    private static final String DROITE = "right";

    private final JavaMailSender mailSender;
    private final String expediteur;

    public MailDevis(JavaMailSender mailSender, @Value("${mail.from}") String expediteur) {
        this.mailSender = mailSender;
        this.expediteur = expediteur;
    }

    public Mono<Void> envoyer(String destinataire, String nomClient, DevisResponse devis, VersionDevisResponse version) {
        return Mono.fromRunnable(() -> {
            try {
                MimeMessage message = mailSender.createMimeMessage();
                MimeMessageHelper helper = new MimeMessageHelper(message, true, "UTF-8");
                helper.setFrom(expediteur);
                helper.setTo(destinataire);
                helper.setSubject(sujet(devis, version));
                helper.setText(corps(nomClient, devis, version), true);
                mailSender.send(message);
            } catch (Exception e) {
                throw new IllegalStateException("Envoi de l'e-mail impossible : " + e.getMessage(), e);
            }
        }).subscribeOn(Schedulers.boundedElastic()).then();
    }

    static String sujet(DevisResponse devis, VersionDevisResponse version) {
        return "Votre devis " + devis.reference()
                + (version.numeroVersion() != null && version.numeroVersion() > 1 ? " (version " + version.numeroVersion() + ")" : "");
    }

    /** Corps HTML ; tout texte venant des données (noms, produits, commentaire) est échappé. */
    static String corps(String nomClient, DevisResponse devis, VersionDevisResponse version) {
        StringBuilder lignes = new StringBuilder();
        for (LigneDevisResponse l : version.lignes()) {
            lignes.append(ligne(l.name(), String.valueOf(l.quantite()), euros(l.prixUnitaireHT()), l.tauxTVA(), l.totalLigneHT()));
        }
        if (version.services() != null) {
            for (LigneServiceResponse s : version.services()) {
                lignes.append(ligne(s.libelle(), "", "forfait", s.tauxTVA(), s.montantHT()));
            }
        }
        String commentaire = version.commentaire() == null || version.commentaire().isBlank() ? ""
                : "<p style=\"margin:24px 0 0;padding:14px 16px;background:#FBF8F5;border-radius:10px;white-space:pre-line\">"
                  + texte(version.commentaire()) + "</p>";
        return "<html><body style=\"margin:0;padding:24px;background:#FBF8F5;font-family:Arial,sans-serif;color:#2A1A1F\">"
                + "<div style=\"max-width:640px;margin:0 auto;background:#FFFFFF;border:1px solid #EDE6E2;border-radius:14px;overflow:hidden\">"
                + "<div style=\"background:#7A1F3D;color:#FFFFFF;padding:22px 28px;font-size:20px;font-weight:bold\">lorrconnect</div>"
                + "<div style=\"padding:28px\">"
                + "<p style=\"margin:0 0 16px\">Bonjour " + texte(nomClient) + ",</p>"
                + "<p style=\"margin:0 0 20px\">Veuillez trouver ci-dessous notre devis <strong>" + texte(devis.reference()) + "</strong>"
                + (version.numeroVersion() != null && version.numeroVersion() > 1 ? " (version " + version.numeroVersion() + ")" : "")
                + ", valable jusqu'au <strong>" + date(version.dateValidite()) + "</strong>.</p>"
                + "<table style=\"width:100%;border-collapse:collapse;font-size:14px\">"
                + "<thead><tr style=\"background:#FBF8F5;color:#6B5B60\">"
                + entete("Désignation", GAUCHE) + entete("Qté", DROITE) + entete("PU HT", DROITE)
                + entete("TVA", DROITE) + entete("Total HT", DROITE)
                + "</tr></thead><tbody>" + lignes + "</tbody></table>"
                + "<table style=\"margin:20px 0 0 auto;font-size:14px\">"
                + total("Total HT", euros(version.totalHT()), false)
                + total("TVA", euros(version.totalTVA()), false)
                + total("Total TTC", euros(version.totalTTC()), true)
                + "</table>"
                + commentaire
                + "<p style=\"margin:24px 0 0;color:#6B5B60;font-size:13px\">Devis émis le " + date(version.dateEmission())
                + ". Pour l'accepter ou nous poser une question, répondez simplement à cet e-mail.</p>"
                + "</div></div></body></html>";
    }

    /** Ligne du tableau de l'e-mail ; une prestation forfaitaire n'a ni quantité ni prix unitaire. */
    private static String ligne(String designation, String quantite, String prixHT, BigDecimal tva, BigDecimal totalHT) {
        return "<tr>"
                + cellule(texte(designation), GAUCHE)
                + cellule(quantite, DROITE)
                + cellule(prixHT, DROITE)
                + cellule(pourcent(tva), DROITE)
                + cellule(euros(totalHT), DROITE)
                + "</tr>";
    }

    private static String entete(String libelle, String alignement) {
        return "<th style=\"padding:10px 12px;text-align:" + alignement + ";font-size:12px;text-transform:uppercase\">" + libelle + "</th>";
    }

    private static String cellule(String contenu, String alignement) {
        return "<td style=\"padding:10px 12px;text-align:" + alignement + ";border-top:1px solid #EDE6E2\">" + contenu + "</td>";
    }

    private static String total(String libelle, String montant, boolean fort) {
        String style = fort ? "font-weight:bold;font-size:16px;padding-top:8px" : "color:#6B5B60";
        return "<tr><td style=\"padding:4px 24px 4px 0;" + style + "\">" + libelle + "</td>"
                + "<td style=\"padding:4px 0;text-align:right;" + style + "\">" + montant + "</td></tr>";
    }

    private static String texte(String valeur) {
        return valeur == null ? "" : HtmlUtils.htmlEscape(valeur);
    }

    static String euros(BigDecimal montant) {
        if (montant == null) return "—";
        NumberFormat f = NumberFormat.getCurrencyInstance(Locale.FRANCE);
        // espaces insécables (fines et normales) du format français → espace simple, lisible dans tous les clients mail
        return f.format(montant).replace('\u202F', ' ').replace('\u00A0', ' ');
    }

    private static String pourcent(BigDecimal taux) {
        return taux == null ? "—" : taux.stripTrailingZeros().toPlainString().replace('.', ',') + " %";
    }

    private static String date(LocalDate jour) {
        return jour == null ? "—" : jour.format(DATE);
    }
}
