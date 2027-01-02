package io.digiservices.ecreditservice.service;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import io.digiservices.ecreditservice.dto.ReconstitutionPlanDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.AlerteJournalRepository;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanSuiviRepository;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanSuiviRepository.Cle;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanSuiviRepository.Controle;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanSuiviRepository.Ligne;
import io.digiservices.ecreditservice.utils.ReconstitutionPlanCalculateur;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Reconstitution du plan d'un credit de SAF, lot 3 : la liste de travail (DSIG, 02/01/2027).
 *
 * <p>La liste n'est pas une nouvelle detection. Ce sont les credits vivants sans echeancier que
 * digi releve deja chaque heure dans SAF (volet SANS_ECHEANCIER de {@code credit_cloture_anomalie}).
 * Ce service y ajoute le CONTROLE : pour chaque credit, l'apercu de la reconstitution est joue sans
 * rien ecrire, et digi garde son verdict (reconstituable, ou bloque et par quel controle). L'equipe
 * sait ainsi par ou commencer, sans ouvrir les credits un par un.</p>
 *
 * <p>Le controle lit SAF credit par credit, en production, avec une courte pause entre deux : une
 * fois par jour pour les credits jamais controles, controles depuis plus d'une semaine ou dont le
 * solde a bouge, et a la demande de l'equipe pour toute la liste. Il ne tourne pas pendant la
 * cloture de SAF et s'arrete de lui-meme si SAF cesse de repondre.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReconstitutionPlanListeService {

    static final String JOB = "RECONSTITUTION_CONTROLE";
    static final String RECONSTITUABLE = "RECONSTITUABLE";
    static final String BLOQUE = "BLOQUE";
    static final String RIEN_A_ECRIRE = "RIEN_A_ECRIRE";
    static final int MOTIF_MIN = 10;
    /** Au-dela de ce nombre de lectures de SAF sans reponse a la suite, le passage s'arrete. */
    static final int ECHECS_DE_SUITE_MAX = 5;

    private final ReconstitutionPlanService lecture;
    private final ReconstitutionPlanSuiviRepository repository;
    private final AlerteJournalRepository journal;
    private final DonneesSafService donneesSaf;
    private final HabilitationService habilitations;
    private final UserClient userClient;

    @Value("${ecredit.reconstitution.controle.actif:true}")
    private boolean controleActif;
    /** Un controle plus ancien est rejoue au passage quotidien. */
    @Value("${ecredit.reconstitution.controle.validite-jours:7}")
    private int validiteJours;
    @Value("${ecredit.reconstitution.controle.max:600}")
    private int maxParPassage;
    @Value("${ecredit.reconstitution.controle.pause-ms:150}")
    private long pauseMs;

    private final AtomicBoolean enCours = new AtomicBoolean();
    private volatile Avancement avancement;

    /** Ou en est le passage en cours, ou ce qu'a donne le dernier. */
    public record Avancement(boolean enCours, int total, int faits, int sansReponse, OffsetDateTime debut,
                             OffsetDateTime fin, String lancePar, String message) {
    }

    /** Une ligne de la liste, avec l'etat que l'ecran affiche. */
    public record LigneListe(Ligne credit, String etat) {
    }

    public record Compteur(String cle, long nombre) {
    }

    public record ParProduit(String produit, long total, long reconstituables, long bloques) {
    }

    // ------------------------------------------------------------------ la liste

    /** La liste de travail, ses compteurs, et l'etat du controle. */
    public Map<String, Object> liste(String uuid) {
        exigerOperationnel(uuid);
        List<LigneListe> lignes = repository.liste().stream().map(l -> new LigneListe(l, etat(l))).toList();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("lignes", lignes);
        m.put("parEtat", parEtat(lignes));
        m.put("bloquants", bloquants(lignes));
        m.put("parProduit", parProduit(lignes));
        m.put("controle", etatDuControle());
        return m;
    }

    /**
     * L'etat d'une ligne, dans l'ordre ou il faut le lire : une decision de l'equipe d'abord,
     * puis une demande en cours, puis ce que dit le controle.
     */
    static String etat(Ligne l) {
        if (l.ecarteAt() != null) {
            return "ECARTE";
        }
        String demande = l.demandeStatut();
        if ("DEMANDEE".equals(demande) || "EN_COURS".equals(demande)) {
            return "EN_DEMANDE";
        }
        if ("A_VERIFIER".equals(demande)) {
            return "A_VERIFIER";
        }
        // Reconstitue mais toujours releve en anomalie : le prochain passage horaire le sortira,
        // ou bien le plan est complet et le credit garde une autre anomalie
        if ("RECONSTITUE".equals(demande) && (l.controleAt() == null || l.controleAt().isBefore(l.demandeAt()))) {
            return "RECONSTITUE";
        }
        return l.verdict() == null ? "NON_CONTROLE" : l.verdict();
    }

    static List<Compteur> parEtat(List<LigneListe> lignes) {
        Map<String, Long> m = new LinkedHashMap<>();
        for (String e : List.of(RECONSTITUABLE, "EN_DEMANDE", "RECONSTITUE", "A_VERIFIER", BLOQUE, RIEN_A_ECRIRE,
                "NON_CONTROLE", "ECARTE")) {
            m.put(e, 0L);
        }
        lignes.forEach(l -> m.merge(l.etat(), 1L, Long::sum));
        return m.entrySet().stream().map(e -> new Compteur(e.getKey(), e.getValue())).toList();
    }

    /** Les controles qui bloquent, du plus frequent au plus rare : ce qu'il faut lever pour avancer. */
    static List<Compteur> bloquants(List<LigneListe> lignes) {
        Map<String, Long> m = new TreeMap<>();
        for (LigneListe l : lignes) {
            if (BLOQUE.equals(l.etat())) {
                m.merge(l.credit().bloquant() == null ? "(non précisé)" : l.credit().bloquant(), 1L, Long::sum);
            }
        }
        return m.entrySet().stream().map(e -> new Compteur(e.getKey(), e.getValue()))
                .sorted(Comparator.comparingLong(Compteur::nombre).reversed()).toList();
    }

    /** La liste par produit : aucun n'est impose depuis la V3.7 du script, tous se controlent. */
    static List<ParProduit> parProduit(List<LigneListe> lignes) {
        Map<String, long[]> m = new TreeMap<>();
        for (LigneListe l : lignes) {
            String produit = l.credit().tipCredito() == null ? "?" : String.valueOf(l.credit().tipCredito());
            long[] c = m.computeIfAbsent(produit, k -> new long[3]);
            c[0]++;
            if (RECONSTITUABLE.equals(l.credit().verdict())) {
                c[1]++;
            } else if (BLOQUE.equals(l.credit().verdict())) {
                c[2]++;
            }
        }
        return m.entrySet().stream()
                .map(e -> new ParProduit(e.getKey(), e.getValue()[0], e.getValue()[1], e.getValue()[2]))
                .sorted(Comparator.comparingLong(ParProduit::total).reversed()).toList();
    }

    private Avancement etatDuControle() {
        Avancement a = avancement;
        if (a != null) {
            return a;
        }
        OffsetDateTime dernier = repository.dernierControle();
        return new Avancement(false, 0, 0, 0, null, dernier, null, dernier == null ? "Aucun contrôle encore" : null);
    }

    // ------------------------------------------------------------------ le controle

    /** Une fois par jour, a 7 h 50 GMT, entre deux passages horaires des alertes de SAF. */
    @Scheduled(cron = "${ecredit.reconstitution.controle.cron:0 50 7 * * *}", zone = "GMT")
    public void controleQuotidien() {
        if (!controleActif) {
            return;
        }
        if (!enCours.compareAndSet(false, true)) {
            log.info("[RECONSTITUTION] Controle quotidien saute : un passage est deja en cours");
            return;
        }
        passer(false, "planificateur");
    }

    /** L'equipe relance le controle de toute la liste ; il tourne en tache de fond. */
    public Avancement lancer(String uuid) {
        User user = exigerOperationnel(uuid);
        if (!enCours.compareAndSet(false, true)) {
            throw new ApiException("Un contrôle de la liste est déjà en cours");
        }
        String par = nom(user);
        avancement = new Avancement(true, 0, 0, 0, OffsetDateTime.now(), null, par, "Démarrage");
        Thread t = new Thread(() -> passer(true, par), "reconstitution-controle");
        t.setDaemon(true);
        t.start();
        return avancement;
    }

    /**
     * Un passage du controle. {@code tout} : toute la liste, sinon seulement ce qui manque, a
     * vieilli ou a change de solde. L'appelant a deja pris le verrou {@code enCours}.
     */
    void passer(boolean tout, String par) {
        long debutMs = System.currentTimeMillis();
        OffsetDateTime debut = OffsetDateTime.now();
        int faits = 0;
        int sansReponse = 0;
        int total = 0;
        String message = null;
        try {
            if (donneesSaf.productionFermee()) {
                message = "SAF est en clôture : contrôle reporté";
                journal.execution(JOB, "IGNORE", 1, null, null, null, null, null, null,
                        System.currentTimeMillis() - debutMs, message);
                return;
            }
            List<Cle> aFaire = repository.aControler(tout ? debut : debut.minusDays(validiteJours), maxParPassage);
            total = aFaire.size();
            int deSuite = 0;
            for (Cle c : aFaire) {
                avancement = new Avancement(true, total, faits, sansReponse, debut, null, par, null);
                Controle controle = controler(c);
                if (controle == null) {
                    sansReponse++;
                    if (++deSuite >= ECHECS_DE_SUITE_MAX) {
                        message = "SAF ne répond plus : contrôle interrompu après " + faits + " crédit(s)";
                        break;
                    }
                } else {
                    deSuite = 0;
                    repository.enregistrer(controle, c.soldeReleve());
                    faits++;
                }
                pause();
            }
            if (message == null) {
                message = faits + " crédit(s) contrôlé(s)" + (sansReponse > 0 ? ", " + sansReponse + " sans réponse de SAF" : "");
            }
            log.info("[RECONSTITUTION] Controle de la liste ({}) : {} sur {}, {} sans reponse", par, faits, total, sansReponse);
            journal.execution(JOB, sansReponse > 0 && faits == 0 && total > 0 ? "ECHEC" : "SUCCES", 1, null, faits,
                    null, null, null, null, System.currentTimeMillis() - debutMs, message);
        } catch (Exception e) {
            message = "Contrôle interrompu : " + e.getMessage();
            log.warn("[RECONSTITUTION] Controle de la liste en echec : {}", e.getMessage());
            journal.execution(JOB, "ECHEC", 1, null, faits, null, null, null, null,
                    System.currentTimeMillis() - debutMs, e.getMessage());
        } finally {
            avancement = new Avancement(false, total, faits, sansReponse, debut, OffsetDateTime.now(), par, message);
            enCours.set(false);
        }
    }

    /** Le controle d'un credit ; null quand SAF n'a pas repondu (rien n'est alors garde). */
    Controle controler(Cle c) {
        PlanCreditSafDto saf;
        try {
            saf = lecture.lireSansPersonne(c.codAgencia(), c.numCredito());
        } catch (ApiException e) {
            if (ReconstitutionPlanService.SAF_MUET.equals(e.getMessage())) {
                return null;
            }
            // Introuvable, ou plusieurs credits sous le meme numero : un constat, pas une panne
            return new Controle(c.codAgencia(), c.numCredito(), BLOQUE, 1, 0, "Lecture du crédit", e.getMessage(),
                    null, null, null, null, null);
        }
        try {
            return conclure(ReconstitutionPlanCalculateur.reconstituer(saf, LocalDate.now()));
        } catch (RuntimeException e) {
            log.warn("[RECONSTITUTION] Calcul impossible pour {}/{} : {}", c.codAgencia(), c.numCredito(), e.toString());
            return new Controle(c.codAgencia(), c.numCredito(), BLOQUE, 1, 0, "Calcul du plan",
                    "Le plan n'a pas pu être calculé (" + e.getClass().getSimpleName() + ")", null, null,
                    saf.getCantCuotas(), null, saf.getTipCredito());
        }
    }

    /** Ce qu'un apercu conclut pour la liste de travail. */
    static Controle conclure(ReconstitutionPlanDto a) {
        ReconstitutionPlanDto.Credit cr = a.getCredit();
        String verdict;
        String bloquant = null;
        String constat = null;
        if (a.getNbBloquants() > 0 || !a.isCalculable()) {
            verdict = BLOQUE;
            ReconstitutionPlanDto.Controle premier = a.getControles() == null ? null : a.getControles().stream()
                    .filter(c -> ReconstitutionPlanDto.BLOQUANT.equals(c.getNiveau())).findFirst().orElse(null);
            bloquant = premier == null ? "Plan non calculable" : premier.getControle();
            constat = premier == null ? null : premier.getConstat();
        } else if (a.getLignesAjoutees() == 0 && a.getLignesModifiees() == 0) {
            verdict = RIEN_A_ECRIRE;
        } else {
            verdict = RECONSTITUABLE;
        }
        return new Controle(cr.getCodAgencia() == null ? null : cr.getCodAgencia().trim(), cr.getNumCredito(), verdict,
                a.getNbBloquants(), a.getNbAttentions(), bloquant, constat, a.getLignesAjoutees(),
                a.getLignesModifiees(), cr.getCantCuotas(), a.getEcheancesSelonDuree(), cr.getTipCredito());
    }

    private void pause() {
        if (pauseMs <= 0) {
            return;
        }
        try {
            Thread.sleep(pauseMs);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ------------------------------------------------------------------ ecarter, remettre

    /** Ecarte un credit de la liste : il reste releve par digi, mais ne compte plus dans le travail a faire. */
    public void ecarter(String uuid, String agence, Long credit, String motif) {
        User user = exigerOperationnel(uuid);
        String motifNet = motif == null ? "" : motif.trim();
        if (motifNet.length() < MOTIF_MIN) {
            throw new ApiException("Le motif est obligatoire (" + MOTIF_MIN + " caractères au moins)");
        }
        String codAgencia = agence == null ? "" : agence.trim();
        if (credit == null || !repository.dansLaListe(codAgencia, credit)) {
            throw new ApiException("Ce crédit n'est pas dans la liste de travail");
        }
        repository.ecarter(codAgencia, credit, user.getUserId(), nom(user), motifNet);
        log.warn("[RECONSTITUTION] Credit {}/{} ECARTE de la liste de travail par {} ({}) : {}", codAgencia, credit,
                nom(user), uuid, motifNet);
    }

    public void remettre(String uuid, String agence, Long credit) {
        User user = exigerOperationnel(uuid);
        String codAgencia = agence == null ? "" : agence.trim();
        if (credit == null || !repository.remettre(codAgencia, credit)) {
            throw new ApiException("Ce crédit n'est pas écarté de la liste de travail");
        }
        log.warn("[RECONSTITUTION] Credit {}/{} REMIS dans la liste de travail par {} ({})", codAgencia, credit,
                nom(user), uuid);
    }

    private User exigerOperationnel(String uuid) {
        User user = userClient.getUserByUuid(uuid);
        if (user == null || !habilitations.estOperationnelDsig(uuid)) {
            throw new ApiException("La liste de travail de la reconstitution est réservée à l'équipe opérationnelle de la DSIG");
        }
        return user;
    }

    private static String nom(User user) {
        return ((user.getFirstName() == null ? "" : user.getFirstName()) + " "
                + (user.getLastName() == null ? "" : user.getLastName())).trim();
    }
}
