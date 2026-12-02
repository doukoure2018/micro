package io.digiservices.ecreditservice.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Les auteurs des avis du circuit de credit (V229) : qui a signe, et comment le joindre.
 *
 * <p>Chaque avis donne depuis la V229 porte le compte de son auteur. Pour l'existant, signe
 * d'un simple texte, l'auteur est retrouve a la lecture — voir {@code AvisActeursService}.</p>
 */
@Repository
@RequiredArgsConstructor
public class AvisActeursRepository {

    /** Les seules colonnes d'auteur que {@link #signer} accepte : jamais un nom venu d'ailleurs. */
    private static final Set<String> COLONNES = Set.of(
            "avis_da_user_id", "avis_dr_user_id", "avis_de_user_id", "avis_dg_user_id");

    private static final String CONTACT = """
            SELECT u.user_id, u.first_name, u.last_name, u.email, u.phone,
                   COALESCE(u.enabled, FALSE) AS actif, u.agence_id, u.delegation_id,
                   (SELECT STRING_AGG(r.name, ',') FROM user_roles ur JOIN roles r ON r.role_id = ur.role_id
                     WHERE ur.user_id = u.user_id) AS roles,
                   COALESCE(u.service, '') AS service,
                   pv.libele AS point_vente, a.libele AS agence, dl.libele AS delegation
              FROM users u
              LEFT JOIN pointvente pv ON pv.id = u.pointvente_id
              LEFT JOIN agence a ON a.id = u.agence_id
              LEFT JOIN delegation dl ON dl.id = u.delegation_id
            """;

    private final JdbcClient jdbcClient;

    /** Ce qu'il faut du dossier pour juger un perimetre et lire ses avis ; nul si le dossier n'existe pas. */
    public Map<String, Object> dossier(Long demandeId) {
        return jdbcClient.sql("""
                SELECT d.agence, d.delegation, d.agent_credit_affecte,
                       d.avis_agent_credit, d.avis_ac_user_id, d.date_avis_ac,
                       d.avis_da, d.avis_da_user_id, d.validated_by_da, d.date_validation_da,
                       d.avis_dr, d.avis_dr_user_id, d.validated_by_dr, d.date_validation_dr,
                       d.avis_de, d.avis_de_user_id, d.validated_by_de, d.date_validation_de,
                       d.avis_dg, d.avis_dg_user_id, d.validated_by_dg, d.date_validation_dg
                  FROM demandeindividuel d
                 WHERE d.demandeindividuel_id = :id
                """).param("id", demandeId).query().listOfRows().stream().findFirst().orElse(null);
    }

    /** Pose le compte de l'auteur sur l'avis qui vient d'etre donne. */
    public void signer(String colonne, Long demandeId, Long userId) {
        if (!COLONNES.contains(colonne)) {
            throw new IllegalArgumentException("Colonne d'auteur inconnue : " + colonne);
        }
        jdbcClient.sql("UPDATE demandeindividuel SET " + colonne + " = :u WHERE demandeindividuel_id = :id")
                .param("u", userId).param("id", demandeId).update();
    }

    /**
     * Fige l'avis de l'agent a l'approbation : le dernier avis qu'il a ecrit sur ce dossier
     * (table avis) devient avis_agent_credit, avec son compte et la date. Le texte automatique
     * « Corrections effectuées », envoye a la place d'un avis lors d'une resoumission, n'est
     * jamais garde comme avis.
     */
    public void figerAvisAgent(Long demandeId, Long userId) {
        jdbcClient.sql("""
                UPDATE demandeindividuel d
                   SET avis_agent_credit = COALESCE(
                           (SELECT a.libele FROM avis a
                             WHERE a.demandeindividuel_id = d.demandeindividuel_id AND a.id_user = :u
                             ORDER BY COALESCE(a.updated_date, a.date_creation) DESC, a.avis_id DESC LIMIT 1),
                           NULLIF(d.avis_agent_credit, 'Corrections effectuées')),
                       avis_ac_user_id = :u,
                       date_avis_ac = CURRENT_TIMESTAMP
                 WHERE d.demandeindividuel_id = :id
                """).param("u", userId).param("id", demandeId).update();
    }

    public Map<String, Object> contact(Long userId) {
        return jdbcClient.sql(CONTACT + " WHERE u.user_id = :id").param("id", userId)
                .query().listOfRows().stream().findFirst().orElse(null);
    }

    /** Tous les comptes qui portent exactement ce « Prenom Nom » (l'ancienne signature). */
    public List<Map<String, Object>> contactsParNom(String nom) {
        return jdbcClient.sql(CONTACT + """
                 WHERE TRIM(COALESCE(u.first_name, '')) || ' ' || TRIM(COALESCE(u.last_name, '')) = TRIM(:nom)
                    OR COALESCE(u.first_name, '') || ' ' || COALESCE(u.last_name, '') = :nom
                """).param("nom", nom).query().listOfRows();
    }

    /** Les avis ecrits dans la table avis pour ce dossier, du plus recent au plus ancien. */
    public List<Map<String, Object>> commentaires(Long demandeId) {
        return jdbcClient.sql("""
                SELECT a.avis_id, a.libele, a.id_user, COALESCE(a.updated_date, a.date_creation) AS date_avis,
                       EXISTS (SELECT 1 FROM user_roles ur JOIN roles r ON r.role_id = ur.role_id
                                WHERE ur.user_id = a.id_user AND r.name = 'AGENT_CREDIT') AS agent
                  FROM avis a
                 WHERE a.demandeindividuel_id = :id
                 ORDER BY COALESCE(a.updated_date, a.date_creation) DESC, a.avis_id DESC
                """).param("id", demandeId).query().listOfRows();
    }
}
