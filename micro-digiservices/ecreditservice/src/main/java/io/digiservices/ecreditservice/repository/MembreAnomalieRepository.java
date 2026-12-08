package io.digiservices.ecreditservice.repository;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

/**
 * Journal des membres en anomalie (V232). Une ligne ouverte par membre, fermee quand la
 * sauvegarde SAF montre la fiche corrigee.
 *
 * <p>A la difference des autres alertes SAF, ce journal ne sert pas a faire taire le deja-connu :
 * le courriel rappelle chaque jour les membres non corriges. Il sert a compter les jours, a figer
 * l'usager createur et a prouver la correction.</p>
 *
 * <p>Requetes en blocs de texte entiers, sans fragment concatene.</p>
 */
@Repository
@RequiredArgsConstructor
public class MembreAnomalieRepository {

    /** Une ligne ouverte, telle que le releve suivant en a besoin pour la retrouver. */
    public record Ouverte(Long id, String codCliente) {
    }

    /** Une ligne telle que le courriel la montre. */
    public record Ligne(Long id, String codCliente, String nomCliente, String codAgence, String desAgence,
                        LocalDate dateAdhesion, String anomalies, String creePar, String nomCreePar,
                        String sourceCreateur, LocalDate detecteLe) {
    }

    /** Ce qu'un membre nouvellement en anomalie apporte au journal. */
    public record Nouvelle(String codCliente, String nomCliente, String codAgence, String desAgence,
                           LocalDate dateAdhesion, String anomalies, String creePar, String nomCreePar,
                           String sourceCreateur, String numCuenta) {
    }

    /** Le dernier releve abouti : sa date et la sauvegarde qu'il a lue. */
    public record Releve(LocalDateTime releveAt, LocalDateTime dateCopie) {
    }

    /** Une ligne du journal entiere, ouverte ou fermee, telle que l'ecran de suivi la montre (lot 2). */
    public record Fiche(Long id, String codCliente, String nomCliente, String codAgence, String desAgence,
                        LocalDate dateAdhesion, String anomalies, String anomaliesInitiales, String creePar,
                        String nomCreePar, String sourceCreateur, String numCuenta,
                        OffsetDateTime detecteAt, LocalDateTime copieDetection,
                        OffsetDateTime corrigeAt, LocalDateTime copieCorrection, String fermetureMotif,
                        OffsetDateTime verifieProdAt, String verifiePar) {
    }

    /** Un releve tel que l'ecran le rappelle : quand, sur quelle sauvegarde, avec quel resultat. */
    public record ReleveFait(OffsetDateTime releveAt, String statut, LocalDateTime dateCopie, Integer nbLus,
                             Integer nbAnomalies, Integer nbNouveaux, Integer nbCorriges, Integer nbCourriels) {
    }

    static final String SQL_OUVERTES = """
            SELECT id, cod_cliente
              FROM membre_anomalie
             WHERE corrige_at IS NULL
            """;

    static final String SQL_OUVRIR = """
            INSERT INTO membre_anomalie (
                cod_cliente, nom_cliente, cod_agence, des_agence, date_adhesion,
                anomalies, anomalies_initiales, cree_par, nom_cree_par, source_createur, num_cuenta,
                copie_detection)
            VALUES (
                :codCliente, :nomCliente, :codAgence, :desAgence, :dateAdhesion,
                :anomalies, :anomalies, :creePar, :nomCreePar, :sourceCreateur, :numCuenta,
                :copie)
            RETURNING id
            """;

    /**
     * Le createur n'est pas reecrit quand il est deja connu : c'est le sens de « fige ». Il se
     * complete seulement s'il manquait (membre sans compte au premier releve).
     */
    static final String SQL_RAFRAICHIR = """
            UPDATE membre_anomalie
               SET anomalies = :anomalies,
                   nom_cliente = COALESCE(:nomCliente, nom_cliente),
                   cod_agence = COALESCE(:codAgence, cod_agence),
                   des_agence = COALESCE(:desAgence, des_agence),
                   nom_cree_par = CASE WHEN cree_par IS NULL THEN :nomCreePar ELSE nom_cree_par END,
                   source_createur = CASE WHEN cree_par IS NULL THEN :sourceCreateur ELSE source_createur END,
                   num_cuenta = CASE WHEN cree_par IS NULL THEN :numCuenta ELSE num_cuenta END,
                   cree_par = COALESCE(cree_par, :creePar),
                   dernier_vu_at = CURRENT_TIMESTAMP
             WHERE id = :id
            """;

