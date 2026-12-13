package org.gestion.devis.model;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LigneServiceTest {

    private static final BigDecimal PRIX = new BigDecimal("10.00");
    private static final BigDecimal TVA = new BigDecimal("20.00");

    @Test
    void creer_prestationSansProduit_arrondieAuCentime() {
        LigneService service = LigneService.creer("  Installation sur site  ", 2, new BigDecimal("45.5"), new BigDecimal("20"));

        assertEquals("Installation sur site", service.getLibelle());
        assertEquals(new BigDecimal("45.50"), service.getPrixUnitaireHT());
        assertEquals(new BigDecimal("20.00"), service.getTauxTVA());
        assertEquals(new BigDecimal("91.00"), service.getTotalLigneHT());
        assertEquals(new BigDecimal("18.20"), service.getMontantTVA());
        assertEquals(new BigDecimal("109.20"), service.getTotalLigneTTC());
        assertNull(service.getId());
    }

    @Test
    void creer_refuseLesValeursInvalides() {
        String tropLong = "x".repeat(256);
        BigDecimal prixNegatif = new BigDecimal("-1");
        BigDecimal tvaHorsBornes = new BigDecimal("120");
        BigDecimal tvaNegative = new BigDecimal("-5");
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer(" ", 1, PRIX, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer(null, 1, PRIX, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer(tropLong, 1, PRIX, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", 0, PRIX, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", 1, null, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", 1, prixNegatif, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", 1, PRIX, tvaHorsBornes));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", 1, PRIX, tvaNegative));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", 1, PRIX, null));
    }

    @Test
    void changerQuantite() {
        LigneService service = LigneService.creer("Pose", 1, PRIX, TVA);
        service.changerQuantite(3);

        assertEquals(new BigDecimal("30.00"), service.getTotalLigneHT());
        assertThrows(IllegalArgumentException.class, () -> service.changerQuantite(0));
    }

    @Test
    void accesseurs() {
        LigneService service = new LigneService();
        service.setId(4L);
        service.setVersionId(2L);
        service.setLibelle("Livraison");
        service.setQuantite(1);
        service.setPrixUnitaireHT(PRIX);
        service.setTauxTVA(TVA);

        assertEquals(4L, service.getId());
        assertEquals(2L, service.getVersionId());
        assertEquals("Livraison", service.getLibelle());
        assertEquals(1, service.getQuantite());
        assertEquals(new BigDecimal("12.00"), service.getTotalLigneTTC());
    }
}
