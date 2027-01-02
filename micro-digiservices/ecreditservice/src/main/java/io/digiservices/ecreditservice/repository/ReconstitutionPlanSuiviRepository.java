package io.digiservices.ecreditservice.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * La liste de travail de la reconstitution (V252) : les credits vivants sans echeancier deja
 * releves par digi (credit_cloture_anomalie, volet SANS_ECHEANCIER), avec ce que le controle de la
 * reconstitution en dit et la derniere demande posee pour chacun.
 */
@Repository
@RequiredArgsConstructor
public class ReconstitutionPlanSuiviRepository {

    private final JdbcClient jdbcClient;

    /** Une ligne de la liste. Les champs du controle et de la demande sont vides tant qu'il n'y en a pas. */
    public record Ligne(Long anomalieId, String codAgencia, String desAgencia, Long numCredito, String codCliente,
                        String nomCliente, Integer tipCredito, String famille, BigDecimal monCredito, BigDecimal monSaldo,
                        Integer nbLignesPlan, Integer nbEcheancesPrevues, LocalDate derniereEcheance,
                        OffsetDateTime detecteAt,
                        String verdict, Integer nbBloquants, Integer nbAttentions, String bloquant, String constat,
                        Integer lignesAjoutees, Integer lignesModifiees, Integer echeancesSelonDuree,
                        OffsetDateTime controleAt, OffsetDateTime ecarteAt, String ecarteParNom, String ecarteMotif,
                        Long demandeId, String demandeStatut, OffsetDateTime demandeAt) {
    }

    /** Un credit a controler, avec le solde que porte son anomalie : c'est lui que le controle garde. */
    public record Cle(String codAgencia, Long numCredito, BigDecimal soldeReleve) {
    }

    /** Ce que le controle d'un credit a conclu. */
    public record Controle(String codAgencia, Long numCredito, String verdict, int nbBloquants, int nbAttentions,
                           String bloquant, String constat, Integer lignesAjoutees, Integer lignesModifiees,
                           Integer cantCuotas, Integer echeancesSelonDuree, String tipCredito) {
    }

    static final String SQL_LISTE = """
            SELECT a.id AS anomalie_id, TRIM(a.cod_agencia) AS cod_agencia, a.des_agencia, a.num_credito,
                   a.cod_cliente, a.nom_cliente, a.tip_credito, a.famille, a.mon_credito, a.mon_saldo,
                   a.nb_lignes_plan, a.nb_echeances_prevues, a.derniere_echeance, a.detecte_at,
                   s.verdict, s.nb_bloquants, s.nb_attentions, s.bloquant, s.constat, s.lignes_ajoutees,
                   s.lignes_modifiees, s.echeances_selon_duree, s.controle_at, s.ecarte_at, s.ecarte_par_nom,
                   s.ecarte_motif, r.id AS demande_id, r.statut AS demande_statut, r.created_at AS demande_at
              FROM credit_cloture_anomalie a
              LEFT JOIN reconstitution_plan_suivi s
                     ON s.cod_agencia = TRIM(a.cod_agencia) AND s.num_credito = a.num_credito
              LEFT JOIN LATERAL (SELECT d.id, d.statut, d.created_at
                                   FROM reconstitution_plan d
                                  WHERE TRIM(d.cod_agencia) = TRIM(a.cod_agencia) AND d.num_credito = a.num_credito
                                  ORDER BY d.created_at DESC
                                  LIMIT 1) r ON TRUE
             WHERE a.volet = 'SANS_ECHEANCIER' AND a.corrige_at IS NULL
             ORDER BY TRIM(a.cod_agencia), a.num_credito
            """;

