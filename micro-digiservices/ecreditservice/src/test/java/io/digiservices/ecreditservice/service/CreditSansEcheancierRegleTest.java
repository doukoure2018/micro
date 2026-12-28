package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.CreditClotureResteDuDto;
import io.digiservices.clients.portefeuille.CreditSansEcheancierRegle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La regle des credits vivants sans echeancier, sur les dossiers lus dans SAF le 28/12/2026.
 *
 * <p>Le cas qui compte le plus est celui qui ne doit PAS sortir : un credit jeune dont le plan n'a
 * qu'une ligne non echue (3 793 credits de 2026 ce jour-la). Une regle « solde superieur au
 * capital des echeances ouvertes » les aurait tous signales.</p>
 */
class CreditSansEcheancierRegleTest {

    private static final LocalDate JOUR = LocalDate.of(2026, 12, 28);
    private static final BigDecimal SEUIL = new BigDecimal("1000");

    private static BigDecimal m(String v) {
        return v == null ? null : new BigDecimal(v);
    }

    private static boolean anomalie(String etat, String solde, Integer lignes, Integer ouvertes,
                                    String capitalOuvert, String resteOuvert, Integer prevues,
                                    LocalDate derniere) {
        return CreditSansEcheancierRegle.enAnomalie(etat, m(solde), lignes, ouvertes, m(capitalOuvert),
                m(resteOuvert), prevues, derniere, JOUR, SEUIL);
    }

    // ==================== Ce qui ne doit pas sortir ====================

    @Test
    @DisplayName("credit jeune, une seule ligne non echue : SAF completera le plan, pas d'anomalie")
    void creditJeuneAUneLigne() {
        assertFalse(anomalie("D", "24000000", 1, 1, "1600000", "2320000", 13, LocalDate.of(2027, 1, 8)));
    }

    @Test
    @DisplayName("plan complet dont les echeances ouvertes portent le solde : pas d'anomalie")
    void planConcordant() {
        assertFalse(anomalie("D", "5000000", 12, 5, "5000000", "5400000", 12, LocalDate.of(2027, 5, 10)));
    }

    @Test
    @DisplayName("credit clos, radie, ou solde sous le seuil : hors de la regle")
    void horsPerimetre() {
        assertFalse(anomalie("C", "5000000", 12, 0, "0", "0", 12, LocalDate.of(2026, 5, 10)), "clos");
        assertFalse(anomalie("I", "5000000", 0, 0, "0", "0", 12, null), "radie");
        assertFalse(anomalie("D", "1000", 12, 0, "0", "0", 12, LocalDate.of(2026, 5, 10)), "solde EGAL au seuil");
        assertFalse(anomalie("D", null, 12, 0, "0", "0", 12, LocalDate.of(2026, 5, 10)), "solde inconnu");
    }

    @Test
    @DisplayName("plan incomplet deja echu, mais dont les echeances ouvertes portent tout le solde : pas d'anomalie")
    void planIncompletSansEcart() {
        assertFalse(anomalie("D", "2000000", 3, 1, "1999500", "2100000", 12, LocalDate.of(2026, 3, 15)));
    }

    @Test
    @DisplayName("plan incomplet dont la derniere ligne tombe AUJOURD'HUI : pas encore echu")
    void derniereLigneDuJour() {
        assertFalse(anomalie("D", "6000000", 3, 1, "500000", "560000", 12, JOUR));
    }

    // ==================== Les dossiers lus dans SAF ====================

    @Test
    @DisplayName("558/551319 : la seule ligne est payee d'avance, les echeances 2 a 13 n'existent pas")
    void echeancesManquantes() {
        assertTrue(anomalie("D", "22414841.50", 1, 0, "0", "0", 13, LocalDate.of(2027, 1, 8)));
        assertEquals(CreditClotureResteDuDto.PLAN_AMPUTE, CreditSansEcheancierRegle.famille(
                m("24000000"), m("1585158.50"), SEUIL, 1, 0, m("0"), 13));
    }

