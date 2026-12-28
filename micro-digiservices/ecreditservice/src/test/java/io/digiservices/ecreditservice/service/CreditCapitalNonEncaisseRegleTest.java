package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.CreditCapitalNonEncaisseRegle;
import io.digiservices.clients.portefeuille.CreditClotureResteDuDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La regle du troisieme volet (V245). Les credits cites portent les valeurs que la requete de
 * digi a rendues sur la production le 28/12/2026 (Verification_requete_lot2.sql, resultats R3
 * et R6) ; quand un montant n'est pas celui d'un dossier reel, le test le dit.
 */
class CreditCapitalNonEncaisseRegleTest {

    private static final LocalDate DEBUT = LocalDate.of(2026, 1, 1);
    private static final LocalDate OUVERTURE = LocalDate.of(2021, 1, 1);
    private static final BigDecimal SEUIL = new BigDecimal("1000");

    private static BigDecimal m(String v) {
        return new BigDecimal(v);
    }

    private static boolean anomalie(String etat, LocalDate ouvert, LocalDate clos, Integer ouvertes,
                                    String decaisse, String recus, String mouvements) {
        return CreditCapitalNonEncaisseRegle.enAnomalie(etat, ouvert, clos, ouvertes, m(decaisse),
                recus == null ? null : m(recus), mouvements == null ? null : m(mouvements),
                DEBUT, OUVERTURE, SEUIL);
    }

    @Test
    @DisplayName("le capital encaisse est le plus grand des deux temoins, le manque n'est jamais negatif")
    void plusGrandDesDeuxTemoins() {
        assertEquals(0, m("900").compareTo(CreditCapitalNonEncaisseRegle.capitalEncaisse(m("900"), m("400"))));
        assertEquals(0, m("900").compareTo(CreditCapitalNonEncaisseRegle.capitalEncaisse(m("400"), m("900"))));
        assertEquals(0, m("400").compareTo(CreditCapitalNonEncaisseRegle.capitalEncaisse(m("400"), null)));
        assertEquals(0, m("100").compareTo(CreditCapitalNonEncaisseRegle.manque(m("1000"), m("900"), m("400"))));
        assertEquals(0, BigDecimal.ZERO.compareTo(CreditCapitalNonEncaisseRegle.manque(m("1000"), m("900"), m("1200"))));
    }

    @Test
    @DisplayName("345/544167 : 16,5 M decaisses, 8,25 M encaisses d'apres les deux temoins : en anomalie")
    void capitalManquantConfirme() {
        // Ouvert le 19/09/2026, clos le 30/09/2026 au premier paiement, un seul recu.
        assertTrue(anomalie("C", LocalDate.of(2026, 9, 19), LocalDate.of(2026, 9, 30), 0,
                "16500000", "8250000", "8250000"));
    }

    @Test
    @DisplayName("612/486009 : il manque un recu mais les mouvements montrent tout le capital : pas une anomalie")
    void recuAbsentMouvementPresent() {
        // Les recus seuls auraient fait croire a un manque ; le total des mouvements couvre le credit
        // (150 054 830,88 ; le total des recus et les dates sont d'illustration). Absent de la
        // liste rendue par la production le 28/12/2026.
        assertFalse(anomalie("C", LocalDate.of(2025, 2, 1), LocalDate.of(2026, 6, 1), 0,
                "150054830.88", "137000000", "150054830.88"));
        // 703/329820 : credit de 2022, 117,1 M de recus pour 144,9 M de mouvements. Le manque se
        // mesure sur les mouvements, le plus grand des deux : 5,1 M, pas 32,9 M.
        assertEquals(0, m("5118431.15").compareTo(
                CreditCapitalNonEncaisseRegle.manque(m("150000000"), m("117055625"), m("144881568.85"))));
        // Et l'inverse : le recu existe, le mouvement manque.
        assertFalse(anomalie("C", LocalDate.of(2025, 2, 1), LocalDate.of(2026, 6, 1), 0,
                "10000000", "10000000", "4000000"));
    }

    @Test
    @DisplayName("hors regle : vivant, clos avant la date de depart, ouvert avant 2021, echeance ouverte, arrondi")
    void horsRegle() {
        LocalDate ouvert = LocalDate.of(2025, 5, 1);
        LocalDate clos = LocalDate.of(2026, 5, 1);
        assertFalse(anomalie("D", ouvert, clos, 0, "10000000", "5000000", "5000000"), "credit vivant");
        assertFalse(anomalie("C", ouvert, LocalDate.of(2025, 12, 31), 0, "10000000", "5000000", "5000000"),
                "clos avant la date de depart");
        assertFalse(anomalie("C", ouvert, null, 0, "10000000", "5000000", "5000000"), "sans date de cloture");
        assertFalse(anomalie("C", LocalDate.of(2020, 12, 31), clos, 0, "10000000", "5000000", "5000000"),
                "ouvert avant 2021 : historique incomplet");
        assertFalse(anomalie("C", ouvert, clos, 1, "10000000", "5000000", "5000000"),
                "une echeance ouverte : c'est le premier volet qui le porte");
        assertFalse(anomalie("C", ouvert, clos, 0, "10000000", "9999000", "9000000"), "ecart egal au seuil");
        assertTrue(anomalie("C", ouvert, clos, null, "10000000", "9998999", "9000000"), "juste au-dela du seuil");
    }

