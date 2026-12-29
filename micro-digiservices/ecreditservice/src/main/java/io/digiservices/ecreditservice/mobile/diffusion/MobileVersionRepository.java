package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.VersionVue;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;

/** La table {@code mobile_version} (V246), et rien d'autre. */
@Repository
@RequiredArgsConstructor
public class MobileVersionRepository {

    private static final String COLONNES = """
            SELECT id, statut, version_nom, version_code, paquet, notes, obligatoire, nom_fichier,
                   taille, sha256, telechargements, depose_par, depose_at,
                   mise_en_ligne_par, mise_en_ligne_at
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

    public void clore(Long id, ManifesteApk manifeste, String sha256) {
        jdbcClient.sql("""
                        UPDATE mobile_version
                           SET statut = 'DISPONIBLE', version_nom = :nom, version_code = :code,
                               paquet = :paquet, sha256 = :sha256
                         WHERE id = :id AND statut = 'DEPOT'
                        """)
                .param("id", id).param("nom", manifeste.versionNom()).param("code", manifeste.versionCode())
                .param("paquet", manifeste.paquet()).param("sha256", sha256).update();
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
}
