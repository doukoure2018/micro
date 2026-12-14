package io.digiservices.ecreditservice.resource;

import io.digiservices.clients.UserClient;
import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.dto.WorkflowApprovalRequest;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.dto.WorkflowRejetRequest;
import io.digiservices.ecreditservice.dossier.DossierAgentRepository;
import io.digiservices.ecreditservice.notification.NotificationMobile;
import io.digiservices.ecreditservice.notification.NotificationMobile.APublier;
import io.digiservices.ecreditservice.notification.NotificationMobileService;
import io.digiservices.ecreditservice.service.WorkflowService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.OK;

@RestController
@AllArgsConstructor
@RequestMapping("/ecredit/workflow")
@Slf4j
public class WorkflowResource {

    private final WorkflowService workflowService;
    private final UserClient userClient;
    /** Le téléphone de l'agent : une décision du DA ne doit pas attendre qu'il ouvre le web. */
    private final NotificationMobileService notifications;
    private final DossierAgentRepository dossiers;
    /** Le droit de signer a chaque niveau, et l'auteur de chaque avis (V229). */
    private final io.digiservices.ecreditservice.service.AvisActeursService avisActeurs;

    // ==================== AC ====================

    @PutMapping("/{demandeId}/approuver-ac")
    public ResponseEntity<Response> approuverAC(
            @PathVariable Long demandeId,
            @RequestBody WorkflowApprovalRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String codUsuarios = user.getFirstName() + " " + user.getLastName();
        workflowService.approuverAC(demandeId, request.getAvis(), codUsuarios, user.getUserId());
        avisActeurs.figerAvisAgent(demandeId, user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande approuvée par AC"),
                        "Demande approuvée avec succès", OK));
    }

    /** Resoumission par l'agent d'un dossier corrigé après rejet DR/DE (retour au niveau qui a rejeté). */
    @PutMapping("/{demandeId}/resoumettre-correction")
    public ResponseEntity<Response> resoumettreCorrection(
            @PathVariable Long demandeId,
            HttpServletRequest httpRequest) {
        workflowService.resoumettreCorrection(demandeId);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Corrections resoumises"),
                        "Corrections resoumises avec succès", OK));
    }

    /**
     * Les avis du dossier avec l'identite et les contacts de leurs auteurs (nom, prenom,
     * telephone, adresse), pour la synthese de la direction de l'exploitation et du DG.
     */
    @GetMapping("/{demandeId}/avis-acteurs")
    public ResponseEntity<Response> avisActeurs(
            @PathVariable Long demandeId,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("avisActeurs", avisActeurs.acteurs(user, demandeId)),
                        "Avis et auteurs récupérés", OK));
    }

    // ==================== DA LISTS ====================

    @GetMapping("/a-valider-da")
    public ResponseEntity<Response> getAValiderDA(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getAValiderDA(user.getAgenceId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes à valider DA récupérées", OK));
    }

    @GetMapping("/en-correction-dr")
    public ResponseEntity<Response> getEnCorrectionDRForDA(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getEnCorrectionDRForDA(user.getAgenceId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes en correction DR récupérées", OK));
    }

    // ==================== DA ACTIONS ====================

    @PutMapping("/{demandeId}/valider-da")
    public ResponseEntity<Response> validerDA(
            @PathVariable Long demandeId,
            @RequestBody WorkflowApprovalRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String validatedBy = user.getFirstName() + " " + user.getLastName();
        avisActeurs.exiger(user, io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DA, demandeId);
        io.digiservices.ecreditservice.service.AvisActeursService.exigerAvis(request.getAvis());
        workflowService.validerDA(demandeId, request.getAvis(), validatedBy);
        avisActeurs.signer(io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DA, demandeId, user.getUserId());
        annoncerALAgent(demandeId, "validé par le DA", "Transmis à la DR pour décision.");
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande validée par DA"),
                        "Demande validée DA avec succès", OK));
    }

    @PutMapping("/{demandeId}/rejeter-da")
    public ResponseEntity<Response> rejeterDA(
            @PathVariable Long demandeId,
            @RequestBody WorkflowRejetRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String validatedBy = user.getFirstName() + " " + user.getLastName();
        avisActeurs.exiger(user, io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DA, demandeId);
        workflowService.rejeterDA(demandeId, request, validatedBy);
        annoncerALAgent(demandeId, "rejeté par le DA", "Le motif est dans le dossier.");
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande rejetée par DA"),
                        "Demande rejetée DA", OK));
    }

    // ==================== RENVOI DA -> AGENT (erreur de destination) ====================

    @PutMapping("/{demandeId}/renvoyer-agent")
    public ResponseEntity<Response> renvoyerAgent(
            @PathVariable Long demandeId,
            @RequestBody Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String renvoyePar = user.getFirstName() + " " + user.getLastName();
        String motif = body.get("motif") != null ? String.valueOf(body.get("motif")) : null;
        workflowService.renvoyerAgent(demandeId, motif, renvoyePar);
        annoncerALAgent(demandeId, "vous est renvoyé", "A corriger, puis a renvoyer au DA.");
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande renvoyée à l'agent"), "Demande renvoyée", OK));
    }

    @GetMapping("/renvoyees-ac")
    public ResponseEntity<Response> getRenvoyeesAC(Authentication authentication, HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String codUsuarios = user.getFirstName() + " " + user.getLastName();
        var result = workflowService.getRenvoyeesAC(codUsuarios, user.getUsername(), user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result), "Demandes renvoyées récupérées", OK));
    }

    @PutMapping("/{demandeId}/resoumettre-da")
    public ResponseEntity<Response> resoumettreDA(
            @PathVariable Long demandeId,
            @RequestBody Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        Long delegation = toLong(body.get("delegationId"));
        Long agence = toLong(body.get("agenceId"));
        Long pos = toLong(body.get("posId"));
        workflowService.resoumettreDA(demandeId, delegation, agence, pos);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande renvoyée au DA"), "Demande resoumise", OK));
    }

    private Long toLong(Object o) {
        if (o == null) return null;
        if (o instanceof Number n) return n.longValue();
        try {
            return Long.valueOf(String.valueOf(o).trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    // ==================== AC LISTS ====================

    @GetMapping("/en-correction")
    public ResponseEntity<Response> getEnCorrectionAC(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getEnCorrectionAC(user.getAgenceId(), user.getPointventeId(), user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes en correction AC récupérées", OK));
    }

    @GetMapping("/en-attente-da")
    public ResponseEntity<Response> getEnAttenteDA(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getEnAttenteDA(user.getAgenceId(), user.getPointventeId(), user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes en attente DA récupérées", OK));
    }

    @GetMapping("/en-correction-dr-ac")
    public ResponseEntity<Response> getEnCorrectionDRForAC(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getEnCorrectionDRForAC(user.getAgenceId(), user.getPointventeId(), user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes en correction DR pour AC récupérées", OK));
    }

    @GetMapping("/en-correction-de-ac")
    public ResponseEntity<Response> getEnCorrectionDEForAC(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getEnCorrectionDEForAC(user.getAgenceId(), user.getPointventeId(), user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes en correction DE pour AC récupérées", OK));
    }

    @GetMapping("/suivi-validation")
    public ResponseEntity<Response> getSuiviValidationAC(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getSuiviValidationAC(user.getAgenceId(), user.getPointventeId(), user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Suivi validation récupéré", OK));
    }

    @GetMapping("/a-approuver-ac")
    public ResponseEntity<Response> getAApprouverAC(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getAApprouverAC(user.getAgenceId(), user.getPointventeId(), user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes à approuver récupérées", OK));
    }

    // ==================== DA - DEMANDES AFFECTEES ====================

    @GetMapping("/demandes-affectees-da")
    public ResponseEntity<Response> getDemandesAffecteesDA(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getDemandesAffecteesDA(user.getAgenceId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes affectées DA récupérées", OK));
    }

    @PutMapping("/{demandeId}/annuler-affectation")
    public ResponseEntity<Response> annulerAffectation(
            @PathVariable Long demandeId,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        workflowService.annulerAffectation(demandeId);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Affectation annulée"),
                        "Affectation annulée avec succès", OK));
    }

    // ==================== DR LISTS ====================

    @GetMapping("/a-valider-dr")
    public ResponseEntity<Response> getAValiderDR(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getAValiderDR(user.getDelegationId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes à valider DR récupérées", OK));
    }

    @GetMapping("/en-correction-de")
    public ResponseEntity<Response> getEnCorrectionDEForDR(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getEnCorrectionDEForDR(user.getDelegationId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes en correction DE récupérées", OK));
    }

    /** Les dossiers rejetes par la direction regionale, en attente de correction par le DA. */
    @GetMapping("/rejets-dr-en-attente")
    public ResponseEntity<Response> getRejetsDrEnAttente(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getRejetsDrEnAttente(user.getDelegationId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Rejets DR en attente de correction récupérés", OK));
    }

    // ==================== DR ACTIONS ====================

    @PutMapping("/{demandeId}/valider-dr")
    public ResponseEntity<Response> validerDR(
            @PathVariable Long demandeId,
            @RequestBody WorkflowApprovalRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String validatedBy = user.getFirstName() + " " + user.getLastName();
        avisActeurs.exiger(user, io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DR, demandeId);
        io.digiservices.ecreditservice.service.AvisActeursService.exigerAvis(request.getAvis());
        workflowService.validerDR(demandeId, request.getAvis(), validatedBy);
        avisActeurs.signer(io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DR, demandeId, user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande validée par DR"),
                        "Demande validée DR avec succès", OK));
    }

    @PutMapping("/{demandeId}/rejeter-dr")
    public ResponseEntity<Response> rejeterDR(
            @PathVariable Long demandeId,
            @RequestBody WorkflowRejetRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String validatedBy = user.getFirstName() + " " + user.getLastName();
        avisActeurs.exiger(user, io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DR, demandeId);
        workflowService.rejeterDR(demandeId, request, validatedBy);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande rejetée par DR"),
                        "Demande rejetée DR", OK));
    }

    // ==================== DE LISTS ====================

    @GetMapping("/a-valider-de")
    public ResponseEntity<Response> getAValiderDE(
            HttpServletRequest httpRequest) {
        var result = workflowService.getAValiderDE();
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes à valider DE récupérées", OK));
    }

    @GetMapping("/suivi-global-de")
    public ResponseEntity<Response> getSuiviGlobalDE(
            HttpServletRequest httpRequest) {
        var result = workflowService.getSuiviGlobalDE();
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Suivi global DE récupéré", OK));
    }

    // ==================== DA / DR - SUIVI DES CREDITS DE MON RESEAU ====================

    /**
     * Suivi en lecture seule des credits du reseau de l'appelant : un DA voit son agence,
     * un DR voit sa delegation. Le perimetre est deduit du compte connecte (jamais fourni
     * par le client) — tout autre role est refuse.
     */
    @GetMapping("/suivi-global-reseau")
    public ResponseEntity<Response> getSuiviGlobalReseau(
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        Long delegationId = null;
        Long agenceId = null;
        if ("DA".equals(user.getRole()) && user.getAgenceId() != null) {
            agenceId = user.getAgenceId();
        } else if ("DR".equals(user.getRole()) && user.getDelegationId() != null) {
            delegationId = user.getDelegationId();
        } else {
            throw new ApiException("Accès réservé aux DA et DR rattachés à une agence ou une délégation");
        }
        var result = workflowService.getSuiviGlobalReseau(delegationId, agenceId);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Suivi des crédits du réseau récupéré", OK));
    }

    @GetMapping("/valides-de")
    public ResponseEntity<Response> getValidesDE(
            HttpServletRequest httpRequest) {
        var result = workflowService.getValidesDE();
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes validées par DE récupérées", OK));
    }

    // ==================== DI - INSPECTION ====================

    @GetMapping("/inspection-credits-dr")
    public ResponseEntity<Response> getInspectionCreditsDR(
            HttpServletRequest httpRequest) {
        var result = workflowService.getInspectionCreditsDR();
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Inspection des crédits validés DR récupérée", OK));
    }

    // ==================== DE ACTIONS ====================

    @PutMapping("/{demandeId}/valider-de")
    public ResponseEntity<Response> validerDE(
            @PathVariable Long demandeId,
            @RequestBody WorkflowApprovalRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String validatedBy = user.getFirstName() + " " + user.getLastName();
        avisActeurs.exiger(user, io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DE, demandeId);
        io.digiservices.ecreditservice.service.AvisActeursService.exigerAvis(request.getAvis());
        workflowService.validerDE(demandeId, request.getAvis(), validatedBy);
        avisActeurs.signer(io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DE, demandeId, user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande validée par DE"),
                        "Validation finale avec succès", OK));
    }

    @PutMapping("/{demandeId}/rejeter-de")
    public ResponseEntity<Response> rejeterDE(
            @PathVariable Long demandeId,
            @RequestBody WorkflowRejetRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String validatedBy = user.getFirstName() + " " + user.getLastName();
        avisActeurs.exiger(user, io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DE, demandeId);
        workflowService.rejeterDE(demandeId, request, validatedBy);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande rejetée par DE"),
                        "Demande rejetée DE", OK));
    }

    // ==================== DG (Directeur General) ====================

    @GetMapping("/a-valider-dg")
    public ResponseEntity<Response> getAValiderDG(HttpServletRequest httpRequest) {
        var result = workflowService.getAValiderDG();
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes à valider DG récupérées", OK));
    }

    @GetMapping("/valides-dg")
    public ResponseEntity<Response> getValidesDG(HttpServletRequest httpRequest) {
        var result = workflowService.getValidesDG();
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Credits vises par DG recuperes", OK));
    }

    @PutMapping("/{demandeId}/valider-dg")
    public ResponseEntity<Response> validerDG(
            @PathVariable Long demandeId,
            @RequestBody WorkflowApprovalRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String validatedBy = user.getFirstName() + " " + user.getLastName();
        avisActeurs.exiger(user, io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DG, demandeId);
        io.digiservices.ecreditservice.service.AvisActeursService.exigerAvis(request.getAvis());
        workflowService.validerDG(demandeId, request.getAvis(), validatedBy);
        avisActeurs.signer(io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DG, demandeId, user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande validee par DG"),
                        "Visa favorable DG enregistre", OK));
    }

    @PutMapping("/{demandeId}/rejeter-dg")
    public ResponseEntity<Response> rejeterDG(
            @PathVariable Long demandeId,
            @RequestBody WorkflowRejetRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String validatedBy = user.getFirstName() + " " + user.getLastName();
        avisActeurs.exiger(user, io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DG, demandeId);
        workflowService.rejeterDG(demandeId, request.getMotifRejet(), validatedBy);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande rejetee par DG"),
                        "Rejet DG enregistre (en attente de confirmation DE)", OK));
    }

    // ==================== DE - Confirmation du rejet DG ====================

    @GetMapping("/rejets-dg-a-confirmer")
    public ResponseEntity<Response> getRejetsDGAConfirmer(HttpServletRequest httpRequest) {
        var result = workflowService.getRejetsDGAConfirmer();
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Rejets DG a confirmer recuperes", OK));
    }

    @PutMapping("/{demandeId}/confirmer-rejet-dg")
    public ResponseEntity<Response> confirmerRejetDG(
            @PathVariable Long demandeId,
            @RequestBody(required = false) WorkflowRejetRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String confirmedBy = user.getFirstName() + " " + user.getLastName();
        String instructions = request != null ? request.getInstructions() : null;
        java.util.List<String> sectionsARevoir = request != null ? request.getSectionsARevoir() : null;
        avisActeurs.exiger(user, io.digiservices.ecreditservice.service.AvisActeursService.Niveau.DE, demandeId);
        workflowService.confirmerRejetDG(demandeId, instructions, sectionsARevoir, confirmedBy);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Rejet DG confirme"),
                        "Rejet confirme : dossier renvoye a l'agent pour correction, il reviendra directement chez le DE", OK));
    }

    // ==================== ACCUEIL (reception des demandes) ====================

    /**
     * L'accueil marque sa saisie comme receptionnee : la demande part en file
     * EN_ATTENTE_DA et c'est le DA qui l'affecte a un agent de credit.
     */
    @PutMapping("/{demandeId}/marquer-reception")
    public ResponseEntity<Response> marquerReception(
            @PathVariable Long demandeId,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        requireFonctionAccueil(user);
        String codUsuarios = user.getFirstName() + " " + user.getLastName();
        workflowService.marquerReception(demandeId, user.getUserId(), codUsuarios);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande receptionnee"),
                        "Demande transmise au DA pour affectation", OK));
    }

    /** Agents de credit eligibles a une affectation (DA) : role AGENT_CREDIT, cumul accueil + credit autorise. */
    @GetMapping("/agents-credit-eligibles")
    public ResponseEntity<Response> getAgentsCreditEligibles(Authentication authentication, HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        if (user.getAgenceId() == null) {
            throw new ApiException("Compte non rattache a une agence");
        }
        var result = workflowService.getAgentsCreditEligibles(user.getAgenceId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("agents", result), "Agents eligibles recuperes", OK));
    }

    @GetMapping("/mes-receptions")
    public ResponseEntity<Response> getMesReceptions(Authentication authentication, HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        requireAccueilOuAgentCredit(user);
        var result = workflowService.getMesReceptions(user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result), "Receptions recuperees", OK));
    }

    @PutMapping("/{demandeId}/rediligenter-accueil")
    public ResponseEntity<Response> rediligenterAccueil(
            @PathVariable Long demandeId,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        requireAccueilOuAgentCredit(user);
        workflowService.rediligenterAccueil(demandeId, user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande rediligentee"),
                        "Demande renvoyee au Directeur d'Agence", OK));
    }

    // ==================== DA - RECEPTION / AFFECTATION ====================

    @GetMapping("/a-affecter-da")
    public ResponseEntity<Response> getAAffecterDA(Authentication authentication, HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        requireDA(user);
        var result = workflowService.getAAffecterDA(user.getAgenceId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes a affecter recuperees", OK));
    }

    @PutMapping("/{demandeId}/affecter-ac")
    public ResponseEntity<Response> affecterAC(
            @PathVariable Long demandeId,
            @RequestBody Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        requireDA(user);
        Long agentUserId = toLong(body.get("agentUserId"));
        if (agentUserId == null) {
            throw new ApiException("L'agent de credit destinataire est obligatoire");
        }
        String affectePar = user.getFirstName() + " " + user.getLastName();
        workflowService.affecterAC(demandeId, agentUserId, affectePar, user.getAgenceId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande affectee"),
                        "Demande affectee a l'agent de credit", OK));
    }

    /**
     * Reattribution par le DA d'un dossier en cours a un autre agent de credit du meme point de
     * service (rotation, absence, depart), correction accueil comprise. Journalise avec motif.
     */
    @PutMapping("/{demandeId}/reattribuer")
    public ResponseEntity<Response> reattribuer(
            @PathVariable Long demandeId,
            @RequestBody Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        requireDA(user);
        Long agentUserId = body.get("agentUserId") == null ? null : Long.valueOf(String.valueOf(body.get("agentUserId")));
        if (agentUserId == null) {
            throw new ApiException("Choisissez l'agent de credit destinataire");
        }
        String motif = body.get("motif") != null ? String.valueOf(body.get("motif")) : null;
        workflowService.reattribuer(demandeId, agentUserId, user.getFirstName() + " " + user.getLastName(), user.getAgenceId(), motif);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Dossier reattribue"),
                        "Dossier reattribue : il est desormais chez l'agent choisi, a la meme etape", OK));
    }

    @PutMapping("/{demandeId}/annuler-accueil")
    public ResponseEntity<Response> annulerAccueil(
            @PathVariable Long demandeId,
            @RequestBody Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        requireDA(user);
        String motif = body.get("motif") != null ? String.valueOf(body.get("motif")) : null;
        workflowService.annulerAccueil(demandeId, motif);
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande annulee"),
                        "Demande renvoyee a l'agent d'accueil pour correction", OK));
    }

    // ==================== AC - DEMANDES AFFECTEES PAR LE DA ====================

    @GetMapping("/mes-affectations-ac")
    public ResponseEntity<Response> getMesAffectationsAC(Authentication authentication, HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getMesAffectationsAC(user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("workflowDemandes", result),
                        "Demandes affectees recuperees", OK));
    }

    @PutMapping("/{demandeId}/prendre-en-charge-ac")
    public ResponseEntity<Response> prendreEnChargeAC(
            @PathVariable Long demandeId,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        workflowService.prendreEnChargeAC(demandeId, user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Demande prise en charge"),
                        "Demande prise en charge (selection)", OK));
    }

    // ==================== DA - GESTION DES FONCTIONS D'AGENCE ====================

    @GetMapping("/agents-agence")
    public ResponseEntity<Response> getAgentsAgence(Authentication authentication, HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        requireDA(user);
        var result = workflowService.getAgentsAgence(user.getAgenceId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("agents", result), "Agents de l'agence recuperes", OK));
    }

    @PutMapping("/agents/{userId}/fonction")
    public ResponseEntity<Response> setAgentFonction(
            @PathVariable("userId") Long agentUserId,
            @RequestBody Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        requireDA(user);
        String fonction = body.get("fonction") != null ? String.valueOf(body.get("fonction")) : null;
        boolean actif = Boolean.parseBoolean(String.valueOf(body.get("actif")));
        workflowService.setAgentFonction(agentUserId, fonction, actif, user.getUserId(), user.getAgenceId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("message", "Fonction mise a jour"),
                        "Fonction " + fonction + (actif ? " activee" : " desactivee"), OK));
    }

    /** Fonctions actives de l'utilisateur connecte (pilote l'affichage du menu cote frontend). */
    @GetMapping("/mes-fonctions")
    public ResponseEntity<Response> getMesFonctions(Authentication authentication, HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getMesFonctions(user.getUserId());
        return ResponseEntity.ok(
                getResponse(httpRequest, Map.of("fonctions", result), "Fonctions recuperees", OK));
    }

    private void requireDA(io.digiservices.clients.domain.User user) {
        if (!"DA".equals(user.getRole()) || user.getAgenceId() == null) {
            throw new ApiException("Acces reserve au Directeur d'Agence");
        }
    }

    /**
     * V149 : suivi et rediligence de SES saisies — ouvert a tout AGENT_CREDIT (la requete impose
     * saisie_par = utilisateur), meme si sa fonction ACCUEIL a ete desactivee entre-temps ; sinon
     * un dossier renvoye a l'accueil par le DA n'etait plus corrigeable par personne.
     */
    private void requireAccueilOuAgentCredit(io.digiservices.clients.domain.User user) {
        if (user == null || !("AGENT_ACCUEIL".equals(user.getRole()) || "AGENT_CREDIT".equals(user.getRole()))) {
            throw new ApiException("Acces reserve aux agents d'accueil et de credit");
        }
    }

    /** Accueil = role AGENT_ACCUEIL, ou AGENT_CREDIT avec fonction ACCUEIL activee par le DA. */
    private void requireFonctionAccueil(io.digiservices.clients.domain.User user) {
        if ("AGENT_ACCUEIL".equals(user.getRole())) {
            return;
        }
        if ("AGENT_CREDIT".equals(user.getRole())
                && workflowService.getMesFonctions(user.getUserId()).contains("ACCUEIL")) {
            return;
        }
        throw new ApiException("Acces reserve aux agents d'accueil");
    }

    // ==================== Annulation du dossier (V163, puis V216 DSIG 2026-11-19) ====================
    /*
     * Un seul bouton pour tous les roles, a toute etape. Le serveur decide : le tenant de l'etape
     * annule sur-le-champ, un autre acteur du dossier depose une demande que le tenant tranche,
     * les autres sont refuses avec la raison. La regle est dans dossier/AnnulationDossier.java.
     */

    /** Ce que l'ecran doit savoir avant d'afficher le bouton : mode, tenant, raison, reouverture. */
    @GetMapping("/{demandeId}/droit-annulation")
    public ResponseEntity<Response> droitAnnulation(@PathVariable Long demandeId,
                                                    Authentication authentication,
                                                    HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        return ResponseEntity.ok(getResponse(httpRequest,
                Map.of("droit", workflowService.droitAnnulation(demandeId, user)), "Droit d'annulation", OK));
    }

    /** Le bouton unique : annulation directe par le tenant, ou demande au tenant. */
    @PutMapping("/{demandeId}/annuler-dossier")
    public ResponseEntity<Response> annulerDossier(
            @PathVariable Long demandeId,
            @RequestBody Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String motifCode = body.get("motifCode") != null ? String.valueOf(body.get("motifCode")) : null;
        String motif = body.get("motif") != null ? String.valueOf(body.get("motif")) : null;
        var decision = workflowService.annulerDossier(demandeId, motifCode, motif, user);
        boolean directe = decision.mode() == io.digiservices.ecreditservice.dossier.AnnulationDossier.Mode.DIRECTE;
        String message = directe
                ? "Dossier annulé : il rejoint les dossiers clôturés"
                : "Annulation demandée, en attente de la décision de "
                  + io.digiservices.ecreditservice.dossier.AnnulationDossier.libelleTenant(decision.tenant());
        return ResponseEntity.ok(getResponse(httpRequest,
                Map.of("message", message, "mode", decision.mode().name(),
                        "tenant", decision.tenant() == null ? "" : decision.tenant()),
                directe ? "Dossier annulé" : "Annulation demandée", OK));
    }

    /** Compatibilite avec la fenetre d'avant V216 : meme traitement que annuler-dossier. */
    @PutMapping("/{demandeId}/demander-annulation")
    public ResponseEntity<Response> demanderAnnulation(
            @PathVariable Long demandeId,
            @RequestBody Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        return annulerDossier(demandeId, body, authentication, httpRequest);
    }

    /** Le tenant de l'etape memorisee valide : le dossier sort du circuit. */
    @PutMapping("/{demandeId}/valider-annulation")
    public ResponseEntity<Response> validerAnnulation(
            @PathVariable Long demandeId,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        workflowService.validerAnnulation(demandeId, user);
        return ResponseEntity.ok(getResponse(httpRequest,
                Map.of("message", "Dossier annulé"), "Annulation validée", OK));
    }

    /** Le tenant refuse : le dossier reprend sa course a l'etape ou il etait. */
    @PutMapping("/{demandeId}/refuser-annulation")
    public ResponseEntity<Response> refuserAnnulation(
            @PathVariable Long demandeId,
            @RequestBody Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String motifRefus = body.get("motifRefus") != null ? String.valueOf(body.get("motifRefus")) : null;
        workflowService.refuserAnnulation(demandeId, motifRefus, user);
        return ResponseEntity.ok(getResponse(httpRequest,
                Map.of("message", "Annulation refusée, le dossier reprend son cours"), "Annulation refusée", OK));
    }

    /** Reouverture d'un dossier annule par le tenant de son etape, dans les trente jours. */
    @PutMapping("/{demandeId}/reouvrir-dossier")
    public ResponseEntity<Response> reouvrirDossier(
            @PathVariable Long demandeId,
            @RequestBody Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String motif = body.get("motif") != null ? String.valueOf(body.get("motif")) : null;
        workflowService.reouvrirDossier(demandeId, motif, user);
        return ResponseEntity.ok(getResponse(httpRequest,
                Map.of("message", "Dossier rouvert : il reprend son cours à l'étape où il s'était arrêté"),
                "Dossier rouvert", OK));
    }

    /** File du decideur connecte : les demandes dont il est le tenant, dans son perimetre. */
    @GetMapping("/annulations-a-decider")
    public ResponseEntity<Response> getAnnulationsADecider(Authentication authentication,
                                                           HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        var result = workflowService.getAnnulationsADecider(user);
        return ResponseEntity.ok(getResponse(httpRequest,
                Map.of("workflowDemandes", result), "Annulations à décider récupérées", OK));
    }

    /** Compatibilite : la file du DA est la file du decideur connecte. */
    @GetMapping("/annulations-a-valider-da")
    public ResponseEntity<Response> getAnnulationsAValiderDA(Authentication authentication,
                                                            HttpServletRequest httpRequest) {
        return getAnnulationsADecider(authentication, httpRequest);
    }

    /** Suivi de l'agent : ses demandes en attente et les refus du DA. */
    @GetMapping("/annulations-ac")
    public ResponseEntity<Response> getAnnulationsAC(Authentication authentication,
                                                     HttpServletRequest httpRequest) {
        var user = userClient.getUserByUuid(authentication.getName());
        String codUsuarios = user.getFirstName() + " " + user.getLastName();
        var result = workflowService.getAnnulationsAC(user.getUserId(), codUsuarios, user.getUsername());
        return ResponseEntity.ok(getResponse(httpRequest,
                Map.of("workflowDemandes", result), "Annulations récupérées", OK));
    }

    /**
     * Annonce au téléphone de l'agent la décision du DA sur SON dossier.
     *
     * <p>Pourquoi ici et non dans le service : la décision est écrite dans une transaction, et
     * un envoi réseau n'a rien à y faire — il tiendrait la connexion de base le temps
     * d'atteindre Expo. Ici, la décision est déjà acquise.</p>
     *
     * <p>Ni nom de membre ni montant : la notification s'affiche sur un écran verrouillé que
     * n'importe qui lit par-dessus l'épaule de l'agent. Le numéro du dossier suffit à le
     * retrouver, et le détail s'ouvre dans l'application.</p>
     */
    private void annoncerALAgent(Long demandeId, String titre, String corps) {
        try {
            dossiers.agentDe(demandeId).ifPresent(agent -> notifications.publier(
                    APublier.de(agent, NotificationMobile.DOSSIER,
                            "Dossier n° " + demandeId + " " + titre, corps, "dossiers")));
        } catch (Exception e) {
            // La décision est prise : une notification perdue ne doit rien emporter.
            log.warn("[NOTIF] decision du DA non annoncee pour le dossier {} : {}",
                    demandeId, e.getMessage());
        }
    }
}
