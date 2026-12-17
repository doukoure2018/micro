package io.digiservices.ecreditservice.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Le journal des retablissements de credits clotures (V242). Chaque ligne est posee AVANT
 * l'ecriture dans SAF, avec la photo du credit : c'est elle qui permet le retour a l'etat initial.
 */
@Repository
@RequiredArgsConstructor
public class CreditClotureRetablissementRepository {

    private final JdbcClient jdbcClient;

    /** Ce qu'il faut pour ouvrir une ligne. */
    public record Ouverture(Long anomalieId, String codAgencia, Long numCredito, String codCliente,
                            String nomCliente, String etatAvant, BigDecimal soldeAvant,
                            LocalDate fecCancelacionAvant, int nbEcheances, BigDecimal capitalOuvert,
                            BigDecimal interetsOuverts, BigDecimal resteTotal, int nbRecus, String photoJson,
                            String etatEcrit, BigDecimal soldeEcrit, boolean refinancementLeve,
                            String motif, Long parUserId, String parNom) {
    }

    /** Une ligne du journal, telle que l'ecran la montre. */
    public record Ligne(Long id, Long anomalieId, String codAgencia, Long numCredito, String codCliente,
                        String nomCliente, String statut, String etatAvant, BigDecimal soldeAvant,
                        String etatEcrit, BigDecimal soldeEcrit, String etatRelu, BigDecimal soldeRelu,
                        int nbEcheances, BigDecimal capitalOuvert, BigDecimal interetsOuverts,
                        BigDecimal resteTotal, boolean refinancementLeve, String motif, String parNom,
                        String erreur, OffsetDateTime createdAt, OffsetDateTime termineAt,
                        String annuleParNom, OffsetDateTime annuleAt, String annuleMotif) {
    }

    /**
     * Ouvre la ligne EN_COURS. L'index unique « un retablissement vivant par credit » fait echouer
     * un second appel concurrent : c'est le verrou contre le double clic.
     */
    public Long ouvrir(Ouverture o) {
        return jdbcClient.sql("""
                INSERT INTO credit_cloture_retablissement
                    (anomalie_id, cod_agencia, num_credito, cod_cliente, nom_cliente, statut,
                     etat_avant, solde_avant, fec_cancelacion_avant, nb_echeances, capital_ouvert,
                     interets_ouverts, reste_total, nb_recus, photo, etat_ecrit, solde_ecrit,
                     refinancement_leve, motif, par_user_id, par_nom)
                VALUES (:anomalieId, :codAgencia, :numCredito, :codCliente, :nomCliente, 'EN_COURS',
                     :etatAvant, :soldeAvant, :fecCancelacionAvant, :nbEcheances, :capitalOuvert,
                     :interetsOuverts, :resteTotal, :nbRecus, CAST(:photo AS jsonb), :etatEcrit, :soldeEcrit,
                     :refinancementLeve, :motif, :parUserId, :parNom)
                RETURNING id
                """)
                .param("anomalieId", o.anomalieId()).param("codAgencia", o.codAgencia())
                .param("numCredito", o.numCredito()).param("codCliente", o.codCliente())
                .param("nomCliente", o.nomCliente()).param("etatAvant", o.etatAvant())
                .param("soldeAvant", o.soldeAvant()).param("fecCancelacionAvant", o.fecCancelacionAvant())
                .param("nbEcheances", o.nbEcheances()).param("capitalOuvert", o.capitalOuvert())
                .param("interetsOuverts", o.interetsOuverts()).param("resteTotal", o.resteTotal())
                .param("nbRecus", o.nbRecus()).param("photo", o.photoJson())
                .param("etatEcrit", o.etatEcrit()).param("soldeEcrit", o.soldeEcrit())
                .param("refinancementLeve", o.refinancementLeve()).param("motif", o.motif())
                .param("parUserId", o.parUserId()).param("parNom", o.parNom())
                .query(Long.class).single();
    }

    /** Fige l'issue : RETABLI, ECHEC ou A_VERIFIER, avec ce que SAF montre a la relecture. */
    public void terminer(Long id, String statut, String etatRelu, BigDecimal soldeRelu, String erreur) {
        jdbcClient.sql("""
                UPDATE credit_cloture_retablissement
                   SET statut = :statut, etat_relu = :etatRelu, solde_relu = :soldeRelu,
                       erreur = :erreur, termine_at = CURRENT_TIMESTAMP
                 WHERE id = :id AND statut = 'EN_COURS'
                """)
                .param("id", id).param("statut", statut).param("etatRelu", etatRelu)
                .param("soldeRelu", soldeRelu)
                .param("erreur", erreur == null ? null : erreur.substring(0, Math.min(500, erreur.length())))
                .update();
    }

    /** Un retablissement est-il deja vivant pour ce credit ? */
    public boolean vivant(String codAgencia, Long numCredito) {
        return jdbcClient.sql("""
                SELECT EXISTS (SELECT 1 FROM credit_cloture_retablissement
                                WHERE cod_agencia = :a AND num_credito = :n
                                  AND statut IN ('EN_COURS', 'RETABLI', 'A_VERIFIER'))
                """).param("a", codAgencia).param("n", numCredito).query(Boolean.class).single();
    }

    /** Les ecritures de cette personne aujourd'hui (jour du serveur) : le plafond journalier. */
    public int ecritsAujourdhui(Long userId) {
        return jdbcClient.sql("""
                SELECT count(*) FROM credit_cloture_retablissement
                 WHERE par_user_id = :u AND statut IN ('EN_COURS', 'RETABLI', 'A_VERIFIER')
                   AND created_at >= date_trunc('day', CURRENT_TIMESTAMP)
                """).param("u", userId).query(Integer.class).single();
    }

