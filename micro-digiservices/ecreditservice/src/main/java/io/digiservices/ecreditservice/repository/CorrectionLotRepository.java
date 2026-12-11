package io.digiservices.ecreditservice.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Les lots de corrections (V230) : import, etat des fiches, suivi par niveau, relances.
 *
 * <p>L'etat d'une fiche en cours se lit dans {@code personne_physique.correction_statut}, que le
 * circuit de correction existant tient deja ; ce depot ne fige que la fin d'une fiche. Le bloc
 * {@link #ETAT} est la seule definition de cet etat : toutes les requetes le reprennent.</p>
 */
@Repository
@RequiredArgsConstructor
public class CorrectionLotRepository {

    /** L'etat d'une fiche. « pp » = personne_physique, « f » = la fiche du lot, « l » = le lot. */
    static final String ETAT = """
            CASE WHEN f.etat_final IS NOT NULL THEN f.etat_final
                 WHEN pp.id IS NULL THEN 'A_CORRIGER'
                 WHEN pp.correction_statut = 'REJETE' THEN 'REJETEE'
                 WHEN pp.correction_statut = 'EN_ATTENTE' THEN 'A_VALIDER'
                 WHEN pp.correction_statut = 'VALIDE' AND pp.updated_at >= l.date_import THEN 'VALIDEE'
                 ELSE 'A_CORRIGER' END
            """;

    /**
     * pointvente.code n'est pas unique (962 = nono + kobayah, 958, 337) : un code = une ligne,
     * sinon chaque fiche de ces points de service est comptee deux fois (incident du 29/09/2026).
     */
    static final String PV = """
            (SELECT p.code, (ARRAY_AGG(p.agence_id ORDER BY p.id))[1] AS agence_id,
                    (ARRAY_AGG(p.delegation_id ORDER BY p.id))[1] AS delegation_id,
                    STRING_AGG(p.libele, ' / ' ORDER BY p.id) AS libele
               FROM pointvente p WHERE p.code IS NOT NULL GROUP BY p.code)
            """;

    /**
     * Les fiches des lots du perimetre : les lots ouverts, plus les lots termines importes depuis
     * moins de {@code fenetre} jours (une agence qui a FINI son lot ne doit pas disparaitre de
     * l'ecran, incident MAMOU du 11/12/2026), ou tous les lots quand {@code tous} est vrai.
     */
    private static final String FICHES = """
            SELECT f.id, f.lot_id, f.cod_cliente, f.code_ps, f.date_fin, l.agence_id, l.delegation_id,
                   l.date_import, l.statut AS lot_statut,
            """ + ETAT + """
                   AS etat
              FROM correction_lot_fiche f
              JOIN correction_lot l ON l.id = f.lot_id
              LEFT JOIN personne_physique pp ON pp.cod_cliente = f.cod_cliente
             WHERE (CAST(:delegationId AS BIGINT) IS NULL OR l.delegation_id = CAST(:delegationId AS BIGINT))
               AND (CAST(:agenceId AS BIGINT) IS NULL OR l.agence_id = CAST(:agenceId AS BIGINT))
               AND (CAST(:tous AS BOOLEAN) OR l.statut = 'EN_COURS'
                    OR l.date_import >= NOW() - make_interval(days => CAST(:fenetre AS INTEGER)))
            """;

    private static final String COMPTES = """
                   COUNT(x.id) AS "importees",
                   COUNT(*) FILTER (WHERE x.etat = 'A_CORRIGER') AS "aCorriger",
                   COUNT(*) FILTER (WHERE x.etat = 'A_VALIDER') AS "aValider",
                   COUNT(*) FILTER (WHERE x.etat = 'REJETEE') AS "rejetees",
                   COUNT(*) FILTER (WHERE x.etat = 'VALIDEE') AS "validees",
                   COUNT(*) FILTER (WHERE x.etat = 'ECARTEE') AS "ecartees",
                   COUNT(*) FILTER (WHERE x.lot_statut = 'EN_COURS') AS "ouvertes",
                   COUNT(*) FILTER (WHERE x.lot_statut = 'EN_COURS' AND x.etat IN ('VALIDEE', 'ECARTEE')) AS "ouvertesTerminees",
                   COUNT(*) FILTER (WHERE x.etat = 'VALIDEE' AND x.date_fin >= NOW() - INTERVAL '7 days') AS "validees7j",
                   COUNT(DISTINCT x.lot_id) FILTER (WHERE x.lot_statut = 'EN_COURS') AS "lotsOuverts",
                   MIN(x.date_import) FILTER (WHERE x.lot_statut = 'EN_COURS') AS "plusAncienImport"
            """;

    private final JdbcClient jdbcClient;

    // ==================== Referentiel ====================

    /** code SAF -> libelle des points de service d'une agence. */
    public Map<String, String> pointsDeServiceDeLAgence(Long agenceId) {
        Map<String, String> ps = new LinkedHashMap<>();
        jdbcClient.sql("SELECT pv.code, pv.libele FROM " + PV + " pv WHERE pv.agence_id = :a ORDER BY pv.libele")
                .param("a", agenceId).query().listOfRows()
                .forEach(l -> ps.put(String.valueOf(l.get("code")), (String) l.get("libele")));
        return ps;
    }

    public Map<String, Object> agence(Long agenceId) {
        return premier(jdbcClient.sql("""
                SELECT a.id, a.libele, a.delegation_id, d.libele AS delegation
                  FROM agence a LEFT JOIN delegation d ON d.id = a.delegation_id WHERE a.id = :a
                """).param("a", agenceId).query().listOfRows());
    }

    public String libelleDeLaDelegation(Long delegationId) {
        return delegationId == null ? null : jdbcClient.sql("SELECT libele FROM delegation WHERE id = :id")
                .param("id", delegationId).query(String.class).optional().orElse(null);
    }

    public String codeDuPointDeService(Long pointventeId) {
        return pointventeId == null ? null : jdbcClient.sql("SELECT code FROM pointvente WHERE id = :id")
                .param("id", pointventeId).query(String.class).optional().orElse(null);
    }

    /** Les numeros qui ont deja une correction en cours (en attente de validation ou rejetee). */
    public List<String> correctionsEnCours(Collection<String> codes) {
        if (codes.isEmpty()) {
            return List.of();
        }
        return jdbcClient.sql("""
                SELECT cod_cliente FROM personne_physique
                 WHERE cod_cliente IN (:codes) AND correction_statut IN ('EN_ATTENTE', 'REJETE')
                """).param("codes", codes).query(String.class).list();
    }

    /**
     * Les numeros deja corriges et valides dans SAF, avec la date de la validation. Ils sont
     * refuses a l'import (DSIG, 02/12/2026), sauf si le fichier les montre encore en anomalie :
     * ils entrent alors dans le lot comme des reprises (V231).
     */
    public Map<String, java.time.LocalDate> dejaValidees(Collection<String> codes) {
        Map<String, java.time.LocalDate> resultat = new LinkedHashMap<>();
        if (codes.isEmpty()) {
            return resultat;
        }
        jdbcClient.sql("""
                SELECT cod_cliente, CAST(COALESCE(updated_at, created_at) AS DATE) AS jour FROM personne_physique
                 WHERE cod_cliente IN (:codes) AND correction_statut = 'VALIDE'
                """).param("codes", codes).query().listOfRows()
                .forEach(l -> resultat.put(String.valueOf(l.get("cod_cliente")),
                        l.get("jour") == null ? null : ((java.sql.Date) l.get("jour")).toLocalDate()));
        return resultat;
    }

    /** Agents de credit et correcteurs actifs d'un point de service (par son code SAF). */
    public List<Map<String, Object>> agentsDuPointDeService(String codePs) {
        return jdbcClient.sql("""
                SELECT DISTINCT u.user_id AS "userId", u.email,
                       TRIM(COALESCE(u.first_name, '') || ' ' || COALESCE(u.last_name, '')) AS nom
                  FROM users u
                  JOIN pointvente p ON p.id = u.pointvente_id
                  JOIN user_roles ur ON ur.user_id = u.user_id
                  JOIN roles r ON r.role_id = ur.role_id
                 WHERE p.code = :code AND r.name IN ('AGENT_CREDIT', 'AGENT_CORRECTEUR') AND COALESCE(u.enabled, FALSE)
                """).param("code", codePs).query().listOfRows();
    }

    /** DA (role donne) d'une agence, ou DR d'une delegation : pour les relances. */
    public List<Map<String, Object>> responsables(String role, Long agenceId, Long delegationId) {
        return jdbcClient.sql("""
                SELECT DISTINCT u.user_id AS "userId", u.email,
                       TRIM(COALESCE(u.first_name, '') || ' ' || COALESCE(u.last_name, '')) AS nom
                  FROM users u
                  JOIN user_roles ur ON ur.user_id = u.user_id
                  JOIN roles r ON r.role_id = ur.role_id
                 WHERE r.name = :role AND COALESCE(u.enabled, FALSE) AND u.email IS NOT NULL AND u.email <> ''
                   AND (CAST(:agenceId AS BIGINT) IS NULL OR u.agence_id = CAST(:agenceId AS BIGINT))
                   AND (CAST(:delegationId AS BIGINT) IS NULL OR u.delegation_id = CAST(:delegationId AS BIGINT))
                """).param("role", role).param("agenceId", agenceId).param("delegationId", delegationId)
                .query().listOfRows();
    }

    // ==================== Reglages ====================

    public Map<String, Object> parametres() {
        return premier(jdbcClient.sql("""
                SELECT jours_surveiller AS "joursSurveiller", pct_surveiller AS "pctSurveiller",
                       jours_retard AS "joursRetard", jours_critique AS "joursCritique",
                       plafond_lot AS "plafondLot", jours_sans_import AS "joursSansImport",
                       score_periode_jours AS "scorePeriodeJours",
                       score_poids_assainissement AS "scorePoidsAssainissement", score_poids_couverture AS "scorePoidsCouverture",
                       score_poids_delai AS "scorePoidsDelai", score_poids_reactivite AS "scorePoidsReactivite",
                       score_poids_qualite AS "scorePoidsQualite",
                       score_delai_plein_jours AS "scoreDelaiPleinJours", score_delai_nul_jours AS "scoreDelaiNulJours",
                       score_qualite_pleine_pct AS "scoreQualitePleinePct", score_qualite_nulle_pct AS "scoreQualiteNullePct",
                       score_reactivite_jours AS "scoreReactiviteJours", score_stock_min AS "scoreStockMin",
                       score_petits_lots_pct AS "scorePetitsLotsPct", score_petits_lots_reste AS "scorePetitsLotsReste",
                       modifie_par AS "modifiePar", modifie_le AS "modifieLe"
                  FROM correction_lot_parametre WHERE id = 1
                """).query().listOfRows());
    }

    /** Les reglages du score des DA (V239) : les cles sont celles de {@link #parametres()} commencant par « score ». */
    public static final List<String> CLES_SCORE = List.of("scorePeriodeJours", "scorePoidsAssainissement",
            "scorePoidsCouverture", "scorePoidsDelai", "scorePoidsReactivite", "scorePoidsQualite",
            "scoreDelaiPleinJours", "scoreDelaiNulJours", "scoreQualitePleinePct", "scoreQualiteNullePct",
            "scoreReactiviteJours", "scoreStockMin", "scorePetitsLotsPct", "scorePetitsLotsReste");

    public void reglerParametresScore(Map<String, Integer> valeurs, String par) {
        jdbcClient.sql("""
                UPDATE correction_lot_parametre
                   SET score_periode_jours = :scorePeriodeJours,
                       score_poids_assainissement = :scorePoidsAssainissement, score_poids_couverture = :scorePoidsCouverture,
                       score_poids_delai = :scorePoidsDelai, score_poids_reactivite = :scorePoidsReactivite,
                       score_poids_qualite = :scorePoidsQualite,
                       score_delai_plein_jours = :scoreDelaiPleinJours, score_delai_nul_jours = :scoreDelaiNulJours,
                       score_qualite_pleine_pct = :scoreQualitePleinePct, score_qualite_nulle_pct = :scoreQualiteNullePct,
                       score_reactivite_jours = :scoreReactiviteJours, score_stock_min = :scoreStockMin,
                       score_petits_lots_pct = :scorePetitsLotsPct, score_petits_lots_reste = :scorePetitsLotsReste,
                       modifie_par = :par, modifie_le = CURRENT_TIMESTAMP
                 WHERE id = 1
                """).params(new java.util.HashMap<String, Object>(valeurs)).param("par", par).update();
    }

    public void reglerParametres(int joursSurveiller, int pctSurveiller, int joursRetard, int joursCritique,
                                 int plafondLot, int joursSansImport, String par) {
        jdbcClient.sql("""
                UPDATE correction_lot_parametre
                   SET jours_surveiller = :js, pct_surveiller = :ps, jours_retard = :jr, jours_critique = :jc,
                       plafond_lot = :pl, jours_sans_import = :si, modifie_par = :par, modifie_le = CURRENT_TIMESTAMP
                 WHERE id = 1
                """).param("js", joursSurveiller).param("ps", pctSurveiller).param("jr", joursRetard)
                .param("jc", joursCritique).param("pl", plafondLot).param("si", joursSansImport).param("par", par).update();
    }

    public List<Map<String, Object>> motifsEcart() {
        return jdbcClient.sql("SELECT code, libelle FROM correction_lot_motif_ecart WHERE actif ORDER BY ordre").query().listOfRows();
    }

    // ==================== Les lots ====================

    public Map<String, Object> lotOuvert(Long agenceId) {
        return premier(lots("l.agence_id = :id AND l.statut = 'EN_COURS'", agenceId, 1));
    }

    public Map<String, Object> lot(Long lotId) {
        return premier(lots("l.id = :id", lotId, 1));
    }

    public List<Map<String, Object>> lotsDeLAgence(Long agenceId, int limite) {
        return lots("l.agence_id = :id", agenceId, limite);
    }

    private List<Map<String, Object>> lots(String condition, Long id, int limite) {
        return jdbcClient.sql("""
                SELECT l.id, l.agence_id AS "agenceId", l.delegation_id AS "delegationId", a.libele AS agence,
                       l.importe_par_user_id AS "importeParUserId", l.importe_par_nom AS "importeParNom",
                       l.nom_fichier AS "nomFichier", l.date_import AS "dateImport", l.nb_lignes AS "nbLignes",
                       l.nb_acceptees AS "nbAcceptees", l.nb_refusees AS "nbRefusees", l.statut,
                       l.date_fin AS "dateFin",
                       (CURRENT_DATE - l.date_import::date) AS "jours"
                  FROM correction_lot l LEFT JOIN agence a ON a.id = l.agence_id
                 WHERE\s""" + condition + " ORDER BY l.date_import DESC LIMIT " + limite)
                .param("id", id).query().listOfRows();
    }

    public Long creerLot(Long agenceId, Long delegationId, Long userId, String nom, String fichier,
                         int nbLignes, int nbAcceptees, int nbRefusees) {
        return jdbcClient.sql("""
                INSERT INTO correction_lot (agence_id, delegation_id, importe_par_user_id, importe_par_nom, nom_fichier,
                                            nb_lignes, nb_acceptees, nb_refusees)
                VALUES (:a, :d, :u, :nom, :fichier, :nl, :na, :nr) RETURNING id
                """).param("a", agenceId).param("d", delegationId).param("u", userId).param("nom", nom)
                .param("fichier", fichier).param("nl", nbLignes).param("na", nbAcceptees).param("nr", nbRefusees)
                .query(Long.class).single();
    }

    public void ajouterFiche(Long lotId, String codCliente, String codePs, String nom, String observation, boolean safVerifie,
                             String anomalies, boolean reprise, java.time.LocalDate corrigeLe) {
        jdbcClient.sql("""
                INSERT INTO correction_lot_fiche (lot_id, cod_cliente, code_ps, nom_membre, observation, saf_verifie,
                                                  anomalies, reprise, corrige_avant_le)
                VALUES (:l, :c, :ps, :nom, :obs, :saf, CAST(:ano AS VARCHAR), :rep, CAST(:le AS DATE))
                ON CONFLICT (lot_id, cod_cliente) DO NOTHING
                """).param("l", lotId).param("c", codCliente).param("ps", codePs).param("nom", tronquer(nom, 150))
                .param("obs", tronquer(observation, 500)).param("saf", safVerifie)
                .param("ano", tronquer(anomalies, 200)).param("rep", reprise)
                .param("le", corrigeLe == null ? null : java.sql.Date.valueOf(corrigeLe)).update();
    }

    /**
     * Fige les fiches validees dans SAF depuis l'import, puis ferme les lots dont toutes les
     * fiches sont terminees. Rend les lots qui viennent de se fermer.
     */
    public List<Long> synchroniser() {
        jdbcClient.sql("""
                UPDATE correction_lot_fiche f
                   SET etat_final = 'VALIDEE', date_fin = pp.updated_at,
                       valide_par_user_id = (SELECT m.user_id FROM motif_correction m
                                              WHERE m.personne_physique_id = pp.id AND m.statut = 'VALIDE'
                                              ORDER BY m.id DESC LIMIT 1)
                  FROM correction_lot l, personne_physique pp
                 WHERE l.id = f.lot_id AND l.statut = 'EN_COURS' AND f.etat_final IS NULL
                   AND pp.cod_cliente = f.cod_cliente
                   AND pp.correction_statut = 'VALIDE' AND pp.updated_at >= l.date_import
                """).update();
        return jdbcClient.sql("""
                UPDATE correction_lot l SET statut = 'TERMINE', date_fin = CURRENT_TIMESTAMP
                 WHERE l.statut = 'EN_COURS'
                   AND NOT EXISTS (SELECT 1 FROM correction_lot_fiche f WHERE f.lot_id = l.id AND f.etat_final IS NULL)
                RETURNING l.id
                """).query(Long.class).list();
    }

    // ==================== Les fiches ====================

    /** Les fiches d'un lot (ou des lots ouverts d'un point de service), avec leur etat du moment. */
    public List<Map<String, Object>> fiches(Long lotId, String codePs, boolean lotsOuvertsSeulement) {
        return jdbcClient.sql("""
                SELECT f.id, f.lot_id AS "lotId", f.cod_cliente AS "codCliente", f.code_ps AS "codePs",
                       pv.libele AS "pointVente",
                       COALESCE(NULLIF(TRIM(COALESCE(pp.nom_client, '') || ' ' || COALESCE(pp.prenom_client, '')), ''),
                                pp.nom_cliente, f.nom_membre) AS "nomMembre",
                       f.observation, f.saf_verifie AS "safVerifie", f.date_fin AS "dateFin",
                       f.anomalies, f.reprise, f.corrige_avant_le AS "corrigeAvantLe",
                       f.motif_ecart AS "motifEcart", me.libelle AS "motifEcartLibelle",
                       f.commentaire_ecart AS "commentaireEcart",
                       l.date_import AS "dateImport", (CURRENT_DATE - l.date_import::date) AS "jours",
                       pp.id_user AS "saisiParUserId",
                       TRIM(COALESCE(us.first_name, '') || ' ' || COALESCE(us.last_name, '')) AS "saisiPar",
                       pp.retouche_par_user_id IS NOT NULL AS "retouchee",
                       TRIM(COALESCE(ur.first_name, '') || ' ' || COALESCE(ur.last_name, '')) AS "retoucheePar",
                       pp.retouche_le AS "retoucheeLe",
                       (SELECT STRING_AGG(COALESCE(c->>'libelle', c->>'champ'), ', ')
                          FROM jsonb_array_elements(COALESCE(pp.retouche_champs, '[]'::jsonb)) c) AS "retoucheeChamps",
                """ + ETAT + """
                       AS etat
                  FROM correction_lot_fiche f
                  JOIN correction_lot l ON l.id = f.lot_id
                  LEFT JOIN personne_physique pp ON pp.cod_cliente = f.cod_cliente
                  LEFT JOIN users us ON us.user_id = pp.id_user
                  LEFT JOIN users ur ON ur.user_id = pp.retouche_par_user_id
                  LEFT JOIN correction_lot_motif_ecart me ON me.code = f.motif_ecart
                  LEFT JOIN\s""" + PV + """
                        pv ON pv.code = f.code_ps
                 WHERE (CAST(:lotId AS BIGINT) IS NULL OR f.lot_id = CAST(:lotId AS BIGINT))
                   AND (CAST(:codePs AS VARCHAR) IS NULL OR f.code_ps = CAST(:codePs AS VARCHAR))
                   AND (NOT CAST(:ouverts AS BOOLEAN) OR l.statut = 'EN_COURS')
                 ORDER BY l.date_import, f.code_ps, f.cod_cliente
                """).param("lotId", lotId).param("codePs", codePs).param("ouverts", lotsOuvertsSeulement)
                .query().listOfRows();
    }

    public Map<String, Object> fiche(Long ficheId) {
        return premier(jdbcClient.sql("""
                SELECT f.id, f.lot_id AS "lotId", f.cod_cliente AS "codCliente", f.etat_final AS "etatFinal",
                       l.agence_id AS "agenceId", l.statut AS "lotStatut"
                  FROM correction_lot_fiche f JOIN correction_lot l ON l.id = f.lot_id WHERE f.id = :id
                """).param("id", ficheId).query().listOfRows());
    }

    public int ecarter(Long ficheId, String motif, String commentaire, Long userId) {
        return jdbcClient.sql("""
                UPDATE correction_lot_fiche
                   SET etat_final = 'ECARTEE', date_fin = CURRENT_TIMESTAMP, motif_ecart = :m,
                       commentaire_ecart = :c, ecarte_par_user_id = :u
                 WHERE id = :id AND etat_final IS NULL
                """).param("m", motif).param("c", tronquer(commentaire, 300)).param("u", userId).param("id", ficheId).update();
    }

    /** Remplace les anomalies d'une fiche encore ouverte par celles que SAF montre reellement. */
    public int reglerAnomalies(Long ficheId, String anomalies, String observation) {
        return jdbcClient.sql("""
                UPDATE correction_lot_fiche SET anomalies = :a, observation = :o
                 WHERE id = :id AND etat_final IS NULL
                """).param("a", anomalies).param("o", tronquer(observation, 300)).param("id", ficheId).update();
    }

    /** La fiche d'un lot ouvert qui porte ce membre, avec l'auteur de sa correction : pour la regle des deux personnes. */
    public Map<String, Object> ficheOuverteDuMembre(String codCliente) {
        return premier(jdbcClient.sql("""
                SELECT f.id, pp.id_user AS "saisiParUserId", f.anomalies, f.reprise
                  FROM correction_lot_fiche f
                  JOIN correction_lot l ON l.id = f.lot_id AND l.statut = 'EN_COURS'
                  LEFT JOIN personne_physique pp ON pp.cod_cliente = f.cod_cliente
                 WHERE f.cod_cliente = :c AND f.etat_final IS NULL
                 LIMIT 1
                """).param("c", codCliente).query().listOfRows());
    }

    // ==================== Le suivi ====================

    /**
     * Une ligne par cle du niveau demande : DELEGATION (reseau), AGENCE (une delegation),
     * PS (une agence). Aux niveaux DELEGATION et AGENCE, la ligne part du referentiel : chaque
     * delegation, chaque agence qui a des points de service apparait, meme sans fiche (lot
     * termine, ou jamais importe). Le libelle de l'agence porte le DA qui a importe le dernier
     * lot, et le dernier lot lui-meme (date, statut, fin) pour le dire a l'ecran.
     *
     * @param fenetre jours : les lots termines importes depuis moins longtemps comptent encore
     */
    public List<Map<String, Object>> suivi(String niveau, Long delegationId, Long agenceId, boolean tous, int fenetre) {
        String sql = switch (niveau) {
            case "PS" -> "SELECT x.code_ps AS cle, MAX(pv.libele) AS libelle,\n" + COMPTES
                    + " FROM (" + FICHES + ") x LEFT JOIN " + PV + " pv ON pv.code = x.code_ps"
                    + " GROUP BY x.code_ps ORDER BY 2";
            case "AGENCE" -> """
                    SELECT CAST(r.id AS VARCHAR) AS cle, r.libele AS libelle,
                           (SELECT l2.importe_par_nom FROM correction_lot l2 WHERE l2.agence_id = r.id
                             ORDER BY l2.date_import DESC LIMIT 1) AS "importePar",
                           (SELECT MAX(l2.date_import) FROM correction_lot l2 WHERE l2.agence_id = r.id) AS "dernierImport",
                           (SELECT l2.statut FROM correction_lot l2 WHERE l2.agence_id = r.id
                             ORDER BY l2.date_import DESC LIMIT 1) AS "dernierLotStatut",
                           (SELECT l2.date_fin FROM correction_lot l2 WHERE l2.agence_id = r.id
                             ORDER BY l2.date_import DESC LIMIT 1) AS "dernierLotFin",
                    """ + COMPTES + """
                      FROM agence r
                      LEFT JOIN (""" + FICHES + """
                           ) x ON x.agence_id = r.id
                     WHERE r.delegation_id = CAST(:delegationId AS BIGINT)
                       AND EXISTS (SELECT 1 FROM pointvente p WHERE p.agence_id = r.id AND p.code IS NOT NULL)
                     GROUP BY r.id, r.libele ORDER BY r.libele
                    """;
            default -> """
                    SELECT CAST(r.id AS VARCHAR) AS cle, r.libele AS libelle,
                    """ + COMPTES + """
                      FROM delegation r
                      LEFT JOIN (""" + FICHES + """
                           ) x ON x.delegation_id = r.id
                     WHERE EXISTS (SELECT 1 FROM agence a JOIN pointvente p ON p.agence_id = a.id
                                    WHERE a.delegation_id = r.id AND p.code IS NOT NULL)
                     GROUP BY r.id, r.libele ORDER BY r.libele
                    """;
        };
        return jdbcClient.sql(sql)
                .param("delegationId", delegationId).param("agenceId", agenceId).param("tous", tous).param("fenetre", fenetre)
                .query().listOfRows();
    }

    /** Les points de service des lots ouverts ou il reste des fiches, du lot le plus ancien au plus recent. */
    public List<Map<String, Object>> pointsDeServiceAvecReste(Long delegationId, Long agenceId) {
        return jdbcClient.sql("""
                SELECT x.code_ps AS "codePs", MAX(pv.libele) AS "pointVente", MAX(a.libele) AS agence,
                       MAX(d.libele) AS delegation, x.lot_id AS "lotId", MIN(x.date_import) AS "dateImport",
                       (CURRENT_DATE - MIN(x.date_import)::date) AS "jours",
                       COUNT(*) AS "importees",
                       COUNT(*) FILTER (WHERE x.etat NOT IN ('VALIDEE', 'ECARTEE')) AS "restantes",
                       COUNT(*) FILTER (WHERE x.etat = 'VALIDEE' AND x.date_fin >= NOW() - INTERVAL '7 days') AS "validees7j",
                       (SELECT STRING_AGG(DISTINCT TRIM(COALESCE(u.first_name, '') || ' ' || COALESCE(u.last_name, '')), ', ')
                          FROM users u JOIN pointvente p ON p.id = u.pointvente_id
                          JOIN user_roles ur ON ur.user_id = u.user_id JOIN roles r ON r.role_id = ur.role_id
                         WHERE p.code = x.code_ps AND r.name IN ('AGENT_CREDIT', 'AGENT_CORRECTEUR')
                           AND COALESCE(u.enabled, FALSE)) AS agents
                  FROM (""" + FICHES + """
                       ) x
                  LEFT JOIN\s""" + PV + """
                        pv ON pv.code = x.code_ps
                  LEFT JOIN agence a ON a.id = x.agence_id
                  LEFT JOIN delegation d ON d.id = x.delegation_id
                 GROUP BY x.code_ps, x.lot_id
                HAVING COUNT(*) FILTER (WHERE x.etat NOT IN ('VALIDEE', 'ECARTEE')) > 0
                 ORDER BY MIN(x.date_import), COUNT(*) FILTER (WHERE x.etat NOT IN ('VALIDEE', 'ECARTEE')) DESC
                """).param("delegationId", delegationId).param("agenceId", agenceId).param("tous", false).param("fenetre", 0)
                .query().listOfRows();
    }

    /** Les agences du perimetre sans lot ouvert, et sans import depuis {@code jours} jours (ou jamais). */
    public List<Map<String, Object>> agencesSansImport(Long delegationId, Long agenceId, int jours) {
        return jdbcClient.sql("""
                SELECT a.id AS "agenceId", a.libele AS agence, d.libele AS delegation,
                       MAX(l.date_import) AS "dernierImport",
                       (CURRENT_DATE - MAX(l.date_import)::date) AS "joursDepuis"
                  FROM agence a
                  LEFT JOIN delegation d ON d.id = a.delegation_id
                  LEFT JOIN correction_lot l ON l.agence_id = a.id
                 WHERE (CAST(:delegationId AS BIGINT) IS NULL OR a.delegation_id = CAST(:delegationId AS BIGINT))
                   AND (CAST(:agenceId AS BIGINT) IS NULL OR a.id = CAST(:agenceId AS BIGINT))
                   AND EXISTS (SELECT 1 FROM pointvente p WHERE p.agence_id = a.id AND p.code IS NOT NULL)
                 GROUP BY a.id, a.libele, d.libele
                HAVING COUNT(*) FILTER (WHERE l.statut = 'EN_COURS') = 0
                   AND (MAX(l.date_import) IS NULL OR MAX(l.date_import) < NOW() - make_interval(days => CAST(:jours AS INTEGER)))
                 ORDER BY d.libele, a.libele
                """).param("delegationId", delegationId).param("agenceId", agenceId).param("jours", jours)
                .query().listOfRows();
    }

    /** Le stock ancien : corrections en attente ou rejetees qui ne viennent d'aucun lot ouvert. */
    public List<Map<String, Object>> horsLot(String niveau, Long delegationId, Long agenceId) {
        String cle, libelle, jointure;
        switch (niveau) {
            case "PS" -> {
                cle = "pv.code";
                libelle = "MAX(pv.libele)";
                jointure = "";
            }
            case "AGENCE" -> {
                cle = "CAST(pv.agence_id AS VARCHAR)";
                libelle = "MAX(a.libele)";
                jointure = " LEFT JOIN agence a ON a.id = pv.agence_id ";
            }
            default -> {
                cle = "CAST(pv.delegation_id AS VARCHAR)";
                libelle = "MAX(d.libele)";
                jointure = " LEFT JOIN delegation d ON d.id = pv.delegation_id ";
            }
        }
        return jdbcClient.sql("SELECT " + cle + " AS cle, " + libelle + """
                         AS libelle,
                       COUNT(*) FILTER (WHERE pp.correction_statut = 'EN_ATTENTE') AS "enAttente",
                       COUNT(*) FILTER (WHERE pp.correction_statut = 'REJETE') AS "rejetees",
                       ROUND(AVG(EXTRACT(EPOCH FROM (NOW() - COALESCE(pp.updated_at, pp.created_at))) / 86400)) AS "ageMoyen",
                       COUNT(*) FILTER (WHERE COALESCE(pp.updated_at, pp.created_at) < NOW() - INTERVAL '30 days') AS "plusDe30Jours"
                  FROM personne_physique pp
                  JOIN\s""" + PV + """
                        pv ON pv.code = pp.code_agence
                """ + jointure + """
                 WHERE pp.correction_statut IN ('EN_ATTENTE', 'REJETE')
                   AND (CAST(:delegationId AS BIGINT) IS NULL OR pv.delegation_id = CAST(:delegationId AS BIGINT))
                   AND (CAST(:agenceId AS BIGINT) IS NULL OR pv.agence_id = CAST(:agenceId AS BIGINT))
                   AND NOT EXISTS (SELECT 1 FROM correction_lot_fiche f JOIN correction_lot l ON l.id = f.lot_id
                                    WHERE f.cod_cliente = pp.cod_cliente AND l.statut = 'EN_COURS')
                 GROUP BY\s""" + cle + " ORDER BY 3 DESC")
                .param("delegationId", delegationId).param("agenceId", agenceId).query().listOfRows();
    }

    /**
     * Semaine par semaine sur douze semaines : les fiches restantes du perimetre, face a la
     * trajectoire qui terminerait chaque lot dans le delai (droite de l'import a import + delai).
     */
    public List<Map<String, Object>> evolution(Long delegationId, Long agenceId, int delaiJours) {
        return jdbcClient.sql("""
                WITH lots AS (
                    SELECT l.id, l.date_import, COUNT(f.id) AS nb
                      FROM correction_lot l JOIN correction_lot_fiche f ON f.lot_id = l.id
                     WHERE (CAST(:delegationId AS BIGINT) IS NULL OR l.delegation_id = CAST(:delegationId AS BIGINT))
                       AND (CAST(:agenceId AS BIGINT) IS NULL OR l.agence_id = CAST(:agenceId AS BIGINT))
                     GROUP BY l.id, l.date_import),
                jours AS (
                    SELECT (g.j + INTERVAL '1 day') AS fin, g.j::date AS jour
                      FROM generate_series(CURRENT_DATE - INTERVAL '77 days', CURRENT_DATE, INTERVAL '7 days') AS g(j))
                SELECT j.jour AS "jour",
                       (SELECT COUNT(*) FROM correction_lot_fiche f JOIN lots l ON l.id = f.lot_id
                         WHERE l.date_import < j.fin AND (f.date_fin IS NULL OR f.date_fin >= j.fin)) AS "restantes",
                       (SELECT COALESCE(ROUND(SUM(GREATEST(0, l.nb * (1 - EXTRACT(EPOCH FROM (j.fin - l.date_import)) / 86400.0 / CAST(:delai AS INTEGER))))), 0)
                          FROM lots l WHERE l.date_import < j.fin) AS "attendues"
                  FROM jours j ORDER BY j.jour
                """).param("delegationId", delegationId).param("agenceId", agenceId).param("delai", delaiJours)
                .query().listOfRows();
    }

    /**
     * Ce qui s'est fait chaque jour depuis quatorze jours : corrections saisies et fiches validees
     * dans SAF. La saisie est datee par la creation de la correction, ou par sa derniere
     * modification quand la fiche existait avant le lot (une reprise).
     */
    public List<Map<String, Object>> activiteParJour(Long delegationId, Long agenceId) {
        return jdbcClient.sql("""
                WITH jours AS (
                    SELECT g.j::date AS jour
                      FROM generate_series(CURRENT_DATE - INTERVAL '13 days', CURRENT_DATE, INTERVAL '1 day') AS g(j)),
                fiches AS (
                    SELECT f.etat_final, f.date_fin, l.date_import, pp.id AS pp_id, pp.created_at, pp.updated_at
                      FROM correction_lot_fiche f
                      JOIN correction_lot l ON l.id = f.lot_id
                      LEFT JOIN personne_physique pp ON pp.cod_cliente = f.cod_cliente
                     WHERE (CAST(:delegationId AS BIGINT) IS NULL OR l.delegation_id = CAST(:delegationId AS BIGINT))
                       AND (CAST(:agenceId AS BIGINT) IS NULL OR l.agence_id = CAST(:agenceId AS BIGINT)))
                SELECT j.jour AS "jour",
                       (SELECT COUNT(*) FROM fiches x
                         WHERE x.pp_id IS NOT NULL AND x.updated_at >= x.date_import
                           AND (CASE WHEN x.created_at >= x.date_import THEN x.created_at ELSE x.updated_at END)::date = j.jour) AS "saisies",
                       (SELECT COUNT(*) FROM fiches x
                         WHERE x.etat_final = 'VALIDEE' AND x.date_fin::date = j.jour) AS "validees"
                  FROM jours j ORDER BY j.jour
                """).param("delegationId", delegationId).param("agenceId", agenceId).query().listOfRows();
    }

    /** Les agents d'un point de service et ce qu'ils ont fait sur les lots ouverts. */
    public List<Map<String, Object>> activiteDesAgents(String codePs) {
        return jdbcClient.sql("""
                SELECT u.user_id AS "userId",
                       TRIM(COALESCE(u.first_name, '') || ' ' || COALESCE(u.last_name, '')) AS nom,
                       (SELECT COUNT(*) FROM correction_lot_fiche f JOIN correction_lot l ON l.id = f.lot_id AND l.statut = 'EN_COURS'
                          JOIN personne_physique pp ON pp.cod_cliente = f.cod_cliente
                         WHERE f.code_ps = :code AND pp.id_user = u.user_id AND pp.updated_at >= l.date_import) AS "saisies",
                       (SELECT COUNT(*) FROM correction_lot_fiche f JOIN correction_lot l ON l.id = f.lot_id AND l.statut = 'EN_COURS'
                         WHERE f.code_ps = :code AND f.valide_par_user_id = u.user_id) AS "validations",
                       (SELECT COUNT(*) FROM correction_lot_fiche f JOIN correction_lot l ON l.id = f.lot_id AND l.statut = 'EN_COURS'
                         WHERE f.code_ps = :code AND f.valide_par_user_id = u.user_id
                           AND f.date_fin >= NOW() - INTERVAL '7 days') AS "validations7j",
                       (SELECT COUNT(*) FROM correction_lot_fiche f JOIN correction_lot l ON l.id = f.lot_id AND l.statut = 'EN_COURS'
                          JOIN personne_physique pp ON pp.cod_cliente = f.cod_cliente
                         WHERE f.code_ps = :code AND pp.retouche_par_user_id = u.user_id
                           AND pp.retouche_le >= l.date_import) AS "retouches"
                  FROM users u
                  JOIN pointvente p ON p.id = u.pointvente_id
                 WHERE p.code = :code AND COALESCE(u.enabled, FALSE)
                   AND EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.role_id = ur.role_id
                                WHERE ur.user_id = u.user_id AND r.name IN ('AGENT_CREDIT', 'AGENT_CORRECTEUR'))
                 ORDER BY 2
                """).param("code", codePs).query().listOfRows();
    }

    // ==================== Les relances ====================

    public List<Map<String, Object>> lotsOuverts() {
        return jdbcClient.sql("""
                SELECT l.id, l.agence_id AS "agenceId", l.delegation_id AS "delegationId", a.libele AS agence,
                       d.libele AS delegation, l.importe_par_user_id AS "importeParUserId",
                       l.importe_par_nom AS "importeParNom", l.date_import AS "dateImport",
                       (CURRENT_DATE - l.date_import::date) AS "jours",
                       (SELECT COUNT(*) FROM correction_lot_fiche f WHERE f.lot_id = l.id) AS "importees",
                       (SELECT COUNT(*) FROM correction_lot_fiche f WHERE f.lot_id = l.id AND f.etat_final IS NOT NULL) AS "terminees"
                  FROM correction_lot l
                  LEFT JOIN agence a ON a.id = l.agence_id
                  LEFT JOIN delegation d ON d.id = l.delegation_id
                 WHERE l.statut = 'EN_COURS'
                 ORDER BY l.date_import
                """).query().listOfRows();
    }

    /** Vrai si le palier n'avait pas encore ete relance : l'enregistrement et le test en un seul geste. */
    public boolean marquerRelance(Long lotId, String palier) {
        return jdbcClient.sql("INSERT INTO correction_lot_relance (lot_id, palier) VALUES (:l, :p) ON CONFLICT DO NOTHING")
                .param("l", lotId).param("p", palier).update() > 0;
    }

    private static Map<String, Object> premier(List<Map<String, Object>> lignes) {
        return lignes.isEmpty() ? null : lignes.get(0);
    }

    private static String tronquer(String t, int max) {
        return t == null ? null : t.length() <= max ? t : t.substring(0, max);
    }
}
