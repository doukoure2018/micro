package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.CreditClotureResteDuDto;
import io.digiservices.clients.portefeuille.CreditClotureResteDuRegle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.CAPITAL_NON_REMBOURSE;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.CLOTURE_SANS_PAIEMENT;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.INTERETS_NON_ENCAISSES;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.PLAN_NON_MIS_A_JOUR;
import static io.digiservices.clients.portefeuille.CreditClotureResteDuDto.REFINANCEMENT_PROBABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La regle des credits clotures avec reste du ({@link CreditClotureResteDuRegle}) : le filtre,
 * le classement par famille dans l'ordre de priorite, et les deux indicateurs.
 *
 * <p>La regle vit dans le module {@code clients} et sert a la fois a ebanking (classement de la
 * liste) et a la verification a l'unite : elle est testee ici, ou JUnit est disponible.</p>
 */
class CreditClotureResteDuRegleTest {

    private static final LocalDate DEBUT = LocalDate.of(2026, 1, 1);
    private static final BigDecimal SEUIL = new BigDecimal("1000");

    private static BigDecimal gnf(String v) {
        return new BigDecimal(v);
    }

    // ==================== Filtre ====================

    private static boolean enAnomalie(String etat, String solde, LocalDate cloture, int echeances,
                                      String capital, String interets, String autres) {
        return CreditClotureResteDuRegle.enAnomalie(etat, solde == null ? null : gnf(solde), cloture, DEBUT,
                echeances, gnf(capital), gnf(interets), gnf(autres), SEUIL);
    }

    @Test
    @DisplayName("un credit clos, solde nul, avec un reste au-dessus du seuil est en anomalie")
    void creditClosAvecReste() {
        assertTrue(enAnomalie("C", "0", LocalDate.of(2026, 3, 4), 2, "500000", "20000", "0"));
    }

    @Test
    @DisplayName("un reste EGAL au seuil n'est pas releve : la regle est « strictement superieur »")
    void resteEgalAuSeuil() {
        assertFalse(enAnomalie("C", "0", LocalDate.of(2026, 3, 4), 1, "600", "400", "0"),
                "1 000 GNF pile est un arrondi");
        assertTrue(enAnomalie("C", "0", LocalDate.of(2026, 3, 4), 1, "600", "400", "0.01"),
                "un centime au-dessus est releve");
    }

    @Test
    @DisplayName("un reste negatif (trop-percu) est exclu, sur le capital comme sur les interets")
    void resteNegatifExclu() {
        assertFalse(enAnomalie("C", "0", LocalDate.of(2026, 3, 4), 2, "-5000", "900000", "0"));
        assertFalse(enAnomalie("C", "0", LocalDate.of(2026, 3, 4), 2, "900000", "-1", "0"));
    }

    @Test
    @DisplayName("hors regle : credit non clos, solde non nul, clos avant la date de depart, plan sans echeance ouverte")
    void horsRegle() {
        assertFalse(enAnomalie("D", "0", LocalDate.of(2026, 3, 4), 2, "500000", "0", "0"), "credit en cours");
        assertFalse(enAnomalie("C", "15000", LocalDate.of(2026, 3, 4), 2, "500000", "0", "0"), "solde non nul");
        assertFalse(enAnomalie("C", null, LocalDate.of(2026, 3, 4), 2, "500000", "0", "0"), "solde inconnu");
        assertFalse(enAnomalie("C", "0", LocalDate.of(2025, 12, 31), 2, "500000", "0", "0"),
                "clos la veille de la date de depart");
        assertTrue(enAnomalie("C", "0", DEBUT, 2, "500000", "0", "0"), "clos le jour meme de la date de depart");
        assertFalse(enAnomalie("C", "0", LocalDate.of(2026, 3, 4), 0, "500000", "0", "0"),
                "aucune echeance ouverte : le plan est solde");
    }

    // ==================== Familles ====================

    private static String famille(Long suivant, int paiements, String capital, String capitalPaye,
                                  String monCredito, String interets, String autres) {
        return CreditClotureResteDuRegle.famille(suivant, paiements, gnf(capital), gnf(capitalPaye),
                gnf(monCredito), gnf(interets), gnf(autres));
    }

    @Test
    @DisplayName("un cas par famille")
    void unCasParFamille() {
        assertEquals(REFINANCEMENT_PROBABLE, famille(601234L, 5, "300000", "700000", "1000000", "10000", "0"));
        assertEquals(CLOTURE_SANS_PAIEMENT, famille(null, 0, "1000000", "0", "1000000", "90000", "0"));
        assertEquals(CAPITAL_NON_REMBOURSE, famille(null, 4, "300000", "700000", "1000000", "10000", "0"));
        assertEquals(INTERETS_NON_ENCAISSES, famille(null, 6, "0", "1000000", "1000000", "45000", "0"));
        assertEquals(PLAN_NON_MIS_A_JOUR, famille(null, 6, "250000", "1000000", "1000000", "0", "0"),
                "le capital a ete paye en totalite mais le plan garde du capital ouvert");
    }

