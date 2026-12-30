package io.digiservices.ecreditservice.utils;

import io.digiservices.ecreditservice.dto.EcheancierDto;
import io.digiservices.ecreditservice.dto.SimulationCreditDto;
import io.digiservices.ecreditservice.exception.ValidationException;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Base;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Mode;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Parametres;
import io.digiservices.ecreditservice.utils.SimulateurCreditCalculateur.Periodicite;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Cas de référence du simulateur : le classeur fourni par la DSIG et des plans réels relus dans
 * PR.PR_PLAN_PAGOS le 30/12/2026. Le moteur doit les reproduire au centime.
 */
class SimulateurCreditCalculateurTest {

    /** Classeur « Simulateur PLAN_PAGOS » : 10 M à 36 %, 4 échéances trimestrielles, différé de 3 mois, 30/360. */
    @Test
    void exempleDuClasseur_trimestriel_differe3() {
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("10000000"), bd("36"), 15, 3, Periodicite.TR, LocalDate.of(2025, 1, 14), null,
                Base.FORFAIT_360, Mode.DEGRESSIF, false));

        assertEquals(4, s.getNombreEcheances());
        assertEquals(LocalDate.of(2025, 7, 14), s.getLignes().get(0).getDateEcheance());
        assertEquals(180, s.getLignes().get(0).getJours());
        assertEquals(bd("1800000.00"), s.getLignes().get(0).getInteret());
        assertEquals(bd("675000.00"), s.getLignes().get(1).getInteret());
        assertEquals(bd("450000.00"), s.getLignes().get(2).getInteret());
        assertEquals(bd("225000.00"), s.getLignes().get(3).getInteret());
        assertEquals(LocalDate.of(2026, 4, 14), s.getLignes().get(3).getDateEcheance());
        assertEquals(bd("3150000.00"), s.getTotalInterets());
        assertEquals(bd("13150000.00"), s.getTotalARembourser());
        assertEquals(bd("4300000.00"), s.getEcheanceMax());
        assertEquals(1, s.getNumeroEcheanceMax());
        assertEquals(450, s.getReperesSaf().getPlazoCreditoJours());
    }

    /** Crédit réel 706/291586 : 40 M à 18 %, 48 mensualités, calendrier 1 (jours réels / 365). */
    @Test
    void creditReel706_291586_joursReels365() {
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("40000000"), bd("18"), 48, 0, Periodicite.ME, LocalDate.of(2023, 1, 12), null,
                Base.REEL_365, Mode.DEGRESSIF, false));

        assertEquals(48, s.getLignes().size());
        SimulationCreditDto.Ligne l1 = s.getLignes().get(0);
        assertEquals(LocalDate.of(2023, 2, 12), l1.getDateEcheance());
        assertEquals(31, l1.getJours());
        assertEquals(bd("833333.33"), l1.getCapital());
        assertEquals(bd("611506.85"), l1.getInteret());
        assertEquals(bd("1444840.18"), l1.getMontant());
        assertEquals(bd("540821.92"), s.getLignes().get(1).getInteret());   // février : 28 jours
        assertEquals(bd("586027.40"), s.getLignes().get(2).getInteret());
        assertEquals(bd("417123.29"), s.getLignes().get(13).getInteret());  // février 2024 : 29 jours sur 365

        SimulationCreditDto.Ligne derniere = s.getLignes().get(47);
        assertEquals(LocalDate.of(2027, 1, 12), derniere.getDateEcheance());
        assertEquals(bd("833333.49"), derniere.getCapital());              // reliquat d'arrondi
        assertEquals(bd("12739.73"), derniere.getInteret());
        assertEquals(bd("0.00"), derniere.getCapitalRestantApres());

        assertEquals(bd("14698767.20"), s.getTotalInterets());
        assertEquals(1461, s.getReperesSaf().getPlazoCreditoJours());       // PLAZO_CREDITO du crédit
        assertEquals(1, s.getReperesSaf().getTipCalendario());
    }

    /** Plans relus le 30/12/2026 : première échéance des crédits 552750 (calendrier 1) et 552787 (calendrier 2). */
    @Test
    void premieresEcheancesDesPlansSaf() {
        SimulationCreditDto reel = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("4000000"), bd("18"), 12, 0, Periodicite.ME, LocalDate.of(2026, 12, 24), null,
                Base.REEL_365, Mode.DEGRESSIF, false));
        assertEquals(bd("333333.33"), reel.getLignes().get(0).getCapital());
        assertEquals(bd("61150.68"), reel.getLignes().get(0).getInteret());
        assertEquals(bd("394484.01"), reel.getLignes().get(0).getMontant());
        assertEquals(365, reel.getReperesSaf().getPlazoCreditoJours());

        SimulationCreditDto forfait = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("25000000"), bd("36"), 12, 0, Periodicite.ME, LocalDate.of(2026, 12, 29), null,
                Base.FORFAIT_360, Mode.DEGRESSIF, false));
        assertEquals(bd("2083333.33"), forfait.getLignes().get(0).getCapital());
        assertEquals(bd("750000.00"), forfait.getLignes().get(0).getInteret());
        assertEquals(bd("2833333.33"), forfait.getLignes().get(0).getMontant());
        assertEquals(360, forfait.getReperesSaf().getPlazoCreditoJours());
    }

    /** Type d'échéance 7 : crédit 552619 (3,7 M à 18 %, 12 mois) et type de crédit 33 (1 M à 18 %, 4 mois). */
    @Test
    void interetsLineaires_typeEcheance7() {
        // Calendrier 1 dans SAF, et pourtant 55 500 chaque mois : le linéaire ignore les jours réels
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("3700000"), bd("18"), 12, 0, Periodicite.ME, LocalDate.of(2026, 12, 19), null,
                Base.REEL_365, Mode.LINEAIRE, false));
        for (int k = 0; k < 11; k++) {
            assertEquals(bd("308333.33"), s.getLignes().get(k).getCapital());
            assertEquals(bd("55500.00"), s.getLignes().get(k).getInteret());
            assertEquals(bd("363833.33"), s.getLignes().get(k).getMontant());
        }
        assertEquals(bd("308333.37"), s.getLignes().get(11).getCapital());
        assertEquals(bd("363833.37"), s.getLignes().get(11).getMontant());
        assertEquals(bd("666000.00"), s.getTotalInterets());
        assertEquals("7", s.getReperesSaf().getTipCuota());

        SimulationCreditDto t33 = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("1000000"), bd("18"), 4, 0, Periodicite.ME, LocalDate.of(2026, 12, 22), null,
                Base.FORFAIT_360, Mode.LINEAIRE, false));
        assertEquals(bd("265000.00"), t33.getEcheanceMax());
        assertEquals(bd("265000.00"), t33.getLignes().get(3).getMontant());
    }

    /** Règle agricole du 18/09/2026 : mêmes dates et mêmes montants que l'échéancier des dossiers. */
    @Test
    void regleAgricole_identiqueALEcheancierDesDossiers() {
        LocalDate octroi = LocalDate.of(2026, 7, 10);
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("2000000"), bd("36"), 9, 7, Periodicite.ME, octroi, null,
                Base.FORFAIT_360, Mode.DEGRESSIF, true));
        EcheancierDto dossier = EcheancierCalculateur.calculer(bd("2000000"), bd("3"), 9, 7, 2, octroi);

        assertTrue(s.isRegleAgricole());
        assertEquals(2, s.getLignes().size());
        for (int k = 0; k < 2; k++) {
            assertEquals(dossier.getLignes().get(k).getDateEcheance(), s.getLignes().get(k).getDateEcheance());
            assertEquals(dossier.getLignes().get(k).getInteret(), s.getLignes().get(k).getInteret());
            assertEquals(dossier.getLignes().get(k).getMontant(), s.getLignes().get(k).getMontant());
        }
        assertEquals(LocalDate.of(2027, 2, 10), s.getDatePremiereEcheance());
        assertEquals(bd("1480000.00"), s.getEcheanceMax());
        assertEquals(bd("1030000.00"), s.getLignes().get(1).getMontant());
        assertEquals(270, s.getReperesSaf().getPlazoCreditoJours());
    }

    /** Hors produits agricoles, la première échéance tombe une période après la fin du différé. */
    @Test
    void differeStandard_premiereEcheanceApresDiffereePlusUnePeriode() {
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("2000000"), bd("36"), 9, 7, Periodicite.ME, LocalDate.of(2026, 7, 10), null,
                Base.FORFAIT_360, Mode.DEGRESSIF, false));
        assertFalse(s.isRegleAgricole());
        assertEquals(LocalDate.of(2027, 3, 10), s.getDatePremiereEcheance());
        assertEquals(bd("480000.00"), s.getLignes().get(0).getInteret());   // 8 mois x 3 % x 2 M
    }

    /** Date de première échéance saisie : relevé SAF 28/08/2026 -> 20/03/2027 = 202 jours, 4 040 000 d'intérêts. */
    @Test
    void premiereEcheanceSaisie_jours30360() {
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("40000000"), bd("18"), 9, 6, Periodicite.ME, LocalDate.of(2026, 8, 28), LocalDate.of(2027, 3, 20),
                Base.FORFAIT_360, Mode.DEGRESSIF, false));
        assertEquals(202, s.getLignes().get(0).getJours());
        assertEquals(bd("4040000.00"), s.getLignes().get(0).getInteret());
        assertTrue(s.isPremiereEcheanceSaisie());
    }

    /** Calcul inverse : 1 500 000 par mois, 12 mensualités à 36 % en 30/360 -> 13 235 294, arrondi au millier inférieur. */
    @Test
    void montantMaximal_echeanceSupportable() {
        Parametres p = new Parametres(BigDecimal.ONE, bd("36"), 12, 0, Periodicite.ME,
                LocalDate.of(2027, 1, 15), null, Base.FORFAIT_360, Mode.DEGRESSIF, false);
        BigDecimal montant = SimulateurCreditCalculateur.montantMaximal(p, bd("1500000"), bd("1000"));
        assertEquals(0, bd("13235000").compareTo(montant));

        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(montant, bd("36"), 12, 0,
                Periodicite.ME, LocalDate.of(2027, 1, 15), null, Base.FORFAIT_360, Mode.DEGRESSIF, false));
        assertTrue(s.getEcheanceMax().compareTo(bd("1500000")) <= 0);
    }

    /** En jours réels, l'échéance la plus lourde n'est pas toujours la première : aucune ne doit dépasser. */
    @Test
    void montantMaximal_joursReels_aucuneEcheanceNeDepasse() {
        Parametres p = new Parametres(BigDecimal.ONE, bd("18"), 48, 0, Periodicite.ME,
                LocalDate.of(2027, 1, 31), null, Base.REEL_365, Mode.DEGRESSIF, false);
        BigDecimal montant = SimulateurCreditCalculateur.montantMaximal(p, bd("1000000"), bd("1000"));
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(montant, bd("18"), 48, 0,
                Periodicite.ME, LocalDate.of(2027, 1, 31), null, Base.REEL_365, Mode.DEGRESSIF, false));
        assertTrue(s.getEcheanceMax().compareTo(bd("1000000")) <= 0);
        assertTrue(s.getEcheanceMax().compareTo(bd("990000")) > 0);
    }

    @Test
    void modalitesIncoherentes_refusees() {
        // 10 mois moins 3 de différé = 7 mois : pas un multiple d'un trimestre
        assertThrows(ValidationException.class, () -> SimulateurCreditCalculateur.calculer(new Parametres(
                bd("1000000"), bd("36"), 10, 3, Periodicite.TR, LocalDate.of(2027, 1, 15), null,
                Base.FORFAIT_360, Mode.DEGRESSIF, false)));
        // différé égal à la durée
        assertThrows(ValidationException.class, () -> SimulateurCreditCalculateur.calculer(new Parametres(
                bd("1000000"), bd("36"), 6, 6, Periodicite.ME, LocalDate.of(2027, 1, 15), null,
                Base.FORFAIT_360, Mode.DEGRESSIF, false)));
        // première échéance avant la mise en place
        assertThrows(ValidationException.class, () -> SimulateurCreditCalculateur.calculer(new Parametres(
                bd("1000000"), bd("36"), 6, 0, Periodicite.ME, LocalDate.of(2027, 1, 15), LocalDate.of(2027, 1, 10),
                Base.FORFAIT_360, Mode.DEGRESSIF, false)));
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }
}
