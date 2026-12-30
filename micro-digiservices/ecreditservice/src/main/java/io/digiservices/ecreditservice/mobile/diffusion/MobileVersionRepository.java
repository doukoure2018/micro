package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.InstallationDeclaree;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.VersionVue;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** La table {@code mobile_version} (V246), et rien d'autre. */
@Repository
@RequiredArgsConstructor
public class MobileVersionRepository {

    private static final String COLONNES = """
            SELECT id, statut, version_nom, version_code, paquet, notes, obligatoire, nom_fichier,
                   taille, sha256, telechargements, depose_par, depose_at,
                   mise_en_ligne_par, mise_en_ligne_at,
                   annonce_at, annonce_par, annonce_notifications, annonce_sms, certificat_sha256
              FROM mobile_version
            """;

    private final JdbcClient jdbcClient;

    public Long ouvrir(String nomFichier, long taille, String notes, boolean obligatoire, String par) {
        return jdbcClient.sql("""
                        INSERT INTO mobile_version (nom_fichier, taille, notes, obligatoire, depose_par)
                        VALUES (:nomFichier, :taille, :notes, :obligatoire, :par)
                        RETURNING id
                        """)
                .param("nomFichier", nomFichier).param("taille", taille).param("notes", notes)
                .param("obligatoire", obligatoire).param("par", par)
                .query(Long.class).single();
    }

    public Optional<VersionVue> trouver(Long id) {
        return jdbcClient.sql(COLONNES + " WHERE id = :id").param("id", id)
                .query(VersionVue.class).optional();
    }

    public Optional<VersionVue> enLigne() {
        return jdbcClient.sql(COLONNES + " WHERE statut = 'EN_LIGNE'")
                .query(VersionVue.class).optional();
    }

    /** Les versions déposées, la plus récente d'abord. Les dépôts inachevés n'y figurent pas. */
    public List<VersionVue> lister() {
        return jdbcClient.sql(COLONNES + " WHERE statut <> 'DEPOT' ORDER BY depose_at DESC, id DESC")
                .query(VersionVue.class).list();
    }

    /** Les dépôts abandonnés en route depuis plus d'un jour : leur fichier partiel est à jeter. */
    public List<Long> depotsAbandonnes() {
        return jdbcClient.sql("""
                        SELECT id FROM mobile_version
                         WHERE statut = 'DEPOT' AND depose_at < CURRENT_TIMESTAMP - INTERVAL '1 day'
                        """)
                .query(Long.class).list();
    }

    public void noterCertificat(Long id, String certificatSha256) {
        jdbcClient.sql("UPDATE mobile_version SET certificat_sha256 = :certificat WHERE id = :id")
                .param("id", id).param("certificat", certificatSha256).update();
    }

    public void clore(Long id, ManifesteApk manifeste, String sha256, String certificatSha256) {
        jdbcClient.sql("""
                        UPDATE mobile_version
                           SET statut = 'DISPONIBLE', version_nom = :nom, version_code = :code,
                               paquet = :paquet, sha256 = :sha256, certificat_sha256 = :certificat
                         WHERE id = :id AND statut = 'DEPOT'
                        """)
                .param("id", id).param("nom", manifeste.versionNom()).param("code", manifeste.versionCode())
                .param("paquet", manifeste.paquet()).param("sha256", sha256)
                .param("certificat", certificatSha256).update();
    }

    /** Sort de la ligne la version servie, quelle qu'elle soit. */
    public int horsLigne() {
        return jdbcClient.sql("UPDATE mobile_version SET statut = 'DISPONIBLE' WHERE statut = 'EN_LIGNE'")
                .update();
    }

    public int mettreEnLigne(Long id, String par) {
        return jdbcClient.sql("""
                        UPDATE mobile_version
                           SET statut = 'EN_LIGNE', mise_en_ligne_par = :par,
                               mise_en_ligne_at = CURRENT_TIMESTAMP
                         WHERE id = :id AND statut = 'DISPONIBLE'
                        """)
                .param("id", id).param("par", par).update();
    }

    public void retoucher(Long id, String notes, boolean obligatoire) {
        jdbcClient.sql("UPDATE mobile_version SET notes = :notes, obligatoire = :obligatoire WHERE id = :id")
                .param("id", id).param("notes", notes).param("obligatoire", obligatoire).update();
    }

    public void compterTelechargement(Long id) {
        jdbcClient.sql("UPDATE mobile_version SET telechargements = telechargements + 1 WHERE id = :id")
                .param("id", id).update();
    }

    public void supprimer(Long id) {
        jdbcClient.sql("DELETE FROM mobile_version WHERE id = :id").param("id", id).update();
    }