    /** Toute la liste de travail : quelques centaines de lignes, lues d'un coup. */
    public List<Ligne> liste() {
        return jdbcClient.sql(SQL_LISTE).query((rs, n) -> new Ligne(
                rs.getLong("anomalie_id"), rs.getString("cod_agencia"), rs.getString("des_agencia"),
                rs.getLong("num_credito"), rs.getString("cod_cliente"), rs.getString("nom_cliente"),
                entier(rs.getObject("tip_credito")), rs.getString("famille"), rs.getBigDecimal("mon_credito"),
                rs.getBigDecimal("mon_saldo"), entier(rs.getObject("nb_lignes_plan")),
                entier(rs.getObject("nb_echeances_prevues")), rs.getObject("derniere_echeance", LocalDate.class),
                rs.getObject("detecte_at", OffsetDateTime.class),
                rs.getString("verdict"), entier(rs.getObject("nb_bloquants")), entier(rs.getObject("nb_attentions")),
                rs.getString("bloquant"), rs.getString("constat"), entier(rs.getObject("lignes_ajoutees")),
                entier(rs.getObject("lignes_modifiees")), entier(rs.getObject("echeances_selon_duree")),
                rs.getObject("controle_at", OffsetDateTime.class), rs.getObject("ecarte_at", OffsetDateTime.class),
                rs.getString("ecarte_par_nom"), rs.getString("ecarte_motif"),
                rs.getObject("demande_id") == null ? null : rs.getLong("demande_id"),
                rs.getString("demande_statut"), rs.getObject("demande_at", OffsetDateTime.class))).list();
    }

    /**
     * Les credits de la liste dont le controle manque, date d'avant {@code avant}, ou a ete fait
     * sur un autre solde. Les credits ecartes ne sont pas recontroles.
     *
     * <p>Un verdict rendu par un controle qui n'existe plus est rejoue sans attendre : jusqu'au
     * 02/01/2027 tout produit autre que le type 7 etait bloque par « Catalogue GOODUS », regle que
     * la V3.7 du script a retiree.</p>
     */
    public List<Cle> aControler(OffsetDateTime avant, int max) {
        return jdbcClient.sql("""
                SELECT TRIM(a.cod_agencia) AS cod_agencia, a.num_credito, a.mon_saldo
                  FROM credit_cloture_anomalie a
                  LEFT JOIN reconstitution_plan_suivi s
                         ON s.cod_agencia = TRIM(a.cod_agencia) AND s.num_credito = a.num_credito
                 WHERE a.volet = 'SANS_ECHEANCIER' AND a.corrige_at IS NULL AND s.ecarte_at IS NULL
                   AND (s.controle_at IS NULL OR s.controle_at < :avant
                        OR s.mon_saldo IS DISTINCT FROM a.mon_saldo
                        OR s.bloquant = 'Catalogue GOODUS')
                 ORDER BY s.controle_at NULLS FIRST, a.num_credito
                 LIMIT :max
                """).param("avant", avant).param("max", max)
                .query((rs, n) -> new Cle(rs.getString("cod_agencia"), rs.getLong("num_credito"),
                        rs.getBigDecimal("mon_saldo"))).list();
    }

