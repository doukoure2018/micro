package io.digiservices.ebanking.repository;

import io.digiservices.clients.portefeuille.PlanCreditEcritureDto;
import io.digiservices.clients.portefeuille.PlanCreditEcritureResultat;
import io.digiservices.clients.portefeuille.PlanCreditLignes;
import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * L'ECRITURE du plan de paiement d'un credit dans PR.PR_PLAN_PAGOS (reconstitution du plan, lot 2,
 * DSIG 02/01/2027). C'est la section « APPLIQUER » du script V3.6, portee dans digi :
 *
 * <ol>
 *   <li>une seule transaction, sur la PRODUCTION ;</li>
 *   <li>le credit et son plan sont relus SOUS VERROU : si l'un ou l'autre n'est plus ce que
 *       l'appelant a vu (etat, solde, CANT_CUOTAS, une colonne d'une ligne, un mouvement), rien
 *       n'est ecrit ;</li>
 *   <li>refus s'il existe un declencheur actif, une colonne automatique ou une cascade ;</li>
 *   <li>les trois egalites du script sont exigees du plan a ecrire : capitaux restants = MON_SALDO,
 *       capital impute = capital des mouvements, interets imputes = interets des mouvements ;</li>
 *   <li>mise a jour des lignes presentes, ajout des lignes manquantes, jamais de suppression ;</li>
 *   <li>relecture dans la transaction : le plan en base doit etre le plan voulu, dans les deux
 *       sens, sinon tout est annule.</li>
 * </ol>
 *
 * <p>Ce que digi change par rapport au script : les lectures de controle se font dans la meme
 * courte transaction, sans arreter SAF. Le verrou ne porte que sur le credit et ses lignes, et
 * digi n'attend pas : si SAF tient le credit, l'ecriture est refusee et se retente.</p>
 *
 * <p>Le retour a l'etat initial passe par la meme porte ({@code retour = true}) : le plan attendu
 * est celui que digi a ecrit, le plan voulu celui d'avant, et les lignes ajoutees sont retirees.</p>
 */
@Repository
@Slf4j
public class PlanCreditEcritureRepository {

    /** Au-dela, digi renonce plutot que d'attendre un verrou de SAF (millisecondes). */
    static final int ATTENTE_VERROU_MS = 5000;
    static final int DELAI_REQUETE_S = 20;
    /** Le code d'erreur de SQL Server quand un verrou n'a pas ete obtenu a temps. */
    static final int ERREUR_VERROU = 1222;

    static final Set<String> CLE = Set.of("COD_EMPRESA", "COD_AGENCIA", "NUM_CREDITO", "NUM_CUOTA");
    /**
     * Le predicat d'UNE ligne du plan. L'entreprise et l'agence sont comparees en VARCHAR et le
     * numero en entier, comme dans le script : un parametre de texte Unicode face a une colonne
     * VARCHAR ferait convertir la COLONNE, donc parcourir et verrouiller toute la table.
     */
    static final String OU_LIGNE = "COD_EMPRESA = CAST(? AS VARCHAR(10)) AND COD_AGENCIA = CAST(? AS VARCHAR(10))"
            + " AND NUM_CREDITO = ? AND NUM_CUOTA = ?";
    private static final Pattern NOM_DE_COLONNE = Pattern.compile("[A-Z][A-Z0-9_]{0,60}");

    static final String SQL_STRUCTURE = "SELECT pp.* FROM PR.PR_PLAN_PAGOS pp WHERE 1 = 0";

