package io.digiservices.ecreditservice.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * Le score des directeurs d'agence sur les corrections (V239, 11/12/2026) : la photo du stock
 * d'anomalies par point de service SAF, les statistiques des lots par agence sur la periode, et
 * le score calcule chaque nuit.
 */
@Repository
@RequiredArgsConstructor
public class CorrectionScoreDaRepository {

    private final JdbcClient jdbcClient;

    // ==================== La photo du stock ====================

    /** Les codes SAF des points de service (un code = une ligne, voir {@link CorrectionLotRepository#PV}). */
    public List<Map<String, Object>> pointsDeService() {
        return jdbcClient.sql("SELECT pv.code, pv.libele, pv.agence_id AS \"agenceId\" FROM "
                + CorrectionLotRepository.PV + " pv ORDER BY pv.code").query().listOfRows();
    }

    public void enregistrerStock(LocalDate jour, String codePs, int nbMembres, int nbAnomalies, String detailJson,
                                 LocalDateTime dateCopie) {
        jdbcClient.sql("""
                INSERT INTO correction_stock_agence (jour, code_ps, nb_membres, nb_anomalies, detail, date_copie, releve_le)
                VALUES (:jour, :ps, :m, :a, CAST(:d AS JSONB), :c, CURRENT_TIMESTAMP)
                ON CONFLICT (jour, code_ps) DO UPDATE
                   SET nb_membres = EXCLUDED.nb_membres, nb_anomalies = EXCLUDED.nb_anomalies,
                       detail = EXCLUDED.detail, date_copie = EXCLUDED.date_copie, releve_le = CURRENT_TIMESTAMP
                """).param("jour", jour).param("ps", codePs).param("m", nbMembres).param("a", nbAnomalies)
                .param("d", detailJson).param("c", dateCopie).update();
    }

    /**
     * Un point de service que SAF n'a pas pu rendre reprend sa derniere photo, marquee
     * « reportee » : sans cela l'agence serait sous-comptee ce jour-la. Rien s'il n'en a jamais eu.
     */
    public int reporterDernierePhoto(LocalDate jour, String codePs) {
        return jdbcClient.sql("""
                INSERT INTO correction_stock_agence (jour, code_ps, nb_membres, nb_anomalies, detail, date_copie, releve_le)
                SELECT :jour, s.code_ps, s.nb_membres, s.nb_anomalies,
                       COALESCE(s.detail, '{}'::jsonb) || jsonb_build_object('_reporteDu', s.jour), s.date_copie, CURRENT_TIMESTAMP
                  FROM correction_stock_agence s
                 WHERE s.code_ps = :ps AND s.jour < :jour
                 ORDER BY s.jour DESC LIMIT 1
                ON CONFLICT (jour, code_ps) DO NOTHING
                """).param("jour", jour).param("ps", codePs).update();
    }

    /** Le nombre de points de service photographies ce jour-la. */
    public int pointsPhotographies(LocalDate jour) {
        return jdbcClient.sql("SELECT COUNT(*) FROM correction_stock_agence WHERE jour = :j")
                .param("j", jour).query(Integer.class).single();
    }

    /**
     * Par agence : le stock d'anomalies a la premiere photo de la periode (reference, ou la plus
     * ancienne photo si la periode n'en a pas) et a la derniere photo. Un point de service compte
     * pour l'agence de son code.
     */
    public List<Map<String, Object>> stockParAgence(LocalDate debut) {
        return jdbcClient.sql("""
                WITH photos AS (
                    SELECT s.jour, pv.agence_id, SUM(s.nb_anomalies) AS anomalies, SUM(s.nb_membres) AS membres
                      FROM correction_stock_agence s
                      JOIN """ + CorrectionLotRepository.PV + """
                           pv ON pv.code = s.code_ps
                     WHERE pv.agence_id IS NOT NULL
                     GROUP BY s.jour, pv.agence_id),
                ref AS (SELECT agence_id, COALESCE(MIN(jour) FILTER (WHERE jour >= :debut), MIN(jour)) AS jour
                          FROM photos GROUP BY agence_id),
                der AS (SELECT agence_id, MAX(jour) AS jour FROM photos GROUP BY agence_id)
                SELECT r.agence_id AS "agenceId", r.jour AS "stockJour", pr.anomalies AS "stockReference",
                       d.jour AS "stockActuelJour", pd.anomalies AS "stockActuel", pd.membres AS "membres"
                  FROM ref r
                  JOIN photos pr ON pr.agence_id = r.agence_id AND pr.jour = r.jour
                  JOIN der d ON d.agence_id = r.agence_id
                  JOIN photos pd ON pd.agence_id = d.agence_id AND pd.jour = d.jour
                """).param("debut", debut).query().listOfRows();
    }

