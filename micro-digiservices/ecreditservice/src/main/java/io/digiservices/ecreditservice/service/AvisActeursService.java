package io.digiservices.ecreditservice.service;

import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.AvisActeursRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Les avis du circuit de credit : qui a le droit d'en donner un, qui l'a donne, comment le
 * joindre (DSIG, 02/12/2026).
 *
 * <p>Trois defauts corriges ici. (1) Les points d'entree valider / rejeter n'exigeaient ni
 * role ni perimetre : tout compte connecte pouvait valider n'importe quel dossier a
 * n'importe quel niveau. (2) Un avis n'etait signe que d'un nom en texte libre, celui de
 * l'agent de rien : pas de contact possible, et des homonymes. (3) Le serveur acceptait un
 * avis vide, la longueur minimale n'etant verifiee que par l'ecran.</p>
 */
@Service
@RequiredArgsConstructor
public class AvisActeursService {

    /** Un niveau du circuit : sa colonne d'auteur, et les roles qui peuvent y signer. */
    public enum Niveau {
        DA("Directeur d'agence", "avis_da_user_id", Set.of("DA", "RA")),
        DR("Délégué régional", "avis_dr_user_id", Set.of("DR")),
        DE("Direction de l'exploitation", "avis_de_user_id", Set.of("MANAGER")),
        DG("Directeur général", "avis_dg_user_id", Set.of("DG"));

        final String libelle;
        final String colonne;
        final Set<String> roles;

        Niveau(String libelle, String colonne, Set<String> roles) {
            this.libelle = libelle;
            this.colonne = colonne;
            this.roles = roles;
        }
    }

    static final int LONGUEUR_MINIMALE_AVIS = 10;
    /** Envoye par l'ecran a la place d'un avis lors d'une resoumission : ce n'en est pas un. */
    static final String AVIS_AUTOMATIQUE = "Corrections effectuées";

    private final AvisActeursRepository repository;

    // ==================== Le droit de signer ====================

    /** Refuse l'action si le compte n'a ni le role du niveau, ni le dossier dans son perimetre. */
    public void exiger(User user, Niveau niveau, Long demandeId) {
        Map<String, Object> dossier = repository.dossier(demandeId);
        if (dossier == null) {
            throw new ApiException("Demande introuvable");
        }
        String refus = user == null ? "Compte introuvable" : refus(niveau, user.getRole(), user.getService(),
                user.getAgenceId(), user.getDelegationId(), nombre(dossier.get("agence")), nombre(dossier.get("delegation")));
        if (refus != null) {
            throw new ApiException(refus);
        }
    }

    /**
     * La regle, isolee pour etre eprouvee sans base. Le DA (ou le RA, qui tient l'agence au
     * meme titre depuis le 11/09/2026) signe pour les dossiers de son agence, le DR pour ceux
     * de sa delegation, le DE et le DG pour tout le reseau. Rend le motif du refus, ou nul.
     */
    static String refus(Niveau niveau, String role, String service, Long agenceUser, Long delegationUser,
                        Long agenceDossier, Long delegationDossier) {
        if (role == null || !niveau.roles.contains(role)
                || (niveau == Niveau.DE && !"DE".equalsIgnoreCase(service))) {
            return "Cette décision est réservée au niveau « " + niveau.libelle + " »";
        }
        if (niveau == Niveau.DA && (agenceUser == null || !agenceUser.equals(agenceDossier))) {
            return "Ce dossier n'appartient pas à votre agence";
        }
        if (niveau == Niveau.DR && (delegationUser == null || !delegationUser.equals(delegationDossier))) {
            return "Ce dossier n'appartient pas à votre délégation";
        }
        return null;
    }

    /** L'avis d'une validation est obligatoire : la meme exigence que l'ecran, tenue par le serveur. */
    public static void exigerAvis(String avis) {
        if (avis == null || avis.trim().length() < LONGUEUR_MINIMALE_AVIS) {
            throw new ApiException("L'avis est obligatoire (" + LONGUEUR_MINIMALE_AVIS + " caractères au moins)");
        }
    }