    @Test
    @DisplayName("344/486888 : les deux echeances sont fermees, 25 M de capital restent dus sans echeance")
    void echeancesFermeesCapitalDu() {
        assertTrue(anomalie("D", "25000000", 2, 0, "0", "0", 2, LocalDate.of(2026, 12, 28)));
        assertEquals(CreditClotureResteDuDto.ECHEANCES_FERMEES, CreditSansEcheancierRegle.famille(
                m("50000000"), m("25000000"), SEUIL, 2, 0, m("0"), 2));
    }

    @Test
    @DisplayName("420/503721 : une seule echeance prevue, fermee en 2025, 20,4 M toujours dus")
    void echeanceUniqueFermee() {
        assertTrue(anomalie("D", "20416666.67", 1, 0, "0", "0", 1, LocalDate.of(2025, 7, 23)));
        assertEquals(CreditClotureResteDuDto.ECHEANCES_FERMEES, CreditSansEcheancierRegle.famille(
                m("25000000"), m("4583333.33"), SEUIL, 1, 0, m("0"), 1));
    }

    @Test
    @DisplayName("336/541751 : le recu paie tout le capital, mais SAF garde le solde et l'etat D")
    void payeNonSolde() {
        assertTrue(anomalie("D", "16500000", 1, 0, "0", "0", 1, LocalDate.of(2026, 12, 1)));
        assertEquals(CreditClotureResteDuDto.PAYE_NON_SOLDE, CreditSansEcheancierRegle.famille(
                m("16500000"), m("16500000"), SEUIL, 1, 0, m("0"), 1));
        // Au seuil pres : un arrondi sur le capital paye ne change pas la famille.
        assertEquals(CreditClotureResteDuDto.PAYE_NON_SOLDE, CreditSansEcheancierRegle.famille(
                m("16500000"), m("16499200"), SEUIL, 1, 0, m("0"), 1));
    }

    @Test
    @DisplayName("une ligne reste ouverte mais ne porte plus rien : le solde n'a aucune echeance pour l'appeler")
    void echeanceOuverteAZero() {
        assertTrue(anomalie("D", "7766666.67", 1, 1, "0", "0", 6, LocalDate.of(2027, 2, 10)));
        assertEquals(CreditClotureResteDuDto.ECHEANCES_A_ZERO, CreditSansEcheancierRegle.famille(
                m("9000000"), m("1233333.33"), SEUIL, 1, 1, m("0"), 6));
    }

    @Test
    @DisplayName("420/545386 : capital de la ligne paye d'avance, interets encore dus, echeance a venir : pas retenu")
    void capitalPayeDAvanceInteretsAVenir() {
        // La ligne ouverte ne porte plus de capital mais encore des interets, et n'est pas echue :
        // c'est l'etat d'un credit jeune. Il entrera dans la regle si la ligne se ferme sans suite.
        assertFalse(anomalie("D", "112500000", 1, 1, "0", "4500000", 4, LocalDate.of(2027, 9, 30)));
    }

    @Test
    @DisplayName("513/486980 : 6 lignes sur 8, toutes ouvertes et echues, 6 M du solde sans echeance")
    void planArreteDossierReel() {
        assertTrue(anomalie("D", "15000000", 6, 6, "9000000", "10945533.10", 8, LocalDate.of(2026, 7, 8)));
        assertEquals(CreditClotureResteDuDto.PLAN_EPUISE, CreditSansEcheancierRegle.famille(
                m("15000000"), m("0"), SEUIL, 6, 6, m("10945533.10"), 8));
        assertEquals(0, m("6000000").compareTo(
                CreditSansEcheancierRegle.capitalSansEcheance(m("15000000"), m("9000000"))));
    }