    /** Referme l'alerte du credit retabli, avec son motif propre. */
    public void cloreAnomalie(Long anomalieId, BigDecimal resteTotal) {
        jdbcClient.sql("""
                UPDATE credit_cloture_anomalie
                   SET corrige_at = COALESCE(corrige_at, CURRENT_TIMESTAMP),
                       fermeture_motif = 'RETABLI',
                       reste_a_la_correction = COALESCE(reste_a_la_correction, :reste, reste_total),
                       famille_a_la_correction = COALESCE(famille_a_la_correction, famille)
                 WHERE id = :id
                """).param("id", anomalieId).param("reste", resteTotal).update();
    }

    /** Ce que le retour a l'etat initial doit retrouver dans SAF, tire de la photo. */
    public record PourRetour(Long id, Long anomalieId, String codAgencia, Long numCredito, String statut,
                             String etatAvant, BigDecimal soldeAvant, String etatEcrit, BigDecimal soldeEcrit,
                             int nbEcheances, BigDecimal capitalOuvert, BigDecimal resteTotal, int nbRecus) {
    }

    public Optional<PourRetour> pourRetour(Long id) {
        return jdbcClient.sql("""
                SELECT id, anomalie_id, cod_agencia, num_credito, statut, etat_avant, solde_avant,
                       etat_ecrit, solde_ecrit, nb_echeances, capital_ouvert, reste_total, nb_recus
                  FROM credit_cloture_retablissement WHERE id = :id
                """).param("id", id).query((rs, n) -> {
                    Number anomalie = (Number) rs.getObject("anomalie_id");
                    return new PourRetour(rs.getLong("id"), anomalie == null ? null : anomalie.longValue(),
                            rs.getString("cod_agencia"), rs.getLong("num_credito"), rs.getString("statut"),
                            rs.getString("etat_avant"), rs.getBigDecimal("solde_avant"),
                            rs.getString("etat_ecrit"), rs.getBigDecimal("solde_ecrit"),
                            rs.getInt("nb_echeances"), rs.getBigDecimal("capital_ouvert"),
                            rs.getBigDecimal("reste_total"), rs.getInt("nb_recus"));
                }).optional();
    }

    /**
     * Fige le retour a l'etat initial. Le credit n'a plus de retablissement vivant : il pourra
     * etre retabli de nouveau, et l'alerte le reprendra a son prochain passage.
     */
    public int annuler(Long id, Long userId, String nom, String motif) {
        return jdbcClient.sql("""
                UPDATE credit_cloture_retablissement
                   SET statut = 'ANNULE', annule_par_user_id = :u, annule_par_nom = :nom,
                       annule_at = CURRENT_TIMESTAMP, annule_motif = :motif
                 WHERE id = :id AND statut = 'RETABLI'
                """).param("id", id).param("u", userId).param("nom", nom).param("motif", motif).update();
    }

    public Optional<Ligne> parId(Long id) {
        return jdbcClient.sql(SELECT + " WHERE id = :id").param("id", id).query(this::ligne).optional();
    }

    /** Le dernier retablissement de ce credit, quel que soit son statut. */
    public Optional<Ligne> dernier(String codAgencia, Long numCredito) {
        return jdbcClient.sql(SELECT + " WHERE cod_agencia = :a AND num_credito = :n ORDER BY id DESC LIMIT 1")
                .param("a", codAgencia).param("n", numCredito).query(this::ligne).optional();
    }

    public List<Ligne> journal(int max) {
        return jdbcClient.sql(SELECT + " ORDER BY id DESC LIMIT :max").param("max", max).query(this::ligne).list();
    }

    private static final String SELECT = """
            SELECT id, anomalie_id, cod_agencia, num_credito, cod_cliente, nom_cliente, statut,
                   etat_avant, solde_avant, etat_ecrit, solde_ecrit, etat_relu, solde_relu,
                   nb_echeances, capital_ouvert, interets_ouverts, reste_total, refinancement_leve,
                   motif, par_nom, erreur, created_at, termine_at,
                   annule_par_nom, annule_at, annule_motif
              FROM credit_cloture_retablissement
            """;

    private Ligne ligne(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        Number anomalie = (Number) rs.getObject("anomalie_id");
        return new Ligne(rs.getLong("id"), anomalie == null ? null : anomalie.longValue(),
                rs.getString("cod_agencia"), rs.getLong("num_credito"), rs.getString("cod_cliente"),
                rs.getString("nom_cliente"), rs.getString("statut"), rs.getString("etat_avant"),
                rs.getBigDecimal("solde_avant"), rs.getString("etat_ecrit"), rs.getBigDecimal("solde_ecrit"),
                rs.getString("etat_relu"), rs.getBigDecimal("solde_relu"), rs.getInt("nb_echeances"),
                rs.getBigDecimal("capital_ouvert"), rs.getBigDecimal("interets_ouverts"),
                rs.getBigDecimal("reste_total"), rs.getBoolean("refinancement_leve"), rs.getString("motif"),
                rs.getString("par_nom"), rs.getString("erreur"),
                rs.getObject("created_at", OffsetDateTime.class), rs.getObject("termine_at", OffsetDateTime.class),
                rs.getString("annule_par_nom"), rs.getObject("annule_at", OffsetDateTime.class),
                rs.getString("annule_motif"));
    }
}