    @Test
    @DisplayName("les quatre natures, dans l'ordre de priorite")
    void familles() {
        LocalDate clos = LocalDate.of(2026, 11, 23);
        // 513/450475 : clos par operation 40 le 18/08/2026, mais le membre a le credit 540596
        // ouvert a quinze jours de la cloture. Le refinancement passe avant tout.
        assertEquals(CreditClotureResteDuDto.REFINANCEMENT_PROBABLE,
                CreditCapitalNonEncaisseRegle.famille(540596L, 40, LocalDate.of(2026, 8, 18), LocalDate.of(2026, 8, 18)));
        // 102/522014 : clos le 23/11/2026 par une operation 40, une echeance jamais encaissee.
        assertEquals(CreditClotureResteDuDto.ECHEANCE_NON_ENCAISSEE,
                CreditCapitalNonEncaisseRegle.famille(null, 40, clos, clos));
        // 357/486813 : dernier recu le 21/10/2025, clos le 21/12/2026, 426 jours plus tard.
        // 704/487341 : dernier recu le 20/05/2025, clos le 04/11/2026.
        assertEquals(CreditClotureResteDuDto.CLOS_SANS_PAIEMENT,
                CreditCapitalNonEncaisseRegle.famille(null, 4, LocalDate.of(2025, 5, 20), LocalDate.of(2026, 11, 4)));
        assertEquals(CreditClotureResteDuDto.CLOS_SANS_PAIEMENT,
                CreditCapitalNonEncaisseRegle.famille(null, 4, LocalDate.of(2025, 10, 21), LocalDate.of(2026, 12, 21)));
        assertEquals(CreditClotureResteDuDto.CLOS_SANS_PAIEMENT,
                CreditCapitalNonEncaisseRegle.famille(null, null, null, clos), "aucun recu");
        // 345/544167 : paiement ordinaire le jour de la cloture. Ou dans les trente jours.
        assertEquals(CreditClotureResteDuDto.PLAN_SOLDE_CAPITAL_DU,
                CreditCapitalNonEncaisseRegle.famille(null, 4, clos, clos));
        assertEquals(CreditClotureResteDuDto.PLAN_SOLDE_CAPITAL_DU,
                CreditCapitalNonEncaisseRegle.famille(null, 4, clos.minusDays(30), clos), "trente jours pile");
        assertEquals(CreditClotureResteDuDto.CLOS_SANS_PAIEMENT,
                CreditCapitalNonEncaisseRegle.famille(null, 4, clos.minusDays(31), clos));
    }

    @Test
    @DisplayName("completer : volet, nature, capital manquant, couverture par le compte")
    void completer() {
        // 102/522014 tel que la production le rend : 25 M sur douze echeances, onze encaissees
        // (22 916 666,67 d'apres les recus comme d'apres les mouvements), la douzieme restee au
        // plan, fermee, avec ses 2 083 333,37. Le solde du compte, lui, est d'illustration.
        CreditClotureResteDuDto c = CreditCapitalNonEncaisseRegle.completer(CreditClotureResteDuDto.builder()
                .codAgencia("102").numCredito(522014L).indEstado("C")
                .monDecaisse(m("25000000")).capitalPaye(m("22916666.67")).capitalMouvements(m("22916666.67"))
                .capitalPlanFerme(m("2083333.37"))
                .typeDernierRecu(40).dernierRecu(LocalDate.of(2026, 11, 23))
                .fecCancelacion(LocalDate.of(2026, 11, 23))
                .soldeCompteRemb(m("3000000")).build());
        assertEquals(CreditClotureResteDuDto.VOLET_CAPITAL_NON_ENCAISSE, c.getVolet());
        assertEquals(CreditClotureResteDuDto.ECHEANCE_NON_ENCAISSEE, c.getFamille());
        assertEquals(0, m("2083333.33").compareTo(c.getResteCapital()));
        assertEquals(0, m("2083333.33").compareTo(c.getResteTotal()));
        assertEquals(0, BigDecimal.ZERO.compareTo(c.getResteInterets()));
        assertTrue(c.isRecuperableSurCompte(), "le compte couvre le capital manquant");

        c.setSoldeCompteRemb(m("100"));
        assertFalse(CreditCapitalNonEncaisseRegle.completer(c).isRecuperableSurCompte());
    }
}
