package io.digiservices.ecreditservice.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Destinataires des alertes du portefeuille credits SAF, resolus depuis le
 * rattachement digi (pointvente.code = COD_AGENCIA SAF) :
 * agents de credit par point de service, DA par agence, DR par delegation.
 */
@Repository
@RequiredArgsConstructor
public class AlerteDestinatairesRepository {

    /**
     * Destinataire d'une alerte. {@code userId} et {@code delegationId} ne servent pas a l'envoi
     * mais au journal des alertes (V175) : ils permettent au barometre d'usage de compter les
     * envois par role et par delegation.
     */
    public record Destinataire(String email, String nom, List<String> codesSaf, Long userId, Long delegationId) {
        public Destinataire(String email, String nom, List<String> codesSaf) {
            this(email, nom, codesSaf, null, null);
        }
    }

    private final JdbcClient jdbcClient;

    /** Agents de credit avec e-mail : chacun porte le code SAF de SON point de service. */
    public List<Destinataire> agentsCredit() {
        return jdbcClient.sql("""
                SELECT u.user_id, u.email, TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom,
                       p.code, a.delegation_id
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.user_id
                JOIN roles r ON r.role_id = ur.role_id
                JOIN pointvente p ON p.id = u.pointvente_id
                LEFT JOIN agence a ON a.id = p.agence_id
                WHERE r.name = 'AGENT_CREDIT' AND u.email IS NOT NULL AND u.email <> ''
                  AND p.code IS NOT NULL
                """)
                .query((rs, n) -> new Destinataire(rs.getString("email"), rs.getString("nom"),
                        List.of(rs.getString("code")), rs.getLong("user_id"), (Long) rs.getObject("delegation_id")))
                .list();
    }

    /** Destinataire d'un signalement : e-mail, nom, telephone (SMS optionnel) et role. */
    public record DestinatairePointService(Long userId, String email, String nom, String phone, String role) {
    }

    /**
     * Agents de credit d'un point de service (par code SAF) et DA de l'agence en copie :
     * destinataires d'un signalement de numero de telephone (V156).
     */
    public List<DestinatairePointService> agentsEtDaDuPointService(String codAgencia) {
        return jdbcClient.sql("""
                SELECT u.user_id, u.email, u.phone, r.name AS role,
                       TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.user_id
                JOIN roles r ON r.role_id = ur.role_id
                WHERE u.email IS NOT NULL AND u.email <> ''
                  AND (
                        (r.name = 'AGENT_CREDIT' AND u.pointvente_id IN (
                            SELECT id FROM pointvente WHERE code = :code))
                     OR (r.name = 'DA' AND u.agence_id IN (
                            SELECT agence_id FROM pointvente WHERE code = :code))
                  )
                ORDER BY CASE r.name WHEN 'AGENT_CREDIT' THEN 0 ELSE 1 END, u.user_id
                """)
                .param("code", codAgencia)
                .query((rs, n) -> new DestinatairePointService(rs.getLong("user_id"), rs.getString("email"),
                        rs.getString("nom"), rs.getString("phone"), rs.getString("role")))
                .list();
    }

    /** Administrateurs (SUPER_ADMIN) avec e-mail : destinataires des alertes techniques. */
    public List<Destinataire> superAdmins() {
        return jdbcClient.sql("""
                SELECT DISTINCT u.email, TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.user_id
                JOIN roles r ON r.role_id = ur.role_id
                WHERE r.name = 'SUPER_ADMIN' AND u.enabled AND u.email IS NOT NULL AND u.email <> ''
                """)
                .query((rs, n) -> new Destinataire(rs.getString("email"), rs.getString("nom"), List.of()))
                .list();
    }

    /**
     * Direction generale, Direction de l'exploitation et DSIG : destinataires du rapport
     * hebdomadaire d'usage (V176, lot 3). La DE et la DSIG sont des MANAGER avec un service.
     */
    public List<Destinataire> directions() {
        return jdbcClient.sql("""
                SELECT DISTINCT u.user_id, u.email,
                       TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.user_id
                JOIN roles r ON r.role_id = ur.role_id
                WHERE COALESCE(u.enabled, FALSE) AND u.email IS NOT NULL AND u.email <> ''
                  AND (r.name = 'DG'
                       OR (r.name = 'MANAGER' AND UPPER(COALESCE(u.service, '')) IN ('DE', 'DSIG')))
                """)
                .query((rs, n) -> new Destinataire(rs.getString("email"), rs.getString("nom"),
                        List.of(), rs.getLong("user_id"), null))
                .list();
    }