    /**
     * Garde le dernier controle d'un credit ; une decision d'ecart deja prise n'est pas touchee.
     * {@code soldeReleve} est le solde de l'anomalie au moment du controle, et non celui que SAF
     * vient de rendre : le passage suivant compare ainsi deux valeurs de meme source, et ne rejoue
     * le controle que si le releve horaire a vu le solde bouger.
     */
    public void enregistrer(Controle c, BigDecimal soldeReleve) {
        jdbcClient.sql("""
                INSERT INTO reconstitution_plan_suivi
                    (cod_agencia, num_credito, verdict, nb_bloquants, nb_attentions, bloquant, constat,
                     lignes_ajoutees, lignes_modifiees, cant_cuotas, echeances_selon_duree, tip_credito,
                     mon_saldo, controle_at)
                VALUES (:a, :n, :verdict, :nbBloquants, :nbAttentions, :bloquant, :constat,
                     :ajoutees, :modifiees, :cantCuotas, :selonDuree, :tipCredito, :monSaldo, CURRENT_TIMESTAMP)
                ON CONFLICT (cod_agencia, num_credito) DO UPDATE SET
                     verdict = EXCLUDED.verdict, nb_bloquants = EXCLUDED.nb_bloquants,
                     nb_attentions = EXCLUDED.nb_attentions, bloquant = EXCLUDED.bloquant,
                     constat = EXCLUDED.constat, lignes_ajoutees = EXCLUDED.lignes_ajoutees,
                     lignes_modifiees = EXCLUDED.lignes_modifiees, cant_cuotas = EXCLUDED.cant_cuotas,
                     echeances_selon_duree = EXCLUDED.echeances_selon_duree, tip_credito = EXCLUDED.tip_credito,
                     mon_saldo = EXCLUDED.mon_saldo, controle_at = EXCLUDED.controle_at
                """)
                .param("a", c.codAgencia()).param("n", c.numCredito()).param("verdict", c.verdict())
                .param("nbBloquants", c.nbBloquants()).param("nbAttentions", c.nbAttentions())
                .param("bloquant", court(c.bloquant(), 120)).param("constat", court(c.constat(), 500))
                .param("ajoutees", c.lignesAjoutees(), java.sql.Types.INTEGER)
                .param("modifiees", c.lignesModifiees(), java.sql.Types.INTEGER)
                .param("cantCuotas", c.cantCuotas(), java.sql.Types.INTEGER)
                .param("selonDuree", c.echeancesSelonDuree(), java.sql.Types.INTEGER)
                .param("tipCredito", c.tipCredito(), java.sql.Types.VARCHAR)
                .param("monSaldo", soldeReleve, java.sql.Types.NUMERIC)
                .update();
    }

    /** Ecarte un credit de la liste de travail. */
    public void ecarter(String codAgencia, Long numCredito, Long parUserId, String parNom, String motif) {
        jdbcClient.sql("""
                INSERT INTO reconstitution_plan_suivi
                    (cod_agencia, num_credito, ecarte_at, ecarte_par_user_id, ecarte_par_nom, ecarte_motif)
                VALUES (:a, :n, CURRENT_TIMESTAMP, :u, :nom, :motif)
                ON CONFLICT (cod_agencia, num_credito) DO UPDATE SET
                     ecarte_at = EXCLUDED.ecarte_at, ecarte_par_user_id = EXCLUDED.ecarte_par_user_id,
                     ecarte_par_nom = EXCLUDED.ecarte_par_nom, ecarte_motif = EXCLUDED.ecarte_motif
                """).param("a", codAgencia).param("n", numCredito).param("u", parUserId).param("nom", parNom)
                .param("motif", court(motif, 500)).update();
    }

    /** Remet dans la liste un credit ecarte ; rend faux s'il ne l'etait pas. */
    public boolean remettre(String codAgencia, Long numCredito) {
        return jdbcClient.sql("""
                UPDATE reconstitution_plan_suivi
                   SET ecarte_at = NULL, ecarte_par_user_id = NULL, ecarte_par_nom = NULL, ecarte_motif = NULL
                 WHERE cod_agencia = :a AND num_credito = :n AND ecarte_at IS NOT NULL
                """).param("a", codAgencia).param("n", numCredito).update() == 1;
    }

    /** Le credit est-il dans la liste de travail (anomalie ouverte) ? */
    public boolean dansLaListe(String codAgencia, Long numCredito) {
        return jdbcClient.sql("""
                SELECT EXISTS (SELECT 1 FROM credit_cloture_anomalie a
                                WHERE a.volet = 'SANS_ECHEANCIER' AND a.corrige_at IS NULL
                                  AND TRIM(a.cod_agencia) = :a AND a.num_credito = :n)
                """).param("a", codAgencia).param("n", numCredito).query(Boolean.class).single();
    }

    /** La date du controle le plus recent, toutes lignes confondues ; null si aucun. */
    public OffsetDateTime dernierControle() {
        return jdbcClient.sql("SELECT MAX(controle_at) FROM reconstitution_plan_suivi")
                .query(OffsetDateTime.class).optional().orElse(null);
    }

    private static Integer entier(Object o) {
        return o instanceof Number n ? n.intValue() : null;
    }

    private static String court(String s, int max) {
        return s == null ? null : s.substring(0, Math.min(max, s.length()));
    }
}
