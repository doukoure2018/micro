package io.digiservices.ebanking.repository;

import io.digiservices.clients.portefeuille.PlanCreditEcritureDto;
import io.digiservices.clients.portefeuille.PlanCreditLignes;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Ce que l'ecriture du plan juge sans toucher a la base : la comparaison de deux plans, la forme
 * de la demande, et le plan a ecrire (les egalites du script V3.6). L'ecriture elle-meme se
 * verifie sur une base SQL Server (voir la fiche du chantier).
 */
class PlanCreditEcritureRepositoryTest {

    private static final List<String> COLONNES = List.of("COD_EMPRESA", "COD_AGENCIA", "NUM_CREDITO", "NUM_CUOTA",
            "FEC_CUOTA", "MON_PRINCIPAL", "MON_INT", "SAL_PRINCIPAL", "SAL_INT", "NUM_RECIBO");
    private static final Map<String, String> TYPES = Map.of("COD_EMPRESA", "T", "COD_AGENCIA", "N", "NUM_CREDITO", "N",
            "NUM_CUOTA", "N", "FEC_CUOTA", "D", "MON_PRINCIPAL", "N", "MON_INT", "N", "SAL_PRINCIPAL", "N",
            "SAL_INT", "N", "NUM_RECIBO", "T");

    private static Map<String, String> ligne(int num, String capital, String interets, String salCapital, String salInterets) {
        Map<String, String> l = new LinkedHashMap<>();
        l.put("COD_EMPRESA", "00000");
        l.put("COD_AGENCIA", "419");
        l.put("NUM_CREDITO", "900012");
        l.put("NUM_CUOTA", String.valueOf(num));
        l.put("FEC_CUOTA", "2026-0" + Math.max(1, num) + "-15T00:00");
        l.put("MON_PRINCIPAL", capital);
        l.put("MON_INT", interets);
        l.put("SAL_PRINCIPAL", salCapital);
        l.put("SAL_INT", salInterets);
        l.put("NUM_RECIBO", " ");
        return l;
    }

    /** Un credit de 300 en trois echeances, la premiere payee (100 de capital, 9 d'interets). */
    private static List<Map<String, String>> cible() {
        List<Map<String, String>> plan = new ArrayList<>();
        plan.add(ligne(0, "0", "0", "0", "0"));
        plan.add(ligne(1, "100", "9", "0", "0"));
        plan.add(ligne(2, "100", "6", "100", "6"));
        plan.add(ligne(3, "100", "3", "100", "3"));
        return plan;
    }

    private static PlanCreditEcritureDto demande(List<Map<String, String>> cible) {
        return PlanCreditEcritureDto.builder().codEmpresa("00000").codAgencia("419").numCredito(900012L)
                .indEstado("D").monSaldo(new BigDecimal("200")).cantCuotas(3).nbMouvements(1)
                .capitalMouvements(new BigDecimal("100")).interetsMouvements(new BigDecimal("9"))
                .colonnes(COLONNES).lignesAttendues(List.of(cible.get(1))).lignesCibles(cible).build();
    }

    private static String juge(PlanCreditEcritureDto d) {
        return PlanCreditEcritureRepository.refusDeLaCible(d, d.getLignesAttendues(), d.getCapitalMouvements(), d.getInteretsMouvements());
    }

    @Test
    @DisplayName("deux plans se comparent en valeur : 1000 = 1000.00, une date a l'instant, un texte sans ses espaces de fin")
    void comparaisonEnValeur() {
        assertThat(PlanCreditLignes.memeValeur("1000", "1000.00", "N")).isTrue();
        assertThat(PlanCreditLignes.memeValeur("1000", "1000.01", "N")).isFalse();
        assertThat(PlanCreditLignes.memeValeur("2026-01-15T00:00", "2026-01-15T00:00:00", "D")).isTrue();
        assertThat(PlanCreditLignes.memeValeur(" ", "", "T")).isTrue();
        assertThat(PlanCreditLignes.memeValeur("R1", "R2", "T")).isFalse();
        assertThat(PlanCreditLignes.memeValeur(null, null, "N")).isTrue();
        assertThat(PlanCreditLignes.memeValeur(null, "0", "N")).isFalse();

        List<Map<String, String>> a = cible();
        List<Map<String, String>> b = cible();
        java.util.Collections.reverse(b);
        assertThat(PlanCreditLignes.ecart(a, b, COLONNES, TYPES)).as("l'ordre des lignes ne compte pas").isNull();
        b.get(0).put("SAL_INT", "4");
        assertThat(PlanCreditLignes.ecart(a, b, COLONNES, TYPES)).contains("échéance 3").contains("SAL_INT");
        assertThat(PlanCreditLignes.ecart(a, a.subList(0, 3), COLONNES, TYPES)).contains("3 ligne(s) au plan au lieu de 4");
    }

