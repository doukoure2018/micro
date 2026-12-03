package io.digiservices.ecreditservice.service;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.PointJour;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationCompteDto;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationCoupleDto;
import io.digiservices.ecreditservice.dto.PhotoEcartDtos.VariationsDto;
import io.digiservices.ecreditservice.enumeration.EventType;
import io.digiservices.ecreditservice.event.Event;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository.Destinataire;
import io.digiservices.ecreditservice.repository.AlerteJournalRepository;
import io.digiservices.ecreditservice.repository.PhotoEcartRepository;
import io.digiservices.ecreditservice.repository.SuiviVariationRepository;
import io.digiservices.ecreditservice.repository.SuiviVariationRepository.BilanSemaine;
import io.digiservices.ecreditservice.service.PerimetreSafService.Perimetre;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static io.digiservices.ecreditservice.dto.PhotoEcartDtos.MODULES;

/**
 * Le courriel des variations d'ecarts (proposition du 29/11/2026, lots 2 et 3).
 *
 * <p><b>Chaque matin</b>, une fois la photo du jour recue, un etat de ce qui a bouge depuis la
 * photo precedente : les directions recoivent le reseau, chaque DA, RA ou DR son seul perimetre.
 * <b>Chaque lundi</b>, en plus, l'etat de la semaine : la photo du jour face a celle d'il y a sept
 * jours, combien de jours chaque couple a bouge, et ce que le suivi de correction en a fait.</p>
 *
 * <p>Trois regles, arbitrees le 29/11 :</p>
 * <ul>
 *   <li><b>pas de courriel sans photo</b> : la tache repasse toutes les quinze minutes de 8 h 30 a
 *       11 h 45 GMT ; passe 9 h 30 sans photo, seule la DSIG est prevenue, et le courriel part
 *       encore de lui-meme si la photo arrive avant midi. Un courriel vide au
 *       Directeur general dirait « rien n'a bouge », ce qui serait faux ;</li>
 *   <li><b>un jour sans variation</b> fait quand meme un courriel court, pour que l'absence de
 *       courriel n'ait qu'un sens : la photo manque ;</li>
 *   <li><b>aucun numero de compte client</b> : le courriel s'arrete au point de service et au
 *       compte comptable ; le detail reste dans l'ecran et l'export, derriere l'authentification.</li>
 * </ul>
 *
 * <p>Les chiffres viennent du meme calcul que l'onglet Variations
 * ({@link PhotoEcartService#variationsPour}) : le courriel et l'ecran ne peuvent pas diverger.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class VariationCourrielService {

    /** La rubrique qui designe les destinataires « reseau » (V226). */
    public static final String RUBRIQUE = "COURRIEL_VARIATIONS";

    static final String JOB_JOUR = "VARIATIONS_QUOTIDIEN";
    static final String JOB_SEMAINE = "VARIATIONS_HEBDO";
    static final String JOB_SANS_PHOTO = "VARIATIONS_SANS_PHOTO";

    /** Combien de couples un courriel de direction detaille ; les autres sont comptes et renvoyes a l'ecran. */
    static final int COUPLES_RESEAU = 25;
    /** Un DA ou un RA voit tout son perimetre ; ce plafond ne protege que d'un cas aberrant. */
    static final int COUPLES_PERIMETRE = 100;
    static final int COMPTES_MAX = 10;

    private static final DateTimeFormatter JJ = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter JJ_HEURE = DateTimeFormatter.ofPattern("dd/MM HH:mm");
    private static final DateTimeFormatter LONG = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH);
    private static final Map<String, String> LIBELLES = Map.of(
            "COMPTES", "Comptes clients", "CREDITS", "Crédits", "DAT", "Dépôts à terme");
    private static final Map<String, String> ETATS_SUIVI = Map.of(
            "A_INSTRUIRE", "à instruire", "EXPLIQUEE", "expliquée", "CORRIGEE_SAF", "corrigée dans SAF",
            "CONFIRMEE", "confirmée", "STRUCTUREL", "structurel");

    private final PhotoEcartService photos;
    private final PhotoEcartRepository repository;
    private final SuiviVariationRepository suivis;
    private final AlerteDestinatairesRepository destinataires;
    private final AlerteJournalRepository journal;
    private final ApplicationEventPublisher publisher;
    private final HabilitationService habilitations;
    private final PerimetreSafService perimetres;
    private final UserClient userClient;
    private final SlackNotifier slack;

    @Value("${variations.courriel.actif:true}")
    private boolean actif;

    /** DA, RA et DR sur leur perimetre : eteint pendant les trois matins d'essai a la DSIG seule. */
    @Value("${variations.courriel.reseau:false}")
    private boolean versLeReseau;

    @Value("${variations.courriel.debut:08:30}")
    private String debut;

    @Value("${variations.courriel.limite:09:30}")
    private String limite;

    @Value("${ui.app.url:https://digi-creditrural-io.com}")
    private String urlPlateforme;

    // ==================== La tache ====================

    /**
     * Toutes les quinze minutes de 8 h a 11 h 45 GMT. Avant {@code debut}, rien ; ensuite, le
     * courriel part des que les trois photos du jour sont la, ou a {@code limite} avec celles qui
     * sont arrivees ; sans aucune photo a {@code limite}, la DSIG seule est prevenue, et le
     * courriel part encore de lui-meme si la photo arrive avant midi (decision du 30/11/2026 :
     * la copie SAF du matin et le reseau du poste DSIG ne sont pas toujours la a 9 h 30).
     */
    @Scheduled(cron = "${variations.courriel.cron:0 0/15 8-11 * * *}", zone = "GMT")
    public void tache() {
        if (!actif) {
            return;
        }
        LocalTime maintenant = LocalTime.now(ZoneOffset.UTC);
        if (maintenant.isBefore(LocalTime.parse(debut))) {
            return;
        }
        LocalDate aujourdhui = LocalDate.now(ZoneOffset.UTC);
        OffsetDateTime minuit = aujourdhui.atStartOfDay().atOffset(ZoneOffset.UTC);
        boolean limitePassee = !maintenant.isBefore(LocalTime.parse(limite));
        try {
            if (!journal.dejaExecute(JOB_JOUR, "SUCCES", minuit)) {
                List<String> presents = modulesPhotographies(aujourdhui);
                if (presents.isEmpty()) {
                    if (limitePassee && !journal.dejaExecute(JOB_SANS_PHOTO, "SUCCES", minuit)) {
                        prevenirSansPhoto(aujourdhui);
                    }
                    return;
                }
                if (presents.size() < MODULES.size() && !limitePassee) {
                    return;   // les autres modules arrivent : on attend le prochain passage
                }
                envoyer(Type.JOUR, aujourdhui, cibles(), false);
            }
            if (aujourdhui.getDayOfWeek() == DayOfWeek.MONDAY
                    && journal.dejaExecute(JOB_JOUR, "SUCCES", minuit)
                    && !journal.dejaExecute(JOB_SEMAINE, "SUCCES", minuit)) {
                envoyer(Type.SEMAINE, aujourdhui, cibles(), false);
            }
        } catch (Exception e) {
            log.warn("[COURRIEL VARIATIONS] Passage en echec : {}", e.getMessage(), e);
            journal.execution(JOB_JOUR, "ECHEC", 1, null, null, null, null, null, null, null, e.getMessage());
        }
    }

    public enum Type { JOUR, SEMAINE }

    /** Le courriel au seul demandeur, sur son perimetre, sur la photo la plus recente. */
    public String essai(String uuid, Type type) {
        habilitations.exigerUneDe(uuid, HabilitationService.SUIVI_ECARTS, RUBRIQUE);
        User user = userClient.getUserByUuid(uuid);
        if (user == null || user.getEmail() == null || user.getEmail().isBlank()) {
            throw new ApiException("Utilisateur non identifie ou sans adresse de courriel");
        }
        List<String> codes;
        String libelle;
        try {
            Perimetre p = perimetres.perimetreDe(uuid);
            codes = p.toutReseau() ? null : List.copyOf(p.codes());
            libelle = p.toutReseau() ? "Réseau" : "Votre périmètre";
        } catch (ApiException e) {
            codes = null;
            libelle = "Réseau";
        }
        LocalDate jour = dernierJour();
        Cible moi = new Cible(new Destinataire(user.getEmail(), (nvl(user.getFirstName()) + " " + nvl(user.getLastName())).trim(),
                List.of(), user.getUserId(), null), codes, libelle, "ESSAI");
        envoyer(type, jour, List.of(moi), true);
        return "Courriel " + (type == Type.SEMAINE ? "de la semaine" : "du jour") + " envoyé à " + user.getEmail();
    }

    /** Le courriel d'un jour, renvoye a tous ses destinataires (envoi du matin en echec). */
    public String renvoyer(String uuid, Type type, LocalDate jour) {
        habilitations.exiger(uuid, HabilitationService.SUIVI_ECARTS);
        LocalDate j = jour == null ? dernierJour() : jour;
        int n = envoyer(type, j, cibles(), false);
        log.info("[COURRIEL VARIATIONS] Renvoi {} du {} demande par {} : {} courriel(s)", type, j, uuid, n);
        return n + " destinataire(s) ont reçu le courriel du " + j.format(JJ);
    }

    private LocalDate dernierJour() {
        PointJour p = repository.photo("COMPTES", null);
        if (p == null) {
            throw new ApiException("Aucune photo enregistree : rien a envoyer");
        }
        return p.jour();
    }

    private List<String> modulesPhotographies(LocalDate jour) {
        List<String> presents = new ArrayList<>();
        for (String m : MODULES) {
            if (repository.photo(m, jour) != null) {
                presents.add(m);
            }
        }
        return presents;
    }

    private void prevenirSansPhoto(LocalDate jour) {
        String sujet = "Variations des écarts : photo du " + jour.format(JJ) + " non reçue";
        String corps = "<div style='font-family:Arial,sans-serif;font-size:14px'><p>Aucune photo des écarts n'est arrivée "
                + "sur digi à " + limite + " GMT. Le courriel des variations n'est <b>pas</b> parti aux directions.</p>"
                + "<p>À vérifier sur le poste DSIG : <code>etat/journal_photo.log</code> de l'outil de rapprochement, "
                + "et la date de la copie SAF restaurée ce matin. Une fois la photo envoyée, le bouton « renvoyer » "
                + "de l'onglet Variations fait partir le courriel du jour.</p></div>";
        int n = 0;
        for (Destinataire d : destinataires.serviceDsig()) {
            publier(d.email(), sujet, corps);
            journal.envoi(JOB_SANS_PHOTO, "EMAIL", d.email(), d.userId(), "DSIG", null, sujet, 0);
            n++;
        }
        if (slack.estConfigure()) {
            slack.envoyer(sujet, "Aucune photo des écarts reçue à " + limite + " GMT : courriel des variations retenu. "
                    + "Voir `etat/journal_photo.log` sur le poste DSIG.");
        }
        journal.execution(JOB_SANS_PHOTO, "SUCCES", 1, null, null, null, null, null, null, null,
                "photo du " + jour + " absente, " + n + " compte(s) DSIG prevenu(s)");
        log.warn("[COURRIEL VARIATIONS] Photo du {} absente a {} : DSIG prevenue ({} compte(s))", jour, limite, n);
    }

    // ==================== Les destinataires ====================

    /** Un destinataire et ce qu'il voit : {@code codes} nul = le reseau. */
    record Cible(Destinataire d, List<String> codes, String libelle, String role) {
    }

    /**
     * Les directions par la rubrique (le reseau) ; puis, si le reglage est ouvert, chaque DA, RA
     * et DR sur son perimetre. Une adresse ne recoit qu'un courriel : la premiere vue l'emporte,
     * donc la vue reseau quand quelqu'un est a la fois direction et directeur. Les agents de
     * credit et d'accueil sans fonction de direction sont retires en dernier (DSIG, 30/11/2026).
     */
    List<Cible> cibles() {
        Map<String, Cible> parAdresse = new LinkedHashMap<>();
        for (Destinataire d : destinataires.porteursParRoleOuDepartement(RUBRIQUE)) {
            parAdresse.putIfAbsent(cle(d.email()), new Cible(d, null, "Réseau", "DIRECTION"));
        }
        if (versLeReseau) {
            for (Destinataire d : destinataires.drs()) {
                parAdresse.putIfAbsent(cle(d.email()), new Cible(d, d.codesSaf(), "Votre délégation", "DR"));
            }
            for (Destinataire d : destinataires.das()) {
                parAdresse.putIfAbsent(cle(d.email()), new Cible(d, d.codesSaf(), "Votre agence", "DA"));
            }
            for (Destinataire d : destinataires.ras()) {
                parAdresse.putIfAbsent(cle(d.email()), new Cible(d, d.codesSaf(), "Votre agence", "RA"));
            }
        }
        Set<Long> agents = destinataires.agentsSansFonctionDeDirection();
        parAdresse.values().removeIf(c -> c.d().userId() != null && agents.contains(c.d().userId()));
        return new ArrayList<>(parAdresse.values());
    }

    private static String cle(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    // ==================== L'envoi ====================

    /** Calcule une fois par perimetre, envoie un courriel par cible, journalise. Rend le nombre d'envois. */
    int envoyer(Type type, LocalDate jour, List<Cible> cibles, boolean essai) {
        long t0 = System.currentTimeMillis();
        String job = type == Type.SEMAINE ? JOB_SEMAINE : JOB_JOUR;
        Map<String, Etat> parPerimetre = new HashMap<>();
        int envoyes = 0;
        for (Cible c : cibles) {
            String clePerimetre = c.codes() == null ? "*" : String.join(",", new TreeSet<>(c.codes()));
            Etat etat = parPerimetre.computeIfAbsent(clePerimetre, k -> calculer(type, jour, c.codes()));
            boolean reseau = c.codes() == null;
            String corps = type == Type.SEMAINE
                    ? corpsSemaine(etat, c.libelle(), reseau, urlPlateforme, essai)
                    : corpsJour(etat, c.libelle(), reseau, urlPlateforme, essai);
            String sujet = (essai ? "[ESSAI] " : "") + sujet(type, etat, c.libelle());
            publier(c.d().email(), sujet, corps);
            if (!essai) {
                journal.envoi(job, "EMAIL", c.d().email(), c.d().userId(), c.role(), c.d().delegationId(), sujet,
                        etat.nbCouples());
            }
            envoyes++;
        }
        if (!essai) {
            journal.execution(job, "SUCCES", 1, null, null, null, null, null, null, System.currentTimeMillis() - t0,
                    jour + " : " + envoyes + " destinataire(s)" + (versLeReseau ? "" : " (DA/RA/DR non ouverts)"));
            log.info("[COURRIEL VARIATIONS] {} du {} : {} courriel(s)", type, jour, envoyes);
        }
        return envoyes;
    }

    private void publier(String email, String sujet, String corps) {
        publisher.publishEvent(new Event(EventType.PORTEFEUILLE_ALERTE, Map.of(
                "email", email, "sujet", sujet, "corpsHtml", corps)));
    }

    // ==================== Le calcul ====================

    /** Ce qu'un courriel dit d'un module. {@code variations} nul = pas de photo ce jour pour ce module. */
    record Section(String module, VariationsDto variations, Map<String, Integer> joursDeMouvement,
                   BilanSemaine bilan, List<PointJour> serie, List<LocalDate> joursSansPhoto) {
    }

    /** Ce qu'un courriel dit en tout : le jour et ses trois modules. */
    record Etat(Type type, LocalDate jour, List<Section> sections) {
        int nbCouples() {
            int n = 0;
            for (Section s : sections) {
                n += s.variations() == null ? 0 : s.variations().nbCouples();
            }
            return n;
        }
    }

    Etat calculer(Type type, LocalDate jour, List<String> codes) {
        List<Section> sections = new ArrayList<>();
        for (String m : MODULES) {
            PointJour photo = type == Type.SEMAINE ? repository.photoAuPlusTard(m, jour) : repository.photo(m, jour);
            if (photo == null) {
                sections.add(new Section(m, null, Map.of(), null, List.of(), List.of()));
                continue;
            }
            if (type == Type.JOUR) {
                sections.add(new Section(m, photos.variationsPour(m, photo.jour(), null, null, codes),
                        Map.of(), null, List.of(), List.of()));
                continue;
            }
            PointJour ref = repository.photoAuPlusTard(m, photo.jour().minusDays(7));
            if (ref == null) {
                sections.add(new Section(m, photos.variationsPour(m, photo.jour(), null, null, codes),
                        Map.of(), null, List.of(), List.of()));
                continue;
            }
            VariationsDto v = photos.variationsPour(m, photo.jour(), ref.jour(), null, codes);
            List<PointJour> serie = repository.photosEntre(m, ref.jour(), photo.jour());
            Set<LocalDate> connus = new LinkedHashSet<>();
            serie.forEach(p -> connus.add(p.jour()));
            List<LocalDate> manquants = new ArrayList<>();
            for (LocalDate d = ref.jour().plusDays(1); !d.isAfter(photo.jour()); d = d.plusDays(1)) {
                if (!connus.contains(d)) {
                    manquants.add(d);
                }
            }
            sections.add(new Section(m, v,
                    repository.joursDeMouvement(m, ref.jour(), photo.jour(), v.seuil()),
                    suivis.bilanSemaine(m, ref.jour().plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC),
                            photo.jour().plusDays(1).atStartOfDay().atOffset(ZoneOffset.UTC), codes),
                    serie, manquants));
        }
        return new Etat(type, jour, sections);
    }

    // ==================== La composition (pure, testee) ====================

    static String sujet(Type type, Etat etat, String libelle) {
        BigDecimal creuse = BigDecimal.ZERO;
        BigDecimal resorbe = BigDecimal.ZERO;
        for (Section s : etat.sections()) {
            if (s.variations() != null && s.variations().reference() != null) {
                creuse = creuse.add(nvl(s.variations().sommeAggravations()));
                resorbe = resorbe.add(nvl(s.variations().sommeResolutions()));
            }
        }
        String quand = type == Type.SEMAINE
                ? "semaine au " + etat.jour().format(JJ)
                : etat.jour().format(JJ);
        return "Variations des écarts — " + quand + " — " + libelle + " : " + etat.nbCouples()
                + " variation(s), " + millions(creuse) + " creusés, " + millions(resorbe) + " résorbés";
    }

    static String corpsJour(Etat etat, String libelle, boolean reseau, String url, boolean essai) {
        StringBuilder h = ouvrir("Variations des écarts du " + etat.jour().format(LONG),
                libelle + " · ce qui a bougé depuis la photo précédente", essai);
        for (Section s : etat.sections()) {
            h.append(titre(LIBELLES.get(s.module())));
            VariationsDto v = s.variations();
            if (v == null || v.photo() == null) {
                h.append(note("Pas de photo ce matin pour ce module : rien n'est comparé."));
                continue;
            }
            if (v.reference() == null) {
                h.append(note("Une seule photo enregistrée : rien à comparer encore."));
                continue;
            }
            h.append(avertissements(v));
            h.append(note("Du " + v.reference().jour().format(JJ) + " au " + v.photo().jour().format(JJ)
                    + fenetreDonnees(v) + " · " + v.pointsCompares() + " point(s) de service comparé(s)."));
            corpsVariations(h, v, Map.of(), reseau);
            h.append(lien(url, s.module(), v, "Ouvrir ces variations dans digi"));
        }
        h.append(pied(url, false));
        return h.append("</div>").toString();
    }

    static String corpsSemaine(Etat etat, String libelle, boolean reseau, String url, boolean essai) {
        StringBuilder h = ouvrir("Variations des écarts — état de la semaine",
                libelle + " · photo du " + etat.jour().format(JJ) + " face à celle d'il y a sept jours", essai);
        for (Section s : etat.sections()) {
            h.append(titre(LIBELLES.get(s.module())));
            VariationsDto v = s.variations();
            if (v == null || v.photo() == null) {
                h.append(note("Aucune photo pour ce module."));
                continue;
            }
            if (!v.photo().jour().equals(etat.jour())) {
                h.append(encadre("Pas de photo le " + etat.jour().format(JJ) + " : la dernière photo, du "
                        + v.photo().jour().format(JJ) + ", sert pour ce module."));
            }
            if (v.reference() == null) {
                h.append(note("Pas de photo sept jours plus tôt : rien à comparer encore."));
                continue;
            }
            h.append(avertissements(v));
            h.append(note("Du " + v.reference().jour().format(JJ) + " au " + v.photo().jour().format(JJ)
                    + " · " + v.pointsCompares() + " point(s) de service comparé(s)."));

            // L'ecart du reseau jour par jour : sept valeurs, la tendance d'un coup d'oeil.
            if (s.serie().size() > 1) {
                h.append("<table style='border-collapse:collapse;font-size:12px;margin:6px 0'><tr>");
                for (PointJour p : s.serie()) {
                    h.append(th(p.jour().format(DateTimeFormatter.ofPattern("EEE dd/MM", Locale.FRENCH))));
                }
                h.append("</tr><tr>");
                for (PointJour p : s.serie()) {
                    h.append(td(millions(p.ecartTotal()) + (p.complete() ? "" : " *"), true));
                }
                h.append("</tr></table>");
                h.append(note("Écart total du réseau à chaque photo" + (reseau ? "" : " (tout le réseau, pas seulement votre périmètre)")
                        + ". * = photo incomplète."));
            }
            if (!s.joursSansPhoto().isEmpty()) {
                List<String> jours = new ArrayList<>();
                s.joursSansPhoto().forEach(d -> jours.add(d.format(JJ)));
                h.append(note("Jour(s) sans photo dans la période : " + String.join(", ", jours) + "."));
            }
            corpsVariations(h, v, s.joursDeMouvement(), reseau);

            BilanSemaine b = s.bilan();
            if (b != null) {
                h.append("<p style='margin:8px 0 2px;font-weight:bold;font-size:13px'>Ce qui a été fait</p>")
                        .append(ouvrirTable())
                        .append(ligneChiffre("Fiches de suivi ouvertes", b.ouvertes()))
                        .append(ligneChiffre("Passées « corrigée dans SAF »", b.corrigeesSaf()))
                        .append(ligneChiffre("Confirmées par la photo du lendemain", b.confirmees()))
                        .append(ligneChiffre("Fiches vivantes sans mouvement depuis plus de 7 jours", b.enSouffrance()))
                        .append("</table>");
            }
            h.append(lien(url, s.module(), v, "Ouvrir la semaine dans digi"));
        }
        h.append(pied(url, true));
        return h.append("</div>").toString();
    }

    /** Les quatre chiffres, les comptes comptables, puis les couples : commun au jour et a la semaine. */
    private static void corpsVariations(StringBuilder h, VariationsDto v, Map<String, Integer> joursDeMouvement,
                                        boolean reseau) {
        h.append(ouvrirTable())
                .append(ligneChiffre("Couples (point de service × compte) qui ont bougé", v.nbCouples()))
                .append(ligneMontant("Écarts qui se sont creusés", v.sommeAggravations()))
                .append(ligneMontant("Écarts qui se sont résorbés", v.sommeResolutions()))
                .append(ligneChiffre("Points de service exclus de la comparaison", v.pointsExclus() == null ? 0 : v.pointsExclus().size()))
                .append("</table>");
        if (v.nbCouples() == 0) {
            h.append(note("Aucune variation au-dessus de " + entier(v.seuil()) + " GNF."));
            return;
        }
        // Par compte comptable
        List<VariationCompteDto> comptes = v.comptes();
        h.append("<p style='margin:8px 0 2px;font-weight:bold;font-size:13px'>Par compte comptable</p>")
                .append(ouvrirTable()).append("<tr>")
                .append(th("Compte")).append(th("Produits")).append(th("PS")).append(th("Creusé (GNF)"))
                .append(th("Résorbé (GNF)")).append(th("Variation nette (GNF)")).append("</tr>");
        for (int i = 0; i < Math.min(COMPTES_MAX, comptes.size()); i++) {
            VariationCompteDto c = comptes.get(i);
            h.append("<tr>").append(td(c.compteComptable(), false)).append(td(nvl(c.produits()), false))
                    .append(td(String.valueOf(c.nbPoints()), true))
                    .append(tdCouleur(c.creuse(), "#B3261E")).append(tdCouleur(c.resorbe(), "#1B6E3C"))
                    .append(tdCouleur(c.variationNette(), couleurBilan(c.creuse(), c.resorbe()))).append("</tr>");
        }
        h.append("</table>");
        if (comptes.size() > COMPTES_MAX) {
            h.append(note((comptes.size() - COMPTES_MAX) + " autre(s) compte(s) comptable(s) dans l'écran."));
        }
        // Par point de service
        int max = reseau ? COUPLES_RESEAU : COUPLES_PERIMETRE;
        List<VariationCoupleDto> couples = v.couples();
        boolean semaine = !joursDeMouvement.isEmpty();
        h.append("<p style='margin:8px 0 2px;font-weight:bold;font-size:13px'>Par point de service"
                        + (couples.size() > max ? " — les " + max + " plus fortes" : "") + "</p>")
                .append(ouvrirTable()).append("<tr>")
                .append(th("Point de service")).append(th("Compte")).append(th("Écart avant")).append(th("Écart après"))
                .append(th("Variation"));
        if (semaine) {
            h.append(th("Jours"));
        }
        h.append(th("Cause")).append(th("Suivi")).append("</tr>");
        for (int i = 0; i < Math.min(max, couples.size()); i++) {
            VariationCoupleDto c = couples.get(i);
            h.append("<tr>")
                    .append(td(nvl(c.libellePoint()) + " (" + c.codAgencia() + ")", false))
                    .append(td(c.compteComptable(), false))
                    .append(tdSigne(c.ecartReference())).append(tdSigne(c.ecartJour())).append(tdSigne(c.variation()));
            if (semaine) {
                Integer n = joursDeMouvement.get(c.codAgencia() + "|" + c.compteComptable());
                h.append(td(n == null ? "—" : String.valueOf(n), true));
            }
            h.append(td(masquer(cause(c)), false))
                    .append(td(c.suiviEtat() == null ? "—" : ETATS_SUIVI.getOrDefault(c.suiviEtat(), c.suiviEtat()), false))
                    .append("</tr>");
        }
        h.append("</table>");
        if (couples.size() > max) {
            h.append(note((couples.size() - max) + " autre(s) variation(s), plus faibles, dans l'écran et dans l'export."));
        }
        if (semaine) {
            h.append(note("« Jours » : combien de fois le couple a bougé d'une photo à la suivante dans la semaine. "
                    + "Un jour = un événement isolé ; tous les jours = une dérive continue."));
        }
    }

    /** La cause en une phrase si l'outil l'a calculee, sinon l'explication de la comparaison. */
    static String cause(VariationCoupleDto c) {
        if (c.operations() != null && c.operations().verdict() != null && !c.operations().verdict().isBlank()) {
            return c.operations().verdict();
        }
        return nvl(c.explication());
    }

    /**
     * Aucun numero de compte client dans un courriel (arbitrage 8) : un libelle d'ecriture en cite
     * parfois un (« ANNUL CORRECTION RETRAIT EN COMPTE ESPECE 91300200419401 »). Douze chiffres et
     * plus sont masques ; un compte comptable (onze) et un numero d'ecriture (huit) restent.
     */
    static String masquer(String texte) {
        return texte == null ? "" : texte.replaceAll("\\d{12,}", "[compte client]");
    }

    private static String avertissements(VariationsDto v) {
        StringBuilder a = new StringBuilder();
        PointJour p = v.photo();
        if (!p.complete()) {
            a.append(encadre("Photo incomplète : " + p.pointsLus() + " point(s) de service lu(s) sur "
                    + p.pointsAttendus() + ". Une baisse ne doit pas être lue comme une amélioration."));
        }
        if (p.dateDonnees() != null && p.dateDonnees().toLocalDate().isBefore(p.jour().minusDays(1))) {
            a.append(encadre("Données SAF du " + p.dateDonnees().format(JJ_HEURE)
                    + " : la copie de la veille n'a pas été renouvelée, les variations peuvent être nulles à tort."));
        }
        return a.toString();
    }

    private static String fenetreDonnees(VariationsDto v) {
        if (v.reference().dateDonnees() == null || v.photo().dateDonnees() == null) {
            return "";
        }
        return " (données SAF du " + v.reference().dateDonnees().format(JJ_HEURE) + " au "
                + v.photo().dateDonnees().format(JJ_HEURE) + ")";
    }

    /** Un lien qui ouvre l'ecran sur cette comparaison exacte. */
    static String lienEcran(String url, String module, VariationsDto v) {
        StringBuilder l = new StringBuilder(url == null ? "" : url.replaceAll("/+$", ""))
                .append("/dashboards/evolution-ecarts?vue=VARIATIONS&module=").append(module);
        if (v.photo() != null) {
            l.append("&jour=").append(v.photo().jour());
        }
        if (v.reference() != null) {
            l.append("&reference=").append(v.reference().jour());
        }
        return l.toString();
    }

    private static String lien(String url, String module, VariationsDto v, String texte) {
        return "<p style='margin:6px 0 0;font-size:13px'><a href='" + lienEcran(url, module, v)
                + "' style='color:#1E6B4F'>" + texte + " →</a></p>";
    }

    private static String pied(String url, boolean semaine) {
        return "<p style='color:#5C6B60;font-size:12px;margin-top:18px;border-top:1px solid #E8EDE9;padding-top:8px'>"
                + "Pour une autre date, ouvrez <a href='" + (url == null ? "" : url.replaceAll("/+$", ""))
                + "/dashboards/evolution-ecarts?vue=VARIATIONS' style='color:#1E6B4F'>Évolution des écarts</a>, onglet "
                + "Variations : choisissez la photo de référence, l'historique des 30 derniers jours y est consultable. "
                + "Le bouton « Exporter en Excel » donne le détail jusqu'aux transactions : écritures sans mouvement, "
                + "mouvements sans écriture, comptes clients touchés, soldes divergents."
                + (semaine ? "" : " Un état de toute la semaine vous parvient chaque lundi.")
                + " Les numéros de compte client ne figurent pas dans ce courriel : ils restent dans digi.</p>";
    }

    // ==================== Mise en forme ====================

    private static StringBuilder ouvrir(String titre, String sousTitre, boolean essai) {
        StringBuilder h = new StringBuilder("<div style='font-family:Arial,sans-serif;color:#1F2921;font-size:14px;max-width:820px'>")
                .append("<h2 style='color:#1E6B4F;margin:0 0 2px'>").append(titre).append("</h2>")
                .append("<p style='color:#5C6B60;margin:0 0 12px'>").append(sousTitre).append("</p>");
        if (essai) {
            h.append(encadre("Envoi d'essai, adressé à vous seul."));
        }
        return h;
    }

    private static String titre(String t) {
        return "<h3 style='color:#1E6B4F;margin:18px 0 4px;font-size:15px'>" + t + "</h3>";
    }

    private static String note(String t) {
        return "<p style='color:#5C6B60;font-size:12px;margin:4px 0'>" + t + "</p>";
    }

    private static String encadre(String t) {
        return "<p style='border-left:3px solid #9A6400;background:#FDF6E8;padding:8px 10px;margin:6px 0;font-size:13px'>"
                + t + "</p>";
    }

    private static String ouvrirTable() {
        return "<table style='border-collapse:collapse;font-size:12px;width:100%'>";
    }

    private static String th(String t) {
        return "<th style='text-align:left;background:#EAF2ED;padding:4px 6px;border-bottom:1px solid #C9D6CD'>" + t + "</th>";
    }

    private static String td(String t, boolean droite) {
        return "<td style='border-bottom:1px solid #E8EDE9;padding:4px 6px;" + (droite ? "text-align:right;white-space:nowrap" : "")
                + "'>" + echapper(t) + "</td>";
    }

    /**
     * La couleur d'un compte : rouge quand ses ecarts se creusent plus qu'ils ne se resorbent,
     * vert dans le cas inverse. Le signe de la variation nette ne le dit pas (03/12/2026).
     */
    static String couleurBilan(BigDecimal creuse, BigDecimal resorbe) {
        int sens = (creuse == null ? BigDecimal.ZERO : creuse).compareTo(resorbe == null ? BigDecimal.ZERO : resorbe);
        return sens > 0 ? "#B3261E" : sens < 0 ? "#1B6E3C" : "#1F2921";
    }

    private static String tdCouleur(BigDecimal v, String couleur) {
        return "<td style='border-bottom:1px solid #E8EDE9;padding:4px 6px;text-align:right;white-space:nowrap;color:"
                + couleur + "'>" + montant(v) + "</td>";
    }

    private static String tdSigne(BigDecimal v) {
        String couleur = v == null || v.signum() >= 0 ? "#1F2921" : "#B3261E";
        return "<td style='border-bottom:1px solid #E8EDE9;padding:4px 6px;text-align:right;white-space:nowrap;color:"
                + couleur + "'>" + montant(v) + "</td>";
    }

    private static String ligneChiffre(String libelle, int n) {
        return "<tr><td style='border-bottom:1px solid #E8EDE9;padding:4px 6px'>" + libelle
                + "</td><td style='border-bottom:1px solid #E8EDE9;padding:4px 6px;text-align:right;font-weight:bold'>"
                + n + "</td></tr>";
    }

    private static String ligneMontant(String libelle, BigDecimal v) {
        return "<tr><td style='border-bottom:1px solid #E8EDE9;padding:4px 6px'>" + libelle
                + "</td><td style='border-bottom:1px solid #E8EDE9;padding:4px 6px;text-align:right;font-weight:bold;white-space:nowrap'>"
                + montant(v) + " GNF</td></tr>";
    }

    private static String echapper(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    static String montant(BigDecimal v) {
        if (v == null) {
            return "—";
        }
        return String.format(Locale.FRANCE, "%,.0f", v).replace(' ', ' ').replace(' ', ' ');
    }

    static String millions(BigDecimal v) {
        if (v == null) {
            return "—";
        }
        return String.format(Locale.FRANCE, "%,.1f M", v.divide(BigDecimal.valueOf(1_000_000), 1, RoundingMode.HALF_UP))
                .replace(' ', ' ').replace(' ', ' ');
    }

    private static String entier(BigDecimal v) {
        return v == null ? "—" : montant(v);
    }

    private static BigDecimal nvl(BigDecimal v) {
        return v == null ? BigDecimal.ZERO : v;
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }
}
