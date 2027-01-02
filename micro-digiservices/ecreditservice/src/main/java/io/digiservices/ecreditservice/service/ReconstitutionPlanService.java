package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import io.digiservices.ecreditservice.dto.ReconstitutionPlanDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.utils.ReconstitutionPlanCalculateur;
import io.digiservices.ecreditservice.utils.ReconstitutionPlanExcelUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.time.LocalDate;
import java.util.Map;

/**
 * Reconstitution du plan de paiement d'un credit de SAF, lot 1 : l'apercu (DSIG, 01/01/2027).
 *
 * <p>Ce service lit SAF par ebanking et ne fait que calculer : aucune ecriture, ni dans SAF ni
 * dans la base de digi. Il est reserve a l'equipe operationnelle de la DSIG, comme le
 * retablissement des credits clotures.</p>
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ReconstitutionPlanService {

    /** Le message d'une lecture que SAF n'a pas servie, a distinguer d'un credit introuvable. */
    static final String SAF_MUET = "SAF n'a pas répondu pour ce crédit : réessayez dans un instant";

    private final EbankingPortefeuilleClient portefeuilleClient;
    private final HabilitationService habilitations;

    /** Ce que l'ecran doit savoir avant de s'afficher. */
    public Map<String, Object> droits(String uuid) {
        boolean operationnel = false;
        try {
            operationnel = habilitations.estOperationnelDsig(uuid);
        } catch (Exception e) {
            log.warn("[RECONSTITUTION] Rattachement illisible pour {} : {}", uuid, e.getMessage());
        }
        return Map.of("peutVoir", operationnel, "ecriture", false);
    }

    /**
     * L'apercu d'un credit : les controles, le plan actuel et le plan reconstitue, selon les
     * regles du script V3.7 de la DSIG (CANT_CUOTAS est la seule reference du nombre d'echeances).
     */
    public ReconstitutionPlanDto apercu(String uuid, String agence, Long credit) {
        return ReconstitutionPlanCalculateur.reconstituer(lire(uuid, agence, credit), LocalDate.now());
    }

    /**
     * Le credit tel que SAF le porte a l'instant : le credit, son plan entier, ses remboursements.
     * Meme habilitation et memes refus que l'apercu ; le lot 2 (l'ecriture) lit SAF par ici.
     */
    public PlanCreditSafDto lire(String uuid, String agence, Long credit) {
        if (!habilitations.estOperationnelDsig(uuid)) {
            throw new ApiException("La reconstitution d'un plan est réservée à l'équipe opérationnelle de la DSIG");
        }
        return lireSansPersonne(agence, credit);
    }

    /**
     * La meme lecture pour les traitements de digi qui ne sont lances par personne (le controle
     * de la liste de travail). Jamais appelee depuis une adresse REST : l'habilitation y est due.
     */
    PlanCreditSafDto lireSansPersonne(String agence, Long credit) {
        String codAgencia = agence == null ? "" : agence.trim();
        if (!codAgencia.matches("\\d{1,6}")) {
            throw new ApiException("Indiquez le code de l'agence du crédit (en chiffres)");
        }
        if (credit == null || credit <= 0) {
            throw new ApiException("Indiquez le numéro du crédit");
        }
        PlanCreditSafDto saf;
        try {
            saf = portefeuilleClient.getPlanCredit(codAgencia, credit);
        } catch (Exception e) {
            log.warn("[RECONSTITUTION] Lecture SAF du crédit {}/{} impossible : {}", codAgencia, credit, e.getMessage());
            throw new ApiException(SAF_MUET);
        }
        if (saf == null || saf.getNbCredits() == 0) {
            throw new ApiException("Le crédit " + codAgencia + "/" + credit + " est introuvable dans SAF");
        }
        if (saf.getNbCredits() != 1) {
            throw new ApiException("SAF porte " + saf.getNbCredits() + " crédits pour " + codAgencia + "/" + credit
                    + " : il en faut exactement un");
        }
        return saf;
    }

    /** Le meme apercu en classeur : controles, avant, apres, et les lignes aux colonnes de la table. */
    public byte[] exporter(String uuid, String agence, Long credit) {
        ReconstitutionPlanDto apercu = apercu(uuid, agence, credit);
        try {
            return ReconstitutionPlanExcelUtils.classeur(apercu);
        } catch (IOException e) {
            throw new ApiException("Le classeur n'a pas pu être produit");
        }
    }
}
