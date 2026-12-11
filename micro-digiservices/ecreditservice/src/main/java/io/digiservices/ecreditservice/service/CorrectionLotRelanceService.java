package io.digiservices.ecreditservice.service;

import io.digiservices.ecreditservice.enumeration.EventType;
import io.digiservices.ecreditservice.event.Event;
import io.digiservices.ecreditservice.notification.NotificationMobile;
import io.digiservices.ecreditservice.notification.NotificationMobile.APublier;
import io.digiservices.ecreditservice.notification.NotificationMobileService;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository.Destinataire;
import io.digiservices.ecreditservice.repository.AlerteJournalRepository;
import io.digiservices.ecreditservice.repository.CorrectionLotRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Les relances des lots de corrections (V230, lot 3).
 *
 * <p>Chaque matin : les fiches validees sont figees, les lots termines sont fermes et leur DA
 * prevenu, puis chaque lot ouvert est compare aux paliers — a surveiller (les agents et le DA),
 * en retard (le DA et le DR), critique (porte au courriel des directions). Un palier n'est
 * relance qu'une fois par lot. Le lundi s'ajoutent le courriel du DA sur son lot et celui du DR
 * et des directions sur leur perimetre.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CorrectionLotRelanceService {

    static final String JOB = "CORRECTIONS_LOTS";
    static final String JOB_LUNDI = "CORRECTIONS_LOTS_LUNDI";
    static final String RUBRIQUE_COURRIEL = "COURRIEL_CORRECTIONS";
    private static final DateTimeFormatter JOUR = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final CorrectionLotRepository repository;
    private final AlerteDestinatairesRepository destinataires;
    private final AlerteJournalRepository journal;
    private final ApplicationEventPublisher publisher;
    private final NotificationMobileService notifications;
    private final io.digiservices.ecreditservice.repository.CorrectionScoreDaRepository scoresDa;

    @Value("${corrections.lots.relances.actif:true}")
    private boolean actif;

    @Value("${ui.app.url:https://digi-creditrural-io.com}")
    private String urlPlateforme;

    /** Tous les matins a 7 h GMT ; le lundi, les courriels de la semaine partent dans la foulee. */
    @Scheduled(cron = "${corrections.lots.relances.cron:0 0 7 * * *}", zone = "GMT")
    public void tache() {
        if (!actif) {
            return;
        }
        long t0 = System.currentTimeMillis();
        try {
            int envois = passer();
            LocalDate aujourdhui = LocalDate.now(ZoneOffset.UTC);
            if (aujourdhui.getDayOfWeek() == DayOfWeek.MONDAY
                    && !journal.dejaExecute(JOB_LUNDI, "OK", aujourdhui.atStartOfDay().atOffset(ZoneOffset.UTC))) {
                int lundi = courrielsDuLundi();
                journal.execution(JOB_LUNDI, "OK", 1, null, null, null, null, null, null,
                        System.currentTimeMillis() - t0, lundi + " courriel(s) du lundi");
            }
            journal.execution(JOB, "OK", 1, null, null, null, null, null, null, System.currentTimeMillis() - t0,
                    envois + " relance(s)");
        } catch (Exception e) {
            log.error("[LOT CORRECTIONS] relances en echec : {}", e.getMessage(), e);
            journal.execution(JOB, "ECHEC", 1, null, null, null, null, null, null, System.currentTimeMillis() - t0,
                    String.valueOf(e.getMessage()));
        }
    }

    /** Ferme les lots termines et relance les paliers atteints. Rend le nombre de messages partis. */
    int passer() {
        int envois = 0;
        for (Long lotId : repository.synchroniser()) {
            envois += annoncerLaFin(lotId);
        }
        Map<String, Object> parametres = repository.parametres();
        for (Map<String, Object> lot : repository.lotsOuverts()) {
            long jours = CorrectionLotService.entier(lot.get("jours"));
            long importees = CorrectionLotService.entier(lot.get("importees"));
            long terminees = CorrectionLotService.entier(lot.get("terminees"));
            String etat = CorrectionLotService.etat(jours, importees == 0 ? 100 : 100.0 * terminees / importees, 1, parametres);
            Long lotId = ((Number) lot.get("id")).longValue();
            switch (etat) {
                case "CRITIQUE" -> {
                    // Le palier « en retard » d'abord s'il n'est jamais parti (tache arretee quelques jours).
                    if (repository.marquerRelance(lotId, "EN_RETARD")) {
                        envois += relancerEnRetard(lot);
                    }
                    repository.marquerRelance(lotId, "CRITIQUE");
                }
                case "EN_RETARD" -> {
                    if (repository.marquerRelance(lotId, "EN_RETARD")) {
                        envois += relancerEnRetard(lot);
                    }
                }
                case "A_SURVEILLER" -> {
                    if (repository.marquerRelance(lotId, "A_SURVEILLER")) {
                        envois += relancerASurveiller(lot);
                    }
                }
                default -> {
                }
            }
        }
        return envois;
    }

    private int annoncerLaFin(Long lotId) {
        Map<String, Object> lot = repository.lot(lotId);
        if (lot == null || !repository.marquerRelance(lotId, "TERMINE")) {
            return 0;
        }
        String sujet = "Lot de corrections terminé — " + lot.get("agence");
        String corps = entete("Votre lot de corrections est terminé")
                + "<p>Le lot importé le <b>" + jour(lot.get("dateImport")) + "</b> (" + lot.get("nbAcceptees")
                + " fiches) est terminé en <b>" + lot.get("jours") + " jour(s)</b> : chaque fiche est validée dans SAF "
                + "ou écartée avec motif.</p><p>Vous pouvez importer le lot suivant.</p>" + lien("corrections-import") + "</div>";
        Long da = ((Number) lot.get("importeParUserId")).longValue();
        notifications.publier(APublier.de(da, NotificationMobile.DOSSIER, "Lot de corrections terminé",
                "Votre lot du " + jour(lot.get("dateImport")) + " est terminé : vous pouvez importer le suivant.", null));
        return envoyer(repository.responsables("DA", ((Number) lot.get("agenceId")).longValue(), null), sujet, corps, "DA");
    }

    private int relancerASurveiller(Map<String, Object> lot) {
        Long agenceId = ((Number) lot.get("agenceId")).longValue();
        List<Map<String, Object>> reste = repository.pointsDeServiceAvecReste(null, agenceId);
        for (Map<String, Object> ps : reste) {
            for (Map<String, Object> agent : repository.agentsDuPointDeService(String.valueOf(ps.get("codePs")))) {
                notifications.publier(APublier.de(((Number) agent.get("userId")).longValue(), NotificationMobile.DOSSIER,
                        "Corrections en attente", "J+" + lot.get("jours") + " : " + ps.get("restantes")
                                + " fiche(s) restent à traiter pour votre point de service.", null));
            }
        }
        String sujet = "Lot de corrections à surveiller — " + lot.get("agence") + " — J+" + lot.get("jours");
        String corps = entete("Votre lot de corrections avance lentement")
                + "<p>Le lot importé le <b>" + jour(lot.get("dateImport")) + "</b> est à <b>J+" + lot.get("jours")
                + "</b> et " + lot.get("terminees") + " fiche(s) sur " + lot.get("importees")
                + " sont terminées. Reste à faire par point de service :</p>" + tableauReste(reste, false)
                + lien("corrections-import") + "</div>";
        return envoyer(repository.responsables("DA", agenceId, null), sujet, corps, "DA");
    }

    private int relancerEnRetard(Map<String, Object> lot) {
        Long agenceId = ((Number) lot.get("agenceId")).longValue();
        List<Map<String, Object>> reste = repository.pointsDeServiceAvecReste(null, agenceId);
        String sujet = "Lot de corrections EN RETARD — " + lot.get("agence") + " — J+" + lot.get("jours");
        String corps = entete("Lot de corrections en retard")
                + "<p>Le lot de l'agence <b>" + lot.get("agence") + "</b>, importé le <b>" + jour(lot.get("dateImport"))
                + "</b> par " + lot.get("importeParNom") + ", n'est pas terminé à <b>J+" + lot.get("jours") + "</b> : "
                + lot.get("terminees") + " fiche(s) sur " + lot.get("importees") + " sont terminées.</p>"
                + "<p>Points de service à interpeller :</p>" + tableauReste(reste, false) + lien("suivi-corrections") + "</div>";
        int n = envoyer(repository.responsables("DA", agenceId, null), sujet, corps, "DA");
        if (lot.get("delegationId") != null) {
            n += envoyer(repository.responsables("DR", null, ((Number) lot.get("delegationId")).longValue()), sujet, corps, "DR");
        }
        return n;
    }

    /** Le lundi : le DA sur son lot, le DR sur sa delegation, les directions sur le reseau. */
    int courrielsDuLundi() {
        int envois = 0;
        Map<String, Object> parametres = repository.parametres();
        int sansImport = (int) CorrectionLotService.entier(parametres.get("joursSansImport"));
        List<Map<String, Object>> lots = repository.lotsOuverts();

        for (Map<String, Object> lot : lots) {
            Long agenceId = ((Number) lot.get("agenceId")).longValue();
            List<Map<String, Object>> reste = repository.pointsDeServiceAvecReste(null, agenceId);
            String corps = entete("Votre lot de corrections — point du lundi")
                    + "<p>Lot importé le <b>" + jour(lot.get("dateImport")) + "</b> : <b>J+" + lot.get("jours") + "</b>, "
                    + lot.get("terminees") + " fiche(s) terminée(s) sur " + lot.get("importees") + ".</p>"
                    + (reste.isEmpty() ? "" : "<p>Reste à faire par point de service — en rouge, ceux qui n'ont rien validé cette semaine :</p>"
                    + tableauReste(reste, true))
                    + lien("corrections-import") + "</div>";
            envois += envoyer(repository.responsables("DA", agenceId, null),
                    "Corrections — point du lundi — " + lot.get("agence") + " — J+" + lot.get("jours"), corps, "DA");
        }

        Map<Long, List<Map<String, Object>>> parDelegation = new LinkedHashMap<>();
        for (Map<String, Object> lot : lots) {
            if (lot.get("delegationId") != null) {
                parDelegation.computeIfAbsent(((Number) lot.get("delegationId")).longValue(), k -> new ArrayList<>()).add(lot);
            }
        }
        for (Map.Entry<Long, List<Map<String, Object>>> e : parDelegation.entrySet()) {
            String corps = entete("Lots de corrections de votre délégation — point du lundi")
                    + tableauLots(e.getValue(), parametres)
                    + tableauSansImport(repository.agencesSansImport(e.getKey(), null, sansImport))
                    + classementDa(scoresDa.scores(e.getKey(), null))
                    + lien("suivi-corrections") + "</div>";
            envois += envoyer(repository.responsables("DR", null, e.getKey()),
                    "Corrections — point du lundi — " + e.getValue().get(0).get("delegation"), corps, "DR");
        }

        if (!lots.isEmpty()) {
            String corps = entete("Lots de corrections du réseau — point du lundi")
                    + tableauLots(lots, parametres)
                    + tableauSansImport(repository.agencesSansImport(null, null, sansImport))
                    + classementDa(scoresDa.scores(null, null))
                    + lien("suivi-corrections") + "</div>";
            List<Map<String, Object>> directions = new ArrayList<>();
            for (Destinataire d : destinataires.porteursParRoleOuDepartement(RUBRIQUE_COURRIEL)) {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("userId", d.userId());
                m.put("email", d.email());
                directions.add(m);
            }
            envois += envoyer(directions, "Corrections — point du lundi — réseau : " + lots.size() + " lot(s) ouvert(s)",
                    corps, "DIRECTION");
        }
        return envois;
    }

    // ==================== Le rendu ====================

    private int envoyer(List<Map<String, Object>> cibles, String sujet, String corps, String role) {
        int n = 0;
        for (Map<String, Object> c : cibles) {
            String email = c.get("email") == null ? null : String.valueOf(c.get("email"));
            if (email == null || email.isBlank()) {
                continue;
            }
            try {
                publisher.publishEvent(new Event(EventType.PORTEFEUILLE_ALERTE, Map.of(
                        "email", email, "sujet", sujet, "corpsHtml", corps)));
                journal.envoi(JOB, "EMAIL", email, c.get("userId") == null ? null : ((Number) c.get("userId")).longValue(),
                        role, null, sujet, null);
                n++;
            } catch (Exception e) {
                log.warn("[LOT CORRECTIONS] courriel non publie pour {} : {}", email, e.getMessage());
            }
        }
        return n;
    }

    private static String entete(String titre) {
        return "<div style='font-family:Arial,sans-serif;color:#1F2921;font-size:14px'>"
                + "<h2 style='color:#1E3A8A;font-size:18px'>" + titre + "</h2>";
    }

    private String lien(String ecran) {
        String base = urlPlateforme.endsWith("/") ? urlPlateforme : urlPlateforme + "/";
        String url = base + "dashboards/" + ecran;
        return "<p><a href='" + url + "'>Ouvrir l'écran dans digi</a></p>";
    }

    private static final String TD = "<td style='border:1px solid #D1D5DB;padding:4px 8px'>";
    private static final String TH = "<th style='border:1px solid #D1D5DB;padding:4px 8px;background:#F3F4F6;text-align:left'>";

    /** Reste a faire par point de service. {@code signalerLArret} : en rouge quand rien n'a ete valide en sept jours. */
    static String tableauReste(List<Map<String, Object>> reste, boolean signalerLArret) {
        if (reste.isEmpty()) {
            return "";
        }
        StringBuilder s = new StringBuilder("<table style='border-collapse:collapse;font-size:13px'><tr>")
                .append(TH).append("Point de service</th>").append(TH).append("Restantes</th>")
                .append(TH).append("Sur</th>").append(TH).append("Validées en 7 j</th>").append(TH).append("Agents</th></tr>");
        for (Map<String, Object> l : reste) {
            boolean arret = signalerLArret && CorrectionLotService.entier(l.get("validees7j")) == 0;
            s.append("<tr").append(arret ? " style='color:#B3261E'" : "").append(">")
                    .append(TD).append(html(l.get("pointVente"))).append(" (").append(l.get("codePs")).append(")</td>")
                    .append(TD).append(l.get("restantes")).append("</td>")
                    .append(TD).append(l.get("importees")).append("</td>")
                    .append(TD).append(l.get("validees7j")).append("</td>")
                    .append(TD).append(html(l.get("agents"))).append("</td></tr>");
        }
        return s.append("</table>").toString();
    }

    /** Les lots ouverts, du plus ancien au plus recent, avec leur etat. */
    static String tableauLots(List<Map<String, Object>> lots, Map<String, Object> parametres) {
        StringBuilder s = new StringBuilder("<p>Lots ouverts, du plus ancien au plus récent :</p>"
                + "<table style='border-collapse:collapse;font-size:13px'><tr>")
                .append(TH).append("Délégation</th>").append(TH).append("Agence</th>").append(TH).append("Importé par</th>")
                .append(TH).append("Jours</th>").append(TH).append("Terminées</th>").append(TH).append("Sur</th>")
                .append(TH).append("État</th></tr>");
        for (Map<String, Object> l : lots) {
            long importees = CorrectionLotService.entier(l.get("importees")), terminees = CorrectionLotService.entier(l.get("terminees"));
            String etat = CorrectionLotService.etat(CorrectionLotService.entier(l.get("jours")),
                    importees == 0 ? 100 : 100.0 * terminees / importees, 1, parametres);
            String couleur = switch (etat) {
                case "CRITIQUE", "EN_RETARD" -> "#B3261E";
                case "A_SURVEILLER" -> "#B45309";
                default -> "#1F2921";
            };
            s.append("<tr style='color:").append(couleur).append("'>")
                    .append(TD).append(html(l.get("delegation"))).append("</td>")
                    .append(TD).append(html(l.get("agence"))).append("</td>")
                    .append(TD).append(html(l.get("importeParNom"))).append("</td>")
                    .append(TD).append("J+").append(l.get("jours")).append("</td>")
                    .append(TD).append(terminees).append("</td>").append(TD).append(importees).append("</td>")
                    .append(TD).append(libelleEtat(etat)).append("</td></tr>");
        }
        return s.append("</table>").toString();
    }

    static String tableauSansImport(List<Map<String, Object>> agences) {
        if (agences.isEmpty()) {
            return "";
        }
        StringBuilder s = new StringBuilder("<p>Agences sans lot ouvert ni import récent :</p><ul>");
        for (Map<String, Object> a : agences) {
            s.append("<li>").append(html(a.get("agence"))).append(" (").append(html(a.get("delegation"))).append(") — ")
                    .append(a.get("dernierImport") == null ? "aucun import" : "dernier import le " + jour(a.get("dernierImport")))
                    .append("</li>");
        }
        return s.append("</ul>").toString();
    }

    /**
     * Le classement des directeurs d'agence (V239) : les trois premiers, les trois derniers parmi
     * les notes, et ceux qui n'ont rien importe sur la periode. Rien si aucun score n'est calcule.
     */
    static String classementDa(List<Map<String, Object>> lignes) {
        List<Map<String, Object>> notes = new ArrayList<>();
        List<String> sansImport = new ArrayList<>();
        for (Map<String, Object> l : lignes) {
            if (CorrectionLotService.entier(l.get("importees")) == 0) {
                sansImport.add(String.valueOf(l.get("agence")));
            }
            if (l.get("score") != null) {
                notes.add(l);
            }
        }
        if (notes.isEmpty() && sansImport.isEmpty()) {
            return "";
        }
        notes.sort((a, b) -> Double.compare(((Number) b.get("score")).doubleValue(), ((Number) a.get("score")).doubleValue()));
        StringBuilder s = new StringBuilder("<p><b>Directeurs d'agence</b> — score sur 100, en fiches rapportées au stock d'anomalies de l'agence (jamais en lots) :</p>");
        if (!notes.isEmpty()) {
            s.append("<table style='border-collapse:collapse;font-size:13px'><tr>").append(TH).append("</th>")
                    .append(TH).append("Agence</th>").append(TH).append("DA</th>").append(TH).append("Validées / stock</th>")
                    .append(TH).append("Attendent le DA</th>").append(TH).append("Score</th></tr>");
            int n = notes.size();
            for (int i = 0; i < n; i++) {
                boolean tete = i < 3, queue = i >= n - 3 && n > 3;
                if (!tete && !queue) {
                    continue;
                }
                Map<String, Object> l = notes.get(i);
                s.append("<tr style='color:").append(tete ? "#166534" : "#B3261E").append("'>")
                        .append(TD).append(i + 1).append("</td>")
                        .append(TD).append(html(l.get("agence"))).append("</td>")
                        .append(TD).append(html(l.get("daNom"))).append("</td>")
                        .append(TD).append(l.get("validees")).append(" / ").append(l.get("stockReference")).append("</td>")
                        .append(TD).append(l.get("aValider")).append("</td>")
                        .append(TD).append("<b>").append(l.get("score")).append("</b> (").append(l.get("classe")).append(")")
                        .append(Boolean.TRUE.equals(l.get("signalPetitsLots")) ? " · petits lots" : "").append("</td></tr>");
            }
            s.append("</table>");
        }
        if (!sansImport.isEmpty()) {
            s.append("<p>Sans aucun import sur la période : ").append(html(String.join(", ", sansImport))).append(".</p>");
        }
        return s.toString();
    }

    static String libelleEtat(String etat) {
        return switch (etat) {
            case "CRITIQUE" -> "Critique";
            case "EN_RETARD" -> "En retard";
            case "A_SURVEILLER" -> "À surveiller";
            case "TERMINE" -> "Terminé";
            default -> "À l'heure";
        };
    }

    private static String jour(Object date) {
        if (date == null) {
            return "";
        }
        if (date instanceof java.sql.Timestamp t) {
            return t.toLocalDateTime().toLocalDate().format(JOUR);
        }
        String s = String.valueOf(date);
        return s.length() >= 10 ? LocalDate.parse(s.substring(0, 10)).format(JOUR) : s;
    }

    private static String html(Object o) {
        return o == null ? "" : String.valueOf(o).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
