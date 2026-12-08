package io.digiservices.ecreditservice.service;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.Fiche;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.ReleveFait;
import io.digiservices.ecreditservice.repository.PortefeuillePerimetreRepository;
import io.digiservices.ecreditservice.utils.MembreAnomalieExcelUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * L'ecran « Membres en anomalie » (V233, lot 2). Il ne lit que le journal tenu par le releve du
 * matin ({@link MembreAnomalieService}) : aucun appel a SAF, donc aucune attente et aucune panne
 * quand la sauvegarde est en restauration.
 *
 * <p>Qui voit quoi :</p>
 * <ul>
 *   <li>la rubrique {@code ANOMALIES_MEMBRES} (DSIG) et les rubriques d'audit : tout le reseau ;</li>
 *   <li>la rubrique {@code ANOMALIES_MEMBRES_SUIVI} : le perimetre du compte — l'agence du DA et
 *       du RA, la delegation du DR, le reseau pour les directions qui n'ont pas de rattachement.</li>
 * </ul>
 *
 * <p>Les tuiles et les syntheses portent sur tout le perimetre ; seule la liste suit les filtres.
 * L'ecran ne modifie rien : la correction se fait dans SAF et le releve suivant la constate.</p>
 */
@Service
@RequiredArgsConstructor
public class MembreAnomalieSuiviService {

    /** Sans « tout l'historique », l'ecran remonte a ce nombre de jours pour les fiches corrigees. */
    static final int JOURS_HISTORIQUE = 90;
    private static final int JOURS_TUILE = 30;

    public static final String OUVERTES = "OUVERTES";
    public static final String CORRIGEES = "CORRIGEES";
    public static final String TOUTES = "TOUTES";

    private final MembreAnomalieRepository repository;
    private final HabilitationService habilitations;
    private final UserClient userClient;
    private final PortefeuillePerimetreRepository perimetreRepository;

    @Value("${membre.anomalie.depuis:2026-12-04}")
    private String depuis;

    /** Les filtres de la liste. {@code etat} : OUVERTES (defaut), CORRIGEES ou TOUTES. */
    public record Filtres(String etat, String agence, String creePar, String anomalie, String recherche,
                          boolean tout) {
    }

    /** Ce que le compte a le droit de voir. {@code codes} ne sert que si {@code reseau} est faux. */
    record Portee(boolean reseau, Set<String> codes, String libelle) {
        boolean couvre(String codAgence) {
            return reseau || (codAgence != null && codes.contains(codAgence.trim()));
        }
    }

    public record LigneSuivi(Long id, String codCliente, String nomCliente, String codAgence, String desAgence,
                             LocalDate dateAdhesion, String anomalies, List<String> anomaliesLibelles,
                             String anomaliesInitiales, String creePar, String nomCreePar, String sourceCreateur,
                             String agenceUsager, boolean usagerAutrePointService, String numCuenta,
                             OffsetDateTime detecteAt, OffsetDateTime corrigeAt, String fermetureMotif,
                             long jours, boolean nouveau, OffsetDateTime verifieProdAt, String verifiePar) {
    }

    public record Groupe(String cle, String libelle, long nb, long nbNouveaux, long plusAncienJours) {
    }

    public record Situation(String portee, boolean toutReseau, String depuis,
                            OffsetDateTime dernierReleveAt, String dateCopie, boolean sauvegardeNonRenouvelee,
                            long nbOuvertes, long nbNouvelles, long plusAncienJours,
                            long nbCorrigees30j, long nbDisparues30j, Double delaiMoyenJours,
                            List<Groupe> parPointService, List<Groupe> parUsager, List<Groupe> parAnomalie,
                            List<ReleveFait> releves, List<LigneSuivi> lignes, String message) {
    }

    public Situation situation(String uuid, Filtres f) {
        Portee portee = portee(uuid);
        OffsetDateTime maintenant = OffsetDateTime.now();
        OffsetDateTime horizon = f != null && f.tout()
                ? OffsetDateTime.parse("2000-01-01T00:00:00Z")
                : maintenant.minusDays(JOURS_HISTORIQUE);
        List<ReleveFait> releves = repository.releves(10);
        return composer(portee, repository.fiches(horizon), releves, f, maintenant, depuis);
    }

    public byte[] exporter(String uuid, Filtres f) {
        Situation s = situation(uuid, f);
        try {
            return MembreAnomalieExcelUtils.classeur(s);
        } catch (java.io.IOException e) {
            throw new ApiException("Export Excel impossible : " + e.getMessage());
        }
    }