    static final String SQL_CLORE = """
            UPDATE membre_anomalie
               SET corrige_at = CURRENT_TIMESTAMP,
                   fermeture_motif = :motif,
                   copie_correction = :copie
             WHERE id = :id
               AND corrige_at IS NULL
            """;

    static final String SQL_LIGNE = """
            SELECT id, cod_cliente, nom_cliente, cod_agence, des_agence, date_adhesion, anomalies,
                   cree_par, nom_cree_par, source_createur, detecte_at
              FROM membre_anomalie
             WHERE id = :id
            """;

    static final String SQL_LIGNES_OUVERTES = """
            SELECT id, cod_cliente, nom_cliente, cod_agence, des_agence, date_adhesion, anomalies,
                   cree_par, nom_cree_par, source_createur, detecte_at
              FROM membre_anomalie
             WHERE corrige_at IS NULL
             ORDER BY cod_agence NULLS LAST, cree_par NULLS LAST, cod_cliente
            """;

    static final String SQL_DERNIER_RELEVE = """
            SELECT releve_at, date_copie
              FROM membre_anomalie_releve
             WHERE statut = 'FAIT'
             ORDER BY releve_at DESC
             LIMIT 1
            """;

    static final String SQL_AVERTI_AUJOURDHUI = """
            SELECT count(*)
              FROM membre_anomalie_releve
             WHERE statut = 'NON_RENOUVELEE'
               AND releve_at >= CURRENT_DATE
            """;

    static final String SQL_RELEVE = """
            INSERT INTO membre_anomalie_releve (
                statut, date_copie, nb_lus, nb_anomalies, nb_nouveaux, nb_corriges, nb_courriels)
            VALUES (:statut, :copie, :nbLus, :nbAnomalies, :nbNouveaux, :nbCorriges, :nbCourriels)
            """;

    /**
     * Tout ce qui est ouvert, et ce qui a ete ferme depuis une date. Les filtres de l'ecran
     * s'appliquent en memoire : le journal ne porte que les membres crees depuis le 04/12/2026,
     * quelques milliers de lignes par an, et une requete sans condition facultative ne se
     * trompe pas de type sur un parametre nul.
     */
    static final String SQL_FICHES = """
            SELECT id, cod_cliente, nom_cliente, cod_agence, des_agence, date_adhesion, anomalies,
                   anomalies_initiales, cree_par, nom_cree_par, source_createur, num_cuenta,
                   detecte_at, copie_detection, corrige_at, copie_correction, fermeture_motif,
                   verifie_prod_at, verifie_par
              FROM membre_anomalie
             WHERE corrige_at IS NULL
                OR corrige_at >= :depuis
             ORDER BY cod_agence NULLS LAST, cree_par NULLS LAST, cod_cliente, detecte_at
            """;

    static final String SQL_RELEVES = """
            SELECT releve_at, statut, date_copie, nb_lus, nb_anomalies, nb_nouveaux, nb_corriges, nb_courriels
              FROM membre_anomalie_releve
             ORDER BY releve_at DESC
             LIMIT :limite
            """;

    // ==================== Verification dans SAF production (V234) ====================

    /** Une ligne ouverte, avec ce qu'il faut pour la borner au perimetre du compte. */
    public record OuverteAgence(Long id, String codCliente, String codAgence) {
    }

    static final String SQL_OUVERTES_AGENCE = """
            SELECT id, cod_cliente, cod_agence
              FROM membre_anomalie
             WHERE corrige_at IS NULL
            """;

    /** La fiche est conforme en production : la ligne se ferme, la preuve est l'instant de lecture. */
    static final String SQL_CLORE_PRODUCTION = """
            UPDATE membre_anomalie
               SET corrige_at = CURRENT_TIMESTAMP,
                   fermeture_motif = 'CORRIGE',
                   copie_correction = :lecture,
                   verifie_prod_at = CURRENT_TIMESTAMP,
                   verifie_par = :par
             WHERE id = :id
               AND corrige_at IS NULL
            """;

    /** Toujours en anomalie en production : les defauts d'aujourd'hui remplacent ceux de la sauvegarde. */
    static final String SQL_MARQUER_VERIFIEE = """
            UPDATE membre_anomalie
               SET anomalies = :anomalies,
                   verifie_prod_at = CURRENT_TIMESTAMP,
                   verifie_par = :par
             WHERE id = :id
               AND corrige_at IS NULL
            """;