    static final String SQL_CATALOGUE = """
            SELECT (SELECT COUNT(*) FROM sys.triggers t
                     WHERE t.parent_id = OBJECT_ID('PR.PR_PLAN_PAGOS') AND t.is_disabled = 0) AS NB_DECLENCHEURS,
                   (SELECT COUNT(*) FROM sys.columns c
                      JOIN sys.types ty ON ty.user_type_id = c.user_type_id
                     WHERE c.object_id = OBJECT_ID('PR.PR_PLAN_PAGOS')
                       AND (c.is_identity = 1 OR c.is_computed = 1
                            OR ty.name IN ('timestamp', 'rowversion'))) AS NB_COLONNES_AUTO,
                   (SELECT COUNT(*) FROM sys.foreign_keys fk
                     WHERE fk.referenced_object_id = OBJECT_ID('PR.PR_PLAN_PAGOS')
                       AND (fk.delete_referential_action <> 0 OR fk.update_referential_action <> 0)) AS NB_CASCADES,
                   (SELECT COUNT(*) FROM sys.foreign_keys fk
                     WHERE fk.referenced_object_id = OBJECT_ID('PR.PR_PLAN_PAGOS')) AS NB_REFERENCES,
                   HAS_PERMS_BY_NAME('PR.PR_PLAN_PAGOS', 'OBJECT', 'VIEW DEFINITION') AS CATALOGUE_LISIBLE
            """;

    static final String SQL_CREDIT_SOUS_VERROU = """
            SELECT cr.COD_EMPRESA, cr.IND_ESTADO, cr.MON_SALDO, cr.CANT_CUOTAS
            FROM PR.PR_CREDITOS cr WITH (UPDLOCK, HOLDLOCK)
            WHERE cr.COD_AGENCIA = CAST(? AS VARCHAR(10)) AND cr.NUM_CREDITO = ?
            """;

    static final String SQL_PLAN_SOUS_VERROU = """
            SELECT pp.*
            FROM PR.PR_PLAN_PAGOS pp WITH (UPDLOCK, HOLDLOCK)
            WHERE pp.COD_EMPRESA = CAST(? AS VARCHAR(10)) AND pp.COD_AGENCIA = CAST(? AS VARCHAR(10))
              AND pp.NUM_CREDITO = ?
            ORDER BY pp.NUM_CUOTA
            """;

    static final String SQL_MOUVEMENTS = """
            SELECT COUNT(*) AS NB, COALESCE(SUM(mv.MON_PRINCIPAL), 0) AS CAPITAL, COALESCE(SUM(mv.MON_INT), 0) AS INTERETS
            FROM PR.PR_MOVIMIENTOS mv
            WHERE mv.COD_EMPRESA = CAST(? AS VARCHAR(10)) AND mv.COD_AGENCIA = CAST(? AS VARCHAR(10))
              AND mv.NUM_CREDITO = ?
              AND mv.TIP_TRANSACCION IN (4, 40, 5, 7, 81)
            """;

    static final String SQL_DROITS = """
            SELECT HAS_PERMS_BY_NAME('PR.PR_PLAN_PAGOS', 'OBJECT', 'UPDATE') AS MODIFICATION,
                   HAS_PERMS_BY_NAME('PR.PR_PLAN_PAGOS', 'OBJECT', 'INSERT') AS AJOUT,
                   HAS_PERMS_BY_NAME('PR.PR_PLAN_PAGOS', 'OBJECT', 'DELETE') AS SUPPRESSION
            """;

    private final JdbcTemplate production;

    public PlanCreditEcritureRepository(@Qualifier("productionJdbcTemplate") JdbcTemplate production) {
        this.production = production;
    }

    /** Une colonne de la table, telle que la base la decrit au moment de l'ecriture. */
    record Colonne(String nom, int typeSql, String type) {
    }

    /**
     * Les droits du compte SAF de digi sur PR.PR_PLAN_PAGOS en production et ce que le catalogue dit
     * de la table (declencheurs, cascades, references), lus sans rien ecrire. Carte vide si SAF ne repond pas : un droit n'est jamais annonce a tort.
     */
    public Map<String, Object> droits() {
        Map<String, Object> droits = new LinkedHashMap<>();
        try {
            production.query(SQL_DROITS, (ResultSet rs) -> {
                if (rs.next()) {
                    droits.put("modification", rs.getInt("MODIFICATION") == 1);
                    droits.put("ajout", rs.getInt("AJOUT") == 1);
                    droits.put("suppression", rs.getInt("SUPPRESSION") == 1);
                }
                return null;
            });
            production.query(SQL_CATALOGUE, (ResultSet rs) -> {
                if (rs.next()) {
                    droits.put("catalogueLisible", rs.getInt("CATALOGUE_LISIBLE") == 1);
                    droits.put("declencheurs", rs.getInt("NB_DECLENCHEURS"));
                    droits.put("colonnesAutomatiques", rs.getInt("NB_COLONNES_AUTO"));
                    droits.put("cascades", rs.getInt("NB_CASCADES"));
                    droits.put("references", rs.getInt("NB_REFERENCES"));
                }
                return null;
            });
        } catch (Exception e) {
            log.warn("[RECONSTITUTION] Droits sur PR.PR_PLAN_PAGOS illisibles : {}", e.getMessage());
        }
        return droits;
    }