    /**
     * Comptes actifs du service DSIG, avec e-mail. Destinataires des alertes techniques qui ne
     * concernent que l'informatique : credits a solde negatif (V177), et eux seuls — ce n'est pas
     * une information de gestion pour le reseau.
     */
    public List<Destinataire> serviceDsig() {
        return jdbcClient.sql("""
                SELECT DISTINCT u.user_id, u.email,
                       TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom
                FROM users u
                WHERE UPPER(COALESCE(u.service, '')) = 'DSIG'
                  AND COALESCE(u.enabled, FALSE)
                  AND u.email IS NOT NULL AND u.email <> ''
                """)
                .query((rs, n) -> new Destinataire(rs.getString("email"), rs.getString("nom"),
                        List.of(), rs.getLong("user_id"), null))
                .list();
    }

    /**
     * Destinataires d'une alerte soumise a habilitation (V178/V179) : les comptes actifs, avec
     * e-mail, a qui la matrice accorde la rubrique. La liste d'envoi suit donc la matrice et non
     * plus le libelle du service.
     *
     * <p>Les droits par role sont volontairement ignores ici. Ils existent pour ouvrir un ecran
     * au reseau, pas pour inscrire quelqu'un a un envoi : les y inclure aurait fait passer
     * l'alerte des credits negatifs de quinze a dix-neuf destinataires, en y ajoutant quatre
     * administrateurs techniques sans service qui ne la recevaient pas.</p>
     *
     * <p>Tant que la bascule est fermee, tout compte d'un service a departements reste
     * destinataire, ce qui reproduit exactement la regle d'avant. Le fragment correspondant est
     * choisi ici plutot que passe en parametre booleen : un parametre non type dans un
     * {@code WHERE} se traduit mal en instruction preparee. Les morceaux sont bordes de retours
     * a la ligne, pour ne pas recoller deux mots-cles.</p>
     */
    public List<Destinataire> porteursDeRubrique(String rubrique, boolean parDepartementActif) {
        String transition = parDepartementActif ? "\n" : """
                \n       OR EXISTS (SELECT 1 FROM habilitation_departement hd
                                    WHERE hd.actif
                                      AND UPPER(hd.service) = UPPER(COALESCE(u.service, '')))
                \n""";
        String sql = """
                SELECT DISTINCT u.user_id, u.email,
                       TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom
                FROM users u
                LEFT JOIN habilitation_departement d ON d.id = u.habilitation_departement_id AND d.actif
                WHERE COALESCE(u.enabled, FALSE)
                  AND u.email IS NOT NULL AND u.email <> ''
                  AND (
                      EXISTS (SELECT 1 FROM habilitation_departement_rubrique dr
                              WHERE dr.departement_id = d.id AND dr.rubrique_code = :rubrique)
                      OR COALESCE(d.tout_voir, FALSE)
                """ + transition + """
                  )
                ORDER BY nom
                """;
        return jdbcClient.sql(sql)
                .param("rubrique", rubrique)
                .query((rs, n) -> new Destinataire(rs.getString("email"), rs.getString("nom"),
                        List.of(), rs.getLong("user_id"), null))
                .list();
    }

    /**
     * Porteurs d'une rubrique par ROLE ou par DEPARTEMENT, c'est-a-dire la regle que la
     * plateforme applique partout ailleurs : les droits sont l'union des deux sources.
     *
     * <p>{@link #porteursDeRubrique} ne regarde, lui, que les departements et le drapeau
     * « tout voir ». Cela suffit aux alertes techniques de la DSIG, dont les destinataires
     * vivent tous dans un departement de la matrice. Cela ne suffit PAS a une synthese de
     * direction : au 02/11/2026, le Directeur General et les sept comptes de la Direction de
     * l'Exploitation n'ont AUCUN departement — la matrice ne couvre que les services DSIG et
     * Audit — et une resolution par departement seul ne les atteindrait jamais.</p>
     *
     * <p>Cette methode est donc volontairement distincte plutot qu'un elargissement de l'autre :
     * changer la premiere deplacerait sans preavis les destinataires des alertes deja en
     * service.</p>
     */
    public List<Destinataire> porteursParRoleOuDepartement(String rubrique) {
        return jdbcClient.sql("""
                        SELECT DISTINCT u.user_id, u.email,
                               TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom
                          FROM users u
                          LEFT JOIN user_roles ur ON ur.user_id = u.user_id
                          LEFT JOIN roles r ON r.role_id = ur.role_id
                          LEFT JOIN habilitation_departement d
                                 ON d.id = u.habilitation_departement_id AND d.actif
                         WHERE COALESCE(u.enabled, FALSE)
                           AND u.email IS NOT NULL AND u.email <> ''
                           AND (
                                 EXISTS (SELECT 1 FROM habilitation_role_rubrique rr
                                          WHERE rr.rubrique_code = :rubrique
                                            AND rr.role = r.name
                                            AND (rr.service = '*'
                                                 OR UPPER(rr.service) = UPPER(COALESCE(u.service, ''))))
                              OR EXISTS (SELECT 1 FROM habilitation_departement_rubrique dr
                                          WHERE dr.departement_id = d.id
                                            AND dr.rubrique_code = :rubrique)
                              OR COALESCE(d.tout_voir, FALSE)
                           )
                         ORDER BY nom
                        """)
                .param("rubrique", rubrique)
                .query((rs, n) -> new Destinataire(rs.getString("email"), rs.getString("nom"),
                        List.of(), rs.getLong("user_id"), null))
                .list();
    }

