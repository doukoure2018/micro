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
 * <p>Eteint tant que la cle interne n'est pas configuree ; reserve au SUPER_ADMIN.</p>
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

    @Value("${ecredit.retablissement.cle:}")
    private String cle;

    @Value("${ecredit.retablissement.plafond-jour:20}")
    private int plafondJour;

    public boolean actif() {
        return cle != null && !cle.isBlank();
    }

    /** Ce que l'ecran doit savoir pour montrer, ou non, le bouton. */
    public Map<String, Object> droits(String uuid, String codAgencia, Long numCredito) {
        Map<String, Object> d = new HashMap<>();
        d.put("actif", actif());
        boolean admin = false;
        try {
            User u = userClient.getUserByUuid(uuid);
            admin = u != null && "SUPER_ADMIN".equals(u.getRole());
        } catch (Exception e) {
            log.warn("[RETABLISSEMENT] Role illisible pour {} : {}", uuid, e.getMessage());
        }
        d.put("peutRetablir", actif() && admin);
        d.put("plafondJour", plafondJour);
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
        if (user == null || !"SUPER_ADMIN".equals(user.getRole())) {
            throw new ApiException("Le rétablissement d'un crédit est réservé à l'administrateur");
        }
        String motifNet = motif == null ? "" : motif.trim();
        if (motifNet.length() < MOTIF_MIN) {
            throw new ApiException("Le motif est obligatoire (" + MOTIF_MIN + " caractères au moins)");
        }
        String[] cleCredit = anomalies.cle(anomalieId)
                .orElseThrow(() -> new ApiException("Anomalie introuvable"));
        String codAgencia = cleCredit[0];
        Long numCredito = Long.parseLong(cleCredit[1]);
        if (numeroConfirme == null || !numeroConfirme.equals(numCredito)) {
            throw new ApiException("Le numéro retapé ne correspond pas au crédit " + numCredito);
        }
        if (repository.vivant(codAgencia, numCredito)) {
            throw new ApiException("Ce crédit a déjà un rétablissement en cours ou effectué");
        }
        if (repository.ecritsAujourdhui(user.getUserId()) >= plafondJour) {
            throw new ApiException("Plafond journalier atteint (" + plafondJour + " rétablissements par jour)");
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
                    avant.getRecus() == null ? 0 : avant.getRecus().size(), photo,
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

    public List<Ligne> journal(String uuid) {
        User user = userClient.getUserByUuid(uuid);
        if (user == null || !"SUPER_ADMIN".equals(user.getRole())) {
            throw new ApiException("Le journal des rétablissements est réservé à l'administrateur");
        }
        return repository.journal(500);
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