    /** Ecrit le plan, ou refuse en disant pourquoi. Un refus n'a rien modifie dans SAF. */
    public PlanCreditEcritureResultat ecrire(PlanCreditEcritureDto d) {
        String defaut = demandeMalFormee(d);
        if (defaut != null) {
            return PlanCreditEcritureResultat.refuse(defaut);
        }
        PlanCreditEcritureResultat resultat = production.execute((ConnectionCallback<PlanCreditEcritureResultat>) con -> {
            boolean autoCommit = con.getAutoCommit();
            con.setAutoCommit(false);
            try {
                executer(con, "SET LOCK_TIMEOUT " + ATTENTE_VERROU_MS);
                PlanCreditEcritureResultat r = dansLaTransaction(con, d);
                if (r.isEcrit()) {
                    con.commit();
                } else {
                    con.rollback();
                }
                return r;
            } catch (SQLException e) {
                con.rollback();
                if (e.getErrorCode() == ERREUR_VERROU) {
                    return PlanCreditEcritureResultat.refuse(
                            "SAF travaille sur ce crédit en ce moment : rien n'a été écrit, réessayez dans un instant");
                }
                throw e;
            } catch (RuntimeException e) {
                con.rollback();
                throw e;
            } finally {
                // La connexion retourne au pool : elle ne doit garder ni le delai ni la transaction
                try {
                    executer(con, "SET LOCK_TIMEOUT -1");
                } catch (SQLException e) {
                    log.warn("[RECONSTITUTION] Delai de verrou non remis a sa valeur : {}", e.getMessage());
                }
                con.setAutoCommit(autoCommit);
            }
        });
        if (resultat != null && resultat.isEcrit()) {
            log.warn("[RECONSTITUTION] ECRITURE SAF PR.PR_PLAN_PAGOS credit {}/{} ({}) : {} modifiee(s), {} ajoutee(s), {} supprimee(s)",
                    d.getCodAgencia(), d.getNumCredito(), d.isRetour() ? "RETOUR a l'etat initial" : "reconstitution",
                    resultat.getLignesModifiees(), resultat.getLignesAjoutees(), resultat.getLignesSupprimees());
        } else {
            log.warn("[RECONSTITUTION] Ecriture REFUSEE pour {}/{} : {}", d.getCodAgencia(), d.getNumCredito(),
                    resultat == null ? "aucune reponse" : resultat.getRefus());
        }
        return resultat;
    }

