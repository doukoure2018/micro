package io.digiservices.ecreditservice.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.PlanCreditEcritureDto;
import io.digiservices.clients.portefeuille.PlanCreditEcritureResultat;
import io.digiservices.clients.portefeuille.PlanCreditLignes;
import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import io.digiservices.ecreditservice.dto.ReconstitutionPlanDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanRepository;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanRepository.Complete;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanRepository.Demande;
import io.digiservices.ecreditservice.repository.ReconstitutionPlanRepository.Ligne;
import io.digiservices.ecreditservice.utils.ReconstitutionPlanCalculateur;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reconstitution du plan d'un credit de SAF, lot 2 : digi ECRIT dans PR.PR_PLAN_PAGOS
 * (DSIG, 02/01/2027).
 *
 * <p>Deux personnes de l'equipe operationnelle de la DSIG, toujours dans cet ordre :</p>
 * <ol>
 *   <li>la premiere DEMANDE : SAF est lu, les controles du script V3.6 sont rejoues, et digi garde
 *       le plan tel que SAF le porte et le plan a ecrire. Rien n'est ecrit dans SAF ;</li>
 *   <li>la seconde VALIDE en retapant le numero du credit : SAF est relu, et si le credit n'est
 *       plus celui de la demande (une ligne, le solde, un remboursement), la demande est perimee.
 *       Sinon ebanking ecrit, tout ou rien, puis SAF est relu : c'est cette relecture qui fait foi ;</li>
 *   <li>le plan peut etre REMIS A SON ETAT INITIAL tant que le credit est reste tel que digi l'a
 *       laisse.</li>
 * </ol>
 *
 * <p>Eteint tant que la cle interne n'est pas configuree. Les remboursements sont ceux de
 * PR.PR_MOVIMIENTOS (decision du 02/01/2027) : la comptabilite n'est pas lue.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReconstitutionPlanEcritureService {

    static final int MOTIF_MIN = 10;
    static final int JOURNAL_MAX = 200;
    private static final TypeReference<List<Map<String, String>>> LIGNES = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> NOMS = new TypeReference<>() {
    };
    private static final TypeReference<Map<String, String>> TYPES = new TypeReference<>() {
    };

    private final ReconstitutionPlanService lecture;
    private final ReconstitutionPlanRepository repository;
    private final EbankingPortefeuilleClient portefeuilleClient;
    private final UserClient userClient;
    private final SlackNotifier slack;
    private final ObjectMapper objectMapper;
    private final HabilitationService habilitations;

    /** Cle interne partagee avec ebanking ; vide = ecriture eteinte. */
    @Value("${ecredit.reconstitution.cle:${SAF_RECONSTITUTION_CLE:}}")
    private String cle;

    /** Le nombre d'ecritures qu'une journee peut porter, toutes personnes confondues. */
    @Value("${ecredit.reconstitution.plafond-jour:5}")
    private int plafondJour;

    public boolean actif() {
        return cle != null && !cle.isBlank();
    }

    /** Ce que l'ecran doit savoir pour montrer, ou non, les boutons. */
    public Map<String, Object> droits(String uuid) {
        boolean operationnel = false;
        try {
            operationnel = habilitations.estOperationnelDsig(uuid);
        } catch (Exception e) {
            log.warn("[RECONSTITUTION] Rattachement illisible pour {} : {}", uuid, e.getMessage());
        }
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("peutVoir", operationnel);
        d.put("ecriture", operationnel && actif());
        d.put("plafondJour", plafondJour);
        if (operationnel) {
            d.put("ecrituresDuJour", repository.ecrituresDuJour());
            try {
                User user = userClient.getUserByUuid(uuid);
                d.put("userId", user == null ? null : user.getUserId());
            } catch (Exception e) {
                log.warn("[RECONSTITUTION] Compte illisible pour {} : {}", uuid, e.getMessage());
            }
        }
        return d;
    }

    /**
     * Ce que le compte SAF de digi peut faire sur PR.PR_PLAN_PAGOS en production, et ce que le
     * catalogue dit de la table. Lecture seule ; carte vide si SAF ne repond pas.
     */
    public Map<String, Object> capacites(String uuid) {
        exigerOperationnel(uuid, "La reconstitution d'un plan");
        try {
            return portefeuilleClient.getCapaciteReconstitutionPlan();
        } catch (Exception e) {
            log.warn("[RECONSTITUTION] Capacites illisibles : {}", e.getMessage());
            return Map.of();
        }
    }

    /** Le journal : les demandes en attente en tete, puis les plus recentes. */
    public List<Ligne> journal(String uuid) {
        exigerOperationnel(uuid, "Le journal des reconstitutions");
        return repository.journal(JOURNAL_MAX);
    }

    // ------------------------------------------------------------------ 1. la demande

    /** Pose la demande de reconstitution d'un credit. Rien n'est ecrit dans SAF. */
    public Ligne demander(String uuid, String agence, Long credit, String motif) {
        exigerActif();
        User user = exigerOperationnel(uuid, "La reconstitution d'un plan");
        String motifNet = motif(motif);
        PlanCreditSafDto saf = lecture.lire(uuid, agence, credit);
        ReconstitutionPlanDto apercu = ReconstitutionPlanCalculateur.reconstituer(saf, LocalDate.now());
        String refus = refusDeLApercu(apercu);
        if (refus != null) {
            throw new ApiException(refus);
        }
        if (repository.vivante(saf.getCodAgencia(), saf.getNumCredito())) {
            throw new ApiException("Ce crédit a déjà une reconstitution en attente ou en cours");
        }
        BigDecimal[] mouvements = mouvements(saf);
        Long id;
        try {
            id = repository.demander(new Demande(saf.getCodEmpresa(), saf.getCodAgencia(), saf.getNumCredito(),
                    saf.getCodCliente(), saf.getNomCliente(), saf.getTipCredito(), saf.getIndEstado(),
                    saf.getMonCredito(), saf.getMonSaldo(), saf.getCantCuotas(), saf.getMouvements().size(),
                    mouvements[0], mouvements[1], saf.getLignes().size(), apercu.getLignesCompletes().size(),
                    apercu.getLignesAjoutees(), apercu.getLignesModifiees(), apercu.getNbAttentions(),
                    json(saf.getColonnes()), json(saf.getTypesColonnes()), json(saf.getLignes()),
                    json(apercu.getLignesCompletes()), json(apercu.getControles()), motifNet,
                    user.getUserId(), nom(user)));
        } catch (DuplicateKeyException e) {
            throw new ApiException("Ce crédit a déjà une reconstitution en attente ou en cours");
        }
        log.warn("[RECONSTITUTION] DEMANDE n° {} pour {}/{} par {} ({}) : {} ligne(s) a ajouter, {} a modifier",
                id, saf.getCodAgencia(), saf.getNumCredito(), nom(user), uuid, apercu.getLignesAjoutees(),
                apercu.getLignesModifiees());
        prevenir("Reconstitution d'un plan demandée", saf.getCodAgencia(), saf.getNumCredito(), nom(user),
                apercu.getLignesAjoutees() + " ligne(s) à ajouter, " + apercu.getLignesModifiees()
                        + " à modifier. En attente de la validation d'une seconde personne. Motif : " + motifNet);
        return repository.parId(id).orElseThrow();
    }

    /** Pourquoi cet apercu ne peut pas devenir une demande ; null s'il le peut. */
    static String refusDeLApercu(ReconstitutionPlanDto apercu) {
        if (apercu.getNbBloquants() > 0 || !apercu.isCalculable()) {
            String premier = apercu.getControles() == null ? null : apercu.getControles().stream()
                    .filter(c -> ReconstitutionPlanDto.BLOQUANT.equals(c.getNiveau()))
                    .map(c -> c.getControle() + " : " + c.getConstat()).findFirst().orElse(null);
            return "Ce crédit porte " + apercu.getNbBloquants() + " contrôle(s) bloquant(s) : il ne peut pas être reconstitué"
                    + (premier == null ? "" : " (" + premier + ")");
        }
        if (apercu.getLignesCompletes() == null || apercu.getLignesCompletes().isEmpty()) {
            return "Le plan reconstitué est vide : rien à écrire";
        }
        if (apercu.getLignesAjoutees() == 0 && apercu.getLignesModifiees() == 0) {
            return "Le plan de ce crédit est déjà complet : rien à écrire";
        }
        return null;
    }

    // ------------------------------------------------------------------ 2. la validation et l'ecriture

    /** La seconde personne valide : SAF est relu, puis ecrit, puis relu. */
    public Ligne valider(String uuid, Long id, Long numeroConfirme) {
        exigerActif();
        User user = exigerOperationnel(uuid, "La validation d'une reconstitution");
        Complete c = repository.complete(id).orElseThrow(() -> new ApiException("Demande introuvable"));
        Ligne l = c.ligne();
        if (!"DEMANDEE".equals(l.statut())) {
            throw new ApiException("Cette demande n'est plus en attente (statut actuel : " + l.statut() + ")");
        }
        if (user.getUserId() == null || user.getUserId().equals(l.demandeParUserId())) {
            throw new ApiException("La personne qui a demandé la reconstitution ne peut pas la valider : "
                    + "il faut une seconde personne de l'équipe");
        }
        if (numeroConfirme == null || !numeroConfirme.equals(l.numCredito())) {
            throw new ApiException("Le numéro retapé ne correspond pas au crédit " + l.numCredito());
        }
        int duJour = repository.ecrituresDuJour();
        if (duJour >= plafondJour) {
            throw new ApiException("Le plafond de " + plafondJour + " reconstitution(s) par jour est atteint : "
                    + "la validation reprendra demain");
        }
        List<String> colonnes = lire(c.colonnesJson(), NOMS);
        Map<String, String> types = lire(c.typesJson(), TYPES);
        List<Map<String, String>> avant = lire(c.planAvantJson(), LIGNES);
        List<Map<String, String>> cible = lire(c.planApresJson(), LIGNES);

        // 1. Relire SAF : le credit est-il encore celui de la demande ?
        PlanCreditSafDto saf = lecture.lire(uuid, l.codAgencia(), l.numCredito());
        String perime = ecartDepuis(c, c.indEstado(), avant, saf, colonnes, types);
        if (perime == null) {
            ReconstitutionPlanDto apercu = ReconstitutionPlanCalculateur.reconstituer(saf, LocalDate.now());
            perime = refusDeLApercu(apercu);
            if (perime == null) {
                String ecart = PlanCreditLignes.ecart(cible, apercu.getLignesCompletes(), colonnes, types);
                perime = ecart == null ? null : "le plan calculé aujourd'hui n'est plus celui de la demande (" + ecart + ")";
            }
        }
        if (perime != null) {
            repository.ecarter(id, "PERIMEE", user.getUserId(), nom(user), perime);
            log.warn("[RECONSTITUTION] Demande n° {} PERIMEE ({}/{}) : {}", id, l.codAgencia(), l.numCredito(), perime);
            throw new ApiException("La demande est périmée : " + perime
                    + ". Rien n'a été écrit. Refaites l'aperçu puis une nouvelle demande.");
        }

        // 2. Prendre la demande : une seule personne la valide, une seule fois
        if (!repository.prendre(id, user.getUserId(), nom(user))) {
            throw new ApiException("Cette demande vient d'être prise par une autre personne");
        }

        // 3. L'ecriture, qu'ebanking rejuge sous verrou
        PlanCreditEcritureResultat resultat = null;
        String erreurAppel = null;
        try {
            resultat = portefeuilleClient.ecrirePlanCredit(l.codAgencia(), l.numCredito(),
                    ecriture(c, c.indEstado(), colonnes, avant, cible, false), cle);
        } catch (Exception e) {
            erreurAppel = e.getMessage();
            log.error("[RECONSTITUTION] Appel SAF en erreur pour {}/{} : {}", l.codAgencia(), l.numCredito(), erreurAppel);
        }

        // 4. La relecture, qui fait foi
        List<Map<String, String>> relu;
        try {
            relu = lecture.lire(uuid, l.codAgencia(), l.numCredito()).getLignes();
        } catch (Exception e) {
            if (resultat != null && !resultat.isEcrit()) {
                return echec(id, l, uuid, resultat.getRefus());
            }
            repository.terminer(id, "A_VERIFIER", "SAF n'a pas pu être relu après l'écriture : " + e.getMessage());
            prevenir("⚠️ Reconstitution À VÉRIFIER", l.codAgencia(), l.numCredito(), nom(user),
                    "SAF n'a pas pu être relu après l'écriture. Contrôler le plan du crédit dans SAF.");
            throw new ApiException("SAF n'a pas pu être relu après l'écriture : vérifiez le plan du crédit dans SAF "
                    + "avant toute nouvelle tentative.");
        }
        String ecartCible = PlanCreditLignes.ecart(cible, relu, colonnes, types);
        if (ecartCible != null) {
            if (resultat != null && !resultat.isEcrit()) {
                return echec(id, l, uuid, resultat.getRefus());
            }
            if (PlanCreditLignes.ecart(avant, relu, colonnes, types) == null) {
                return echec(id, l, uuid, erreurAppel != null ? "SAF n'a pas répondu à l'écriture (" + erreurAppel + ")"
                        : "L'écriture n'apparaît pas dans SAF à la relecture");
            }
            String raison = "Le plan relu dans SAF n'est ni celui d'avant ni celui voulu (" + ecartCible + ")";
            repository.terminer(id, "A_VERIFIER", raison);
            prevenir("⚠️ Reconstitution À VÉRIFIER", l.codAgencia(), l.numCredito(), nom(user),
                    raison + ". Contrôler le plan du crédit dans SAF.");
            throw new ApiException(raison + " : vérifiez le plan du crédit dans SAF.");
        }

        repository.terminer(id, "RECONSTITUE", null);
        log.warn("[RECONSTITUTION] FAIT n° {} {}/{} : demande de {}, validation de {} ({}) : {} ligne(s) ajoutee(s), {} modifiee(s)",
                id, l.codAgencia(), l.numCredito(), l.demandeParNom(), nom(user), uuid, l.lignesAjoutees(), l.lignesModifiees());
        prevenir("Plan d'un crédit reconstitué dans SAF", l.codAgencia(), l.numCredito(), nom(user),
                l.lignesAjoutees() + " ligne(s) ajoutée(s), " + l.lignesModifiees() + " modifiée(s), plan de "
                        + l.lignesApres() + " ligne(s). Demande de " + l.demandeParNom() + ". Motif : " + l.motif());
        return repository.parId(id).orElseThrow();
    }

    private Ligne echec(Long id, Ligne l, String uuid, String raison) {
        repository.terminer(id, "ECHEC", raison);
        log.warn("[RECONSTITUTION] ECHEC n° {} {}/{} par {} : {}", id, l.codAgencia(), l.numCredito(), uuid, raison);
        throw new ApiException(raison + ". Rien n'a été écrit dans SAF.");
    }

    /** Ecarte une demande en attente. La personne qui l'a posee peut la retirer elle-meme. */
    public Ligne refuser(String uuid, Long id, String motif) {
        User user = exigerOperationnel(uuid, "Le refus d'une reconstitution");
        String motifNet = motif(motif);
        Ligne l = repository.parId(id).orElseThrow(() -> new ApiException("Demande introuvable"));
        if (!repository.ecarter(id, "REFUSEE", user.getUserId(), nom(user), motifNet)) {
            throw new ApiException("Cette demande n'est plus en attente (statut actuel : " + l.statut() + ")");
        }
        log.warn("[RECONSTITUTION] Demande n° {} REFUSEE ({}/{}) par {} ({})", id, l.codAgencia(), l.numCredito(), nom(user), uuid);
        prevenir("Reconstitution d'un plan refusée", l.codAgencia(), l.numCredito(), nom(user),
                "Rien n'a été écrit dans SAF. Motif : " + motifNet);
        return repository.parId(id).orElseThrow();
    }

    // ------------------------------------------------------------------ 3. le retour a l'etat initial

    /**
     * Remet le plan tel qu'il etait avant la reconstitution : les lignes modifiees retrouvent leurs
     * valeurs, les lignes ajoutees sont retirees. Accepte seulement si le credit est reste
     * exactement tel que digi l'a laisse : meme solde, meme plan, aucun remboursement nouveau.
     */
    public Ligne annuler(String uuid, Long id, String motif, Long numeroConfirme) {
        exigerActif();
        User user = exigerOperationnel(uuid, "Le retour à l'état initial");
        String motifNet = motif(motif);
        Complete c = repository.complete(id).orElseThrow(() -> new ApiException("Reconstitution introuvable"));
        Ligne l = c.ligne();
        if (!"RECONSTITUE".equals(l.statut())) {
            throw new ApiException("Seule une reconstitution effectuée peut être annulée (statut actuel : " + l.statut() + ")");
        }
        if (numeroConfirme == null || !numeroConfirme.equals(l.numCredito())) {
            throw new ApiException("Le numéro retapé ne correspond pas au crédit " + l.numCredito());
        }
        List<String> colonnes = lire(c.colonnesJson(), NOMS);
        Map<String, String> types = lire(c.typesJson(), TYPES);
        List<Map<String, String>> avant = lire(c.planAvantJson(), LIGNES);
        List<Map<String, String>> ecrit = lire(c.planApresJson(), LIGNES);

        PlanCreditSafDto saf = lecture.lire(uuid, l.codAgencia(), l.numCredito());
        String etat = saf.getIndEstado() == null ? "" : saf.getIndEstado().trim();
        String ecart = ecartDepuis(c, etat, ecrit, saf, colonnes, types);
        if (ecart != null) {
            throw new ApiException("Retour impossible : " + ecart + ". Le crédit a bougé depuis la reconstitution : "
                    + "la régularisation se fait dans SAF.");
        }

        PlanCreditEcritureResultat resultat = null;
        String erreurAppel = null;
        try {
            resultat = portefeuilleClient.ecrirePlanCredit(l.codAgencia(), l.numCredito(),
                    ecriture(c, etat, colonnes, ecrit, avant, true), cle);
        } catch (Exception e) {
            erreurAppel = e.getMessage();
            log.error("[RECONSTITUTION] Retour : appel SAF en erreur pour {}/{} : {}", l.codAgencia(), l.numCredito(), erreurAppel);
        }
        if (resultat != null && !resultat.isEcrit()) {
            log.warn("[RECONSTITUTION] RETOUR REFUSE n° {} {}/{} : {}", id, l.codAgencia(), l.numCredito(), resultat.getRefus());
            throw new ApiException(resultat.getRefus() + ". Rien n'a été modifié dans SAF.");
        }
        String ecartApres;
        try {
            ecartApres = PlanCreditLignes.ecart(avant, lecture.lire(uuid, l.codAgencia(), l.numCredito()).getLignes(), colonnes, types);
        } catch (Exception e) {
            ecartApres = "SAF n'a pas pu être relu (" + e.getMessage() + ")";
        }
        if (ecartApres != null) {
            String raison = erreurAppel != null ? "SAF n'a pas répondu au retour (" + erreurAppel + ")"
                    : "Le retour n'apparaît pas dans SAF à la relecture (" + ecartApres + ")";
            log.warn("[RECONSTITUTION] RETOUR NON CONSTATE n° {} {}/{} par {} : {}", id, l.codAgencia(), l.numCredito(), uuid, raison);
            prevenir("⚠️ Retour d'une reconstitution À VÉRIFIER", l.codAgencia(), l.numCredito(), nom(user),
                    raison + ". Contrôler le plan du crédit dans SAF.");
            throw new ApiException(raison + " : vérifiez le plan du crédit dans SAF.");
        }

        repository.annuler(id, user.getUserId(), nom(user), motifNet);
        log.warn("[RECONSTITUTION] RETOUR FAIT n° {} {}/{} par {} ({}) : plan remis a {} ligne(s)",
                id, l.codAgencia(), l.numCredito(), nom(user), uuid, l.lignesAvant());
        prevenir("Plan d'un crédit remis à son état initial dans SAF", l.codAgencia(), l.numCredito(), nom(user),
                "Plan revenu à " + l.lignesAvant() + " ligne(s) (" + l.lignesAjoutees() + " retirée(s), "
                        + l.lignesModifiees() + " remise(s)). Motif : " + motifNet);
        return repository.parId(id).orElseThrow();
    }

    // ------------------------------------------------------------------ outils

    /**
     * Ce qui, dans SAF, n'est plus ce que la demande a garde, en une phrase ; null si rien n'a
     * bouge. {@code etatAttendu} et {@code planAttendu} sont ceux de la demande avant l'ecriture,
     * ceux que digi a ecrits apres.
     */
    static String ecartDepuis(Complete c, String etatAttendu, List<Map<String, String>> planAttendu,
                              PlanCreditSafDto saf, List<String> colonnes, Map<String, String> types) {
        Ligne l = c.ligne();
        String etat = saf.getIndEstado() == null ? "" : saf.getIndEstado().trim();
        if (!etat.equals(etatAttendu == null ? "" : etatAttendu.trim())) {
            return "l'état du crédit est passé à " + etat;
        }
        if (saf.getMonSaldo() == null || saf.getMonSaldo().compareTo(l.monSaldo()) != 0) {
            return "le solde du crédit est de " + (saf.getMonSaldo() == null ? "(vide)" : saf.getMonSaldo().toPlainString())
                    + " au lieu de " + l.monSaldo().toPlainString();
        }
        if (saf.getCantCuotas() == null || saf.getCantCuotas() != l.cantCuotas()) {
            return "CANT_CUOTAS vaut " + saf.getCantCuotas() + " au lieu de " + l.cantCuotas();
        }
        BigDecimal[] mouvements = mouvements(saf);
        int nb = saf.getMouvements() == null ? 0 : saf.getMouvements().size();
        if (nb != c.nbMouvements() || mouvements[0].compareTo(c.capitalMouvements()) != 0
                || mouvements[1].compareTo(c.interetsMouvements()) != 0) {
            return "un remboursement a été enregistré (" + nb + " mouvement(s) au lieu de " + c.nbMouvements() + ")";
        }
        if (saf.getColonnes() == null || !saf.getColonnes().equals(colonnes)) {
            return "la structure de PR.PR_PLAN_PAGOS a changé";
        }
        String ecart = PlanCreditLignes.ecart(planAttendu, saf.getLignes(), colonnes, types);
        return ecart == null ? null : "le plan a changé dans SAF (" + ecart + ")";
    }

    /** Le capital et les interets des remboursements lus dans PR.PR_MOVIMIENTOS. */
    static BigDecimal[] mouvements(PlanCreditSafDto saf) {
        BigDecimal capital = BigDecimal.ZERO;
        BigDecimal interets = BigDecimal.ZERO;
        if (saf.getMouvements() != null) {
            for (PlanCreditSafDto.Mouvement m : saf.getMouvements()) {
                capital = capital.add(m.getMonPrincipal() == null ? BigDecimal.ZERO : m.getMonPrincipal());
                interets = interets.add(m.getMonInt() == null ? BigDecimal.ZERO : m.getMonInt());
            }
        }
        return new BigDecimal[]{capital, interets};
    }

    private static PlanCreditEcritureDto ecriture(Complete c, String etat, List<String> colonnes,
                                                  List<Map<String, String>> attendues, List<Map<String, String>> cibles,
                                                  boolean retour) {
        Ligne l = c.ligne();
        return PlanCreditEcritureDto.builder().codEmpresa(c.codEmpresa()).codAgencia(l.codAgencia())
                .numCredito(l.numCredito()).indEstado(etat).monSaldo(l.monSaldo()).cantCuotas(l.cantCuotas())
                .nbMouvements(c.nbMouvements()).capitalMouvements(c.capitalMouvements())
                .interetsMouvements(c.interetsMouvements()).colonnes(colonnes)
                .lignesAttendues(attendues).lignesCibles(cibles).retour(retour).build();
    }

    private void exigerActif() {
        if (!actif()) {
            throw new ApiException("L'écriture du plan dans SAF n'est pas activée sur ce serveur");
        }
    }

    private User exigerOperationnel(String uuid, String quoi) {
        User user = userClient.getUserByUuid(uuid);
        if (user == null || !habilitations.estOperationnelDsig(uuid)) {
            throw new ApiException(quoi + " est réservé(e) à l'équipe opérationnelle de la DSIG");
        }
        return user;
    }

    private static String motif(String motif) {
        String net = motif == null ? "" : motif.trim();
        if (net.length() < MOTIF_MIN) {
            throw new ApiException("Le motif est obligatoire (" + MOTIF_MIN + " caractères au moins)");
        }
        return net.length() > 500 ? net.substring(0, 500) : net;
    }

    private static String nom(User user) {
        return ((user.getFirstName() == null ? "" : user.getFirstName()) + " "
                + (user.getLastName() == null ? "" : user.getLastName())).trim();
    }

    private String json(Object o) {
        try {
            return objectMapper.writeValueAsString(o);
        } catch (Exception e) {
            throw new ApiException("Photo du crédit impossible : rien n'a été écrit dans SAF");
        }
    }

    private <T> T lire(String json, TypeReference<T> type) {
        try {
            return objectMapper.readValue(json, type);
        } catch (Exception e) {
            throw new ApiException("La demande gardée par digi est illisible : rien n'a été écrit dans SAF");
        }
    }

    private void prevenir(String titre, String codAgencia, Long numCredito, String parNom, String detail) {
        try {
            if (slack.estConfigure()) {
                slack.envoyer(titre, "*Crédit " + numCredito + "* (agence " + codAgencia + ") par " + parNom
                        + "\n" + detail);
            }
        } catch (Exception e) {
            log.warn("[RECONSTITUTION] Message Slack non envoye : {}", e.getMessage());
        }
    }
}
