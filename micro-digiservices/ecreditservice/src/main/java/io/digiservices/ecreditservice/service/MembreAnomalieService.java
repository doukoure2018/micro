package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.MembreAnomalieDto;
import io.digiservices.clients.portefeuille.MembresAnomalieReleveDto;
import io.digiservices.ecreditservice.enumeration.EventType;
import io.digiservices.ecreditservice.event.Event;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository.Destinataire;
import io.digiservices.ecreditservice.repository.AlerteJournalRepository;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.Ligne;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.Nouvelle;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.Ouverte;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.Releve;
import io.digiservices.ecreditservice.service.MembreAnomalieVerdict.Createur;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Alerte quotidienne « membres en anomalie » (V232, lot 1 de la proposition du 03/12/2026).
 *
 * <p>Chaque matin, les personnes physiques creees depuis le 04/12/2026 sont lues dans la
 * SAUVEGARDE de SAF ; celles dont la fiche ne respecte pas les criteres de la BI partent par
 * courriel, avec l'usager qui a cree le membre (compte le plus ancien, fige au premier releve).</p>
 *
 * <p>Trois choses distinguent cette alerte des credits negatifs :</p>
 * <ul>
 *   <li>elle lit la sauvegarde, pas la production : les donnees ont un jour de retard, et la
 *       copie n'est restauree que vers 08h20 GMT. Le passage est donc tente toutes les heures de
 *       09h30 a 13h30 et ne fait le releve qu'une fois par sauvegarde ;</li>
 *   <li>une sauvegarde non renouvelee ne produit pas de liste — elle redirait celle de la veille
 *       en la datant du jour — mais un avertissement, une fois, a la derniere tentative ;</li>
 *   <li>le courriel rappelle chaque jour les membres non corriges, avec leur anciennete.</li>
 * </ul>
 *
 * <p>Digi ne corrige pas SAF : il lit, il signale, il constate la correction.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class MembreAnomalieService {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter FMT_HEURE = DateTimeFormatter.ofPattern("dd/MM/yyyy 'à' HH'h'mm");
    /** Au-dela, le courriel dit combien de lignes il tait plutot que d'en aligner des centaines. */
    static final int MAX_LIGNES_COURRIEL = 150;
    private static final int MAX_USAGERS_COURRIEL = 15;
    static final String JOB = "MEMBRE_ANOMALIE";
    static final String CORRIGE = "CORRIGE";
    static final String DISPARU = "DISPARU";

    private final EbankingPortefeuilleClient portefeuilleClient;
    private final MembreAnomalieRepository repository;
    private final AlerteDestinatairesRepository destinataires;
    private final AlerteJournalRepository journal;
    private final ApplicationEventPublisher publisher;
    private final HabilitationService habilitations;
    private final UserClient userClient;

    @Value("${membre.anomalie.actif:true}")
    private boolean actif;

    /** Seuls les membres crees a partir de ce jour sont suivis ; le stock anterieur releve des lots de corrections. */
    @Value("${membre.anomalie.depuis:2026-12-04}")
    private String depuis;

    @Value("${membre.anomalie.criteres:" + MembreAnomalieVerdict.CRITERES_PAR_DEFAUT + "}")
    private String criteres;

    /** A cet age ou au-dela, au jour de l'adhesion, la date de naissance est jugee invraisemblable. */
    @Value("${membre.anomalie.age-max:93}")
    private int ageMax;

    /** Heure GMT a partir de laquelle une sauvegarde toujours pas renouvelee declenche l'avertissement. */
    @Value("${membre.anomalie.heure-avertissement:13}")
    private int heureAvertissement;

    /**
     * Lot 2 (V233) : chaque directeur d'agence recoit, en plus de la liste du reseau envoyee a la
     * DSIG, les seuls membres des points de service de son agence. Coupe-circuit par reglage.
     */
    @Value("${membre.anomalie.envoi-da:true}")
    private boolean envoiDa;

    /** Ce qu'un releve a trouve, pour le courriel et pour le compte rendu. */
    record Bilan(int lus, List<Ligne> nouveaux, List<Ligne> anciens, List<Ligne> corriges) {
        int enAnomalie() {
            return nouveaux.size() + anciens.size();
        }
    }

    /** Du lundi au samedi, toutes les heures de 09h30 a 13h30 GMT ; un seul releve par sauvegarde. */
    @Scheduled(cron = "${membre.anomalie.cron:0 30 9-13 * * MON-SAT}", zone = "GMT")
    public void passage() {
        if (!actif) {
            return;
        }
        long debut = System.currentTimeMillis();
        try {
            String compteRendu = relever(LocalDateTime.now(ZoneOffset.UTC).getHour() >= heureAvertissement);
            log.info("[MEMBRES EN ANOMALIE] {}", compteRendu);
        } catch (Exception e) {
            // Pendant la restauration du matin la sauvegarde ne repond pas : le passage de l'heure
            // suivante reprendra.
            log.warn("[MEMBRES EN ANOMALIE] Releve en echec (sauvegarde SAF indisponible ?) : {}", e.getMessage());
            journal.execution(JOB, "ECHEC", 1, null, null, null, null, null, null,
                    System.currentTimeMillis() - debut, e.getMessage());
        }
    }

    /** Le meme releve, lance a la main depuis l'ecran d'administration. */
    public String releverMaintenant(String uuid) {
        habilitations.exiger(uuid, HabilitationService.ANOMALIES_MEMBRES);
        return relever(true);
    }

    /**
     * Un releve. Rend une phrase qui dit ce qui s'est passe. {@code avertir} : si la sauvegarde
     * n'a pas ete renouvelee, faut-il le dire maintenant (derniere tentative du jour) ou attendre.
     */
    String relever(boolean avertir) {
        long debut = System.currentTimeMillis();
        LocalDateTime copie = dateCopie();
        Releve dernier = repository.dernierReleve().orElse(null);

        if (dernier != null && copie != null && dernier.dateCopie() != null
                && !copie.isAfter(dernier.dateCopie())) {
            // La meme sauvegarde que celle du dernier releve : rien de nouveau a lire.
            boolean hier = dernier.releveAt() == null
                    || dernier.releveAt().toLocalDate().isBefore(LocalDate.now());
            if (hier && avertir && !repository.avertiAujourdhui()) {
                int n = avertirNonRenouvelee(copie);
                repository.releve("NON_RENOUVELEE", copie, null, null, null, null, n);
                journal.execution(JOB, "IGNORE", 1, null, null, null, null, null, null,
                        System.currentTimeMillis() - debut, "Sauvegarde non renouvelee depuis le " + copie.format(FMT_HEURE));
                return "Sauvegarde non renouvelée (données du " + copie.format(FMT_HEURE) + ") : avertissement à "
                        + n + " destinataire(s), aucune liste.";
            }
            return "Sauvegarde du " + copie.format(FMT_HEURE) + " déjà relevée : rien à faire.";
        }
        if (copie == null && dernier != null && dernier.releveAt() != null
                && !dernier.releveAt().toLocalDate().isBefore(LocalDate.now())) {
            // La base ne dit pas de quand elle date : on s'en tient a un releve par jour.
            return "Relevé déjà fait aujourd'hui (date de la sauvegarde illisible).";
        }

        MembresAnomalieReleveDto lu = portefeuilleClient.getMembresAnomalie(depuis);
        if (lu != null && lu.getDateCopie() != null) {
            copie = LocalDateTime.parse(lu.getDateCopie());
        }
        Bilan bilan = enregistrer(lu == null || lu.getMembres() == null ? List.of() : lu.getMembres(), copie);

        List<MembreAnomalieDto> membresLus = lu == null || lu.getMembres() == null ? List.of() : lu.getMembres();
        int envoyes = 0;
        int envoyesDa = 0;
        if (bilan.enAnomalie() > 0 || !bilan.corriges().isEmpty()) {
            List<Destinataire> cibles = destinataires.porteursParRoleOuDepartement(HabilitationService.ANOMALIES_MEMBRES);
            if (cibles.isEmpty()) {
                log.warn("[MEMBRES EN ANOMALIE] Aucun destinataire habilite avec e-mail : {} membre(s) non signale(s)",
                        bilan.enAnomalie());
            }
            String sujet = sujet(bilan, false);
            String corps = corps(bilan, copie, LocalDate.parse(depuis), LocalDate.now(), false);
            for (Destinataire d : cibles) {
                publier(d.email(), sujet, corps);
                journal.envoi(JOB, "EMAIL", d.email(), d.userId(), "DSIG", null, sujet, bilan.enAnomalie());
            }
            envoyes = cibles.size();
            if (envoiDa) {
                try {
                    envoyesDa = envoyerAuxDa(bilan, membresLus, copie, cibles);
                } catch (Exception e) {
                    // Le releve doit s'ecrire quoi qu'il arrive : sans sa ligne, le passage de l'heure
                    // suivante relirait la meme sauvegarde et renverrait la liste du reseau.
                    log.warn("[MEMBRES EN ANOMALIE] Envoi aux directeurs d'agence en echec : {}", e.getMessage());
                }
            }
        }
        repository.releve("FAIT", copie, bilan.lus(), bilan.enAnomalie(), bilan.nouveaux().size(),
                bilan.corriges().size(), envoyes + envoyesDa);
        String message = bilan.lus() + " membre(s) lu(s), " + bilan.enAnomalie() + " en anomalie dont "
                + bilan.nouveaux().size() + " nouveau(x), " + bilan.corriges().size() + " corrigé(s), "
                + envoyes + " courriel(s) réseau, " + envoyesDa + " courriel(s) aux directeurs d'agence";
        journal.execution(JOB, "SUCCES", 1, null, bilan.enAnomalie(), null, null, null, null,
                System.currentTimeMillis() - debut, message);
        return message + ".";
    }

    /**
     * Un courriel par directeur d'agence, borne aux points de service de son agence. Rien ne part
     * pour une agence sans membre en anomalie ni correction a annoncer. Un DA qui recoit deja la
     * liste du reseau n'en recoit pas une seconde.
     */
    int envoyerAuxDa(Bilan bilan, List<MembreAnomalieDto> membres, LocalDateTime copie, List<Destinataire> dejaServis) {
        Set<String> servis = new HashSet<>();
        for (Destinataire d : dejaServis) {
            servis.add(texte(d.email()).toLowerCase());
        }
        int n = 0;
        for (Destinataire da : destinataires.das()) {
            if (!servis.add(texte(da.email()).toLowerCase())) {
                continue;
            }
            Bilan sien = pourAgence(bilan, membres, da.codesSaf());
            if (sien.enAnomalie() == 0 && sien.corriges().isEmpty()) {
                continue;
            }
            String sujet = "Membres en anomalie de votre agence : " + sien.enAnomalie() + " à corriger dont "
                    + sien.nouveaux().size() + " nouveau(x) — " + LocalDate.now().format(FMT);
            publier(da.email(), sujet, corps(sien, copie, LocalDate.parse(depuis), LocalDate.now(), false, NOTE_DA));
            journal.envoi(JOB, "EMAIL", da.email(), da.userId(), "DA", da.delegationId(), sujet, sien.enAnomalie());
            n++;
        }
        return n;
    }

    static final String NOTE_DA = "Cette liste ne porte que sur les points de service de <b>votre agence</b>. "
            + "Merci de faire compléter ces fiches dans SAF : un membre quitte la liste le lendemain de sa correction. "
            + "Le suivi est aussi visible dans digi, menu « Membres en anomalie ».";

    /** Le bilan reduit aux points de service donnes ; « lus » = membres controles dans ces points de service. */
    static Bilan pourAgence(Bilan b, List<MembreAnomalieDto> membres, List<String> codesSaf) {
        Set<String> codes = new HashSet<>();
        for (String c : codesSaf) {
            codes.add(texte(c));
        }
        Set<String> lus = new HashSet<>();
        for (MembreAnomalieDto m : membres) {
            if (codes.contains(texte(m.getCodAgence())) && !texte(m.getCodCliente()).isEmpty()) {
                lus.add(texte(m.getCodCliente()));
            }
        }
        return new Bilan(lus.size(),
                b.nouveaux().stream().filter(l -> codes.contains(texte(l.codAgence()))).toList(),
                b.anciens().stream().filter(l -> codes.contains(texte(l.codAgence()))).toList(),
                b.corriges().stream().filter(l -> codes.contains(texte(l.codAgence()))).toList());
    }

    /**
     * Rapproche la liste lue du journal : ouvre les nouveaux, rafraichit les connus, ferme ceux
     * dont la fiche est devenue conforme (CORRIGE) et ceux que SAF ne rend plus (DISPARU).
     */
    Bilan enregistrer(List<MembreAnomalieDto> membres, LocalDateTime copie) {
        Set<String> actifs = criteresActifs();
        Map<String, Long> ouvertes = new HashMap<>();
        for (Ouverte o : repository.ouvertes()) {
            ouvertes.put(o.codCliente(), o.id());
        }
        Set<String> vus = new HashSet<>();
        Set<Long> nouveauxIds = new HashSet<>();
        List<Ligne> corriges = new ArrayList<>();
        // V234 : fermes par une verification en production apres la prise de cette sauvegarde. La
        // sauvegarde montre encore leur ancienne fiche ; les rouvrir annulerait la verification.
        Set<String> verifiesApres = repository.fermesParVerificationApres(copie);

        for (MembreAnomalieDto m : membres) {
            String cle = m.getCodCliente() == null ? "" : m.getCodCliente().trim();
            if (cle.isEmpty() || !vus.add(cle)) {
                // Le meme membre deux fois dans la liste : le second INSERT violerait l'unicite.
                continue;
            }
            List<String> codes = MembreAnomalieVerdict.anomalies(m, actifs, ageMax);
            Long id = ouvertes.get(cle);
            if (codes.isEmpty()) {
                if (id != null) {
                    fermer(id, CORRIGE, copie, corriges);
                }
                continue;
            }
            Createur c = MembreAnomalieVerdict.createur(m);
            Nouvelle n = new Nouvelle(cle, m.getNomCliente(), m.getCodAgence(), m.getDesAgence(),
                    m.getDateAdhesion(), String.join(",", codes), c.code(), c.nom(), c.source(),
                    "COMPTE".equals(c.source()) ? m.getNumCuenta() : null);
            if (id != null) {
                repository.rafraichir(id, n);
            } else if (verifiesApres.contains(cle)) {
                log.info("[MEMBRES EN ANOMALIE] {} : corrige en production apres la sauvegarde du {}, non rouvert",
                        cle, copie);
            } else {
                nouveauxIds.add(repository.ouvrir(n, copie));
            }
        }
        for (Map.Entry<String, Long> o : ouvertes.entrySet()) {
            if (!vus.contains(o.getKey())) {
                fermer(o.getValue(), DISPARU, copie, corriges);
            }
        }

        List<Ligne> nouveaux = new ArrayList<>();
        List<Ligne> anciens = new ArrayList<>();
        for (Ligne l : repository.lignesOuvertes()) {
            (nouveauxIds.contains(l.id()) ? nouveaux : anciens).add(l);
        }
        return new Bilan(vus.size(), nouveaux, anciens, corriges);
    }

    private void fermer(Long id, String motif, LocalDateTime copie, List<Ligne> corriges) {
        Ligne avant = repository.ligne(id).orElse(null);
        if (repository.clore(id, motif, copie) > 0 && avant != null) {
            corriges.add(avant);
        }
    }

    /**
     * Essai : lit la sauvegarde depuis la date demandee, applique les regles et envoie le courriel
     * au SEUL demandeur. Rien n'est ecrit dans le journal, aucun autre destinataire n'est touche.
     * Sert a voir le courriel avant le premier vrai releve, ou a essayer un reglage.
     */
    public String essai(String uuid, String depuisEssai) {
        habilitations.exiger(uuid, HabilitationService.ANOMALIES_MEMBRES);
        User user = userClient.getUserByUuid(uuid);
        if (user == null || user.getEmail() == null || user.getEmail().isBlank()) {
            throw new ApiException("Votre compte n'a pas d'adresse e-mail : l'essai ne peut pas vous être envoyé");
        }
        LocalDate debut;
        try {
            debut = LocalDate.parse(depuisEssai == null || depuisEssai.isBlank() ? depuis : depuisEssai);
        } catch (java.time.format.DateTimeParseException e) {
            throw new ApiException("Date attendue au format AAAA-MM-JJ");
        }
        MembresAnomalieReleveDto lu = portefeuilleClient.getMembresAnomalie(debut.toString());
        LocalDateTime copie = lu == null || lu.getDateCopie() == null ? null : LocalDateTime.parse(lu.getDateCopie());
        List<MembreAnomalieDto> membres = lu == null || lu.getMembres() == null ? List.of() : lu.getMembres();
        Set<String> actifs = criteresActifs();
        List<Ligne> lignes = new ArrayList<>();
        for (MembreAnomalieDto m : membres) {
            List<String> codes = MembreAnomalieVerdict.anomalies(m, actifs, ageMax);
            if (codes.isEmpty()) {
                continue;
            }
            Createur c = MembreAnomalieVerdict.createur(m);
            lignes.add(new Ligne(null, m.getCodCliente(), m.getNomCliente(), m.getCodAgence(), m.getDesAgence(),
                    m.getDateAdhesion(), String.join(",", codes), c.code(), c.nom(), c.source(), LocalDate.now()));
        }
        lignes.sort(Comparator.comparing((Ligne l) -> texte(l.codAgence()))
                .thenComparing(l -> texte(l.creePar())).thenComparing(l -> texte(l.codCliente())));
        Bilan bilan = new Bilan(membres.size(), lignes, List.of(), List.of());
        publier(user.getEmail(), sujet(bilan, true), corps(bilan, copie, debut, LocalDate.now(), true));
        return "Essai envoyé à " + user.getEmail() + " : " + membres.size() + " membre(s) créé(s) depuis le "
                + debut.format(FMT) + ", " + lignes.size() + " en anomalie. Rien n'a été enregistré.";
    }

    private LocalDateTime dateCopie() {
        Map<String, String> r = portefeuilleClient.getDateCopieSauvegarde();
        String v = r == null ? null : r.get("dateCopie");
        return v == null || v.isBlank() ? null : LocalDateTime.parse(v);
    }

    /** Les defauts d'un membre selon les reglages du releve : la verification en production juge pareil. */
    List<String> anomaliesDe(MembreAnomalieDto m) {
        return MembreAnomalieVerdict.anomalies(m, criteresActifs(), ageMax);
    }

    Set<String> criteresActifs() {
        Set<String> set = new HashSet<>();
        String brut = criteres == null || criteres.isBlank() ? MembreAnomalieVerdict.CRITERES_PAR_DEFAUT : criteres;
        for (String v : brut.toUpperCase().split(",")) {
            if (!v.isBlank()) {
                set.add(v.trim());
            }
        }
        return set;
    }

    // ==================== Courriels ====================

    private void publier(String email, String sujet, String corps) {
        publisher.publishEvent(new Event(EventType.PORTEFEUILLE_ALERTE, Map.of(
                "email", email, "sujet", sujet, "corpsHtml", corps)));
    }

    private int avertirNonRenouvelee(LocalDateTime copie) {
        List<Destinataire> cibles = destinataires.porteursParRoleOuDepartement(HabilitationService.ANOMALIES_MEMBRES);
        String sujet = "Membres en anomalie : pas de liste aujourd'hui, la sauvegarde SAF n'a pas été renouvelée";
        String corps = "<div style='font-family:Arial,sans-serif;color:#1F2921;font-size:14px'>"
                + "<h2 style='color:#B3261E;margin:0 0 4px'>Sauvegarde SAF non renouvelée</h2>"
                + "<p>La copie de sauvegarde porte toujours les données du <b>" + copie.format(FMT_HEURE)
                + "</b>, déjà relevées. La liste des membres en anomalie n'est donc pas envoyée aujourd'hui : "
                + "elle répéterait celle du dernier relevé.</p>"
                + "<p style='color:#5C6B60;font-size:12px'>Le relevé reprendra de lui-même dès qu'une sauvegarde "
                + "plus récente sera restaurée.</p></div>";
        for (Destinataire d : cibles) {
            publier(d.email(), sujet, corps);
            journal.envoi(JOB, "EMAIL", d.email(), d.userId(), "DSIG", null, sujet, 0);
        }
        return cibles.size();
    }

    static String sujet(Bilan b, boolean essai) {
        return (essai ? "[ESSAI] " : "") + "Membres en anomalie : " + b.enAnomalie() + " à corriger dont "
                + b.nouveaux().size() + " nouveau(x) — " + LocalDate.now().format(FMT);
    }

    /** Le courriel entier. Statique et sans base : c'est ce que le test lit. */
    static String corps(Bilan b, LocalDateTime copie, LocalDate depuis, LocalDate aujourdhui, boolean essai) {
        return corps(b, copie, depuis, aujourdhui, essai, null);
    }

    /** {@code note} : un paragraphe d'en-tete propre au destinataire (HTML sur), ou {@code null}. */
    static String corps(Bilan b, LocalDateTime copie, LocalDate depuis, LocalDate aujourdhui, boolean essai,
                        String note) {
        StringBuilder h = new StringBuilder()
                .append("<div style='font-family:Arial,sans-serif;color:#1F2921;font-size:14px'>")
                .append("<h2 style='color:#B3261E;margin:0 0 4px'>").append(b.enAnomalie())
                .append(" membre(s) en anomalie</h2>")
                .append("<p style='color:#5C6B60;margin:0 0 12px'>Personnes physiques créées depuis le ")
                .append(depuis.format(FMT)).append(", lues dans la sauvegarde SAF");
        if (copie != null) {
            h.append(" (données du <b>").append(copie.format(FMT_HEURE)).append("</b>)");
        }
        h.append(". ").append(b.lus()).append(" membre(s) contrôlé(s).</p>");
        if (note != null) {
            h.append("<p style='background:#EEF3EF;padding:8px;margin:0 0 12px'>").append(note).append("</p>");
        }
        if (essai) {
            h.append("<p style='background:#FFF4D6;padding:8px;margin:0 0 12px'><b>Essai.</b> Ce courriel n'a été ")
                    .append("envoyé qu'à vous et rien n'a été enregistré : tous les membres y paraissent « nouveaux ».</p>");
        }

        h.append("<table style='border-collapse:collapse;font-size:13px;margin-bottom:14px'><tr>")
                .append(th("Nouveaux")).append(th("Déjà signalés, non corrigés")).append(th("Corrigés depuis le dernier relevé"))
                .append("</tr><tr>")
                .append(cell("<b>" + b.nouveaux().size() + "</b>"))
                .append(cell("<b>" + b.anciens().size() + "</b>" + plusAncien(b.anciens(), aujourdhui)))
                .append(cell("<b>" + b.corriges().size() + "</b>"))
                .append("</tr></table>");

        List<Ligne> toutes = new ArrayList<>(b.nouveaux());
        toutes.addAll(b.anciens());
        if (!toutes.isEmpty()) {
            h.append("<p style='margin:0 0 6px'><b>Par usager</b> (celui qui a créé le membre)</p>")
                    .append(tableauUsagers(toutes, b.nouveaux()));
        }
        int reste = MAX_LIGNES_COURRIEL;
        if (!b.nouveaux().isEmpty()) {
            h.append("<p style='margin:14px 0 6px'><b>Nouveaux</b></p>")
                    .append(tableau(b.nouveaux(), aujourdhui, reste));
            reste = Math.max(0, reste - b.nouveaux().size());
        }
        if (!b.anciens().isEmpty()) {
            h.append("<p style='margin:14px 0 6px'><b>Déjà signalés, toujours en anomalie</b></p>")
                    .append(tableau(b.anciens(), aujourdhui, reste));
        }
        if (!b.corriges().isEmpty()) {
            h.append("<p style='margin:14px 0 6px'><b>Corrigés</b> : ");
            List<String> noms = new ArrayList<>();
            for (Ligne l : b.corriges()) {
                noms.add(esc(l.codCliente()) + " " + esc(l.nomCliente()));
            }
            h.append(String.join(" ; ", noms.subList(0, Math.min(noms.size(), 40))));
            if (noms.size() > 40) {
                h.append(" ; et ").append(noms.size() - 40).append(" autre(s)");
            }
            h.append(".</p>");
        }
        return h.append("<p style='color:#5C6B60;font-size:12px;margin-top:14px'>")
                .append("L'usager nommé est celui du compte le plus ancien du membre, c'est-à-dire du compte ouvert ")
                .append("à sa création. La sauvegarde a un jour de retard : un membre créé hier soir peut n'apparaître ")
                .append("que demain, et une correction faite aujourd'hui ne sera constatée que demain. ")
                .append("La correction se fait dans SAF ; digi lit la base, il n'y écrit pas.</p></div>")
                .toString();
    }

    private static String plusAncien(List<Ligne> anciens, LocalDate aujourdhui) {
        long max = 0;
        for (Ligne l : anciens) {
            max = Math.max(max, jours(l, aujourdhui));
        }
        return max > 0 ? " — le plus ancien depuis " + max + " jour(s)" : "";
    }

    private static long jours(Ligne l, LocalDate aujourdhui) {
        return l.detecteLe() == null ? 0 : Math.max(0, ChronoUnit.DAYS.between(l.detecteLe(), aujourdhui));
    }

    static String tableauUsagers(List<Ligne> toutes, List<Ligne> nouveaux) {
        Map<String, long[]> parUsager = new LinkedHashMap<>();
        Map<String, String> noms = new HashMap<>();
        Set<Ligne> neufs = new HashSet<>(nouveaux);
        for (Ligne l : toutes) {
            String code = texte(l.creePar()).isEmpty() ? "(inconnu)" : l.creePar();
            long[] c = parUsager.computeIfAbsent(code, k -> new long[2]);
            c[0]++;
            if (neufs.contains(l)) {
                c[1]++;
            }
            noms.putIfAbsent(code, texte(l.nomCreePar()));
        }
        List<Map.Entry<String, long[]>> tri = new ArrayList<>(parUsager.entrySet());
        tri.sort((x, y) -> Long.compare(y.getValue()[0], x.getValue()[0]));
        StringBuilder t = new StringBuilder("<table style='border-collapse:collapse;font-size:12px'><tr>")
                .append(th("Usager")).append(th("Nom")).append(th("Membres en anomalie")).append(th("dont nouveaux"))
                .append("</tr>");
        int n = 0;
        for (Map.Entry<String, long[]> e : tri) {
            if (n++ >= MAX_USAGERS_COURRIEL) {
                t.append("<tr><td colspan='4' style='padding:4px 6px;color:#5C6B60'>… et ")
                        .append(tri.size() - MAX_USAGERS_COURRIEL).append(" autre(s) usager(s)</td></tr>");
                break;
            }
            t.append("<tr>").append(cell(esc(e.getKey()))).append(cell(esc(noms.get(e.getKey()))))
                    .append(cell(String.valueOf(e.getValue()[0]))).append(cell(String.valueOf(e.getValue()[1])))
                    .append("</tr>");
        }
        return t.append("</table>").toString();
    }

    /** Le detail, une ligne par membre. Ni numero de piece ni telephone : ils ne circulent pas par courriel. */
    static String tableau(List<Ligne> lignes, LocalDate aujourdhui, int max) {
        StringBuilder t = new StringBuilder("<table style='border-collapse:collapse;font-size:12px'><tr>");
        for (String e : new String[]{"Point de service", "Adhésion", "Membre", "Nom", "Anomalies", "Créé par", "Depuis"}) {
            t.append(th(e));
        }
        t.append("</tr>");
        int n = 0;
        for (Ligne l : lignes) {
            if (n++ >= max) {
                t.append("<tr><td colspan='7' style='padding:4px 6px;color:#5C6B60'>… et ")
                        .append(lignes.size() - max).append(" autre(s) ligne(s) non affichée(s)</td></tr>");
                break;
            }
            long j = jours(l, aujourdhui);
            t.append("<tr>")
                    .append(cell(esc(texte(l.codAgence()) + " " + texte(l.desAgence()))))
                    .append(cell(l.dateAdhesion() == null ? "" : l.dateAdhesion().format(FMT)))
                    .append(cell(esc(l.codCliente())))
                    .append(cell(esc(l.nomCliente())))
                    .append(cell(esc(MembreAnomalieVerdict.libelles(l.anomalies()))))
                    .append(cell(createur(l)))
                    .append(cell(j == 0 ? "aujourd'hui" : j + " j"))
                    .append("</tr>");
        }
        return t.append("</table>").toString();
    }

    /** « CFANTA128 — FANTA CAMARA-128 », avec ce qu'il faut savoir quand l'usager n'est pas certain. */
    static String createur(Ligne l) {
        if (texte(l.creePar()).isEmpty()) {
            return "<i>inconnu : aucun compte</i>";
        }
        String s = esc(l.creePar());
        if (!texte(l.nomCreePar()).isEmpty()) {
            s += " — " + esc(l.nomCreePar());
        }
        if ("PIECE".equals(l.sourceCreateur())) {
            s += " <i>(saisie de la pièce ; aucun compte)</i>";
        }
        String agenceUsager = agenceDeLUsager(l.creePar());
        if (agenceUsager != null && !agenceUsager.equals(texte(l.codAgence()))) {
            s += " <i>(usager du point de service " + agenceUsager + ")</i>";
        }
        return s;
    }

    /** Les trois derniers caracteres du code, s'ils sont des chiffres : le point de service de l'usager. */
    static String agenceDeLUsager(String code) {
        String c = texte(code);
        if (c.length() < 3) {
            return null;
        }
        String fin = c.substring(c.length() - 3);
        return fin.chars().allMatch(Character::isDigit) ? fin : null;
    }

    private static String texte(String v) {
        return v == null ? "" : v.trim();
    }

    private static String esc(String v) {
        return v == null ? "" : v.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String th(String v) {
        return "<th style='border:1px solid #D7DEE0;padding:4px 6px;background:#EEF3EF;text-align:left'>" + v + "</th>";
    }

    private static String cell(String v) {
        return "<td style='border:1px solid #D7DEE0;padding:4px 6px;vertical-align:top'>" + v + "</td>";
    }
}