    // ==================== Les lots de la periode ====================

    /**
     * Une ligne par agence qui a des points de service, avec ses lots importes depuis {@code debut} :
     * fiches importees et validees (un membre compte une fois), delai moyen import -> validation,
     * refusees a l'import, ecartees « deja conforme », fiches qui attendent le DA, lots et taille
     * mediane, et le nom du DA du dernier lot (toutes periodes).
     */
    public List<Map<String, Object>> statistiquesLots(LocalDate debut, int reactiviteJours) {
        return jdbcClient.sql("""
                SELECT a.id AS "agenceId", a.libele AS agence, a.delegation_id AS "delegationId", d.libele AS delegation,
                       (SELECT l2.importe_par_nom FROM correction_lot l2 WHERE l2.agence_id = a.id
                         ORDER BY l2.date_import DESC LIMIT 1) AS "daNom",
                       (SELECT COUNT(*) FROM correction_lot l WHERE l.agence_id = a.id AND l.date_import >= :debut) AS lots,
                       (SELECT COALESCE(SUM(l.nb_refusees), 0) FROM correction_lot l WHERE l.agence_id = a.id AND l.date_import >= :debut) AS "refuseesImport",
                       (SELECT PERCENTILE_CONT(0.5) WITHIN GROUP (ORDER BY l.nb_acceptees) FROM correction_lot l
                         WHERE l.agence_id = a.id AND l.date_import >= :debut) AS "tailleMediane",
                       x.*
                  FROM agence a
                  LEFT JOIN delegation d ON d.id = a.delegation_id
                  LEFT JOIN LATERAL (
                       SELECT COUNT(DISTINCT f.cod_cliente) AS importees,
                              COUNT(DISTINCT f.cod_cliente) FILTER (WHERE f.etat_final = 'VALIDEE') AS validees,
                              COUNT(*) FILTER (WHERE f.etat_final = 'ECARTEE' AND f.motif_ecart = 'DEJA_CONFORME') AS "dejaConformes",
                              AVG(EXTRACT(EPOCH FROM (f.date_fin - l.date_import)) / 86400) FILTER (WHERE f.etat_final = 'VALIDEE') AS "delaiPondere",
                              COUNT(*) FILTER (WHERE f.etat_final IS NULL AND l.statut = 'EN_COURS'
                                                 AND pp.correction_statut = 'EN_ATTENTE') AS "aValider",
                              COUNT(*) FILTER (WHERE f.etat_final IS NULL AND l.statut = 'EN_COURS'
                                                 AND pp.correction_statut = 'EN_ATTENTE'
                                                 AND COALESCE(pp.updated_at, pp.created_at) < NOW() - make_interval(days => :rj)) AS "aValiderAnciennes",
                              MAX(CURRENT_DATE - COALESCE(pp.updated_at, pp.created_at)::date)
                                  FILTER (WHERE f.etat_final IS NULL AND l.statut = 'EN_COURS'
                                            AND pp.correction_statut = 'EN_ATTENTE') AS "aValiderAgeMax",
                              COUNT(*) FILTER (WHERE f.etat_final = 'VALIDEE' AND f.date_fin >= NOW() - INTERVAL '7 days') AS "validees7j"
                         FROM correction_lot l
                         JOIN correction_lot_fiche f ON f.lot_id = l.id
                         LEFT JOIN personne_physique pp ON pp.cod_cliente = f.cod_cliente
                        WHERE l.agence_id = a.id AND l.date_import >= :debut) x ON TRUE
                 WHERE EXISTS (SELECT 1 FROM pointvente p WHERE p.agence_id = a.id AND p.code IS NOT NULL)
                 ORDER BY d.libele, a.libele
                """).param("debut", debut).param("rj", reactiviteJours).query().listOfRows();
    }