    /** Tout le calcul de l'ecran, sans base ni horloge : c'est ce que le test lit. */
    static Situation composer(Portee portee, List<Fiche> toutes, List<ReleveFait> releves, Filtres f,
                              OffsetDateTime maintenant, String depuis) {
        ReleveFait dernierFait = releves.stream().filter(r -> "FAIT".equals(r.statut())).findFirst().orElse(null);
        boolean nonRenouvelee = !releves.isEmpty() && "NON_RENOUVELEE".equals(releves.get(0).statut());

        List<LigneSuivi> perimetre = new ArrayList<>();
        for (Fiche x : toutes) {
            if (portee.couvre(x.codAgence())) {
                perimetre.add(ligne(x, dernierFait, maintenant));
            }
        }
        List<LigneSuivi> ouvertes = perimetre.stream().filter(l -> l.corrigeAt() == null).toList();
        OffsetDateTime il30j = maintenant.minusDays(JOURS_TUILE);
        long corrigees30j = 0;
        long disparues30j = 0;
        long sommeDelais = 0;
        long nbDelais = 0;
        for (LigneSuivi l : perimetre) {
            if (l.corrigeAt() == null) {
                continue;
            }
            boolean corrige = MembreAnomalieService.CORRIGE.equals(l.fermetureMotif());
            if (!l.corrigeAt().isBefore(il30j)) {
                if (corrige) {
                    corrigees30j++;
                } else {
                    disparues30j++;
                }
            }
            if (corrige) {
                sommeDelais += l.jours();
                nbDelais++;
            }
        }

        String etat = f == null || vide(f.etat()) ? OUVERTES : f.etat().trim().toUpperCase(Locale.ROOT);
        List<LigneSuivi> lignes = new ArrayList<>();
        for (LigneSuivi l : perimetre) {
            if (retenue(l, etat, f)) {
                lignes.add(l);
            }
        }
        // Les ouvertes d'abord, les plus anciennes en tete : c'est ce qui attend depuis le plus longtemps.
        lignes.sort(Comparator.comparing((LigneSuivi l) -> l.corrigeAt() != null)
                .thenComparing(Comparator.comparingLong(LigneSuivi::jours).reversed())
                .thenComparing(l -> texte(l.codAgence()))
                .thenComparing(l -> texte(l.codCliente())));

        String message = lignes.size() + " fiche(s) affichée(s) sur " + ouvertes.size() + " en anomalie"
                + (portee.reseau() ? " dans le réseau" : " dans " + portee.libelle());
        return new Situation(portee.libelle(), portee.reseau(), depuis,
                dernierFait == null ? null : dernierFait.releveAt(),
                dernierFait == null || dernierFait.dateCopie() == null ? null : dernierFait.dateCopie().toString(),
                nonRenouvelee,
                ouvertes.size(), ouvertes.stream().filter(LigneSuivi::nouveau).count(),
                ouvertes.stream().mapToLong(LigneSuivi::jours).max().orElse(0),
                corrigees30j, disparues30j,
                nbDelais == 0 ? null : Math.round(10.0 * sommeDelais / nbDelais) / 10.0,
                groupes(ouvertes, 0), groupes(ouvertes, 1), parAnomalie(ouvertes),
                releves, lignes, message);
    }

    private static boolean retenue(LigneSuivi l, String etat, Filtres f) {
        boolean ouverte = l.corrigeAt() == null;
        if (OUVERTES.equals(etat) && !ouverte) {
            return false;
        }
        if (CORRIGEES.equals(etat) && ouverte) {
            return false;
        }
        if (f == null) {
            return true;
        }
        if (!vide(f.agence()) && !f.agence().trim().equals(texte(l.codAgence()))) {
            return false;
        }
        if (!vide(f.creePar())) {
            String voulu = f.creePar().trim();
            boolean inconnu = "(inconnu)".equals(voulu) && texte(l.creePar()).isEmpty();
            if (!inconnu && !voulu.equalsIgnoreCase(texte(l.creePar()))) {
                return false;
            }
        }
        if (!vide(f.anomalie())
                && !List.of(texte(l.anomalies()).split(",")).contains(f.anomalie().trim().toUpperCase(Locale.ROOT))) {
            return false;
        }
        if (!vide(f.recherche())) {
            String q = f.recherche().trim().toLowerCase(Locale.ROOT);
            String foin = (texte(l.codCliente()) + " " + texte(l.nomCliente()) + " " + texte(l.creePar()) + " "
                    + texte(l.nomCreePar()) + " " + texte(l.desAgence())).toLowerCase(Locale.ROOT);
            return foin.contains(q);
        }
        return true;
    }

