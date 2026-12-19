package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.portefeuille.EcheanceAvenirDto;
import io.digiservices.clients.portefeuille.IndicateursAgenceDto;
import io.digiservices.clients.portefeuille.NouvelImpayeDto;
import io.digiservices.ecreditservice.enumeration.EventType;
import io.digiservices.ecreditservice.event.Event;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository.Destinataire;
import io.digiservices.ecreditservice.notification.NotificationMobile;
import io.digiservices.ecreditservice.notification.NotificationMobile.APublier;
import io.digiservices.ecreditservice.notification.NotificationMobileService;
import io.digiservices.ecreditservice.repository.AlerteJournalRepository;
import io.digiservices.ecreditservice.repository.CautionDigiRepository;
import io.digiservices.ecreditservice.repository.CautionDigiRepository.CautionsClient;
import io.digiservices.ecreditservice.repository.AlerteSyntheseRepository;
import io.digiservices.ecreditservice.service.AlerteSyntheseService.Synthese;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.Locale;
import java.util.Map;

/**
 * Alertes du portefeuille credits SAF (phase 3), par e-mail via Kafka
 * (PORTEFEUILLE_ALERTE -> notificationservice) :
 *
 * <ul>
 *   <li><b>Quotidien 08h20 GMT</b> : digest detaille par agent de credit (son point de
 *       service) — echeances a J+3 pour la relance des clients, et credits venus de
 *       basculer en impaye la veille ; et, les jours ouvres, <b>synthese</b> (sans nom de
 *       client) au DA par point de service et par agent, au DR par agence avec le nom du
 *       DA, et le lundi a la DE par delegation — proposition DSIG du 23/10/2026 ;</li>
 *   <li><b>Hebdomadaire lundi 07h30 GMT</b> : synthese PAR 30/90 par point de service,
 *       aux DA (leur agence) et DR (leur delegation).</li>
 * </ul>
 *
 * <p>Desactive par defaut : PORTEFEUILLE_ALERTES_ACTIVES=true en production.
 * Sans etat : le quotidien couvre une fenetre glissante d'un jour (idempotent par
 * jour), la clot ure SAF fait simplement sauter l'execution (journalisee).</p>
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class PortefeuilleAlerteScheduler {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final int MAX_LIGNES_EMAIL = 60;

    private final EbankingPortefeuilleClient portefeuilleClient;
    private final AlerteDestinatairesRepository destinataires;
    private final ApplicationEventPublisher publisher;
    private final SafJobRetry safJobs;
    private final DonneesSafService donneesSaf;
    private final io.digiservices.ecreditservice.repository.SignalementTelephoneRepository signalementRepository;
    private final SignalementTelephoneNotifier signalementNotifier;
    private final AlerteSyntheseService syntheses;
    private final AlerteSyntheseRepository syntheseRepository;
    private final AlerteJournalRepository journal;
    /** La photo quotidienne du portefeuille a risque : les quatre tranches, et la memoire. */
    private final io.digiservices.ecreditservice.repository.PortefeuilleRisqueRepository risqueRepository;
    private final CautionDigiRepository cautions;
    private final NotificationMobileService notifications;

    @Value("${portefeuille.alertes.actives:false}")
    private boolean actives;

    @Value("${portefeuille.alertes.jours-avant-echeance:3}")
    private int joursAvantEcheance;

    /** Jours ouvres avant de relancer un signalement de numero reste sans prise en charge. */
    @Value("${signalement.telephone.jours.relance:5}")
    private int joursRelanceSignalement;

    /**
     * Au-dela, une promesse echue n'est plus rappelee : sans cette borne, l'agent lirait
     * chaque matin le meme chiffre qui ne descend jamais, et finirait par ne plus le voir.
     */
    @Value("${portefeuille.alertes.promesses.fenetre-jours:30}")
    private int fenetrePromesses;

    // ============== Promesses echues, au telephone de l'agent (V215) ==============

    /**
     * Chaque jour a 08h50 GMT : les promesses dont la date est passee sans reglement constate.
     *
     * <p><b>Apres la photo de 08h40</b>, et c'est tout l'interet de l'heure : le « reglement
     * constate » est lu dans la derniere mesure du credit (V210), que cette photo vient de
     * rafraichir. Lance plus tot, le travail compterait comme impayee une echeance deja
     * reglee la veille.</p>
     *
     * <p>Aucune lecture SAF ici : tout vient de digi. La notification part donc meme un jour
     * ou le VPN bancaire est tombe — c'est la seule alerte du matin dans ce cas.</p>
     */
    @Scheduled(cron = "${portefeuille.alertes.cron-promesses:0 50 8 * * *}", zone = "GMT")
    public void promessesAVerifier() {
        if (!actives) {
            return;
        }
        try {
            int pousses = notifications.annoncerLesPromessesAVerifier(fenetrePromesses);
            log.info("[ALERTES] Promesses a verifier : {} agents notifies", pousses);
        } catch (Exception e) {
            // Rien de vital : l'ecran du portefeuille montre les promesses de toute facon.
            log.warn("[ALERTES] Promesses a verifier en echec : {}", e.getMessage());
        }
    }

    /** Combien de jours avant la date promise l'agent est prevenu (demain compris). */
    @Value("${portefeuille.alertes.promesses.jours-avant-rappel:2}")
    private int joursAvantRappelPromesse;

    /**
     * Chaque jour a 08h55 GMT : rappel des promesses de paiement qui tombent dans les deux
     * jours, une notification par membre, qui ouvre la fiche du credit.
     *
     * <p>Apres les promesses a verifier (08h50) : celles-ci ne regardent que la categorie du
     * jour, et un rappel envoye avant les ferait taire.</p>
     */
    @Scheduled(cron = "${portefeuille.alertes.cron-rappel-promesses:0 55 8 * * *}", zone = "GMT")
    public void rappelDesPromesses() {
        if (!actives) {
            return;
        }
        try {
            int pousses = notifications.rappelerLesPromessesAVenir(joursAvantRappelPromesse);
            log.info("[ALERTES] Rappel des promesses a venir : {} notifications", pousses);
        } catch (Exception e) {
            log.warn("[ALERTES] Rappel des promesses a venir en echec : {}", e.getMessage());
        }
    }

    // ==================== Relance des signalements de numero (V156) ====================

    /**
     * Chaque jour a 07h15 GMT : rappel aux agents de credit et au DA pour les signalements de
     * numero restes sans prise en charge au-dela du delai. Une relance par signalement et par jour.
     */
    // Apres la restauration de la sauvegarde SAF (~07:15) : 08:25 GMT.
    @Scheduled(cron = "0 25 8 * * *", zone = "GMT")
    public void relancerSignalementsTelephone() {
        safJobs.executer("relance des signalements de telephone", this::relancerSignalementsTelephoneInterne);
    }

    void relancerSignalementsTelephoneInterne() {
        if (!actives) {
            return;
        }
        List<io.digiservices.ecreditservice.dto.SignalementTelephoneDto> aRelancer =
                signalementRepository.findARelancer(joursRelanceSignalement);
        if (aRelancer.isEmpty()) {
            log.info("[SIGNALEMENT TEL] aucune relance a envoyer");
            return;
        }
        List<Long> relances = new java.util.ArrayList<>();
        for (var s : aRelancer) {
            try {
                long jours = java.time.temporal.ChronoUnit.DAYS.between(s.getSignaleAt().toLocalDate(), LocalDate.now());
                signalementNotifier.notifierRelance(s, (int) jours);
                relances.add(s.getId());
            } catch (Exception e) {
                log.warn("[SIGNALEMENT TEL] relance impossible pour le signalement {} : {}", s.getId(), e.getMessage());
            }
        }
        signalementRepository.marquerRelances(relances);
        log.info("[SIGNALEMENT TEL] {} relance(s) envoyee(s)", relances.size());
    }

    // ==================== Digest quotidien ====================

    // Apres la restauration de la sauvegarde SAF (~07:15) : 08:20 GMT, rejoue si la base est encore en restauration.
    @Scheduled(cron = "${portefeuille.alertes.cron-quotidien:0 20 8 * * *}", zone = "GMT")
    public void digestQuotidien() {
        safJobs.executer("alertes portefeuille du jour", this::digestQuotidienInterne);
    }

    void digestQuotidienInterne() {
        if (!actives) {
            return;
        }
        long debut = System.currentTimeMillis();
        try {
            List<EcheanceAvenirDto> echeances = portefeuilleClient.getEcheancesAvenir(joursAvantEcheance);
            List<NouvelImpayeDto> impayes = portefeuilleClient.getNouveauxImpayes(1);
            log.info("[ALERTES] Digest quotidien : {} echeances a J+{}, {} nouveaux impayes",
                    echeances.size(), joursAvantEcheance, impayes.size());
            // Les cautions connues de digi, lues une seule fois pour tous les clients du jour.
            Set<String> clients = new LinkedHashSet<>();
            echeances.forEach(e -> ajouter(clients, e.getCodCliente()));
            impayes.forEach(i -> ajouter(clients, i.getCodCliente()));
            Map<String, CautionsClient> cautionsDuJour = lireCautions(clients);
            int envoyes = 0;
            int pousses = 0;
            for (Destinataire d : destinataires.agentsCredit()) {
                boolean concerne = envoyerDigest(d, "Votre point de service", echeances, impayes, cautionsDuJour);
                envoyes += concerne ? 1 : 0;
                // Le telephone recoit le MEME signal que le courriel, mais sans son detail :
                // combien d'echeances, combien d'impayes, et rien d'autre (maquette du 12/11).
                pousses += concerne && annoncerAuTelephone(d, echeances, impayes) ? 1 : 0;
            }
            log.info("[ALERTES] Digest quotidien : {} e-mails publies aux agents, {} notifications mobiles",
                    envoyes, pousses);
            int[] directeurs = envoyerSynthesesDirecteurs(echeances, impayes);
            journal.execution("DIGEST_QUOTIDIEN", "SUCCES", 1, echeances.size(), impayes.size(),
                    envoyes, directeurs[0], directeurs[1], directeurs[2],
                    System.currentTimeMillis() - debut, null);
        } catch (Exception e) {
            // Cloture SAF ou base en restauration : SafJobRetry rejoue la tache un peu plus tard.
            log.warn("[ALERTES] Digest quotidien en echec (SAF indisponible ?) : {}", e.getMessage());
            journal.execution("DIGEST_QUOTIDIEN", "ECHEC", 1, null, null, null, null, null, null,
                    System.currentTimeMillis() - debut, e.getMessage());
            throw new IllegalStateException("Digest quotidien : " + e.getMessage(), e);
        }
    }

    /**
     * Syntheses du matin aux directeurs (jours ouvres seulement) : DA par point de service et par
     * agent ; DR par agence avec le nom du DA ; DE par delegation le lundi. Chaque e-mail ne part
     * que s'il y a au moins un impaye ou une echeance dans le perimetre. Les indicateurs reseau
     * (PAR 30) sont lus une fois pour tous ; leur absence ne bloque pas l'envoi.
     */
    private int[] envoyerSynthesesDirecteurs(List<EcheanceAvenirDto> echeances, List<NouvelImpayeDto> impayes) {
        if (LocalDate.now().getDayOfWeek() == DayOfWeek.SUNDAY) {
            log.info("[ALERTES] Dimanche : pas de synthese aux directeurs");
            return new int[]{0, 0, 0};
        }
        Map<String, IndicateursAgenceDto> indicateurs;
        try {
            indicateurs = portefeuilleClient.getIndicateursReseau().stream()
                    .collect(Collectors.toMap(IndicateursAgenceDto::getCodAgencia, Function.identity(), (a, b) -> a));
        } catch (Exception e) {
            log.warn("[ALERTES] Indicateurs reseau indisponibles pour la synthese, PAR omis : {}", e.getMessage());
            indicateurs = Map.of();
        }
        int da = 0, dr = 0, de = 0;
        for (Destinataire d : destinataires.das()) {
            try {
                Synthese s = syntheses.pourDa("Votre agence", d.codesSaf(), echeances, impayes, indicateurs, joursAvantEcheance);
                if (s != null) {
                    publier(d.email(), s.getSujet(), s.getCorpsHtml());
                    journal.envoi("SYNTHESE_DA", "EMAIL", d.email(), d.userId(), "DA", d.delegationId(),
                            s.getSujet(), s.getLignes() == null ? null : s.getLignes().size());
                    da++;
                }
            } catch (Exception e) {
                log.warn("[ALERTES] Synthese DA impossible pour {} : {}", d.email(), e.getMessage());
            }
        }
        for (Destinataire d : destinataires.drs()) {
            try {
                Synthese s = syntheses.pourGroupes("Votre délégation", d.codesSaf(), false, echeances, impayes, indicateurs, joursAvantEcheance);
                if (s != null) {
                    publier(d.email(), s.getSujet(), s.getCorpsHtml());
                    journal.envoi("SYNTHESE_DR", "EMAIL", d.email(), d.userId(), "DR", d.delegationId(),
                            s.getSujet(), s.getLignes() == null ? null : s.getLignes().size());
                    dr++;
                }
            } catch (Exception e) {
                log.warn("[ALERTES] Synthese DR impossible pour {} : {}", d.email(), e.getMessage());
            }
        }
        if (LocalDate.now().getDayOfWeek() == DayOfWeek.MONDAY) {
            List<String> tous = destinataires.drs().stream().flatMap(x -> x.codesSaf().stream()).distinct().toList();
            Synthese s = syntheses.pourGroupes("Réseau", tous, true, echeances, impayes, indicateurs, joursAvantEcheance);
            if (s != null) {
                for (var m : syntheseRepository.managersDe()) {
                    publier(m.email(), s.getSujet(), s.getCorpsHtml());
                    journal.envoi("SYNTHESE_DE", "EMAIL", m.email(), null, "DE", null,
                            s.getSujet(), s.getLignes() == null ? null : s.getLignes().size());
                    de++;
                }
            }
        }
        log.info("[ALERTES] Syntheses du matin : {} DA, {} DR, {} DE", da, dr, de);
        return new int[]{da, dr, de};
    }

    private static void ajouter(Set<String> clients, String code) {
        if (code != null && !code.isBlank()) {
            clients.add(code.trim());
        }
    }

    /** Les cautions ne doivent jamais faire echouer le digest : sans elles, il part quand meme. */
    private Map<String, CautionsClient> lireCautions(Set<String> clients) {
        try {
            return cautions.parClient(clients);
        } catch (Exception e) {
            log.warn("[ALERTES] Cautions digi indisponibles, digest envoye sans elles : {}", e.getMessage());
            return Map.of();
        }
    }

    /**
     * L'alerte du matin sur le téléphone de l'agent.
     *
     * <p>Le courriel porte la liste nominative ; la notification ne porte que des nombres.
     * Elle s'affiche sur un écran verrouillé, que n'importe qui lit par-dessus l'épaule de
     * l'agent : ni nom de membre, ni montant, ni numéro de crédit. Le détail s'ouvre dans
     * l'application, après déverrouillage — c'est la règle écrite sur la maquette du 12/11.</p>
     *
     * <p>Rendue indépendante du courriel : un agent sans adresse valable doit quand même
     * recevoir son alerte, et l'echec de l'une ne doit pas emporter l'autre.</p>
     */
    private boolean annoncerAuTelephone(Destinataire d, List<EcheanceAvenirDto> echeances,
                                        List<NouvelImpayeDto> impayes) {
        if (d.userId() == null) {
            return false;
        }
        long mesEcheances = echeances.stream().filter(e -> d.codesSaf().contains(e.getCodAgencia())).count();
        long mesImpayes = impayes.stream().filter(i -> d.codesSaf().contains(i.getCodAgencia())).count();
        if (mesEcheances == 0 && mesImpayes == 0) {
            return false;
        }
        StringBuilder corps = new StringBuilder();
        if (mesEcheances > 0) {
            corps.append(mesEcheances).append(mesEcheances > 1 ? " echeances" : " echeance")
                    .append(" dans ").append(joursAvantEcheance).append(" jours");
        }
        if (mesImpayes > 0) {
            if (corps.length() > 0) {
                corps.append(" · ");
            }
            corps.append(mesImpayes).append(mesImpayes > 1 ? " nouveaux impayes" : " nouvel impaye");
        }
        return notifications.publier(APublier.de(d.userId(), NotificationMobile.PORTEFEUILLE,
                "Alertes du jour", corps.toString(), "portefeuille")) != null;
    }

    private boolean envoyerDigest(Destinataire d, String perimetre,
                                  List<EcheanceAvenirDto> echeances, List<NouvelImpayeDto> impayes,
                                  Map<String, CautionsClient> cautionsDuJour) {
        List<EcheanceAvenirDto> mesEcheances = echeances.stream()
                .filter(e -> d.codesSaf().contains(e.getCodAgencia())).toList();
        List<NouvelImpayeDto> mesImpayes = impayes.stream()
                .filter(i -> d.codesSaf().contains(i.getCodAgencia())).toList();
        if (mesEcheances.isEmpty() && mesImpayes.isEmpty()) {
            return false;
        }
        StringBuilder html = new StringBuilder();
        html.append("<div style='font-family:Arial,sans-serif;color:#1F2921'>")
                .append("<h2 style='color:#1E6B4F'>Portefeuille crédits SAF — alertes du ")
                .append(LocalDate.now().format(FMT)).append("</h2>")
                .append("<p>Bonjour ").append(d.nom()).append(",</p>");

        if (!mesImpayes.isEmpty()) {
            html.append("<h3 style='color:#B3261E'>").append(mesImpayes.size())
                    .append(" crédit(s) passé(s) en impayé hier</h3>");
            List<NouvelImpayeDto> lignes = mesImpayes.stream().limit(MAX_LIGNES_EMAIL).toList();
            tableau(html, new String[]{"Point de service", "Client", "Téléphone", "N° crédit", "1re impayée",
                            "CRD (GNF)", "Impayé (GNF)"},
                    lignes.stream().map(i -> new String[]{
                            nvl(i.getDesAgencia()), nvl(i.getNomCliente()) + " (" + nvl(i.getCodCliente()) + ")",
                            telephone(i.getTelPrincipal(), i.getTelSecundario(), i.getTelOtro()),
                            String.valueOf(i.getNumCredito()), date(i.getDatPremiereImpayee()),
                            montant(i.getMonSaldo()), montant(i.getMntImpaye())}).toList(),
                    lignes.stream().map(i -> caution(cautionsDuJour.get(i.getCodCliente()))).toList(),
                    mesImpayes.size());
        }
        if (!mesEcheances.isEmpty()) {
            html.append("<h3 style='color:#1E6B4F'>").append(mesEcheances.size())
                    .append(" échéance(s) à J+").append(joursAvantEcheance)
                    .append(" (à relancer)</h3>");
            List<EcheanceAvenirDto> lignes = mesEcheances.stream().limit(MAX_LIGNES_EMAIL).toList();
            tableau(html, new String[]{"Point de service", "Client", "Téléphone", "N° crédit", "Échéance",
                            "Montant (GNF)"},
                    lignes.stream().map(e -> new String[]{
                            nvl(e.getDesAgencia()), nvl(e.getNomCliente()) + " (" + nvl(e.getCodCliente()) + ")",
                            telephone(e.getTelPrincipal(), e.getTelSecundario(), e.getTelOtro()),
                            String.valueOf(e.getNumCredito()), date(e.getFecCuota()),
                            montant(e.getMonCuota())}).toList(),
                    lignes.stream().map(e -> caution(cautionsDuJour.get(e.getCodCliente()))).toList(),
                    mesEcheances.size());
        }
        html.append("<p style='color:#5C6B60;font-size:12px'>").append(perimetre)
                .append(" — détail complet sur la page Portefeuille crédits SAF de la plateforme.</p></div>");

        String sujet = "Alertes portefeuille — " + LocalDate.now().format(FMT)
                + " (" + mesImpayes.size() + " impayé(s), " + mesEcheances.size() + " échéance(s))";
        publier(d.email(), sujet, html.toString());
        journal.envoi("DIGEST_AGENT", "EMAIL", d.email(), d.userId(), "AGENT_CREDIT", d.delegationId(),
                sujet, mesImpayes.size() + mesEcheances.size());
        return true;
    }

    // ==================== Synthese hebdomadaire PAR ====================

    @Scheduled(cron = "${portefeuille.alertes.cron-hebdo:0 30 8 * * MON}", zone = "GMT")
    public void syntheseHebdomadaire() {
        safJobs.executer("synthese PAR hebdomadaire", this::syntheseHebdomadaireInterne);
    }

    void syntheseHebdomadaireInterne() {
        if (!actives) {
            return;
        }
        try {
            List<IndicateursAgenceDto> reseau = portefeuilleClient.getIndicateursReseau();
            log.info("[ALERTES] Synthese hebdo : {} agences SAF", reseau.size());
            int envoyes = 0;
            for (Destinataire d : destinataires.das()) {
                envoyes += envoyerSynthese(d, "votre agence", reseau) ? 1 : 0;
            }
            for (Destinataire d : destinataires.drs()) {
                envoyes += envoyerSynthese(d, "votre délégation", reseau) ? 1 : 0;
            }
            log.info("[ALERTES] Synthese hebdo : {} e-mails publies", envoyes);
        } catch (Exception e) {
            log.warn("[ALERTES] Synthese hebdo en echec (SAF indisponible ?) : {}", e.getMessage());
            throw new IllegalStateException("Synthese hebdo : " + e.getMessage(), e);
        }
    }

    /**
     * Les quatre tranches de portefeuille a risque et leur evolution sur la semaine, lues dans
     * la photo quotidienne.
     *
     * <p>Pourquoi la photo et non SAF : elle porte deja les quatre tranches par point de service
     * — les indicateurs lus en direct n'en portent que deux — et quatre-vingt-dix jours de
     * memoire, ce qui donne l'evolution sans rien recalculer. Elle ne depend pas non plus de
     * l'ouverture de la production, fermee des 13 h le 31/10 pour la cloture de fin de mois.</p>
     *
     * <p>Rend une chaine vide si aucune photo ne couvre ce perimetre : le courriel part alors
     * comme avant, sans ce bloc, plutot que de ne pas partir.</p>
     */
    private String tranchesEtTendance(java.util.List<String> codes) {
        if (codes == null || codes.isEmpty()) {
            return "";
        }
        var serie = risqueRepository.tendance(codes, 8);
        if (serie.isEmpty()) {
            return "";
        }
        var jour = serie.get(serie.size() - 1);
        // La reference est la photo la plus ancienne de la serie, soit environ une semaine avant
        // — MAIS jamais anterieure au jour ou les quatre tranches ont commence a etre
        // photographiees : la photo du 29/10/2026 porte les tranches 60 et 120 a zero, et la
        // prendre pour reference annoncerait une hausse de six points qui n'a jamais eu lieu.
        var comparables = serie.stream()
                .filter(j -> !j.date().isBefore(io.digiservices.ecreditservice.repository
                        .PortefeuilleRisqueRepository.TRANCHES_COMPLETES_DEPUIS))
                .toList();
        var reference = comparables.size() > 1 ? comparables.get(0) : null;
        StringBuilder h = new StringBuilder();
        h.append("<h3 style='color:#1E6B4F;font-size:14px;margin:14px 0 4px'>")
                .append("Portefeuille à risque par tranche</h3>")
                .append("<table style='border-collapse:collapse;font-size:13px'><tr>");
        for (String e : new String[]{"Tranche", "Encours (GNF)", "Taux", "Sur la semaine"}) {
            h.append("<th style='border:1px solid #D8DED8;padding:4px 8px;background:#EAF2ED;")
                    .append("text-align:left'>").append(e).append("</th>");
        }
        h.append("</tr>");
        h.append(ligneTranche("30 jours", jour.par30(), jour.encours(),
                reference == null ? null : reference.par30(),
                reference == null ? null : reference.encours()));
        h.append(ligneTranche("60 jours", jour.par60(), jour.encours(),
                reference == null ? null : reference.par60(),
                reference == null ? null : reference.encours()));
        h.append(ligneTranche("90 jours", jour.par90(), jour.encours(),
                reference == null ? null : reference.par90(),
                reference == null ? null : reference.encours()));
        h.append(ligneTranche("120 jours", jour.par120(), jour.encours(),
                reference == null ? null : reference.par120(),
                reference == null ? null : reference.encours()));
        h.append("</table>")
                .append("<p style='color:#5C6B60;font-size:11px;margin:4px 0 0'>Portefeuille au ")
                .append(jour.date().format(FMT));
        if (reference != null) {
            h.append(", comparé au ").append(reference.date().format(FMT));
        }
        h.append(".</p>");
        return h.toString();
    }

    private static String ligneTranche(String libelle, BigDecimal tranche, BigDecimal encours,
                                       BigDecimal trancheAvant, BigDecimal encoursAvant) {
        String taux = pourcent(tranche, encours);
        String evolution = "—";
        String couleur = "#5C6B60";
        if (trancheAvant != null && encoursAvant != null
                && encoursAvant.compareTo(BigDecimal.ZERO) > 0
                && encours != null && encours.compareTo(BigDecimal.ZERO) > 0) {
            BigDecimal maintenant = tranche == null ? BigDecimal.ZERO : tranche;
            BigDecimal avant = trancheAvant;
            BigDecimal tauxMaintenant = maintenant.multiply(BigDecimal.valueOf(100))
                    .divide(encours, 2, java.math.RoundingMode.HALF_UP);
            BigDecimal tauxAvant = avant.multiply(BigDecimal.valueOf(100))
                    .divide(encoursAvant, 2, java.math.RoundingMode.HALF_UP);
            BigDecimal ecart = tauxMaintenant.subtract(tauxAvant);
            if (ecart.compareTo(BigDecimal.ZERO) == 0) {
                evolution = "inchangé";
            } else {
                boolean hausse = ecart.compareTo(BigDecimal.ZERO) > 0;
                // Un portefeuille a risque qui monte est une mauvaise nouvelle, quel que soit le signe.
                couleur = hausse ? "#B3261E" : "#1E6B4F";
                evolution = (hausse ? "+" : "") + ecart.toPlainString() + " pt";
            }
        }
        return "<tr><td style='border:1px solid #D8DED8;padding:4px 8px'>" + libelle + "</td>"
                + "<td style='border:1px solid #D8DED8;padding:4px 8px'>" + montant(tranche) + "</td>"
                + "<td style='border:1px solid #D8DED8;padding:4px 8px;font-weight:bold'>" + taux + "</td>"
                + "<td style='border:1px solid #D8DED8;padding:4px 8px;color:" + couleur + "'>"
                + evolution + "</td></tr>";
    }

    private boolean envoyerSynthese(Destinataire d, String perimetre, List<IndicateursAgenceDto> reseau) {
        List<IndicateursAgenceDto> lignes = reseau.stream()
                .filter(a -> d.codesSaf().contains(a.getCodAgencia())).toList();
        if (lignes.isEmpty()) {
            return false;
        }
        BigDecimal encours = somme(lignes, IndicateursAgenceDto::getEncoursTotal);
        BigDecimal par30 = somme(lignes, IndicateursAgenceDto::getEncoursPar30);
        BigDecimal par90 = somme(lignes, IndicateursAgenceDto::getEncoursPar90);

        StringBuilder html = new StringBuilder();
        html.append("<div style='font-family:Arial,sans-serif;color:#1F2921'>")
                .append("<h2 style='color:#1E6B4F'>Synthèse hebdomadaire du portefeuille — ")
                .append(LocalDate.now().format(FMT)).append("</h2>")
                .append("<p>Bonjour ").append(d.nom()).append(", voici la situation de ").append(perimetre).append(" :</p>")
                .append("<p><b>Encours : ").append(montant(encours)).append(" GNF</b> — PAR 30 : <b>")
                .append(pourcent(par30, encours)).append("</b> — PAR 90 : <b>")
                .append(pourcent(par90, encours)).append("</b></p>");
        tableau(html, new String[]{"Point de service", "Crédits", "Encours (GNF)", "En retard", "Impayés (GNF)", "PAR 30", "PAR 90"},
                lignes.stream().map(a -> new String[]{
                        nvl(a.getDesAgencia()) + " (" + a.getCodAgencia() + ")",
                        String.valueOf(a.getNbCredits()), montant(a.getEncoursTotal()),
                        String.valueOf(a.getNbEnRetard()), montant(a.getMntImpaye()),
                        pourcent(a.getEncoursPar30(), a.getEncoursTotal()),
                        pourcent(a.getEncoursPar90(), a.getEncoursTotal())}).toList(),
                lignes.size());
        html.append(tranchesEtTendance(d.codesSaf()));
        html.append("<p style='color:#5C6B60;font-size:12px'>Seuils d'attention usuels : PAR 30 &gt; 5 %, PAR 90 &gt; 3 %."
                + " Détail sur les pages Portefeuille crédits SAF et Portefeuille à risque.</p></div>");

        publier(d.email(), "Synthèse PAR hebdomadaire — " + LocalDate.now().format(FMT), html.toString());
        return true;
    }

    // ==================== Helpers ====================

    private void publier(String email, String sujet, String corpsHtml) {
        corpsHtml = donneesSaf.annoter(corpsHtml);
        publisher.publishEvent(new Event(EventType.PORTEFEUILLE_ALERTE,
                Map.of("email", email, "sujet", sujet, "corpsHtml", corpsHtml)));
    }

    /**
     * Le premier des trois numeros SAF qui soit renseigne, groupe par trois chiffres pour etre
     * lisible et composable depuis un telephone. Vide si la fiche client n'en porte aucun : une
     * case vide se voit, une fausse mise en forme non.
     */
    static String telephone(String principal, String secondaire, String autre) {
        for (String t : new String[]{principal, secondaire, autre}) {
            if (t != null && !t.isBlank()) {
                String chiffres = t.replaceAll("[^0-9]", "");
                // Les cautions sont souvent saisies avec l'indicatif (+224 62 ...) : on le retire
                // pour afficher le numero comme on le compose en Guinee.
                if (chiffres.length() == 12 && chiffres.startsWith("224")) {
                    chiffres = chiffres.substring(3);
                }
                if (chiffres.length() == 9) {
                    return chiffres.substring(0, 3) + " " + chiffres.substring(3, 5) + " "
                            + chiffres.substring(5, 7) + " " + chiffres.substring(7);
                }
                return t.trim();
            }
        }
        return "—";
    }

    /**
     * Texte de la ligne « caution » placee sous un credit, ou null quand il n'y a rien a dire.
     * Digi ne connait la caution que des credits montes sur la plateforme, et seulement quand le
     * client n'a qu'un dossier valide : sinon on sait qu'il existe des cautions, pas lesquelles.
     */
    static String caution(CautionsClient c) {
        if (c == null) {
            return null;
        }
        if (c.ambigu()) {
            return "Caution : plusieurs dossiers dans digi pour ce client, voir la plateforme";
        }
        if (c.cautions().isEmpty()) {
            return null;
        }
        StringBuilder b = new StringBuilder("Caution : ");
        for (int i = 0; i < c.cautions().size() && i < 2; i++) {
            CautionDigiRepository.Caution p = c.cautions().get(i);
            if (i > 0) {
                b.append(" ; ");
            }
            b.append(p.nomComplet());
            String tel = telephone(p.telephone(), null, null);
            if (!"\u2014".equals(tel)) {
                b.append(" \u2014 ").append(tel);
            }
        }
        if (c.cautions().size() > 2) {
            b.append(" ; ").append(c.cautions().size() - 2).append(" autre(s)");
        }
        b.append(" \u2014 dossier digi n\u00b0 ").append(c.demandeId());
        if (c.dateDossier() != null) {
            b.append(" du ").append(date(c.dateDossier()));
        }
        return b.toString();
    }

    private static void tableau(StringBuilder html, String[] entetes, List<String[]> lignes, int total) {
        tableau(html, entetes, lignes, null, total);
    }

    /** {@code cautions} porte, pour chaque ligne, la caution a afficher dessous, ou null. */
    private static void tableau(StringBuilder html, String[] entetes, List<String[]> lignes,
                                List<String> cautions, int total) {
        html.append("<table style='border-collapse:collapse;font-size:13px'>").append("<tr>");
        for (String e : entetes) {
            html.append("<th style='border:1px solid #D8DED8;padding:4px 8px;background:#EAF2ED;text-align:left'>")
                    .append(e).append("</th>");
        }
        html.append("</tr>");
        for (int l = 0; l < lignes.size(); l++) {
            html.append("<tr>");
            for (String c : lignes.get(l)) {
                html.append("<td style='border:1px solid #D8DED8;padding:4px 8px'>").append(c).append("</td>");
            }
            html.append("</tr>");
            String texteCaution = cautions == null || l >= cautions.size() ? null : cautions.get(l);
            if (texteCaution != null) {
                html.append("<tr><td colspan='").append(entetes.length)
                        .append("' style='border:1px solid #D8DED8;padding:3px 8px;background:#F6F0DE;")
                        .append("color:#8A6D20;font-size:12px'>").append(texteCaution).append("</td></tr>");
            }
        }
        html.append("</table>");
        if (total > lignes.size()) {
            html.append("<p style='font-size:12px;color:#5C6B60'>… et ").append(total - lignes.size())
                    .append(" autre(s) — voir la plateforme.</p>");
        }
    }

    private static BigDecimal somme(List<IndicateursAgenceDto> lignes,
                                    java.util.function.Function<IndicateursAgenceDto, BigDecimal> champ) {
        return lignes.stream().map(champ).filter(java.util.Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static String montant(BigDecimal valeur) {
        if (valeur == null) return "0";
        return NumberFormat.getIntegerInstance(Locale.FRANCE).format(valeur.longValue());
    }

    private static String pourcent(BigDecimal part, BigDecimal total) {
        if (part == null || total == null || total.signum() == 0) return "0,0 %";
        return String.format(Locale.FRANCE, "%.1f %%", part.doubleValue() * 100 / total.doubleValue());
    }

    private static String date(LocalDate d) {
        return d != null ? d.format(FMT) : "";
    }

    private static String nvl(String s) {
        return s != null ? s : "";
    }
}