    // ------------------------------------------------------------------ le minimum exigé

    /**
     * Le plus grand code parmi les versions « obligatoires » qui ont été mises en ligne, sans
     * dépasser la version servie : après un retour en arrière, on n'exige pas une version que
     * la page ne propose plus. Vide s'il n'y a rien en ligne ou rien d'obligatoire.
     */
    public Optional<Integer> codeMinimum() {
        return jdbcClient.sql("""
                        SELECT MAX(v.version_code)
                          FROM mobile_version v
                         WHERE v.obligatoire AND v.mise_en_ligne_at IS NOT NULL
                           AND v.version_code <= (SELECT e.version_code FROM mobile_version e
                                                   WHERE e.statut = 'EN_LIGNE')
                        """)
                .query((rs, n) -> rs.getObject(1) instanceof Number nombre ? nombre.intValue() : null)
                .list().stream().filter(java.util.Objects::nonNull).findFirst();
    }

    // ------------------------------------------------------------------ le parc

    public void declarerInstallation(Long userId, InstallationDeclaree i) {
        jdbcClient.sql("""
                        INSERT INTO mobile_installation (user_id, version_nom, version_code, plateforme, modele, contenu_at)
                        VALUES (:user, :nom, :code, :plateforme, :modele, :contenu)
                        ON CONFLICT (user_id) DO UPDATE
                           SET version_nom = EXCLUDED.version_nom,
                               version_code = EXCLUDED.version_code,
                               plateforme = EXCLUDED.plateforme,
                               modele = EXCLUDED.modele,
                               contenu_at = EXCLUDED.contenu_at,
                               dernier_contact_at = CURRENT_TIMESTAMP
                        """)
                .param("user", userId).param("nom", court(i.versionNom(), 40)).param("code", i.versionCode())
                .param("plateforme", court(i.plateforme(), 16)).param("modele", court(i.modele(), 80))
                .param("contenu", i.contenuAt(), java.sql.Types.TIMESTAMP_WITH_TIMEZONE)
                .update();
    }

    /**
     * Les comptes actifs qui ont l'application, plus les agents de crédit actifs qui ne l'ont
     * pas. La version vient de {@code mobile_installation} ; à défaut, du dernier appareil
     * déclaré pour les notifications (V209), qui ne connaît que le nom de la version : ce sont
     * les applications installées avant ce suivi.
     */
    public List<Map<String, Object>> parc() {
        return jdbcClient.sql("""
                        SELECT u.user_id,
                               TRIM(COALESCE(u.first_name,'') || ' ' || COALESCE(u.last_name,'')) AS nom,
                               r.name AS role, pv.libele AS point_vente, u.phone,
                               COALESCE(i.version_nom, a.version_app) AS version_nom,
                               i.version_code, i.contenu_at,
                               COALESCE(i.modele, a.modele) AS modele,
                               COALESCE(i.dernier_contact_at, a.dernier_contact_at) AS dernier_contact_at,
                               (i.user_id IS NOT NULL OR a.user_id IS NOT NULL) AS installee
                          FROM users u
                          JOIN user_roles ur ON ur.user_id = u.user_id
                          JOIN roles r ON r.role_id = ur.role_id
                          LEFT JOIN pointvente pv ON pv.id = u.pointvente_id
                          LEFT JOIN mobile_installation i ON i.user_id = u.user_id
                          LEFT JOIN LATERAL (
                                SELECT am.user_id, am.version_app, am.modele, am.dernier_contact_at
                                  FROM appareil_mobile am
                                 WHERE am.user_id = u.user_id AND am.actif
                                 ORDER BY am.dernier_contact_at DESC
                                 LIMIT 1) a ON TRUE
                         WHERE COALESCE(u.enabled, FALSE) AND COALESCE(u.account_non_locked, FALSE)
                           AND (i.user_id IS NOT NULL OR a.user_id IS NOT NULL OR r.name = 'AGENT_CREDIT')
                         ORDER BY nom
                        """)
                .query().listOfRows();
    }

    public void tracerAnnonce(Long id, String par, int notifications, int sms) {
        jdbcClient.sql("""
                        UPDATE mobile_version
                           SET annonce_at = CURRENT_TIMESTAMP, annonce_par = :par,
                               annonce_notifications = :notifications, annonce_sms = :sms
                         WHERE id = :id
                        """)
                .param("id", id).param("par", par).param("notifications", notifications).param("sms", sms)
                .update();
    }

    private static String court(String texte, int longueur) {
        if (texte == null || texte.isBlank()) {
            return null;
        }
        String propre = texte.strip();
        return propre.length() > longueur ? propre.substring(0, longueur) : propre;
    }
}
