package io.digiservices.ecreditservice.mobile.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Les indicateurs que le téléphone ne peut pas calculer seul : ce qu'était le portefeuille de
 * l'agent une semaine plus tôt, et la classe de confiance de ses membres.
 *
 * <p>Le portefeuille du jour, lui, se calcule sur le téléphone à partir de sa copie : ces
 * lectures ne servent que la comparaison et le sociétariat.</p>
 */
@Repository
@RequiredArgsConstructor
public class MobileIndicateursRepository {

    private final JdbcClient jdbcClient;

    /**
     * Le portefeuille de l'agent sur la photo de 08h40 la plus récente qui ait au moins sept
     * jours (et au plus quatorze : au-delà, ce n'est plus « la semaine précédente »).
     *
     * <p>{@code encours_retard} n'existe que depuis la V235 : une photo plus ancienne le porte
     * vide, et le PAJ de cette semaine-là reste alors inconnu plutôt que faux.</p>
     */
    public Optional<Map<String, Object>> semainePrecedente(Long agentUserId) {
        return jdbcClient.sql("""
                WITH j AS (
                    SELECT MAX(date_photo) AS d
                      FROM portefeuille_risque_photo
                     WHERE agent_user_id = :u
                       AND date_photo <= CURRENT_DATE - 7
                       AND date_photo >= CURRENT_DATE - 14)
                SELECT j.d AS "date",
                       SUM(p.nb_credits) AS "nbCredits",
                       SUM(p.encours) AS "encours",
                       SUM(p.nb_en_retard) AS "nbEnRetard",
                       CASE WHEN COUNT(p.encours_retard) = COUNT(*) THEN SUM(p.encours_retard) END AS "encoursRetard",
                       SUM(p.encours_par30) AS "encoursPar30",
                       SUM(p.nb_par30) AS "nbPar30",
                       SUM(p.encours_par90) AS "encoursPar90",
                       SUM(p.nb_par90) AS "nbPar90"
                  FROM portefeuille_risque_photo p
                  JOIN j ON p.date_photo = j.d
                 WHERE p.agent_user_id = :u
                 GROUP BY j.d
                """).param("u", agentUserId).query().listOfRows().stream().findFirst();
    }

    /**
     * La dernière classe de confiance de chaque membre des crédits affectés à l'agent, et celle
     * qu'il avait une semaine plus tôt. Le numéro de membre vient de l'affectation, à défaut du
     * dernier état SAF connu du crédit.
     */
    public List<Map<String, Object>> classesDesMembres(Long agentUserId) {
        return jdbcClient.sql("""
                WITH membres AS (
                    SELECT DISTINCT COALESCE(NULLIF(TRIM(a.cod_cliente), ''), p.cod_cliente) AS membre
                      FROM portefeuille_affectation a
                      LEFT JOIN portefeuille_credit_photo p
                        ON p.cod_agencia = a.cod_agencia AND p.num_credito = a.num_credito
                     WHERE a.actif AND a.agent_user_id = :u)
                SELECT m.membre AS "membre",
                       (SELECT s.classe FROM score_confiance_historique s
                         WHERE s.numero_membre = m.membre
                         ORDER BY s.date_calcul DESC, s.calcule_le DESC LIMIT 1) AS "classe",
                       (SELECT s.classe FROM score_confiance_historique s
                         WHERE s.numero_membre = m.membre AND s.date_calcul <= CURRENT_DATE - 7
                         ORDER BY s.date_calcul DESC, s.calcule_le DESC LIMIT 1) AS "classeAvant"
                  FROM membres m
                 WHERE m.membre IS NOT NULL
                """).param("u", agentUserId).query().listOfRows();
    }
}
