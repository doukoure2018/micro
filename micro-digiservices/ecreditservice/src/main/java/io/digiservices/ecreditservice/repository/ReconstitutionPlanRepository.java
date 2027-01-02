package io.digiservices.ecreditservice.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Les demandes de reconstitution du plan d'un credit et leur journal (V251). La ligne est posee a
 * la demande, avec le plan tel que SAF le porte et le plan a ecrire ; elle n'est jamais supprimee.
 */
@Repository
@RequiredArgsConstructor
public class ReconstitutionPlanRepository {

    private final JdbcClient jdbcClient;

    /** Ce qu'il faut pour poser une demande. Les cinq derniers champs sont du JSON. */
    public record Demande(String codEmpresa, String codAgencia, Long numCredito, String codCliente, String nomCliente,
                          String tipCredito, String indEstado, BigDecimal monCredito, BigDecimal monSaldo,
                          int cantCuotas, int nbMouvements, BigDecimal capitalMouvements, BigDecimal interetsMouvements,
                          int lignesAvant, int lignesApres, int lignesAjoutees, int lignesModifiees, int nbAttentions,
                          String colonnesJson, String typesJson, String planAvantJson, String planApresJson,
                          String controlesJson, String motif, Long parUserId, String parNom) {
    }

    /** Une ligne du journal, telle que l'ecran la montre : sans les plans. */
    public record Ligne(Long id, String codAgencia, Long numCredito, String codCliente, String nomCliente,
                        String tipCredito, String statut, BigDecimal monCredito, BigDecimal monSaldo, int cantCuotas,
                        int lignesAvant, int lignesApres, int lignesAjoutees, int lignesModifiees, int nbAttentions,
                        String motif, Long demandeParUserId, String demandeParNom, OffsetDateTime createdAt,
                        String valideParNom, OffsetDateTime valideAt, String refuseParNom, OffsetDateTime refuseAt,
                        String refusMotif, String erreur, OffsetDateTime termineAt,
                        String annuleParNom, OffsetDateTime annuleAt, String annuleMotif) {
    }

    /** La demande entiere, plans compris, pour l'ecriture, le retour et la fiche. */
    public record Complete(Ligne ligne, String codEmpresa, String indEstado, int nbMouvements,
                           BigDecimal capitalMouvements, BigDecimal interetsMouvements, String colonnesJson,
                           String typesJson, String planAvantJson, String planApresJson, String controlesJson) {
    }

    private static final String COLONNES_LIGNE = """
            id, cod_agencia, num_credito, cod_cliente, nom_cliente, tip_credito, statut, mon_credito, mon_saldo,
            cant_cuotas, lignes_avant, lignes_apres, lignes_ajoutees, lignes_modifiees, nb_attentions, motif,
            demande_par_user_id, demande_par_nom, created_at, valide_par_nom, valide_at, refuse_par_nom, refuse_at,
            refus_motif, erreur, termine_at, annule_par_nom, annule_at, annule_motif
            """;

