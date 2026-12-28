package io.digiservices.ecreditservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.DossierCreditClotureSafDto;
import io.digiservices.clients.portefeuille.RetablissementCreditCloture;
import io.digiservices.clients.portefeuille.SimulationRetablissementDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository;
import io.digiservices.ecreditservice.repository.CreditClotureRetablissementRepository;
import io.digiservices.ecreditservice.repository.CreditClotureRetablissementRepository.Ligne;
import io.digiservices.ecreditservice.repository.CreditClotureRetablissementRepository.Ouverture;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Le retablissement d'un credit cloture avec reste du (V242, lot 2) : digi ECRIT dans SAF.
 *
 * <p>Un credit a la fois, toujours dans cet ordre : relire SAF, rejouer les controles, poser la
 * photo dans digi, ecrire, relire SAF. C'est la relecture qui fait foi : une ecriture dont on
 * ne retrouve pas la trace dans SAF n'est jamais annoncee comme faite.</p>
 *
 * <p>Eteint tant que la cle interne n'est pas configuree ; reserve a l'equipe operationnelle
 * de la DSIG (comptes rattaches au departement OPERATIONNEL) ; l'administrateur n'y a pas droit.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CreditClotureRetablissementService {

    static final int MOTIF_MIN = 10;

    private final CreditClotureResteDuRepository anomalies;
    private final CreditClotureRetablissementRepository repository;
    private final EbankingPortefeuilleClient portefeuilleClient;
    private final UserClient userClient;
    private final SlackNotifier slack;
    private final ObjectMapper objectMapper;
    private final HabilitationService habilitations;

    @Value("${ecredit.retablissement.cle:}")
    private String cle;

    public boolean actif() {
        return cle != null && !cle.isBlank();
    }

    /** Ce que l'ecran doit savoir pour montrer, ou non, le bouton. */
    public Map<String, Object> droits(String uuid, String codAgencia, Long numCredito) {
        Map<String, Object> d = new HashMap<>();
        d.put("actif", actif());
        boolean operationnel = false;
        try {
            operationnel = habilitations.estOperationnelDsig(uuid);
        } catch (Exception e) {
            log.warn("[RETABLISSEMENT] Rattachement illisible pour {} : {}", uuid, e.getMessage());
        }
        d.put("peutRetablir", actif() && operationnel);
        repository.dernier(codAgencia, numCredito).ifPresent(l -> d.put("dernier", l));
        return d;
    }

    /**
     * Retablit le credit de cette anomalie. {@code numeroConfirme} est le numero retape par
     * l'utilisateur ; {@code leverRefinancement} leve le blocage d'un refinancement probable.
     */
    public Ligne retablir(String uuid, Long anomalieId, String motif, Long numeroConfirme,
                          boolean leverRefinancement) {
        if (!actif()) {
            throw new ApiException("Le rétablissement n'est pas activé sur ce serveur");
        }
        User user = userClient.getUserByUuid(uuid);
        if (user == null || !habilitations.estOperationnelDsig(uuid)) {
            throw new ApiException("Le rétablissement d'un crédit est réservé à l'équipe opérationnelle de la DSIG");
        }
        String motifNet = motif == null ? "" : motif.trim();
        if (motifNet.length() < MOTIF_MIN) {
            throw new ApiException("Le motif est obligatoire (" + MOTIF_MIN + " caractères au moins)");
        }
        String[] cleCredit = anomalies.cle(anomalieId)
                .orElseThrow(() -> new ApiException("Anomalie introuvable"));
        if (cleCredit.length > 2 && io.digiservices.clients.portefeuille.CreditClotureResteDuDto
                .VOLET_SANS_ECHEANCIER.equals(cleCredit[2])) {
            throw new ApiException("Ce crédit est vivant dans SAF : le rétablissement ne concerne que les crédits clôturés");
        }
        if (cleCredit.length > 2 && io.digiservices.clients.portefeuille.CreditClotureResteDuDto
                .VOLET_CAPITAL_NON_ENCAISSE.equals(cleCredit[2])) {
            throw new ApiException("Le plan de ce crédit n'a plus d'échéance ouverte : le rétablissement "
                    + "ne concerne que les crédits clôturés avec des échéances restées ouvertes");
        }
        String codAgencia = cleCredit[0];
        Long numCredito = Long.parseLong(cleCredit[1]);
        if (numeroConfirme == null || !numeroConfirme.equals(numCredito)) {
            throw new ApiException("Le numéro retapé ne correspond pas au crédit " + numCredito);
        }
        if (repository.vivant(codAgencia, numCredito)) {
            throw new ApiException("Ce crédit a déjà un rétablissement en cours ou effectué");
        }

        // 1. Relire SAF et rejouer les controles : la photo de l'alerte ne suffit pas.
        DossierCreditClotureSafDto avant = lire(codAgencia, numCredito);
        SimulationRetablissementDto simulation = RetablissementCreditCloture.simuler(avant);
        if (!simulation.isEligible()) {
            throw new ApiException(simulation.getMotifRefus());
        }
        if (simulation.isBloqueRefinancement() && !leverRefinancement) {
            throw new ApiException(simulation.getMotifRefus()
                    + " Le blocage doit être levé explicitement pour continuer.");
        }

        // 2. La photo, AVANT l'ecriture.
        String photo;
        try {
            photo = objectMapper.writeValueAsString(avant);
        } catch (Exception e) {
            throw new ApiException("Photo du crédit impossible : rien n'a été écrit dans SAF");
        }
        String parNom = ((user.getFirstName() == null ? "" : user.getFirstName()) + " "
                + (user.getLastName() == null ? "" : user.getLastName())).trim();
        Long id;
        try {
            id = repository.ouvrir(new Ouverture(anomalieId, codAgencia, numCredito, avant.getCodCliente(),
                    avant.getNomCliente(), simulation.getEtatAvant(),
                    avant.getMonSaldo() == null ? BigDecimal.ZERO : avant.getMonSaldo(),
                    avant.getFecCancelacion(), simulation.getNbEcheances(), simulation.getCapitalOuvert(),
                    simulation.getInteretsOuverts(), simulation.getResteTotal(),
                    nbRecus(avant), photo,
                    simulation.getEtatApres(), simulation.getSoldeApres(),
                    simulation.isBloqueRefinancement(), motifNet, user.getUserId(), parNom));
        } catch (DuplicateKeyException e) {
            throw new ApiException("Ce crédit a déjà un rétablissement en cours ou effectué");
        }

        // 3. L'ecriture dans SAF, puis 4. la relecture qui fait foi.
        String erreurAppel = null;
        Integer lignes = null;
        try {
            Object n = portefeuilleClient.retablirCreditCloture(codAgencia, numCredito,
                    simulation.getSoldeApres(), cle).get("lignes");
            lignes = n instanceof Number nb ? nb.intValue() : null;
        } catch (Exception e) {
            erreurAppel = e.getMessage();
            log.error("[RETABLISSEMENT] Appel SAF en erreur pour {}/{} : {}", codAgencia, numCredito, erreurAppel);
        }

        DossierCreditClotureSafDto apres;
        try {
            apres = lire(codAgencia, numCredito);
        } catch (Exception e) {
            repository.terminer(id, "A_VERIFIER", null, null,
                    "SAF n'a pas pu être relu après l'écriture : " + e.getMessage());
            prevenir("⚠️ Rétablissement À VÉRIFIER", codAgencia, numCredito, parNom,
                    "SAF n'a pas pu être relu après l'écriture. Contrôler le crédit dans SAF.");
            throw new ApiException("SAF n'a pas pu être relu après l'écriture : vérifiez le crédit dans SAF "
                    + "avant toute nouvelle tentative.");
        }
        String etatRelu = apres.getIndEstado() == null ? null : apres.getIndEstado().trim();
        BigDecimal soldeRelu = apres.getMonSaldo();
        boolean ecrit = RetablissementCreditCloture.ETAT_RETABLI.equalsIgnoreCase(etatRelu)
                && soldeRelu != null && soldeRelu.compareTo(simulation.getSoldeApres()) == 0;

        if (!ecrit) {
            String raison = erreurAppel != null ? "SAF n'a pas répondu à l'écriture (" + erreurAppel + ")"
                    : Integer.valueOf(0).equals(lignes)
                            ? "SAF a refusé l'écriture : le crédit a changé entre le contrôle et l'écriture"
                            : "L'écriture n'apparaît pas dans SAF à la relecture";
            repository.terminer(id, "ECHEC", etatRelu, soldeRelu, raison);
            log.warn("[RETABLISSEMENT] ECHEC {}/{} par {} : {}", codAgencia, numCredito, uuid, raison);
            throw new ApiException(raison + ". Rien n'a été modifié : état " + etatRelu + ", solde "
                    + (soldeRelu == null ? "inconnu" : soldeRelu.toPlainString()) + ".");
        }

        repository.terminer(id, "RETABLI", etatRelu, soldeRelu, null);
        repository.cloreAnomalie(anomalieId, simulation.getResteTotal());
        log.warn("[RETABLISSEMENT] FAIT {}/{} par {} ({}) : solde {} -> {}, etat {} -> {}",
                codAgencia, numCredito, parNom, uuid, simulation.getSoldeAvant(), soldeRelu,
                simulation.getEtatAvant(), etatRelu);
        prevenir("Crédit rétabli dans SAF", codAgencia, numCredito, parNom,
                "Solde " + simulation.getSoldeAvant() + " → " + soldeRelu + ", état "
                        + simulation.getEtatAvant() + " → " + etatRelu + ". Motif : " + motifNet);
        return repository.parId(id).orElseThrow();
    }

    /**
     * Remet le credit a son etat initial (lot 3). Accepte seulement si le credit est reste
     * exactement tel que digi l'a laisse : meme etat, meme solde, meme echeancier ouvert, aucun
     * recu nouveau. Sinon le retour est refuse et la raison est dite : la regularisation se fait
     * alors dans SAF, avec la photo sous les yeux.
     */
    public Ligne annuler(String uuid, Long retablissementId, String motif, Long numeroConfirme) {
        if (!actif()) {
            throw new ApiException("Le rétablissement n'est pas activé sur ce serveur");
        }
        User user = userClient.getUserByUuid(uuid);
        if (user == null || !habilitations.estOperationnelDsig(uuid)) {
            throw new ApiException("Le retour à l'état initial est réservé à l'équipe opérationnelle de la DSIG");
        }
        String motifNet = motif == null ? "" : motif.trim();
        if (motifNet.length() < MOTIF_MIN) {
            throw new ApiException("Le motif est obligatoire (" + MOTIF_MIN + " caractères au moins)");
        }
        var r = repository.pourRetour(retablissementId)
                .orElseThrow(() -> new ApiException("Rétablissement introuvable"));
        if (!"RETABLI".equals(r.statut())) {
            throw new ApiException("Seul un rétablissement effectué peut être annulé (statut actuel : " + r.statut() + ")");
        }
        if (numeroConfirme == null || !numeroConfirme.equals(r.numCredito())) {
            throw new ApiException("Le numéro retapé ne correspond pas au crédit " + r.numCredito());
        }

        // 1. Relire SAF : le credit est-il reste tel que digi l'a laisse ?
        DossierCreditClotureSafDto maintenant = lire(r.codAgencia(), r.numCredito());
        String ecart = ecartDepuisLeRetablissement(r, maintenant);
        if (ecart != null) {
            throw new ApiException("Retour impossible : " + ecart + " La régularisation se fait dans SAF, "
                    + "avec la photo du crédit (solde " + r.soldeAvant().toPlainString() + ", état " + r.etatAvant() + ").");
        }

        // 2. L'ecriture, que SAF rejuge avec les memes conditions, puis 3. la relecture.
        String erreurAppel = null;
        Integer lignes = null;
        try {
            Object n = portefeuilleClient.annulerRetablissement(r.codAgencia(), r.numCredito(), r.etatAvant(),
                    r.soldeAvant(), r.soldeEcrit(), r.nbEcheances(), r.capitalOuvert(), r.resteTotal(),
                    r.nbRecus(), cle).get("lignes");
            lignes = n instanceof Number nb ? nb.intValue() : null;
        } catch (Exception e) {
            erreurAppel = e.getMessage();
            log.error("[RETABLISSEMENT] Retour : appel SAF en erreur pour {}/{} : {}", r.codAgencia(), r.numCredito(), erreurAppel);
        }
        DossierCreditClotureSafDto apres = lire(r.codAgencia(), r.numCredito());
        String etatRelu = apres.getIndEstado() == null ? null : apres.getIndEstado().trim();
        BigDecimal soldeRelu = apres.getMonSaldo();
        boolean revenu = r.etatAvant().equalsIgnoreCase(etatRelu)
                && soldeRelu != null && soldeRelu.compareTo(r.soldeAvant()) == 0;
        if (!revenu) {
            String raison = erreurAppel != null ? "SAF n'a pas répondu à l'écriture (" + erreurAppel + ")"
                    : Integer.valueOf(0).equals(lignes)
                            ? "SAF a refusé le retour : le crédit a changé entre le contrôle et l'écriture"
                            : "Le retour n'apparaît pas dans SAF à la relecture";
            log.warn("[RETABLISSEMENT] RETOUR EN ECHEC {}/{} par {} : {}", r.codAgencia(), r.numCredito(), uuid, raison);
            throw new ApiException(raison + ". Rien n'a été modifié : état " + etatRelu + ", solde "
                    + (soldeRelu == null ? "inconnu" : soldeRelu.toPlainString()) + ".");
        }

        String parNom = ((user.getFirstName() == null ? "" : user.getFirstName()) + " "
                + (user.getLastName() == null ? "" : user.getLastName())).trim();
        repository.annuler(r.id(), user.getUserId(), parNom, motifNet);
        log.warn("[RETABLISSEMENT] RETOUR FAIT {}/{} par {} ({}) : solde {} -> {}, etat {} -> {}",
                r.codAgencia(), r.numCredito(), parNom, uuid, r.soldeEcrit(), soldeRelu, r.etatEcrit(), etatRelu);
        prevenir("Crédit remis à son état initial dans SAF", r.codAgencia(), r.numCredito(), parNom,
                "Solde " + r.soldeEcrit() + " → " + soldeRelu + ", état " + r.etatEcrit() + " → " + etatRelu
                        + ". Motif : " + motifNet);
        return repository.parId(r.id()).orElseThrow();
    }

    /** Ce qui a change dans SAF depuis le retablissement, en une phrase ; null si rien n'a bouge. */
    static String ecartDepuisLeRetablissement(
            CreditClotureRetablissementRepository.PourRetour r, DossierCreditClotureSafDto d) {
        String etat = d.getIndEstado() == null ? "" : d.getIndEstado().trim();
        BigDecimal solde = d.getMonSaldo() == null ? BigDecimal.ZERO : d.getMonSaldo();
        if (!r.etatEcrit().equalsIgnoreCase(etat) || solde.compareTo(r.soldeEcrit()) != 0) {
            return "le crédit a été modifié depuis (état " + etat + ", solde " + solde.toPlainString()
                    + " au lieu de " + r.etatEcrit() + " et " + r.soldeEcrit().toPlainString() + ").";
        }
        if (nbRecus(d) != r.nbRecus()) {
            return "un paiement a été enregistré depuis le rétablissement (" + nbRecus(d) + " reçu(s) au lieu de "
                    + r.nbRecus() + ").";
        }
        SimulationRetablissementDto plan = RetablissementCreditCloture.simuler(d);
        if (plan.getNbEcheances() != r.nbEcheances()
                || plan.getCapitalOuvert().compareTo(r.capitalOuvert()) != 0
                || plan.getResteTotal().compareTo(r.resteTotal()) != 0) {
            return "l'échéancier ouvert a changé depuis le rétablissement (" + plan.getNbEcheances()
                    + " échéance(s), reste dû " + plan.getResteTotal().toPlainString() + " au lieu de "
                    + r.nbEcheances() + " et " + r.resteTotal().toPlainString() + ").";
        }
        return null;
    }

    private static int nbRecus(DossierCreditClotureSafDto d) {
        if (d.getNbRecusTotal() != null) {
            return d.getNbRecusTotal();
        }
        return d.getRecus() == null ? 0 : d.getRecus().size();
    }

    /** Le journal : ouvert a ceux qui lisent deja l'ecran de l'alerte (dont l'Audit). */
    public Map<String, Object> journal(String uuid) {
        habilitations.exigerUneDe(uuid, HabilitationService.CREDITS_NEGATIFS, HabilitationService.AUDIT_CAISSE);
        Map<String, Object> reponse = new HashMap<>();
        reponse.put("retablissements", repository.journal(500));
        reponse.put("peutRetablir", Boolean.TRUE.equals(droits(uuid, "", 0L).get("peutRetablir")));
        return reponse;
    }

    public List<Ligne> lignesDuJournal(String uuid) {
        habilitations.exigerUneDe(uuid, HabilitationService.CREDITS_NEGATIFS, HabilitationService.AUDIT_CAISSE);
        return repository.journal(5000);
    }

    private DossierCreditClotureSafDto lire(String codAgencia, Long numCredito) {
        DossierCreditClotureSafDto d;
        try {
            d = portefeuilleClient.getDossierCreditCloture(codAgencia, numCredito);
        } catch (Exception e) {
            throw new ApiException("SAF n'a pas répondu : " + e.getMessage());
        }
        if (d == null) {
            throw new ApiException("Ce crédit n'existe plus dans SAF");
        }
        return d;
    }

    /** Le message Slack est un confort : son echec ne change rien a l'issue. */
    private void prevenir(String titre, String codAgencia, Long numCredito, String parNom, String detail) {
        try {
            if (slack.estConfigure()) {
                slack.envoyer(titre, "*Crédit " + numCredito + "* (agence " + codAgencia + ") par " + parNom
                        + "\n" + detail);
            }
        } catch (Exception e) {
            log.warn("[RETABLISSEMENT] Message Slack non envoye : {}", e.getMessage());
        }
    }
}
