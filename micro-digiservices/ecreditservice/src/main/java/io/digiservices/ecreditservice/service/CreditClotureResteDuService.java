package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.CreditClotureResteDuDto;
import io.digiservices.clients.portefeuille.CreditClotureResteDuRegle;
import io.digiservices.clients.portefeuille.DossierCreditClotureSafDto;
import io.digiservices.ecreditservice.dto.CreditClotureResteDuDtos.CompteurDto;
import io.digiservices.ecreditservice.dto.CreditClotureResteDuDtos.LigneDto;
import io.digiservices.ecreditservice.dto.CreditClotureResteDuDtos.SituationDto;
import io.digiservices.ecreditservice.enumeration.EventType;
import io.digiservices.ecreditservice.event.Event;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository.Destinataire;
import io.digiservices.ecreditservice.repository.AlerteJournalRepository;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository.ARelancer;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository.Filtres;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository.Groupe;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository.Ligne;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository.Ouverte;
import io.digiservices.ecreditservice.utils.CreditClotureResteDuExcelUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Surveillance des credits clotures avec reste du (V240). Jumelle de
 * {@link CompteMalAdosseService} : meme cadence, meme journal des cas connus, memes destinataires.
 *
 * <p>SAF2000 cloture un credit (etat C, solde nul) lors d'un paiement qui ne couvre pas la somme
 * due. Le credit sort du portefeuille et du PAR, mais son plan garde des echeances ouvertes :
 * l'argent n'a jamais ete encaisse. Juste apres la cloture, il est souvent encore sur le compte de
 * remboursement — d'ou une detection horaire. C'est un palliatif en attendant un correctif de
 * l'editeur.</p>
 *
 * <p>Deux differences voulues avec les comptes mal adosses :</p>
 * <ul>
 *   <li>la date de depart est FIXE ({@code credit.cloture.date-debut}). Une fenetre glissante
 *       ferait sortir de la liste SAF des credits toujours en anomalie, et
 *       {@code cloreLesAbsents} les refermerait a tort comme regularises ;</li>
 *   <li>le filtre « a alerter » porte sur la famille et, pour les interets seuls, sur le montant :
 *       il n'y a pas de filtre sur l'etat du credit, ils sont tous a l'etat C.</li>
 * </ul>
 *
 * <p>Digi ne regularise pas SAF : il lit, il signale, et il constate la regularisation au passage
 * suivant.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CreditClotureResteDuService {

    static final String JOB = "CREDIT_CLOTURE_RESTE_DU";
    static final String JOB_RELANCE = "CREDIT_CLOTURE_RESTE_DU_RELANCE";
    /** Le second volet (V244) : credits vivants qui portent un solde sans echeance a appeler. */
    static final String JOB_SANS = "CREDIT_SANS_ECHEANCIER";
    static final String JOB_SANS_RELANCE = "CREDIT_SANS_ECHEANCIER_RELANCE";
    private static final String CLOTURE = CreditClotureResteDuDto.VOLET_CLOTURE;
    private static final String SANS = CreditClotureResteDuDto.VOLET_SANS_ECHEANCIER;
    /** Le troisieme volet (V245) : credits clos dont le capital decaisse n'a pas ete encaisse. */
    static final String JOB_CAPITAL = "CREDIT_CAPITAL_NON_ENCAISSE";
    static final String JOB_CAPITAL_RELANCE = "CREDIT_CAPITAL_NON_ENCAISSE_RELANCE";
    private static final String CAPITAL = CreditClotureResteDuDto.VOLET_CAPITAL_NON_ENCAISSE;

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final DateTimeFormatter FMT_HEURE = DateTimeFormatter.ofPattern("dd/MM/yyyy 'à' HH'h'mm");

    /** Au-dela, le courriel liste les premieres lignes et renvoie a la page. */
    private static final int MAX_LIGNES_COURRIEL = 60;
    private static final int MAX_LIGNES_ECRAN = 1500;
    private static final int MAX_LIGNES_EXPORT = 20000;

    private final EbankingPortefeuilleClient portefeuilleClient;
    private final CreditClotureResteDuRepository repository;
    private final AlerteDestinatairesRepository destinataires;
    private final AlerteJournalRepository journal;
    private final ApplicationEventPublisher publisher;
    private final HabilitationService habilitations;
    private final UserClient userClient;
    private final ClotureSaf cloture;
    private final DonneesSafService donneesSaf;

    @Value("${credit.cloture.actif:true}")
    private boolean actif;

    /**
     * La date a partir de laquelle une cloture est surveillee. FIXE : voir l'en-tete de la classe.
     * La deplacer plus tard refermerait comme « regularisees » les lignes clotures avant elle.
     */
    @Value("${credit.cloture.date-debut:2026-01-01}")
    private String dateDebut;

    /** En dessous, en GNF, l'ecart est un arrondi et n'est pas releve. */
    @Value("${credit.cloture.seuil-reste:1000}")
    private BigDecimal seuilReste;

    /**
     * Un credit dont il ne reste que des interets n'est signale par courriel qu'au-dela de ce
     * reste, en GNF : en dessous, il vit sur la page sans encombrer la boite aux lettres.
     */
    @Value("${credit.cloture.seuil-alerte-interets:100000}")
    private BigDecimal seuilAlerteInterets;

    /**
     * Les familles qui declenchent un courriel. {@code REFINANCEMENT_PROBABLE} et
     * {@code PLAN_NON_MIS_A_JOUR} en sont absentes : le reste a probablement ete repris dans un
     * nouveau credit, ou le capital a bien ete paye. Ils restent sur la page.
     */
    @Value("${credit.cloture.familles-alerte:CLOTURE_SANS_PAIEMENT,CAPITAL_NON_REMBOURSE,INTERETS_NON_ENCAISSES}")
    private String famillesAlerte;

    /**
     * La rubrique dont les porteurs recoivent l'alerte : par defaut celle des credits negatifs,
     * comme les comptes mal adosses, pour que les audiences ne puissent pas diverger.
     */
    @Value("${credit.cloture.rubrique:" + HabilitationService.CREDITS_NEGATIFS + "}")
    private String rubriqueAlerte;

    // ---------------------------------------------------------------- volet SANS_ECHEANCIER (V244)

    @Value("${credit.sans-echeancier.actif:true}")
    private boolean sansEcheancierActif;

    /** En dessous, en GNF, le solde d'un credit vivant est un arrondi et n'est pas releve. */
    @Value("${credit.sans-echeancier.seuil-solde:1000}")
    private BigDecimal seuilSolde;

    /**
     * Les familles du second volet qui declenchent un courriel : celles ou du capital reste du
     * sans echeance pour l'appeler. {@code PAYE_NON_SOLDE} en est absente : le credit est paye,
     * c'est le solde affiche par SAF qui est faux. Il reste sur la page.
     */
    @Value("${credit.sans-echeancier.familles-alerte:PLAN_AMPUTE,ECHEANCES_FERMEES,ECHEANCES_A_ZERO,PLAN_EPUISE}")
    private String famillesAlerteSans;

    // ---------------------------------------------------------------- volet CAPITAL_NON_ENCAISSE (V245)

    @Value("${credit.capital-non-encaisse.actif:true}")
    private boolean capitalActif;

    /**
     * La date a partir de laquelle une cloture est lue. FIXE, comme celle du premier volet : la
     * deplacer plus tard refermerait comme « regularisees » les lignes closes avant elle.
     */
    @Value("${credit.capital-non-encaisse.date-debut:2026-01-01}")
    private String capitalDateDebut;

    /**
     * Seuls les credits ouverts depuis cette date sont lus : avant, ni les recus ni les
     * mouvements de SAF ne sont assez complets pour dire qu'un capital manque.
     */
    @Value("${credit.capital-non-encaisse.ouverture-debut:2021-01-01}")
    private String capitalOuvertureDebut;

    /** En dessous, en GNF, le capital manquant est un arrondi et n'est pas releve. */
    @Value("${credit.capital-non-encaisse.seuil:1000}")
    private BigDecimal seuilCapital;

    /**
     * Les familles du troisieme volet qui declenchent un courriel. {@code REFINANCEMENT_PROBABLE}
     * en est absente : le capital a probablement ete repris dans un nouveau credit. Il reste sur
     * la page.
     */
    @Value("${credit.capital-non-encaisse.familles-alerte:ECHEANCE_NON_ENCAISSEE,CLOS_SANS_PAIEMENT,PLAN_SOLDE_CAPITAL_DU}")
    private String famillesAlerteCapital;

    // ==================== Surveillance horaire ====================

    /**
     * Toutes les heures de 6 h a 20 h GMT, a la 40e minute : quinze minutes apres les comptes mal
     * adosses (HH:25), pour ne pas lancer deux lectures lourdes de SAF a la meme minute.
     */
    @Scheduled(cron = "${credit.cloture.cron:0 40 6-20 * * *}", zone = "GMT")
    public void surveiller() {
        // Trois lectures de SAF, l'une apres l'autre, chacune dans son propre bloc : si l'une
        // echoue, les autres ont tout de meme lieu, et aucune ne referme les lignes d'une autre.
        if (actif) {
            surveillerClotures();
        }
        if (sansEcheancierActif) {
            surveillerSansEcheancier();
        }
        if (capitalActif) {
            surveillerCapitalNonEncaisse();
        }
    }

    private void surveillerClotures() {
        long debut = System.currentTimeMillis();
        // Pendant la cloture SAF le compte de lecture est desactive : le passage est en pause.
        if (donneesSaf.productionFermee()) {
            journal.execution(JOB, "IGNORE", 1, null, null, null, null, null, null,
                    System.currentTimeMillis() - debut, cloture.pause("surveillance des credits clotures avec reste du"));
            return;
        }
        try {
            List<CreditClotureResteDuDto> anomalies = portefeuilleClient.getCreditsCloturesResteDu(
                    dateDebut().toString(), seuilReste);
            Bilan bilan = rapprocher(CLOTURE, anomalies);
            log.info("[CREDIT CLOTURE] {} credit(s) clos avec reste du, {} a signaler, {} regularise(s), {} courriel(s)",
                    anomalies.size(), bilan.aSignaler(), bilan.clos(), bilan.envoyes());
            journal.execution(JOB, "SUCCES", 1, null, anomalies.size(), null, null, null, null,
                    System.currentTimeMillis() - debut,
                    bilan.aSignaler() + " a signaler, " + bilan.clos() + " regularise(s)");
        } catch (Exception e) {
            log.warn("[CREDIT CLOTURE] Surveillance en echec (SAF production indisponible ?) : {}", e.getMessage());
            journal.execution(JOB, "ECHEC", 1, null, null, null, null, null, null,
                    System.currentTimeMillis() - debut, e.getMessage());
        }
    }

    /**
     * Le second volet : les credits vivants (etat D) qui portent un solde alors que leur plan n'a
     * plus rien a appeler. Meme journal, meme rapprochement, borne a ce volet.
     */
    private void surveillerSansEcheancier() {
        long debut = System.currentTimeMillis();
        if (donneesSaf.productionFermee()) {
            journal.execution(JOB_SANS, "IGNORE", 1, null, null, null, null, null, null,
                    System.currentTimeMillis() - debut, cloture.pause("surveillance des credits vivants sans echeancier"));
            return;
        }
        try {
            List<CreditClotureResteDuDto> anomalies = portefeuilleClient.getCreditsSansEcheancier(seuilSolde());
            Bilan bilan = rapprocher(SANS, anomalies);
            log.info("[CREDIT SANS ECHEANCIER] {} credit(s) vivant(s) sans echeancier, {} a signaler, {} sorti(s), {} courriel(s)",
                    anomalies.size(), bilan.aSignaler(), bilan.clos(), bilan.envoyes());
            journal.execution(JOB_SANS, "SUCCES", 1, null, anomalies.size(), null, null, null, null,
                    System.currentTimeMillis() - debut,
                    bilan.aSignaler() + " a signaler, " + bilan.clos() + " sorti(s) de l'anomalie");
        } catch (Exception e) {
            log.warn("[CREDIT SANS ECHEANCIER] Surveillance en echec (SAF production indisponible ?) : {}",
                    e.getMessage());
            journal.execution(JOB_SANS, "ECHEC", 1, null, null, null, null, null, null,
                    System.currentTimeMillis() - debut, e.getMessage());
        }
    }

    private BigDecimal seuilSolde() {
        return seuilSolde == null ? new BigDecimal("1000") : seuilSolde;
    }

    /**
     * Le troisieme volet : les credits clos, plan entierement ferme, dont le capital decaisse
     * depasse ce que les recus ET les mouvements montrent encaisse. Meme journal, meme
     * rapprochement, borne a ce volet.
     */
    private void surveillerCapitalNonEncaisse() {
        long debut = System.currentTimeMillis();
        if (donneesSaf.productionFermee()) {
            journal.execution(JOB_CAPITAL, "IGNORE", 1, null, null, null, null, null, null,
                    System.currentTimeMillis() - debut,
                    cloture.pause("surveillance des credits clos au capital non encaisse"));
            return;
        }
        try {
            List<CreditClotureResteDuDto> anomalies = portefeuilleClient.getCreditsCapitalNonEncaisse(
                    capitalDateDebut().toString(), capitalOuvertureDebut().toString(), seuilCapital());
            Bilan bilan = rapprocher(CAPITAL, anomalies);
            log.info("[CREDIT CAPITAL NON ENCAISSE] {} credit(s) clos au capital non encaisse, {} a signaler, {} sorti(s), {} courriel(s)",
                    anomalies.size(), bilan.aSignaler(), bilan.clos(), bilan.envoyes());
            journal.execution(JOB_CAPITAL, "SUCCES", 1, null, anomalies.size(), null, null, null, null,
                    System.currentTimeMillis() - debut,
                    bilan.aSignaler() + " a signaler, " + bilan.clos() + " sorti(s) de l'anomalie");
        } catch (Exception e) {
            log.warn("[CREDIT CAPITAL NON ENCAISSE] Surveillance en echec (SAF production indisponible ?) : {}",
                    e.getMessage());
            journal.execution(JOB_CAPITAL, "ECHEC", 1, null, null, null, null, null, null,
                    System.currentTimeMillis() - debut, e.getMessage());
        }
    }

    private BigDecimal seuilCapital() {
        return seuilCapital == null ? new BigDecimal("1000") : seuilCapital;
    }

    LocalDate capitalDateDebut() {
        return LocalDate.parse(capitalDateDebut.trim());
    }

    LocalDate capitalOuvertureDebut() {
        return LocalDate.parse(capitalOuvertureDebut.trim());
    }

    /** Le travail de surveillance d'un volet, tel que le journal des executions le nomme. */
    private static String job(String volet) {
        return SANS.equals(volet) ? JOB_SANS : CAPITAL.equals(volet) ? JOB_CAPITAL : JOB;
    }

    private static String jobRelance(String volet) {
        return SANS.equals(volet) ? JOB_SANS_RELANCE
                : CAPITAL.equals(volet) ? JOB_CAPITAL_RELANCE : JOB_RELANCE;
    }

    /** Ce qu'un passage a fait, pour le journal et les tests. */
    record Bilan(int aSignaler, int clos, int envoyes, boolean premierPassage) {
    }

    /**
     * Rapproche la liste SAF du journal : ouvre le nouveau, rafraichit le connu, referme ce qui a
     * disparu, et signale ce qui doit l'etre. Tout est borne au {@code volet} : son premier
     * passage est un etat des lieux meme si l'autre volet tourne depuis longtemps.
     */
    Bilan rapprocher(String volet, List<CreditClotureResteDuDto> anomalies) {
        boolean premierPassage = repository.journalVide(volet);

        Map<String, Ouverte> ouvertes = new HashMap<>();
        for (Ouverte o : repository.ouvertes(volet)) {
            ouvertes.put(o.cle(), o);
        }
        Set<String> presents = new HashSet<>();
        List<CreditClotureResteDuDto> aSignaler = new ArrayList<>();
        List<Long> idsASignaler = new ArrayList<>();

        for (CreditClotureResteDuDto c : anomalies) {
            // Le volet est celui du passage, quoi que la ligne en dise : c'est lui qui borne
            // l'ecriture au journal.
            c.setVolet(volet);
            String cle = c.getCodAgencia() + "-" + c.getNumCredito();
            if (!presents.add(cle)) {
                // Le meme credit deux fois : les OUTER APPLY TOP 1 l'empechent, mais un second
                // INSERT violerait l'unicite du journal et ferait echouer tout le passage.
                continue;
            }
            boolean alerter = aAlerter(c);
            Ouverte connue = ouvertes.get(cle);
            if (connue != null) {
                repository.rafraichir(c, alerter);
                // Une anomalie qui change de nature est un fait nouveau sur la meme ligne : un
                // refinancement probable qui se revele cloture sans paiement, par exemple. Elle
                // n'est signalee que si elle ne l'a jamais ete, pour ne pas repeter.
                if (!connue.signalee() && !connue.famille().equals(c.getFamille()) && alerter) {
                    aSignaler.add(c);
                    idsASignaler.add(connue.id());
                }
                continue;
            }
            Long id = repository.ouvrir(c, alerter);
            if (!premierPassage && alerter) {
                aSignaler.add(c);
                idsASignaler.add(id);
            }
        }

        int clos = repository.cloreLesAbsents(volet, presents);

        int envoyes = 0;
        if (premierPassage) {
            // Le stock existant entre comme deja connu, pour que les passages suivants ne signalent
            // que le nouveau. Un seul etat des lieux part, pas un courriel par credit.
            envoyes = alerterInventaire(volet, anomalies);
            log.info("[CREDIT CLOTURE] Premier passage du volet {} : {} credit(s) enregistre(s), etat des lieux a {} compte(s)",
                    volet, anomalies.size(), envoyes);
        } else if (!aSignaler.isEmpty()) {
            envoyes = alerter(volet, aSignaler);
            repository.marquerSignalees(idsASignaler);
        }
        return new Bilan(aSignaler.size(), clos, envoyes, premierPassage);
    }

    /**
     * Releve du courriel : famille alertee, et pour les interets seuls, un reste au-dela du seuil
     * d'alerte. Ce qui n'en releve pas vit sur la page.
     */
    boolean aAlerter(CreditClotureResteDuDto c) {
        String famille = c.getFamille() == null ? "" : c.getFamille().trim().toUpperCase();
        if (SANS.equals(c.getVolet())) {
            return liste(famillesAlerteSans, "").contains(famille);
        }
        if (CAPITAL.equals(c.getVolet())) {
            return liste(famillesAlerteCapital, "").contains(famille);
        }
        if (!liste(famillesAlerte, "").contains(famille)) {
            return false;
        }
        if (CreditClotureResteDuDto.INTERETS_NON_ENCAISSES.equals(famille)) {
            BigDecimal seuil = seuilAlerteInterets == null ? BigDecimal.ZERO : seuilAlerteInterets;
            return c.getResteTotal() != null && c.getResteTotal().compareTo(seuil) > 0;
        }
        return true;
    }

    LocalDate dateDebut() {
        return LocalDate.parse(dateDebut.trim());
    }

    private static Set<String> liste(String valeur, String defaut) {
        String brut = valeur == null || valeur.isBlank() ? defaut : valeur;
        Set<String> set = new HashSet<>();
        for (String v : brut.toUpperCase().split(",")) {
            if (!v.isBlank()) {
                set.add(v.trim());
            }
        }
        return set;
    }

    // ==================== Page « Crédits clôturés avec reste dû » ====================

    /** Lecture : la rubrique des credits negatifs, ou celle du groupe Audit. */
    private void verifierLecture(String uuid) {
        habilitations.exigerUneDe(uuid, HabilitationService.CREDITS_NEGATIFS,
                HabilitationService.AUDIT_CAISSE);
    }

    /** Ecriture : la rubrique des credits negatifs SEULE. L'Audit lit et n'ecrit pas. */
    private User verifierEcriture(String uuid) {
        habilitations.exiger(uuid, HabilitationService.CREDITS_NEGATIFS);
        User user = userClient.getUserByUuid(uuid);
        if (user == null) {
            throw new ApiException("Utilisateur non identifie");
        }
        return user;
    }

    /** La situation : compteurs sur tout le stock ouvert, liste sur ce que le filtre retient. */
    public SituationDto situation(String uuid, Filtres demande) {
        verifierLecture(uuid);
        String volet = voletConnu(demande.volet());
        Filtres filtres = surVolet(demande, volet);
        boolean sans = SANS.equals(volet);
        boolean capital = CAPITAL.equals(volet);
        var c = repository.compteurs(volet);
        long filtrees = repository.compterLignes(filtres);
        List<Ligne> lignes = repository.lignes(filtres, MAX_LIGNES_ECRAN);
        return SituationDto.builder()
                .volet(volet).soldeSafOuvert(c.soldeSaf())
                .nbOuvertes(c.nbOuvertes()).resteTotalOuvert(c.resteTotal())
                .resteCapitalOuvert(c.resteCapital())
                .nbATraiter(c.nbATraiter()).nbRecuperables(c.nbRecuperables())
                .nbPrisesEnCharge(c.nbPrises()).nbPrisesEnChargeAnciennes(c.nbPrisesAnciennes())
                .nbCorrigeesCeMois(c.nbCorrigeesCeMois()).nbDetecteesAujourdhui(c.nbAujourdhui())
                .parFamille(groupes(repository.parFamilleDetail(volet), true))
                .parAgence(groupes(repository.parAgence(volet), false))
                .parUsager(groupes(repository.parUsager(volet), false))
                .lignes(lignes.stream().map(CreditClotureResteDuService::ligne).toList())
                .nbLignesFiltrees(filtrees)
                .tronquee(filtrees > lignes.size())
                .dernierPassage(repository.dernierPassage(job(volet)))
                // La date de depart ne concerne que les clotures : un credit vivant n'en a pas.
                .dateDebut(sans ? null : capital ? dateOuNull(capitalDateDebut) : dateDebutOuNull())
                .ouvertureDebut(capital ? dateOuNull(capitalOuvertureDebut) : null)
                .seuilReste(sans ? seuilSolde() : capital ? seuilCapital() : seuilReste)
                .seuilAlerteInterets(sans || capital ? null : seuilAlerteInterets)
                .message(message(volet, c.nbATraiter(), filtrees, lignes.size()))
                .build();
    }

    /** Les memes filtres, avec le volet tel que le journal l'ecrit : la liste ne lit jamais un volet mal orthographie. */
    private static Filtres surVolet(Filtres f, String volet) {
        return new Filtres(volet, f.famille(), f.codAgencia(), f.saisiPar(), f.recherche(),
                f.recuperables(), f.inclureCorriges(), f.tout());
    }

    /** Le volet demande par l'ecran : l'un des trois connus, CLOTURE quand rien n'est dit. */
    static String voletConnu(String volet) {
        String v = CreditClotureResteDuRepository.volet(volet).toUpperCase();
        if (!CLOTURE.equals(v) && !SANS.equals(v) && !CAPITAL.equals(v)) {
            throw new ApiException("Volet inconnu : " + volet);
        }
        return v;
    }

    /** Le volet d'une anomalie, pour que l'ecran sache quoi montrer de son dossier. */
    public String volet(Long id) {
        return repository.cle(id).map(CreditClotureResteDuService::voletDe).orElse(CLOTURE);
    }

    private static String voletDe(String[] cle) {
        if (cle.length > 2 && (SANS.equals(cle[2]) || CAPITAL.equals(cle[2]))) {
            return cle[2];
        }
        return CLOTURE;
    }

    private static LocalDate dateOuNull(String valeur) {
        try {
            return LocalDate.parse(valeur.trim());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private LocalDate dateDebutOuNull() {
        try {
            return dateDebut();
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String message(String volet, long aTraiter, long filtrees, int affichees) {
        if (filtrees > affichees) {
            return filtrees + " ligne(s) retenues par le filtre, " + affichees
                    + " affichées. L'export Excel reprend la totalité.";
        }
        if (SANS.equals(volet)) {
            return aTraiter + " crédit(s) à traiter : vivant(s) dans SAF avec un capital qu'aucune échéance n'appelle.";
        }
        if (CAPITAL.equals(volet)) {
            return aTraiter + " crédit(s) à traiter : clos dans SAF, plan soldé, capital décaissé non encaissé en totalité.";
        }
        return aTraiter + " crédit(s) à traiter : clôturé(s) par SAF avec un reste dû.";
    }

    /** Le meme tableau en classeur, pour servir de feuille de travail. */
    public byte[] exporter(String uuid, Filtres demande) {
        verifierLecture(uuid);
        String volet = voletConnu(demande.volet());
        Filtres filtres = surVolet(demande, volet);
        try {
            List<LigneDto> lignes = repository.lignes(filtres, MAX_LIGNES_EXPORT).stream()
                    .map(CreditClotureResteDuService::ligne).toList();
            if (SANS.equals(volet)) {
                return CreditClotureResteDuExcelUtils.classeurSansEcheancier(lignes,
                        groupes(repository.parFamilleDetail(volet), true),
                        groupes(repository.parAgence(volet), false),
                        groupes(repository.parUsager(volet), false),
                        repository.compteurs(volet).nbOuvertes());
            }
            if (CAPITAL.equals(volet)) {
                return CreditClotureResteDuExcelUtils.classeurCapitalNonEncaisse(lignes,
                        groupes(repository.parFamilleDetail(volet), true),
                        groupes(repository.parAgence(volet), false),
                        groupes(repository.parUsager(volet), false),
                        repository.compteurs(volet).nbOuvertes());
            }
            return CreditClotureResteDuExcelUtils.classeur(lignes,
                    groupes(repository.parFamilleDetail(volet), true),
                    groupes(repository.parAgence(volet), false),
                    groupes(repository.parUsager(volet), false),
                    repository.compteurs(volet).nbOuvertes());
        } catch (java.io.IOException e) {
            throw new ApiException("Export Excel impossible : " + e.getMessage());
        }
    }

    /** Suivi : qui s'en occupe et depuis quand. Digi n'ecrit pas dans SAF. */
    public String marquerTraite(String uuid, Long id, String commentaire, boolean traite) {
        User user = verifierEcriture(uuid);
        int lignes = traite
                ? repository.marquerTraite(id, user.getUserId(), commentaire)
                : repository.annulerTraite(id);
        if (lignes == 0) {
            throw new ApiException("Anomalie introuvable");
        }
        log.info("[CREDIT CLOTURE] Anomalie {} {} par {}", id,
                traite ? "prise en charge" : "rendue a traiter", uuid);
        return traite ? "Anomalie prise en charge" : "Prise en charge annulée";
    }

    // ==================== Verification a la demande ====================

    /**
     * Ce qu'une verification a constate, pour l'ecran.
     *
     * @param conclusion CORRIGE, HORS_PERIMETRE ou TOUJOURS_EN_ANOMALIE
     * @param ferme      la ligne a-t-elle quitte la liste des anomalies ouvertes
     */
    public record Verification(Long id, String conclusion, boolean ferme, String famille,
                               String explication) {
    }

    /**
     * Confronte UNE anomalie a la production, immediatement : l'agence qui vient de regulariser
     * n'a pas a attendre le passage horaire suivant.
     */
    public Verification verifier(String uuid, Long id) {
        verifierEcriture(uuid);
        String[] cle = repository.cle(id)
                .orElseThrow(() -> new ApiException("Anomalie introuvable ou deja close"));
        return confronter(id, cle, uuid);
    }

    /** Confronte a la production toutes les anomalies prises en charge et encore ouvertes. */
    public List<Verification> verifierPrisesEnCharge(String uuid) {
        verifierEcriture(uuid);
        List<Verification> resultats = new ArrayList<>();
        for (Long id : repository.prisesEnChargeOuvertes()) {
            repository.cle(id).ifPresent(cle -> resultats.add(confronter(id, cle, uuid)));
        }
        log.info("[CREDIT CLOTURE] {} prise(s) en charge confrontee(s) a SAF par {} : {} fermee(s)",
                resultats.size(), uuid, resultats.stream().filter(Verification::ferme).count());
        return resultats;
    }

    private Verification confronter(Long id, String[] cle, String uuid) {
        DossierCreditClotureSafDto dossier;
        try {
            dossier = portefeuilleClient.getDossierCreditCloture(cle[0], Long.parseLong(cle[1]));
        } catch (feign.FeignException.NotFound e) {
            dossier = null;      // le credit a disparu de SAF : c'est une reponse, pas une panne
        } catch (Exception e) {
            throw new ApiException("SAF n'a pas repondu : la verification n'a rien change. "
                    + e.getMessage());
        }
        String volet = voletDe(cle);
        // Chaque volet rejoue SA regle sur le dossier : celle que son passage horaire applique.
        var verdict = SANS.equals(volet)
                ? CreditSansEcheancierVerdict.verdict(dossier, LocalDate.now(), seuilSolde())
                : CAPITAL.equals(volet)
                ? CreditCapitalNonEncaisseVerdict.verdict(dossier, capitalDateDebut(),
                        capitalOuvertureDebut(), seuilCapital())
                : CreditClotureResteDuVerdict.verdict(dossier, dateDebut(), seuilReste);
        if (verdict.ferme()) {
            String motif = CreditClotureResteDuVerdict.CORRIGE.equals(verdict.conclusion())
                    ? "CORRIGE" : "HORS_PERIMETRE";
            repository.cloreApresVerification(id, verdict.conclusion(), motif, verdict.resteTotal());
        } else {
            CreditClotureResteDuDto pourAlerte = CreditClotureResteDuDto.builder()
                    .volet(volet).famille(verdict.famille()).resteTotal(verdict.resteTotal()).build();
            repository.marquerVerifiee(id, verdict.conclusion(), verdict.famille(),
                    verdict.resteTotal(), aAlerter(pourAlerte));
        }
        log.info("[CREDIT CLOTURE] Verification du credit {}/{} par {} : {}",
                cle[0], cle[1], uuid, verdict.conclusion());
        return new Verification(id, verdict.conclusion(), verdict.ferme(),
                verdict.famille() == null ? "" : libelleFamille(verdict.famille()),
                verdict.explication());
    }

    /** Ce qu'une conclusion de verification veut dire, en clair pour l'ecran. */
    static String libelleVerification(String conclusion) {
        if (conclusion == null) {
            return "";
        }
        return switch (conclusion) {
            case CreditClotureResteDuVerdict.CORRIGE -> "Régularisé dans SAF";
            case CreditClotureResteDuVerdict.HORS_PERIMETRE -> "Hors périmètre";
            case CreditClotureResteDuVerdict.TOUJOURS_EN_ANOMALIE -> "Toujours en anomalie";
            default -> conclusion;
        };
    }

    // ==================== Le dossier d'un credit en regard de SAF ====================

    /**
     * Ce que SAF dit a l'instant : echeances ouvertes, recus, derniere operation, prelevement
     * automatique, et surtout le solde du compte de remboursement — c'est lui qui dit si la
     * regularisation peut se faire tout de suite.
     */
    /**
     * Ce que le retablissement de ce credit ecrirait dans SAF, sans rien ecrire (lot 1) : les
     * controles d'eligibilite et les valeurs avant / apres, calcules sur le dossier lu a l'instant.
     * Le droit d'ecriture du compte SAF de digi est joint quand SAF sait le dire.
     */
    public io.digiservices.clients.portefeuille.SimulationRetablissementDto simulerRetablissement(
            DossierCreditClotureSafDto dossier) {
        var simulation = io.digiservices.clients.portefeuille.RetablissementCreditCloture.simuler(dossier);
        try {
            Object ecriture = portefeuilleClient.getCapaciteRetablissementCredit().get("ecriture");
            if (ecriture instanceof Boolean b) {
                simulation.setEcritureProductionPossible(b);
            }
        } catch (Exception e) {
            log.warn("[CREDIT CLOTURE] Droit d'ecriture SAF illisible : {}", e.getMessage());
        }
        return simulation;
    }

    public DossierCreditClotureSafDto dossier(String uuid, Long id) {
        verifierLecture(uuid);
        String[] cle = repository.cle(id)
                .orElseThrow(() -> new ApiException("Anomalie introuvable"));
        try {
            var dossier = portefeuilleClient.getDossierCreditCloture(cle[0], Long.parseLong(cle[1]));
            if (dossier == null) {
                throw new ApiException("Ce credit n'existe plus dans SAF");
            }
            log.info("[CREDIT CLOTURE] Dossier SAF du credit {}/{} consulte par {}", cle[0], cle[1], uuid);
            return dossier;
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            throw new ApiException("SAF n'a pas repondu : " + e.getMessage());
        }
    }

    // ==================== La relance des cas qui trainent ====================

    @Value("${credit.cloture.relance.jours-pris:7}")
    private int relanceJoursPris;
    @Value("${credit.cloture.relance.jours-non-pris:14}")
    private int relanceJoursNonPris;
    /** Une meme ligne n'est rappelee qu'une fois par intervalle. Meme valeur que les comptes mal adosses. */
    @Value("${credit.cloture.relance.intervalle:7}")
    private int relanceIntervalle;
    @Value("${credit.cloture.relance.actif:true}")
    private boolean relanceActive;

    /**
     * Un rappel quotidien, et seulement s'il y a matiere. A 09 h 20 GMT, apres le passage de
     * detection de 08 h 40 : ce qui a ete regularise dans la nuit est deja clos.
     */
    @Scheduled(cron = "${credit.cloture.relance.cron:0 20 9 * * MON-FRI}", zone = "GMT")
    public void relancer() {
        if (!relanceActive) {
            return;
        }
        // Un rappel par volet : les deux anomalies ne se lisent pas avec les memes colonnes.
        if (actif) {
            relancer(CLOTURE, JOB_RELANCE);
        }
        if (sansEcheancierActif) {
            relancer(SANS, JOB_SANS_RELANCE);
        }
        if (capitalActif) {
            relancer(CAPITAL, JOB_CAPITAL_RELANCE);
        }
    }

    private void relancer(String volet, String job) {
        long debut = System.currentTimeMillis();
        try {
            List<ARelancer> pris = repository.aRelancer(volet, true, relanceJoursPris, relanceIntervalle);
            List<ARelancer> jamais = repository.aRelancer(volet, false, relanceJoursNonPris, relanceIntervalle);
            if (pris.isEmpty() && jamais.isEmpty()) {
                journal.execution(job, "SUCCES", 1, null, 0, null, null, null,
                        null, System.currentTimeMillis() - debut, "rien a relancer");
                return;
            }
            int envoyes = alerterRelance(volet, pris, jamais);
            List<Long> ids = new ArrayList<>();
            pris.forEach(a -> ids.add(a.id()));
            jamais.forEach(a -> ids.add(a.id()));
            if (envoyes > 0) {
                repository.marquerRelancees(ids);
            }
            log.info("[CREDIT CLOTURE] Relance du volet {} : {} prise(s) en charge, {} jamais prise(s), {} courriel(s)",
                    volet, pris.size(), jamais.size(), envoyes);
            journal.execution(job, "SUCCES", 1, null, ids.size(), null, null,
                    null, null, System.currentTimeMillis() - debut,
                    pris.size() + " en cours de traitement, " + jamais.size() + " non prises");
        } catch (Exception e) {
            log.warn("[CREDIT CLOTURE] Relance du volet {} en echec : {}", volet, e.getMessage());
            journal.execution(job, "ECHEC", 1, null, null, null, null, null,
                    null, System.currentTimeMillis() - debut, e.getMessage());
        }
    }

    private int alerterRelance(String volet, List<ARelancer> pris, List<ARelancer> jamais) {
        List<Destinataire> dsig = destinatairesHabilites();
        if (dsig.isEmpty()) {
            log.warn("[CREDIT CLOTURE] Aucun destinataire habilite : relance non envoyee");
            return 0;
        }
        boolean sans = SANS.equals(volet);
        boolean capital = CAPITAL.equals(volet);
        int total = pris.size() + jamais.size();
        String sujet = sans ? total + " crédit(s) vivant(s) sans échéancier en attente"
                : capital ? total + " crédit(s) clos au capital non encaissé en attente"
                : total + " crédit(s) clôturé(s) avec reste dû en attente";
        StringBuilder h = sans
                ? entete(total + " crédit(s) vivant(s) sans échéancier qui attendent",
                        "Leur plan de paiement n'a toujours rien à appeler. Chaque ligne n'est rappelée qu'une fois par semaine.")
                : capital
                ? entete(total + " crédit(s) clos au capital non encaissé qui attendent",
                        "Ni les reçus ni les mouvements de SAF ne montrent ce capital encaissé. Chaque ligne n'est rappelée qu'une fois par semaine.")
                : entete(total + " crédit(s) clôturé(s) avec reste dû qui attendent",
                        "Le reste dû n'a jamais été encaissé. Chaque ligne n'est rappelée qu'une fois par semaine.");
        if (!pris.isEmpty()) {
            h.append("<h3 style='color:#9A6400;margin:14px 0 4px;font-size:14px'>")
                    .append(pris.size()).append(" prise(s) en charge depuis plus de ")
                    .append(relanceJoursPris).append(" jours, toujours ouverte(s)</h3>")
                    .append(tableauRelance(pris, true, volet));
        }
        if (!jamais.isEmpty()) {
            h.append("<h3 style='color:#B3261E;margin:14px 0 4px;font-size:14px'>")
                    .append(jamais.size()).append(" que personne n'a prise(s) en charge depuis plus de ")
                    .append(relanceJoursNonPris).append(" jours</h3>")
                    .append(tableauRelance(jamais, false, volet));
        }
        return envoyer(jobRelance(volet), dsig, sujet, pied(h, volet).toString(), total);
    }

    private static String tableauRelance(List<ARelancer> lignes, boolean avecPreneur, String volet) {
        boolean sans = SANS.equals(volet);
        boolean capital = CAPITAL.equals(volet);
        StringBuilder h = new StringBuilder("<table style='border-collapse:collapse;font-size:13px'><tr>");
        String[] entetes = sans
                ? new String[]{"Point de service", "Crédit", "Client", "Nature",
                        "Solde SAF (GNF)", "Capital sans échéance (GNF)",
                        avecPreneur ? "Pris par" : "Saisi par", "Depuis", "Rappels"}
                : capital
                ? new String[]{"Point de service", "Crédit", "Client", "Nature",
                        "Montant décaissé (GNF)", "Capital non encaissé (GNF)", "Clôturé le",
                        avecPreneur ? "Pris par" : "Saisi par", "Depuis", "Rappels"}
                : new String[]{"Point de service", "Crédit", "Client", "Nature",
                        "Reste capital (GNF)", "Reste total (GNF)", "Clôturé le",
                        avecPreneur ? "Pris par" : "Saisi par", "Depuis", "Rappels"};
        for (String e : entetes) {
            h.append(th(e));
        }
        h.append("</tr>");
        for (ARelancer a : lignes.size() > MAX_LIGNES_COURRIEL
                ? lignes.subList(0, MAX_LIGNES_COURRIEL) : lignes) {
            h.append("<tr>")
                    .append(cell(nvl(a.desAgencia()) + " (" + nvl(a.codAgencia()) + ")"))
                    .append(cell(String.valueOf(a.numCredito())))
                    .append(cell(nvl(a.nomCliente())))
                    .append(cell(libelleFamille(a.famille())));
            if (sans) {
                h.append(cell(montant(a.monSaldo()))).append(cell(montant(a.resteCapital())));
            } else if (capital) {
                h.append(cell(montant(a.monDecaisse()))).append(cell(montant(a.resteCapital())))
                        .append(cell(date(a.fecCancelacion())));
            } else {
                h.append(cell(montant(a.resteCapital()))).append(cell(montant(a.resteTotal())))
                        .append(cell(date(a.fecCancelacion())));
            }
            h.append(cell(avecPreneur ? nvl(a.traitePar()) : usager(a.saisiPar(), a.nomSaisiPar())))
                    .append(cell(a.joursDepuis() == null ? "" : a.joursDepuis() + " j"))
                    .append(cell(a.nbRelances() == 0 ? "—" : String.valueOf(a.nbRelances())))
                    .append("</tr>");
        }
        h.append("</table>");
        if (lignes.size() > MAX_LIGNES_COURRIEL) {
            h.append("<p style='color:#5C6B60;font-size:12px'>")
                    .append(lignes.size() - MAX_LIGNES_COURRIEL)
                    .append(" autre(s) ligne(s) non détaillée(s) ici.</p>");
        }
        return h.toString();
    }

    // ==================== Courriels ====================

    /**
     * Par ROLE ou par departement : la DE, la DF et l'inspection n'ont aucun departement dans la
     * matrice, et une resolution par departement seul ne les atteindrait jamais (V204).
     */
    private List<Destinataire> destinatairesHabilites() {
        return destinataires.porteursParRoleOuDepartement(rubriqueAlerte);
    }

    /**
     * Etat des lieux envoye une seule fois, a la mise en service : le stock par famille, puis le
     * detail de ce qui aurait declenche une alerte. Les passages suivants ne signalent que le
     * nouveau.
     */
    private int alerterInventaire(String volet, List<CreditClotureResteDuDto> toutes) {
        if (SANS.equals(volet)) {
            return alerterInventaireSans(toutes);
        }
        if (CAPITAL.equals(volet)) {
            return alerterInventaireCapital(toutes);
        }
        List<Destinataire> dsig = destinatairesHabilites();
        if (dsig.isEmpty()) {
            log.warn("[CREDIT CLOTURE] Aucun destinataire habilite avec e-mail : etat des lieux non envoye");
            return 0;
        }
        List<CreditClotureResteDuDto> alertables = toutes.stream().filter(this::aAlerter).toList();
        String sujet = "Crédits clôturés avec reste dû : état des lieux (" + toutes.size() + ")";
        StringBuilder h = entete(toutes.size() + " crédit(s) clôturé(s) par SAF avec un reste dû",
                "Mise en service de la surveillance, relevé dans la base de production le "
                        + LocalDateTime.now().format(FMT_HEURE) + ", clôtures depuis le "
                        + date(dateDebutOuNull()) + ".");
        h.append("<table style='border-collapse:collapse;font-size:13px;margin-bottom:14px'><tr>");
        for (String e : new String[]{"Nature", "Crédits", "Reste dû (GNF)", "dont capital (GNF)"}) {
            h.append(th(e));
        }
        h.append("</tr>");
        for (var c : repository.parFamille(CLOTURE)) {
            h.append("<tr>").append(cell(libelleFamille(c.cle())))
                    .append(cell(String.valueOf(c.nombre())))
                    .append(cell(montant(c.reste())))
                    .append(cell(montant(c.capital()))).append("</tr>");
        }
        h.append("</table>");
        if (alertables.isEmpty()) {
            h.append("<p>Aucun de ces crédits ne relève des natures surveillées par courriel.</p>");
        } else {
            h.append("<p style='margin:0 0 6px'><b>").append(alertables.size())
                    .append("</b> relèvent des natures surveillées ; les prochains seront signalés à mesure qu'ils apparaissent :</p>")
                    .append(tableau(alertables));
        }
        return envoyer(JOB, dsig, sujet, pied(h, CLOTURE).toString(), toutes.size());
    }

    /** L'etat des lieux du second volet : le stock par nature, puis le detail de ce qui est a traiter. */
    private int alerterInventaireSans(List<CreditClotureResteDuDto> toutes) {
        List<Destinataire> dsig = destinatairesHabilites();
        if (dsig.isEmpty()) {
            log.warn("[CREDIT SANS ECHEANCIER] Aucun destinataire habilite avec e-mail : etat des lieux non envoye");
            return 0;
        }
        List<CreditClotureResteDuDto> alertables = toutes.stream().filter(this::aAlerter).toList();
        String sujet = "Crédits vivants sans échéancier : état des lieux (" + toutes.size() + ")";
        StringBuilder h = entete(toutes.size() + " crédit(s) vivant(s) dont le solde n'a plus d'échéance",
                "Mise en service de la surveillance, relevé dans la base de production le "
                        + LocalDateTime.now().format(FMT_HEURE) + ".");
        h.append("<table style='border-collapse:collapse;font-size:13px;margin-bottom:14px'><tr>");
        for (String e : new String[]{"Nature", "Crédits", "Capital sans échéance (GNF)"}) {
            h.append(th(e));
        }
        h.append("</tr>");
        for (var c : repository.parFamille(SANS)) {
            h.append("<tr>").append(cell(libelleFamille(c.cle())))
                    .append(cell(String.valueOf(c.nombre())))
                    .append(cell(montant(c.capital()))).append("</tr>");
        }
        h.append("</table>");
        if (alertables.isEmpty()) {
            h.append("<p>Aucun de ces crédits ne relève des natures surveillées par courriel.</p>");
        } else {
            h.append("<p style='margin:0 0 6px'><b>").append(alertables.size())
                    .append("</b> portent un capital qu'aucune échéance n'appelle ; les prochains seront signalés à mesure qu'ils apparaissent :</p>")
                    .append(tableauSans(alertables));
        }
        return envoyer(JOB_SANS, dsig, sujet, pied(h, SANS).toString(), toutes.size());
    }

    /** L'etat des lieux du troisieme volet : le stock par nature, puis le detail de ce qui est a traiter. */
    private int alerterInventaireCapital(List<CreditClotureResteDuDto> toutes) {
        List<Destinataire> dsig = destinatairesHabilites();
        if (dsig.isEmpty()) {
            log.warn("[CREDIT CAPITAL NON ENCAISSE] Aucun destinataire habilite avec e-mail : etat des lieux non envoye");
            return 0;
        }
        List<CreditClotureResteDuDto> alertables = toutes.stream().filter(this::aAlerter).toList();
        String sujet = "Crédits clos, capital non encaissé : état des lieux (" + toutes.size() + ")";
        StringBuilder h = entete(toutes.size() + " crédit(s) clos dont le capital n'a pas été encaissé en totalité",
                "Mise en service de la surveillance, relevé dans la base de production le "
                        + LocalDateTime.now().format(FMT_HEURE) + ", clôtures depuis le "
                        + date(dateOuNull(capitalDateDebut)) + ", crédits ouverts depuis le "
                        + date(dateOuNull(capitalOuvertureDebut)) + ".");
        h.append("<table style='border-collapse:collapse;font-size:13px;margin-bottom:14px'><tr>");
        for (String e : new String[]{"Nature", "Crédits", "Capital non encaissé (GNF)"}) {
            h.append(th(e));
        }
        h.append("</tr>");
        for (var c : repository.parFamille(CAPITAL)) {
            h.append("<tr>").append(cell(libelleFamille(c.cle())))
                    .append(cell(String.valueOf(c.nombre())))
                    .append(cell(montant(c.capital()))).append("</tr>");
        }
        h.append("</table>");
        if (alertables.isEmpty()) {
            h.append("<p>Aucun de ces crédits ne relève des natures surveillées par courriel.</p>");
        } else {
            h.append("<p style='margin:0 0 6px'><b>").append(alertables.size())
                    .append("</b> relèvent des natures surveillées (les refinancements probables restent sur la page) ; ")
                    .append("les prochains seront signalés à mesure qu'ils apparaissent :</p>")
                    .append(tableauCapital(alertables));
        }
        return envoyer(JOB_CAPITAL, dsig, sujet, pied(h, CAPITAL).toString(), toutes.size());
    }

    private int alerter(String volet, List<CreditClotureResteDuDto> nouvelles) {
        if (SANS.equals(volet)) {
            List<Destinataire> habilites = destinatairesHabilites();
            if (habilites.isEmpty()) {
                log.warn("[CREDIT SANS ECHEANCIER] Aucun destinataire habilite avec e-mail : {} credit(s) non signale(s)",
                        nouvelles.size());
                return 0;
            }
            String objet = nouvelles.size() + " crédit(s) vivant(s) sans échéancier — "
                    + LocalDateTime.now().format(FMT_HEURE);
            StringBuilder corps = entete(nouvelles.size() + " crédit(s) vivant(s) dont le solde n'a plus d'échéance",
                    "Relevé dans la base de production le " + LocalDateTime.now().format(FMT_HEURE)
                            + ". L'anomalie naît à un paiement : c'est juste après qu'elle se corrige le mieux.");
            corps.append(tableauSans(nouvelles));
            return envoyer(JOB_SANS, habilites, objet, pied(corps, SANS).toString(), nouvelles.size());
        }
        if (CAPITAL.equals(volet)) {
            List<Destinataire> habilites = destinatairesHabilites();
            if (habilites.isEmpty()) {
                log.warn("[CREDIT CAPITAL NON ENCAISSE] Aucun destinataire habilite avec e-mail : {} credit(s) non signale(s)",
                        nouvelles.size());
                return 0;
            }
            String objet = nouvelles.size() + " crédit(s) clos, capital non encaissé — "
                    + LocalDateTime.now().format(FMT_HEURE);
            StringBuilder corps = entete(nouvelles.size() + " crédit(s) clos dont le capital n'a pas été encaissé en totalité",
                    "Relevé dans la base de production le " + LocalDateTime.now().format(FMT_HEURE)
                            + ". Le crédit vient d'être clos : c'est le moment où le dossier se reconstitue le mieux.");
            corps.append(tableauCapital(nouvelles));
            return envoyer(JOB_CAPITAL, habilites, objet, pied(corps, CAPITAL).toString(), nouvelles.size());
        }
        List<Destinataire> dsig = destinatairesHabilites();
        if (dsig.isEmpty()) {
            log.warn("[CREDIT CLOTURE] Aucun destinataire habilite avec e-mail : {} credit(s) non signale(s)",
                    nouvelles.size());
            return 0;
        }
        String sujet = nouvelles.size() + " crédit(s) clôturé(s) avec reste dû — "
                + LocalDateTime.now().format(FMT_HEURE);
        StringBuilder h = entete(nouvelles.size() + " crédit(s) clôturé(s) par SAF avec un reste dû",
                "Relevé dans la base de production le " + LocalDateTime.now().format(FMT_HEURE)
                        + ". Juste après la clôture, l'argent est souvent encore sur le compte de remboursement.");
        h.append(tableau(nouvelles));
        return envoyer(JOB, dsig, sujet, pied(h, CLOTURE).toString(), nouvelles.size());
    }

    private int envoyer(String job, List<Destinataire> dsig, String sujet, String corps, int nbLignes) {
        for (Destinataire d : dsig) {
            publisher.publishEvent(new Event(EventType.PORTEFEUILLE_ALERTE, Map.of(
                    "email", d.email(), "sujet", sujet, "corpsHtml", corps)));
            journal.envoi(job, "EMAIL", d.email(), d.userId(), "DSIG", null, sujet, nbLignes);
        }
        return dsig.size();
    }

    private static StringBuilder entete(String titre, String sous) {
        return new StringBuilder()
                .append("<div style='font-family:Arial,sans-serif;color:#1F2921;font-size:14px'>")
                .append("<h2 style='color:#B3261E;margin:0 0 4px'>").append(titre).append("</h2>")
                .append("<p style='color:#5C6B60;margin:0 0 14px'>").append(sous).append("</p>");
    }

    private static StringBuilder pied(StringBuilder h, String volet) {
        if (CAPITAL.equals(volet)) {
            return h.append("<p style='color:#5C6B60;font-size:12px;margin-top:14px'>")
                    .append("Ces crédits sont clos dans SAF et leur plan n'a plus d'échéance ouverte, mais le capital décaissé ")
                    .append("n'apparaît encaissé en totalité ni dans les reçus ni dans les mouvements. ")
                    .append("Le « capital non encaissé » est le montant décaissé moins le plus grand des deux totaux : ")
                    .append("aucun des deux historiques de SAF n'étant complet, un crédit n'est retenu que si les deux concordent. ")
                    .append("Chaque ligne est à vérifier sur pièces avant toute écriture. La régularisation se fait dans SAF.</p></div>");
        }
        if (SANS.equals(volet)) {
            return h.append("<p style='color:#5C6B60;font-size:12px;margin-top:14px'>")
                    .append("Ces crédits sont vivants dans SAF et portent un solde, mais leur plan de paiement n'a plus ")
                    .append("d'échéance pour l'appeler : ils ne paraissent jamais en retard et personne n'est relancé. ")
                    .append("Le « capital sans échéance » est le solde du crédit moins le capital des échéances encore ouvertes. ")
                    .append("La régularisation se fait dans SAF. Le passage suivant la constatera.</p></div>");
        }
        return h.append("<p style='color:#5C6B60;font-size:12px;margin-top:14px'>")
                .append("SAF a clôturé ces crédits lors d'un paiement qui ne couvrait pas la somme due : ")
                .append("leurs échéances restent ouvertes. La régularisation se fait dans SAF : digi lit la base, ")
                .append("il n'y écrit pas. Le passage suivant constatera la régularisation.</p></div>");
    }

    /**
     * Le detail ligne a ligne, commun a l'etat des lieux et aux alertes : agence, numero, client,
     * montant du credit, reste capital, reste interets, date de cloture, et les deux indicateurs.
     */
    static String tableau(List<CreditClotureResteDuDto> lignes) {
        StringBuilder h = new StringBuilder("<table style='border-collapse:collapse;font-size:13px'><tr>");
        for (String e : new String[]{"Point de service", "Crédit", "Client", "Nature",
                "Montant du crédit (GNF)", "Reste capital (GNF)", "Reste intérêts (GNF)", "Clôturé le",
                "Prélèvement partiel", "Récupérable sur le compte"}) {
            h.append(th(e));
        }
        h.append("</tr>");
        for (CreditClotureResteDuDto c : lignes.size() > MAX_LIGNES_COURRIEL
                ? lignes.subList(0, MAX_LIGNES_COURRIEL) : lignes) {
            h.append("<tr>")
                    .append(cell(nvl(c.getDesAgencia()) + " (" + nvl(c.getCodAgencia()) + ")"))
                    .append(cell(String.valueOf(c.getNumCredito())))
                    .append(cell(nvl(c.getNomCliente()) + " (" + nvl(c.getCodCliente()) + ")"))
                    .append("<td style='border:1px solid #D8DED8;padding:4px 8px;color:#B3261E;font-weight:bold'>")
                    .append(libelleFamille(c.getFamille())).append("</td>")
                    .append(cell(montant(c.getMonCredito())))
                    .append(cell(montant(c.getResteCapital())))
                    .append(cell(montant(c.getResteInterets())))
                    .append(cell(date(c.getFecCancelacion())))
                    .append(cell(c.isPrelevementPartiel() ? "Oui" : "Non"))
                    .append(c.isRecuperableSurCompte()
                            ? "<td style='border:1px solid #D8DED8;padding:4px 8px;color:#1E7B34;font-weight:bold'>Oui — "
                                    + montant(c.getSoldeCompteRemb()) + "</td>"
                            : cell("Non"))
                    .append("</tr>");
        }
        h.append("</table>");
        if (lignes.size() > MAX_LIGNES_COURRIEL) {
            h.append("<p style='color:#5C6B60;font-size:12px'>").append(lignes.size() - MAX_LIGNES_COURRIEL)
                    .append(" autre(s) ligne(s) non détaillée(s) ici.</p>");
        }
        return h.toString();
    }

    /**
     * Le detail du second volet : ce que SAF affiche comme solde, ce que le plan appelle encore,
     * et l'etat du plan (lignes presentes sur echeances prevues, derniere echeance).
     */
    static String tableauSans(List<CreditClotureResteDuDto> lignes) {
        StringBuilder h = new StringBuilder("<table style='border-collapse:collapse;font-size:13px'><tr>");
        for (String e : new String[]{"Point de service", "Crédit", "Client", "Nature",
                "Montant du crédit (GNF)", "Solde SAF (GNF)", "Capital sans échéance (GNF)",
                "Plan (lignes / prévues)", "Dernière échéance", "Dernière fermeture", "Saisi par"}) {
            h.append(th(e));
        }
        h.append("</tr>");
        for (CreditClotureResteDuDto c : lignes.size() > MAX_LIGNES_COURRIEL
                ? lignes.subList(0, MAX_LIGNES_COURRIEL) : lignes) {
            h.append("<tr>")
                    .append(cell(nvl(c.getDesAgencia()) + " (" + nvl(c.getCodAgencia()) + ")"))
                    .append(cell(String.valueOf(c.getNumCredito())))
                    .append(cell(nvl(c.getNomCliente()) + " (" + nvl(c.getCodCliente()) + ")"))
                    .append("<td style='border:1px solid #D8DED8;padding:4px 8px;color:#B3261E;font-weight:bold'>")
                    .append(libelleFamille(c.getFamille())).append("</td>")
                    .append(cell(montant(c.getMonCredito())))
                    .append(cell(montant(c.getMonSaldo())))
                    .append(cell(montant(c.getResteCapital())))
                    .append(cell((c.getNbLignesPlan() == null ? "0" : c.getNbLignesPlan())
                            + " / " + (c.getNbEcheancesPrevues() == null ? "?" : c.getNbEcheancesPrevues())))
                    .append(cell(date(c.getDerniereEcheance())))
                    .append(cell(date(c.getDerniereFermeture())))
                    // L'agent de credit (COD_OFICIAL) est vide dans SAF pour ces credits : l'usager
                    // de saisie est le seul nom que la base donne.
                    .append(cell(usager(c.getSaisiPar(), c.getNomSaisiPar())))
                    .append("</tr>");
        }
        h.append("</table>");
        if (lignes.size() > MAX_LIGNES_COURRIEL) {
            h.append("<p style='color:#5C6B60;font-size:12px'>").append(lignes.size() - MAX_LIGNES_COURRIEL)
                    .append(" autre(s) ligne(s) non détaillée(s) ici.</p>");
        }
        return h.toString();
    }

    /**
     * Le detail du troisieme volet : ce qui a ete decaisse, ce que chacun des deux temoins montre
     * encaisse, et ce qui manque.
     */
    static String tableauCapital(List<CreditClotureResteDuDto> lignes) {
        StringBuilder h = new StringBuilder("<table style='border-collapse:collapse;font-size:13px'><tr>");
        for (String e : new String[]{"Point de service", "Crédit", "Client", "Nature",
                "Montant décaissé (GNF)", "Capital des reçus (GNF)", "Capital des mouvements (GNF)",
                "Capital non encaissé (GNF)", "Clôturé le", "Dernier reçu", "Saisi par"}) {
            h.append(th(e));
        }
        h.append("</tr>");
        for (CreditClotureResteDuDto c : lignes.size() > MAX_LIGNES_COURRIEL
                ? lignes.subList(0, MAX_LIGNES_COURRIEL) : lignes) {
            h.append("<tr>")
                    .append(cell(nvl(c.getDesAgencia()) + " (" + nvl(c.getCodAgencia()) + ")"))
                    .append(cell(String.valueOf(c.getNumCredito())))
                    .append(cell(nvl(c.getNomCliente()) + " (" + nvl(c.getCodCliente()) + ")"))
                    .append("<td style='border:1px solid #D8DED8;padding:4px 8px;color:#B3261E;font-weight:bold'>")
                    .append(libelleFamille(c.getFamille())).append("</td>")
                    .append(cell(montant(c.getMonDecaisse())))
                    .append(cell(montant(c.getCapitalPaye())))
                    .append(cell(montant(c.getCapitalMouvements())))
                    .append(cell(montant(c.getResteCapital())))
                    .append(cell(date(c.getFecCancelacion())))
                    .append(cell(date(c.getDernierRecu())))
                    .append(cell(usager(c.getSaisiPar(), c.getNomSaisiPar())))
                    .append("</tr>");
        }
        h.append("</table>");
        if (lignes.size() > MAX_LIGNES_COURRIEL) {
            h.append("<p style='color:#5C6B60;font-size:12px'>").append(lignes.size() - MAX_LIGNES_COURRIEL)
                    .append(" autre(s) ligne(s) non détaillée(s) ici.</p>");
        }
        return h.toString();
    }

    static String libelleFamille(String famille) {
        String f = famille == null ? "" : famille.trim().toUpperCase();
        return switch (f) {
            case CreditClotureResteDuDto.REFINANCEMENT_PROBABLE -> "Refinancement probable";
            case CreditClotureResteDuDto.CLOTURE_SANS_PAIEMENT -> "Clôturé sans paiement";
            case CreditClotureResteDuDto.CAPITAL_NON_REMBOURSE -> "Capital non remboursé";
            case CreditClotureResteDuDto.INTERETS_NON_ENCAISSES -> "Intérêts non encaissés";
            case CreditClotureResteDuDto.PLAN_NON_MIS_A_JOUR -> "Plan non mis à jour";
            case CreditClotureResteDuDto.PAYE_NON_SOLDE -> "Payé mais non soldé";
            case CreditClotureResteDuDto.PLAN_AMPUTE -> "Échéances manquantes";
            case CreditClotureResteDuDto.ECHEANCES_FERMEES -> "Échéances fermées, capital dû";
            case CreditClotureResteDuDto.ECHEANCES_A_ZERO -> "Échéances ouvertes à zéro";
            case CreditClotureResteDuDto.PLAN_EPUISE -> "Plan arrêté avant le terme";
            case CreditClotureResteDuDto.ECHEANCE_NON_ENCAISSEE -> "Échéance non encaissée, clôture anticipée";
            case CreditClotureResteDuDto.CLOS_SANS_PAIEMENT -> "Clos sans paiement";
            case CreditClotureResteDuDto.PLAN_SOLDE_CAPITAL_DU -> "Capital non encaissé, plan soldé";
            default -> f.isEmpty() ? "(inconnue)" : f;
        };
    }

    private static List<CompteurDto> groupes(List<Groupe> groupes, boolean familles) {
        return groupes.stream().map(g -> CompteurDto.builder()
                        .cle(g.cle())
                        .libelle(familles ? libelleFamille(g.cle())
                                : g.libelle() == null || g.libelle().isBlank() ? g.cle() : g.libelle())
                        .nb(g.nb()).nbATraiter(g.nbATraiter()).nbRecuperables(g.nbRecuperables())
                        .resteTotal(g.resteTotal()).resteCapital(g.resteCapital())
                        .soldeSaf(g.soldeSaf())
                        .build())
                .toList();
    }

    private static LigneDto ligne(Ligne l) {
        return LigneDto.builder()
                .id(l.id()).codAgencia(l.codAgencia()).desAgencia(l.desAgencia())
                .numCredito(l.numCredito()).codCliente(l.codCliente()).nomCliente(l.nomCliente())
                .tipCredito(l.tipCredito()).monCredito(l.monCredito())
                .fecApertura(l.fecApertura()).fecVencimiento(l.fecVencimiento())
                .fecCancelacion(l.fecCancelacion()).idCuenta(l.idCuenta())
                .nbEcheances(l.nbEcheances()).resteCapital(l.resteCapital())
                .resteInterets(l.resteInterets()).resteAutres(l.resteAutres()).resteTotal(l.resteTotal())
                .capitalPaye(l.capitalPaye()).nbPaiements(l.nbPaiements())
                .typeDerniereOp(l.typeDerniereOp())
                .libelleDerniereOp(CreditClotureResteDuRegle.libelleOperation(l.typeDerniereOp()))
                .dateDerniereOp(l.dateDerniereOp()).montantDerniereOp(l.montantDerniereOp())
                .agenceDerniereOp(l.agenceDerniereOp())
                .prelevementDu(l.prelevementDu()).prelevementPaye(l.prelevementPaye())
                .creditSuivant(l.creditSuivant()).soldeCompteRemb(l.soldeCompteRemb())
                .famille(l.famille()).familleLibelle(libelleFamille(l.famille()))
                .prelevementPartiel(l.prelevementPartiel()).recuperableSurCompte(l.recuperableSurCompte())
                .saisiPar(l.saisiPar()).nomSaisiPar(l.nomSaisiPar()).dateSaisie(l.dateSaisie())
                .agentCredit(l.agentCredit()).nomAgentCredit(l.nomAgentCredit())
                .detecteAt(l.detecteAt()).dernierVuAt(l.dernierVuAt())
                .familleChangeeAt(l.familleChangeeAt()).signaleAt(l.signaleAt())
                .corrigeAt(l.corrigeAt()).fermetureMotif(l.fermetureMotif())
                .resteALaCorrection(l.resteALaCorrection()).familleALaCorrection(l.familleALaCorrection())
                .verifieSafAt(l.verifieSafAt()).verificationConclusion(l.verificationConclusion())
                .verificationLibelle(libelleVerification(l.verificationConclusion()))
                .traitePar(l.traitePar()).traiteAt(l.traiteAt()).commentaire(l.commentaire())
                .joursDepuisPriseEnCharge(l.traiteAt() == null ? null
                        : java.time.Duration.between(l.traiteAt(), java.time.OffsetDateTime.now()).toDays())
                .estATraiter(l.aTraiter())
                .volet(CreditClotureResteDuRepository.volet(l.volet())).indEstado(l.indEstado())
                .monSaldo(l.monSaldo()).nbLignesPlan(l.nbLignesPlan())
                .nbEcheancesPrevues(l.nbEcheancesPrevues()).capitalOuvert(l.capitalOuvert())
                .derniereEcheance(l.derniereEcheance()).derniereFermeture(l.derniereFermeture())
                .monDecaisse(l.monDecaisse()).capitalMouvements(l.capitalMouvements())
                .dernierRecu(l.dernierRecu()).typeDernierRecu(l.typeDernierRecu())
                .libelleDernierRecu(l.typeDernierRecu() == null ? null
                        : CreditClotureResteDuRegle.libelleOperation(l.typeDernierRecu()))
                .capitalPlanFerme(l.capitalPlanFerme())
                .build();
    }

    private static String th(String v) {
        return "<th style='border:1px solid #D8DED8;padding:4px 8px;background:#FBECEA;text-align:left'>"
                + v + "</th>";
    }

    private static String cell(String v) {
        return "<td style='border:1px solid #D8DED8;padding:4px 8px'>" + v + "</td>";
    }

    private static String montant(BigDecimal v) {
        return v == null ? "0" : NumberFormat.getIntegerInstance(Locale.FRANCE).format(v.longValue());
    }

    private static String date(LocalDate d) {
        return d == null ? "" : d.format(FMT);
    }

    private static String nvl(String s) {
        return s == null ? "" : s;
    }

    /** L'usager SAF : le nom, puis le code entre parentheses ; le code seul si le nom est inconnu. */
    private static String usager(String code, String nom) {
        if (code == null || code.isBlank()) {
            return nom == null || nom.isBlank() ? "" : nom;
        }
        return nom == null || nom.isBlank() ? code : nom + " (" + code + ")";
    }
}
