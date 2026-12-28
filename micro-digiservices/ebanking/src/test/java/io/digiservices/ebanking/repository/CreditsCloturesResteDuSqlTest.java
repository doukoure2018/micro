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
 *   <li>le reste ne somme que les echeances a l'etat A. Une echeance fermee porte en general
 *       zero (mesure du 28/12/2026 : 43 094 echeances fermees sur 2 049 060 gardent du capital),
 *       sauf quand le credit a ete solde d'un coup : le plan n'est alors pas remis a zero ;</li>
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
            PortefeuilleRepository.SQL_CLOTURE_RECUS,
            PortefeuilleRepository.SQL_CREDITS_SANS_ECHEANCIER,
            PortefeuilleRepository.SQL_CREDITS_CAPITAL_NON_ENCAISSE);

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

    // ==================== Credits vivants sans echeancier (V244) ====================

    @Test
    @DisplayName("sans echeancier : credits vivants au solde superieur au seuil, filtres AVANT la lecture du plan")
    void sansEcheancierFiltreAvantLePlan() {
        String sql = PortefeuilleRepository.SQL_CREDITS_SANS_ECHEANCIER;
        int filtre = sql.indexOf("C.IND_ESTADO = 'D' AND C.MON_SALDO > :seuil");
        int plan = sql.indexOf("FROM PR.PR_PLAN_PAGOS");
        assertTrue(filtre > 0 && plan > filtre, "l'etat et le solde doivent filtrer les credits avant le plan");
        assertTrue(sql.contains("PP.NUM_CUOTA <> 0"), "l'echeance 0 n'est pas une echeance");
    }

    @Test
    @DisplayName("sans echeancier : les trois constats de la regle, et jamais un plan incomplet non echu")
    void sansEcheancierLesTroisConstats() {
        String sql = PortefeuilleRepository.SQL_CREDITS_SANS_ECHEANCIER;
        assertTrue(sql.contains("P.NB_OUVERTES = 0"), "aucune echeance ouverte");
        assertTrue(sql.contains("P.RESTE_OUVERT <= 0"), "echeances ouvertes qui ne portent plus rien");
        assertTrue(sql.contains("P.NB_LIGNES < vivants.CANT_CUOTAS AND P.DERNIERE_ECHEANCE < :aujourdhui"),
                "un plan incomplet ne sort que si sa derniere ligne est deja echue");
        assertTrue(sql.contains("vivants.MON_SALDO - P.CAPITAL_OUVERT > :seuil"),
                "et s'il laisse plus que le seuil sans echeance");
    }

    @Test
    @DisplayName("sans echeancier : le plan ET les recus sont lus dans l'agence du credit")
    void sansEcheancierJointuresParAgence() {
        String sql = PortefeuilleRepository.SQL_CREDITS_SANS_ECHEANCIER;
        assertTrue(sql.contains("PP.COD_EMPRESA = vivants.COD_EMPRESA AND PP.COD_AGENCIA = vivants.COD_AGENCIA"),
                "le plan est joint par agence");
        // PR_RECIBOS porte des recus d'un autre credit sous le meme numero (486888, agence 612).
        assertTrue(sql.contains("r.COD_EMPRESA = c.COD_EMPRESA AND r.COD_AGENCIA = c.COD_AGENCIA"),
                "les recus sont joints par agence");
        assertTrue(sql.contains("SELECT TOP 1 mv.") && sql.contains("SELECT TOP 1 bp."),
                "derniere operation et prelevement : une seule ligne chacun");
    }

    // ==================== Credits clos, capital non encaisse (V245) ====================

    @Test
    @DisplayName("capital non encaisse : credits clos filtres AVANT la lecture des recus et des mouvements")
    void capitalFiltreAvantLesTemoins() {
        String sql = PortefeuilleRepository.SQL_CREDITS_CAPITAL_NON_ENCAISSE;
        int filtre = sql.indexOf("C.IND_ESTADO = 'C' AND C.FEC_CANCELACION >= :dateDebut");
        int recus = sql.indexOf("FROM PR.PR_RECIBOS");
        int mouvements = sql.indexOf("FROM PR.PR_MOVIMIENTOS");
        assertTrue(filtre > 0 && recus > filtre && mouvements > filtre,
                "l'etat et la date de cloture doivent filtrer les credits avant les temoins");
        assertTrue(sql.contains("C.FEC_APERTURA >= :ouvertureDebut"), "les credits anciens sont ecartes");
    }

    @Test
    @DisplayName("capital non encaisse : le manque se mesure sur le PLUS GRAND des deux temoins")
    void capitalDeuxTemoins() {
        String sql = PortefeuilleRepository.SQL_CREDITS_CAPITAL_NON_ENCAISSE;
        assertTrue(sql.contains("CASE WHEN t.CAPITAL_RECUS >= t.CAPITAL_MOUVEMENTS"), "le plus grand des deux");
        assertTrue(sql.contains("THEN t.CAPITAL_RECUS ELSE t.CAPITAL_MOUVEMENTS END > :seuil"), "au-dela du seuil");
        assertTrue(sql.contains("r.TIP_TRANSACCION <> 3"), "le recu de decaissement n'est pas un paiement");
        assertTrue(sql.contains("v.TIP_TRANSACCION IN (4, 7, 11, 40)"),
                "paiement, remboursement anticipe, type 11 et cloture anticipee portent du capital");
        assertTrue(sql.contains("ISNULL(P.NB_OUVERTES, 0) = 0"),
                "un credit qui garde une echeance ouverte est laisse au premier volet");
    }

    @Test
    @DisplayName("capital non encaisse : recus, mouvements et plan sont lus dans l'agence du credit")
    void capitalJointuresParAgence() {
        String sql = PortefeuilleRepository.SQL_CREDITS_CAPITAL_NON_ENCAISSE;
        // Un homonyme porte le meme numero dans une autre agence (704/487341 et 714/487341).
        assertTrue(sql.contains("r.COD_EMPRESA = clos.COD_EMPRESA AND r.COD_AGENCIA = clos.COD_AGENCIA"), "recus");
        assertTrue(sql.contains("v.COD_EMPRESA = clos.COD_EMPRESA AND v.COD_AGENCIA = clos.COD_AGENCIA"), "mouvements");
        assertTrue(sql.contains("PP.COD_EMPRESA = t.COD_EMPRESA AND PP.COD_AGENCIA = t.COD_AGENCIA"), "plan");
        assertTrue(sql.contains("PP.NUM_CUOTA <> 0"), "l'echeance 0 n'est pas une echeance");
    }

    @Test
    @DisplayName("dossier : la verification du troisieme volet relit les deux temoins dans l'agence")
    void dossierDuTroisiemeVolet() {
        String sql = PortefeuilleRepository.SQL_CLOTURE_DOSSIER_CREDIT;
        assertTrue(sql.contains("va.COD_AGENCIA = cr.COD_AGENCIA") && sql.contains("va.TIP_TRANSACCION IN (4, 7, 11, 40)"));
        assertTrue(sql.contains("rd.COD_AGENCIA = cr.COD_AGENCIA"));
        for (String colonne : List.of("MON_DESEMBOLSADO", "CAPITAL_MOUVEMENTS_AGENCE", "DERNIER_RECU_AGENCE",
                "TYPE_DERNIER_RECU_AGENCE", "CAPITAL_PLAN_FERME")) {
            assertTrue(sql.contains(colonne), "colonne attendue : " + colonne);
        }
    }

    @Test
    @DisplayName("dossier : la verification du second volet lit les echeances et les recus de l'agence")
    void dossierLuParAgence() {
        String sql = PortefeuilleRepository.SQL_CLOTURE_DOSSIER_CREDIT;
        assertTrue(sql.contains("PT.COD_AGENCIA = cr.COD_AGENCIA") && sql.contains("ra.COD_AGENCIA = cr.COD_AGENCIA"));
        for (String colonne : List.of("NB_OUVERTES_AGENCE", "CAPITAL_OUVERT_AGENCE", "RESTE_OUVERT_AGENCE",
                "CAPITAL_PAYE_AGENCE", "CANT_CUOTAS", "NB_LIGNES", "DERNIERE_ECHEANCE")) {
            assertTrue(sql.contains(colonne), "colonne attendue : " + colonne);
        }
    }
}