    /**
     * Les membres fermes par une verification en production APRES l'instant ou la sauvegarde a
     * ete prise : cette sauvegarde montre encore leur ancienne fiche, le releve ne doit pas les
     * rouvrir. La date de copie est l'heure de SAF (GMT, celle de Conakry).
     */
    static final String SQL_FERMES_APRES_COPIE = """
            SELECT DISTINCT cod_cliente
              FROM membre_anomalie
             WHERE fermeture_motif = 'CORRIGE'
               AND verifie_par IS NOT NULL
               AND corrige_at > (CAST(:copie AS TIMESTAMP) AT TIME ZONE 'UTC')
            """;

    public List<OuverteAgence> ouvertesAvecAgence() {
        return jdbcClient.sql(SQL_OUVERTES_AGENCE)
                .query((rs, n) -> new OuverteAgence(rs.getLong("id"), rs.getString("cod_cliente"),
                        rs.getString("cod_agence")))
                .list();
    }

    public int cloreApresVerification(Long id, LocalDateTime lecture, String par) {
        return jdbcClient.sql(SQL_CLORE_PRODUCTION)
                .param("id", id).param("lecture", horodatage(lecture)).param("par", par)
                .update();
    }

    public int marquerVerifiee(Long id, String anomalies, String par) {
        return jdbcClient.sql(SQL_MARQUER_VERIFIEE)
                .param("id", id).param("anomalies", anomalies).param("par", par)
                .update();
    }

    /** {@code copie} nulle (date de sauvegarde illisible) : on se garde sur les dernieres 24 heures. */
    public java.util.Set<String> fermesParVerificationApres(LocalDateTime copie) {
        LocalDateTime borne = copie != null ? copie : LocalDateTime.now(java.time.ZoneOffset.UTC).minusDays(1);
        return new java.util.HashSet<>(jdbcClient.sql(SQL_FERMES_APRES_COPIE)
                .param("copie", horodatage(borne))
                .query(String.class).list());
    }

    private final JdbcClient jdbcClient;

    /** Les lignes ouvertes et celles fermees depuis {@code fermeesDepuis}. */
    public List<Fiche> fiches(OffsetDateTime fermeesDepuis) {
        return jdbcClient.sql(SQL_FICHES).param("depuis", fermeesDepuis)
                .query((rs, n) -> {
                    java.sql.Date adhesion = rs.getDate("date_adhesion");
                    return new Fiche(rs.getLong("id"), rs.getString("cod_cliente"), rs.getString("nom_cliente"),
                            rs.getString("cod_agence"), rs.getString("des_agence"),
                            adhesion == null ? null : adhesion.toLocalDate(),
                            rs.getString("anomalies"), rs.getString("anomalies_initiales"),
                            rs.getString("cree_par"), rs.getString("nom_cree_par"),
                            rs.getString("source_createur"), rs.getString("num_cuenta"),
                            rs.getObject("detecte_at", OffsetDateTime.class),
                            dateHeure(rs.getTimestamp("copie_detection")),
                            rs.getObject("corrige_at", OffsetDateTime.class),
                            dateHeure(rs.getTimestamp("copie_correction")),
                            rs.getString("fermeture_motif"),
                            rs.getObject("verifie_prod_at", OffsetDateTime.class),
                            rs.getString("verifie_par"));
                })
                .list();
    }

    /** Les derniers releves, du plus recent au plus ancien. */
    public List<ReleveFait> releves(int limite) {
        return jdbcClient.sql(SQL_RELEVES).param("limite", limite)
                .query((rs, n) -> new ReleveFait(rs.getObject("releve_at", OffsetDateTime.class),
                        rs.getString("statut"), dateHeure(rs.getTimestamp("date_copie")),
                        entier(rs, "nb_lus"), entier(rs, "nb_anomalies"), entier(rs, "nb_nouveaux"),
                        entier(rs, "nb_corriges"), entier(rs, "nb_courriels")))
                .list();
    }

    private static Integer entier(java.sql.ResultSet rs, String colonne) throws java.sql.SQLException {
        Object v = rs.getObject(colonne);
        return v == null ? null : ((Number) v).intValue();
    }