    private static Ligne ligne(ResultSet rs) throws SQLException {
        return new Ligne(rs.getLong("id"), rs.getString("cod_agencia"), rs.getLong("num_credito"),
                rs.getString("cod_cliente"), rs.getString("nom_cliente"), rs.getString("tip_credito"),
                rs.getString("statut"), rs.getBigDecimal("mon_credito"), rs.getBigDecimal("mon_saldo"),
                rs.getInt("cant_cuotas"), rs.getInt("lignes_avant"), rs.getInt("lignes_apres"),
                rs.getInt("lignes_ajoutees"), rs.getInt("lignes_modifiees"), rs.getInt("nb_attentions"),
                rs.getString("motif"), rs.getLong("demande_par_user_id"), rs.getString("demande_par_nom"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getString("valide_par_nom"),
                rs.getObject("valide_at", OffsetDateTime.class), rs.getString("refuse_par_nom"),
                rs.getObject("refuse_at", OffsetDateTime.class), rs.getString("refus_motif"),
                rs.getString("erreur"), rs.getObject("termine_at", OffsetDateTime.class),
                rs.getString("annule_par_nom"), rs.getObject("annule_at", OffsetDateTime.class),
                rs.getString("annule_motif"));
    }

    /**
     * Pose la demande. L'index unique « une reconstitution en cours par credit » fait echouer un
     * second appel concurrent : c'est le verrou contre le double clic.
     */
    public Long demander(Demande d) {
        return jdbcClient.sql("""
                INSERT INTO reconstitution_plan
                    (cod_empresa, cod_agencia, num_credito, cod_cliente, nom_cliente, tip_credito, statut,
                     ind_estado, mon_credito, mon_saldo, cant_cuotas, nb_mouvements, capital_mouvements,
                     interets_mouvements, lignes_avant, lignes_apres, lignes_ajoutees, lignes_modifiees,
                     nb_attentions, colonnes, types_colonnes, plan_avant, plan_apres, controles, motif,
                     demande_par_user_id, demande_par_nom)
                VALUES (:codEmpresa, :codAgencia, :numCredito, :codCliente, :nomCliente, :tipCredito, 'DEMANDEE',
                     :indEstado, :monCredito, :monSaldo, :cantCuotas, :nbMouvements, :capitalMouvements,
                     :interetsMouvements, :lignesAvant, :lignesApres, :lignesAjoutees, :lignesModifiees,
                     :nbAttentions, CAST(:colonnes AS jsonb), CAST(:types AS jsonb), CAST(:planAvant AS jsonb),
                     CAST(:planApres AS jsonb), CAST(:controles AS jsonb), :motif, :parUserId, :parNom)
                RETURNING id
                """)
                .param("codEmpresa", d.codEmpresa()).param("codAgencia", d.codAgencia())
                .param("numCredito", d.numCredito()).param("codCliente", d.codCliente())
                .param("nomCliente", d.nomCliente()).param("tipCredito", d.tipCredito())
                .param("indEstado", d.indEstado()).param("monCredito", d.monCredito())
                .param("monSaldo", d.monSaldo()).param("cantCuotas", d.cantCuotas())
                .param("nbMouvements", d.nbMouvements()).param("capitalMouvements", d.capitalMouvements())
                .param("interetsMouvements", d.interetsMouvements()).param("lignesAvant", d.lignesAvant())
                .param("lignesApres", d.lignesApres()).param("lignesAjoutees", d.lignesAjoutees())
                .param("lignesModifiees", d.lignesModifiees()).param("nbAttentions", d.nbAttentions())
                .param("colonnes", d.colonnesJson()).param("types", d.typesJson())
                .param("planAvant", d.planAvantJson()).param("planApres", d.planApresJson())
                .param("controles", d.controlesJson()).param("motif", d.motif())
                .param("parUserId", d.parUserId()).param("parNom", d.parNom())
                .query(Long.class).single();
    }

    /** Une reconstitution est-elle deja en cours pour ce credit ? */
    public boolean vivante(String codAgencia, Long numCredito) {
        return jdbcClient.sql("""
                SELECT EXISTS (SELECT 1 FROM reconstitution_plan
                                WHERE cod_agencia = :a AND num_credito = :n
                                  AND statut IN ('DEMANDEE', 'EN_COURS', 'A_VERIFIER'))
                """).param("a", codAgencia).param("n", numCredito).query(Boolean.class).single();
    }

    /** Les ecritures deja parties aujourd'hui, pour le plafond du jour. */
    public int ecrituresDuJour() {
        return jdbcClient.sql("""
                SELECT COUNT(*) FROM reconstitution_plan
                 WHERE valide_at >= CURRENT_DATE AND statut IN ('EN_COURS', 'RECONSTITUE', 'A_VERIFIER', 'ANNULE')
                """).query(Integer.class).single();
    }

    /**
     * La seconde personne prend la demande : DEMANDEE -> EN_COURS. Rend faux si la demande n'est
     * plus en attente (une autre personne vient de la prendre) : l'ecriture ne part alors pas.
     */
    public boolean prendre(Long id, Long parUserId, String parNom) {
        return jdbcClient.sql("""
                UPDATE reconstitution_plan
                   SET statut = 'EN_COURS', valide_par_user_id = :u, valide_par_nom = :nom, valide_at = CURRENT_TIMESTAMP
                 WHERE id = :id AND statut = 'DEMANDEE' AND demande_par_user_id <> :u
                """).param("id", id).param("u", parUserId).param("nom", parNom).update() == 1;
    }

    /** Fige l'issue de l'ecriture : RECONSTITUE, ECHEC ou A_VERIFIER. */
    public void terminer(Long id, String statut, String erreur) {
        jdbcClient.sql("""
                UPDATE reconstitution_plan
                   SET statut = :statut, erreur = :erreur, termine_at = CURRENT_TIMESTAMP
                 WHERE id = :id AND statut = 'EN_COURS'
                """).param("id", id).param("statut", statut).param("erreur", court(erreur)).update();
    }

    /** Ecarte une demande en attente : refusee par une personne, ou perimee parce que SAF a change. */
    public boolean ecarter(Long id, String statut, Long parUserId, String parNom, String motif) {
        return jdbcClient.sql("""
                UPDATE reconstitution_plan
                   SET statut = :statut, refuse_par_user_id = :u, refuse_par_nom = :nom,
                       refuse_at = CURRENT_TIMESTAMP, refus_motif = :motif
                 WHERE id = :id AND statut = 'DEMANDEE'
                """).param("id", id).param("statut", statut).param("u", parUserId).param("nom", parNom)
                .param("motif", court(motif)).update() == 1;
    }

    /** Marque le retour a l'etat initial. */
    public void annuler(Long id, Long parUserId, String parNom, String motif) {
        jdbcClient.sql("""
                UPDATE reconstitution_plan
                   SET statut = 'ANNULE', annule_par_user_id = :u, annule_par_nom = :nom,
                       annule_at = CURRENT_TIMESTAMP, annule_motif = :motif
                 WHERE id = :id AND statut = 'RECONSTITUE'
                """).param("id", id).param("u", parUserId).param("nom", parNom).param("motif", court(motif)).update();
    }

    public Optional<Ligne> parId(Long id) {
        return jdbcClient.sql("SELECT " + COLONNES_LIGNE + " FROM reconstitution_plan WHERE id = :id")
                .param("id", id).query((rs, n) -> ligne(rs)).optional();
    }

    public Optional<Complete> complete(Long id) {
        return jdbcClient.sql("SELECT " + COLONNES_LIGNE + """
                , cod_empresa, ind_estado, nb_mouvements, capital_mouvements, interets_mouvements,
                  colonnes::text AS colonnes, types_colonnes::text AS types_colonnes,
                  plan_avant::text AS plan_avant, plan_apres::text AS plan_apres, controles::text AS controles
                FROM reconstitution_plan WHERE id = :id
                """).param("id", id).query((rs, n) -> new Complete(ligne(rs), rs.getString("cod_empresa"),
                rs.getString("ind_estado"), rs.getInt("nb_mouvements"), rs.getBigDecimal("capital_mouvements"),
                rs.getBigDecimal("interets_mouvements"), rs.getString("colonnes"), rs.getString("types_colonnes"),
                rs.getString("plan_avant"), rs.getString("plan_apres"), rs.getString("controles"))).optional();
    }

    /** Le journal, du plus recent au plus ancien, les demandes en attente en tete. */
    public List<Ligne> journal(int max) {
        return jdbcClient.sql("SELECT " + COLONNES_LIGNE + """
                FROM reconstitution_plan
                ORDER BY CASE WHEN statut IN ('DEMANDEE', 'EN_COURS', 'A_VERIFIER') THEN 0 ELSE 1 END, created_at DESC
                LIMIT :max
                """).param("max", max).query((rs, n) -> ligne(rs)).list();
    }

    private static String court(String s) {
        return s == null ? null : s.substring(0, Math.min(500, s.length()));
    }
}