    static LigneSuivi ligne(Fiche x, ReleveFait dernierFait, OffsetDateTime maintenant) {
        OffsetDateTime fin = x.corrigeAt() == null ? maintenant : x.corrigeAt();
        long jours = x.detecteAt() == null ? 0 : Math.max(0, Duration.between(x.detecteAt(), fin).toDays());
        // Nouveau = entre au journal par le dernier releve abouti.
        boolean nouveau = x.corrigeAt() == null && dernierFait != null && dernierFait.dateCopie() != null
                && dernierFait.dateCopie().equals(x.copieDetection());
        String agenceUsager = MembreAnomalieService.agenceDeLUsager(x.creePar());
        List<String> libelles = new ArrayList<>();
        for (String c : texte(x.anomalies()).split(",")) {
            if (!c.isBlank()) {
                libelles.add(MembreAnomalieVerdict.libelle(c.trim()));
            }
        }
        return new LigneSuivi(x.id(), x.codCliente(), x.nomCliente(), texte(x.codAgence()), x.desAgence(),
                x.dateAdhesion(), x.anomalies(), libelles, x.anomaliesInitiales(), x.creePar(), x.nomCreePar(),
                x.sourceCreateur(), agenceUsager,
                agenceUsager != null && !agenceUsager.equals(texte(x.codAgence())),
                x.numCuenta(), x.detecteAt(), x.corrigeAt(), x.fermetureMotif(), jours, nouveau,
                x.verifieProdAt(), x.verifiePar());
    }

    /** {@code axe} 0 : par point de service ; 1 : par usager. Du plus charge au moins charge. */
    private static List<Groupe> groupes(List<LigneSuivi> ouvertes, int axe) {
        Map<String, long[]> compte = new LinkedHashMap<>();
        Map<String, String> libelles = new LinkedHashMap<>();
        for (LigneSuivi l : ouvertes) {
            String cle;
            String libelle;
            if (axe == 0) {
                cle = texte(l.codAgence()).isEmpty() ? "?" : l.codAgence();
                libelle = texte(l.desAgence()).isEmpty() ? cle : l.desAgence();
            } else {
                cle = texte(l.creePar()).isEmpty() ? "(inconnu)" : l.creePar().trim();
                libelle = texte(l.nomCreePar()).isEmpty() ? cle : l.nomCreePar();
            }
            long[] c = compte.computeIfAbsent(cle, k -> new long[3]);
            c[0]++;
            if (l.nouveau()) {
                c[1]++;
            }
            c[2] = Math.max(c[2], l.jours());
            libelles.putIfAbsent(cle, libelle);
        }
        List<Groupe> liste = new ArrayList<>();
        compte.forEach((cle, c) -> liste.add(new Groupe(cle, libelles.get(cle), c[0], c[1], c[2])));
        liste.sort(Comparator.comparingLong(Groupe::nb).reversed().thenComparing(Groupe::cle));
        return liste;
    }

    /** Une fiche qui cumule deux anomalies compte dans les deux lignes. */
    private static List<Groupe> parAnomalie(List<LigneSuivi> ouvertes) {
        Map<String, long[]> compte = new LinkedHashMap<>();
        for (LigneSuivi l : ouvertes) {
            for (String c : texte(l.anomalies()).split(",")) {
                if (c.isBlank()) {
                    continue;
                }
                long[] n = compte.computeIfAbsent(c.trim(), k -> new long[3]);
                n[0]++;
                if (l.nouveau()) {
                    n[1]++;
                }
                n[2] = Math.max(n[2], l.jours());
            }
        }
        List<Groupe> liste = new ArrayList<>();
        compte.forEach((cle, c) -> liste.add(new Groupe(cle, MembreAnomalieVerdict.libelle(cle), c[0], c[1], c[2])));
        liste.sort(Comparator.comparingLong(Groupe::nb).reversed().thenComparing(Groupe::cle));
        return liste;
    }

    /**
     * Le perimetre du compte. La rubrique du courriel et l'audit voient le reseau ; la rubrique
     * de suivi borne le DA, le RA et le DR a leur rattachement. Un rattachement sans point de
     * service relie a SAF rend un ecran vide plutot qu'un refus : le compte a le droit d'etre la.
     */
    Portee portee(String uuid) {
        if (habilitations.peutUneDe(uuid, HabilitationService.ANOMALIES_MEMBRES, HabilitationService.AUDIT_CLIENTELE)) {
            return new Portee(true, Set.of(), "tout le réseau");
        }
        habilitations.exiger(uuid, HabilitationService.ANOMALIES_MEMBRES_SUIVI);
        User user = userClient.getUserByUuid(uuid);
        if (user == null) {
            throw new ApiException("Utilisateur non identifie");
        }
        String role = user.getRole();
        if ("DR".equals(role)) {
            return new Portee(false, perimetreRepository.codesParDelegation(user.getDelegationId()), "votre délégation");
        }
        if ("DA".equals(role) || "RA".equals(role)) {
            return new Portee(false, perimetreRepository.codesParAgence(user.getAgenceId()), "votre agence");
        }
        return new Portee(true, Set.of(), "tout le réseau");
    }

    private static boolean vide(String v) {
        return v == null || v.isBlank();
    }

    private static String texte(String v) {
        return v == null ? "" : v.trim();
    }
}