    @Test
    @DisplayName("plan arrete avant le terme : 3 lignes sur 12, la derniere echue, 5,5 M sans echeance")
    void planArreteAvantLeTerme() {
        assertTrue(anomalie("D", "6000000", 3, 1, "500000", "560000", 12, LocalDate.of(2026, 3, 15)));
        assertEquals(CreditClotureResteDuDto.PLAN_EPUISE, CreditSansEcheancierRegle.famille(
                m("8000000"), m("2000000"), SEUIL, 3, 1, m("560000"), 12));
        assertEquals(0, m("5500000").compareTo(
                CreditSansEcheancierRegle.capitalSansEcheance(m("6000000"), m("500000"))));
    }

    @Test
    @DisplayName("nombre d'echeances prevu inconnu : sans echeance ouverte c'est une anomalie, classee « fermees »")
    void nombrePrevuInconnu() {
        assertTrue(anomalie("D", "3000000", 4, 0, "0", "0", null, LocalDate.of(2026, 6, 1)));
        assertEquals(CreditClotureResteDuDto.ECHEANCES_FERMEES, CreditSansEcheancierRegle.famille(
                m("5000000"), m("2000000"), SEUIL, 4, 0, m("0"), null));
        // Avec des echeances ouvertes, un nombre prevu inconnu ne permet pas de dire le plan epuise.
        assertFalse(anomalie("D", "3000000", 4, 1, "100000", "120000", null, LocalDate.of(2026, 6, 1)));
    }

    @Test
    @DisplayName("aucune ligne au plan : anomalie, et le plan est plus court que prevu")
    void aucuneLigne() {
        assertTrue(anomalie("D", "9000000", 0, 0, "0", "0", 10, null));
        assertEquals(CreditClotureResteDuDto.PLAN_AMPUTE, CreditSansEcheancierRegle.famille(
                m("9000000"), m("0"), SEUIL, 0, 0, m("0"), 10));
    }

    // ==================== Ce que le journal recoit ====================

    @Test
    @DisplayName("completer : volet pose, reste = capital sans echeance, rien de du pour un credit paye")
    void completer() {
        CreditClotureResteDuDto du = CreditSansEcheancierRegle.completer(CreditClotureResteDuDto.builder()
                .codAgencia("558").numCredito(551319L).indEstado("D")
                .monCredito(m("24000000")).monSaldo(m("22400000")).capitalPaye(m("1600000"))
                .nbLignesPlan(1).nbEcheances(0).nbEcheancesPrevues(13).capitalOuvert(m("0"))
                .soldeCompteRemb(m("30000000")).build(), m("0"), SEUIL);
        assertEquals(CreditClotureResteDuDto.VOLET_SANS_ECHEANCIER, du.getVolet());
        assertEquals(CreditClotureResteDuDto.PLAN_AMPUTE, du.getFamille());
        assertEquals(0, m("22400000").compareTo(du.getResteCapital()));
        assertEquals(0, m("22400000").compareTo(du.getResteTotal()));
        assertEquals(0, du.getResteInterets().signum());
        assertTrue(du.isRecuperableSurCompte(), "le compte couvre le capital sans echeance");

        CreditClotureResteDuDto paye = CreditSansEcheancierRegle.completer(CreditClotureResteDuDto.builder()
                .codAgencia("336").numCredito(541751L).indEstado("D")
                .monCredito(m("16500000")).monSaldo(m("16500000")).capitalPaye(m("16500000"))
                .nbLignesPlan(1).nbEcheances(0).nbEcheancesPrevues(1).capitalOuvert(m("0"))
                .soldeCompteRemb(m("30000000")).build(), m("0"), SEUIL);
        assertEquals(CreditClotureResteDuDto.PAYE_NON_SOLDE, paye.getFamille());
        assertEquals(0, paye.getResteTotal().signum(), "rien n'est du : le solde affiche n'est pas un reste");
        assertEquals(0, m("16500000").compareTo(paye.getMonSaldo()), "le solde SAF est conserve a part");
        assertFalse(paye.isRecuperableSurCompte(), "rien a prelever sur le compte d'un credit paye");
    }
}