    // ==================== Le score ====================

    public void enregistrerScore(LocalDate jour, Map<String, Object> s) {
        jdbcClient.sql("""
                INSERT INTO correction_score_da (jour, agence_id, da_nom, periode_debut, stock_jour, stock_reference, stock_actuel,
                        importees, validees, refusees_import, deja_conformes, delai_pondere, a_valider, a_valider_anciennes,
                        a_valider_age_max, validees_7j, lots, taille_mediane, couverture_pct, assainissement_pct, reactivite_pct,
                        qualite_pct, signal_petits_lots, pts_assainissement, pts_couverture, pts_delai, pts_reactivite, pts_qualite,
                        score, classe, motif_non_note, calcule_le)
                VALUES (:jour, :agenceId, :daNom, :periodeDebut, :stockJour, :stockReference, :stockActuel,
                        :importees, :validees, :refuseesImport, :dejaConformes, :delaiPondere, :aValider, :aValiderAnciennes,
                        :aValiderAgeMax, :validees7j, :lots, :tailleMediane, :couverturePct, :assainissementPct, :reactivitePct,
                        :qualitePct, :signalPetitsLots, :ptsAssainissement, :ptsCouverture, :ptsDelai, :ptsReactivite, :ptsQualite,
                        :score, :classe, :motifNonNote, CURRENT_TIMESTAMP)
                ON CONFLICT (jour, agence_id) DO UPDATE SET
                        da_nom = EXCLUDED.da_nom, periode_debut = EXCLUDED.periode_debut, stock_jour = EXCLUDED.stock_jour,
                        stock_reference = EXCLUDED.stock_reference, stock_actuel = EXCLUDED.stock_actuel,
                        importees = EXCLUDED.importees, validees = EXCLUDED.validees, refusees_import = EXCLUDED.refusees_import,
                        deja_conformes = EXCLUDED.deja_conformes, delai_pondere = EXCLUDED.delai_pondere, a_valider = EXCLUDED.a_valider,
                        a_valider_anciennes = EXCLUDED.a_valider_anciennes, a_valider_age_max = EXCLUDED.a_valider_age_max,
                        validees_7j = EXCLUDED.validees_7j, lots = EXCLUDED.lots, taille_mediane = EXCLUDED.taille_mediane,
                        couverture_pct = EXCLUDED.couverture_pct, assainissement_pct = EXCLUDED.assainissement_pct,
                        reactivite_pct = EXCLUDED.reactivite_pct, qualite_pct = EXCLUDED.qualite_pct,
                        signal_petits_lots = EXCLUDED.signal_petits_lots, pts_assainissement = EXCLUDED.pts_assainissement,
                        pts_couverture = EXCLUDED.pts_couverture, pts_delai = EXCLUDED.pts_delai, pts_reactivite = EXCLUDED.pts_reactivite,
                        pts_qualite = EXCLUDED.pts_qualite, score = EXCLUDED.score, classe = EXCLUDED.classe,
                        motif_non_note = EXCLUDED.motif_non_note, calcule_le = CURRENT_TIMESTAMP
                """)
                .param("jour", jour).param("agenceId", s.get("agenceId")).param("daNom", s.get("daNom"))
                .param("periodeDebut", s.get("periodeDebut")).param("stockJour", s.get("stockJour"))
                .param("stockReference", s.get("stockReference")).param("stockActuel", s.get("stockActuel"))
                .param("importees", s.get("importees")).param("validees", s.get("validees"))
                .param("refuseesImport", s.get("refuseesImport")).param("dejaConformes", s.get("dejaConformes"))
                .param("delaiPondere", s.get("delaiPondere")).param("aValider", s.get("aValider"))
                .param("aValiderAnciennes", s.get("aValiderAnciennes")).param("aValiderAgeMax", s.get("aValiderAgeMax"))
                .param("validees7j", s.get("validees7j")).param("lots", s.get("lots")).param("tailleMediane", s.get("tailleMediane"))
                .param("couverturePct", s.get("couverturePct")).param("assainissementPct", s.get("assainissementPct"))
                .param("reactivitePct", s.get("reactivitePct")).param("qualitePct", s.get("qualitePct"))
                .param("signalPetitsLots", s.get("signalPetitsLots")).param("ptsAssainissement", s.get("ptsAssainissement"))
                .param("ptsCouverture", s.get("ptsCouverture")).param("ptsDelai", s.get("ptsDelai"))
                .param("ptsReactivite", s.get("ptsReactivite")).param("ptsQualite", s.get("ptsQualite"))
                .param("score", s.get("score")).param("classe", s.get("classe")).param("motifNonNote", s.get("motifNonNote"))
                .update();
    }

