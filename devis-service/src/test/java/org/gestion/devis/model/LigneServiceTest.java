package org.gestion.devis.model;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class LigneServiceTest {

    private static final BigDecimal MONTANT = new BigDecimal("10.00");
    private static final BigDecimal TVA = new BigDecimal("20.00");

    @Test
    void creer_forfaitSansProduitNiQuantite_arrondiAuCentime() {
        LigneService service = LigneService.creer("  Installation sur site  ", new BigDecimal("91"), new BigDecimal("20"));

        assertEquals("Installation sur site", service.getLibelle());
        assertEquals(new BigDecimal("91.00"), service.getMontantHT());
        assertEquals(new BigDecimal("20.00"), service.getTauxTVA());
        assertEquals(new BigDecimal("18.20"), service.getMontantTVA());
        assertEquals(new BigDecimal("109.20"), service.getMontantTTC());
        assertNull(service.getId());
    }

    @Test
    void creer_refuseLesValeursInvalides() {
        String tropLong = "x".repeat(256);
        BigDecimal montantNegatif = new BigDecimal("-1");
        BigDecimal tvaHorsBornes = new BigDecimal("120");
        BigDecimal tvaNegative = new BigDecimal("-5");
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer(" ", MONTANT, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer(null, MONTANT, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer(tropLong, MONTANT, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", null, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", montantNegatif, TVA));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", MONTANT, tvaHorsBornes));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", MONTANT, tvaNegative));
        assertThrows(IllegalArgumentException.class, () -> LigneService.creer("Pose", MONTANT, null));
    }

    @Test
    void accesseurs() {
        LigneService service = new LigneService();
        service.setId(4L);
        service.setVersionId(2L);
        service.setLibelle("Livraison");
        service.setMontantHT(MONTANT);
        service.setTauxTVA(TVA);

        assertEquals(4L, service.getId());
        assertEquals(2L, service.getVersionId());
        assertEquals("Livraison", service.getLibelle());
        assertEquals(new BigDecimal("12.00"), service.getMontantTTC());
    }
}