    private PlanCreditEcritureResultat dansLaTransaction(Connection con, PlanCreditEcritureDto d) throws SQLException {
        String depuis = d.isRetour() ? "depuis la reconstitution" : "depuis l'aperçu";
        // 1. La structure de la table, lue a l'instant : c'est elle, et non l'appelant, qui nomme les colonnes
        List<Colonne> colonnes = structure(con);
        List<String> noms = colonnes.stream().map(Colonne::nom).toList();
        if (!noms.equals(d.getColonnes().stream().map(String::toUpperCase).toList())) {
            return PlanCreditEcritureResultat.refuse("La structure de PR.PR_PLAN_PAGOS n'est plus celle de l'aperçu");
        }
        if (!noms.containsAll(CLE)) {
            return PlanCreditEcritureResultat.refuse("PR.PR_PLAN_PAGOS ne porte pas les quatre colonnes de sa clé");
        }
        Map<String, String> types = new HashMap<>();
        colonnes.forEach(c -> types.put(c.nom(), c.type()));

        // 2. Le catalogue : les memes refus que le script
        String catalogue = refusDuCatalogue(con, d.isRetour());
        if (catalogue != null) {
            return PlanCreditEcritureResultat.refuse(catalogue);
        }

        // 3. Le credit, sous verrou jusqu'a la fin de la transaction
        String credit = refusDuCredit(con, d, depuis);
        if (credit != null) {
            return PlanCreditEcritureResultat.refuse(credit);
        }

        // 4. Le plan, sous verrou : il doit etre ligne pour ligne celui que l'appelant a vu
        List<Map<String, String>> actuel = lirePlan(con, d, colonnes);
        String ecart = PlanCreditLignes.ecart(d.getLignesAttendues(), actuel, noms, types);
        if (ecart != null) {
            return PlanCreditEcritureResultat.refuse("Le plan a changé dans SAF " + depuis + " (" + ecart + ")");
        }

        // 5. Les remboursements : aucun mouvement nouveau depuis l'aperçu
        BigDecimal[] mouvements = new BigDecimal[3];
        try (PreparedStatement ps = preparer(con, SQL_MOUVEMENTS)) {
            ps.setString(1, d.getCodEmpresa().trim());
            ps.setString(2, d.getCodAgencia().trim());
            ps.setLong(3, d.getNumCredito());
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                mouvements[0] = rs.getBigDecimal("NB");
                mouvements[1] = rs.getBigDecimal("CAPITAL");
                mouvements[2] = rs.getBigDecimal("INTERETS");
            }
        }
        if (mouvements[0].intValue() != d.getNbMouvements()
                || mouvements[1].compareTo(d.getCapitalMouvements()) != 0
                || mouvements[2].compareTo(d.getInteretsMouvements()) != 0) {
            return PlanCreditEcritureResultat.refuse("Un remboursement a été enregistré dans SAF " + depuis + " ("
                    + mouvements[0].intValue() + " mouvement(s) au lieu de " + d.getNbMouvements() + ")");
        }

        // 6. Le plan a ecrire, juge ici et non sur la parole de l'appelant
        String cible = refusDeLaCible(d, actuel, mouvements[1], mouvements[2]);
        if (cible != null) {
            return PlanCreditEcritureResultat.refuse(cible);
        }

        // 7. L'ecriture : mise a jour, ajout, et retrait des lignes ajoutees pour un retour
        Map<BigDecimal, Map<String, String>> presentes = new HashMap<>();
        actuel.forEach(l -> presentes.put(PlanCreditLignes.numero(l), l));
        int modifiees = 0;
        int ajoutees = 0;
        int supprimees = 0;
        List<Colonne> horsCle = colonnes.stream().filter(c -> !CLE.contains(c.nom())).toList();
        String sqlMaj = "UPDATE PR.PR_PLAN_PAGOS SET "
                + String.join(", ", horsCle.stream().map(c -> c.nom() + " = ?").toList())
                + " WHERE " + OU_LIGNE;
        String sqlAjout = "INSERT INTO PR.PR_PLAN_PAGOS (" + String.join(", ", noms) + ") VALUES ("
                + String.join(", ", noms.stream().map(n -> "?").toList()) + ")";
        String sqlRetrait = "DELETE FROM PR.PR_PLAN_PAGOS WHERE " + OU_LIGNE;
        Set<BigDecimal> voulues = new java.util.HashSet<>();
        for (Map<String, String> ligne : d.getLignesCibles()) {
            BigDecimal numero = PlanCreditLignes.numero(ligne);
            voulues.add(numero);
            Map<String, String> presente = presentes.get(numero);
            if (presente == null) {
                try (PreparedStatement ps = preparer(con, sqlAjout)) {
                    int i = 1;
                    for (Colonne c : colonnes) {
                        lier(ps, i++, ligne.get(c.nom()), c);
                    }
                    ajoutees += ps.executeUpdate();
                }
            } else if (PlanCreditLignes.premiereDifference(ligne, presente, noms, types) != null) {
                try (PreparedStatement ps = preparer(con, sqlMaj)) {
                    int i = 1;
                    for (Colonne c : horsCle) {
                        lier(ps, i++, ligne.get(c.nom()), c);
                    }
                    lierCle(ps, i, d, numero);
                    int n = ps.executeUpdate();
                    if (n != 1) {
                        return PlanCreditEcritureResultat.refuse("L'échéance " + numero.toPlainString()
                                + " n'a pas pu être mise à jour (" + n + " ligne(s) touchée(s)) : rien n'a été gardé");
                    }
                    modifiees++;
                }
            }
        }
        if (d.isRetour()) {
            for (Map<String, String> presente : actuel) {
                if (!voulues.contains(PlanCreditLignes.numero(presente))) {
                    try (PreparedStatement ps = preparer(con, sqlRetrait)) {
                        lierCle(ps, 1, d, PlanCreditLignes.numero(presente));
                        int n = ps.executeUpdate();
                        if (n != 1) {
                            return PlanCreditEcritureResultat.refuse("Une ligne ajoutée n'a pas pu être retirée ("
                                    + n + " ligne(s) touchée(s)) : rien n'a été gardé");
                        }
                        supprimees++;
                    }
                }
            }
        }