    @Test
    @DisplayName("un plan qui respecte les trois egalites du script est accepte")
    void cibleConforme() {
        assertThat(juge(demande(cible()))).isNull();
    }

    @Test
    @DisplayName("capitaux restants, capital impute, interets imputes : un seul ecart et rien ne s'ecrit")
    void egalitesDuScript() {
        List<Map<String, String>> plan = cible();
        plan.get(2).put("SAL_PRINCIPAL", "99");
        assertThat(juge(demande(plan))).contains("Montants finaux non concordants");

        plan = cible();
        plan.get(3).put("SAL_INT", "0");
        assertThat(juge(demande(plan))).contains("Montants finaux non concordants");
    }

    @Test
    @DisplayName("le plan a ecrire n'appartient qu'a ce credit, compte CANT_CUOTAS echeances et ne perd aucune ligne")
    void cibleDuCredit() {
        List<Map<String, String>> plan = cible();
        plan.get(2).put("NUM_CREDITO", "900013");
        assertThat(juge(demande(plan))).contains("n'appartient pas à ce crédit");

        plan = cible();
        plan.get(2).put("COD_AGENCIA", "420");
        assertThat(juge(demande(plan))).contains("n'appartient pas à ce crédit");

        plan = cible();
        plan.get(3).put("NUM_CUOTA", "2");
        assertThat(juge(demande(plan))).contains("invalide ou en double");

        plan = cible();
        plan.remove(3);
        assertThat(juge(demande(plan))).contains("2 échéance(s) pour CANT_CUOTAS = 3");

        // l'echeance 1, presente dans SAF, a disparu du plan a ecrire
        plan = cible();
        Map<String, String> presente = plan.remove(1);
        plan.add(ligne(4, "100", "9", "0", "0"));
        PlanCreditEcritureDto d = demande(plan);
        d.setLignesAttendues(List.of(presente));
        assertThat(juge(d)).contains("perdrait une ligne");
    }

    @Test
    @DisplayName("un retour a l'etat initial peut retirer des lignes et viser un plan vide")
    void retour() {
        List<Map<String, String>> ecrit = cible();
        PlanCreditEcritureDto d = demande(ecrit);
        d.setLignesAttendues(ecrit);
        d.setLignesCibles(List.of(ecrit.get(1)));
        d.setRetour(true);
        assertThat(PlanCreditEcritureRepository.refusDeLaCible(d, ecrit, d.getCapitalMouvements(), d.getInteretsMouvements())).isNull();

        d.setLignesCibles(List.of());
        assertThat(PlanCreditEcritureRepository.demandeMalFormee(d)).isNull();
        d.setRetour(false);
        assertThat(PlanCreditEcritureRepository.demandeMalFormee(d)).contains("Aucune ligne");
    }

    @Test
    @DisplayName("une demande incomplete ou un nom de colonne forge est ecarte avant toute lecture")
    void demandeMalFormee() {
        assertThat(PlanCreditEcritureRepository.demandeMalFormee(null)).isNotNull();
        PlanCreditEcritureDto d = demande(cible());
        d.setMonSaldo(null);
        assertThat(PlanCreditEcritureRepository.demandeMalFormee(d)).contains("incomplète");

        d = demande(cible());
        d.setColonnes(List.of("NUM_CUOTA", "SAL_INT = 0; DROP TABLE PR.PR_CREDITOS"));
        assertThat(PlanCreditEcritureRepository.demandeMalFormee(d)).contains("Nom de colonne inattendu");
        assertThat(PlanCreditEcritureRepository.demandeMalFormee(demande(cible()))).isNull();
    }

    @Test
    @DisplayName("les requetes ne verrouillent que le credit : cles typees comme dans le script, jamais de table entiere")
    void requetes() {
        assertThat(PlanCreditEcritureRepository.SQL_PLAN_SOUS_VERROU).contains("UPDLOCK, HOLDLOCK")
                .contains("CAST(? AS VARCHAR(10))").contains("NUM_CREDITO = ?");
        assertThat(PlanCreditEcritureRepository.SQL_CREDIT_SOUS_VERROU).contains("UPDLOCK, HOLDLOCK");
        assertThat(PlanCreditEcritureRepository.OU_LIGNE).contains("COD_EMPRESA").contains("COD_AGENCIA")
                .contains("NUM_CREDITO").contains("NUM_CUOTA");
        assertThat(PlanCreditEcritureRepository.SQL_CATALOGUE).contains("sys.triggers").contains("VIEW DEFINITION");
        assertThat(PlanCreditEcritureRepository.SQL_MOUVEMENTS).contains("IN (4, 40, 5, 7, 81)");
    }
}
