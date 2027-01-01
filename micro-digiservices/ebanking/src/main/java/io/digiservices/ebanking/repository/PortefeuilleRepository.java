package io.digiservices.ebanking.repository;

import io.digiservices.clients.portefeuille.AgenceSafDto;
import io.digiservices.clients.portefeuille.CreditMembreSafDto;
import io.digiservices.clients.portefeuille.EcheancePeriodeDto;
import io.digiservices.clients.portefeuille.EcheancesIndicateursDto;
import io.digiservices.clients.portefeuille.PortefeuilleCreditDto;
import io.digiservices.clients.portefeuille.PortefeuilleEcheanceDto;
import io.digiservices.clients.portefeuille.PortefeuilleIndicateursDto;
import io.digiservices.ebanking.exception.TertiaryUnavailableException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Suivi du portefeuille credits SAF (phase 1) : lecture seule de PR.PR_CREDITOS et
 * PR.PR_PLAN_PAGOS sur la datasource primary (BDCRG PROD), calculs a la date du jour.
 * Meme moteur de derivations que le module Encours BCRG (RegulatoryRepository).
 */
@Repository
@Slf4j
public class PortefeuilleRepository {

    private final NamedParameterJdbcTemplate primary;
    /** Meme source, delai de requete plus long : pour la photo du stock, lue point de service par point de service. */
    private final NamedParameterJdbcTemplate lent;
    public PortefeuilleRepository(@Qualifier("jdbcTemplate") JdbcTemplate jdbcTemplate) {
        this.primary = new NamedParameterJdbcTemplate(jdbcTemplate);
        JdbcTemplate patient = new JdbcTemplate(jdbcTemplate.getDataSource());
        patient.setQueryTimeout(110);
        this.lent = new NamedParameterJdbcTemplate(patient);
    }

    private static final String SQL_AGENCES = """
            SELECT ag.COD_AGENCIA, ag.DES_AGENCIA
            FROM CF.CF_AGENCIAS ag
            WHERE ag.COD_EMPRESA = '00000'
            ORDER BY ag.DES_AGENCIA
            """;

    // Base par credit actif de l'agence : credits non clotures a solde > 0,
    // avec les derivations du plan de paiement a la date du jour.
    private static final String CREDIT_BASE = """
            SELECT cr.COD_AGENCIA, ag.DES_AGENCIA, cr.NUM_CREDITO, cr.COD_CLIENTE,
                   c.NOM_CLIENTE, cr.TIP_CREDITO, tc.DES_TIP_CREDITO, cr.IND_ESTADO,
                   c.TEL_PRINCIPAL, c.TEL_SECUNDARIO, c.TEL_OTRO,
                   cr.COD_USUARIO, cr.COD_EJECUTIVO,
                   ug.NOM_USUARIO AS NOM_GESTIONNAIRE, ug.IND_ACTIVO AS ACT_GESTIONNAIRE,
                   cr.MON_CREDITO, cr.MON_SALDO, cr.MON_CUOTA, cr.CANT_CUOTAS,
                   cr.FEC_APERTURA, cr.FEC_VENCIMIENTO,
                   (SELECT MIN(pp.FEC_CUOTA) FROM PR.PR_PLAN_PAGOS pp
                     WHERE pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
                       AND pp.NUM_CREDITO = cr.NUM_CREDITO AND pp.NUM_CUOTA <> 0
                       AND pp.FEC_CANCELACION IS NULL AND pp.FEC_CUOTA >= :aujourdhui) AS PROCH_ECH,
                   (SELECT MIN(pp.FEC_CUOTA) FROM PR.PR_PLAN_PAGOS pp
                     WHERE pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
                       AND pp.NUM_CREDITO = cr.NUM_CREDITO AND pp.NUM_CUOTA <> 0
                       AND pp.FEC_CANCELACION IS NULL AND pp.FEC_CUOTA < :aujourdhui) AS DAT_PREM_IMP,
                   (SELECT SUM(pp.SAL_PRINCIPAL) FROM PR.PR_PLAN_PAGOS pp
                     WHERE pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
                       AND pp.NUM_CREDITO = cr.NUM_CREDITO AND pp.NUM_CUOTA <> 0
                       AND pp.FEC_CANCELACION IS NULL AND pp.FEC_CUOTA < :aujourdhui) AS MNT_CAP_IMP,
                   (SELECT SUM(pp.SAL_INT) FROM PR.PR_PLAN_PAGOS pp
                     WHERE pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
                       AND pp.NUM_CREDITO = cr.NUM_CREDITO AND pp.NUM_CUOTA <> 0
                       AND pp.FEC_CANCELACION IS NULL AND pp.FEC_CUOTA < :aujourdhui) AS MNT_INT_IMP,
                   (SELECT COUNT(*) FROM PR.PR_PLAN_PAGOS pp
                     WHERE pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
                       AND pp.NUM_CREDITO = cr.NUM_CREDITO AND pp.NUM_CUOTA <> 0
                       AND pp.FEC_CANCELACION IS NOT NULL) AS NB_PAYEES,
                   (SELECT COUNT(*) FROM PR.PR_PLAN_PAGOS pp
                     WHERE pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
                       AND pp.NUM_CREDITO = cr.NUM_CREDITO AND pp.NUM_CUOTA <> 0
                       AND pp.FEC_CANCELACION IS NULL AND pp.FEC_CUOTA < :aujourdhui) AS NB_IMPAYEES,
                   (SELECT COUNT(*) FROM PR.PR_PLAN_PAGOS pp
                     WHERE pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
                       AND pp.NUM_CREDITO = cr.NUM_CREDITO AND pp.NUM_CUOTA <> 0
                       AND pp.FEC_CUOTA >= :aujourdhui) AS NB_RESTANTES
            FROM PR.PR_CREDITOS cr
            INNER JOIN CL.CL_CLIENTES c
                ON cr.COD_EMPRESA = c.COD_EMPRESA AND cr.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN PR.PR_TIPO_CREDITO tc
                ON cr.COD_EMPRESA = tc.COD_EMPRESA AND cr.TIP_CREDITO = tc.TIP_CREDITO
            LEFT JOIN CF.CF_AGENCIAS ag
                ON cr.COD_EMPRESA = ag.COD_EMPRESA AND cr.COD_AGENCIA = ag.COD_AGENCIA
            LEFT JOIN SG.SG_USUARIOS ug
                ON ug.COD_EMPRESA = cr.COD_EMPRESA AND ug.COD_AGENCIA = cr.COD_AGENCIA
               AND ug.COD_USUARIO = cr.COD_EJECUTIVO
            WHERE cr.COD_AGENCIA = :codAgencia
              AND cr.IND_ESTADO NOT IN ('C', 'T', 'X')
              AND cr.MON_SALDO > 0
              AND (:recherche IS NULL
                   OR c.NOM_CLIENTE LIKE :recherche
                   OR cr.COD_CLIENTE LIKE :recherche
                   OR CAST(cr.NUM_CREDITO AS VARCHAR(20)) LIKE :recherche)
            """;

    // Les retards d'abord (plus ancien en tete), puis les credits sains par numero.
    // Tranche de retard (PAR 30/60/90/120/+120) : bornes traduites en dates sur la
    // plus ancienne echeance impayee (jours >= min <=> DAT_PREM_IMP <= aujourdhui - min).
    private static final String FILTRE_RETARD = """
            WHERE (:seulementRetard = 0 OR t.DAT_PREM_IMP IS NOT NULL)
              AND (:dateRetardMax IS NULL OR (t.DAT_PREM_IMP IS NOT NULL AND t.DAT_PREM_IMP <= :dateRetardMax))
              AND (:dateRetardMin IS NULL OR (t.DAT_PREM_IMP IS NOT NULL AND t.DAT_PREM_IMP >= :dateRetardMin))
            """;

    private static final String SQL_FIND_CREDITS = "SELECT * FROM (" + CREDIT_BASE + """
            ) t
            """ + FILTRE_RETARD + """
            ORDER BY CASE WHEN t.DAT_PREM_IMP IS NULL THEN 1 ELSE 0 END, t.DAT_PREM_IMP, t.NUM_CREDITO
            OFFSET :offset ROWS FETCH NEXT :size ROWS ONLY
            """;

    // Tous les credits vivants du point de service, sans filtre ni pagination : sert a
    // l'affectation aux agents (V159), qui rapproche la liste SAF des affectations digi.
    private static final String SQL_TOUS_CREDITS = "SELECT * FROM (" + CREDIT_BASE + """
            ) t
            ORDER BY CASE WHEN t.DAT_PREM_IMP IS NULL THEN 1 ELSE 0 END, t.DAT_PREM_IMP, t.NUM_CREDITO
            """;

    private static final String SQL_COUNT_CREDITS = "SELECT COUNT(*) FROM (" + CREDIT_BASE + """
            ) t
            """ + FILTRE_RETARD;

    private static final String SQL_INDICATEURS = "SELECT COUNT(*) AS NB, " + """
                   COALESCE(SUM(t.MON_SALDO), 0) AS ENCOURS,
                   SUM(CASE WHEN t.DAT_PREM_IMP IS NOT NULL THEN 1 ELSE 0 END) AS NB_RETARD,
                   COALESCE(SUM(COALESCE(t.MNT_CAP_IMP, 0) + COALESCE(t.MNT_INT_IMP, 0)), 0) AS IMPAYE,
                   COALESCE(SUM(CASE WHEN t.DAT_PREM_IMP <= :date30 THEN t.MON_SALDO ELSE 0 END), 0) AS ENCOURS_PAR30,
                   COALESCE(SUM(CASE WHEN t.DAT_PREM_IMP <= :date90 THEN t.MON_SALDO ELSE 0 END), 0) AS ENCOURS_PAR90
            FROM ("""
            // Le saut de ligne n'est pas decoratif : FILTRE_RETARD commence par WHERE, et sans
            // separateur la requete sortait « ) tWHERE (...) ». SQL Server lisait alors un alias
            // nomme « tWHERE » et refusait la suite — les indicateurs du portefeuille repondaient
            // 500 depuis le 04/09/2026. Les deux autres requetes qui reutilisent ce filtre passent
            // par un bloc de texte qui garde son saut de ligne, et n'ont jamais eu le probleme.
            + CREDIT_BASE + ") t\n" + FILTRE_RETARD;

    private static final String SQL_ECHEANCIER = """
            SELECT pp.NUM_CUOTA, pp.FEC_CUOTA, pp.MON_CUOTA, pp.MON_INT,
                   pp.SAL_PRINCIPAL, pp.SAL_INT, pp.FEC_CANCELACION
            FROM PR.PR_PLAN_PAGOS pp
            WHERE pp.COD_AGENCIA = :codAgencia AND pp.NUM_CREDITO = :numCredito
              AND pp.NUM_CUOTA <> 0
            ORDER BY pp.NUM_CUOTA
            """;

    // ==================== Alertes (phase 3) : balayages reseau ====================

    // Sous-requete commune : par credit, plus ancienne echeance echue impayee + montants impayes
    private static final String IMPAYES_PAR_CREDIT = """
            (SELECT pp.COD_EMPRESA, pp.COD_AGENCIA, pp.NUM_CREDITO,
                    MIN(pp.FEC_CUOTA) AS PREM_IMP,
                    SUM(pp.SAL_PRINCIPAL) AS CAP_IMP, SUM(pp.SAL_INT) AS INT_IMP
             FROM PR.PR_PLAN_PAGOS pp
             WHERE pp.NUM_CUOTA <> 0 AND pp.FEC_CANCELACION IS NULL AND pp.FEC_CUOTA < :aujourdhui
             GROUP BY pp.COD_EMPRESA, pp.COD_AGENCIA, pp.NUM_CREDITO) t
            """;

    private static final String SQL_ECHEANCES_AVENIR = """
            SELECT cr.COD_AGENCIA, ag.DES_AGENCIA, cr.NUM_CREDITO, cr.COD_CLIENTE,
                   c.NOM_CLIENTE, pp.FEC_CUOTA, pp.MON_CUOTA,
                   c.TEL_PRINCIPAL, c.TEL_SECUNDARIO, c.TEL_OTRO
            FROM PR.PR_PLAN_PAGOS pp
            INNER JOIN PR.PR_CREDITOS cr
                ON pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
               AND pp.NUM_CREDITO = cr.NUM_CREDITO
            INNER JOIN CL.CL_CLIENTES c
                ON cr.COD_EMPRESA = c.COD_EMPRESA AND cr.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                ON cr.COD_EMPRESA = ag.COD_EMPRESA AND cr.COD_AGENCIA = ag.COD_AGENCIA
            WHERE pp.NUM_CUOTA <> 0 AND pp.FEC_CANCELACION IS NULL AND pp.FEC_CUOTA = :dateCible
              AND cr.IND_ESTADO NOT IN ('C', 'T', 'X') AND cr.MON_SALDO > 0
            ORDER BY cr.COD_AGENCIA, c.NOM_CLIENTE
            """;

    private static final String SQL_NOUVEAUX_IMPAYES = "SELECT cr.COD_AGENCIA, ag.DES_AGENCIA, " + """
                   cr.NUM_CREDITO, cr.COD_CLIENTE, c.NOM_CLIENTE, t.PREM_IMP, cr.MON_SALDO,
                   COALESCE(t.CAP_IMP, 0) + COALESCE(t.INT_IMP, 0) AS MNT_IMP,
                   c.TEL_PRINCIPAL, c.TEL_SECUNDARIO, c.TEL_OTRO
            FROM """ + IMPAYES_PAR_CREDIT + """
            INNER JOIN PR.PR_CREDITOS cr
                ON t.COD_EMPRESA = cr.COD_EMPRESA AND t.COD_AGENCIA = cr.COD_AGENCIA
               AND t.NUM_CREDITO = cr.NUM_CREDITO
            INNER JOIN CL.CL_CLIENTES c
                ON cr.COD_EMPRESA = c.COD_EMPRESA AND cr.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                ON cr.COD_EMPRESA = ag.COD_EMPRESA AND cr.COD_AGENCIA = ag.COD_AGENCIA
            WHERE t.PREM_IMP >= :depuis
              AND cr.IND_ESTADO NOT IN ('C', 'T', 'X') AND cr.MON_SALDO > 0
            ORDER BY cr.COD_AGENCIA, t.PREM_IMP
            """;

    // Predicats de categorie, derives UNE seule fois de CategorieCredit pour que la regle
    // appliquee ligne a ligne par ecreditservice et celle agregee ici ne puissent pas diverger.
    private static final String EST_EN_COURS = "(cr.IND_ESTADO IS NULL OR cr.IND_ESTADO NOT IN ("
            + io.digiservices.clients.portefeuille.CategorieCredit.codesNonAffectablesSql() + "))";
    private static final String EST_CONTENTIEUX = "cr.IND_ESTADO IN ("
            + io.digiservices.clients.portefeuille.CategorieCredit.CONTENTIEUX.codesSql() + ")";
    private static final String EST_APURE = "cr.IND_ESTADO IN ("
            + io.digiservices.clients.portefeuille.CategorieCredit.APURE.codesSql() + ")";

    /**
     * Synthese reseau par agence. Depuis le 2026-10-07 les indicateurs de charge ne portent que
     * sur les credits EN COURS, seuls affectables a un agent ; les credits au contentieux et les
     * credits apures sont denombres a part. Melanger les trois faussait le taux d'affectation
     * d'environ un tiers et pouvait afficher un encours PAR90 superieur a l'encours lui-meme.
     */
    private static final String SQL_INDICATEURS_RESEAU = "SELECT cr.COD_AGENCIA, ag.DES_AGENCIA, "
            + "SUM(CASE WHEN " + EST_EN_COURS + " THEN 1 ELSE 0 END) AS NB, "
            + "COALESCE(SUM(CASE WHEN " + EST_EN_COURS + " THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS, "
            + "SUM(CASE WHEN " + EST_EN_COURS + " AND t.PREM_IMP IS NOT NULL THEN 1 ELSE 0 END) AS NB_RETARD, "
            + "COALESCE(SUM(CASE WHEN " + EST_EN_COURS + " THEN COALESCE(t.CAP_IMP, 0) + COALESCE(t.INT_IMP, 0) ELSE 0 END), 0) AS IMPAYE, "
            + "SUM(CASE WHEN " + EST_CONTENTIEUX + " THEN 1 ELSE 0 END) AS NB_CONTENTIEUX, "
            + "COALESCE(SUM(CASE WHEN " + EST_CONTENTIEUX + " THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_CONTENTIEUX, "
            + "SUM(CASE WHEN " + EST_APURE + " THEN 1 ELSE 0 END) AS NB_APURE, "
            + "COALESCE(SUM(CASE WHEN " + EST_APURE + " THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_APURE, "
            + "COALESCE(SUM(CASE WHEN t.PREM_IMP <= :date30 AND " + EST_EN_COURS
            + " THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_PAR30, "
            + "COALESCE(SUM(CASE WHEN t.PREM_IMP <= :date90 AND " + EST_EN_COURS
            + " THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_PAR90 " + """
            FROM PR.PR_CREDITOS cr
            LEFT JOIN """ + IMPAYES_PAR_CREDIT + """
                ON t.COD_EMPRESA = cr.COD_EMPRESA AND t.COD_AGENCIA = cr.COD_AGENCIA
               AND t.NUM_CREDITO = cr.NUM_CREDITO
            LEFT JOIN CF.CF_AGENCIAS ag
                ON cr.COD_EMPRESA = ag.COD_EMPRESA AND cr.COD_AGENCIA = ag.COD_AGENCIA
            WHERE cr.IND_ESTADO NOT IN ('C', 'T', 'X') AND cr.MON_SALDO > 0
            GROUP BY cr.COD_AGENCIA, ag.DES_AGENCIA
            ORDER BY cr.COD_AGENCIA
            """;

    /**
     * Synthese reseau par agence ET par type de credit, credits EN COURS seulement (portefeuille
     * a risque, lot 2). Une seule requete pour les 185 points de service, comme la synthese PAR ;
     * la ventilation par agence, delegation et famille se fait ensuite cote digi.
     */
    private static final String SQL_INDICATEURS_RESEAU_PRODUIT = "SELECT cr.COD_AGENCIA, ag.DES_AGENCIA, "
            + "cr.TIP_CREDITO, MAX(tc.DES_TIP_CREDITO) AS DES_TIP_CREDITO, "
            + "COUNT(*) AS NB, "
            + "COALESCE(SUM(cr.MON_SALDO), 0) AS ENCOURS, "
            + "SUM(CASE WHEN t.PREM_IMP IS NOT NULL THEN 1 ELSE 0 END) AS NB_RETARD, "
            + "COALESCE(SUM(COALESCE(t.CAP_IMP, 0) + COALESCE(t.INT_IMP, 0)), 0) AS IMPAYE, "
            + "COALESCE(SUM(CASE WHEN t.PREM_IMP <= :date30 THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_PAR30, "
            + "SUM(CASE WHEN t.PREM_IMP <= :date30 THEN 1 ELSE 0 END) AS NB_PAR30, "
            + "COALESCE(SUM(CASE WHEN t.PREM_IMP <= :date90 THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_PAR90, "
            + "SUM(CASE WHEN t.PREM_IMP <= :date90 THEN 1 ELSE 0 END) AS NB_PAR90, "
            + "COALESCE(SUM(CASE WHEN t.PREM_IMP <= :date60 THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_PAR60, "
            + "SUM(CASE WHEN t.PREM_IMP <= :date60 THEN 1 ELSE 0 END) AS NB_PAR60, "
            + "COALESCE(SUM(CASE WHEN t.PREM_IMP <= :date120 THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_PAR120, "
            + "SUM(CASE WHEN t.PREM_IMP <= :date120 THEN 1 ELSE 0 END) AS NB_PAR120, "
            // Encours de TOUS les credits en retard (des le premier jour) : c'est lui qui isole le
            // portefeuille a jour, et la difference avec le PAR 30 donne la tranche 1 a 29 jours.
            + "COALESCE(SUM(CASE WHEN t.PREM_IMP IS NOT NULL THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_RETARD, "
            + "COALESCE(SUM(CASE WHEN t.PREM_IMP <= :date180 THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_PAR180, "
            + "SUM(CASE WHEN t.PREM_IMP <= :date180 THEN 1 ELSE 0 END) AS NB_PAR180, "
            + "COALESCE(SUM(CASE WHEN t.PREM_IMP <= :date712 THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS_PAR712, "
            + "SUM(CASE WHEN t.PREM_IMP <= :date712 THEN 1 ELSE 0 END) AS NB_PAR712 " + """
            FROM PR.PR_CREDITOS cr
            LEFT JOIN """ + IMPAYES_PAR_CREDIT + """
                ON t.COD_EMPRESA = cr.COD_EMPRESA AND t.COD_AGENCIA = cr.COD_AGENCIA
               AND t.NUM_CREDITO = cr.NUM_CREDITO
            LEFT JOIN PR.PR_TIPO_CREDITO tc
                ON cr.COD_EMPRESA = tc.COD_EMPRESA AND cr.TIP_CREDITO = tc.TIP_CREDITO
            LEFT JOIN CF.CF_AGENCIAS ag
                ON cr.COD_EMPRESA = ag.COD_EMPRESA AND cr.COD_AGENCIA = ag.COD_AGENCIA
            WHERE cr.IND_ESTADO NOT IN ('C', 'T', 'X') AND cr.MON_SALDO > 0
              AND """ + EST_EN_COURS + """
            GROUP BY cr.COD_AGENCIA, ag.DES_AGENCIA, cr.TIP_CREDITO
            ORDER BY cr.COD_AGENCIA, cr.TIP_CREDITO
            """;

    /**
     * Controles SAF du rapport mensuel des indicateurs (V167) : par point de service, l'encours,
     * les impayes et le capital en retard a la date de lecture, et les octrois du mois demande.
     * Une seule requete pour tout le reseau, comme la synthese PAR.
     */
    private static final String SQL_CONTROLES_MENSUELS = "SELECT cr.COD_AGENCIA, "
            + "COALESCE(SUM(CASE WHEN " + EST_EN_COURS + " AND cr.MON_SALDO > 0 THEN cr.MON_SALDO ELSE 0 END), 0) AS ENCOURS, "
            + "COALESCE(SUM(CASE WHEN " + EST_EN_COURS + " AND cr.MON_SALDO > 0 "
            + "THEN COALESCE(t.CAP_IMP, 0) + COALESCE(t.INT_IMP, 0) ELSE 0 END), 0) AS RETARDS, "
            + "COALESCE(SUM(CASE WHEN " + EST_EN_COURS + " AND cr.MON_SALDO > 0 AND t.PREM_IMP IS NOT NULL "
            + "THEN cr.MON_SALDO ELSE 0 END), 0) AS CAPITAL_RETARD, "
            + "SUM(CASE WHEN cr.FEC_APERTURA >= :debut AND cr.FEC_APERTURA < :fin THEN 1 ELSE 0 END) AS NB_OCTROIS, "
            + "COALESCE(SUM(CASE WHEN cr.FEC_APERTURA >= :debut AND cr.FEC_APERTURA < :fin "
            + "THEN cr.MON_CREDITO ELSE 0 END), 0) AS OCTROIS " + """
            FROM PR.PR_CREDITOS cr
            LEFT JOIN """ + IMPAYES_PAR_CREDIT + """
                ON t.COD_EMPRESA = cr.COD_EMPRESA AND t.COD_AGENCIA = cr.COD_AGENCIA
               AND t.NUM_CREDITO = cr.NUM_CREDITO
            WHERE cr.IND_ESTADO IS NULL OR cr.IND_ESTADO <> 'X'
            GROUP BY cr.COD_AGENCIA
            ORDER BY cr.COD_AGENCIA
            """;

    /** Controles du rapport mensuel pour tout le reseau (V167). */
    public List<io.digiservices.clients.portefeuille.ControleMensuelDto> controlesMensuels(int annee, int mois) {
        LocalDate aujourdhui = LocalDate.now();
        LocalDate debut = LocalDate.of(annee, mois, 1);
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("aujourdhui", java.sql.Date.valueOf(aujourdhui))
                .addValue("debut", java.sql.Date.valueOf(debut))
                .addValue("fin", java.sql.Date.valueOf(debut.plusMonths(1)));
        return execute("portefeuille.controlesMensuels", () -> primary.query(SQL_CONTROLES_MENSUELS, p,
                (rs, n) -> new io.digiservices.clients.portefeuille.ControleMensuelDto(
                        str(rs, "COD_AGENCIA"), rs.getBigDecimal("ENCOURS"), rs.getBigDecimal("RETARDS"),
                        rs.getBigDecimal("CAPITAL_RETARD"), rs.getLong("NB_OCTROIS"), rs.getBigDecimal("OCTROIS"),
                        aujourdhui)));
    }

