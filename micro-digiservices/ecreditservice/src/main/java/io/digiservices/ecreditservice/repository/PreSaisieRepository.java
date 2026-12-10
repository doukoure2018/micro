package io.digiservices.ecreditservice.repository;

import io.digiservices.ecreditservice.dto.DemandeIndividuel;
import io.digiservices.ecreditservice.dto.GarantiePropose;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/**
 * Lectures et ecritures propres au dossier de pre-saisie : la demande de reference d'un
 * membre, ses garanties, et la trace de ce qui a ete repris (V236).
 */
@Repository
@RequiredArgsConstructor
public class PreSaisieRepository {

    private final JdbcClient jdbcClient;

    /** Les demandes qui ne peuvent pas servir de reference : rejetees ou annulees. */
    private static final String EXCLUSION = """
            AND COALESCE(statut_demande, '') NOT IN ('REJET', 'REJECTED', 'ANNULE')
            AND COALESCE(validation_state, '') NOT IN ('REJETE_DG', 'ANNULATION_DEMANDEE')
            AND COALESCE(statut_selection, '') <> 'ANNULE'
            """;

    /** La derniere demande validee jusqu'au bout pour ce membre. */
    public Optional<DemandeIndividuel> findDerniereValidee(String numeroMembre) {
        return jdbcClient.sql("""
                        SELECT * FROM demandeindividuel
                        WHERE numero_membre = :numero AND validation_state = 'VALIDATED_FINAL'
                        ORDER BY createdat DESC, demandeindividuel_id DESC LIMIT 1
                        """)
                .param("numero", numeroMembre)
                .query(DemandeIndividuel.class).optional();
    }

    /** A defaut : la derniere demande ni rejetee ni annulee (demande encore en circuit, ou jamais finalisee). */
    public Optional<DemandeIndividuel> findDerniereVivante(String numeroMembre) {
        return jdbcClient.sql("SELECT * FROM demandeindividuel WHERE numero_membre = :numero " + EXCLUSION
                        + " ORDER BY createdat DESC, demandeindividuel_id DESC LIMIT 1")
                .param("numero", numeroMembre)
                .query(DemandeIndividuel.class).optional();
    }

    public List<GarantiePropose> findGaranties(Long demandeId) {
        return jdbcClient.sql("SELECT * FROM garantie_propose WHERE demandeindividuel_id = :id ORDER BY garantie_propose_id")
                .param("id", demandeId)
                .query(GarantiePropose.class).list();
    }

    /** Le numero de membre d'une demande, pour verifier qu'une demande d'origine est bien celle du meme membre. */
    public Optional<String> numeroMembreDe(Long demandeId) {
        return jdbcClient.sql("SELECT numero_membre FROM demandeindividuel WHERE demandeindividuel_id = :id")
                .param("id", demandeId)
                .query(String.class).optional();
    }

    /** Trace de la pre-saisie sur la demande creee (colonnes V236, toutes nullables). */
    public int tracer(Long demandeId, Long demandeOrigineId, String origineJson, String creditEnCoursJson,
                      String scoreJson, String motifDeverrouillage, String statutCreditSource) {
        return jdbcClient.sql("""
                        UPDATE demandeindividuel
                        SET demande_origine_id = :origine,
                            pre_saisie_origine = CAST(:origineJson AS jsonb),
                            pre_saisie_credit_en_cours = CAST(:creditJson AS jsonb),
                            pre_saisie_score = CAST(:scoreJson AS jsonb),
                            identite_deverrouillee_motif = :motif,
                            statut_credit_source = :source
                        WHERE demandeindividuel_id = :id
                        """)
                .param("origine", demandeOrigineId)
                .param("origineJson", origineJson)
                .param("creditJson", creditEnCoursJson)
                .param("scoreJson", scoreJson)
                .param("motif", motifDeverrouillage)
                .param("source", statutCreditSource)
                .param("id", demandeId)
                .update();
    }
}