    /**
     * Les comptes d'agent (AGENT_CREDIT, AGENT_ACCUEIL) sans fonction de direction : ils ne
     * recoivent pas le courriel des variations, par quelque chemin qu'ils y arrivent (departement,
     * reglage de la matrice). Decision DSIG du 30/11/2026 : RA, DA, DR, DE, DG et DSIG seulement.
     */
    public Set<Long> agentsSansFonctionDeDirection() {
        return new HashSet<>(jdbcClient.sql("""
                SELECT ur.user_id
                  FROM user_roles ur
                  JOIN roles r ON r.role_id = ur.role_id
                 GROUP BY ur.user_id
                HAVING BOOL_OR(r.name IN ('AGENT_CREDIT', 'AGENT_ACCUEIL'))
                   AND NOT BOOL_OR(r.name IN ('DA', 'RA', 'DR', 'DG', 'MANAGER', 'SUPER_ADMIN'))
                """)
                .query(Long.class)
                .list());
    }

    /** DA avec e-mail : chacun porte les codes SAF des points de service de son agence. */
    public List<Destinataire> das() {
        return jdbcClient.sql("""
                SELECT u.user_id, u.email, TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom,
                       STRING_AGG(DISTINCT p.code, ',') AS codes, MIN(a.delegation_id) AS delegation_id
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.user_id
                JOIN roles r ON r.role_id = ur.role_id
                JOIN pointvente p ON p.agence_id = u.agence_id
                LEFT JOIN agence a ON a.id = u.agence_id
                WHERE r.name = 'DA' AND COALESCE(u.enabled, FALSE)
                  AND u.email IS NOT NULL AND u.email <> '' AND p.code IS NOT NULL
                GROUP BY u.user_id, u.email, u.first_name, u.last_name
                """)
                .query((rs, n) -> new Destinataire(rs.getString("email"), rs.getString("nom"),
                        List.of(rs.getString("codes").split(",")), rs.getLong("user_id"), (Long) rs.getObject("delegation_id")))
                .list();
    }

    /**
     * Responsables d'agence (RA) avec e-mail : chacun porte les codes SAF de son agence, comme le
     * DA (decision du 11/09/2026 : DA = RA = agence). Premier usage : le courriel des variations.
     */
    public List<Destinataire> ras() {
        return jdbcClient.sql("""
                SELECT u.user_id, u.email, TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom,
                       STRING_AGG(DISTINCT p.code, ',') AS codes, MIN(a.delegation_id) AS delegation_id
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.user_id
                JOIN roles r ON r.role_id = ur.role_id
                JOIN pointvente p ON p.agence_id = u.agence_id
                LEFT JOIN agence a ON a.id = u.agence_id
                WHERE r.name = 'RA' AND COALESCE(u.enabled, FALSE)
                  AND u.email IS NOT NULL AND u.email <> '' AND p.code IS NOT NULL
                GROUP BY u.user_id, u.email, u.first_name, u.last_name
                """)
                .query((rs, n) -> new Destinataire(rs.getString("email"), rs.getString("nom"),
                        List.of(rs.getString("codes").split(",")), rs.getLong("user_id"), (Long) rs.getObject("delegation_id")))
                .list();
    }

    /** DR avec e-mail : chacun porte les codes SAF des points de service de sa delegation. */
    public List<Destinataire> drs() {
        return jdbcClient.sql("""
                SELECT u.user_id, u.email, TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom,
                       STRING_AGG(DISTINCT p.code, ',') AS codes, u.delegation_id
                FROM users u
                JOIN user_roles ur ON ur.user_id = u.user_id
                JOIN roles r ON r.role_id = ur.role_id
                JOIN pointvente p ON p.delegation_id = u.delegation_id
                WHERE r.name = 'DR' AND COALESCE(u.enabled, FALSE)
                  AND u.email IS NOT NULL AND u.email <> '' AND p.code IS NOT NULL
                GROUP BY u.user_id, u.email, u.first_name, u.last_name, u.delegation_id
                """)
                .query((rs, n) -> new Destinataire(rs.getString("email"), rs.getString("nom"),
                        List.of(rs.getString("codes").split(",")), rs.getLong("user_id"), (Long) rs.getObject("delegation_id")))
                .list();
    }
}