    private static final String SQL_CREDITS_NEGATIFS = """
            SELECT cr.COD_AGENCIA, ag.DES_AGENCIA, cr.NUM_CREDITO, cr.COD_CLIENTE, c.NOM_CLIENTE,
                   cr.TIP_CREDITO, cr.MON_CREDITO, cr.MON_SALDO, cr.FEC_APERTURA, cr.FEC_VENCIMIENTO,
                   cr.IND_ESTADO, cr.COD_EJECUTIVO,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = cr.COD_EMPRESA
                       AND u.COD_USUARIO = cr.COD_EJECUTIVO) AS NOM_EJECUTIVO
            FROM PR.PR_CREDITOS cr
            LEFT JOIN CL.CL_CLIENTES c
                ON c.COD_EMPRESA = cr.COD_EMPRESA AND c.COD_CLIENTE = cr.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = cr.COD_EMPRESA AND ag.COD_AGENCIA = cr.COD_AGENCIA
            WHERE cr.MON_SALDO < 0
            ORDER BY cr.MON_SALDO ASC
            """;

    /**
     * Credits a solde negatif, lus dans la base de PRODUCTION (V177). La cible est forcee ici
     * plutot que confiee a la liste des chemins : la surveillance tourne sans requete HTTP, et
     * une lecture de la sauvegarde ne verrait pas l'imputation de ce matin.
     */
    public List<io.digiservices.clients.portefeuille.CreditNegatifDto> findCreditsNegatifs() {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            return execute("portefeuille.creditsNegatifs", () -> primary.query(SQL_CREDITS_NEGATIFS,
                    new MapSqlParameterSource(),
                    (rs, n) -> new io.digiservices.clients.portefeuille.CreditNegatifDto(
                            str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"), rs.getLong("NUM_CREDITO"),
                            str(rs, "COD_CLIENTE"), str(rs, "NOM_CLIENTE"),
                            entier(rs, "TIP_CREDITO"),
                            rs.getBigDecimal("MON_CREDITO"), rs.getBigDecimal("MON_SALDO"),
                            dt(rs, "FEC_APERTURA"), dt(rs, "FEC_VENCIMIENTO"),
                            str(rs, "IND_ESTADO"), str(rs, "COD_EJECUTIVO"),
                            str(rs, "NOM_EJECUTIVO"))));
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    private static final String SQL_MEMBRE = """
            SELECT c.COD_CLIENTE, c.NOM_CLIENTE, c.COD_AGENCIA, a.DES_AGENCIA,
                   c.IND_PERSONA, c.CAT_CLIENTE, c.FEC_INGRESO, c.TEL_PRINCIPAL
            FROM CL.CL_CLIENTES c
            LEFT JOIN CF.CF_AGENCIAS a ON a.COD_AGENCIA = c.COD_AGENCIA AND a.COD_EMPRESA = c.COD_EMPRESA
            WHERE c.COD_CLIENTE = :codCliente
            """;

    /**
     * Un client par son numero de membre, lu dans la base de PRODUCTION et non dans la
     * sauvegarde : un client ouvert ce matin n'existe que la. Vide si le numero est inconnu.
     */
    public java.util.Optional<io.digiservices.clients.portefeuille.MembreSafDto> findMembre(String codCliente) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            List<io.digiservices.clients.portefeuille.MembreSafDto> lignes = execute("portefeuille.membre",
                    () -> primary.query(SQL_MEMBRE,
                            new MapSqlParameterSource("codCliente", codCliente),
                            (rs, n) -> new io.digiservices.clients.portefeuille.MembreSafDto(
                                    str(rs, "COD_CLIENTE"), str(rs, "NOM_CLIENTE"),
                                    str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"),
                                    str(rs, "IND_PERSONA"), str(rs, "CAT_CLIENTE"),
                                    dt(rs, "FEC_INGRESO"), str(rs, "TEL_PRINCIPAL"))));
            return lignes.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(lignes.get(0));
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /**
     * L'etat d'un credit a l'instant, dans la base de PRODUCTION : la preuve qu'un credit negatif
     * pris en charge a bien ete regularise, ou qu'il ne l'est pas encore.
     */
    public java.util.Optional<io.digiservices.clients.portefeuille.CreditEtatDto> findEtatCredit(String codAgencia, Long numCredito) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            List<io.digiservices.clients.portefeuille.CreditEtatDto> lignes = execute("portefeuille.etatCredit",
                    () -> primary.query("""
                            SELECT COD_AGENCIA, NUM_CREDITO, MON_SALDO, IND_ESTADO
                            FROM PR.PR_CREDITOS
                            WHERE COD_AGENCIA = :codAgencia AND NUM_CREDITO = :numCredito
                            """,
                            new MapSqlParameterSource("codAgencia", codAgencia).addValue("numCredito", numCredito),
                            (rs, n) -> new io.digiservices.clients.portefeuille.CreditEtatDto(
                                    str(rs, "COD_AGENCIA"), rs.getLong("NUM_CREDITO"),
                                    rs.getBigDecimal("MON_SALDO"), str(rs, "IND_ESTADO"))));
            return lignes.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(lignes.get(0));
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /** Echeances non payees tombant exactement a J+joursAvant (credits actifs). */
    public List<io.digiservices.clients.portefeuille.EcheanceAvenirDto> findEcheancesAvenir(int joursAvant) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("dateCible", java.sql.Date.valueOf(LocalDate.now().plusDays(joursAvant)));
        return execute("portefeuille.echeancesAvenir", () -> primary.query(SQL_ECHEANCES_AVENIR, p,
                (rs, n) -> new io.digiservices.clients.portefeuille.EcheanceAvenirDto(
                        str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"), rs.getLong("NUM_CREDITO"),
                        str(rs, "COD_CLIENTE"), str(rs, "NOM_CLIENTE"),
                        dt(rs, "FEC_CUOTA"), rs.getBigDecimal("MON_CUOTA"),
                        tel(rs, "TEL_PRINCIPAL"), tel(rs, "TEL_SECUNDARIO"), tel(rs, "TEL_OTRO"))));
    }

    /** Credits dont la premiere echeance impayee est tombee dans les depuisJours derniers jours. */
    public List<io.digiservices.clients.portefeuille.NouvelImpayeDto> findNouveauxImpayes(int depuisJours) {
        LocalDate aujourdhui = LocalDate.now();
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("aujourdhui", java.sql.Date.valueOf(aujourdhui))
                .addValue("depuis", java.sql.Date.valueOf(aujourdhui.minusDays(depuisJours)));
        return execute("portefeuille.nouveauxImpayes", () -> primary.query(SQL_NOUVEAUX_IMPAYES, p,
                (rs, n) -> new io.digiservices.clients.portefeuille.NouvelImpayeDto(
                        str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"), rs.getLong("NUM_CREDITO"),
                        str(rs, "COD_CLIENTE"), str(rs, "NOM_CLIENTE"),
                        dt(rs, "PREM_IMP"), rs.getBigDecimal("MON_SALDO"), rs.getBigDecimal("MNT_IMP"),
                        tel(rs, "TEL_PRINCIPAL"), tel(rs, "TEL_SECUNDARIO"), tel(rs, "TEL_OTRO"))));
    }

    /** Indicateurs de tout le reseau, agreges par agence SAF (une seule requete). */
    public List<io.digiservices.clients.portefeuille.IndicateursAgenceDto> indicateursReseau() {
        LocalDate aujourdhui = LocalDate.now();
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("aujourdhui", java.sql.Date.valueOf(aujourdhui))
                .addValue("date30", java.sql.Date.valueOf(aujourdhui.minusDays(30)))
                .addValue("date90", java.sql.Date.valueOf(aujourdhui.minusDays(90)));
        return execute("portefeuille.indicateursReseau", () -> primary.query(SQL_INDICATEURS_RESEAU, p,
                (rs, n) -> new io.digiservices.clients.portefeuille.IndicateursAgenceDto(
                        str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"), rs.getLong("NB"),
                        rs.getBigDecimal("ENCOURS"), rs.getLong("NB_RETARD"), rs.getBigDecimal("IMPAYE"),
                        rs.getBigDecimal("ENCOURS_PAR30"), rs.getBigDecimal("ENCOURS_PAR90"),
                        rs.getLong("NB_CONTENTIEUX"), rs.getBigDecimal("ENCOURS_CONTENTIEUX"),
                        rs.getLong("NB_APURE"), rs.getBigDecimal("ENCOURS_APURE"))));
    }

    /** Indicateurs de tout le reseau par agence SAF et par type de credit, credits en cours (une requete). */
    public List<io.digiservices.clients.portefeuille.IndicateursProduitAgenceDto> indicateursReseauParProduit() {
        LocalDate aujourdhui = LocalDate.now();
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("aujourdhui", java.sql.Date.valueOf(aujourdhui))
                .addValue("date30", java.sql.Date.valueOf(aujourdhui.minusDays(30)))
                .addValue("date90", java.sql.Date.valueOf(aujourdhui.minusDays(90)))
                .addValue("date60", java.sql.Date.valueOf(aujourdhui.minusDays(60)))
                .addValue("date120", java.sql.Date.valueOf(aujourdhui.minusDays(120)))
                .addValue("date180", java.sql.Date.valueOf(aujourdhui.minusDays(180)))
                .addValue("date712", java.sql.Date.valueOf(aujourdhui.minusDays(712)));
        return execute("portefeuille.indicateursReseauParProduit", () -> primary.query(SQL_INDICATEURS_RESEAU_PRODUIT, p,
                (rs, n) -> new io.digiservices.clients.portefeuille.IndicateursProduitAgenceDto(
                        str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"),
                        rs.getObject("TIP_CREDITO") == null ? null : ((Number) rs.getObject("TIP_CREDITO")).longValue(),
                        str(rs, "DES_TIP_CREDITO"), rs.getLong("NB"),
                        rs.getBigDecimal("ENCOURS"), rs.getLong("NB_RETARD"), rs.getBigDecimal("IMPAYE"),
                        rs.getBigDecimal("ENCOURS_PAR30"), rs.getLong("NB_PAR30"),
                        rs.getBigDecimal("ENCOURS_PAR90"), rs.getLong("NB_PAR90"),
                        rs.getBigDecimal("ENCOURS_PAR60"), rs.getLong("NB_PAR60"),
                        rs.getBigDecimal("ENCOURS_PAR120"), rs.getLong("NB_PAR120"),
                        rs.getBigDecimal("ENCOURS_RETARD"),
                        rs.getBigDecimal("ENCOURS_PAR180"), rs.getLong("NB_PAR180"),
                        rs.getBigDecimal("ENCOURS_PAR712"), rs.getLong("NB_PAR712"))));
    }

