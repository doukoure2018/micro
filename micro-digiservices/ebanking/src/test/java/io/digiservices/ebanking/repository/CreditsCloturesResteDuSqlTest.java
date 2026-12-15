package io.digiservices.ebanking.repository;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Les requetes SAF des credits clotures avec reste du. Elles ne peuvent pas etre executees ici
 * (SQL Server, base de production) : ce test garde ce qu'on peut garder sans base.
 *
 * <ul>
 *   <li>aucun mot-cle colle, dans les deux sens — {@link PortefeuilleSqlTest} ne regarde que le
 *       premier ;</li>
 *   <li>le reste ne somme que les echeances a l'etat A : sur une echeance a l'etat C, les
 *       colonnes {@code SAL_*} reprennent les montants d'origine ;</li>
 *   <li>le filtre sur la cloture precede le calcul des restes ({@code PR_PLAN_PAGOS} est
 *       volumineuse) ;</li>
 *   <li>chaque jointure sur le credit porte aussi {@code COD_EMPRESA}, sauf
 *       {@code PR_BIT_PAGO_MASIVO} ou la colonne n'est pas confirmee ;</li>
 *   <li>lecture seule : aucune instruction d'ecriture.</li>
 * </ul>
 */
class CreditsCloturesResteDuSqlTest {

    private static final Pattern AVANT = Pattern.compile(
            "[A-Za-z0-9_](WHERE|FROM|SELECT|GROUP BY|ORDER BY|HAVING|INNER JOIN|LEFT JOIN|CROSS APPLY|OUTER APPLY)\\b");
    private static final Pattern APRES = Pattern.compile(
            "\\b(WHERE|FROM|SELECT|GROUP BY|ORDER BY|HAVING|JOIN|APPLY)[A-Za-z0-9_]");

    private static final List<String> REQUETES = List.of(
            PortefeuilleRepository.SQL_CREDITS_CLOTURES_RESTE_DU,
            PortefeuilleRepository.SQL_CLOTURE_DOSSIER_CREDIT,
            PortefeuilleRepository.SQL_CLOTURE_ECHEANCES_OUVERTES,
            PortefeuilleRepository.SQL_CLOTURE_RECUS);

    @Test
    @DisplayName("aucun mot-cle colle, dans les deux sens")
    void aucunMotCleColle() {
        for (String sql : REQUETES) {
            for (Pattern p : List.of(AVANT, APRES)) {
                Matcher m = p.matcher(sql);
                assertFalse(m.find(), () -> "mot-cle colle : « "
                        + sql.substring(Math.max(0, m.start() - 20), Math.min(sql.length(), m.end() + 10)) + " »");
            }
        }
    }

    @Test
    @DisplayName("le reste ne somme que les echeances ouvertes (etat A, hors echeance 0)")
    void resteSurEcheancesOuvertes() {
        for (String sql : List.of(PortefeuilleRepository.SQL_CREDITS_CLOTURES_RESTE_DU,
                PortefeuilleRepository.SQL_CLOTURE_DOSSIER_CREDIT,
                PortefeuilleRepository.SQL_CLOTURE_ECHEANCES_OUVERTES)) {
            assertTrue(sql.contains("PP.IND_ESTADO = 'A' AND PP.NUM_CUOTA <> 0"),
                    "le plan doit etre filtre sur les echeances ouvertes");
        }
    }

    @Test
    @DisplayName("le filtre sur la cloture passe avant la lecture du plan de paiement")
    void filtreAvantLePlan() {
        String sql = PortefeuilleRepository.SQL_CREDITS_CLOTURES_RESTE_DU;
        int filtre = sql.indexOf("C.FEC_CANCELACION >= :dateDebut");
        int plan = sql.indexOf("FROM PR.PR_PLAN_PAGOS");
        assertTrue(filtre > 0 && plan > filtre, "la date de depart doit filtrer les credits avant le plan");
        assertTrue(sql.contains("C.IND_ESTADO = 'C' AND C.MON_SALDO = 0"), "clos, solde nul");
        assertTrue(sql.contains("> :seuil"), "le seuil est strict");
        assertTrue(sql.contains("P.RESTE_CAPITAL >= 0 AND P.RESTE_INTERETS >= 0"), "reste negatif exclu");
    }

    @Test
    @DisplayName("les jointures portent COD_EMPRESA, et les lectures annexes restent a une ligne par credit")
    void jointuresEtUnicite() {
        String sql = PortefeuilleRepository.SQL_CREDITS_CLOTURES_RESTE_DU;
        for (String jointure : List.of("PP.COD_EMPRESA = clos.COD_EMPRESA", "r.COD_EMPRESA = c.COD_EMPRESA",
                "mv.COD_EMPRESA = c.COD_EMPRESA", "n.COD_EMPRESA = c.COD_EMPRESA",
                "cc.COD_EMPRESA = c.COD_EMPRESA", "CL.COD_EMPRESA = c.COD_EMPRESA")) {
            assertTrue(sql.contains(jointure), "jointure attendue : " + jointure);
        }
        assertTrue(sql.contains("SELECT TOP 1 mv.") && sql.contains("SELECT TOP 1 bp.")
                        && sql.contains("SELECT TOP 1 n.NUM_CREDITO"),
                "derniere operation, prelevement et credit suivant : une seule ligne chacun");
    }

    @Test
    @DisplayName("lecture seule : aucune instruction d'ecriture vers SAF")
    void lectureSeule() {
        Pattern ecriture = Pattern.compile("\\b(INSERT|UPDATE|DELETE|MERGE|EXEC|DROP|ALTER|TRUNCATE)\\b",
                Pattern.CASE_INSENSITIVE);
        for (String sql : REQUETES) {
            assertFalse(ecriture.matcher(sql).find(), "une requete SAF ne doit jamais ecrire");
        }
    }
}