    public void signer(Niveau niveau, Long demandeId, Long userId) {
        repository.signer(niveau.colonne, demandeId, userId);
    }

    public void figerAvisAgent(Long demandeId, Long userId) {
        repository.figerAvisAgent(demandeId, userId);
    }

    // ==================== Qui a donne chaque avis ====================

    /**
     * Les avis d'un dossier, niveau par niveau, avec l'identite et les contacts de leur
     * auteur, puis les autres commentaires. Reserve a la direction de l'exploitation, au
     * directeur general et a l'administrateur : ce sont des coordonnees personnelles.
     */
    public Map<String, Object> acteurs(User lecteur, Long demandeId) {
        boolean autorise = lecteur != null && ("DG".equals(lecteur.getRole()) || "SUPER_ADMIN".equals(lecteur.getRole())
                || ("MANAGER".equals(lecteur.getRole()) && "DE".equalsIgnoreCase(lecteur.getService())));
        if (!autorise) {
            throw new ApiException("Les contacts des auteurs d'avis sont réservés à la direction de l'exploitation et à la direction générale");
        }
        Map<String, Object> d = repository.dossier(demandeId);
        if (d == null) {
            throw new ApiException("Demande introuvable");
        }
        List<Map<String, Object>> commentaires = repository.commentaires(demandeId);
        List<Map<String, Object>> niveaux = new ArrayList<>();

        Long avisAgentRetenu = agent(d, commentaires, niveaux);
        for (Niveau n : Niveau.values()) {
            String suffixe = n.name().toLowerCase();
            String avis = texte(d.get("avis_" + suffixe));
            if (avis == null) {
                continue;
            }
            Long agence = nombre(d.get("agence"));
            Long delegation = nombre(d.get("delegation"));
            Map<String, Object> ligne = niveau(n.name(), n.libelle, avis, d.get("date_validation_" + suffixe));
            auteur(ligne, nombre(d.get("avis_" + suffixe + "_user_id")), texte(d.get("validated_by_" + suffixe)),
                    n, agence, delegation);
            niveaux.add(ligne);
        }

        List<Map<String, Object>> autres = new ArrayList<>();
        for (Map<String, Object> c : commentaires) {
            if (nombre(c.get("avis_id")).equals(avisAgentRetenu)) {
                continue;
            }
            Map<String, Object> ligne = new LinkedHashMap<>();
            ligne.put("avisId", c.get("avis_id"));
            ligne.put("avis", c.get("libele"));
            ligne.put("date", c.get("date_avis"));
            auteur(ligne, nombre(c.get("id_user")), null, null, null, null);
            autres.add(ligne);
        }
        Map<String, Object> resultat = new LinkedHashMap<>();
        resultat.put("niveaux", niveaux);
        resultat.put("commentaires", autres);
        return resultat;
    }

    /**
     * L'avis de l'agent de credit. Depuis la V229 il est fige a l'approbation avec son auteur.
     * Avant, la colonne etait presque toujours vide (ou portait le texte automatique) : l'avis
     * reel est alors le dernier ecrit par un agent de credit dans la table avis, qui garde son
     * auteur. Rend l'identifiant de l'avis de la table retenu, pour ne pas l'afficher deux fois.
     */
    private Long agent(Map<String, Object> d, List<Map<String, Object>> commentaires, List<Map<String, Object>> niveaux) {
        String fige = texte(d.get("avis_agent_credit"));
        if (AVIS_AUTOMATIQUE.equals(fige)) {
            fige = null;
        }
        Long auteurFige = nombre(d.get("avis_ac_user_id"));
        Map<String, Object> source = null;
        for (Map<String, Object> c : commentaires) {
            boolean memeTexte = fige != null && fige.equals(texte(c.get("libele")));
            boolean memeAuteur = auteurFige != null && auteurFige.equals(nombre(c.get("id_user")));
            if (fige != null ? (memeTexte && (auteurFige == null || memeAuteur)) : Boolean.TRUE.equals(c.get("agent"))) {
                source = c;
                break;
            }
        }
        if (fige == null && source == null) {
            return null;
        }
        Map<String, Object> ligne = niveau("AC", "Agent de crédit", fige != null ? fige : texte(source.get("libele")),
                d.get("date_avis_ac") != null ? d.get("date_avis_ac") : source == null ? null : source.get("date_avis"));
        Long auteur = auteurFige != null ? auteurFige : source == null ? null : nombre(source.get("id_user"));
        auteur(ligne, auteur, null, null, null, null);
        niveaux.add(0, ligne);
        return source == null ? null : nombre(source.get("avis_id"));
    }