    public List<AgenceSafDto> findAgences() {
        return execute("portefeuille.agences", () -> primary.query(SQL_AGENCES,
                (rs, n) -> new AgenceSafDto(str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"))));
    }

    public List<PortefeuilleCreditDto> findCredits(String codAgencia, boolean seulementRetard,
                                                   Integer retardMin, Integer retardMax,
                                                   String recherche, int offset, int size) {
        MapSqlParameterSource p = paramsBase(codAgencia, recherche)
                .addValue("seulementRetard", seulementRetard ? 1 : 0)
                .addValue("offset", offset)
                .addValue("size", size);
        ajouterBornesRetard(p, retardMin, retardMax);
        return execute("portefeuille.credits", () -> primary.query(SQL_FIND_CREDITS, p, CREDIT_MAPPER));
    }

    /** Tous les credits vivants d'un point de service (une seule requete, pas de pagination). */
    public List<PortefeuilleCreditDto> findTousCredits(String codAgencia) {
        MapSqlParameterSource p = paramsBase(codAgencia, null);
        return execute("portefeuille.creditsComplets", () -> primary.query(SQL_TOUS_CREDITS, p, CREDIT_MAPPER));
    }

    public long countCredits(String codAgencia, boolean seulementRetard,
                             Integer retardMin, Integer retardMax, String recherche) {
        MapSqlParameterSource p = paramsBase(codAgencia, recherche)
                .addValue("seulementRetard", seulementRetard ? 1 : 0);
        ajouterBornesRetard(p, retardMin, retardMax);
        Long total = execute("portefeuille.count", () -> primary.queryForObject(SQL_COUNT_CREDITS, p, Long.class));
        return total != null ? total : 0L;
    }

    /** jours de retard >= min => DAT_PREM_IMP <= aujourd'hui - min ; <= max => >= aujourd'hui - max. */
    private static void ajouterBornesRetard(MapSqlParameterSource p, Integer retardMin, Integer retardMax) {
        LocalDate aujourdhui = LocalDate.now();
        p.addValue("dateRetardMax",
                retardMin != null ? java.sql.Date.valueOf(aujourdhui.minusDays(retardMin)) : null,
                java.sql.Types.DATE);
        p.addValue("dateRetardMin",
                retardMax != null ? java.sql.Date.valueOf(aujourdhui.minusDays(retardMax)) : null,
                java.sql.Types.DATE);
    }

    public PortefeuilleIndicateursDto indicateurs(String codAgencia, boolean seulementRetard,
                                                  Integer retardMin, Integer retardMax, String recherche) {
        LocalDate aujourdhui = LocalDate.now();
        MapSqlParameterSource p = paramsBase(codAgencia, recherche)
                .addValue("seulementRetard", seulementRetard ? 1 : 0)
                .addValue("date30", java.sql.Date.valueOf(aujourdhui.minusDays(30)))
                .addValue("date90", java.sql.Date.valueOf(aujourdhui.minusDays(90)));
        ajouterBornesRetard(p, retardMin, retardMax);
        return execute("portefeuille.indicateurs", () -> primary.queryForObject(SQL_INDICATEURS, p,
                (rs, n) -> new PortefeuilleIndicateursDto(
                        rs.getLong("NB"),
                        rs.getBigDecimal("ENCOURS"),
                        rs.getLong("NB_RETARD"),
                        rs.getBigDecimal("IMPAYE"),
                        rs.getBigDecimal("ENCOURS_PAR30"),
                        rs.getBigDecimal("ENCOURS_PAR90"))));
    }

    public List<PortefeuilleEcheanceDto> findEcheancier(String codAgencia, Long numCredito) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("codAgencia", codAgencia)
                .addValue("numCredito", numCredito);
        return execute("portefeuille.echeancier", () -> primary.query(SQL_ECHEANCIER, p,
                (rs, n) -> new PortefeuilleEcheanceDto(
                        rs.getLong("NUM_CUOTA"),
                        dt(rs, "FEC_CUOTA"),
                        rs.getBigDecimal("MON_CUOTA"),
                        rs.getBigDecimal("MON_INT"),
                        rs.getBigDecimal("SAL_PRINCIPAL"),
                        rs.getBigDecimal("SAL_INT"),
                        dt(rs, "FEC_CANCELACION"))));
    }

    private static MapSqlParameterSource paramsBase(String codAgencia, String recherche) {
        String filtre = (recherche == null || recherche.isBlank()) ? null : "%" + recherche.trim() + "%";
        return new MapSqlParameterSource()
                .addValue("codAgencia", codAgencia)
                // type explicite : SQL Server ne sait pas deduire le type d'un NULL non type
                .addValue("recherche", filtre, java.sql.Types.VARCHAR)
                .addValue("aujourdhui", java.sql.Date.valueOf(LocalDate.now()));
    }

    private static final RowMapper<PortefeuilleCreditDto> CREDIT_MAPPER = (rs, n) -> {
        PortefeuilleCreditDto d = new PortefeuilleCreditDto();
        d.setCodAgencia(str(rs, "COD_AGENCIA"));
        d.setDesAgencia(str(rs, "DES_AGENCIA"));
        d.setNumCredito(rs.getLong("NUM_CREDITO"));
        d.setCodCliente(str(rs, "COD_CLIENTE"));
        d.setNomCliente(str(rs, "NOM_CLIENTE"));
        Object tip = rs.getObject("TIP_CREDITO");
        d.setTipCredito(tip instanceof Number num ? num.longValue() : null);
        d.setDesTipCredito(str(rs, "DES_TIP_CREDITO"));
        d.setIndEstado(str(rs, "IND_ESTADO"));
        d.setTelPrincipal(tel(rs, "TEL_PRINCIPAL"));
        d.setTelSecundario(tel(rs, "TEL_SECUNDARIO"));
        d.setTelOtro(tel(rs, "TEL_OTRO"));
        d.setMonCredito(rs.getBigDecimal("MON_CREDITO"));
        d.setMonSaldo(rs.getBigDecimal("MON_SALDO"));
        d.setMonCuota(rs.getBigDecimal("MON_CUOTA"));
        Object cuotas = rs.getObject("CANT_CUOTAS");
        d.setCantCuotas(cuotas instanceof Number num ? num.longValue() : null);
        d.setFecApertura(dt(rs, "FEC_APERTURA"));
        d.setFecVencimiento(dt(rs, "FEC_VENCIMIENTO"));
        d.setProchaineEcheance(dt(rs, "PROCH_ECH"));
        d.setDatPremiereImpayee(dt(rs, "DAT_PREM_IMP"));
        d.setMntCapImpaye(nvl(rs.getBigDecimal("MNT_CAP_IMP")));
        d.setMntIntImpaye(nvl(rs.getBigDecimal("MNT_INT_IMP")));
        d.setNbEchPayees(rs.getLong("NB_PAYEES"));
        d.setNbEchImpayees(rs.getLong("NB_IMPAYEES"));
        d.setNbEchRestantes(rs.getLong("NB_RESTANTES"));
        d.setUsagerMiseEnPlace(str(rs, "COD_USUARIO"));
        d.setCodGestionnaireSaf(str(rs, "COD_EJECUTIVO"));
        d.setNomGestionnaireSaf(str(rs, "NOM_GESTIONNAIRE"));
        d.setStatutGestionnaireSaf(str(rs, "ACT_GESTIONNAIRE"));
        d.setJoursRetard(d.getDatPremiereImpayee() != null
                ? ChronoUnit.DAYS.between(d.getDatPremiereImpayee(), LocalDate.now()) : null);
        return d;
    };

    // ==================== TT1 (lot 1) : echeances de la periode ====================

    /**
     * Base de l'etat TT1 : une ligne par echeance du plan de paiement tombant dans la
     * periode, sur une liste de codes agence SAF (= points de service digi). Regle reprise
     * de l'ancien point d'entree TT1 jamais active : ligne 0 (deboursement) exclue, credits
     * en etat D (en cours) ou J (contentieux). La part capital est derivee (montant - interets)
     * pour ne dependre que de colonnes deja utilisees en production.
     */
    private static final String ECHEANCES_BASE = """
            FROM PR.PR_PLAN_PAGOS pp
            INNER JOIN PR.PR_CREDITOS cr
                ON pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
               AND pp.NUM_CREDITO = cr.NUM_CREDITO
            INNER JOIN CL.CL_CLIENTES c
                ON cr.COD_EMPRESA = c.COD_EMPRESA AND cr.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN PR.PR_TIPO_CREDITO tc
                ON cr.COD_EMPRESA = tc.COD_EMPRESA AND cr.TIP_CREDITO = tc.TIP_CREDITO
            LEFT JOIN CF.CF_AGENCIAS ag
                ON cr.COD_EMPRESA = ag.COD_EMPRESA AND cr.COD_AGENCIA = ag.COD_AGENCIA
            WHERE pp.COD_EMPRESA = '00000'
              AND pp.COD_AGENCIA IN (:codes)
              AND pp.NUM_CUOTA <> 0
              AND pp.FEC_CUOTA BETWEEN :du AND :au
              AND cr.IND_ESTADO IN ('D', 'J')
              AND (:recherche IS NULL
                   OR c.NOM_CLIENTE LIKE :recherche
                   OR cr.COD_CLIENTE LIKE :recherche
                   OR CAST(cr.NUM_CREDITO AS VARCHAR(20)) LIKE :recherche)
              AND (:etat = 'toutes'
                   OR (:etat = 'reglees'  AND (COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)) <= 0)
                   OR (:etat = 'aechoir'  AND (COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)) > 0 AND pp.FEC_CUOTA >= :aujourdhui)
                   OR (:etat = 'impayees' AND (COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)) > 0 AND pp.FEC_CUOTA < :aujourdhui))
            """;

    private static final String SQL_ECHEANCES_PERIODE = """
            SELECT cr.COD_AGENCIA, ag.DES_AGENCIA, cr.NUM_CREDITO, cr.COD_CLIENTE, c.NOM_CLIENTE,
                   tc.DES_TIP_CREDITO, cr.IND_ESTADO,
                   c.TEL_PRINCIPAL, c.TEL_SECUNDARIO, c.TEL_OTRO,
                   pp.NUM_CUOTA, pp.FEC_CUOTA, pp.MON_CUOTA, COALESCE(pp.MON_INT, 0) AS MON_INT,
                   COALESCE(pp.SAL_PRINCIPAL, 0) AS SAL_PRINCIPAL, COALESCE(pp.SAL_INT, 0) AS SAL_INT,
                   pp.FEC_CANCELACION
            """ + ECHEANCES_BASE + """
            ORDER BY pp.FEC_CUOTA, c.NOM_CLIENTE, cr.NUM_CREDITO, pp.NUM_CUOTA
            OFFSET :offset ROWS FETCH NEXT :size ROWS ONLY
            """;

    private static final String SQL_COUNT_ECHEANCES_PERIODE = "SELECT COUNT(*) " + ECHEANCES_BASE;

    /** Colonnes d'agregation communes aux indicateurs globaux et a la synthese par agence. */
    private static final String AGREGATS_ECHEANCES = """
                   COUNT(*) AS NB,
                   COUNT(DISTINCT cr.NUM_CREDITO) AS NB_CREDITS,
                   COUNT(DISTINCT cr.COD_CLIENTE) AS NB_CLIENTS,
                   COALESCE(SUM(pp.MON_CUOTA), 0) AS ATTENDU,
                   COALESCE(SUM(COALESCE(pp.MON_INT, 0)), 0) AS INTERETS,
                   COALESCE(SUM(COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)), 0) AS RESTE,
                   SUM(CASE WHEN (COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)) <= 0 THEN 1 ELSE 0 END) AS NB_REGLEES,
                   SUM(CASE WHEN (COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)) > 0 AND pp.FEC_CUOTA >= :aujourdhui THEN 1 ELSE 0 END) AS NB_A_ECHOIR,
                   SUM(CASE WHEN (COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)) > 0 AND pp.FEC_CUOTA < :aujourdhui THEN 1 ELSE 0 END) AS NB_IMPAYEES
            """;

    /** Synthese TT1 (lot 2) : une ligne d'agregats par code agence SAF du perimetre. */
    private static final String SQL_SYNTHESE_ECHEANCES_PAR_AGENCE = """
            SELECT pp.COD_AGENCIA, MAX(ag.DES_AGENCIA) AS DES_AGENCIA,
            """ + AGREGATS_ECHEANCES + ECHEANCES_BASE + """
            GROUP BY pp.COD_AGENCIA
            ORDER BY pp.COD_AGENCIA
            """;

    private static final String SQL_INDICATEURS_ECHEANCES = """
            SELECT COUNT(*) AS NB,
                   COUNT(DISTINCT cr.NUM_CREDITO) AS NB_CREDITS,
                   COUNT(DISTINCT cr.COD_CLIENTE) AS NB_CLIENTS,
                   COALESCE(SUM(pp.MON_CUOTA), 0) AS ATTENDU,
                   COALESCE(SUM(COALESCE(pp.MON_INT, 0)), 0) AS INTERETS,
                   COALESCE(SUM(COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)), 0) AS RESTE,
                   SUM(CASE WHEN (COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)) <= 0 THEN 1 ELSE 0 END) AS NB_REGLEES,
                   SUM(CASE WHEN (COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)) > 0 AND pp.FEC_CUOTA >= :aujourdhui THEN 1 ELSE 0 END) AS NB_A_ECHOIR,
                   SUM(CASE WHEN (COALESCE(pp.SAL_PRINCIPAL, 0) + COALESCE(pp.SAL_INT, 0)) > 0 AND pp.FEC_CUOTA < :aujourdhui THEN 1 ELSE 0 END) AS NB_IMPAYEES
            """ + ECHEANCES_BASE;

    private static MapSqlParameterSource paramsEcheances(List<String> codes, LocalDate du, LocalDate au,
                                                         String etat, String recherche) {
        String filtre = (recherche == null || recherche.isBlank()) ? null : "%" + recherche.trim() + "%";
        return new MapSqlParameterSource()
                .addValue("codes", codes)
                .addValue("du", java.sql.Date.valueOf(du))
                .addValue("au", java.sql.Date.valueOf(au))
                .addValue("etat", etat == null || etat.isBlank() ? "toutes" : etat.trim().toLowerCase())
                .addValue("recherche", filtre, java.sql.Types.VARCHAR)
                .addValue("aujourdhui", java.sql.Date.valueOf(LocalDate.now()));
    }

    public List<EcheancePeriodeDto> findEcheancesPeriode(List<String> codes, LocalDate du, LocalDate au,
                                                          String etat, String recherche, int offset, int size) {
        MapSqlParameterSource p = paramsEcheances(codes, du, au, etat, recherche)
                .addValue("offset", offset).addValue("size", size);
        return execute("portefeuille.echeancesPeriode", () -> primary.query(SQL_ECHEANCES_PERIODE, p, ECHEANCE_PERIODE_MAPPER));
    }

    public long countEcheancesPeriode(List<String> codes, LocalDate du, LocalDate au, String etat, String recherche) {
        MapSqlParameterSource p = paramsEcheances(codes, du, au, etat, recherche);
        Long total = execute("portefeuille.echeancesPeriode.count",
                () -> primary.queryForObject(SQL_COUNT_ECHEANCES_PERIODE, p, Long.class));
        return total != null ? total : 0L;
    }

    public EcheancesIndicateursDto indicateursEcheancesPeriode(List<String> codes, LocalDate du, LocalDate au,
                                                               String etat, String recherche) {
        MapSqlParameterSource p = paramsEcheances(codes, du, au, etat, recherche);
        return execute("portefeuille.echeancesPeriode.indicateurs",
                () -> primary.queryForObject(SQL_INDICATEURS_ECHEANCES, p, (rs, n) -> indicateursDepuis(rs)));
    }

    /** Synthese TT1 (lot 2) : agregats par code agence SAF, niveau PS. */
    public List<io.digiservices.clients.portefeuille.EcheancesSyntheseDto> syntheseEcheancesParAgence(
            List<String> codes, LocalDate du, LocalDate au, String etat, String recherche) {
        MapSqlParameterSource p = paramsEcheances(codes, du, au, etat, recherche);
        return execute("portefeuille.echeancesPeriode.synthese",
                () -> primary.query(SQL_SYNTHESE_ECHEANCES_PAR_AGENCE, p, (rs, n) ->
                        new io.digiservices.clients.portefeuille.EcheancesSyntheseDto(
                                "PS", null, str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"), null, 1, indicateursDepuis(rs))));
    }

    private static EcheancesIndicateursDto indicateursDepuis(java.sql.ResultSet rs) throws java.sql.SQLException {
        BigDecimal attendu = nvl(rs.getBigDecimal("ATTENDU"));
        BigDecimal interets = nvl(rs.getBigDecimal("INTERETS"));
        BigDecimal reste = nvl(rs.getBigDecimal("RESTE"));
        BigDecimal regle = attendu.subtract(reste).max(BigDecimal.ZERO);
        BigDecimal taux = attendu.signum() > 0
                ? regle.multiply(BigDecimal.valueOf(100)).divide(attendu, 1, java.math.RoundingMode.HALF_UP)
                : BigDecimal.ZERO;
        return new EcheancesIndicateursDto(
                rs.getLong("NB"), rs.getLong("NB_CREDITS"), rs.getLong("NB_CLIENTS"),
                attendu, attendu.subtract(interets), interets, regle, reste,
                rs.getLong("NB_REGLEES"), rs.getLong("NB_A_ECHOIR"), rs.getLong("NB_IMPAYEES"), taux);
    }

    private static final RowMapper<EcheancePeriodeDto> ECHEANCE_PERIODE_MAPPER = (rs, n) -> {
        EcheancePeriodeDto d = new EcheancePeriodeDto();
        d.setCodAgencia(str(rs, "COD_AGENCIA"));
        d.setDesAgencia(str(rs, "DES_AGENCIA"));
        d.setNumCredito(rs.getLong("NUM_CREDITO"));
        d.setCodCliente(str(rs, "COD_CLIENTE"));
        d.setNomCliente(str(rs, "NOM_CLIENTE"));
        d.setDesTipCredito(str(rs, "DES_TIP_CREDITO"));
        d.setIndEstado(str(rs, "IND_ESTADO"));
        d.setTelPrincipal(tel(rs, "TEL_PRINCIPAL"));
        d.setTelSecundario(tel(rs, "TEL_SECUNDARIO"));
        d.setTelOtro(tel(rs, "TEL_OTRO"));
        d.setNumCuota(rs.getLong("NUM_CUOTA"));
        d.setFecCuota(dt(rs, "FEC_CUOTA"));
        BigDecimal montant = nvl(rs.getBigDecimal("MON_CUOTA"));
        BigDecimal interets = nvl(rs.getBigDecimal("MON_INT"));
        BigDecimal salP = nvl(rs.getBigDecimal("SAL_PRINCIPAL"));
        BigDecimal salI = nvl(rs.getBigDecimal("SAL_INT"));
        BigDecimal reste = salP.add(salI);
        d.setMonCuota(montant);
        d.setMonInt(interets);
        d.setMonPrincipal(montant.subtract(interets));
        d.setSalPrincipal(salP);
        d.setSalInt(salI);
        d.setResteAPayer(reste);
        d.setFecCancelacion(dt(rs, "FEC_CANCELACION"));
        LocalDate aujourdhui = LocalDate.now();
        if (reste.signum() <= 0) {
            d.setEtat("REGLEE");
            d.setPartielle(false);
        } else {
            boolean echue = d.getFecCuota() != null && d.getFecCuota().isBefore(aujourdhui);
            d.setEtat(echue ? "IMPAYEE" : "A_ECHOIR");
            d.setPartielle(reste.compareTo(montant) < 0);
            d.setJoursRetard(echue ? ChronoUnit.DAYS.between(d.getFecCuota(), aujourdhui) : null);
        }
        return d;
    };


    // Le dossier SAF d'un credit a ete retire le 2026-11-22 (decision DSIG). Ses deux dernieres
    // tables cherchaient le numero du credit dans du texte libre, sans index : CG_ASTO_DETALLE
    // porte cinquante millions de lignes, CC_MOVIMTO_MENSUAL vingt-deux. La lecture durait des
    // minutes, cassait sa connexion et ne tenait pas sur la plateforme. Elle vit desormais dans
    // l'outil de bureau rapprochement-encours, qui lit SAF depuis le reseau interne.

    private static String texte(Object v) {
        return v == null ? null : String.valueOf(v).trim();
    }

    // ==================== credits octroyes par digi : leur situation dans SAF ====================

    /**
     * Les credits SAF des membres dont digi a fait valider un dossier.
     *
     * <p>Pas de filtre d'agence : un credit mis en place dans un autre point de service — le
     * membre a demenage, l'agence a ete scindee — resterait introuvable et le dossier passerait
     * pour « jamais mis en place ». {@code PR_CREDITOS} compte 45 000 lignes pour tout le
     * reseau : la chercher par membre ne coute rien, et se tromper de reponse coute cher.</p>
     *
     * <p>Tous les etats sont rendus, y compris les credits clos : la question est l'issue du
     * credit accorde, et un credit rembourse est une issue.</p>
     *
     * <p>Une seule passe sur le plan de paiement par credit ({@code OUTER APPLY}), contre dix
     * sous-requetes correlees dans la requete du portefeuille : ici on rapproche des milliers
     * de credits d'un coup, pas une page de vingt.</p>
     */
    private static final String SQL_CREDITS_DES_MEMBRES = """
            SELECT cr.COD_AGENCIA, ag.DES_AGENCIA, cr.NUM_CREDITO, cr.COD_CLIENTE, cl.NOM_CLIENTE,
                   cr.TIP_CREDITO, tc.DES_TIP_CREDITO, cr.IND_ESTADO,
                   cr.MON_CREDITO, cr.MON_SALDO, cr.FEC_APERTURA, cr.FEC_VENCIMIENTO,
                   imp.DAT_PREM_IMP, imp.MNT_CAP_IMP, imp.MNT_INT_IMP
            FROM PR.PR_CREDITOS cr
            LEFT JOIN CL.CL_CLIENTES cl
                ON cl.COD_EMPRESA = cr.COD_EMPRESA AND cl.COD_CLIENTE = cr.COD_CLIENTE
            LEFT JOIN PR.PR_TIPO_CREDITO tc
                ON tc.COD_EMPRESA = cr.COD_EMPRESA AND tc.TIP_CREDITO = cr.TIP_CREDITO
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = cr.COD_EMPRESA AND ag.COD_AGENCIA = cr.COD_AGENCIA
            OUTER APPLY (
                SELECT MIN(pp.FEC_CUOTA)      AS DAT_PREM_IMP,
                       SUM(pp.SAL_PRINCIPAL)  AS MNT_CAP_IMP,
                       SUM(pp.SAL_INT)        AS MNT_INT_IMP
                FROM PR.PR_PLAN_PAGOS pp
                WHERE pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
                  AND pp.NUM_CREDITO = cr.NUM_CREDITO AND pp.NUM_CUOTA <> 0
                  AND pp.FEC_CANCELACION IS NULL AND pp.FEC_CUOTA < :aujourdhui
            ) imp
            WHERE cr.COD_EMPRESA = '00000'
              AND cr.COD_CLIENTE IN (:membres)
            ORDER BY cr.COD_CLIENTE, cr.FEC_APERTURA, cr.NUM_CREDITO
            """;

    /**
     * Taille d'un paquet de membres. SQL Server refuse au-dela de 2 100 parametres dans une
     * requete : decouper ici evite que le rapprochement d'une grande delegation echoue d'un
     * coup, avec un message que personne ne rattacherait a sa cause.
     */
    private static final int MEMBRES_PAR_PAQUET = 500;

    public List<CreditMembreSafDto> findCreditsDesMembres(List<String> membres) {
        if (membres == null || membres.isEmpty()) {
            return List.of();
        }
        List<String> propres = membres.stream()
                .filter(m -> m != null && !m.isBlank())
                .map(String::trim).distinct().toList();
        if (propres.isEmpty()) {
            return List.of();
        }
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.SAUVEGARDE);
        try {
            List<CreditMembreSafDto> tous = new ArrayList<>();
            for (int i = 0; i < propres.size(); i += MEMBRES_PAR_PAQUET) {
                List<String> paquet = propres.subList(i, Math.min(i + MEMBRES_PAR_PAQUET, propres.size()));
                MapSqlParameterSource p = new MapSqlParameterSource()
                        .addValue("membres", paquet)
                        .addValue("aujourdhui", java.sql.Date.valueOf(LocalDate.now()));
                tous.addAll(execute("portefeuille.creditsDesMembres",
                        () -> primary.query(SQL_CREDITS_DES_MEMBRES, p, CREDIT_MEMBRE_MAPPER)));
            }
            return tous;
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    private static final RowMapper<CreditMembreSafDto> CREDIT_MEMBRE_MAPPER = (rs, n) ->
            new CreditMembreSafDto(
                    str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"),
                    rs.getLong("NUM_CREDITO"), str(rs, "COD_CLIENTE"), str(rs, "NOM_CLIENTE"),
                    entier(rs, "TIP_CREDITO"), str(rs, "DES_TIP_CREDITO"), str(rs, "IND_ESTADO"),
                    rs.getBigDecimal("MON_CREDITO"), rs.getBigDecimal("MON_SALDO"),
                    dt(rs, "FEC_APERTURA"), dt(rs, "FEC_VENCIMIENTO"),
                    dt(rs, "DAT_PREM_IMP"),
                    rs.getBigDecimal("MNT_CAP_IMP"), rs.getBigDecimal("MNT_INT_IMP"));

    /**
     * Les credits d'UN membre avec, par credit, ce que son plan de paiement dit de lui : combien
     * d'echeances payees, combien echues et impayees, et le plus grand retard jamais constate
     * (une echeance payee avec 40 jours de retard compte 40, une echeance impayee compte depuis
     * sa date). C'est la matiere du dossier de pre-saisie d'un client qui revient.
     *
     * <p>La borne de retard d'une echeance est sa date de paiement, sinon la cloture du credit,
     * sinon aujourd'hui : un credit solde par anticipation ne traine pas des echeances
     * « en retard » jusqu'a la fin des temps.</p>
     */
    private static final String SQL_SYNTHESE_CREDITS_MEMBRE = """
            SELECT cr.COD_AGENCIA, ag.DES_AGENCIA, cr.NUM_CREDITO, cr.TIP_CREDITO, tc.DES_TIP_CREDITO,
                   cr.IND_ESTADO, cr.MON_CREDITO, cr.MON_DESEMBOLSADO, cr.MON_SALDO,
                   cr.PLAZO_CREDITO, cr.CANT_CUOTAS,
                   cr.FEC_APERTURA, cr.FEC_VENCIMIENTO, cr.FEC_CANCELACION,
                   imp.DAT_PREM_IMP, imp.MNT_CAP_IMP, imp.MNT_INT_IMP,
                   pl.NB_ECHEANCES, pl.NB_PAYEES, pl.NB_IMPAYEES_ECHUES, pl.RETARD_MAX_JOURS
            FROM PR.PR_CREDITOS cr
            LEFT JOIN PR.PR_TIPO_CREDITO tc
                ON tc.COD_EMPRESA = cr.COD_EMPRESA AND tc.TIP_CREDITO = cr.TIP_CREDITO
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = cr.COD_EMPRESA AND ag.COD_AGENCIA = cr.COD_AGENCIA
            OUTER APPLY (
                SELECT MIN(pp.FEC_CUOTA)      AS DAT_PREM_IMP,
                       SUM(pp.SAL_PRINCIPAL)  AS MNT_CAP_IMP,
                       SUM(pp.SAL_INT)        AS MNT_INT_IMP
                FROM PR.PR_PLAN_PAGOS pp
                WHERE pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
                  AND pp.NUM_CREDITO = cr.NUM_CREDITO AND pp.NUM_CUOTA <> 0
                  AND pp.FEC_CANCELACION IS NULL AND pp.FEC_CUOTA < :aujourdhui
                  AND cr.FEC_CANCELACION IS NULL
            ) imp
            OUTER APPLY (
                SELECT COUNT(*) AS NB_ECHEANCES,
                       SUM(x.PAYEE) AS NB_PAYEES,
                       SUM(CASE WHEN x.PAYEE = 0 AND x.CREDIT_OUVERT = 1 AND x.FEC_CUOTA < :aujourdhui
                                THEN 1 ELSE 0 END) AS NB_IMPAYEES_ECHUES,
                       MAX(CASE WHEN x.FEC_CUOTA < x.BORNE THEN DATEDIFF(day, x.FEC_CUOTA, x.BORNE) ELSE 0 END)
                           AS RETARD_MAX_JOURS
                FROM (
                    -- La borne (date de paiement, sinon cloture du credit, sinon aujourd'hui) est
                    -- calculee ligne a ligne AVANT l'agregation : SQL Server refuse une colonne du
                    -- credit (reference externe) melee a des colonnes du plan dans un agregat (8124).
                    SELECT pp.FEC_CUOTA,
                           CASE WHEN pp.FEC_CANCELACION IS NULL THEN 0 ELSE 1 END AS PAYEE,
                           CASE WHEN cr.FEC_CANCELACION IS NULL THEN 1 ELSE 0 END AS CREDIT_OUVERT,
                           COALESCE(pp.FEC_CANCELACION, cr.FEC_CANCELACION, :aujourdhui) AS BORNE
                    FROM PR.PR_PLAN_PAGOS pp
                    WHERE pp.COD_EMPRESA = cr.COD_EMPRESA AND pp.COD_AGENCIA = cr.COD_AGENCIA
                      AND pp.NUM_CREDITO = cr.NUM_CREDITO AND pp.NUM_CUOTA <> 0
                ) x
            ) pl
            WHERE cr.COD_EMPRESA = '00000' AND cr.COD_CLIENTE = :codCliente
            ORDER BY cr.FEC_APERTURA DESC, cr.NUM_CREDITO DESC
            """;

    /**
     * Le membre titulaire d'un credit, par agence et numero de credit, lu en PRODUCTION : la cle
     * secondaire de la pre-saisie quand l'agent n'a sous les yeux que le contrat precedent.
     */
    public java.util.Optional<io.digiservices.clients.portefeuille.MembreSafDto> findMembreDuCredit(String codAgencia, Long numCredito) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant = io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            List<io.digiservices.clients.portefeuille.MembreSafDto> lignes = execute("portefeuille.membreDuCredit",
                    () -> primary.query("""
                            SELECT c.COD_CLIENTE, c.NOM_CLIENTE, c.COD_AGENCIA, a.DES_AGENCIA, c.IND_PERSONA,
                                   c.CAT_CLIENTE, c.FEC_INGRESO, c.TEL_PRINCIPAL
                            FROM PR.PR_CREDITOS cr
                            JOIN CL.CL_CLIENTES c ON c.COD_EMPRESA = cr.COD_EMPRESA AND c.COD_CLIENTE = cr.COD_CLIENTE
                            LEFT JOIN CF.CF_AGENCIAS a ON a.COD_EMPRESA = c.COD_EMPRESA AND a.COD_AGENCIA = c.COD_AGENCIA
                            WHERE cr.COD_EMPRESA = '00000' AND cr.COD_AGENCIA = :codAgencia AND cr.NUM_CREDITO = :numCredito
                            """,
                            new MapSqlParameterSource("codAgencia", codAgencia).addValue("numCredito", numCredito),
                            (rs, n) -> new io.digiservices.clients.portefeuille.MembreSafDto(
                                    str(rs, "COD_CLIENTE"), str(rs, "NOM_CLIENTE"), str(rs, "COD_AGENCIA"),
                                    str(rs, "DES_AGENCIA"), str(rs, "IND_PERSONA"), str(rs, "CAT_CLIENTE"),
                                    dt(rs, "FEC_INGRESO"), tel(rs, "TEL_PRINCIPAL"))));
            return lignes.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(lignes.get(0));
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /** Lu dans la SAUVEGARDE, comme les credits des membres : le depot force la cible. */
    public List<io.digiservices.clients.portefeuille.CreditSyntheseMembreDto> findSyntheseCreditsMembre(String codCliente) {
        if (codCliente == null || codCliente.isBlank()) {
            return List.of();
        }
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("codCliente", codCliente.trim())
                .addValue("aujourdhui", java.sql.Date.valueOf(LocalDate.now()));
        return surLaSauvegarde(() -> execute("portefeuille.syntheseCreditsMembre",
                () -> primary.query(SQL_SYNTHESE_CREDITS_MEMBRE, p, (rs, n) ->
                        new io.digiservices.clients.portefeuille.CreditSyntheseMembreDto(
                                str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"), rs.getLong("NUM_CREDITO"),
                                entier(rs, "TIP_CREDITO"), str(rs, "DES_TIP_CREDITO"), str(rs, "IND_ESTADO"),
                                rs.getBigDecimal("MON_CREDITO"), rs.getBigDecimal("MON_DESEMBOLSADO"),
                                rs.getBigDecimal("MON_SALDO"),
                                entier(rs, "PLAZO_CREDITO"), entier(rs, "CANT_CUOTAS"),
                                dt(rs, "FEC_APERTURA"), dt(rs, "FEC_VENCIMIENTO"), dt(rs, "FEC_CANCELACION"),
                                dt(rs, "DAT_PREM_IMP"), rs.getBigDecimal("MNT_CAP_IMP"), rs.getBigDecimal("MNT_INT_IMP"),
                                entier(rs, "NB_ECHEANCES"), entier(rs, "NB_PAYEES"),
                                entier(rs, "NB_IMPAYEES_ECHUES"), entier(rs, "RETARD_MAX_JOURS"), null))));
    }

    private <R> R execute(String op, Supplier<R> action) {
        long start = System.currentTimeMillis();
        try {
            R result = action.get();
            log.debug("[PORTEFEUILLE] {} OK en {} ms", op, System.currentTimeMillis() - start);
            return result;
        } catch (DataAccessResourceFailureException | QueryTimeoutException e) {
            if (TertiaryUnavailableException.estEnRestauration(e)) {
                log.warn("[PORTEFEUILLE] {} : sauvegarde SAF en cours de restauration", op);
                throw new TertiaryUnavailableException(TertiaryUnavailableException.MESSAGE_RESTAURATION, e);
            }
            log.error("[PORTEFEUILLE] {} : base SAF indisponible - {}", op, e.getMessage());
            throw new TertiaryUnavailableException("Base SAF momentanement indisponible", e);
        } catch (DataAccessException e) {
            if (TertiaryUnavailableException.estEnRestauration(e)) {
                log.warn("[PORTEFEUILLE] {} : sauvegarde SAF en cours de restauration", op);
                throw new TertiaryUnavailableException(TertiaryUnavailableException.MESSAGE_RESTAURATION, e);
            }
            log.error("[PORTEFEUILLE] {} : erreur d'acces aux donnees - {}", op, e.getMessage());
            throw e;
        }
    }


    // ==================== Comptes de remboursement mal adosses (V196) ====================

    /**
     * Le filtre et le classement des comptes de remboursement fautifs. Deux ecarts assumes avec
     * le script DSIG d'origine, tous deux dans le sens de la severite :
     *
     * <p>1. Le script n'examinait le proprietaire et l'etat du compte que pour les comptes DEJA
     * ecartes par leur type. Un credit adosse a un {@code 014} en bonne et due forme mais
     * appartenant a un autre client, ou a un {@code 014} ferme, passait donc inapercu — alors
     * que ce sont les deux cas les plus graves. Ici les cinq controles sont independants.</p>
     *
     * <p>2. Le classement suit un ordre de gravite : un compte d'un autre client reste classe
     * comme tel meme si son type est par ailleurs interdit. Chaque credit porte donc l'anomalie
     * la plus grave qui le concerne, et une seule.</p>
     *
     * <p>{@code %TYPES%} est remplace par la liste des types autorises avant execution : la
     * liste est une configuration, jamais une saisie, et son format est verifie.</p>
     *
     * <p>Le perimetre est {@code IND_ESTADO IN ('I', 'J', 'D')} depuis le 31/10/2026, et non
     * plus « tout sauf C ». La mesure l'a justifie : sur les 14 221 anomalies du premier
     * passage, les etats N (5 152), A (1 442), R (747) et T (46) portaient TOUS un solde nul,
     * soit 7 387 lignes sans enjeu de prelevement. Restent les credits en cours (D), au
     * contentieux (J) et apures (I) — ces derniers gardent un solde, 9,05 Md GNF, et relevent
     * du suivi des pertes, pas du prelevement d'echeance.</p>
     */
    private static final String SQL_COMPTES_MAL_ADOSSES = """
            SELECT cr.COD_AGENCIA, ag.DES_AGENCIA, cr.NUM_CREDITO, cr.COD_CLIENTE, cl.NOM_CLIENTE,
                   cr.TIP_CREDITO, cr.MON_CREDITO, cr.MON_SALDO, cr.IND_ESTADO,
                   cr.FEC_APERTURA, cr.FEC_VENCIMIENTO,
                   cr.ID_CUENTA,
                   CASE WHEN LEN(ISNULL(cr.ID_CUENTA, '')) >= 6
                        THEN SUBSTRING(cr.ID_CUENTA, 4, 3) END AS TYPE_COMPTE,
                   CASE
                     WHEN cr.ID_CUENTA IS NULL OR LTRIM(RTRIM(cr.ID_CUENTA)) = '' THEN 'PAS_DE_COMPTE'
                     WHEN cc.NUM_CUENTA IS NULL                                   THEN 'COMPTE_INEXISTANT'
                     WHEN cc.COD_CLIENTE <> cr.COD_CLIENTE                        THEN 'COMPTE_AUTRE_CLIENT'
                     WHEN cc.IND_ESTADO <> 'A'                                    THEN 'COMPTE_NON_ACTIF'
                     ELSE 'TYPE_NON_AUTORISE'
                   END AS FAMILLE,
                   cc.COD_CLIENTE AS COMPTE_CLIENT, cc.COD_AGENCIA AS COMPTE_AGENCIA,
                   cc.IND_ESTADO AS COMPTE_ETAT, cc.SAL_DISPONIBLE AS COMPTE_SOLDE,
                   cr.COD_USUARIO AS SAISI_PAR, cr.FEC_ADICION AS DATE_SAISIE,
                   cr.COD_OFICIAL AS AGENT_CREDIT,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = cr.COD_EMPRESA
                       AND u.COD_USUARIO = cr.COD_USUARIO) AS NOM_SAISI_PAR,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = cr.COD_EMPRESA
                       AND u.COD_USUARIO = cr.COD_OFICIAL) AS NOM_AGENT_CREDIT
            FROM PR.PR_CREDITOS cr
            LEFT JOIN CC.CC_CUENTA_EFECTIVO cc
                ON cc.COD_EMPRESA = cr.COD_EMPRESA AND cc.NUM_CUENTA = cr.ID_CUENTA
            LEFT JOIN CL.CL_CLIENTES cl
                ON cl.COD_EMPRESA = cr.COD_EMPRESA AND cl.COD_CLIENTE = cr.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = cr.COD_EMPRESA AND ag.COD_AGENCIA = cr.COD_AGENCIA
            WHERE cr.IND_ESTADO IN ('I', 'J', 'D')
              AND (   cr.ID_CUENTA IS NULL
                   OR LTRIM(RTRIM(cr.ID_CUENTA)) = ''
                   OR LEN(cr.ID_CUENTA) < 6
                   OR SUBSTRING(cr.ID_CUENTA, 4, 3) NOT IN (%TYPES%)
                   OR cc.NUM_CUENTA IS NULL
                   OR cc.COD_CLIENTE <> cr.COD_CLIENTE
                   OR cc.IND_ESTADO <> 'A')
            ORDER BY cr.COD_AGENCIA, cr.NUM_CREDITO
            """;

    /** Les types de compte admis comme compte de remboursement : courant et epargne. */
    @org.springframework.beans.factory.annotation.Value("${saf.compte-remboursement.types:014,011}")
    private String typesCompteAutorises;

    /**
     * Credits dont le compte de remboursement est mal adosse, lus dans la base de PRODUCTION.
     * La cible est forcee ici comme pour les credits negatifs : la surveillance tourne sans
     * requete HTTP, et la sauvegarde de la veille ne verrait pas la saisie de ce matin.
     */
    public List<io.digiservices.clients.portefeuille.CompteMalAdosseDto> findComptesMalAdosses() {
        String sql = SQL_COMPTES_MAL_ADOSSES.replace("%TYPES%", listeTypes(typesCompteAutorises));
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            return execute("portefeuille.comptesMalAdosses", () -> primary.query(sql,
                    new MapSqlParameterSource(),
                    (rs, n) -> new io.digiservices.clients.portefeuille.CompteMalAdosseDto(
                            str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"), rs.getLong("NUM_CREDITO"),
                            str(rs, "COD_CLIENTE"), str(rs, "NOM_CLIENTE"),
                            entier(rs, "TIP_CREDITO"),
                            rs.getBigDecimal("MON_CREDITO"), rs.getBigDecimal("MON_SALDO"),
                            str(rs, "IND_ESTADO"),
                            dt(rs, "FEC_APERTURA"), dt(rs, "FEC_VENCIMIENTO"),
                            str(rs, "ID_CUENTA"), str(rs, "TYPE_COMPTE"), str(rs, "FAMILLE"),
                            str(rs, "COMPTE_CLIENT"), str(rs, "COMPTE_AGENCIA"),
                            str(rs, "COMPTE_ETAT"), rs.getBigDecimal("COMPTE_SOLDE"),
                            str(rs, "SAISI_PAR"), ts(rs, "DATE_SAISIE"), str(rs, "AGENT_CREDIT"),
                            str(rs, "NOM_SAISI_PAR"), str(rs, "NOM_AGENT_CREDIT"))));
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    // ==================== Credits clotures avec reste du (DSIG, 15/12/2026) ====================

    /**
     * Les credits que SAF2000 a clotures (etat C, solde nul) alors que leur plan garde un reste
     * du. Reprise de la requete de reference validee sur SAF le 15/12/2026, avec les complements
     * d'usage dans ce depot : agence et noms des usagers ({@code SG.SG_USUARIOS}), agent porteur.
     *
     * <p>Trois precautions, toutes voulues :</p>
     * <ul>
     *   <li>le filtre sur la cloture ({@code clos}) passe AVANT le calcul des restes :
     *       {@code PR_PLAN_PAGOS} est volumineuse, on ne la lit que pour les credits clos depuis
     *       la date de depart ;</li>
     *   <li>le reste ne somme que les echeances a l'etat {@code A} : sur une echeance a l'etat
     *       {@code C}, les colonnes {@code SAL_*} reprennent les montants d'origine ;</li>
     *   <li>les {@code OUTER APPLY ... TOP 1} ramenent une seule ligne par credit : une jointure
     *       ordinaire sur les mouvements ou les prelevements multiplierait les lignes.</li>
     * </ul>
     *
     * <p>{@code PR_BIT_PAGO_MASIVO} est jointe sur le seul numero de credit, comme dans la requete
     * de reference : la presence d'une colonne {@code COD_EMPRESA} n'y est pas confirmee.</p>
     *
     * <p>La famille et les indicateurs ne sont PAS calcules ici : {@link
     * io.digiservices.clients.portefeuille.CreditClotureResteDuRegle} le fait en Java, la meme
     * regle servant a la verification a l'unite.</p>
     */
    static final String SQL_CREDITS_CLOTURES_RESTE_DU = """
            WITH clos AS (
              SELECT C.COD_EMPRESA, C.COD_AGENCIA, C.NUM_CREDITO, C.COD_CLIENTE, C.TIP_CREDITO,
                     C.MON_CREDITO, C.FEC_APERTURA, C.FEC_VENCIMIENTO, C.FEC_CANCELACION,
                     C.ID_CUENTA, C.COD_USUARIO, C.FEC_ADICION, C.COD_OFICIAL
              FROM PR.PR_CREDITOS C
              WHERE C.IND_ESTADO = 'C' AND C.MON_SALDO = 0
                AND C.FEC_CANCELACION >= :dateDebut
            ), c AS (
              SELECT clos.*, P.NB_ECHEANCES, P.RESTE_CAPITAL, P.RESTE_INTERETS, P.RESTE_AUTRES
              FROM clos
              CROSS APPLY (
                SELECT COUNT(*) AS NB_ECHEANCES,
                       SUM(ISNULL(PP.SAL_PRINCIPAL, 0)) AS RESTE_CAPITAL,
                       SUM(ISNULL(PP.SAL_INT, 0))       AS RESTE_INTERETS,
                       SUM(ISNULL(PP.SAL_COMISION, 0) + ISNULL(PP.SAL_POLIZA, 0)) AS RESTE_AUTRES
                FROM PR.PR_PLAN_PAGOS PP
                WHERE PP.COD_EMPRESA = clos.COD_EMPRESA AND PP.NUM_CREDITO = clos.NUM_CREDITO
                  AND PP.IND_ESTADO = 'A' AND PP.NUM_CUOTA <> 0
              ) P
              WHERE P.NB_ECHEANCES > 0
                AND P.RESTE_CAPITAL >= 0 AND P.RESTE_INTERETS >= 0
                AND P.RESTE_CAPITAL + P.RESTE_INTERETS + P.RESTE_AUTRES > :seuil
            )
            SELECT c.COD_AGENCIA, ag.DES_AGENCIA, c.NUM_CREDITO, c.COD_CLIENTE, CL.NOM_CLIENTE,
                   c.TIP_CREDITO, c.MON_CREDITO, c.FEC_APERTURA, c.FEC_VENCIMIENTO, c.FEC_CANCELACION,
                   c.ID_CUENTA, c.COD_USUARIO, c.FEC_ADICION, c.COD_OFICIAL,
                   c.NB_ECHEANCES, c.RESTE_CAPITAL, c.RESTE_INTERETS, c.RESTE_AUTRES,
                   ISNULL(pay.CAPITAL_PAYE, 0) AS CAPITAL_PAYE,
                   ISNULL(pay.NB_PAIEMENTS, 0) AS NB_PAIEMENTS,
                   m.TIP_TRANSACCION AS TYPE_DERNIERE_OP, m.FEC_MOVIMIENTO AS DATE_DERNIERE_OP,
                   m.MON_MOVIMIENTO AS MONTANT_DERNIERE_OP, m.COD_AGENCIA_MOV AS AGENCE_DERNIERE_OP,
                   b.MON_ADEUDADO AS PRELEVEMENT_DU, b.MON_PAGO AS PRELEVEMENT_PAYE,
                   nx.NUM_CREDITO AS CREDIT_SUIVANT,
                   cc.SAL_DISPONIBLE AS SOLDE_COMPTE_REMB,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = c.COD_EMPRESA
                       AND u.COD_USUARIO = c.COD_USUARIO) AS NOM_SAISI_PAR,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = c.COD_EMPRESA
                       AND u.COD_USUARIO = c.COD_OFICIAL) AS NOM_AGENT_CREDIT
            FROM c
            LEFT JOIN CL.CL_CLIENTES CL
                   ON CL.COD_EMPRESA = c.COD_EMPRESA AND CL.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                   ON ag.COD_EMPRESA = c.COD_EMPRESA AND ag.COD_AGENCIA = c.COD_AGENCIA
            OUTER APPLY (SELECT SUM(r.MON_PRINCIPAL) AS CAPITAL_PAYE, COUNT(*) AS NB_PAIEMENTS
                         FROM PR.PR_RECIBOS r
                         WHERE r.COD_EMPRESA = c.COD_EMPRESA AND r.NUM_CREDITO = c.NUM_CREDITO
                           AND r.TIP_TRANSACCION <> 3) pay
            OUTER APPLY (SELECT TOP 1 mv.TIP_TRANSACCION, mv.FEC_MOVIMIENTO, mv.MON_MOVIMIENTO,
                                mv.COD_AGENCIA_MOV
                         FROM PR.PR_MOVIMIENTOS mv
                         WHERE mv.COD_EMPRESA = c.COD_EMPRESA AND mv.NUM_CREDITO = c.NUM_CREDITO
                           AND mv.TIP_TRANSACCION NOT IN (1, 31)
                         ORDER BY mv.FEC_MOVIMIENTO DESC, mv.NUM_MOVIMIENTO DESC) m
            OUTER APPLY (SELECT TOP 1 bp.MON_ADEUDADO, bp.MON_PAGO
                         FROM PR.PR_BIT_PAGO_MASIVO bp
                         WHERE bp.NUM_CREDITO = c.NUM_CREDITO
                         ORDER BY bp.FEC_REGISTRO DESC) b
            OUTER APPLY (SELECT TOP 1 n.NUM_CREDITO
                         FROM PR.PR_CREDITOS n
                         WHERE n.COD_EMPRESA = c.COD_EMPRESA AND n.COD_CLIENTE = c.COD_CLIENTE
                           AND n.NUM_CREDITO <> c.NUM_CREDITO
                           AND n.FEC_APERTURA BETWEEN DATEADD(DAY, -15, c.FEC_CANCELACION)
                                                  AND DATEADD(DAY, 15, c.FEC_CANCELACION)
                         ORDER BY ABS(DATEDIFF(DAY, c.FEC_CANCELACION, n.FEC_APERTURA))) nx
            LEFT JOIN CC.CC_CUENTA_EFECTIVO cc
                   ON cc.COD_EMPRESA = c.COD_EMPRESA AND cc.NUM_CUENTA = c.ID_CUENTA
            ORDER BY c.COD_AGENCIA, c.NUM_CREDITO
            """;

    /**
     * Credits clotures avec reste du, lus dans la base de PRODUCTION : la regularisation se fait
     * juste apres la cloture, tant que l'argent est encore sur le compte, et la sauvegarde de la
     * veille arriverait trop tard. Delai long ({@code lent}) : la requete parcourt le plan de
     * paiement de tous les credits clos depuis la date de depart.
     */
    public List<io.digiservices.clients.portefeuille.CreditClotureResteDuDto> findCreditsCloturesResteDu(
            LocalDate dateDebut, BigDecimal seuil) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            MapSqlParameterSource p = new MapSqlParameterSource()
                    .addValue("dateDebut", java.sql.Date.valueOf(dateDebut))
                    .addValue("seuil", seuil);
            return execute("portefeuille.creditsCloturesResteDu", () -> lent.query(
                    SQL_CREDITS_CLOTURES_RESTE_DU, p, (rs, n) ->
                            io.digiservices.clients.portefeuille.CreditClotureResteDuRegle.completer(
                                    io.digiservices.clients.portefeuille.CreditClotureResteDuDto.builder()
                                            .codAgencia(str(rs, "COD_AGENCIA")).desAgencia(str(rs, "DES_AGENCIA"))
                                            .numCredito(rs.getLong("NUM_CREDITO"))
                                            .codCliente(str(rs, "COD_CLIENTE")).nomCliente(str(rs, "NOM_CLIENTE"))
                                            .tipCredito(entier(rs, "TIP_CREDITO"))
                                            .monCredito(rs.getBigDecimal("MON_CREDITO"))
                                            .fecApertura(dt(rs, "FEC_APERTURA"))
                                            .fecVencimiento(dt(rs, "FEC_VENCIMIENTO"))
                                            .fecCancelacion(dt(rs, "FEC_CANCELACION"))
                                            .idCuenta(str(rs, "ID_CUENTA"))
                                            .nbEcheances(entier(rs, "NB_ECHEANCES"))
                                            .resteCapital(rs.getBigDecimal("RESTE_CAPITAL"))
                                            .resteInterets(rs.getBigDecimal("RESTE_INTERETS"))
                                            .resteAutres(rs.getBigDecimal("RESTE_AUTRES"))
                                            .capitalPaye(rs.getBigDecimal("CAPITAL_PAYE"))
                                            .nbPaiements(entier(rs, "NB_PAIEMENTS"))
                                            .typeDerniereOp(entier(rs, "TYPE_DERNIERE_OP"))
                                            .dateDerniereOp(dt(rs, "DATE_DERNIERE_OP"))
                                            .montantDerniereOp(rs.getBigDecimal("MONTANT_DERNIERE_OP"))
                                            .agenceDerniereOp(str(rs, "AGENCE_DERNIERE_OP"))
                                            .prelevementDu(rs.getBigDecimal("PRELEVEMENT_DU"))
                                            .prelevementPaye(rs.getBigDecimal("PRELEVEMENT_PAYE"))
                                            .creditSuivant(entierLong(rs, "CREDIT_SUIVANT"))
                                            .soldeCompteRemb(rs.getBigDecimal("SOLDE_COMPTE_REMB"))
                                            .saisiPar(str(rs, "COD_USUARIO")).dateSaisie(ts(rs, "FEC_ADICION"))
                                            .agentCredit(str(rs, "COD_OFICIAL"))
                                            .nomSaisiPar(str(rs, "NOM_SAISI_PAR"))
                                            .nomAgentCredit(str(rs, "NOM_AGENT_CREDIT"))
                                            .build())));
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    // ==================== Credits vivants sans echeancier (DSIG, 28/12/2026) ====================

    /**
     * Les credits vivants (etat D) qui portent un solde alors que leur plan n'a plus rien a
     * appeler. Mesure du 28/12/2026 sur la production : 342 credits, 1,03 milliard GNF.
     *
     * <p>Trois constats, repris a l'identique par {@link
     * io.digiservices.clients.portefeuille.CreditSansEcheancierRegle#enAnomalie} :</p>
     * <ul>
     *   <li>aucune echeance ouverte ;</li>
     *   <li>des echeances ouvertes qui ne portent plus ni capital, ni interets, ni frais ;</li>
     *   <li>un plan plus court que {@code CANT_CUOTAS} dont la derniere ligne est deja echue, et
     *       qui laisse plus que le seuil sans echeance.</li>
     * </ul>
     *
     * <p>Un plan incomplet dont la derniere ligne n'est PAS echue n'est pas retenu : SAF ne cree
     * que la premiere ligne a l'octroi et complete le plan a la premiere echeance.</p>
     *
     * <p>Precautions :</p>
     * <ul>
     *   <li>le plan et les recus sont joints avec {@code COD_AGENCIA} : {@code PR_RECIBOS} porte
     *       des recus d'un autre credit sous le meme numero (486888, agence 612) ;</li>
     *   <li>le filtre sur les credits vivants passe AVANT la lecture du plan ;</li>
     *   <li>les lectures annexes ne sont faites que pour les credits retenus, en
     *       {@code OUTER APPLY ... TOP 1}.</li>
     * </ul>
     */
    static final String SQL_CREDITS_SANS_ECHEANCIER = """
            WITH vivants AS (
              SELECT C.COD_EMPRESA, C.COD_AGENCIA, C.NUM_CREDITO, C.COD_CLIENTE, C.TIP_CREDITO,
                     C.IND_ESTADO, C.MON_CREDITO, C.MON_SALDO, C.CANT_CUOTAS,
                     C.FEC_APERTURA, C.FEC_VENCIMIENTO,
                     C.ID_CUENTA, C.COD_USUARIO, C.FEC_ADICION, C.COD_OFICIAL
              FROM PR.PR_CREDITOS C
              WHERE C.IND_ESTADO = 'D' AND C.MON_SALDO > :seuil
            ), c AS (
              SELECT vivants.*, P.NB_LIGNES, P.NB_OUVERTES, P.CAPITAL_OUVERT, P.RESTE_OUVERT,
                     P.DERNIERE_ECHEANCE, P.DERNIERE_FERMETURE
              FROM vivants
              CROSS APPLY (
                SELECT COUNT(*) AS NB_LIGNES,
                       ISNULL(SUM(CASE WHEN PP.IND_ESTADO = 'A' THEN 1 ELSE 0 END), 0) AS NB_OUVERTES,
                       ISNULL(SUM(CASE WHEN PP.IND_ESTADO = 'A'
                                       THEN ISNULL(PP.SAL_PRINCIPAL, 0) ELSE 0 END), 0) AS CAPITAL_OUVERT,
                       ISNULL(SUM(CASE WHEN PP.IND_ESTADO = 'A'
                                       THEN ISNULL(PP.SAL_PRINCIPAL, 0) + ISNULL(PP.SAL_INT, 0)
                                          + ISNULL(PP.SAL_COMISION, 0) + ISNULL(PP.SAL_POLIZA, 0)
                                       ELSE 0 END), 0) AS RESTE_OUVERT,
                       MAX(PP.FEC_CUOTA) AS DERNIERE_ECHEANCE,
                       MAX(PP.FEC_CANCELACION) AS DERNIERE_FERMETURE
                FROM PR.PR_PLAN_PAGOS PP
                WHERE PP.COD_EMPRESA = vivants.COD_EMPRESA AND PP.COD_AGENCIA = vivants.COD_AGENCIA
                  AND PP.NUM_CREDITO = vivants.NUM_CREDITO AND PP.NUM_CUOTA <> 0
              ) P
              WHERE P.NB_OUVERTES = 0
                 OR P.RESTE_OUVERT <= 0
                 OR (P.NB_LIGNES < vivants.CANT_CUOTAS AND P.DERNIERE_ECHEANCE < :aujourdhui
                     AND vivants.MON_SALDO - P.CAPITAL_OUVERT > :seuil)
            )
            SELECT c.COD_AGENCIA, ag.DES_AGENCIA, c.NUM_CREDITO, c.COD_CLIENTE, CL.NOM_CLIENTE,
                   c.TIP_CREDITO, c.IND_ESTADO, c.MON_CREDITO, c.MON_SALDO, c.CANT_CUOTAS,
                   c.FEC_APERTURA, c.FEC_VENCIMIENTO,
                   c.ID_CUENTA, c.COD_USUARIO, c.FEC_ADICION, c.COD_OFICIAL,
                   c.NB_LIGNES, c.NB_OUVERTES, c.CAPITAL_OUVERT, c.RESTE_OUVERT,
                   c.DERNIERE_ECHEANCE, c.DERNIERE_FERMETURE,
                   ISNULL(pay.CAPITAL_PAYE, 0) AS CAPITAL_PAYE,
                   ISNULL(pay.NB_PAIEMENTS, 0) AS NB_PAIEMENTS,
                   m.TIP_TRANSACCION AS TYPE_DERNIERE_OP, m.FEC_MOVIMIENTO AS DATE_DERNIERE_OP,
                   m.MON_MOVIMIENTO AS MONTANT_DERNIERE_OP, m.COD_AGENCIA_MOV AS AGENCE_DERNIERE_OP,
                   b.MON_ADEUDADO AS PRELEVEMENT_DU, b.MON_PAGO AS PRELEVEMENT_PAYE,
                   cc.SAL_DISPONIBLE AS SOLDE_COMPTE_REMB,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = c.COD_EMPRESA
                       AND u.COD_USUARIO = c.COD_USUARIO) AS NOM_SAISI_PAR,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = c.COD_EMPRESA
                       AND u.COD_USUARIO = c.COD_OFICIAL) AS NOM_AGENT_CREDIT
            FROM c
            LEFT JOIN CL.CL_CLIENTES CL
                   ON CL.COD_EMPRESA = c.COD_EMPRESA AND CL.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                   ON ag.COD_EMPRESA = c.COD_EMPRESA AND ag.COD_AGENCIA = c.COD_AGENCIA
            OUTER APPLY (SELECT SUM(r.MON_PRINCIPAL) AS CAPITAL_PAYE, COUNT(*) AS NB_PAIEMENTS
                         FROM PR.PR_RECIBOS r
                         WHERE r.COD_EMPRESA = c.COD_EMPRESA AND r.COD_AGENCIA = c.COD_AGENCIA
                           AND r.NUM_CREDITO = c.NUM_CREDITO
                           AND r.TIP_TRANSACCION <> 3) pay
            OUTER APPLY (SELECT TOP 1 mv.TIP_TRANSACCION, mv.FEC_MOVIMIENTO, mv.MON_MOVIMIENTO,
                                mv.COD_AGENCIA_MOV
                         FROM PR.PR_MOVIMIENTOS mv
                         WHERE mv.COD_EMPRESA = c.COD_EMPRESA AND mv.NUM_CREDITO = c.NUM_CREDITO
                           AND mv.TIP_TRANSACCION NOT IN (1, 31)
                         ORDER BY mv.FEC_MOVIMIENTO DESC, mv.NUM_MOVIMIENTO DESC) m
            OUTER APPLY (SELECT TOP 1 bp.MON_ADEUDADO, bp.MON_PAGO
                         FROM PR.PR_BIT_PAGO_MASIVO bp
                         WHERE bp.NUM_CREDITO = c.NUM_CREDITO
                         ORDER BY bp.FEC_REGISTRO DESC) b
            LEFT JOIN CC.CC_CUENTA_EFECTIVO cc
                   ON cc.COD_EMPRESA = c.COD_EMPRESA AND cc.NUM_CUENTA = c.ID_CUENTA
            ORDER BY c.COD_AGENCIA, c.NUM_CREDITO
            """;

    /**
     * Credits vivants sans echeancier, lus dans la base de PRODUCTION comme les credits clotures
     * avec reste du : l'anomalie nait a un paiement, et c'est juste apres qu'elle se corrige le
     * mieux. Delai long ({@code lent}) : la requete lit le plan de tous les credits vivants.
     *
     * @param aujourdhui la date du jour, fournie par l'appelant : elle dit si la derniere ligne
     *                   d'un plan incomplet est deja echue
     */
    public List<io.digiservices.clients.portefeuille.CreditClotureResteDuDto> findCreditsSansEcheancier(
            BigDecimal seuil, LocalDate aujourdhui) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            MapSqlParameterSource p = new MapSqlParameterSource()
                    .addValue("seuil", seuil)
                    .addValue("aujourdhui", java.sql.Date.valueOf(aujourdhui));
            return execute("portefeuille.creditsSansEcheancier", () -> lent.query(
                    SQL_CREDITS_SANS_ECHEANCIER, p, (rs, n) ->
                            io.digiservices.clients.portefeuille.CreditSansEcheancierRegle.completer(
                                    io.digiservices.clients.portefeuille.CreditClotureResteDuDto.builder()
                                            .codAgencia(str(rs, "COD_AGENCIA")).desAgencia(str(rs, "DES_AGENCIA"))
                                            .numCredito(rs.getLong("NUM_CREDITO"))
                                            .codCliente(str(rs, "COD_CLIENTE")).nomCliente(str(rs, "NOM_CLIENTE"))
                                            .tipCredito(entier(rs, "TIP_CREDITO"))
                                            .indEstado(str(rs, "IND_ESTADO"))
                                            .monCredito(rs.getBigDecimal("MON_CREDITO"))
                                            .monSaldo(rs.getBigDecimal("MON_SALDO"))
                                            .nbEcheancesPrevues(entier(rs, "CANT_CUOTAS"))
                                            .fecApertura(dt(rs, "FEC_APERTURA"))
                                            .fecVencimiento(dt(rs, "FEC_VENCIMIENTO"))
                                            .idCuenta(str(rs, "ID_CUENTA"))
                                            .nbLignesPlan(entier(rs, "NB_LIGNES"))
                                            .nbEcheances(entier(rs, "NB_OUVERTES"))
                                            .capitalOuvert(rs.getBigDecimal("CAPITAL_OUVERT"))
                                            .derniereEcheance(dt(rs, "DERNIERE_ECHEANCE"))
                                            .derniereFermeture(dt(rs, "DERNIERE_FERMETURE"))
                                            .capitalPaye(rs.getBigDecimal("CAPITAL_PAYE"))
                                            .nbPaiements(entier(rs, "NB_PAIEMENTS"))
                                            .typeDerniereOp(entier(rs, "TYPE_DERNIERE_OP"))
                                            .dateDerniereOp(dt(rs, "DATE_DERNIERE_OP"))
                                            .montantDerniereOp(rs.getBigDecimal("MONTANT_DERNIERE_OP"))
                                            .agenceDerniereOp(str(rs, "AGENCE_DERNIERE_OP"))
                                            .prelevementDu(rs.getBigDecimal("PRELEVEMENT_DU"))
                                            .prelevementPaye(rs.getBigDecimal("PRELEVEMENT_PAYE"))
                                            .soldeCompteRemb(rs.getBigDecimal("SOLDE_COMPTE_REMB"))
                                            .saisiPar(str(rs, "COD_USUARIO")).dateSaisie(ts(rs, "FEC_ADICION"))
                                            .agentCredit(str(rs, "COD_OFICIAL"))
                                            .nomSaisiPar(str(rs, "NOM_SAISI_PAR"))
                                            .nomAgentCredit(str(rs, "NOM_AGENT_CREDIT"))
                                            .build(),
                                    rs.getBigDecimal("RESTE_OUVERT"), seuil)));
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /**
     * Credits clos dont le capital decaisse n'a pas ete encaisse en totalite (DSIG, 28/12/2026).
     *
     * <p>Aucun temoin n'est fiable seul : {@code PR_RECIBOS} est incomplet (il manque encore des
     * recus en 2026), {@code PR_MOVIMIENTOS} garde des operations en double. Le capital encaisse
     * est le PLUS GRAND des deux totaux ; le credit n'est retenu que si ni l'un ni l'autre ne
     * montre le capital encaisse :</p>
     * <pre>manque = MON_DESEMBOLSADO - MAX(recus hors type 3, mouvements 4, 7, 11 et 40)</pre>
     *
     * <p>Precautions :</p>
     * <ul>
     *   <li>recus, mouvements et plan sont joints avec {@code COD_AGENCIA} : un autre credit peut
     *       porter le meme numero dans une autre agence (704/487341 et 714/487341) ;</li>
     *   <li>un credit qui garde une echeance ouverte est laisse au premier volet ;</li>
     *   <li>le filtre sur les credits clos passe AVANT la lecture des temoins, et les lectures
     *       annexes ne sont faites que pour les credits retenus.</li>
     * </ul>
     */
    static final String SQL_CREDITS_CAPITAL_NON_ENCAISSE = """
            WITH clos AS (
              SELECT C.COD_EMPRESA, C.COD_AGENCIA, C.NUM_CREDITO, C.COD_CLIENTE, C.TIP_CREDITO,
                     C.IND_ESTADO, C.MON_CREDITO, C.MON_SALDO, C.CANT_CUOTAS,
                     ISNULL(C.MON_DESEMBOLSADO, 0) AS MON_DESEMBOLSADO,
                     C.FEC_APERTURA, C.FEC_VENCIMIENTO, C.FEC_CANCELACION,
                     C.ID_CUENTA, C.COD_USUARIO, C.FEC_ADICION, C.COD_OFICIAL
              FROM PR.PR_CREDITOS C
              WHERE C.IND_ESTADO = 'C' AND C.FEC_CANCELACION >= :dateDebut
                AND C.FEC_APERTURA >= :ouvertureDebut
                AND ISNULL(C.MON_DESEMBOLSADO, 0) > :seuil
            ), t AS (
              SELECT clos.*,
                     ISNULL(ra.CAPITAL, 0) AS CAPITAL_RECUS, ISNULL(ra.NB, 0) AS NB_RECUS,
                     ra.DERNIER AS DERNIER_RECU,
                     ISNULL(mv.CAPITAL, 0) AS CAPITAL_MOUVEMENTS
              FROM clos
              OUTER APPLY (SELECT SUM(ISNULL(r.MON_PRINCIPAL, 0)) AS CAPITAL, COUNT(*) AS NB,
                                  MAX(r.FEC_RECIBO) AS DERNIER
                           FROM PR.PR_RECIBOS r
                           WHERE r.COD_EMPRESA = clos.COD_EMPRESA AND r.COD_AGENCIA = clos.COD_AGENCIA
                             AND r.NUM_CREDITO = clos.NUM_CREDITO
                             AND r.TIP_TRANSACCION <> 3) ra
              OUTER APPLY (SELECT SUM(ISNULL(v.MON_PRINCIPAL, 0)) AS CAPITAL
                           FROM PR.PR_MOVIMIENTOS v
                           WHERE v.COD_EMPRESA = clos.COD_EMPRESA AND v.COD_AGENCIA = clos.COD_AGENCIA
                             AND v.NUM_CREDITO = clos.NUM_CREDITO
                             AND v.TIP_TRANSACCION IN (4, 7, 11, 40)) mv
            ), c AS (
              SELECT t.*, ISNULL(P.NB_LIGNES, 0) AS NB_LIGNES,
                     ISNULL(P.CAPITAL_PLAN_FERME, 0) AS CAPITAL_PLAN_FERME,
                     P.DERNIERE_ECHEANCE, P.DERNIERE_FERMETURE
              FROM t
              OUTER APPLY (
                SELECT COUNT(*) AS NB_LIGNES,
                       SUM(CASE WHEN PP.IND_ESTADO = 'A' THEN 1 ELSE 0 END) AS NB_OUVERTES,
                       SUM(CASE WHEN PP.IND_ESTADO = 'C' AND PP.SAL_PRINCIPAL > 0
                                THEN PP.SAL_PRINCIPAL ELSE 0 END) AS CAPITAL_PLAN_FERME,
                       MAX(PP.FEC_CUOTA) AS DERNIERE_ECHEANCE,
                       MAX(PP.FEC_CANCELACION) AS DERNIERE_FERMETURE
                FROM PR.PR_PLAN_PAGOS PP
                WHERE PP.COD_EMPRESA = t.COD_EMPRESA AND PP.COD_AGENCIA = t.COD_AGENCIA
                  AND PP.NUM_CREDITO = t.NUM_CREDITO AND PP.NUM_CUOTA <> 0
              ) P
              WHERE t.MON_DESEMBOLSADO
                    - CASE WHEN t.CAPITAL_RECUS >= t.CAPITAL_MOUVEMENTS
                           THEN t.CAPITAL_RECUS ELSE t.CAPITAL_MOUVEMENTS END > :seuil
                AND ISNULL(P.NB_OUVERTES, 0) = 0
            )
            SELECT c.COD_AGENCIA, ag.DES_AGENCIA, c.NUM_CREDITO, c.COD_CLIENTE, CL.NOM_CLIENTE,
                   c.TIP_CREDITO, c.IND_ESTADO, c.MON_CREDITO, c.MON_SALDO, c.CANT_CUOTAS,
                   c.MON_DESEMBOLSADO, c.FEC_APERTURA, c.FEC_VENCIMIENTO, c.FEC_CANCELACION,
                   c.ID_CUENTA, c.COD_USUARIO, c.FEC_ADICION, c.COD_OFICIAL,
                   c.CAPITAL_RECUS, c.NB_RECUS, c.DERNIER_RECU, c.CAPITAL_MOUVEMENTS,
                   c.NB_LIGNES, c.CAPITAL_PLAN_FERME, c.DERNIERE_ECHEANCE, c.DERNIERE_FERMETURE,
                   dr.TIP_TRANSACCION AS TYPE_DERNIER_RECU,
                   m.TIP_TRANSACCION AS TYPE_DERNIERE_OP, m.FEC_MOVIMIENTO AS DATE_DERNIERE_OP,
                   m.MON_MOVIMIENTO AS MONTANT_DERNIERE_OP, m.COD_AGENCIA_MOV AS AGENCE_DERNIERE_OP,
                   b.MON_ADEUDADO AS PRELEVEMENT_DU, b.MON_PAGO AS PRELEVEMENT_PAYE,
                   nx.NUM_CREDITO AS CREDIT_SUIVANT,
                   cc.SAL_DISPONIBLE AS SOLDE_COMPTE_REMB,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = c.COD_EMPRESA
                       AND u.COD_USUARIO = c.COD_USUARIO) AS NOM_SAISI_PAR,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = c.COD_EMPRESA
                       AND u.COD_USUARIO = c.COD_OFICIAL) AS NOM_AGENT_CREDIT
            FROM c
            LEFT JOIN CL.CL_CLIENTES CL
                   ON CL.COD_EMPRESA = c.COD_EMPRESA AND CL.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                   ON ag.COD_EMPRESA = c.COD_EMPRESA AND ag.COD_AGENCIA = c.COD_AGENCIA
            OUTER APPLY (SELECT TOP 1 r.TIP_TRANSACCION
                         FROM PR.PR_RECIBOS r
                         WHERE r.COD_EMPRESA = c.COD_EMPRESA AND r.COD_AGENCIA = c.COD_AGENCIA
                           AND r.NUM_CREDITO = c.NUM_CREDITO
                           AND r.TIP_TRANSACCION <> 3
                         ORDER BY r.FEC_RECIBO DESC, r.NUM_SECUENCIA DESC) dr
            OUTER APPLY (SELECT TOP 1 mv.TIP_TRANSACCION, mv.FEC_MOVIMIENTO, mv.MON_MOVIMIENTO,
                                mv.COD_AGENCIA_MOV
                         FROM PR.PR_MOVIMIENTOS mv
                         WHERE mv.COD_EMPRESA = c.COD_EMPRESA AND mv.NUM_CREDITO = c.NUM_CREDITO
                           AND mv.TIP_TRANSACCION NOT IN (1, 31)
                         ORDER BY mv.FEC_MOVIMIENTO DESC, mv.NUM_MOVIMIENTO DESC) m
            OUTER APPLY (SELECT TOP 1 bp.MON_ADEUDADO, bp.MON_PAGO
                         FROM PR.PR_BIT_PAGO_MASIVO bp
                         WHERE bp.NUM_CREDITO = c.NUM_CREDITO
                         ORDER BY bp.FEC_REGISTRO DESC) b
            OUTER APPLY (SELECT TOP 1 n.NUM_CREDITO
                         FROM PR.PR_CREDITOS n
                         WHERE n.COD_EMPRESA = c.COD_EMPRESA AND n.COD_CLIENTE = c.COD_CLIENTE
                           AND n.NUM_CREDITO <> c.NUM_CREDITO
                           AND n.FEC_APERTURA BETWEEN DATEADD(DAY, -15, c.FEC_CANCELACION)
                                                  AND DATEADD(DAY, 15, c.FEC_CANCELACION)
                         ORDER BY ABS(DATEDIFF(DAY, c.FEC_CANCELACION, n.FEC_APERTURA))) nx
            LEFT JOIN CC.CC_CUENTA_EFECTIVO cc
                   ON cc.COD_EMPRESA = c.COD_EMPRESA AND cc.NUM_CUENTA = c.ID_CUENTA
            ORDER BY c.COD_AGENCIA, c.NUM_CREDITO
            """;

    /**
     * Credits clos dont le capital n'a pas ete encaisse, lus dans la base de PRODUCTION comme les
     * deux autres volets. Delai long ({@code lent}) : la requete lit les recus et les mouvements
     * de tous les credits clos depuis {@code dateDebut}.
     *
     * @param dateDebut      les clotures a partir de cette date
     * @param ouvertureDebut les credits ouverts a partir de cette date
     */
    public List<io.digiservices.clients.portefeuille.CreditClotureResteDuDto> findCreditsCapitalNonEncaisse(
            LocalDate dateDebut, LocalDate ouvertureDebut, BigDecimal seuil) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            MapSqlParameterSource p = new MapSqlParameterSource()
                    .addValue("dateDebut", java.sql.Date.valueOf(dateDebut))
                    .addValue("ouvertureDebut", java.sql.Date.valueOf(ouvertureDebut))
                    .addValue("seuil", seuil);
            return execute("portefeuille.creditsCapitalNonEncaisse", () -> lent.query(
                    SQL_CREDITS_CAPITAL_NON_ENCAISSE, p, (rs, n) ->
                            io.digiservices.clients.portefeuille.CreditCapitalNonEncaisseRegle.completer(
                                    io.digiservices.clients.portefeuille.CreditClotureResteDuDto.builder()
                                            .codAgencia(str(rs, "COD_AGENCIA")).desAgencia(str(rs, "DES_AGENCIA"))
                                            .numCredito(rs.getLong("NUM_CREDITO"))
                                            .codCliente(str(rs, "COD_CLIENTE")).nomCliente(str(rs, "NOM_CLIENTE"))
                                            .tipCredito(entier(rs, "TIP_CREDITO"))
                                            .indEstado(str(rs, "IND_ESTADO"))
                                            .monCredito(rs.getBigDecimal("MON_CREDITO"))
                                            .monSaldo(rs.getBigDecimal("MON_SALDO"))
                                            .monDecaisse(rs.getBigDecimal("MON_DESEMBOLSADO"))
                                            .nbEcheancesPrevues(entier(rs, "CANT_CUOTAS"))
                                            .fecApertura(dt(rs, "FEC_APERTURA"))
                                            .fecVencimiento(dt(rs, "FEC_VENCIMIENTO"))
                                            .fecCancelacion(dt(rs, "FEC_CANCELACION"))
                                            .idCuenta(str(rs, "ID_CUENTA"))
                                            .nbLignesPlan(entier(rs, "NB_LIGNES"))
                                            .nbEcheances(0)
                                            .capitalPlanFerme(rs.getBigDecimal("CAPITAL_PLAN_FERME"))
                                            .derniereEcheance(dt(rs, "DERNIERE_ECHEANCE"))
                                            .derniereFermeture(dt(rs, "DERNIERE_FERMETURE"))
                                            .capitalPaye(rs.getBigDecimal("CAPITAL_RECUS"))
                                            .nbPaiements(entier(rs, "NB_RECUS"))
                                            .dernierRecu(dt(rs, "DERNIER_RECU"))
                                            .typeDernierRecu(entier(rs, "TYPE_DERNIER_RECU"))
                                            .capitalMouvements(rs.getBigDecimal("CAPITAL_MOUVEMENTS"))
                                            .typeDerniereOp(entier(rs, "TYPE_DERNIERE_OP"))
                                            .dateDerniereOp(dt(rs, "DATE_DERNIERE_OP"))
                                            .montantDerniereOp(rs.getBigDecimal("MONTANT_DERNIERE_OP"))
                                            .agenceDerniereOp(str(rs, "AGENCE_DERNIERE_OP"))
                                            .prelevementDu(rs.getBigDecimal("PRELEVEMENT_DU"))
                                            .prelevementPaye(rs.getBigDecimal("PRELEVEMENT_PAYE"))
                                            .creditSuivant(entierLong(rs, "CREDIT_SUIVANT"))
                                            .soldeCompteRemb(rs.getBigDecimal("SOLDE_COMPTE_REMB"))
                                            .saisiPar(str(rs, "COD_USUARIO")).dateSaisie(ts(rs, "FEC_ADICION"))
                                            .agentCredit(str(rs, "COD_OFICIAL"))
                                            .nomSaisiPar(str(rs, "NOM_SAISI_PAR"))
                                            .nomAgentCredit(str(rs, "NOM_AGENT_CREDIT"))
                                            .build())));
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /**
     * Le credit d'un dossier de cloture, QUEL QUE SOIT son etat : un credit rouvert depuis la
     * detection doit se voir comme tel. Les agregats sont calcules exactement comme dans la liste,
     * mais en {@code OUTER APPLY} pour que le credit remonte meme sans echeance ouverte — c'est
     * justement le cas d'un plan solde depuis.
     */
    static final String SQL_CLOTURE_DOSSIER_CREDIT = """
            SELECT cr.COD_EMPRESA, cr.COD_AGENCIA, ag.DES_AGENCIA, cr.NUM_CREDITO, cr.COD_CLIENTE,
                   cl.NOM_CLIENTE, cr.MON_CREDITO, cr.MON_SALDO, cr.IND_ESTADO,
                   cr.FEC_APERTURA, cr.FEC_VENCIMIENTO, cr.FEC_CANCELACION, cr.ID_CUENTA,
                   cr.COD_USUARIO, cr.COD_OFICIAL,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = cr.COD_EMPRESA
                       AND u.COD_USUARIO = cr.COD_USUARIO) AS NOM_USUARIO,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = cr.COD_EMPRESA
                       AND u.COD_USUARIO = cr.COD_OFICIAL) AS NOM_OFICIAL,
                   ISNULL(P.NB_ECHEANCES, 0) AS NB_ECHEANCES,
                   ISNULL(P.RESTE_CAPITAL, 0) AS RESTE_CAPITAL,
                   ISNULL(P.RESTE_INTERETS, 0) AS RESTE_INTERETS,
                   ISNULL(P.RESTE_AUTRES, 0) AS RESTE_AUTRES,
                   ISNULL(pay.CAPITAL_PAYE, 0) AS CAPITAL_PAYE,
                   ISNULL(pay.NB_PAIEMENTS, 0) AS NB_PAIEMENTS,
                   m.TIP_TRANSACCION AS TYPE_DERNIERE_OP, m.FEC_MOVIMIENTO AS DATE_DERNIERE_OP,
                   m.MON_MOVIMIENTO AS MONTANT_DERNIERE_OP, m.COD_AGENCIA_MOV AS AGENCE_DERNIERE_OP,
                   b.FEC_REGISTRO AS PRELEVEMENT_DATE,
                   b.MON_ADEUDADO AS PRELEVEMENT_DU, b.MON_PAGO AS PRELEVEMENT_PAYE,
                   CASE WHEN b.NUM_CREDITO IS NULL THEN 0 ELSE 1 END AS PRELEVEMENT_EXISTE,
                   nx.NUM_CREDITO AS CREDIT_SUIVANT,
                   cc.SAL_DISPONIBLE AS SOLDE_COMPTE_REMB, cc.IND_ESTADO AS ETAT_COMPTE_REMB,
                   cr.CANT_CUOTAS,
                   ISNULL(T.NB_LIGNES, 0) AS NB_LIGNES,
                   ISNULL(T.NB_OUVERTES, 0) AS NB_OUVERTES_AGENCE,
                   ISNULL(T.CAPITAL_OUVERT, 0) AS CAPITAL_OUVERT_AGENCE,
                   ISNULL(T.RESTE_OUVERT, 0) AS RESTE_OUVERT_AGENCE,
                   T.DERNIERE_ECHEANCE, T.DERNIERE_FERMETURE,
                   ISNULL(payag.CAPITAL_PAYE, 0) AS CAPITAL_PAYE_AGENCE,
                   ISNULL(cr.MON_DESEMBOLSADO, 0) AS MON_DESEMBOLSADO,
                   payag.DERNIER_RECU AS DERNIER_RECU_AGENCE,
                   drag.TIP_TRANSACCION AS TYPE_DERNIER_RECU_AGENCE,
                   ISNULL(mvag.CAPITAL, 0) AS CAPITAL_MOUVEMENTS_AGENCE,
                   ISNULL(T.CAPITAL_PLAN_FERME, 0) AS CAPITAL_PLAN_FERME
            FROM PR.PR_CREDITOS cr
            LEFT JOIN CL.CL_CLIENTES cl
                   ON cl.COD_EMPRESA = cr.COD_EMPRESA AND cl.COD_CLIENTE = cr.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                   ON ag.COD_EMPRESA = cr.COD_EMPRESA AND ag.COD_AGENCIA = cr.COD_AGENCIA
            OUTER APPLY (
                SELECT COUNT(*) AS NB_ECHEANCES,
                       SUM(ISNULL(PP.SAL_PRINCIPAL, 0)) AS RESTE_CAPITAL,
                       SUM(ISNULL(PP.SAL_INT, 0))       AS RESTE_INTERETS,
                       SUM(ISNULL(PP.SAL_COMISION, 0) + ISNULL(PP.SAL_POLIZA, 0)) AS RESTE_AUTRES
                FROM PR.PR_PLAN_PAGOS PP
                WHERE PP.COD_EMPRESA = cr.COD_EMPRESA AND PP.NUM_CREDITO = cr.NUM_CREDITO
                  AND PP.IND_ESTADO = 'A' AND PP.NUM_CUOTA <> 0
            ) P
            OUTER APPLY (SELECT SUM(r.MON_PRINCIPAL) AS CAPITAL_PAYE, COUNT(*) AS NB_PAIEMENTS
                         FROM PR.PR_RECIBOS r
                         WHERE r.COD_EMPRESA = cr.COD_EMPRESA AND r.NUM_CREDITO = cr.NUM_CREDITO
                           AND r.TIP_TRANSACCION <> 3) pay
            OUTER APPLY (SELECT COUNT(*) AS NB_LIGNES,
                                SUM(CASE WHEN PT.IND_ESTADO = 'A' THEN 1 ELSE 0 END) AS NB_OUVERTES,
                                SUM(CASE WHEN PT.IND_ESTADO = 'A'
                                         THEN ISNULL(PT.SAL_PRINCIPAL, 0) ELSE 0 END) AS CAPITAL_OUVERT,
                                SUM(CASE WHEN PT.IND_ESTADO = 'A'
                                         THEN ISNULL(PT.SAL_PRINCIPAL, 0) + ISNULL(PT.SAL_INT, 0)
                                            + ISNULL(PT.SAL_COMISION, 0) + ISNULL(PT.SAL_POLIZA, 0)
                                         ELSE 0 END) AS RESTE_OUVERT,
                                MAX(PT.FEC_CUOTA) AS DERNIERE_ECHEANCE,
                                MAX(PT.FEC_CANCELACION) AS DERNIERE_FERMETURE,
                                SUM(CASE WHEN PT.IND_ESTADO = 'C' AND PT.SAL_PRINCIPAL > 0
                                         THEN PT.SAL_PRINCIPAL ELSE 0 END) AS CAPITAL_PLAN_FERME
                         FROM PR.PR_PLAN_PAGOS PT
                         WHERE PT.COD_EMPRESA = cr.COD_EMPRESA AND PT.COD_AGENCIA = cr.COD_AGENCIA
                           AND PT.NUM_CREDITO = cr.NUM_CREDITO AND PT.NUM_CUOTA <> 0) T
            OUTER APPLY (SELECT SUM(ra.MON_PRINCIPAL) AS CAPITAL_PAYE, MAX(ra.FEC_RECIBO) AS DERNIER_RECU
                         FROM PR.PR_RECIBOS ra
                         WHERE ra.COD_EMPRESA = cr.COD_EMPRESA AND ra.COD_AGENCIA = cr.COD_AGENCIA
                           AND ra.NUM_CREDITO = cr.NUM_CREDITO
                           AND ra.TIP_TRANSACCION <> 3) payag
            OUTER APPLY (SELECT TOP 1 rd.TIP_TRANSACCION
                         FROM PR.PR_RECIBOS rd
                         WHERE rd.COD_EMPRESA = cr.COD_EMPRESA AND rd.COD_AGENCIA = cr.COD_AGENCIA
                           AND rd.NUM_CREDITO = cr.NUM_CREDITO
                           AND rd.TIP_TRANSACCION <> 3
                         ORDER BY rd.FEC_RECIBO DESC, rd.NUM_SECUENCIA DESC) drag
            OUTER APPLY (SELECT SUM(ISNULL(va.MON_PRINCIPAL, 0)) AS CAPITAL
                         FROM PR.PR_MOVIMIENTOS va
                         WHERE va.COD_EMPRESA = cr.COD_EMPRESA AND va.COD_AGENCIA = cr.COD_AGENCIA
                           AND va.NUM_CREDITO = cr.NUM_CREDITO
                           AND va.TIP_TRANSACCION IN (4, 7, 11, 40)) mvag
            OUTER APPLY (SELECT TOP 1 mv.TIP_TRANSACCION, mv.FEC_MOVIMIENTO, mv.MON_MOVIMIENTO,
                                mv.COD_AGENCIA_MOV
                         FROM PR.PR_MOVIMIENTOS mv
                         WHERE mv.COD_EMPRESA = cr.COD_EMPRESA AND mv.NUM_CREDITO = cr.NUM_CREDITO
                           AND mv.TIP_TRANSACCION NOT IN (1, 31)
                         ORDER BY mv.FEC_MOVIMIENTO DESC, mv.NUM_MOVIMIENTO DESC) m
            OUTER APPLY (SELECT TOP 1 bp.NUM_CREDITO, bp.FEC_REGISTRO, bp.MON_ADEUDADO, bp.MON_PAGO
                         FROM PR.PR_BIT_PAGO_MASIVO bp
                         WHERE bp.NUM_CREDITO = cr.NUM_CREDITO
                         ORDER BY bp.FEC_REGISTRO DESC) b
            OUTER APPLY (SELECT TOP 1 n.NUM_CREDITO
                         FROM PR.PR_CREDITOS n
                         WHERE n.COD_EMPRESA = cr.COD_EMPRESA AND n.COD_CLIENTE = cr.COD_CLIENTE
                           AND n.NUM_CREDITO <> cr.NUM_CREDITO
                           AND cr.FEC_CANCELACION IS NOT NULL
                           AND n.FEC_APERTURA BETWEEN DATEADD(DAY, -15, cr.FEC_CANCELACION)
                                                  AND DATEADD(DAY, 15, cr.FEC_CANCELACION)
                         ORDER BY ABS(DATEDIFF(DAY, cr.FEC_CANCELACION, n.FEC_APERTURA))) nx
            LEFT JOIN CC.CC_CUENTA_EFECTIVO cc
                   ON cc.COD_EMPRESA = cr.COD_EMPRESA AND cc.NUM_CUENTA = cr.ID_CUENTA
            WHERE cr.COD_AGENCIA = :codAgencia AND cr.NUM_CREDITO = :numCredito
            """;

    /** Les echeances encore ouvertes : celles dont le reste est fait. */
    static final String SQL_CLOTURE_ECHEANCES_OUVERTES = """
            SELECT PP.NUM_CUOTA, PP.FEC_CUOTA, PP.SAL_PRINCIPAL, PP.SAL_INT, PP.SAL_COMISION,
                   PP.SAL_POLIZA, PP.IND_ESTADO
            FROM PR.PR_PLAN_PAGOS PP
            WHERE PP.COD_EMPRESA = :codEmpresa AND PP.NUM_CREDITO = :numCredito
              AND PP.IND_ESTADO = 'A' AND PP.NUM_CUOTA <> 0
            ORDER BY PP.NUM_CUOTA
            """;

    /**
     * Les recus du credit, toutes colonnes : seules {@code MON_PRINCIPAL} et
     * {@code TIP_TRANSACCION} sont confirmees, les autres sont lues si elles existent.
     */
    static final String SQL_CLOTURE_RECUS = """
            SELECT r.*
            FROM PR.PR_RECIBOS r
            WHERE r.COD_EMPRESA = :codEmpresa AND r.NUM_CREDITO = :numCredito
            """;

    /**
     * Le compte SAF de digi peut-il modifier PR.PR_CREDITOS en PRODUCTION ? Lu dans le catalogue de
     * SQL Server (HAS_PERMS_BY_NAME), sans rien ecrire : c'est le prealable du retablissement d'un
     * credit cloture. Rend null si SAF ne repond pas, pour ne jamais annoncer un droit a tort.
     */
    public Boolean ecritureCreditosPossible() {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            return execute("portefeuille.ecritureCreditosPossible", () -> {
                Number droit = primary.queryForObject(
                        "SELECT HAS_PERMS_BY_NAME('PR.PR_CREDITOS', 'OBJECT', 'UPDATE')",
                        new MapSqlParameterSource(), Number.class);
                return droit == null ? null : droit.intValue() == 1;
            });
        } catch (Exception e) {
            log.warn("[RETABLISSEMENT] Droit d'ecriture sur PR.PR_CREDITOS illisible : {}", e.getMessage());
            return null;
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /**
     * Le retablissement d'UN credit cloture : MON_SALDO reprend le capital des echeances ouvertes
     * et IND_ESTADO passe de C a D. Une seule instruction, donc atomique : tous les controles sont
     * dans sa clause WHERE et sont juges par SAF au moment meme de l'ecriture.
     *
     * <ul>
     *   <li>le credit est toujours cloture (C) avec un solde nul ;</li>
     *   <li>il garde au moins une echeance ouverte avec un reste du (capital OU interets) ;</li>
     *   <li>le capital ouvert est exactement celui que l'utilisateur a vu ({@code :capitalAttendu}) ;</li>
     *   <li>il ne depasse pas le montant octroye ;</li>
     *   <li>le couple agence / numero ne designe qu'un seul credit.</li>
     * </ul>
     */
    static final String SQL_RETABLIR_CREDIT_CLOTURE = """
            UPDATE cr
               SET cr.MON_SALDO = X.CAPITAL,
                   cr.IND_ESTADO = 'D'
              FROM PR.PR_CREDITOS cr
             CROSS APPLY (
                   SELECT ISNULL(SUM(ISNULL(PP.SAL_PRINCIPAL, 0)), 0) AS CAPITAL,
                          COUNT(*) AS NB,
                          ISNULL(SUM(ISNULL(PP.SAL_PRINCIPAL, 0) + ISNULL(PP.SAL_INT, 0)
                                   + ISNULL(PP.SAL_COMISION, 0) + ISNULL(PP.SAL_POLIZA, 0)), 0) AS RESTE
                     FROM PR.PR_PLAN_PAGOS PP
                    WHERE PP.COD_EMPRESA = cr.COD_EMPRESA AND PP.NUM_CREDITO = cr.NUM_CREDITO
                      AND PP.IND_ESTADO = 'A' AND PP.NUM_CUOTA <> 0) X
             WHERE cr.COD_AGENCIA = :codAgencia AND cr.NUM_CREDITO = :numCredito
               AND cr.IND_ESTADO = 'C' AND cr.MON_SALDO = 0
               AND X.NB > 0 AND X.RESTE > 0
               AND X.CAPITAL = :capitalAttendu
               AND X.CAPITAL <= cr.MON_CREDITO
               AND (SELECT COUNT(*) FROM PR.PR_CREDITOS c2
                     WHERE c2.COD_AGENCIA = cr.COD_AGENCIA AND c2.NUM_CREDITO = cr.NUM_CREDITO) = 1
            """;

    /**
     * Le retour a l'etat initial d'UN credit retabli par digi : MON_SALDO et IND_ESTADO reprennent
     * les valeurs de la photo. Une seule instruction, et elle ne passe que si le credit est reste
     * EXACTEMENT tel que digi l'a laisse :
     *
     * <ul>
     *   <li>etat D et solde egal a celui que digi a ecrit : personne d'autre ne l'a modifie ;</li>
     *   <li>echeancier ouvert identique a la photo (nombre, capital, reste du) : aucune echeance
     *       n'a ete payee ni modifiee ;</li>
     *   <li>meme nombre de recus qu'a la photo : aucun paiement n'a ete impute depuis.</li>
     * </ul>
     */
    static final String SQL_ANNULER_RETABLISSEMENT = """
            UPDATE cr
               SET cr.MON_SALDO = :soldeAvant,
                   cr.IND_ESTADO = :etatAvant
              FROM PR.PR_CREDITOS cr
             CROSS APPLY (
                   SELECT ISNULL(SUM(ISNULL(PP.SAL_PRINCIPAL, 0)), 0) AS CAPITAL,
                          COUNT(*) AS NB,
                          ISNULL(SUM(ISNULL(PP.SAL_PRINCIPAL, 0) + ISNULL(PP.SAL_INT, 0)
                                   + ISNULL(PP.SAL_COMISION, 0) + ISNULL(PP.SAL_POLIZA, 0)), 0) AS RESTE
                     FROM PR.PR_PLAN_PAGOS PP
                    WHERE PP.COD_EMPRESA = cr.COD_EMPRESA AND PP.NUM_CREDITO = cr.NUM_CREDITO
                      AND PP.IND_ESTADO = 'A' AND PP.NUM_CUOTA <> 0) X
             WHERE cr.COD_AGENCIA = :codAgencia AND cr.NUM_CREDITO = :numCredito
               AND cr.IND_ESTADO = 'D' AND cr.MON_SALDO = :soldeEcrit
               AND X.NB = :nbEcheances AND X.CAPITAL = :capitalOuvert AND X.RESTE = :resteTotal
               AND (SELECT COUNT(*) FROM PR.PR_RECIBOS r
                     WHERE r.COD_EMPRESA = cr.COD_EMPRESA AND r.NUM_CREDITO = cr.NUM_CREDITO) = :nbRecus
               AND (SELECT COUNT(*) FROM PR.PR_CREDITOS c2
                     WHERE c2.COD_AGENCIA = cr.COD_AGENCIA AND c2.NUM_CREDITO = cr.NUM_CREDITO) = 1
            """;

    /** Ecrit le retour a l'etat initial dans la PRODUCTION ; 1 = fait, 0 = refuse par SAF. */
    public int annulerRetablissement(String codAgencia, Long numCredito, String etatAvant, BigDecimal soldeAvant,
                                     BigDecimal soldeEcrit, int nbEcheances, BigDecimal capitalOuvert,
                                     BigDecimal resteTotal, int nbRecus) {
        if (!"C".equalsIgnoreCase(etatAvant)) {
            throw new IllegalArgumentException("Etat initial inattendu : " + etatAvant);
        }
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            return execute("portefeuille.annulerRetablissement", () -> {
                int lignes = primary.update(SQL_ANNULER_RETABLISSEMENT, new MapSqlParameterSource()
                        .addValue("codAgencia", codAgencia).addValue("numCredito", numCredito)
                        .addValue("etatAvant", "C").addValue("soldeAvant", soldeAvant)
                        .addValue("soldeEcrit", soldeEcrit).addValue("nbEcheances", nbEcheances)
                        .addValue("capitalOuvert", capitalOuvert).addValue("resteTotal", resteTotal)
                        .addValue("nbRecus", nbRecus));
                log.warn("[RETABLISSEMENT] ECRITURE SAF PR.PR_CREDITOS credit {}/{} : RETOUR solde {} , etat C, {} ligne(s)",
                        codAgencia, numCredito, soldeAvant, lignes);
                return lignes;
            });
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /**
     * Ecrit le retablissement dans la PRODUCTION et rend le nombre de lignes modifiees : 1 = fait,
     * 0 = SAF a refuse (le credit a change depuis le controle). L'appelant relit ensuite le
     * dossier : c'est la relecture, pas ce compteur, qui fait foi.
     */
    public int retablirCreditCloture(String codAgencia, Long numCredito, BigDecimal capitalAttendu) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            return execute("portefeuille.retablirCreditCloture", () -> {
                int lignes = primary.update(SQL_RETABLIR_CREDIT_CLOTURE, new MapSqlParameterSource()
                        .addValue("codAgencia", codAgencia).addValue("numCredito", numCredito)
                        .addValue("capitalAttendu", capitalAttendu));
                log.warn("[RETABLISSEMENT] ECRITURE SAF PR.PR_CREDITOS credit {}/{} : solde {} , etat D, {} ligne(s)",
                        codAgencia, numCredito, capitalAttendu, lignes);
                return lignes;
            });
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /** Au-dela, le dossier ne montre que les recus les plus recents. */
    private static final int MAX_RECUS_DOSSIER = 200;

    /**
     * Le dossier d'un credit cloture avec reste du : le credit tel qu'il est, ses echeances
     * ouvertes, ses recus, sa derniere operation, son prelevement automatique et le solde du
     * compte de remboursement. Lu dans la PRODUCTION, la regularisation s'y faisant a l'instant.
     */
    public java.util.Optional<io.digiservices.clients.portefeuille.DossierCreditClotureSafDto>
            findDossierCreditCloture(String codAgencia, Long numCredito) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            return execute("portefeuille.dossierCreditCloture", () -> {
                String[] empresa = new String[1];
                var credits = primary.query(SQL_CLOTURE_DOSSIER_CREDIT,
                        new MapSqlParameterSource().addValue("codAgencia", codAgencia)
                                .addValue("numCredito", numCredito),
                        (rs, n) -> {
                            empresa[0] = str(rs, "COD_EMPRESA");
                            Integer typeOp = entier(rs, "TYPE_DERNIERE_OP");
                            BigDecimal capital = rs.getBigDecimal("RESTE_CAPITAL");
                            BigDecimal interets = rs.getBigDecimal("RESTE_INTERETS");
                            BigDecimal autres = rs.getBigDecimal("RESTE_AUTRES");
                            return io.digiservices.clients.portefeuille.DossierCreditClotureSafDto.builder()
                                    .codAgencia(str(rs, "COD_AGENCIA")).desAgencia(str(rs, "DES_AGENCIA"))
                                    .numCredito(rs.getLong("NUM_CREDITO"))
                                    .codCliente(str(rs, "COD_CLIENTE")).nomCliente(str(rs, "NOM_CLIENTE"))
                                    .monCredito(rs.getBigDecimal("MON_CREDITO"))
                                    .monSaldo(rs.getBigDecimal("MON_SALDO"))
                                    .indEstado(str(rs, "IND_ESTADO"))
                                    .fecApertura(dt(rs, "FEC_APERTURA"))
                                    .fecVencimiento(dt(rs, "FEC_VENCIMIENTO"))
                                    .fecCancelacion(dt(rs, "FEC_CANCELACION"))
                                    .idCuenta(str(rs, "ID_CUENTA"))
                                    .codUsuario(str(rs, "COD_USUARIO")).nomUsuario(str(rs, "NOM_USUARIO"))
                                    .codOficial(str(rs, "COD_OFICIAL")).nomOficial(str(rs, "NOM_OFICIAL"))
                                    .nbEcheances(entier(rs, "NB_ECHEANCES"))
                                    .resteCapital(capital).resteInterets(interets).resteAutres(autres)
                                    .resteTotal(io.digiservices.clients.portefeuille.CreditClotureResteDuRegle
                                            .resteTotal(capital, interets, autres))
                                    .capitalPaye(rs.getBigDecimal("CAPITAL_PAYE"))
                                    .nbPaiements(entier(rs, "NB_PAIEMENTS"))
                                    .creditSuivant(entierLong(rs, "CREDIT_SUIVANT"))
                                    .typeDerniereOp(typeOp)
                                    .libelleDerniereOp(io.digiservices.clients.portefeuille.CreditClotureResteDuRegle
                                            .libelleOperation(typeOp))
                                    .dateDerniereOp(dt(rs, "DATE_DERNIERE_OP"))
                                    .montantDerniereOp(rs.getBigDecimal("MONTANT_DERNIERE_OP"))
                                    .agenceDerniereOp(str(rs, "AGENCE_DERNIERE_OP"))
                                    .prelevementExiste(rs.getInt("PRELEVEMENT_EXISTE") == 1)
                                    .prelevementDate(dt(rs, "PRELEVEMENT_DATE"))
                                    .prelevementDu(rs.getBigDecimal("PRELEVEMENT_DU"))
                                    .prelevementPaye(rs.getBigDecimal("PRELEVEMENT_PAYE"))
                                    .soldeCompteRemb(rs.getBigDecimal("SOLDE_COMPTE_REMB"))
                                    .etatCompteRemb(str(rs, "ETAT_COMPTE_REMB"))
                                    .nbEcheancesPrevues(entier(rs, "CANT_CUOTAS"))
                                    .nbLignesPlan(entier(rs, "NB_LIGNES"))
                                    .nbEcheancesAgence(entier(rs, "NB_OUVERTES_AGENCE"))
                                    .capitalOuvertAgence(rs.getBigDecimal("CAPITAL_OUVERT_AGENCE"))
                                    .resteOuvertAgence(rs.getBigDecimal("RESTE_OUVERT_AGENCE"))
                                    .derniereEcheance(dt(rs, "DERNIERE_ECHEANCE"))
                                    .derniereFermeture(dt(rs, "DERNIERE_FERMETURE"))
                                    .capitalPayeAgence(rs.getBigDecimal("CAPITAL_PAYE_AGENCE"))
                                    .monDecaisse(rs.getBigDecimal("MON_DESEMBOLSADO"))
                                    .capitalMouvementsAgence(rs.getBigDecimal("CAPITAL_MOUVEMENTS_AGENCE"))
                                    .dernierRecuAgence(dt(rs, "DERNIER_RECU_AGENCE"))
                                    .typeDernierRecuAgence(entier(rs, "TYPE_DERNIER_RECU_AGENCE"))
                                    .capitalPlanFerme(rs.getBigDecimal("CAPITAL_PLAN_FERME"))
                                    .build();
                        });
                if (credits.isEmpty()) {
                    return java.util.Optional.empty();
                }
                var dossier = credits.get(0);
                MapSqlParameterSource cle = new MapSqlParameterSource()
                        .addValue("codEmpresa", empresa[0]).addValue("numCredito", numCredito);
                dossier.setEcheancesOuvertes(primary.query(SQL_CLOTURE_ECHEANCES_OUVERTES, cle,
                        (rs, n) -> io.digiservices.clients.portefeuille.DossierCreditClotureSafDto.EcheanceDto.builder()
                                .numCuota(entier(rs, "NUM_CUOTA")).fecCuota(dt(rs, "FEC_CUOTA"))
                                .salPrincipal(rs.getBigDecimal("SAL_PRINCIPAL"))
                                .salInt(rs.getBigDecimal("SAL_INT"))
                                .salComision(rs.getBigDecimal("SAL_COMISION"))
                                .salPoliza(rs.getBigDecimal("SAL_POLIZA"))
                                .indEstado(str(rs, "IND_ESTADO"))
                                .build()));
                List<io.digiservices.clients.portefeuille.DossierCreditClotureSafDto.RecuDto> recus =
                        new java.util.ArrayList<>(primary.query(SQL_CLOTURE_RECUS, cle,
                                PortefeuilleRepository::versRecu));
                recus.sort(java.util.Comparator.comparing(
                        io.digiservices.clients.portefeuille.DossierCreditClotureSafDto.RecuDto::getDate,
                        java.util.Comparator.nullsLast(java.util.Comparator.reverseOrder())));
                dossier.setNbRecusTotal(recus.size());
                dossier.setRecus(recus.size() > MAX_RECUS_DOSSIER
                        ? new java.util.ArrayList<>(recus.subList(0, MAX_RECUS_DOSSIER)) : recus);
                return java.util.Optional.of(dossier);
            });
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /**
     * Un recu, lu sans presumer de ses colonnes : seules {@code MON_PRINCIPAL} et
     * {@code TIP_TRANSACCION} sont confirmees sur SAF. Pour le reste on prend, parmi plusieurs
     * noms plausibles, le premier qui existe. Une colonne absente laisse le champ vide au lieu de
     * faire echouer tout le dossier.
     */
    private static io.digiservices.clients.portefeuille.DossierCreditClotureSafDto.RecuDto
            versRecu(ResultSet rs, int n) throws SQLException {
        java.util.Set<String> colonnes = new java.util.HashSet<>();
        java.sql.ResultSetMetaData md = rs.getMetaData();
        for (int i = 1; i <= md.getColumnCount(); i++) {
            colonnes.add(md.getColumnLabel(i).toUpperCase());
        }
        String colDate = premiere(colonnes, "FEC_PAGO", "FEC_RECIBO", "FEC_MOVIMIENTO", "FEC_ADICION");
        // NUM_SECUENCIA est le numero du recu : c'est lui que PR_PLAN_PAGOS.NUM_RECIBO reprend.
        String colNumero = premiere(colonnes, "NUM_RECIBO", "NUM_SECUENCIA", "NUM_TRANSACCION", "NUM_MOVIMIENTO");
        String colInt = premiere(colonnes, "MON_INT", "MON_INTERES");
        String colTotal = premiere(colonnes, "MON_TOTAL", "MON_TOTAL_PAGAR", "MON_RECIBO", "MON_PAGO");
        Integer type = colonnes.contains("TIP_TRANSACCION") ? entier(rs, "TIP_TRANSACCION") : null;
        return io.digiservices.clients.portefeuille.DossierCreditClotureSafDto.RecuDto.builder()
                .numero(colNumero == null ? null : str(rs, colNumero))
                .date(colDate == null ? null : dt(rs, colDate))
                .tipTransaccion(type)
                .libelleOperation(io.digiservices.clients.portefeuille.CreditClotureResteDuRegle
                        .libelleOperation(type))
                .monPrincipal(colonnes.contains("MON_PRINCIPAL") ? rs.getBigDecimal("MON_PRINCIPAL") : null)
                .monInteres(colInt == null ? null : rs.getBigDecimal(colInt))
                .monTotal(colTotal == null ? null : rs.getBigDecimal(colTotal))
                .indEstado(colonnes.contains("IND_ESTADO") ? str(rs, "IND_ESTADO") : null)
                .build();
    }

    private static String premiere(java.util.Set<String> colonnes, String... candidates) {
        for (String c : candidates) {
            if (colonnes.contains(c)) {
                return c;
            }
        }
        return null;
    }

    /** Un numero SAF numerique, rendu en Long : SQL Server le rend en BigDecimal (voir {@link #entier}). */
    private static Long entierLong(ResultSet rs, String col) throws SQLException {
        Object v = rs.getObject(col);
        if (v == null) {
            return null;
        }
        return v instanceof Number nombre ? nombre.longValue() : Long.valueOf(v.toString().trim());
    }

    // ==================== Reconstitution du plan d'un credit : lecture (DSIG, 01/01/2027) ====================

    static final String SQL_PLAN_CREDIT = """
            SELECT cr.COD_EMPRESA, cr.COD_AGENCIA, ag.DES_AGENCIA, cr.NUM_CREDITO, cr.COD_CLIENTE,
                   cl.NOM_CLIENTE, cr.TIP_CREDITO, tc.DES_TIP_CREDITO, cr.IND_ESTADO,
                   cr.MON_CREDITO, cr.MON_SALDO, cr.TASA_INTERES, cr.CANT_CUOTAS, cr.PER_CUOTA,
                   cr.TIP_CUOTA, cr.TIP_CALENDARIO, cr.PLAZO_CREDITO, cr.FEC_APERTURA, cr.FEC_VENCIMIENTO
            FROM PR.PR_CREDITOS cr
            LEFT JOIN CL.CL_CLIENTES cl
                   ON cl.COD_EMPRESA = cr.COD_EMPRESA AND cl.COD_CLIENTE = cr.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                   ON ag.COD_EMPRESA = cr.COD_EMPRESA AND ag.COD_AGENCIA = cr.COD_AGENCIA
            LEFT JOIN PR.PR_TIPO_CREDITO tc
                   ON tc.COD_EMPRESA = cr.COD_EMPRESA AND tc.TIP_CREDITO = cr.TIP_CREDITO
            WHERE cr.COD_AGENCIA = :codAgencia AND cr.NUM_CREDITO = :numCredito
            """;

    /** Le plan entier, toutes colonnes : la reconstitution rend des lignes completes. */
    static final String SQL_PLAN_LIGNES = """
            SELECT pp.*
            FROM PR.PR_PLAN_PAGOS pp
            WHERE pp.COD_EMPRESA = :codEmpresa AND pp.COD_AGENCIA = :codAgencia
              AND pp.NUM_CREDITO = :numCredito
            ORDER BY pp.NUM_CUOTA
            """;

    /** Les remboursements, lus PAR AGENCE : un autre credit peut porter le meme numero ailleurs. */
    static final String SQL_PLAN_MOUVEMENTS = """
            SELECT mv.NUM_MOVIMIENTO, mv.FEC_MOVIMIENTO, mv.TIP_TRANSACCION, mv.MON_PRINCIPAL, mv.MON_INT
            FROM PR.PR_MOVIMIENTOS mv
            WHERE mv.COD_EMPRESA = :codEmpresa AND mv.COD_AGENCIA = :codAgencia
              AND mv.NUM_CREDITO = :numCredito
              AND mv.TIP_TRANSACCION IN (4, 40, 5, 7, 81)
            ORDER BY mv.FEC_MOVIMIENTO, mv.NUM_MOVIMIENTO
            """;

    static final String SQL_PLAN_CATALOGUE = """
            SELECT (SELECT COUNT(*) FROM sys.triggers t
                     WHERE t.parent_id = OBJECT_ID('PR.PR_PLAN_PAGOS') AND t.is_disabled = 0) AS NB_DECLENCHEURS,
                   (SELECT COUNT(*) FROM sys.columns c
                      JOIN sys.types ty ON ty.user_type_id = c.user_type_id
                     WHERE c.object_id = OBJECT_ID('PR.PR_PLAN_PAGOS')
                       AND (c.is_identity = 1 OR c.is_computed = 1
                            OR ty.name IN ('timestamp', 'rowversion'))) AS NB_COLONNES_AUTO
            """;

    /**
     * Un credit, son plan de paiement entier et ses remboursements, pour la reconstitution du plan.
     * Lecture seule de la PRODUCTION : le plan se reconstitue sur ce que SAF porte a l'instant.
     * Le credit est rendu quel que soit son etat ; {@code nbCredits} vaut 0 s'il est introuvable.
     */
    public io.digiservices.clients.portefeuille.PlanCreditSafDto findPlanCredit(String codAgencia, Long numCredito) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            return execute("portefeuille.planCredit", () -> {
                var credits = primary.query(SQL_PLAN_CREDIT,
                        new MapSqlParameterSource().addValue("codAgencia", codAgencia)
                                .addValue("numCredito", numCredito),
                        (rs, n) -> io.digiservices.clients.portefeuille.PlanCreditSafDto.builder()
                                .codEmpresa(str(rs, "COD_EMPRESA"))
                                .codAgencia(str(rs, "COD_AGENCIA")).desAgencia(str(rs, "DES_AGENCIA"))
                                .numCredito(rs.getLong("NUM_CREDITO"))
                                .codCliente(str(rs, "COD_CLIENTE")).nomCliente(str(rs, "NOM_CLIENTE"))
                                .tipCredito(str(rs, "TIP_CREDITO")).desTipCredito(str(rs, "DES_TIP_CREDITO"))
                                .indEstado(str(rs, "IND_ESTADO"))
                                .monCredito(rs.getBigDecimal("MON_CREDITO"))
                                .monSaldo(rs.getBigDecimal("MON_SALDO"))
                                .tasaInteres(rs.getBigDecimal("TASA_INTERES"))
                                .cantCuotas(entier(rs, "CANT_CUOTAS"))
                                .perCuota(str(rs, "PER_CUOTA")).tipCuota(str(rs, "TIP_CUOTA"))
                                .tipCalendario(str(rs, "TIP_CALENDARIO"))
                                .plazoCredito(entier(rs, "PLAZO_CREDITO"))
                                .fecApertura(dt(rs, "FEC_APERTURA"))
                                .fecVencimiento(dt(rs, "FEC_VENCIMIENTO"))
                                .build());
                if (credits.size() != 1) {
                    return io.digiservices.clients.portefeuille.PlanCreditSafDto.builder()
                            .nbCredits(credits.size()).codAgencia(codAgencia).numCredito(numCredito)
                            .luLe(java.time.LocalDateTime.now()).build();
                }
                var plan = credits.get(0);
                plan.setNbCredits(1);
                MapSqlParameterSource cle = new MapSqlParameterSource()
                        .addValue("codEmpresa", plan.getCodEmpresa())
                        .addValue("codAgencia", codAgencia).addValue("numCredito", numCredito);

                List<String> colonnes = new ArrayList<>();
                java.util.Map<String, String> types = new java.util.LinkedHashMap<>();
                plan.setLignes(primary.query(SQL_PLAN_LIGNES, cle, (rs, n) -> {
                    java.sql.ResultSetMetaData md = rs.getMetaData();
                    java.util.Map<String, String> ligne = new java.util.LinkedHashMap<>();
                    for (int i = 1; i <= md.getColumnCount(); i++) {
                        String nom = md.getColumnLabel(i).toUpperCase();
                        String type = typeColonne(md.getColumnType(i));
                        if (n == 0) {
                            colonnes.add(nom);
                            types.put(nom, type);
                        }
                        ligne.put(nom, valeurColonne(rs, i, type));
                    }
                    return ligne;
                }));
                if (colonnes.isEmpty()) {
                    // Aucune ligne au plan : les colonnes se lisent quand meme, sur une requete vide
                    primary.query("SELECT pp.* FROM PR.PR_PLAN_PAGOS pp WHERE 1 = 0", new MapSqlParameterSource(),
                            (java.sql.ResultSet rs) -> {
                                java.sql.ResultSetMetaData md = rs.getMetaData();
                                for (int i = 1; i <= md.getColumnCount(); i++) {
                                    String nom = md.getColumnLabel(i).toUpperCase();
                                    colonnes.add(nom);
                                    types.put(nom, typeColonne(md.getColumnType(i)));
                                }
                                return null;
                            });
                }
                plan.setColonnes(colonnes);
                plan.setTypesColonnes(types);

                plan.setMouvements(primary.query(SQL_PLAN_MOUVEMENTS, cle,
                        (rs, n) -> io.digiservices.clients.portefeuille.PlanCreditSafDto.Mouvement.builder()
                                .numMovimiento(entierLong(rs, "NUM_MOVIMIENTO"))
                                .fecMovimiento(ts(rs, "FEC_MOVIMIENTO"))
                                .tipTransaccion(entier(rs, "TIP_TRANSACCION"))
                                .monPrincipal(rs.getBigDecimal("MON_PRINCIPAL"))
                                .monInt(rs.getBigDecimal("MON_INT"))
                                .build()));
                try {
                    primary.query(SQL_PLAN_CATALOGUE, new MapSqlParameterSource(), (java.sql.ResultSet rs) -> {
                        if (rs.next()) {
                            plan.setNbDeclencheurs(entier(rs, "NB_DECLENCHEURS"));
                            plan.setNbColonnesAuto(entier(rs, "NB_COLONNES_AUTO"));
                        }
                        return null;
                    });
                } catch (DataAccessException e) {
                    // Le catalogue ne decide de rien a l'apercu : son absence se dit, elle ne bloque pas
                    log.warn("[RECONSTITUTION] Catalogue de PR.PR_PLAN_PAGOS illisible : {}", e.getMessage());
                }
                plan.setLuLe(java.time.LocalDateTime.now());
                return plan;
            });
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /** N nombre, D date, T texte : ce que la reconstitution doit savoir d'une colonne qu'elle recopie. */
    static String typeColonne(int typeSql) {
        return switch (typeSql) {
            case java.sql.Types.TINYINT, java.sql.Types.SMALLINT, java.sql.Types.INTEGER, java.sql.Types.BIGINT,
                 java.sql.Types.DECIMAL, java.sql.Types.NUMERIC, java.sql.Types.FLOAT, java.sql.Types.REAL,
                 java.sql.Types.DOUBLE -> io.digiservices.clients.portefeuille.PlanCreditSafDto.TYPE_NOMBRE;
            case java.sql.Types.DATE, java.sql.Types.TIMESTAMP, java.sql.Types.TIMESTAMP_WITH_TIMEZONE ->
                    io.digiservices.clients.portefeuille.PlanCreditSafDto.TYPE_DATE;
            default -> io.digiservices.clients.portefeuille.PlanCreditSafDto.TYPE_TEXTE;
        };
    }

    private static String valeurColonne(ResultSet rs, int i, String type) throws SQLException {
        if (io.digiservices.clients.portefeuille.PlanCreditSafDto.TYPE_NOMBRE.equals(type)) {
            BigDecimal v = rs.getBigDecimal(i);
            return v == null ? null : v.toPlainString();
        }
        if (io.digiservices.clients.portefeuille.PlanCreditSafDto.TYPE_DATE.equals(type)) {
            java.sql.Timestamp t = rs.getTimestamp(i);
            return t == null ? null : t.toLocalDateTime().toString();
        }
        // Un texte est rendu tel quel : SAF met un espace, et non une chaine vide, dans NUM_RECIBO
        return rs.getString(i);
    }

    // ==================== Comptes ouverts hors de l'agence du client (DSIG, 17/11/2026) ====================

    /**
     * Comptes dont l'agence n'est pas celle du client, d'apres les trois premiers chiffres du
     * numero de membre. Reprise du script DSIG du 17/11/2026 avec trois complements :
     *
     * <ul>
     *   <li>toutes les jointures portent {@code COD_EMPRESA}, comme partout ailleurs ici ;</li>
     *   <li>l'agence de l'usager n'est retenue que si les trois derniers caracteres de son code
     *       designent une agence existante : {@code ADMIN001} n'est pas l'agence 001 ;</li>
     *   <li>l'agence de la FICHE client est remontee : quand elle est celle du compte, le client
     *       a ete transfere et le compte est a sa place. Le tri se fait dans ecreditservice.</li>
     * </ul>
     *
     * <p>Tous les etats de compte sont lus : un compte ferme reste dans l'historique de la page,
     * mais seul un compte actif (A) declenche un courriel — c'est le service qui decide.</p>
     */
    static final String SQL_COMPTES_HORS_AGENCE = """
            SELECT c.NUM_CUENTA,
                   CASE WHEN LEN(ISNULL(c.NUM_CUENTA, '')) >= 6 THEN SUBSTRING(c.NUM_CUENTA, 4, 3) END AS TYPE_COMPTE,
                   c.NOM_CHEQUERA AS INTITULE,
                   c.COD_CLIENTE, cl.NOM_CLIENTE,
                   LEFT(c.COD_CLIENTE, 3) AS AGENCE_CLIENT,
                   cl.COD_AGENCIA AS AGENCE_CLIENT_FICHE,
                   c.COD_AGENCIA AS AGENCE_COMPTE, ag.DES_AGENCIA AS DES_AGENCE_COMPTE,
                   c.COD_USUARIO AS CREE_PAR,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = c.COD_EMPRESA AND u.COD_USUARIO = c.COD_USUARIO) AS NOM_CREE_PAR,
                   aga.COD_AGENCIA AS AGENCE_AGENT,
                   c.FEC_APERTURA AS DATE_OUVERTURE, c.IND_ESTADO AS ETAT_COMPTE, c.SAL_DISPONIBLE AS SOLDE
            FROM CC.CC_CUENTA_EFECTIVO c
            LEFT JOIN CL.CL_CLIENTES cl
                ON cl.COD_EMPRESA = c.COD_EMPRESA AND cl.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = c.COD_EMPRESA AND ag.COD_AGENCIA = c.COD_AGENCIA
            LEFT JOIN CF.CF_AGENCIAS aga
                ON aga.COD_EMPRESA = c.COD_EMPRESA
               AND aga.COD_AGENCIA = RIGHT(LTRIM(RTRIM(ISNULL(c.COD_USUARIO, ''))), 3)
            WHERE c.COD_CLIENTE IS NOT NULL
              AND LEN(LTRIM(RTRIM(c.COD_CLIENTE))) >= 3
              AND LTRIM(RTRIM(c.COD_AGENCIA)) <> LEFT(LTRIM(RTRIM(c.COD_CLIENTE)), 3)
            ORDER BY c.FEC_APERTURA DESC, c.NUM_CUENTA
            """;

    /**
     * Le meme releve pour UN compte, sans la condition d'agence : c'est la verification a
     * l'unite qui decide, en Java, si le compte est encore hors agence. Meme SELECT que la
     * detection : si les deux divergeaient, un compte paraitrait regularise a l'unite et
     * fautif au passage horaire.
     */
    static final String SQL_COMPTE_HORS_AGENCE_UNITAIRE = """
            SELECT c.NUM_CUENTA,
                   CASE WHEN LEN(ISNULL(c.NUM_CUENTA, '')) >= 6 THEN SUBSTRING(c.NUM_CUENTA, 4, 3) END AS TYPE_COMPTE,
                   c.NOM_CHEQUERA AS INTITULE,
                   c.COD_CLIENTE, cl.NOM_CLIENTE,
                   LEFT(LTRIM(RTRIM(ISNULL(c.COD_CLIENTE, ''))), 3) AS AGENCE_CLIENT,
                   cl.COD_AGENCIA AS AGENCE_CLIENT_FICHE,
                   c.COD_AGENCIA AS AGENCE_COMPTE, ag.DES_AGENCIA AS DES_AGENCE_COMPTE,
                   c.COD_USUARIO AS CREE_PAR,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = c.COD_EMPRESA AND u.COD_USUARIO = c.COD_USUARIO) AS NOM_CREE_PAR,
                   aga.COD_AGENCIA AS AGENCE_AGENT,
                   c.FEC_APERTURA AS DATE_OUVERTURE, c.IND_ESTADO AS ETAT_COMPTE, c.SAL_DISPONIBLE AS SOLDE
            FROM CC.CC_CUENTA_EFECTIVO c
            LEFT JOIN CL.CL_CLIENTES cl
                ON cl.COD_EMPRESA = c.COD_EMPRESA AND cl.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = c.COD_EMPRESA AND ag.COD_AGENCIA = c.COD_AGENCIA
            LEFT JOIN CF.CF_AGENCIAS aga
                ON aga.COD_EMPRESA = c.COD_EMPRESA
               AND aga.COD_AGENCIA = RIGHT(LTRIM(RTRIM(ISNULL(c.COD_USUARIO, ''))), 3)
            WHERE LTRIM(RTRIM(c.NUM_CUENTA)) = :numCuenta
            """;

    /** Un compte tel que SAF le porte a l'instant, dans la PRODUCTION ; vide s'il n'existe plus. */
    public java.util.Optional<io.digiservices.clients.portefeuille.CompteHorsAgenceDto> findCompteHorsAgence(
            String numCuenta) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            return execute("portefeuille.compteHorsAgence", () -> primary.query(SQL_COMPTE_HORS_AGENCE_UNITAIRE,
                    new MapSqlParameterSource("numCuenta", numCuenta == null ? "" : numCuenta.trim()),
                    (rs, n) -> compteHorsAgence(rs)).stream().findFirst());
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    private static io.digiservices.clients.portefeuille.CompteHorsAgenceDto compteHorsAgence(ResultSet rs)
            throws SQLException {
        return new io.digiservices.clients.portefeuille.CompteHorsAgenceDto(
                str(rs, "NUM_CUENTA"), str(rs, "TYPE_COMPTE"), str(rs, "INTITULE"),
                str(rs, "COD_CLIENTE"), str(rs, "NOM_CLIENTE"),
                str(rs, "AGENCE_CLIENT"), str(rs, "AGENCE_CLIENT_FICHE"),
                str(rs, "AGENCE_COMPTE"), str(rs, "DES_AGENCE_COMPTE"),
                str(rs, "CREE_PAR"), str(rs, "NOM_CREE_PAR"), str(rs, "AGENCE_AGENT"),
                dt(rs, "DATE_OUVERTURE"), str(rs, "ETAT_COMPTE"), rs.getBigDecimal("SOLDE"),
                null);
    }

    /**
     * Comptes ouverts hors de l'agence du client, lus dans la base de PRODUCTION. La cible est
     * forcee ici comme pour les deux autres surveillances : le passage horaire tourne sans
     * requete HTTP, et la sauvegarde de la veille ne verrait pas l'ouverture de ce matin.
     */
    public List<io.digiservices.clients.portefeuille.CompteHorsAgenceDto> findComptesHorsAgence() {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            return execute("portefeuille.comptesHorsAgence", () -> primary.query(SQL_COMPTES_HORS_AGENCE,
                    new MapSqlParameterSource(), (rs, n) -> compteHorsAgence(rs)));
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    // ==================== Membres en anomalie (alerte du 03/12/2026) ====================

    /**
     * Les personnes physiques creees depuis une date, avec les champs que les controles de la BI
     * regardent et l'usager du compte le plus ancien. Aucun verdict ici : la requete rend TOUS les
     * membres de la periode, et ecreditservice dit lesquels sont en anomalie. C'est ce qui permet
     * de constater une correction (le membre est toujours lu, il n'a plus de defaut).
     *
     * <p>Le type de piece 108 « NUMERO TELEPHONE » est ecarte : ce n'est pas une piece d'identite
     * et la BI ne le compte pas (verifie sur les 31 membres a deux pieces de KALOUM).</p>
     *
     * <p>La borne haute ecarte les dates d'adhesion aberrantes (2099, 9999...) presentes dans SAF.
     * Essayee sur la copie du 02/12/2026 : 25 390 lignes pour toute l'annee 2026 en 29 s, sans
     * doublon ; la date de naissance passe par un MAX car CL_DATOS_ASOCIADO porte 123 doublons.</p>
     */
    static final String SQL_MEMBRES_ANOMALIE = """
            SELECT c.COD_CLIENTE, c.NOM_CLIENTE, c.COD_AGENCIA, ag.DES_AGENCIA,
                   c.FEC_INGRESO AS DATE_ADHESION, c.TEL_PRINCIPAL,
                   p.COD_PROFESION, p.COD_ACTIVIDAD,
                   na.FECH_NACIMIENTO AS DATE_NAISSANCE,
                   ISNULL(pi.NB_PIECES, 0) AS NB_PIECES,
                   ISNULL(pi.NB_SANS_DATE, 0) AS NB_SANS_DATE,
                   ISNULL(pi.NB_SANS_NUMERO, 0) AS NB_SANS_NUMERO,
                   cpt.NUM_CUENTA, cpt.COD_USUARIO AS CREE_PAR, cpt.FEC_APERTURA AS DATE_OUVERTURE_COMPTE,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = c.COD_EMPRESA AND u.COD_USUARIO = cpt.COD_USUARIO) AS NOM_CREE_PAR,
                   (SELECT COUNT(*) FROM CC.CC_CUENTA_EFECTIVO z
                     WHERE z.COD_EMPRESA = c.COD_EMPRESA AND z.COD_CLIENTE = c.COD_CLIENTE) AS NB_COMPTES,
                   pc.COD_USUARIO_CREA AS PIECE_CREEE_PAR,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = c.COD_EMPRESA AND u.COD_USUARIO = pc.COD_USUARIO_CREA) AS NOM_PIECE_CREEE_PAR
            FROM CL.CL_CLIENTES c
            LEFT JOIN CL.CL_PERSONAS_FISICAS p
                ON p.COD_EMPRESA = c.COD_EMPRESA AND p.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = c.COD_EMPRESA AND ag.COD_AGENCIA = c.COD_AGENCIA
            OUTER APPLY (SELECT MAX(d.FECH_NACIMIENTO) AS FECH_NACIMIENTO
                           FROM CL.CL_DATOS_ASOCIADO d
                          WHERE d.COD_EMPRESA = c.COD_EMPRESA AND d.COD_CLIENTE = c.COD_CLIENTE) na
            OUTER APPLY (SELECT COUNT(*) AS NB_PIECES,
                                SUM(CASE WHEN i.FEC_VENCIM IS NULL THEN 1 ELSE 0 END) AS NB_SANS_DATE,
                                SUM(CASE WHEN LTRIM(RTRIM(ISNULL(i.NUM_ID, ''))) = '' THEN 1 ELSE 0 END) AS NB_SANS_NUMERO
                           FROM CL.CL_ID_CLIENTES i
                          WHERE i.COD_EMPRESA = c.COD_EMPRESA AND i.COD_CLIENTE = c.COD_CLIENTE
                            AND i.COD_TIPO_ID <> '108') pi
            OUTER APPLY (SELECT TOP 1 e.NUM_CUENTA, e.COD_USUARIO, e.FEC_APERTURA
                           FROM CC.CC_CUENTA_EFECTIVO e
                          WHERE e.COD_EMPRESA = c.COD_EMPRESA AND e.COD_CLIENTE = c.COD_CLIENTE
                          ORDER BY e.FEC_APERTURA, e.NUM_CUENTA) cpt
            OUTER APPLY (SELECT TOP 1 i.COD_USUARIO_CREA
                           FROM CL.CL_ID_CLIENTES i
                          WHERE i.COD_EMPRESA = c.COD_EMPRESA AND i.COD_CLIENTE = c.COD_CLIENTE
                            AND i.COD_USUARIO_CREA IS NOT NULL
                          ORDER BY i.FEC_CREACION) pc
            WHERE c.IND_PERSONA = 'F'
              AND c.FEC_INGRESO >= :depuis
              AND c.FEC_INGRESO < DATEADD(DAY, 1, GETDATE())
            ORDER BY c.COD_AGENCIA, c.COD_CLIENTE
            """;

    /** L'instant ou la sauvegarde restauree a ete prise sur la production, et non l'heure de la restauration. */
    static final String SQL_DATE_COPIE = """
            SELECT TOP 1 b.backup_start_date
              FROM msdb.dbo.restorehistory r
              JOIN msdb.dbo.backupset b ON b.backup_set_id = r.backup_set_id
             WHERE r.destination_database_name = DB_NAME()
             ORDER BY r.restore_date DESC
            """;

    /** Repli quand msdb n'est pas lisible : la creation de la base, c'est-a-dire sa restauration. */
    static final String SQL_DATE_RESTAURATION = "SELECT create_date FROM sys.databases WHERE name = DB_NAME()";

    private <T> T surLaSauvegarde(java.util.function.Supplier<T> lecture) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.SAUVEGARDE);
        try {
            return lecture.get();
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    /**
     * Date des donnees de la copie de sauvegarde. {@code null} si ni l'historique de restauration
     * ni la date de creation de la base ne se laissent lire : l'appelant ne peut alors pas juger
     * de la fraicheur, et le dit.
     */
    public java.time.LocalDateTime dateCopieSauvegarde() {
        return surLaSauvegarde(() -> {
            for (String sql : new String[]{SQL_DATE_COPIE, SQL_DATE_RESTAURATION}) {
                try {
                    List<java.sql.Timestamp> l = primary.getJdbcTemplate().query(sql, (rs, n) -> rs.getTimestamp(1));
                    if (!l.isEmpty() && l.get(0) != null) {
                        return l.get(0).toLocalDateTime();
                    }
                } catch (Exception e) {
                    log.warn("[MEMBRES EN ANOMALIE] Date de la copie illisible ({}) : {}",
                            sql == SQL_DATE_COPIE ? "msdb" : "sys.databases", e.getMessage());
                }
            }
            return null;
        });
    }

    private static final org.springframework.jdbc.core.RowMapper<io.digiservices.clients.portefeuille.MembreAnomalieDto>
            MEMBRE_ANOMALIE = (rs, n) -> new io.digiservices.clients.portefeuille.MembreAnomalieDto(
                    str(rs, "COD_CLIENTE"), str(rs, "NOM_CLIENTE"),
                    str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"),
                    dt(rs, "DATE_ADHESION"), str(rs, "TEL_PRINCIPAL"),
                    str(rs, "COD_PROFESION"), str(rs, "COD_ACTIVIDAD"),
                    dt(rs, "DATE_NAISSANCE"),
                    rs.getInt("NB_PIECES"), rs.getInt("NB_SANS_DATE"), rs.getInt("NB_SANS_NUMERO"),
                    str(rs, "NUM_CUENTA"), str(rs, "CREE_PAR"), str(rs, "NOM_CREE_PAR"),
                    dt(rs, "DATE_OUVERTURE_COMPTE"), rs.getInt("NB_COMPTES"),
                    str(rs, "PIECE_CREEE_PAR"), str(rs, "NOM_PIECE_CREEE_PAR"));

    /** Le releve et la date de la copie, lus sur la meme base l'un apres l'autre. */
    public io.digiservices.clients.portefeuille.MembresAnomalieReleveDto findMembresAnomalie(LocalDate depuis) {
        java.time.LocalDateTime copie = dateCopieSauvegarde();
        List<io.digiservices.clients.portefeuille.MembreAnomalieDto> membres = surLaSauvegarde(() ->
                execute("portefeuille.membresAnomalie", () -> primary.query(SQL_MEMBRES_ANOMALIE,
                        new MapSqlParameterSource("depuis", java.sql.Date.valueOf(depuis)), MEMBRE_ANOMALIE)));
        return new io.digiservices.clients.portefeuille.MembresAnomalieReleveDto(
                copie == null ? null : copie.toString(), membres);
    }

    /**
     * La meme lecture, pour une liste de membres : memes colonnes, memes jointures, seul le filtre
     * change. Construite a partir de {@link #SQL_MEMBRES_ANOMALIE} pour que l'import des lots et
     * l'alerte quotidienne jugent un membre sur exactement les memes donnees.
     */
    static final String SQL_MEMBRES_PAR_CODES = membresParCodes(SQL_MEMBRES_ANOMALIE);

    static String membresParCodes(String sqlDuReleve) {
        String repere = "WHERE c.IND_PERSONA = 'F'";
        int i = sqlDuReleve.indexOf(repere);
        if (i < 0) {
            throw new IllegalStateException("SQL_MEMBRES_ANOMALIE ne porte plus son filtre IND_PERSONA");
        }
        return sqlDuReleve.substring(0, i) + repere + "\n  AND c.COD_CLIENTE IN (:codes)\nORDER BY c.COD_CLIENTE\n";
    }

    /**
     * Toutes les personnes physiques d'un point de service SAF, quelle que soit la date
     * d'adhesion : le stock d'anomalies d'une agence, photographie chaque nuit pour le score des
     * directeurs d'agence (11/12/2026). Seules les colonnes que le verdict regarde (memes
     * jointures que le releve pour elles) : les sous-requetes d'usager et de comptes du releve
     * coutaient 5 ms par membre (7 102 membres de DOUNET en 63 s, au-dela du delai JDBC de 60 s).
     */
    static final String SQL_MEMBRES_PAR_AGENCE = """
            SELECT c.COD_CLIENTE, c.NOM_CLIENTE, c.COD_AGENCIA, ag.DES_AGENCIA,
                   c.FEC_INGRESO AS DATE_ADHESION, c.TEL_PRINCIPAL,
                   p.COD_PROFESION, p.COD_ACTIVIDAD,
                   na.FECH_NACIMIENTO AS DATE_NAISSANCE,
                   ISNULL(pi.NB_PIECES, 0) AS NB_PIECES,
                   ISNULL(pi.NB_SANS_DATE, 0) AS NB_SANS_DATE,
                   ISNULL(pi.NB_SANS_NUMERO, 0) AS NB_SANS_NUMERO
            FROM CL.CL_CLIENTES c
            LEFT JOIN CL.CL_PERSONAS_FISICAS p
                ON p.COD_EMPRESA = c.COD_EMPRESA AND p.COD_CLIENTE = c.COD_CLIENTE
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = c.COD_EMPRESA AND ag.COD_AGENCIA = c.COD_AGENCIA
            OUTER APPLY (SELECT MAX(d.FECH_NACIMIENTO) AS FECH_NACIMIENTO
                           FROM CL.CL_DATOS_ASOCIADO d
                          WHERE d.COD_EMPRESA = c.COD_EMPRESA AND d.COD_CLIENTE = c.COD_CLIENTE) na
            OUTER APPLY (SELECT COUNT(*) AS NB_PIECES,
                                SUM(CASE WHEN i.FEC_VENCIM IS NULL THEN 1 ELSE 0 END) AS NB_SANS_DATE,
                                SUM(CASE WHEN LTRIM(RTRIM(ISNULL(i.NUM_ID, ''))) = '' THEN 1 ELSE 0 END) AS NB_SANS_NUMERO
                           FROM CL.CL_ID_CLIENTES i
                          WHERE i.COD_EMPRESA = c.COD_EMPRESA AND i.COD_CLIENTE = c.COD_CLIENTE
                            AND i.COD_TIPO_ID <> '108') pi
            WHERE c.IND_PERSONA = 'F'
              AND c.COD_AGENCIA = :agence
            ORDER BY c.COD_CLIENTE
            """;

    private static final RowMapper<io.digiservices.clients.portefeuille.MembreAnomalieDto>
            MEMBRE_STOCK = (rs, n) -> new io.digiservices.clients.portefeuille.MembreAnomalieDto(
                    str(rs, "COD_CLIENTE"), str(rs, "NOM_CLIENTE"),
                    str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"),
                    dt(rs, "DATE_ADHESION"), str(rs, "TEL_PRINCIPAL"),
                    str(rs, "COD_PROFESION"), str(rs, "COD_ACTIVIDAD"),
                    dt(rs, "DATE_NAISSANCE"),
                    rs.getInt("NB_PIECES"), rs.getInt("NB_SANS_DATE"), rs.getInt("NB_SANS_NUMERO"),
                    null, null, null, null, 0, null, null);

    /** Les personnes physiques d'un point de service SAF, lues dans la SAUVEGARDE ; vide si le code est inconnu. */
    public io.digiservices.clients.portefeuille.MembresAnomalieReleveDto findMembresParAgence(String code) {
        String propre = code == null ? "" : code.trim();
        if (!propre.matches("\\d{1,10}")) {
            return new io.digiservices.clients.portefeuille.MembresAnomalieReleveDto(null, List.of());
        }
        java.time.LocalDateTime copie = dateCopieSauvegarde();
        List<io.digiservices.clients.portefeuille.MembreAnomalieDto> membres = surLaSauvegarde(() ->
                execute("portefeuille.membresParAgence", () -> lent.query(SQL_MEMBRES_PAR_AGENCE,
                        new MapSqlParameterSource("agence", propre), MEMBRE_STOCK)));
        return new io.digiservices.clients.portefeuille.MembresAnomalieReleveDto(
                copie == null ? null : copie.toString(), membres);
    }

    /** SQL Server refuse plus de 2 100 parametres : les numeros partent par paquets. */
    private static final int PAQUET_CODES = 500;

    /** Les fiches de ces membres, lues dans la SAUVEGARDE ; un numero absent de SAF n'est pas rendu. */
    public io.digiservices.clients.portefeuille.MembresAnomalieReleveDto findMembresParCodes(List<String> codes) {
        List<String> propres = codes == null ? List.of() : codes.stream()
                .filter(c -> c != null && c.matches("\\d{6,15}")).distinct().toList();
        java.time.LocalDateTime copie = dateCopieSauvegarde();
        List<io.digiservices.clients.portefeuille.MembreAnomalieDto> membres = new ArrayList<>();
        for (int i = 0; i < propres.size(); i += PAQUET_CODES) {
            List<String> paquet = propres.subList(i, Math.min(i + PAQUET_CODES, propres.size()));
            membres.addAll(surLaSauvegarde(() -> execute("portefeuille.membresParCodes",
                    () -> primary.query(SQL_MEMBRES_PAR_CODES, new MapSqlParameterSource("codes", paquet), MEMBRE_ANOMALIE))));
        }
        return new io.digiservices.clients.portefeuille.MembresAnomalieReleveDto(
                copie == null ? null : copie.toString(), membres);
    }

    /**
     * Les memes fiches, lues dans la PRODUCTION : le bouton « Verifier dans SAF » de l'ecran des
     * membres en anomalie. La sauvegarde a un jour de retard ; une fiche corrigee ce matin n'y
     * apparait que demain, la production la montre tout de suite. Meme requete que le releve,
     * pour que la verification et le releve jugent un membre sur les memes donnees.
     */
    public io.digiservices.clients.portefeuille.MembresAnomalieReleveDto findMembresParCodesProduction(List<String> codes) {
        List<String> propres = codes == null ? List.of() : codes.stream()
                .filter(c -> c != null && c.matches("\\d{6,15}")).distinct().toList();
        java.time.LocalDateTime lecture = java.time.LocalDateTime.now();
        List<io.digiservices.clients.portefeuille.MembreAnomalieDto> membres = new ArrayList<>();
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            for (int i = 0; i < propres.size(); i += PAQUET_CODES) {
                List<String> paquet = propres.subList(i, Math.min(i + PAQUET_CODES, propres.size()));
                membres.addAll(execute("portefeuille.membresParCodesProduction",
                        () -> primary.query(SQL_MEMBRES_PAR_CODES, new MapSqlParameterSource("codes", paquet), MEMBRE_ANOMALIE)));
            }
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
        return new io.digiservices.clients.portefeuille.MembresAnomalieReleveDto(lecture.toString(), membres);
    }

    /**
     * La liste des types autorises, mise en forme pour un {@code IN} SQL. Le format est verifie
     * avant d'etre inline : trois chiffres par type, separes par des virgules. Un type se lit
     * par position dans le numero de compte et ne peut pas etre passe en parametre nomme sans
     * {@code STRING_SPLIT}, absent des anciennes versions de SQL Server.
     */
    static String listeTypes(String configuration) {
        String brut = configuration == null ? "" : configuration.replace(" ", "");
        if (!brut.matches("\\d{3}(,\\d{3})*")) {
            log.warn("[COMPTE MAL ADOSSE] saf.compte-remboursement.types invalide (« {} »), repli sur 014,011", brut);
            brut = "014,011";
        }
        StringBuilder sb = new StringBuilder();
        for (String type : brut.split(",")) {
            if (!sb.isEmpty()) {
                sb.append(", ");
            }
            sb.append('\'').append(type).append('\'');
        }
        return sb.toString();
    }


    // ==================== Octrois d'une periode (synthese hebdomadaire, V198) ====================

    /**
     * Les credits dont la date d'ouverture tombe dans la periode : la production de credit de la
     * semaine, en nombre et en montant octroye, par point de service.
     *
     * <p>Le perimetre exclut les credits annules et transferes, qui ne sont pas une production.
     * Il n'exclut pas les credits deja clos ou apures depuis : un credit octroye dans la semaine
     * et rembourse aussitot reste une production de la semaine.</p>
     */
    private static final String SQL_OCTROIS_PERIODE = """
            SELECT cr.COD_AGENCIA, ag.DES_AGENCIA,
                   COUNT(*) AS NB_CREDITS, SUM(cr.MON_CREDITO) AS MONTANT
            FROM PR.PR_CREDITOS cr
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = cr.COD_EMPRESA AND ag.COD_AGENCIA = cr.COD_AGENCIA
            WHERE cr.FEC_APERTURA >= :debut AND cr.FEC_APERTURA < :fin
              AND cr.IND_ESTADO NOT IN ('X', 'T')
            GROUP BY cr.COD_AGENCIA, ag.DES_AGENCIA
            ORDER BY cr.COD_AGENCIA
            """;

    /**
     * Les octrois d'une periode, lus dans la sauvegarde (routage par defaut) : la semaine est
     * close, la copie de la veille en rend donc compte exactement, et la synthese hebdomadaire
     * ne depend pas de l'ouverture de la production.
     */
    public List<io.digiservices.clients.portefeuille.OctroiSemaineDto> findOctrois(
            java.time.LocalDate debut, java.time.LocalDate finExclue) {
        return execute("portefeuille.octrois", () -> primary.query(SQL_OCTROIS_PERIODE,
                new MapSqlParameterSource().addValue("debut", java.sql.Date.valueOf(debut))
                        .addValue("fin", java.sql.Date.valueOf(finExclue)),
                (rs, n) -> new io.digiservices.clients.portefeuille.OctroiSemaineDto(
                        str(rs, "COD_AGENCIA"), str(rs, "DES_AGENCIA"),
                        entier(rs, "NB_CREDITS"), rs.getBigDecimal("MONTANT"))));
    }


    // ==================== Dossier d'un compte mal adosse (V199) ====================

    private static final String SQL_CREDIT_POUR_DOSSIER = """
            SELECT cr.COD_AGENCIA, cr.NUM_CREDITO, cr.COD_CLIENTE, cl.NOM_CLIENTE,
                   cr.MON_CREDITO, cr.MON_SALDO, cr.IND_ESTADO,
                   cr.FEC_APERTURA, cr.FEC_VENCIMIENTO, cr.ID_CUENTA,
                   cr.COD_USUARIO, cr.COD_OFICIAL,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = cr.COD_EMPRESA
                       AND u.COD_USUARIO = cr.COD_USUARIO) AS NOM_USUARIO,
                   (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
                     WHERE u.COD_EMPRESA = cr.COD_EMPRESA
                       AND u.COD_USUARIO = cr.COD_OFICIAL) AS NOM_OFICIAL
            FROM PR.PR_CREDITOS cr
            LEFT JOIN CL.CL_CLIENTES cl
                ON cl.COD_EMPRESA = cr.COD_EMPRESA AND cl.COD_CLIENTE = cr.COD_CLIENTE
            WHERE cr.COD_AGENCIA = :codAgencia AND cr.NUM_CREDITO = :numCredito
            """;

    /**
     * Les comptes d'un client, tous produits confondus : c'est au lecteur de voir lesquels
     * conviennent, et le tri se fait cote appelant pour que la regle des types autorises reste
     * en un seul endroit.
     */
    private static final String SQL_COMPTES_DU_CLIENT = """
            SELECT c.NUM_CUENTA, c.COD_PRODUCTO, p.NOM_PRODUCTO,
                   c.COD_AGENCIA, ag.DES_AGENCIA, c.COD_CLIENTE, cl.NOM_CLIENTE,
                   c.IND_ESTADO, c.SAL_DISPONIBLE, c.FEC_APERTURA, c.FEC_ULT_MOVIMIENTO
            FROM CC.CC_CUENTA_EFECTIVO c
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = c.COD_EMPRESA AND ag.COD_AGENCIA = c.COD_AGENCIA
            LEFT JOIN CF.CF_PRODUCTOS p
                ON p.COD_EMPRESA = c.COD_EMPRESA AND p.COD_SISTEMA = c.COD_SISTEMA
               AND p.COD_PRODUCTO = c.COD_PRODUCTO
            LEFT JOIN CL.CL_CLIENTES cl
                ON cl.COD_EMPRESA = c.COD_EMPRESA AND cl.COD_CLIENTE = c.COD_CLIENTE
            WHERE c.COD_EMPRESA = cr_empresa AND c.COD_CLIENTE = :codCliente
            ORDER BY c.IND_ESTADO, c.NUM_CUENTA
            """;

    /** Le compte saisi, quel que soit son proprietaire : c'est tout l'objet de l'anomalie. */
    private static final String SQL_COMPTE_PAR_NUMERO = """
            SELECT c.NUM_CUENTA, c.COD_PRODUCTO, p.NOM_PRODUCTO,
                   c.COD_AGENCIA, ag.DES_AGENCIA, c.COD_CLIENTE, cl.NOM_CLIENTE,
                   c.IND_ESTADO, c.SAL_DISPONIBLE, c.FEC_APERTURA, c.FEC_ULT_MOVIMIENTO
            FROM CC.CC_CUENTA_EFECTIVO c
            LEFT JOIN CF.CF_AGENCIAS ag
                ON ag.COD_EMPRESA = c.COD_EMPRESA AND ag.COD_AGENCIA = c.COD_AGENCIA
            LEFT JOIN CF.CF_PRODUCTOS p
                ON p.COD_EMPRESA = c.COD_EMPRESA AND p.COD_SISTEMA = c.COD_SISTEMA
               AND p.COD_PRODUCTO = c.COD_PRODUCTO
            LEFT JOIN CL.CL_CLIENTES cl
                ON cl.COD_EMPRESA = c.COD_EMPRESA AND cl.COD_CLIENTE = c.COD_CLIENTE
            WHERE c.NUM_CUENTA = :numCuenta
            """;

    /**
     * Le dossier d'un credit mal adosse : le credit, le compte saisi tel qu'il est reellement,
     * et les comptes du client. Lu dans la PRODUCTION, puisque la correction s'y fait a
     * l'instant.
     */
    public java.util.Optional<io.digiservices.clients.portefeuille.DossierCompteSafDto>
            findDossierCompte(String codAgencia, Long numCredito) {
        io.digiservices.ebanking.config.SafRoutage.Cible avant =
                io.digiservices.ebanking.config.SafRoutage.courante();
        io.digiservices.ebanking.config.SafRoutage.forcer(
                io.digiservices.ebanking.config.SafRoutage.Cible.PRODUCTION);
        try {
            return execute("portefeuille.dossierCompte", () -> {
                var credits = primary.query(SQL_CREDIT_POUR_DOSSIER,
                        new MapSqlParameterSource().addValue("codAgencia", codAgencia)
                                .addValue("numCredito", numCredito),
                        (rs, n) -> io.digiservices.clients.portefeuille.DossierCompteSafDto.builder()
                                .codAgencia(str(rs, "COD_AGENCIA")).numCredito(rs.getLong("NUM_CREDITO"))
                                .codCliente(str(rs, "COD_CLIENTE")).nomCliente(str(rs, "NOM_CLIENTE"))
                                .monCredito(rs.getBigDecimal("MON_CREDITO"))
                                .monSaldo(rs.getBigDecimal("MON_SALDO"))
                                .indEstado(str(rs, "IND_ESTADO"))
                                .fecApertura(dt(rs, "FEC_APERTURA"))
                                .fecVencimiento(dt(rs, "FEC_VENCIMIENTO"))
                                .idCuenta(str(rs, "ID_CUENTA"))
                                .codUsuario(str(rs, "COD_USUARIO")).codOficial(str(rs, "COD_OFICIAL"))
                                .nomUsuario(str(rs, "NOM_USUARIO")).nomOficial(str(rs, "NOM_OFICIAL"))
                                .build());
                if (credits.isEmpty()) {
                    return java.util.Optional.empty();
                }
                var dossier = credits.get(0);
                if (dossier.getIdCuenta() != null && !dossier.getIdCuenta().isBlank()) {
                    var saisis = primary.query(SQL_COMPTE_PAR_NUMERO,
                            new MapSqlParameterSource("numCuenta", dossier.getIdCuenta().trim()),
                            PortefeuilleRepository::versCompteSaf);
                    if (!saisis.isEmpty()) {
                        dossier.setCompteSaisi(saisis.get(0));
                    }
                }
                if (dossier.getCodCliente() != null && !dossier.getCodCliente().isBlank()) {
                    var tous = primary.query(SQL_COMPTES_DU_CLIENT.replace("cr_empresa", "'00000'"),
                            new MapSqlParameterSource("codCliente", dossier.getCodCliente().trim()),
                            PortefeuilleRepository::versCompteSaf);
                    String types = listeTypes(typesCompteAutorises);
                    for (var c : tous) {
                        boolean typeOk = c.getTypeCompte() != null
                                && types.contains("'" + c.getTypeCompte() + "'");
                        if (typeOk && "A".equals(c.getIndEstado())) {
                            dossier.getComptesEligibles().add(c);
                        } else {
                            dossier.getAutresComptes().add(c);
                        }
                    }
                }
                return java.util.Optional.of(dossier);
            });
        } finally {
            if (avant == null) {
                io.digiservices.ebanking.config.SafRoutage.effacer();
            } else {
                io.digiservices.ebanking.config.SafRoutage.forcer(avant);
            }
        }
    }

    private static io.digiservices.clients.portefeuille.DossierCompteSafDto.CompteSafDto
            versCompteSaf(ResultSet rs, int n) throws SQLException {
        String numero = str(rs, "NUM_CUENTA");
        return io.digiservices.clients.portefeuille.DossierCompteSafDto.CompteSafDto.builder()
                .numCuenta(numero)
                .codProducto(str(rs, "COD_PRODUCTO")).nomProducto(str(rs, "NOM_PRODUCTO"))
                .codAgencia(str(rs, "COD_AGENCIA")).desAgencia(str(rs, "DES_AGENCIA"))
                .codCliente(str(rs, "COD_CLIENTE")).nomCliente(str(rs, "NOM_CLIENTE"))
                .indEstado(str(rs, "IND_ESTADO"))
                .salDisponible(rs.getBigDecimal("SAL_DISPONIBLE"))
                .fecApertura(dt(rs, "FEC_APERTURA")).fecUltMovimiento(dt(rs, "FEC_ULT_MOVIMIENTO"))
                .typeCompte(numero != null && numero.length() >= 6 ? numero.substring(3, 6) : null)
                .build();
    }


    // ==================== La filiere agricole d'un point de service (lot 3) ====================

    /**
     * La filiere de chaque credit vivant d'un point de service.
     *
     * <p>{@code OUTER APPLY ... TOP 1} et non une jointure : le code de filiere se repete sous
     * plusieurs sous-activites avec le MEME libelle — 53 codes distincts pour 129 lignes sous la
     * seule activite agricole — et une jointure ordinaire multiplierait les lignes. Le piege a
     * ete mesure lors du chantier AgriPilot ; la meme precaution s'applique ici.</p>
     *
     * <p>Requete separee de celle des credits, qui sert tous les ecrans du portefeuille : la
     * filiere ne coute donc que la ou elle est demandee.</p>
     */
    private static final String SQL_FILIERES_PS = """
            SELECT cr.NUM_CREDITO, cr.COD_SUBSUBACTIVIDAD AS COD_FILIERE, fl.DES_FILIERE
            FROM PR.PR_CREDITOS cr
            OUTER APPLY (
                SELECT TOP 1 ss.DES_SUBSUBACTIV AS DES_FILIERE
                FROM CL.CL_SUBSUBACT_ECONOMICA ss
                WHERE ss.COD_EMPRESA = cr.COD_EMPRESA
                  AND ss.COD_SUBSUBACTIV = cr.COD_SUBSUBACTIVIDAD
            ) fl
            WHERE cr.COD_AGENCIA = :codAgencia
              AND cr.IND_ESTADO NOT IN ('C', 'T', 'X')
            """;

    /** Les filieres des credits vivants d'un point de service, pour le portefeuille a risque. */
    public List<io.digiservices.clients.portefeuille.FiliereCreditDto> findFilieresPointService(
            String codAgencia) {
        return execute("portefeuille.filieres", () -> primary.query(SQL_FILIERES_PS,
                new MapSqlParameterSource("codAgencia", codAgencia),
                (rs, n) -> new io.digiservices.clients.portefeuille.FiliereCreditDto(
                        rs.getLong("NUM_CREDITO"), str(rs, "COD_FILIERE"), str(rs, "DES_FILIERE"))));
    }

    private static BigDecimal nvl(BigDecimal v) {
        return v != null ? v : BigDecimal.ZERO;
    }

    private static String str(ResultSet rs, String col) throws SQLException {
        String v = rs.getString(col);
        return v != null ? v.trim() : null;
    }

    /** Numero de telephone SAF : espaces retires, chaine vide ramenee a null. Aucune autre transformation. */
    /**
     * Entier d'une colonne SAF. {@code getObject} rend ici un BigDecimal, car le type SQL Server
     * est numerique et non int : le transtypage direct echouait (« BigDecimal cannot be cast to
     * Integer », surveillance des credits negatifs du 25/10/2026).
     */
    private static Integer entier(ResultSet rs, String col) throws SQLException {
        Object v = rs.getObject(col);
        if (v == null) {
            return null;
        }
        return v instanceof Number nombre ? nombre.intValue() : Integer.valueOf(v.toString().trim());
    }

    private static String tel(ResultSet rs, String col) throws SQLException {
        String v = rs.getString(col);
        if (v == null) return null;
        String t = v.replace("\u00a0", " ").trim();
        return t.isEmpty() ? null : t;
    }

    private static LocalDate dt(ResultSet rs, String col) throws SQLException {
        java.sql.Date d = rs.getDate(col);
        return d != null ? d.toLocalDate() : null;
    }

    private static java.time.LocalDateTime ts(ResultSet rs, String col) throws SQLException {
        java.sql.Timestamp t = rs.getTimestamp(col);
        return t != null ? t.toLocalDateTime() : null;
    }
}