    public List<Ouverte> ouvertes() {
        return jdbcClient.sql(SQL_OUVERTES)
                .query((rs, n) -> new Ouverte(rs.getLong("id"), rs.getString("cod_cliente")))
                .list();
    }

    public Long ouvrir(Nouvelle m, LocalDateTime copie) {
        return jdbcClient.sql(SQL_OUVRIR)
                .param("codCliente", m.codCliente()).param("nomCliente", m.nomCliente())
                .param("codAgence", m.codAgence()).param("desAgence", m.desAgence())
                .param("dateAdhesion", m.dateAdhesion())
                .param("anomalies", m.anomalies())
                .param("creePar", m.creePar()).param("nomCreePar", m.nomCreePar())
                .param("sourceCreateur", m.sourceCreateur()).param("numCuenta", m.numCuenta())
                .param("copie", horodatage(copie))
                .query(Long.class).single();
    }

    public void rafraichir(Long id, Nouvelle m) {
        jdbcClient.sql(SQL_RAFRAICHIR)
                .param("id", id).param("anomalies", m.anomalies())
                .param("nomCliente", m.nomCliente())
                .param("codAgence", m.codAgence()).param("desAgence", m.desAgence())
                .param("creePar", m.creePar()).param("nomCreePar", m.nomCreePar())
                .param("sourceCreateur", m.sourceCreateur()).param("numCuenta", m.numCuenta())
                .update();
    }

    /** Ferme une ligne avec son motif et la sauvegarde qui en apporte la preuve. */
    public int clore(Long id, String motif, LocalDateTime copie) {
        return jdbcClient.sql(SQL_CLORE)
                .param("id", id).param("motif", motif).param("copie", horodatage(copie))
                .update();
    }

    public Optional<Ligne> ligne(Long id) {
        return jdbcClient.sql(SQL_LIGNE).param("id", id).query(MembreAnomalieRepository::ligne).optional();
    }

    /** Tout ce qui est encore en anomalie, dans l'ordre du courriel : point de service, usager, membre. */
    public List<Ligne> lignesOuvertes() {
        return jdbcClient.sql(SQL_LIGNES_OUVERTES).query(MembreAnomalieRepository::ligne).list();
    }

    public Optional<Releve> dernierReleve() {
        return jdbcClient.sql(SQL_DERNIER_RELEVE)
                .query((rs, n) -> new Releve(dateHeure(rs.getTimestamp("releve_at")),
                        dateHeure(rs.getTimestamp("date_copie"))))
                .optional();
    }

    /** Un avertissement « sauvegarde non renouvelee » est-il deja parti aujourd'hui ? */
    public boolean avertiAujourdhui() {
        return jdbcClient.sql(SQL_AVERTI_AUJOURDHUI).query(Long.class).single() > 0;
    }

    public void releve(String statut, LocalDateTime copie, Integer nbLus, Integer nbAnomalies,
                       Integer nbNouveaux, Integer nbCorriges, Integer nbCourriels) {
        jdbcClient.sql(SQL_RELEVE)
                .param("statut", statut).param("copie", horodatage(copie))
                .param("nbLus", nbLus, java.sql.Types.INTEGER)
                .param("nbAnomalies", nbAnomalies, java.sql.Types.INTEGER)
                .param("nbNouveaux", nbNouveaux, java.sql.Types.INTEGER)
                .param("nbCorriges", nbCorriges, java.sql.Types.INTEGER)
                .param("nbCourriels", nbCourriels, java.sql.Types.INTEGER)
                .update();
    }

    private static Ligne ligne(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        java.sql.Date adhesion = rs.getDate("date_adhesion");
        Timestamp detecte = rs.getTimestamp("detecte_at");
        return new Ligne(rs.getLong("id"), rs.getString("cod_cliente"), rs.getString("nom_cliente"),
                rs.getString("cod_agence"), rs.getString("des_agence"),
                adhesion == null ? null : adhesion.toLocalDate(), rs.getString("anomalies"),
                rs.getString("cree_par"), rs.getString("nom_cree_par"), rs.getString("source_createur"),
                detecte == null ? null : detecte.toLocalDateTime().toLocalDate());
    }

    private static Timestamp horodatage(LocalDateTime d) {
        return d == null ? null : Timestamp.valueOf(d);
    }

    private static LocalDateTime dateHeure(Timestamp t) {
        return t == null ? null : t.toLocalDateTime();
    }
}