        // 8. La relecture, dans la transaction : ce qui est en base doit etre ce qui etait voulu
        String apres = PlanCreditLignes.ecart(d.getLignesCibles(), lirePlan(con, d, colonnes), noms, types);
        if (apres != null) {
            return PlanCreditEcritureResultat.refuse("La vérification après écriture n'est pas conforme (" + apres
                    + ") : tout a été annulé");
        }
        return PlanCreditEcritureResultat.builder().ecrit(true)
                .lignesModifiees(modifiees).lignesAjoutees(ajoutees).lignesSupprimees(supprimees).build();
    }

    /** Ce qui manque a la demande pour etre seulement examinee ; null si elle est complete. */
    static String demandeMalFormee(PlanCreditEcritureDto d) {
        if (d == null || d.getCodEmpresa() == null || d.getCodAgencia() == null || d.getNumCredito() == null
                || d.getIndEstado() == null || d.getMonSaldo() == null || d.getCantCuotas() == null
                || d.getNbMouvements() == null || d.getCapitalMouvements() == null || d.getInteretsMouvements() == null
                || d.getColonnes() == null || d.getLignesAttendues() == null || d.getLignesCibles() == null) {
            return "Demande d'écriture incomplète";
        }
        // Un retour peut viser un plan vide : le credit n'avait aucune ligne avant la reconstitution
        if (d.getLignesCibles().isEmpty() && !d.isRetour()) {
            return "Aucune ligne à écrire";
        }
        for (String c : d.getColonnes()) {
            if (c == null || !NOM_DE_COLONNE.matcher(c.toUpperCase()).matches()) {
                return "Nom de colonne inattendu";
            }
        }
        return null;
    }

    private List<Colonne> structure(Connection con) throws SQLException {
        List<Colonne> colonnes = new ArrayList<>();
        try (PreparedStatement ps = preparer(con, SQL_STRUCTURE); ResultSet rs = ps.executeQuery()) {
            ResultSetMetaData md = rs.getMetaData();
            for (int i = 1; i <= md.getColumnCount(); i++) {
                String nom = md.getColumnLabel(i).toUpperCase();
                if (!NOM_DE_COLONNE.matcher(nom).matches()) {
                    throw new SQLException("Nom de colonne inattendu dans PR.PR_PLAN_PAGOS : " + nom);
                }
                colonnes.add(new Colonne(nom, md.getColumnType(i), PortefeuilleRepository.typeColonne(md.getColumnType(i))));
            }
        }
        return colonnes;
    }

    private String refusDuCatalogue(Connection con, boolean retour) throws SQLException {
        try (PreparedStatement ps = preparer(con, SQL_CATALOGUE); ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                return "Le catalogue de PR.PR_PLAN_PAGOS n'a pas pu être lu";
            }
            // SQL Server ne montre un declencheur qu'a qui peut lire la definition de la table : sans ce
            // droit le compte lirait « aucun declencheur » a tort, et le garde-fou ne garderait rien
            if (rs.getInt("CATALOGUE_LISIBLE") != 1) {
                return "Le compte SAF de digi ne peut pas lire la définition de PR.PR_PLAN_PAGOS : "
                        + "l'absence de déclencheur ne peut pas être vérifiée";
            }
            if (rs.getInt("NB_DECLENCHEURS") > 0) {
                return "Un déclencheur est actif sur PR.PR_PLAN_PAGOS : une écriture exécuterait son code";
            }
            if (rs.getInt("NB_COLONNES_AUTO") > 0) {
                return "PR.PR_PLAN_PAGOS porte une colonne automatique : ses lignes ne s'écrivent pas entières";
            }
            if (rs.getInt("NB_CASCADES") > 0) {
                return "Une autre table suit PR.PR_PLAN_PAGOS en cascade : l'écriture toucherait plus que le plan";
            }
            if (retour && rs.getInt("NB_REFERENCES") > 0) {
                return "Une autre table référence PR.PR_PLAN_PAGOS : le retrait de lignes n'est pas sûr";
            }
            return null;
        }
    }

    private String refusDuCredit(Connection con, PlanCreditEcritureDto d, String depuis) throws SQLException {
        try (PreparedStatement ps = preparer(con, SQL_CREDIT_SOUS_VERROU)) {
            ps.setString(1, d.getCodAgencia().trim());
            ps.setLong(2, d.getNumCredito());
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return "Le crédit est introuvable dans SAF";
                }
                String empresa = rs.getString("COD_EMPRESA");
                String etat = rs.getString("IND_ESTADO");
                BigDecimal solde = rs.getBigDecimal("MON_SALDO");
                BigDecimal cant = rs.getBigDecimal("CANT_CUOTAS");
                if (rs.next()) {
                    return "SAF porte plusieurs crédits pour cette agence et ce numéro";
                }
                if (empresa == null || !empresa.trim().equals(d.getCodEmpresa().trim())) {
                    return "Le crédit n'appartient pas à l'entreprise de l'aperçu";
                }
                String etatNet = etat == null ? "" : etat.trim();
                if (!"D".equals(etatNet) || !etatNet.equals(d.getIndEstado().trim())) {
                    return "Le crédit n'est plus vivant dans SAF (état " + etatNet + ")";
                }
                if (solde == null || solde.compareTo(d.getMonSaldo()) != 0) {
                    return "Le solde du crédit a changé dans SAF " + depuis + " ("
                            + (solde == null ? "vide" : solde.toPlainString()) + " au lieu de " + d.getMonSaldo().toPlainString() + ")";
                }
                if (cant == null || cant.intValue() != d.getCantCuotas()) {
                    return "CANT_CUOTAS a changé dans SAF " + depuis;
                }
                return null;
            }
        }
    }

    /**
     * Le plan voulu tient-il debout ? Cles du credit, numeros distincts, et pour une reconstitution :
     * aucune ligne perdue, CANT_CUOTAS echeances, et les trois egalites du script.
     */
    static String refusDeLaCible(PlanCreditEcritureDto d, List<Map<String, String>> actuel,
                                 BigDecimal capitalMouvements, BigDecimal interetsMouvements) {
        Set<BigDecimal> numeros = new java.util.HashSet<>();
        int echeances = 0;
        for (Map<String, String> l : d.getLignesCibles()) {
            BigDecimal n = PlanCreditLignes.numero(l);
            if (n == null || n.signum() < 0 || n.scale() > 0 || !numeros.add(n)) {
                return "Le plan à écrire porte un numéro d'échéance invalide ou en double";
            }
            BigDecimal agence = PlanCreditLignes.nombre(l, "COD_AGENCIA");
            String agenceTexte = l.get("COD_AGENCIA") == null ? "" : l.get("COD_AGENCIA").trim();
            boolean memeAgence = agenceTexte.equals(d.getCodAgencia().trim())
                    || (agence != null && estNombre(d.getCodAgencia()) && agence.compareTo(new BigDecimal(d.getCodAgencia().trim())) == 0);
            BigDecimal credit = PlanCreditLignes.nombre(l, "NUM_CREDITO");
            String empresa = l.get("COD_EMPRESA") == null ? "" : l.get("COD_EMPRESA").trim();
            if (!memeAgence || credit == null || credit.compareTo(BigDecimal.valueOf(d.getNumCredito())) != 0
                    || !empresa.equals(d.getCodEmpresa().trim())) {
                return "Une ligne du plan à écrire n'appartient pas à ce crédit";
            }
            if (n.signum() > 0) {
                echeances++;
            }
        }
        if (d.isRetour()) {
            return null;
        }
        for (Map<String, String> l : actuel) {
            if (!numeros.contains(PlanCreditLignes.numero(l))) {
                return "Le plan à écrire perdrait une ligne présente dans SAF : une reconstitution ne supprime rien";
            }
        }
        if (echeances != d.getCantCuotas()) {
            return "Le plan à écrire compte " + echeances + " échéance(s) pour CANT_CUOTAS = " + d.getCantCuotas();
        }
        BigDecimal restant = PlanCreditLignes.sommeDesEcheances(d.getLignesCibles(), "SAL_PRINCIPAL");
        BigDecimal capitalImpute = PlanCreditLignes.sommeDesEcheances(d.getLignesCibles(), "MON_PRINCIPAL").subtract(restant);
        BigDecimal interetsImputes = PlanCreditLignes.sommeDesEcheances(d.getLignesCibles(), "MON_INT")
                .subtract(PlanCreditLignes.sommeDesEcheances(d.getLignesCibles(), "SAL_INT"));
        if (restant.compareTo(d.getMonSaldo()) != 0 || capitalImpute.compareTo(capitalMouvements) != 0
                || interetsImputes.compareTo(interetsMouvements) != 0) {
            return "Montants finaux non concordants : capitaux restants " + restant.toPlainString() + " pour un solde de "
                    + d.getMonSaldo().toPlainString() + ", capital imputé " + capitalImpute.toPlainString() + " pour "
                    + capitalMouvements.toPlainString() + " remboursés, intérêts imputés " + interetsImputes.toPlainString()
                    + " pour " + interetsMouvements.toPlainString();
        }
        return null;
    }

    private static boolean estNombre(String v) {
        return v != null && v.trim().matches("\\d+");
    }

    private List<Map<String, String>> lirePlan(Connection con, PlanCreditEcritureDto d, List<Colonne> colonnes) throws SQLException {
        List<Map<String, String>> lignes = new ArrayList<>();
        try (PreparedStatement ps = preparer(con, SQL_PLAN_SOUS_VERROU)) {
            ps.setString(1, d.getCodEmpresa().trim());
            ps.setString(2, d.getCodAgencia().trim());
            ps.setLong(3, d.getNumCredito());
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Map<String, String> ligne = new LinkedHashMap<>();
                    for (int i = 0; i < colonnes.size(); i++) {
                        ligne.put(colonnes.get(i).nom(), PortefeuilleRepository.valeurColonne(rs, i + 1, colonnes.get(i).type()));
                    }
                    lignes.add(ligne);
                }
            }
        }
        return lignes;
    }

    /** Lie les quatre parametres de {@link #OU_LIGNE} a partir du rang donne. */
    private static void lierCle(PreparedStatement ps, int rang, PlanCreditEcritureDto d, BigDecimal numCuota) throws SQLException {
        ps.setString(rang, d.getCodEmpresa().trim());
        ps.setString(rang + 1, d.getCodAgencia().trim());
        ps.setLong(rang + 2, d.getNumCredito());
        ps.setInt(rang + 3, numCuota.intValueExact());
    }

    /** Lie une valeur portee en texte a son type de colonne : nombre, date ou texte, ou NULL. */
    static void lier(PreparedStatement ps, int rang, String valeur, Colonne c) throws SQLException {
        if (valeur == null) {
            ps.setNull(rang, c.typeSql());
        } else if (PlanCreditSafDto.TYPE_NOMBRE.equals(c.type())) {
            ps.setBigDecimal(rang, new BigDecimal(valeur.trim()));
        } else if (PlanCreditSafDto.TYPE_DATE.equals(c.type())) {
            ps.setTimestamp(rang, Timestamp.valueOf(LocalDateTime.parse(valeur.trim())));
        } else {
            ps.setString(rang, valeur);
        }
    }

    private static PreparedStatement preparer(Connection con, String sql) throws SQLException {
        PreparedStatement ps = con.prepareStatement(sql);
        ps.setQueryTimeout(DELAI_REQUETE_S);
        return ps;
    }

    private static void executer(Connection con, String sql) throws SQLException {
        try (Statement s = con.createStatement()) {
            s.execute(sql);
        }
    }
}
