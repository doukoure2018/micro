package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.CreditClotureResteDuDto;
import io.digiservices.clients.portefeuille.CreditClotureResteDuRegle;
import io.digiservices.clients.portefeuille.DossierCreditClotureSafDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La verification a l'unite doit dire EXACTEMENT ce que dit la detection horaire : si les deux
 * divergeaient, un credit paraitrait regularise quand l'agence clique, puis reviendrait au passage
 * suivant — ou l'inverse.
 */
class CreditClotureResteDuVerdictTest {

    private static final LocalDate DEBUT = LocalDate.of(2026, 1, 1);
    private static final BigDecimal SEUIL = new BigDecimal("1000");

    private static DossierCreditClotureSafDto dossier(String etat, String solde, LocalDate cloture,
                                                      int echeances, String capital, String interets) {
        return DossierCreditClotureSafDto.builder()
                .codAgencia("351").numCredito(502515L).codCliente("35100001234")
                .indEstado(etat).monSaldo(solde == null ? null : new BigDecimal(solde))
                .fecCancelacion(cloture).monCredito(new BigDecimal("3000000"))
                .nbEcheances(echeances).resteCapital(new BigDecimal(capital))
                .resteInterets(new BigDecimal(interets)).resteAutres(BigDecimal.ZERO)
                .capitalPaye(new BigDecimal("1800000")).nbPaiements(5)
                .build();
    }

    @Test
    @DisplayName("credit 502515 (agence 351) toujours clos avec du capital : la ligne reste ouverte")
    void toujoursEnAnomalie() {
        var v = CreditClotureResteDuVerdict.verdict(
                dossier("C", "0", LocalDate.of(2026, 9, 12), 4, "1200000", "80000"), DEBUT, SEUIL);
        assertEquals(CreditClotureResteDuVerdict.TOUJOURS_EN_ANOMALIE, v.conclusion());
        assertFalse(v.ferme());
        assertEquals(CreditClotureResteDuDto.CAPITAL_NON_REMBOURSE, v.famille());
        assertEquals(0, new BigDecimal("1280000").compareTo(v.resteTotal()));
    }

    @Test
    @DisplayName("credit rouvert : regularise, la ligne se referme")
    void creditRouvert() {
        var v = CreditClotureResteDuVerdict.verdict(
                dossier("D", "1200000", LocalDate.of(2026, 9, 12), 4, "1200000", "80000"), DEBUT, SEUIL);
        assertEquals(CreditClotureResteDuVerdict.CORRIGE, v.conclusion());
        assertTrue(v.ferme());
    }

    @Test
    @DisplayName("plan solde : regularise, la ligne se referme")
    void planSolde() {
        var v = CreditClotureResteDuVerdict.verdict(
                dossier("C", "0", LocalDate.of(2026, 9, 12), 0, "0", "0"), DEBUT, SEUIL);
        assertEquals(CreditClotureResteDuVerdict.CORRIGE, v.conclusion());
    }

    @Test
    @DisplayName("credit disparu de SAF : hors perimetre, pas une panne")
    void creditDisparu() {
        var v = CreditClotureResteDuVerdict.verdict(null, DEBUT, SEUIL);
        assertEquals(CreditClotureResteDuVerdict.HORS_PERIMETRE, v.conclusion());
        assertTrue(v.ferme());
    }

    @Test
    @DisplayName("reste negatif ou cloture avant la date de depart : hors perimetre")
    void horsPerimetre() {
        assertEquals(CreditClotureResteDuVerdict.HORS_PERIMETRE, CreditClotureResteDuVerdict.verdict(
                dossier("C", "0", LocalDate.of(2026, 9, 12), 2, "-100", "50000"), DEBUT, SEUIL).conclusion());
        assertEquals(CreditClotureResteDuVerdict.HORS_PERIMETRE, CreditClotureResteDuVerdict.verdict(
                dossier("C", "0", LocalDate.of(2025, 6, 1), 2, "500000", "0"), DEBUT, SEUIL).conclusion());
    }

    @Test
    @DisplayName("parite avec la regle de detection : la ligne se ferme si et seulement si la regle ne retient plus le credit")
    void pariteAvecLaDetection() {
        List<DossierCreditClotureSafDto> cas = List.of(
                dossier("C", "0", LocalDate.of(2026, 9, 12), 4, "1200000", "80000"),
                dossier("C", "0", LocalDate.of(2026, 9, 12), 1, "600", "400"),          // reste = seuil
                dossier("C", "0", LocalDate.of(2026, 9, 12), 1, "600", "401"),          // juste au-dessus
                dossier("C", "0", LocalDate.of(2026, 9, 12), 0, "0", "0"),              // plan solde
                dossier("C", "0", LocalDate.of(2026, 9, 12), 2, "-1", "90000"),         // trop-percu
                dossier("C", "0", LocalDate.of(2025, 12, 31), 2, "900000", "0"),        // avant la date
                dossier("C", "0", DEBUT, 2, "900000", "0"),                             // le jour meme
                dossier("C", "5000", LocalDate.of(2026, 9, 12), 2, "900000", "0"),      // solde non nul
                dossier("A", "0", LocalDate.of(2026, 9, 12), 2, "900000", "0"),         // rouvert
                dossier("J", "900000", LocalDate.of(2026, 9, 12), 2, "900000", "0"));   // contentieux
        for (DossierCreditClotureSafDto d : cas) {
            boolean retenu = CreditClotureResteDuRegle.enAnomalie(d.getIndEstado(), d.getMonSaldo(),
                    d.getFecCancelacion(), DEBUT, d.getNbEcheances(), d.getResteCapital(),
                    d.getResteInterets(), d.getResteAutres(), SEUIL);
            var v = CreditClotureResteDuVerdict.verdict(d, DEBUT, SEUIL);
            assertEquals(retenu, !v.ferme(), () -> "divergence detection / verification pour " + d);
        }
    }
}
