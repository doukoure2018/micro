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

    // ============================ types d'échéance 2, 5 et 4 ============================

    /** Type 2, calendrier 2 : l'annuité classique. Crédits 612/552677, 555/552583 et 558/552649. */
    @Test
    void echeanceConstante_30360_plansSaf() {
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("10000000"), bd("36"), 12, 0, Periodicite.ME, LocalDate.of(2026, 12, 21), null,
                Base.FORFAIT_360, Mode.ANNUITE, false));
        SimulationCreditDto.Ligne l1 = s.getLignes().get(0);
        assertEquals(LocalDate.of(2027, 1, 21), l1.getDateEcheance());
        assertEquals(bd("300000.00"), l1.getInteret());
        assertEquals(bd("704620.85"), l1.getCapital());
        assertEquals(bd("1004620.85"), l1.getMontant());
        assertEquals(bd("9295379.15"), l1.getCapitalRestantApres());
        // Toutes les échéances sauf la dernière sont égales ; la dernière solde le capital au centime
        for (int k = 0; k < 11; k++) {
            assertEquals(bd("1004620.85"), s.getLignes().get(k).getMontant());
        }
        assertEquals(0, s.getLignes().get(11).getCapitalRestantApres().signum());
        assertTrue(s.getLignes().get(11).getMontant().subtract(bd("1004620.85")).abs().compareTo(bd("0.10")) < 0);
        assertEquals("2", s.getReperesSaf().getTipCuota());
        assertEquals(360, s.getReperesSaf().getPlazoCreditoJours());

        SimulationCreditDto tr = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("10000000"), bd("36"), 12, 0, Periodicite.TR, LocalDate.of(2026, 12, 18), null,
                Base.FORFAIT_360, Mode.ANNUITE, false));
        assertEquals(4, tr.getNombreEcheances());
        assertEquals(90, tr.getLignes().get(0).getJours());
        assertEquals(bd("900000.00"), tr.getLignes().get(0).getInteret());
        assertEquals(bd("2186686.62"), tr.getLignes().get(0).getCapital());
        assertEquals(bd("3086686.62"), tr.getLignes().get(0).getMontant());

        SimulationCreditDto tr5 = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("5000000"), bd("36"), 12, 0, Periodicite.TR, LocalDate.of(2026, 12, 19), null,
                Base.FORFAIT_360, Mode.ANNUITE, false));
        assertEquals(bd("1543343.31"), tr5.getLignes().get(0).getMontant());
        assertEquals(bd("3906656.69"), tr5.getLignes().get(0).getCapitalRestantApres());
    }

    /**
     * Type 2, calendrier 1 : SAF résout l'échéance sur les jours réels. Crédits 558/551746,
     * 558/551808 et 558/551220. L'annuité classique donnerait 1 375 199,89 et non 1 375 059,58.
     */
    @Test
    void echeanceConstante_joursReels_plansSaf() {
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("15000000"), bd("18"), 12, 0, Periodicite.ME, LocalDate.of(2026, 12, 11), null,
                Base.REEL_365, Mode.ANNUITE, false));
        assertEquals(31, s.getLignes().get(0).getJours());
        assertEquals(bd("229315.07"), s.getLignes().get(0).getInteret());
        assertEquals(bd("1145744.51"), s.getLignes().get(0).getCapital());
        assertEquals(bd("1375059.58"), s.getLignes().get(0).getMontant());
        assertEquals(bd("13854255.49"), s.getLignes().get(0).getCapitalRestantApres());
        assertEquals(365, s.getReperesSaf().getPlazoCreditoJours());
        assertEquals(0, s.getLignes().get(11).getCapitalRestantApres().signum());

        SimulationCreditDto quatre = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("4000000"), bd("18"), 12, 0, Periodicite.ME, LocalDate.of(2026, 12, 11), null,
                Base.REEL_365, Mode.ANNUITE, false));
        assertEquals(bd("61150.68"), quatre.getLignes().get(0).getInteret());
        assertEquals(bd("305531.87"), quatre.getLignes().get(0).getCapital());
        assertEquals(bd("366682.55"), quatre.getLignes().get(0).getMontant());

        SimulationCreditDto trois = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("2000000"), bd("24"), 3, 0, Periodicite.ME, LocalDate.of(2026, 12, 7), null,
                Base.REEL_365, Mode.ANNUITE, false));
        assertEquals(bd("40767.12"), trois.getLignes().get(0).getInteret());
        assertEquals(bd("652821.61"), trois.getLignes().get(0).getCapital());
        assertEquals(bd("693588.73"), trois.getLignes().get(0).getMontant());
        assertEquals(bd("1347178.39"), trois.getLignes().get(0).getCapitalRestantApres());
    }

    /** Type 5 : crédit 401/550319, 10 M à 36 %, 11 mensualités d'intérêts, capital à la dernière. */
    @Test
    void interetsPeriodiques_capitalALaFin_planSaf() {
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("10000000"), bd("36"), 11, 0, Periodicite.ME, LocalDate.of(2026, 11, 21), null,
                Base.FORFAIT_360, Mode.INTERETS_PERIODIQUES, false));
        assertEquals(11, s.getLignes().size());
        for (int k = 0; k < 10; k++) {
            assertEquals(0, s.getLignes().get(k).getCapital().signum());
            assertEquals(bd("300000.00"), s.getLignes().get(k).getMontant());
            assertEquals(bd("10000000.00"), s.getLignes().get(k).getCapitalRestantApres());
        }
        SimulationCreditDto.Ligne derniere = s.getLignes().get(10);
        assertEquals(LocalDate.of(2027, 10, 21), derniere.getDateEcheance());
        assertEquals(bd("10000000.00"), derniere.getCapital());
        assertEquals(bd("10300000.00"), derniere.getMontant());
        assertEquals(0, derniere.getCapitalRestantApres().signum());
        assertEquals(bd("13300000.00"), s.getTotalARembourser());   // la ligne 0 du plan SAF
        assertEquals(11, s.getNumeroEcheanceMax());
        assertEquals("5", s.getReperesSaf().getTipCuota());
        assertEquals(330, s.getReperesSaf().getPlazoCreditoJours());
    }

    /** Type 4 : crédits 402/550703, 801/551245 et 801/551504, une seule ligne au terme. */
    @Test
    void uneSeuleEcheanceATerme_plansSaf() {
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("50000000"), bd("36"), 5, 0, Periodicite.ME, LocalDate.of(2026, 11, 24), null,
                Base.FORFAIT_360, Mode.IN_FINE, false));
        assertEquals(1, s.getLignes().size());
        assertEquals(LocalDate.of(2027, 4, 24), s.getLignes().get(0).getDateEcheance());
        assertEquals(150, s.getLignes().get(0).getJours());
        assertEquals(bd("7500000.00"), s.getLignes().get(0).getInteret());
        assertEquals(bd("57500000.00"), s.getLignes().get(0).getMontant());
        // SAF garde la durée en mois dans le nombre d'échéances : 5, mensuelle, 150 jours
        assertEquals(5, s.getReperesSaf().getCantCuotas());
        assertEquals("ME", s.getReperesSaf().getPerCuota());
        assertEquals(150, s.getReperesSaf().getPlazoCreditoJours());
        assertEquals("4", s.getReperesSaf().getTipCuota());

        // La périodicité n'entre pas en jeu : 10 mois en « trimestriel » reste une seule échéance
        SimulationCreditDto dix = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("5000000"), bd("36"), 10, 0, Periodicite.TR, LocalDate.of(2026, 12, 8), null,
                Base.FORFAIT_360, Mode.IN_FINE, false));
        assertEquals(LocalDate.of(2027, 10, 8), dix.getLignes().get(0).getDateEcheance());
        assertEquals(bd("6500000.00"), dix.getEcheanceMax());

        SimulationCreditDto douze = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("4000000"), bd("36"), 12, 0, Periodicite.ME, LocalDate.of(2026, 12, 9), null,
                Base.FORFAIT_360, Mode.IN_FINE, false));
        assertEquals(bd("5440000.00"), douze.getEcheanceMax());

        // Crédit 352/551698 (type 5 à une seule échéance) : 16,5 M à 36 % sur 60 jours
        SimulationCreditDto soixante = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("16500000"), bd("36"), 2, 0, Periodicite.ME, LocalDate.of(2026, 12, 11), null,
                Base.FORFAIT_360, Mode.IN_FINE, false));
        assertEquals(LocalDate.of(2027, 2, 11), soixante.getLignes().get(0).getDateEcheance());
        assertEquals(bd("990000.00"), soixante.getTotalInterets());
        assertEquals(bd("17490000.00"), soixante.getEcheanceMax());

        // Un différé n'a pas de sens pour une seule échéance
        assertThrows(ValidationException.class, () -> SimulateurCreditCalculateur.calculer(new Parametres(
                bd("4000000"), bd("36"), 12, 2, Periodicite.ME, LocalDate.of(2026, 12, 9), null,
                Base.FORFAIT_360, Mode.IN_FINE, false)));
    }

    /**
     * Échéance constante avec différé : pas de plan réel pour cette règle. Choix retenu, cohérent
     * avec le capital constant : l'annuité se calcule sur les périodes ordinaires et les intérêts
     * du différé s'ajoutent à la première échéance, sans jamais grossir le capital.
     */
    @Test
    void echeanceConstante_avecDiffere_interetsSurLaPremiere() {
        SimulationCreditDto s = SimulateurCreditCalculateur.calculer(new Parametres(
                bd("10000000"), bd("36"), 14, 2, Periodicite.ME, LocalDate.of(2026, 12, 21), null,
                Base.FORFAIT_360, Mode.ANNUITE, false));
        assertEquals(12, s.getNombreEcheances());
        assertEquals(60, s.getJoursDiffere());
        assertEquals(90, s.getLignes().get(0).getJours());
        assertEquals(bd("704620.85"), s.getLignes().get(0).getCapital());
        assertEquals(bd("900000.00"), s.getLignes().get(0).getInteret());       // 300 000 + 600 000 de différé
        assertEquals(bd("1604620.85"), s.getLignes().get(0).getMontant());
        assertEquals(bd("1004620.85"), s.getLignes().get(1).getMontant());
        assertEquals(0, s.getLignes().get(11).getCapitalRestantApres().signum());
        assertEquals(1, s.getNumeroEcheanceMax());
    }

    @Test
    void montantMaximal_nouveauxTypes() {
        BigDecimal mille = bd("1000");
        // Échéance constante : 1 005 000 par mois, 12 mois à 36 % -> 10 003 000
        Parametres annuite = new Parametres(BigDecimal.ONE, bd("36"), 12, 0, Periodicite.ME,
                LocalDate.of(2026, 12, 21), null, Base.FORFAIT_360, Mode.ANNUITE, false);
        BigDecimal m = SimulateurCreditCalculateur.montantMaximal(annuite, bd("1005000"), mille);
        assertEquals(0, bd("10003000").compareTo(m));

        // Une seule échéance à terme : le membre peut rendre 57 500 000 dans 5 mois -> 50 000 000
        Parametres terme = new Parametres(BigDecimal.ONE, bd("36"), 5, 0, Periodicite.ME,
                LocalDate.of(2026, 11, 24), null, Base.FORFAIT_360, Mode.IN_FINE, false);
        assertEquals(0, bd("50000000").compareTo(SimulateurCreditCalculateur.montantMaximal(terme, bd("57500000"), mille)));

        // Intérêts périodiques : c'est la dernière échéance, capital compris, qui plafonne
        Parametres periodiques = new Parametres(BigDecimal.ONE, bd("36"), 11, 0, Periodicite.ME,
                LocalDate.of(2026, 11, 21), null, Base.FORFAIT_360, Mode.INTERETS_PERIODIQUES, false);
        assertEquals(0, bd("10000000").compareTo(SimulateurCreditCalculateur.montantMaximal(periodiques, bd("10300000"), mille)));
    }

    @Test
    void typesEcheanceSaf_versModes() {
        assertEquals(Mode.DEGRESSIF, Mode.deTipCuota("1"));
        assertEquals(Mode.ANNUITE, Mode.deTipCuota(" 2 "));
        assertEquals(Mode.IN_FINE, Mode.deTipCuota("4"));
        assertEquals(Mode.INTERETS_PERIODIQUES, Mode.deTipCuota("5"));
        assertEquals(Mode.LINEAIRE, Mode.deTipCuota("7"));
        assertEquals(Mode.DEGRESSIF, Mode.deTipCuota("3"));    // atypique, non traité
        assertEquals(Mode.DEGRESSIF, Mode.deTipCuota(null));
    }

    private static BigDecimal bd(String v) {
        return new BigDecimal(v);
    }
}