    @Test
    @DisplayName("le refinancement est prioritaire, meme sur une cloture sans paiement")
    void refinancementPrioritaire() {
        assertEquals(REFINANCEMENT_PROBABLE, famille(601234L, 0, "1000000", "0", "1000000", "0", "0"));
    }

    @Test
    @DisplayName("des frais seuls, capital solde, comptent comme interets non encaisses")
    void fraisSeuls() {
        assertEquals(INTERETS_NON_ENCAISSES, famille(null, 3, "0", "1000000", "1000000", "0", "12000"));
    }

    @Test
    @DisplayName("montant du credit inconnu : jamais « capital non rembourse » par defaut")
    void montantInconnu() {
        assertEquals(PLAN_NON_MIS_A_JOUR, CreditClotureResteDuRegle.famille(null, 2, gnf("300000"),
                gnf("100000"), null, BigDecimal.ZERO, BigDecimal.ZERO));
    }

    // ==================== Indicateurs ====================

    @Test
    @DisplayName("prelevement partiel : paye strictement inferieur au du, faux sans ligne de prelevement")
    void prelevementPartiel() {
        assertTrue(CreditClotureResteDuRegle.prelevementPartiel(gnf("150000"), gnf("40000")));
        assertFalse(CreditClotureResteDuRegle.prelevementPartiel(gnf("150000"), gnf("150000")));
        assertFalse(CreditClotureResteDuRegle.prelevementPartiel(null, null), "aucun prelevement");
    }

    @Test
    @DisplayName("recuperable sur le compte : le solde couvre le reste du, egalite comprise")
    void recuperable() {
        assertTrue(CreditClotureResteDuRegle.recuperableSurCompte(INTERETS_NON_ENCAISSES, gnf("500000"), gnf("500000")));
        assertFalse(CreditClotureResteDuRegle.recuperableSurCompte(INTERETS_NON_ENCAISSES, gnf("499999"), gnf("500000")));
        assertFalse(CreditClotureResteDuRegle.recuperableSurCompte(INTERETS_NON_ENCAISSES, null, gnf("500000")),
                "compte inexistant : rien a recuperer");
    }

    @Test
    @DisplayName("refinancement probable : jamais recuperable, meme si le compte couvre le reste du")
    void refinancementJamaisRecuperable() {
        // Cas 523062 (POPODARA) du 15/12/2026 : le nouveau credit 549715 a ete decaisse sur le
        // compte, dont le solde couvrait alors l'ancien reste du.
        CreditClotureResteDuDto c = CreditClotureResteDuDto.builder()
                .codAgencia("102").numCredito(523062L).monCredito(gnf("25000000"))
                .resteCapital(gnf("4165809")).resteInterets(gnf("187500")).resteAutres(BigDecimal.ZERO)
                .capitalPaye(gnf("20834191")).nbPaiements(8).creditSuivant(549715L)
                .soldeCompteRemb(gnf("30000000"))
                .build();
        CreditClotureResteDuRegle.completer(c);
        assertEquals(REFINANCEMENT_PROBABLE, c.getFamille());
        assertFalse(c.isRecuperableSurCompte());
        assertFalse(CreditClotureResteDuRegle.recuperableSurCompte(REFINANCEMENT_PROBABLE, gnf("30000000"), gnf("4353309")));
    }

    @Test
    @DisplayName("credit 499975 (agence 322) : interets non encaisses, 7 015 166,67, partiel et recuperable")
    void cas499975() {
        // Montants reels lus dans SAF le 15/12/2026 (dossier du credit, KANKAN) : 113,9 M en une
        // echeance, prelevement de masse du 19/05/2026 du 141 036 000, preleve 134 020 833,33.
        CreditClotureResteDuDto c = CreditClotureResteDuDto.builder()
                .codAgencia("322").numCredito(499975L).monCredito(gnf("113900000"))
                .resteCapital(BigDecimal.ZERO).resteInterets(gnf("7015166.67")).resteAutres(BigDecimal.ZERO)
                .capitalPaye(gnf("113900000")).nbPaiements(2)
                .prelevementDu(gnf("141036000")).prelevementPaye(gnf("134020833.33"))
                .soldeCompteRemb(gnf("141036000"))
                .build();
        CreditClotureResteDuRegle.completer(c);
        assertEquals(INTERETS_NON_ENCAISSES, c.getFamille());
        assertEquals(0, gnf("7015166.67").compareTo(c.getResteTotal()));
        assertTrue(c.isPrelevementPartiel());
        assertTrue(c.isRecuperableSurCompte());
    }

    @Test
    @DisplayName("les codes d'operation non etablis sont rendus tels quels, sans interpretation")
    void libellesOperation() {
        assertEquals("Paiement (4)", CreditClotureResteDuRegle.libelleOperation(4));
        assertEquals("Remboursement total (40)", CreditClotureResteDuRegle.libelleOperation(40));
        assertEquals("Code 9", CreditClotureResteDuRegle.libelleOperation(9));
        assertEquals("Code 11", CreditClotureResteDuRegle.libelleOperation(11));
        assertEquals("", CreditClotureResteDuRegle.libelleOperation(null));
    }
}