    /** Le dernier jour calcule, ou nul. */
    public LocalDate dernierJour() {
        return jdbcClient.sql("SELECT MAX(jour) FROM correction_score_da").query(LocalDate.class).optional().orElse(null);
    }

    /** Les scores du dernier calcul, dans le perimetre, du plus bas au plus haut (non notes en fin). */
    public List<Map<String, Object>> scores(Long delegationId, Long agenceId) {
        return jdbcClient.sql("""
                SELECT s.jour, s.agence_id AS "agenceId", a.libele AS agence, a.delegation_id AS "delegationId", d.libele AS delegation,
                       s.da_nom AS "daNom", s.periode_debut AS "periodeDebut", s.stock_jour AS "stockJour",
                       s.stock_reference AS "stockReference", s.stock_actuel AS "stockActuel",
                       s.importees, s.validees, s.refusees_import AS "refuseesImport", s.deja_conformes AS "dejaConformes",
                       s.delai_pondere AS "delaiPondere", s.a_valider AS "aValider", s.a_valider_anciennes AS "aValiderAnciennes",
                       s.a_valider_age_max AS "aValiderAgeMax", s.validees_7j AS "validees7j", s.lots, s.taille_mediane AS "tailleMediane",
                       s.couverture_pct AS "couverturePct", s.assainissement_pct AS "assainissementPct",
                       s.reactivite_pct AS "reactivitePct", s.qualite_pct AS "qualitePct", s.signal_petits_lots AS "signalPetitsLots",
                       s.pts_assainissement AS "ptsAssainissement", s.pts_couverture AS "ptsCouverture", s.pts_delai AS "ptsDelai",
                       s.pts_reactivite AS "ptsReactivite", s.pts_qualite AS "ptsQualite", s.score, s.classe,
                       s.motif_non_note AS "motifNonNote", s.calcule_le AS "calculeLe"
                  FROM correction_score_da s
                  JOIN agence a ON a.id = s.agence_id
                  LEFT JOIN delegation d ON d.id = a.delegation_id
                 WHERE s.jour = (SELECT MAX(jour) FROM correction_score_da)
                   AND (CAST(:delegationId AS BIGINT) IS NULL OR a.delegation_id = CAST(:delegationId AS BIGINT))
                   AND (CAST(:agenceId AS BIGINT) IS NULL OR a.id = CAST(:agenceId AS BIGINT))
                 ORDER BY s.score ASC NULLS LAST, a.libele
                """).param("delegationId", delegationId).param("agenceId", agenceId).query().listOfRows();
    }
}