    private static Map<String, Object> niveau(String code, String libelle, String avis, Object date) {
        Map<String, Object> ligne = new LinkedHashMap<>();
        ligne.put("niveau", code);
        ligne.put("libelle", libelle);
        ligne.put("avis", avis);
        ligne.put("date", date);
        return ligne;
    }

    /**
     * Pose l'auteur sur la ligne. Par son compte quand l'avis le porte (« IDENTIFIE ») ;
     * sinon par l'ancienne signature en texte, departagee par le role puis le perimetre
     * (« NOM ») ; sinon le nom enregistre seul (« INCONNU ») — jamais un contact au hasard.
     */
    private void auteur(Map<String, Object> ligne, Long userId, String nomEnregistre, Niveau niveau,
                        Long agence, Long delegation) {
        Map<String, Object> contact = userId == null ? null : repository.contact(userId);
        String origine = contact != null ? "IDENTIFIE" : "INCONNU";
        if (contact == null && nomEnregistre != null) {
            contact = departager(repository.contactsParNom(nomEnregistre), niveau, agence, delegation);
            if (contact != null) {
                origine = "NOM";
            }
        }
        ligne.put("origine", origine);
        ligne.put("nomEnregistre", nomEnregistre);
        ligne.put("acteur", contact == null ? null : acteur(contact));
    }

    /** Un seul compte, ou rien : par le role du niveau, puis le perimetre du dossier, puis les comptes actifs. */
    static Map<String, Object> departager(List<Map<String, Object>> candidats, Niveau niveau, Long agence, Long delegation) {
        List<Map<String, Object>> reste = new ArrayList<>(candidats);
        if (niveau != null) {
            reste = garder(reste, c -> Arrays.stream(String.valueOf(c.get("roles")).split(",")).anyMatch(niveau.roles::contains));
            if (niveau == Niveau.DA) {
                reste = garder(reste, c -> agence != null && agence.equals(nombre(c.get("agence_id"))));
            }
            if (niveau == Niveau.DR) {
                reste = garder(reste, c -> delegation != null && delegation.equals(nombre(c.get("delegation_id"))));
            }
        }
        reste = garder(reste, c -> Boolean.TRUE.equals(c.get("actif")));
        return reste.size() == 1 ? reste.get(0) : null;
    }

    /** Applique le filtre seulement s'il laisse quelqu'un : un critere qui elimine tout le monde ne departage rien. */
    private static List<Map<String, Object>> garder(List<Map<String, Object>> liste,
                                                    java.util.function.Predicate<Map<String, Object>> filtre) {
        List<Map<String, Object>> gardes = liste.stream().filter(filtre).toList();
        return gardes.isEmpty() ? liste : gardes;
    }

    private static Map<String, Object> acteur(Map<String, Object> c) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("userId", c.get("user_id"));
        a.put("prenom", c.get("first_name"));
        a.put("nom", c.get("last_name"));
        a.put("telephone", c.get("phone"));
        a.put("email", c.get("email"));
        a.put("roles", c.get("roles"));
        a.put("service", c.get("service"));
        a.put("pointVente", c.get("point_vente"));
        a.put("agence", c.get("agence"));
        a.put("delegation", c.get("delegation"));
        a.put("actif", c.get("actif"));
        return a;
    }

    private static String texte(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o).trim();
    }

    private static Long nombre(Object o) {
        return o == null ? null : ((Number) o).longValue();
    }
}
