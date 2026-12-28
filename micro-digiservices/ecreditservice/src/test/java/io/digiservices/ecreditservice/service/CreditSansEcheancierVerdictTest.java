package io.digiservices.ecreditservice.service;

import io.digiservices.clients.portefeuille.CreditClotureResteDuDto;
import io.digiservices.clients.portefeuille.DossierCreditClotureSafDto;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * La verification a l'unite du second volet doit dire ce que dit son passage horaire, et lire les
 * echeances de l'AGENCE du credit comme lui.
 */
class CreditSansEcheancierVerdictTest {

    private static final LocalDate JOUR = LocalDate.of(2026, 12, 28);
    private static final BigDecimal SEUIL = new BigDecimal("1000");

    private static BigDecimal m(String v) {
        return new BigDecimal(v);
    }

    /** Le credit 558/551319 tel que SAF le montrait le 28/12/2026. */
    private static DossierCreditClotureSafDto.DossierCreditClotureSafDtoBuilder dossier() {
        return DossierCreditClotureSafDto.builder()
                .codAgencia("558").numCredito(551319L).indEstado("D")
                .monCredito(m("24000000")).monSaldo(m("22400000"))
                .nbLignesPlan(1).nbEcheancesPrevues(13)
                .nbEcheancesAgence(0).capitalOuvertAgence(m("0")).resteOuvertAgence(m("0"))
                .derniereEcheance(LocalDate.of(2027, 1, 8))
                .capitalPayeAgence(m("1600000")).capitalPaye(m("1600000"));
    }

    @Test
    @DisplayName("558/551319 : toujours en anomalie, echeances manquantes, 22,4 M sans echeance")
    void toujoursEnAnomalie() {
        var v = CreditSansEcheancierVerdict.verdict(dossier().build(), JOUR, SEUIL);
        assertFalse(v.ferme());
        assertEquals(CreditClotureResteDuDto.PLAN_AMPUTE, v.famille());
        assertEquals(0, m("22400000").compareTo(v.resteTotal()));
    }

    @Test
    @DisplayName("le plan a ete complete : la ligne se referme comme regularisee")
    void planComplete() {
        var v = CreditSansEcheancierVerdict.verdict(dossier().nbLignesPlan(13).nbEcheancesAgence(12)
                .capitalOuvertAgence(m("22400000")).resteOuvertAgence(m("26000000"))
                .derniereEcheance(LocalDate.of(2028, 1, 8)).build(), JOUR, SEUIL);
        assertTrue(v.ferme());
        assertEquals(CreditClotureResteDuVerdict.CORRIGE, v.conclusion());
    }

    @Test
    @DisplayName("credit cloture ou solde ramene a zero : regularise")
    void clotureOuSolde() {
        assertEquals(CreditClotureResteDuVerdict.CORRIGE,
                CreditSansEcheancierVerdict.verdict(dossier().indEstado("C").monSaldo(m("0")).build(), JOUR, SEUIL)
                        .conclusion());
        assertEquals(CreditClotureResteDuVerdict.CORRIGE,
                CreditSansEcheancierVerdict.verdict(dossier().monSaldo(m("800")).build(), JOUR, SEUIL).conclusion());
    }

    @Test
    @DisplayName("credit passe en contentieux ou radie : hors perimetre, pas « regularise »")
    void changementDEtat() {
        var v = CreditSansEcheancierVerdict.verdict(dossier().indEstado("J").build(), JOUR, SEUIL);
        assertTrue(v.ferme());
        assertEquals(CreditClotureResteDuVerdict.HORS_PERIMETRE, v.conclusion());
        assertEquals(CreditClotureResteDuVerdict.HORS_PERIMETRE,
                CreditSansEcheancierVerdict.verdict(null, JOUR, SEUIL).conclusion());
    }

    @Test
    @DisplayName("credit paye mais non solde : l'anomalie tient, rien n'est du")
    void payeNonSolde() {
        var v = CreditSansEcheancierVerdict.verdict(dossier().monCredito(m("16500000")).monSaldo(m("16500000"))
                .nbEcheancesPrevues(1).capitalPayeAgence(m("16500000")).build(), JOUR, SEUIL);
        assertFalse(v.ferme());
        assertEquals(CreditClotureResteDuDto.PAYE_NON_SOLDE, v.famille());
        assertEquals(0, v.resteTotal().signum());
    }

    @Test
    @DisplayName("486888 : les recus d'un autre credit sous le meme numero ne font pas un credit « paye »")
    void recusDUneAutreAgenceIgnores() {
        // capitalPaye (toutes agences) couvre le credit, capitalPayeAgence non : seul le second compte.
        var v = CreditSansEcheancierVerdict.verdict(dossier().codAgencia("344").numCredito(486888L)
                .monCredito(m("50000000")).monSaldo(m("50000000")).nbLignesPlan(2).nbEcheancesPrevues(2)
                .capitalPaye(m("50000000")).capitalPayeAgence(m("-4212851.86")).build(), JOUR, SEUIL);
        assertEquals(CreditClotureResteDuDto.ECHEANCES_FERMEES, v.famille());
        assertEquals(0, m("50000000").compareTo(v.resteTotal()));
    }

    @Test
    @DisplayName("les echeances ouvertes sont celles de l'agence du credit, pas celles d'un homonyme")
    void echeancesDeLAgence() {
        // nbEcheances / resteCapital (toutes agences) montrent des echeances ouvertes : ignores.
        var v = CreditSansEcheancierVerdict.verdict(dossier().nbEcheances(4).resteCapital(m("22400000")).build(),
                JOUR, SEUIL);
        assertFalse(v.ferme(), "le plan du credit, dans son agence, n'a aucune echeance ouverte");
    }
}
