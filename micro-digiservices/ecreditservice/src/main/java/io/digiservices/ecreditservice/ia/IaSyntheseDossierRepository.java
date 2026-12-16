package io.digiservices.ecreditservice.ia;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Acces aux donnees de la synthese IA (V241). Ne lit AUCUNE donnee d'identite du membre. */
@Repository
@RequiredArgsConstructor
public class IaSyntheseDossierRepository {

    /** Au-dela, une generation restee EN_COURS (redemarrage du service) est tenue pour interrompue. */
    static final int MINUTES_AVANT_ABANDON = 10;

    private final JdbcClient jdbc;

    /** Profil du membre SANS identite : ni nom, ni numero de membre, ni telephone, ni piece, ni adresse. */
    public Optional<Map<String, Object>> profil(Long demandeId) {
        return jdbc.sql("""
                SELECT d.genre,
                       EXTRACT(YEAR FROM age(d.date_naissance))::int AS age,
                       d.situation_matrimoniale,
                       d.nombre_personne_en_charge,
                       d.nombre_personne_scolarise,
                       d.categorie,
                       d.type_activite,
                       d.sous_activite,
                       d.secteur_activite,
                       d.profession,
                       d.description_activite,
                       d.nombre_annee_activite,
                       d.object_credit,
                       d.detail_object_credit,
                       d.statut_credit,
                       d.rang_credit,
                       d.periode_differe
                FROM demandeindividuel d
                WHERE d.demandeindividuel_id = :id
                """).param("id", demandeId).query().listOfRows().stream().findFirst();
    }

    public List<Map<String, Object>> garanties(Long demandeId) {
        return jdbc.sql("""
                SELECT type_garantie, description_garantie, valeur_garantie, valeur_emprunte
                FROM garantie_propose
                WHERE demandeindividuel_id = :id
                ORDER BY garantie_propose_id
                """).param("id", demandeId).query().listOfRows();
    }

    /** Cautions personnelles SANS identite : activite, age et profession seulement. */
    public List<Map<String, Object>> cautions(Long demandeId) {
        return jdbc.sql("""
                SELECT activite, age, profession
                FROM personnecaution
                WHERE demandeindividuel_id = :id
                ORDER BY personnecaution_id
                """).param("id", demandeId).query().listOfRows();
    }

    public long ouvrir(Long demandeId, String motif, String declencheePar, String versionPrompt,
                       String modele, String effort) {
        return jdbc.sql("""
                INSERT INTO ia_synthese_dossier
                    (demandeindividuel_id, statut, motif, declenchee_par, version_prompt, modele, effort)
                VALUES (:demande, 'EN_COURS', :motif, :par, :version, :modele, :effort)
                RETURNING synthese_id
                """)
                .param("demande", demandeId).param("motif", motif).param("par", declencheePar)
                .param("version", versionPrompt).param("modele", modele).param("effort", effort)
                .query(Long.class).single();
    }

    public void terminer(long syntheseId, String contenuJson, String modele, long jetonsEntree,
                         long jetonsSortie, BigDecimal coutUsd, long dureeMs) {
        jdbc.sql("""
                UPDATE ia_synthese_dossier
                SET statut = 'PRETE', contenu = CAST(:contenu AS jsonb), modele = :modele,
                    jetons_entree = :entree, jetons_sortie = :sortie, cout_usd = :cout,
                    duree_ms = :duree, terminee_at = now()
                WHERE synthese_id = :id
                """)
                .param("contenu", contenuJson).param("modele", modele)
                .param("entree", (int) jetonsEntree).param("sortie", (int) jetonsSortie)
                .param("cout", coutUsd).param("duree", (int) dureeMs).param("id", syntheseId)
                .update();
    }

    public void echouer(long syntheseId, String erreur, Long jetonsEntree, Long jetonsSortie, long dureeMs) {
        jdbc.sql("""
                UPDATE ia_synthese_dossier
                SET statut = 'ECHEC', erreur = :erreur, jetons_entree = :entree, jetons_sortie = :sortie,
                    duree_ms = :duree, terminee_at = now()
                WHERE synthese_id = :id
                """)
                .param("erreur", erreur)
                .param("entree", jetonsEntree == null ? null : jetonsEntree.intValue())
                .param("sortie", jetonsSortie == null ? null : jetonsSortie.intValue())
                .param("duree", (int) dureeMs).param("id", syntheseId)
                .update();
    }

    /** Une generation est deja en cours pour ce dossier (et pas abandonnee). */
    public boolean enCours(Long demandeId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM ia_synthese_dossier
                    WHERE demandeindividuel_id = :id AND statut = 'EN_COURS'
                      AND created_at > now() - make_interval(mins => :minutes))
                """).param("id", demandeId).param("minutes", MINUTES_AVANT_ABANDON)
                .query(Boolean.class).single();
    }

    /** La derniere generation du dossier ; un EN_COURS trop ancien est rendu comme ECHEC « interrompue ». */
    public Optional<Map<String, Object>> derniere(Long demandeId) {
        return jdbc.sql("""
                SELECT synthese_id AS "syntheseId",
                       CASE WHEN statut = 'EN_COURS'
                                 AND created_at <= now() - make_interval(mins => :minutes)
                            THEN 'ECHEC' ELSE statut END AS statut,
                       CASE WHEN statut = 'EN_COURS'
                                 AND created_at <= now() - make_interval(mins => :minutes)
                            THEN 'Generation interrompue (redemarrage du service)' ELSE erreur END AS erreur,
                       motif, declenchee_par AS "declencheePar", version_prompt AS "versionPrompt",
                       modele, effort, contenu::text AS contenu,
                       jetons_entree AS "jetonsEntree", jetons_sortie AS "jetonsSortie",
                       cout_usd AS "coutUsd", duree_ms AS "dureeMs",
                       created_at AS "creeLe", terminee_at AS "termineeLe"
                FROM ia_synthese_dossier
                WHERE demandeindividuel_id = :id
                ORDER BY created_at DESC, synthese_id DESC
                LIMIT 1
                """).param("id", demandeId).param("minutes", MINUTES_AVANT_ABANDON)
                .query().listOfRows().stream().findFirst();
    }
}
