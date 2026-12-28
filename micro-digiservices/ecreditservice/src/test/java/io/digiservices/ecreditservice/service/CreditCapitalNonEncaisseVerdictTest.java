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
 * La verification a l'unite du troisieme volet doit dire ce que dit son passage horaire, et lire
 * les recus, les mouvements et les echeances de l'AGENCE du credit comme lui.
 */
class CreditCapitalNonEncaisseVerdictTest {

    private static final LocalDate DEBUT = LocalDate.of(2026, 1, 1);
    private static final LocalDate OUVERTURE = LocalDate.of(2021, 1, 1);
    private static final BigDecimal SEUIL = new BigDecimal("1000");

    private static BigDecimal m(String v) {
        return new BigDecimal(v);
    }

    /** Le credit 102/522014 tel que la production le rendait le 28/12/2026 : clos par operation 40, une echeance jamais encaissee. */
    private static DossierCreditClotureSafDto.DossierCreditClotureSafDtoBuilder dossier() {
        return DossierCreditClotureSafDto.builder()
                .codAgencia("102").numCredito(522014L).indEstado("C").monSaldo(BigDecimal.ZERO)
                .fecApertura(LocalDate.of(2025, 12, 4)).fecCancelacion(LocalDate.of(2026, 11, 23))
                .monDecaisse(m("25000000"))
                .capitalPayeAgence(m("22916666.67")).capitalMouvementsAgence(m("22916666.67"))
                .capitalPlanFerme(m("2083333.37")).nbLignesPlan(12).nbEcheancesPrevues(12)
                // Les recus toutes agences confondues ne doivent PAS servir : ils peuvent etre ceux d'un homonyme.
                .capitalPaye(m("25000000"))
                .dernierRecuAgence(LocalDate.of(2026, 11, 23)).typeDernierRecuAgence(40)
                .nbEcheancesAgence(0);
    }

    private static CreditClotureResteDuVerdict.Verdict verdict(DossierCreditClotureSafDto d) {
        return CreditCapitalNonEncaisseVerdict.verdict(d, DEBUT, OUVERTURE, SEUIL);
    }

    @Test
    @DisplayName("toujours en anomalie : nature et capital manquant relus dans l'agence")
    void toujoursEnAnomalie() {
        var v = verdict(dossier().build());
        assertFalse(v.ferme());
        assertEquals(CreditClotureResteDuDto.ECHEANCE_NON_ENCAISSEE, v.famille());
        assertEquals(0, m("2083333.33").compareTo(v.resteTotal()));
    }

    @Test
    @DisplayName("un temoin montre maintenant le capital encaisse : regularise")
    void regularise() {
        var v = verdict(dossier().capitalMouvementsAgence(m("25000000")).build());
        assertTrue(v.ferme());
        assertEquals(CreditClotureResteDuVerdict.CORRIGE, v.conclusion());
    }

    @Test
    @DisplayName("credit rouvert : la ligne se referme, SAF le suit de nouveau")
    void rouvert() {
        var v = verdict(dossier().indEstado("D").monSaldo(m("2083333.37")).build());
        assertTrue(v.ferme());
        assertEquals(CreditClotureResteDuVerdict.CORRIGE, v.conclusion());
    }

    @Test
    @DisplayName("hors perimetre : disparu, clos avant la date de depart, ouvert avant 2021, echeance rouverte")
    void horsPerimetre() {
        assertEquals(CreditClotureResteDuVerdict.HORS_PERIMETRE, verdict(null).conclusion());
        assertEquals(CreditClotureResteDuVerdict.HORS_PERIMETRE,
                verdict(dossier().fecCancelacion(LocalDate.of(2025, 12, 30)).build()).conclusion());
        assertEquals(CreditClotureResteDuVerdict.HORS_PERIMETRE,
                verdict(dossier().fecApertura(LocalDate.of(2020, 6, 1)).build()).conclusion());
        var rouverte = verdict(dossier().nbEcheancesAgence(1).build());
        assertTrue(rouverte.ferme());
        assertEquals(CreditClotureResteDuVerdict.HORS_PERIMETRE, rouverte.conclusion());
    }

    @Test
    @DisplayName("la nature suit le dossier : refinancement, cloture sans paiement, plan solde")
    void natures() {
        assertEquals(CreditClotureResteDuDto.REFINANCEMENT_PROBABLE,
                verdict(dossier().creditSuivant(540596L).build()).famille());
        assertEquals(CreditClotureResteDuDto.CLOS_SANS_PAIEMENT,
                verdict(dossier().typeDernierRecuAgence(4).dernierRecuAgence(LocalDate.of(2025, 9, 11)).build()).famille());
        assertEquals(CreditClotureResteDuDto.PLAN_SOLDE_CAPITAL_DU,
                verdict(dossier().typeDernierRecuAgence(4).build()).famille());
    }
}
