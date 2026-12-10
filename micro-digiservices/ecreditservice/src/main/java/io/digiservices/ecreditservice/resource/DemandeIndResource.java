package io.digiservices.ecreditservice.resource;

import io.digiservices.clients.EbankingClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.CreditRequest;
import io.digiservices.clients.domain.CreditoDTO;
import io.digiservices.clients.domain.CreditosDto;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.domain.Response;
import io.digiservices.ecreditservice.dto.*;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.exception.ValidationException;
import io.digiservices.ecreditservice.service.*;
import io.digiservices.ecreditservice.validation.CreditFonctionnaireValidator;
import io.digiservices.ecreditservice.validation.CreditGroupeValidator;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;
import java.net.URI;
import java.util.*;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static java.util.Collections.emptyMap;
import static org.springframework.http.HttpStatus.CREATED;
import static org.springframework.http.HttpStatus.OK;
import static org.springframework.http.ResponseEntity.created;

@RestController
@RequestMapping("/ecredit")
@RequiredArgsConstructor
@Slf4j
public class DemandeIndResource {

    private final DemandeIndService demandeIndService;
    private final io.digiservices.ecreditservice.service.MembreSafService membreSaf;
    private final io.digiservices.ecreditservice.service.PreSaisieService preSaisie;
    private final SelectionService selectionService;
    private final UserClient userClient;
    private final EbankingClient ebankingClient;
    private final DemandeCreditService demandeCreditService;
    private final AnalyseService analyseService;
    private final AnalyseFinanciereService analyseFinanciereService;
    private final io.digiservices.ecreditservice.service.WorkflowService workflowService;
    private final io.digiservices.ecreditservice.service.AvisActeursService avisActeurs;


    /**
     * Valeurs autorisées pour la nature du client
     */
    private static final Set<String> VALID_NATURE_CLIENT = Set.of(
            "Demande de credit Pour Professionnels",
            "Demande de Credit Pour PME/PMI",
            "Demande credit Pour Particulier",
            CreditFonctionnaireValidator.NATURE_FONCTIONNAIRE,
            CreditGroupeValidator.NATURE_GROUPE
    );

    /**
     * Valeurs autorisées pour les types de garantie
     */
    private static final Set<String> VALID_TYPE_GARANTIE = Set.of(
            "Caution Solidaire",
            "Garantie Financiere",
            "Garantie Materielle",
            "Autre Garantie"
    );


    /**
     * Endpoint pour créer une nouvelle demande individuelle avec garanties
     * @param demandeIndividuel Objet contenant les données de la demande
     * @return ResponseEntity avec le résultat de l'opération
     */
    @PostMapping("/addDemandeInd")
    public ResponseEntity<Response> addDemandeIndWithGaranties(
            Authentication authentication,
            @Valid @RequestBody DemandeIndividuel demandeIndividuel) {

        try {
            // Validation de la nature du client
            validateNatureClient(demandeIndividuel);

            // Validation des types de garanties (non requises pour un crédit fonctionnaire —
            // garantie = domiciliation du salaire — ni pour un groupe CFE — garantie = Plan Épargne ;
            // les autres types de groupe suivent les mêmes critères que le commercial)
            if (!CreditFonctionnaireValidator.isFonctionnaire(demandeIndividuel)
                    && !estGroupeCfe(demandeIndividuel)) {
                validateGaranties(demandeIndividuel.getGaranties());
            }

            // Validation des nouveaux champs obligatoires selon la nature du client
            validateNewFields(demandeIndividuel);

            // Groupe solidaire : contrôle complet de l'extension (type, mandataires, membres, longueurs)
            // AVANT l'insertion. Sans lui, une contrainte de demande_groupe/membre_groupe faisait échouer
            // l'insertion après la demande principale (rollback) tout en renvoyant un succès (analyse 2026-09-19).
            CreditGroupeValidator.validateDemande(demandeIndividuel);

            // Une demande GROUPE suit le meme circuit que le particulier : saisie ->
            // EN_ATTENTE_DA -> affectation par le DA -> prise en charge par l'agent.
            // Le circuit est impose ici (cote serveur), quel que soit le payload.
            boolean isGroupe = CreditGroupeValidator.isGroupe(demandeIndividuel);
            // Circuit accueil : groupe (toujours) ou particulier saisi par l'accueil (le front
            // envoie validationState = EN_ATTENTE_DA). Le saisissant est identifie ICI, cote
            // serveur, et non plus par un second appel du front (PUT marquer-reception) lance
            // sans attente juste avant la navigation : quand ce second appel se perdait, la
            // demande partait chez le DA sans saisie_par, et apres un renvoi en correction
            // personne ne pouvait plus la corriger ni la rediligenter (dossier 10610, 16/11/2026).
            boolean circuitAccueil = isGroupe || "EN_ATTENTE_DA".equals(demandeIndividuel.getValidationState());
            User saisissant = null;
            if (circuitAccueil) {
                // La reception d'une demande est reservee a la fonction accueil (role AGENT_ACCUEIL,
                // ou AGENT_CREDIT avec fonction ACCUEIL activee par le DA) : mieux vaut refuser la
                // saisie que de creer une demande orpheline.
                saisissant = authentication != null ? userClient.getUserByUuid(authentication.getName()) : null;
                requireFonctionAccueil(saisissant);
                demandeIndividuel.setValidationState("EN_ATTENTE_DA");
            }

            // Le numero de membre, et ceux des membres d'un groupe, doivent exister dans SAF
            // (base de production). Inconnu ou mal forme : refus. SAF indisponible : la saisie
            // passe, marquee pour reverification (26/10/2026).
            io.digiservices.ecreditservice.service.MembreSafService.Verifications verifications =
                    membreSaf.controler(demandeIndividuel);

            // Statut Nouveau / Renouvellement et rang : calcules ici depuis SAF (V236). La valeur
            // du navigateur n'est gardee que si SAF ne repond pas, et la demande le dit.
            preSaisie.figerProfil(demandeIndividuel);

            DemandeResponse result = demandeIndService.addDemandeIndWithGaranties(demandeIndividuel);

            if (!result.isSuccess() || result.getDemandeId() == null || result.getDemandeId() <= 0) {
                // Jamais de 201 sur une insertion annulée : l'agent doit voir l'échec et ressaisir
                log.error("Création de demande refusée par la base (nature={}, membre={}) : {}",
                        demandeIndividuel.getNatureClient(), demandeIndividuel.getNumeroMembre(), result.getMessage());
                throw new ValidationException("La demande n'a PAS été enregistrée : "
                        + (result.getMessage() == null ? "erreur inconnue" : result.getMessage()));
            }

            membreSaf.marquer(result.getDemandeId(), verifications);
            preSaisie.tracer(authentication == null ? null : authentication.getName(), result.getDemandeId(), demandeIndividuel);

            if (circuitAccueil && saisissant != null) {
                // Trace du saisissant (saisie_par) : indispensable au retour accueil
                // (annulation DA -> CORRECTION_ACCUEIL -> rediligence par le saisissant).
                // Le PUT marquer-reception que le front envoie encore ensuite est idempotent.
                workflowService.marquerReception(result.getDemandeId(), saisissant.getUserId(),
                        saisissant.getFirstName() + " " + saisissant.getLastName());
            }

            Map<String, Object> data = Map.of(
                    "demandeId", result.getDemandeId(),
                    "message", result.getMessage(),
                    "success", result.isSuccess(),
                    "natureClient", demandeIndividuel.getNatureClient(),
                    "prefecture", demandeIndividuel.getPrefecture() != null ?
                            demandeIndividuel.getPrefecture() : "",
                    "sousPrefecture", demandeIndividuel.getSousPrefecture() != null ?
                            demandeIndividuel.getSousPrefecture() : ""
            );

            return ResponseEntity
                    .created(URI.create("/api/demandes/" + result.getDemandeId()))
                    .body(Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .data(data)
                            .message("Demande créée avec succès")
                            .status(CREATED)
                            .statusCode(CREATED.value())
                            .build());

        } catch (ValidationException e) {
            log.error("Erreur de validation: ", e);
            return ResponseEntity
                    .status(HttpStatus.BAD_REQUEST)
                    .body(Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .message("Erreur de validation: " + e.getMessage())
                            .status(HttpStatus.BAD_REQUEST)
                            .statusCode(HttpStatus.BAD_REQUEST.value())
                            .build());
        } catch (Exception e) {
            log.error("Erreur lors de la création de la demande: ", e);
            return ResponseEntity
                    .status(HttpStatus.BAD_REQUEST)
                    .body(Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .message("Erreur: " + e.getMessage())
                            .status(HttpStatus.BAD_REQUEST)
                            .statusCode(HttpStatus.BAD_REQUEST.value())
                            .build());
        }
    }

    /**
     * Valide la nature du client
     * @param demande La demande à valider
     * @throws ValidationException Si la nature du client n'est pas valide
     */
    /** Accueil = role AGENT_ACCUEIL, ou AGENT_CREDIT avec fonction ACCUEIL activee par le DA. */
    private void requireFonctionAccueil(User user) {
        if (user == null) {
            throw new ApiException("Utilisateur non identifie");
        }
        if ("AGENT_ACCUEIL".equals(user.getRole())) {
            return;
        }
        if ("AGENT_CREDIT".equals(user.getRole())
                && workflowService.getMesFonctions(user.getUserId()).contains("ACCUEIL")) {
            return;
        }
        throw new ApiException("La reception d'une demande (circuit accueil) est reservee aux agents d'accueil");
    }

    private void validateNatureClient(DemandeIndividuel demande) {
        String natureClient = demande.getNatureClient();

        if (natureClient == null || natureClient.isBlank()) {
            // Valeur par défaut si non spécifiée
            demande.setNatureClient("Demande credit Pour Particulier");
            return;
        }

        if (!VALID_NATURE_CLIENT.contains(natureClient)) {
            throw new ValidationException(
                    "Nature de client invalide: '" + natureClient + "'. " +
                            "Valeurs autorisées: " + String.join(", ", VALID_NATURE_CLIENT)
            );
        }

        // Validation spécifique pour PME/PMI - le nom de la personne morale est obligatoire
        if ("Demande de Credit Pour PME/PMI".equals(natureClient)) {
            if (demande.getNomPersonneMorale() == null || demande.getNomPersonneMorale().isBlank()) {
                throw new ValidationException(
                        "Le nom de l'entreprise est obligatoire pour une demande PME/PMI"
                );
            }
        }

        // Validation spécifique Fonctionnaire (quotité, domiciliation, périodicité mensuelle)
        CreditFonctionnaireValidator.validateDemande(demande);
    }

    /**
     * Valide les garanties proposées
     * @param garanties Liste des garanties à valider
     * @throws ValidationException Si une garantie a un type invalide
     */
    /** Groupe solidaire de type CFE : pas de garanties saisies, la garantie est le Plan Épargne. */
    private static boolean estGroupeCfe(DemandeIndividuel demande) {
        return CreditGroupeValidator.isGroupe(demande)
                && demande.getDemandeGroupe() != null
                && "CFE".equals(demande.getDemandeGroupe().getTypeGroupe());
    }

    private void validateGaranties(List<GarantiePropose> garanties) {
        if (garanties == null || garanties.isEmpty()) {
            throw new ValidationException("Au moins une garantie est obligatoire");
        }

        for (int i = 0; i < garanties.size(); i++) {
            GarantiePropose garantie = garanties.get(i);

            if (garantie.getTypeGarantie() == null || garantie.getTypeGarantie().isBlank()) {
                throw new ValidationException(
                        "Le type de garantie est obligatoire pour la garantie #" + (i + 1)
                );
            }

            if (!VALID_TYPE_GARANTIE.contains(garantie.getTypeGarantie())) {
                throw new ValidationException(
                        "Type de garantie invalide pour la garantie #" + (i + 1) + ": '" +
                                garantie.getTypeGarantie() + "'. " +
                                "Valeurs autorisées: " + String.join(", ", VALID_TYPE_GARANTIE)
                );
            }

            if (garantie.getDescriptionGarantie() == null || garantie.getDescriptionGarantie().isBlank()) {
                throw new ValidationException(
                        "La description est obligatoire pour la garantie #" + (i + 1)
                );
            }

            if (garantie.getValeurGarantie() == null ||
                    garantie.getValeurGarantie().compareTo(java.math.BigDecimal.ZERO) <= 0) {
                throw new ValidationException(
                        "La valeur de la garantie #" + (i + 1) + " doit être supérieure à 0"
                );
            }
        }
    }

    /**
     * Valide les nouveaux champs ajoutés
     * @param demande La demande à valider
     * @throws ValidationException Si un champ obligatoire est manquant
     */
    /** Valeurs acceptées par la contrainte demandeindividuel_object_credit_check (V26 + V151). */
    private static final java.util.Set<String> OBJETS_CREDIT = java.util.Set.of(
            "Fond de roulement", "Investissement", "Invest+Fond de Roulement", "Bon de Commande",
            "Campagne agricole", "Autre");

    private void validateNewFields(DemandeIndividuel demande) {
        // Objet du crédit : message explicite plutôt qu'une violation de contrainte en base
        if (demande.getObjectCredit() == null || !OBJETS_CREDIT.contains(demande.getObjectCredit())) {
            throw new ValidationException("Objet du crédit invalide : '" + demande.getObjectCredit()
                    + "' (attendu : " + String.join(", ", OBJETS_CREDIT) + ")");
        }

        // La préfecture et sous-préfecture sont optionnelles mais si fournies,
        // elles doivent avoir une longueur raisonnable
        if (demande.getPrefecture() != null && demande.getPrefecture().length() > 255) {
            throw new ValidationException("La préfecture ne doit pas dépasser 255 caractères");
        }

        if (demande.getSousPrefecture() != null && demande.getSousPrefecture().length() > 255) {
            throw new ValidationException("La sous-préfecture ne doit pas dépasser 255 caractères");
        }

        // Validation du surnom (sernom) si fourni
        if (demande.getSernom() != null && demande.getSernom().length() > 255) {
            throw new ValidationException("Le surnom ne doit pas dépasser 255 caractères");
        }

        // Validation de la catégorie si fournie
        if (demande.getCategorie() != null && demande.getCategorie().length() > 100) {
            throw new ValidationException("La catégorie ne doit pas dépasser 100 caractères");
        }

        // Validation des noms de famille
        if (demande.getNomPere() != null && demande.getNomPere().length() > 255) {
            throw new ValidationException("Le nom du père ne doit pas dépasser 255 caractères");
        }

        if (demande.getNomMere() != null && demande.getNomMere().length() > 255) {
            throw new ValidationException("Le nom de la mère ne doit pas dépasser 255 caractères");
        }

        if (demande.getNomConjoint() != null && demande.getNomConjoint().length() > 255) {
            throw new ValidationException("Le nom du conjoint ne doit pas dépasser 255 caractères");
        }

        // Validation de la nature d'activité si fournie
        if (demande.getNatureActivite() != null && demande.getNatureActivite().length() > 255) {
            throw new ValidationException("La nature de l'activité ne doit pas dépasser 255 caractères");
        }
    }

    @GetMapping("/{demandeId}")
    public ResponseEntity<Response> getDemandeWithGaranties(@NotNull Authentication authentication,
                                                            @PathVariable(name = "demandeId") Long demandeId)
    {
        try {
            DemandeIndividuel demandeIndividuel = demandeIndService.getDemandeWithGaranties(demandeId);
            //get Instance user connected
            User user = userClient.getUserByUuid(authentication.getName());

            // check if demandeid existe in demande_credit
            DemandeCredit demande_credit = demandeCreditService.getDemandeCreditByDemandeInd(demandeIndividuel.getDemandeIndividuelId());

            //Get Information Dossier by demandeIndividuelId
            DossierCreditDto dossierCredit = analyseService.getDossierByDemandeIndividuelId(demandeId);

            // Get Analyse Financiere status
            AnalyseFinanciereDto analyseFinanciere = null;
            try {
                analyseFinanciere = analyseFinanciereService.getAnalyseByDemandeId(demandeId);
            } catch (Exception e) {
                log.debug("Aucune analyse financiere trouvée pour la demande {}", demandeId);
            }

            // Calculer la somme des valeurEmprunte des garanties pour R.6
            BigDecimal totalValeurEmprunte = BigDecimal.ZERO;
            if (demandeIndividuel.getGaranties() != null) {
                totalValeurEmprunte = demandeIndividuel.getGaranties().stream()
                        .map(g -> g.getValeurEmprunte() != null ? g.getValeurEmprunte() : BigDecimal.ZERO)
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
            }

            // Créer la réponse avec ou sans demandeCredit
            Map<String, Object> responseData = new HashMap<>();
            responseData.put("demandeIndividuel", demandeIndividuel);
            responseData.put("user", user);
            responseData.put("totalValeurEmprunte", totalValeurEmprunte);

            if (demande_credit != null) {
                responseData.put("demande_credit", demande_credit);
                responseData.put("hasDemandeCredit", true);
            } else {
                responseData.put("demande_credit", null);
                responseData.put("hasDemandeCredit", false);
            }

            if (dossierCredit != null) {
                responseData.put("dossierCredit", dossierCredit);
                responseData.put("hasDossierCredit", true);
            } else {
                responseData.put("dossierCredit", null);
                responseData.put("hasDossierCredit", false);
            }

            // Ajouter les informations de l'analyse financière
            if (analyseFinanciere != null) {
                responseData.put("analyseFinanciere", analyseFinanciere);
                responseData.put("hasAnalyseFinanciere", true);
                responseData.put("analyseStatut", analyseFinanciere.getStatut());
            } else {
                responseData.put("analyseFinanciere", null);
                responseData.put("hasAnalyseFinanciere", false);
                responseData.put("analyseStatut", null);
            }

            return ResponseEntity.ok(
                    Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .data(responseData)
                            .message(demande_credit != null ?
                                    "Demande récupérée avec succès" :
                                    "Demande récupérée avec succès (pas encore de demande de crédit associée)")
                            .status(OK)
                            .statusCode(OK.value())
                            .build()
            );
        } catch (Exception e) {
            log.error("Erreur lors de la récupération de la demande: ", e);
            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .message("Erreur interne du serveur")
                            .status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .statusCode(HttpStatus.INTERNAL_SERVER_ERROR.value())
                            .build());
        }
    }

    @GetMapping("/attente")
    public ResponseEntity<Response> listDemandAttente(@NotNull Authentication authentication,
                                                      HttpServletRequest request)
    {
        log.info("🔍 Endpoint /attente appelé avec authentication: {}", authentication.getName());

        User user = userClient.getUserByUuid(authentication.getName());

        // AJOUT : Log de debug
        log.info("✅ User récupéré: {} avec rôle: {}", user != null ? user.getUsername() : "NULL",
                user != null ? user.getRole() : "NULL");

        if (user == null) {
            log.error("❌ User not found pour UUID: {}", authentication.getName());
            throw new ApiException("User not found");
        }

        Map<String, Object> responseData = new HashMap<>();

        // Role-based logic
        if ("DA".equals(user.getRole())) {
            // DA gets all demands from their agency
            responseData.put("demandeAttentes",
                    demandeIndService.getListDemandeAttente(null, user.getAgenceId(), user.getUserId()));
            responseData.put("creditDtos", Collections.emptyList());
            responseData.put("pointVente", null);
        } else {
            // Regular user gets demands from their point de vente
            responseData.put("demandeAttentes",
                    demandeIndService.getListDemandeAttente(user.getPointventeId(), user.getAgenceId(), user.getUserId()));
            responseData.put("nombreDemandeInd",
                    demandeIndService.countNombreCreditAttente(user.getPointventeId(), user.getUserId()));
            responseData.put("creditDtos",
                    demandeIndService.getListCreditByPos(user.getPointventeId()));
            responseData.put("pointVente",
                    user.getPointventeId() != null ?
                            userClient.getPointVenteClient(user.getPointventeId()) : null);
        }

        // Common for both roles
        responseData.put("agence",
                user.getAgenceId() != null ?
                        userClient.getAgenceById(user.getAgenceId()) : null);

        return created(getUri()).body(getResponse(request, responseData,
                "Liste des demandes en attente", OK));
    }


    @GetMapping("/detail/{demandeIndividuel_id}")
    public ResponseEntity<Response> getDetailDemandeInd(@NotNull Authentication authentication,
                                                      @PathVariable(name = "demandeIndividuel_id") Long demandeIndividuel_id,
                                                      HttpServletRequest request) {
        DemandeIndividuel demandeIndividuel = demandeIndService.getDetailDemandeIndividuel(demandeIndividuel_id);
        var message = "";
        if(demandeIndividuel.getStatutDemande().equals("EN_ATTENTE") && demandeIndividuel.getValidationState().equals("SELECTION")){
            message = "Demande encours de Selection par l'agent";
        }if(demandeIndividuel.getStatutDemande().equals("EN_ATTENTE") && demandeIndividuel.getValidationState().equals("APPROVED")){
            message = "Demande approvée pour la selection par l'agent de Crédit";
        }else{
            message = "Nouvelle Demande";
        }
        return created(getUri()).body(getResponse(request,Map.of(
                "demandeIndividuel",demandeIndividuel,
                "documents",selectionService.getAllImages(demandeIndividuel_id),
                "pointVente",userClient.getPointVenteClient(Long.valueOf(demandeIndividuel.getPos()))
                ), message, OK));
    }

    @GetMapping("/selection")
    public ResponseEntity<Response> listeDemandeCreditSelection(@NotNull Authentication authentication,
                                                      HttpServletRequest request) {
        User utilisateur = userClient.getUserByUuid(authentication.getName());
        return created(getUri()).body(getResponse(request,
                                          Map.of("demandeAttentes",demandeIndService.getListDemandeCreditByDate(utilisateur.getPointventeId(), utilisateur.getUserId())), "Liste des demandes en attente", OK));
    }

    /**
     * Approbation d'une demande par l'agent de crédit (bouton « Approuver la demande »).
     * V149 : ce point d'entrée n'accepte plus qu'APPROVED, par un AGENT_CREDIT, sur un dossier en cours
     * d'instruction, et seulement si le dossier est complet (ce que le DA exige pour valider) — un dossier
     * approuvé incomplet restait bloqué chez le DA sans bouton de validation (analyse 2026-09-19).
     */
    @PatchMapping("/update/{statut}/{codUsuarios}/{demandeindividuel_id}")
    public ResponseEntity<Response> updateDemandeInd(@NotNull Authentication authentication,
                                                     @PathVariable(name = "statut") String statut,
                                                     @PathVariable(name = "codUsuarios") String codUsuarios,
                                                     @PathVariable(name = "demandeindividuel_id") Long demandeindividuel_id,
                                                     HttpServletRequest request) {
        if (!"APPROVED".equals(statut)) {
            throw new ValidationException("Seule l'approbation (APPROVED) par l'agent de crédit est autorisée ici");
        }
        User utilisateur = userClient.getUserByUuid(authentication.getName());
        if (utilisateur == null || !"AGENT_CREDIT".equals(utilisateur.getRole())) {
            throw new ValidationException("Seul l'agent de crédit en charge du dossier peut l'approuver");
        }
        verifierDossierCompletAvantApprobation(demandeindividuel_id);
        demandeIndService.updateStatutDemandeInd(demandeindividuel_id,statut,codUsuarios);
        // V229 : l'avis de l'agent est fige a l'approbation, avec son compte (ce chemin ne l'ecrivait pas).
        avisActeurs.figerAvisAgent(demandeindividuel_id, utilisateur.getUserId());
        return created(getUri()).body(getResponse(request, emptyMap(), "Mise à jour effectué avec Success", OK));
    }

    /**
     * Même règle que le bloc « Validation hiérarchique DA » du détail : dossier de crédit constitué, et
     * analyse financière soumise quand le bilan est requis (montant >= 50 M). Les natures Fonctionnaire,
     * groupe CFE et groupes agricoles CAS / CAS-R ont leurs propres contrôles (analyse charges, analyse agricole).
     */
    private void verifierDossierCompletAvantApprobation(Long demandeId) {
        DemandeIndividuel demande = demandeIndService.getDemandeWithGaranties(demandeId);
        if (CreditFonctionnaireValidator.isFonctionnaire(demande) || estGroupeCfe(demande)
                || CreditGroupeValidator.isGroupeAgricole(demande)) {
            return;
        }
        if (analyseService.getDossierByDemandeIndividuelId(demandeId) == null) {
            throw new ValidationException("Approbation impossible : le dossier de crédit n'est pas encore constitué. "
                    + "Complétez-le avant d'approuver, sinon le Directeur d'Agence ne pourra pas valider la demande.");
        }
        boolean bilanRequis = demande.getMontantDemande() != null
                && demande.getMontantDemande().compareTo(new java.math.BigDecimal("50000000")) >= 0;
        if (bilanRequis) {
            AnalyseFinanciereDto analyse = null;
            try {
                analyse = analyseFinanciereService.getAnalyseByDemandeId(demandeId);
            } catch (Exception e) {
                log.debug("Aucune analyse financiere pour la demande {}", demandeId);
            }
            String statutAnalyse = analyse != null ? analyse.getStatut() : null;
            if (!"SOUMISE".equals(statutAnalyse) && !"VALIDEE".equals(statutAnalyse)) {
                throw new ValidationException("Approbation impossible : pour un montant de 50 000 000 GNF ou plus, "
                        + "l'analyse financière (bilan et flux de trésorerie) doit être soumise avant l'approbation.");
            }
        }
    }

    /**
     * Transformation d'un crédit existant (mis en place avant l'intégration du crédit
     * fonctionnaire) en crédit fonctionnaire, depuis l'environnement de chaque acteur :
     * AGENT_CREDIT, DA, DR, DE (MANAGER service DE) et SUPER_ADMIN. Après transformation,
     * le dossier retourne à l'agent de crédit (SELECTION) pour reprise complète du processus.
     */
    @PutMapping("/demande/{demandeindividuel_id}/transformer-fonctionnaire")
    public ResponseEntity<Response> transformerEnFonctionnaire(@NotNull Authentication authentication,
                                                               @PathVariable(name = "demandeindividuel_id") Long demandeindividuelId,
                                                               @RequestBody DemandeFonctionnaire extension,
                                                               HttpServletRequest request) {
        User user = userClient.getUserByUuid(authentication.getName());
        boolean autorise = user != null
                && (Set.of("AGENT_CREDIT", "DA", "DR", "SUPER_ADMIN").contains(user.getRole())
                    || ("MANAGER".equals(user.getRole()) && "DE".equalsIgnoreCase(user.getService())));
        if (!autorise) {
            throw new ApiException("Transformation réservée à l'agent de crédit, au DA, au DR, à la DE ou à l'administrateur");
        }
        demandeIndService.transformerEnFonctionnaire(demandeindividuelId, extension);
        log.info("Demande {} transformée en crédit fonctionnaire par {} {} ({}) — retour à l'agent de crédit",
                demandeindividuelId, user.getFirstName(), user.getLastName(), user.getRole());
        return created(getUri()).body(getResponse(request, emptyMap(),
                "Demande transformée en crédit fonctionnaire et renvoyée à l'agent de crédit", OK));
    }

    /**
     * Anti-doublon : signale la demande encore en cours d'un membre (ni rejetée,
     * ni définitivement validée). Utilisé par le formulaire à la saisie du N° membre.
     */
    @GetMapping("/demande-en-cours/{numeroMembre}")
    public ResponseEntity<Response> demandeEnCours(@NotNull Authentication authentication,
                                                   @PathVariable(name = "numeroMembre") String numeroMembre,
                                                   HttpServletRequest request) {
        var enCours = demandeIndService.getDemandeEnCours(numeroMembre);
        Map<String, Object> data = new HashMap<>();
        data.put("enCours", enCours.isPresent());
        data.put("joursRefus", io.digiservices.ecreditservice.service.impl.DemandeIndServiceImpl.JOURS_REFUS_DOUBLON);
        enCours.ifPresent(d -> {
            // bloquante = la saisie sera refusée ; sinon avertissement seulement (ancienne demande)
            data.put("bloquante", io.digiservices.ecreditservice.service.impl.DemandeIndServiceImpl.doublonBloquant(d));
            data.put("ageJours", d.getCreatedAt() == null ? null
                    : java.time.temporal.ChronoUnit.DAYS.between(d.getCreatedAt().toLocalDate(), java.time.LocalDate.now()));
            data.put("demandeIndividuelId", d.getDemandeIndividuelId());
            data.put("nom", d.getNom());
            data.put("prenom", d.getPrenom());
            data.put("montantDemande", d.getMontantDemande());
            data.put("validationState", d.getValidationState());
            data.put("createdAt", d.getCreatedAt());
        });
        return created(getUri()).body(getResponse(request, data, "Contrôle demande en cours effectué", OK));
    }

    @GetMapping("/existNumeroMembre/{numeroMembre}")
    public ResponseEntity<Response> listeDemandeCreditSelection(@NotNull Authentication authentication,
                                                                @PathVariable(name = "numeroMembre") String numeroMembre,
                                                                HttpServletRequest request) {
        return created(getUri()).body(getResponse(request,Map.of("existMembre",demandeIndService.existMembre(numeroMembre)), "Numero Membre existe", OK));
    }

    @GetMapping("/lastDemandeInd/{numeroMembre}")
    public ResponseEntity<Response> lastDemandeByNumeroMembre(@NotNull Authentication authentication,
                                                              @PathVariable(name = "numeroMembre") String numeroMembre,
                                                      HttpServletRequest request)
    {
        return created(getUri()).body(getResponse(request,Map.of("demandeIndividuel",demandeIndService.getLastDemandeInd(numeroMembre),"user",userClient.getUserByUuid(authentication.getName())), "Information detaillée de la demande de Crédit", OK));
    }


    @PostMapping("/startCredit/{numeroMembre}")
    public ResponseEntity<Response> startCredit(@NotNull Authentication authentication,
                                                  @PathVariable(name = "numeroMembre") String numeroMembre,HttpServletRequest request)
    {
        demandeIndService.addNewCredit(numeroMembre,userClient.getUserByUuid(authentication.getName()).getUserId());
        return created(getUri()).body(getResponse(request, emptyMap(), "Nouvelle mise en place de credit", CREATED));
    }


    @GetMapping("/listCredit")
    public ResponseEntity<Response> ListCreditAttente(@NotNull Authentication authentication,
                                                      HttpServletRequest request) {

        User user = userClient.getUserByUuid(authentication.getName());
        Long agenceId = user.getAgenceId();

        Map<String, Object> responseData = new HashMap<>();
        responseData.put("demandeAnalyseCredits", demandeIndService.listDemandeAnalyseCreditByUserId());
        responseData.put("creditDtos", demandeIndService.getListCreditAttente(agenceId));
        responseData.put("agence", agenceId != null ? userClient.getAgenceById(agenceId) : null);

        return created(getUri()).body(getResponse(request, responseData,
                "Liste des Credits Pour la Mise en Place", OK));
    }

    @GetMapping("/viewCredit/{referenceCredit}/{numeroMembre}/{userId}")
    public ResponseEntity<Response> viewInstanceCredit(@NotNull Authentication authentication,
                                                      @PathVariable(name = "referenceCredit") String referenceCredit,
                                                      @PathVariable(name = "numeroMembre") String numeroMembre,
                                                       @PathVariable(name = "userId") Long userId,
                                                      HttpServletRequest request)
    {
        return created(getUri()).body(getResponse(request,Map.of("instanceCreditInd",
                demandeIndService.getInstanceCredit(referenceCredit),
//                        "membre",ebankingClient.getClientes(numeroMembre),
                        "products",
                demandeIndService.getListProductByRef(referenceCredit),"charges",
                demandeIndService.getListChargeByRef(referenceCredit),"garantieCaution",
                demandeIndService.getListGarantiePersonneCautionByRef(referenceCredit),"user",
                userClient.getUserById(userId),
                        "noteProfile",
                demandeIndService.getLastNoteProfile(referenceCredit), "noteAnalyse",
                        demandeIndService.getLastNoteAnalyse(referenceCredit), "noteGarantie",
                demandeIndService.getLasteGarantie(referenceCredit),
                        "membre", ebankingClient.getClientes(numeroMembre),
                "creditDto", demandeIndService.getCreditByReference(referenceCredit)
                ),
                "Voir Information detaillée du credit", OK));
    }


    @PostMapping("/addNoteProfile/{referenceCredit}")
    public ResponseEntity<Response> noteProfile(@NotNull Authentication authentication,
                                                @RequestBody NoteProfile noteProfile,
                                                @PathVariable(name = "referenceCredit") String referenceCredit,
                                                HttpServletRequest request)
    {
        demandeIndService.addNoteProfile(referenceCredit,noteProfile);
        return created(getUri()).body(getResponse(request,Map.of("noteProfile",
                demandeIndService.getLastNoteProfile(referenceCredit), "noteAnalyse",
                demandeIndService.getLastNoteAnalyse(referenceCredit), "noteGarantie",
                demandeIndService.getLasteGarantie(referenceCredit)), "Note profil Successful", CREATED));
    }

    @PostMapping("/addNoteAnalyse/{referenceCredit}")
    public ResponseEntity<Response> noteAnalyse(@NotNull Authentication authentication,
                                                @RequestBody NoteAnalyse noteAnalyse,
                                                @PathVariable(name = "referenceCredit") String referenceCredit,
                                                HttpServletRequest request)
    {
        demandeIndService.addNoteAnalyse(referenceCredit,noteAnalyse);
        return created(getUri()).body(getResponse(request,Map.of("noteProfile",
                demandeIndService.getLastNoteProfile(referenceCredit), "noteAnalyse",
                demandeIndService.getLastNoteAnalyse(referenceCredit), "noteGarantie",
                demandeIndService.getLasteGarantie(referenceCredit)), "Note Analyse Successful", CREATED));
    }

    @PostMapping("/addNoteGarantie/{referenceCredit}")
    public ResponseEntity<Response> noteGarantie(@NotNull Authentication authentication,
                                                @RequestBody NoteGarantie noteGarantie,
                                                @PathVariable(name = "referenceCredit") String referenceCredit,
                                                HttpServletRequest request)
    {
        demandeIndService.addNoteGarantie(referenceCredit,noteGarantie);
        return created(getUri()).body(getResponse(request,Map.of("noteProfile",
                demandeIndService.getLastNoteProfile(referenceCredit), "noteAnalyse",
                demandeIndService.getLastNoteAnalyse(referenceCredit), "noteGarantie",
                demandeIndService.getLasteGarantie(referenceCredit)), "Note Garantie Successful", CREATED));
    }

    /**
     *  Cette action est execute par le DA
     * @param authentication
     * @param threshold
     * @param appreciation
     * @param request
     * @return
     */
    @PostMapping("/calculate/{threshold}")
    public ResponseEntity<Response> calculate_notes_and_update_credit(@NotNull Authentication authentication,
                                                                      @PathVariable(name = "threshold")BigDecimal threshold,
                                                                      @RequestBody Appreciation appreciation,
                                                                      HttpServletRequest request)
    {
        return created(getUri()).body(getResponse(request,Map.of("resultNote",demandeIndService.calculate_notes_and_update_credit(threshold,appreciation)),"Calcul effectué avec success", OK));
    }


    @GetMapping("/viewDetailCredit/{referenceCredit}/{numeroMembre}")
    public ResponseEntity<Response> viewInformationCreditAfterNotation(@NotNull Authentication authentication,
                                                                       @PathVariable(name = "referenceCredit") String referenceCredit,
                                                                       @PathVariable(name = "numeroMembre") String numeroMembre,

                                                                       HttpServletRequest request)
    {
        User user =userClient.getUserById(userClient.getUserByUuid(authentication.getName()).getUserId());
        return created(getUri()).body(getResponse(request, Map.ofEntries(
                        Map.entry("instanceCreditInd", demandeIndService.getInstanceCredit(referenceCredit)),
                        Map.entry("membre", ebankingClient.getClientes(numeroMembre)),
                        Map.entry("products", demandeIndService.getListProductByRef(referenceCredit)),
                        Map.entry("charges", demandeIndService.getListChargeByRef(referenceCredit)),
                        Map.entry("garantieCaution", demandeIndService.getListGarantiePersonneCautionByRef(referenceCredit)),
                        Map.entry("user", user),
                        Map.entry("noteProfile", demandeIndService.getLastNoteProfile(referenceCredit)),
                        Map.entry("noteAnalyse", demandeIndService.getLastNoteAnalyse(referenceCredit)),
                        Map.entry("noteGarantie", demandeIndService.getLasteGarantie(referenceCredit)),
                        Map.entry("appreciation", demandeIndService.getAppreciation(referenceCredit)),

                        Map.entry("terms", ebankingClient.getAllTypePlazo()),
                        Map.entry("pointVente",user.getPointventeId()),
                        Map.entry("cumulCredit",ebankingClient.getCumulCreditoByCodClientes(numeroMembre)),
                        Map.entry("countCredit",ebankingClient.getNombreCreditByClientes(numeroMembre)),
                        Map.entry("inversions",ebankingClient.getAllInversion()),
                        Map.entry("actividas",ebankingClient.getAllActivida()),
                        Map.entry("sousActividas",ebankingClient.getAllSousActivite()),
                        Map.entry("sousSousActividas",ebankingClient.getAllSousSousActivite()),
                        Map.entry("requisitos",ebankingClient.getAllRequisito()),
                        Map.entry("originFonds",ebankingClient.getAllOrigineFond())

                ),
                "Voir Information detaillée du credit", OK));
    }

    @GetMapping("/startInsertingCredit/{referenceCredit}/{numeroMembre}/{userId}")
    public ResponseEntity<Response> startInsertingCredit(@NotNull Authentication authentication,
                                                         @PathVariable(name = "referenceCredit") String referenceCredit,
                                                         @PathVariable(name = "numeroMembre") String numeroMembre,
                                                         @PathVariable(name = "userId") Long userId,
                                                         HttpServletRequest request) {

        BigDecimal cumulCredit = BigDecimal.ZERO;
        Long countCredit = 0L;

        User user = userClient.getUserById(userId);
        CreditDto infoNewCredito = demandeIndService.getNewCreditByReference(referenceCredit);

        List<CreditosDto> listCreditos = ebankingClient.getAllCreditosByCodCliente(numeroMembre);

        if (listCreditos.isEmpty()) {
            cumulCredit = BigDecimal.ZERO;
            countCredit = 0L;
        } else {
            // Calculate cumulative credit amount (sum of all monCredito)
            cumulCredit = listCreditos.stream()
                    .filter(credito -> credito.getMonCredito() != null)
                    .map(CreditosDto::getMonCredito)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            // Count of credits
            countCredit = (long) listCreditos.size();

        }

        return created(getUri()).body(getResponse(request, Map.ofEntries(
                        Map.entry("membre", ebankingClient.getClientes(numeroMembre)),
                        Map.entry("user", user),
                        Map.entry("terms", ebankingClient.getAllTypePlazo()),
                        Map.entry("pointVente", user.getPointventeId()),
                        Map.entry("cumulCredit", cumulCredit),
                        Map.entry("countCredit", countCredit),
                        Map.entry("inversions", ebankingClient.getAllInversion()),
                        Map.entry("actividas", ebankingClient.getAllActivida()),
                        Map.entry("sousActividas", ebankingClient.getAllSousActivite()),
                        Map.entry("sousSousActividas", ebankingClient.getAllSousSousActivite()),
                        Map.entry("requisitos", ebankingClient.getAllRequisito()),
                        Map.entry("originFonds", ebankingClient.getAllOrigineFond()),
                        Map.entry("typeCredito", ebankingClient.getTypeCredito("00000", Long.valueOf(infoNewCredito.getTypeCredit()))),
                        Map.entry("creditDto", infoNewCredito)
                ),
                "Validation de la mise en place dans saf", OK));
    }


    @PatchMapping("/updateStateCredit/{referenceCredit}")
    public ResponseEntity<Response> updateInfoCredfit(@NotNull Authentication authentication,
                                                                      @PathVariable(name = "referenceCredit") String referenceCredit,
                                                                      HttpServletRequest request)
    {
        demandeIndService.updateStateCredit(referenceCredit);
        return created(getUri()).body(getResponse(request,emptyMap(),"Mise à jour Effectuée avec Success", OK));
    }

    @PostMapping("/processInsertingCredit/{referenceCredit}")
    public ResponseEntity<Response> processInsertingCredit(@NotNull Authentication authentication,
                                                           @PathVariable(name = "referenceCredit") String referenceCredit,
                                                           @RequestBody CreditRequest creditRequest,
                                                      HttpServletRequest request)
    {
        demandeIndService.updateStateCredit(referenceCredit);
        return created(getUri()).body(getResponse(request,Map.of("creditResponse",ebankingClient.createCredit(creditRequest)),"Mise à jour Effectuée avec Success", OK));
    }

    @GetMapping("/search")
    public ResponseEntity<Response> searchClientes(@RequestParam(name = "query") String query,
                                                      HttpServletRequest request)
    {
        return created(getUri()).body(getResponse(request,Map.of(
                "clientes",ebankingClient.searchClientes(query)), "Membre Trouvé", OK));
    }

    /**
     *  Get all delegation, all agence , all pointeVente, And all Type de credits
     * @param request
     * @return
     */

    @GetMapping("/newDemandeInd")
    public ResponseEntity<Response> newDemandeInd(HttpServletRequest request)
    {

        return created(getUri()).body(getResponse(request,Map.of(
                     "delegations",userClient.getAllDelegationOffLine(),
                     "agences",userClient.allAgenceOfLine(),
                        "pointVentes",userClient.pointVenteOffline()),

                "Nouvelle demande de credit", OK));
    }

    @GetMapping("/listPointVenteByAgence/{agenceId}")
    public ResponseEntity<Response> listPointVenteByAgence(@NotNull Authentication authentication,
                                                           @PathVariable(name = "agenceId") Long agenceId,
                                                           HttpServletRequest request)
    {
        return created(getUri()).body(getResponse(request,Map.of(
                        "pointVentes",userClient.getAllPointVentes(agenceId)),
                "Liste des Point de Vente", OK));
    }

    @GetMapping("/getListUsuariosByCodAgencia/{codAgencia}/{codPuesto}/{indActivo}")
    public ResponseEntity<Response> listPointVenteByAgence(@NotNull Authentication authentication,
                                                           @PathVariable(value="codAgencia") String codAgencia,
                                                           @PathVariable(value = "codPuesto") String codPuesto,
                                                           @PathVariable(value = "indActivo") String indActivo,
                                                           HttpServletRequest request)
    {
        return created(getUri()).body(getResponse(request,Map.of(
                        "usuarios",ebankingClient.getListUsuariosByCodAgenciaOffLine(codAgencia,codPuesto,indActivo)),
                "Liste des usager actifs dans saf", OK));
    }

    /**
     * Récupérer toutes les demandes avec garanties (sans pagination)
     * To activate Database migration
     */
    @GetMapping("/all-with-garanties")
    public ResponseEntity<Response> getAllDemandesWithGaranties(
            @NotNull Authentication authentication,
            @RequestParam(name = "agenceId", required = false) Long agenceId,
            @RequestParam(name = "pointVenteId", required = false) Long pointVenteId,
            @RequestParam(name = "scope", required = false, defaultValue = "TOUS") String scope)
    {
        try {
            // V148 : scope EN_COURS (page « dossiers en cours »), CLOTURES (approuves au niveau
            // final ou rejetes, page reservee DA / AGENT_CREDIT) ou TOUS (ancien comportement)
            if (!Set.of("EN_COURS", "CLOTURES", "TOUS").contains(scope)) {
                throw new ValidationException("scope invalide : " + scope + " (attendu EN_COURS, CLOTURES ou TOUS)");
            }
            // V127 : les dossiers affectes a l'agent connecte restent visibles meme
            // quand leur point de service differe de celui de l'agent
            User utilisateur = userClient.getUserByUuid(authentication.getName());
            List<DemandeIndividuel> demandes = demandeIndService.getAllDemandesWithGaranties(
                    agenceId, pointVenteId, utilisateur != null ? utilisateur.getUserId() : null, scope);

            return ResponseEntity.ok(
                    Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .data(Map.of(
                                    "demandes", demandes,
                                    "count", demandes.size()
                            ))
                            .message(String.format("Récupération de %d demandes avec succès", demandes.size()))
                            .status(OK)
                            .statusCode(OK.value())
                            .build()
            );
        } catch (ApiException e) {
            log.error("Erreur de validation: ", e);
            return ResponseEntity
                    .status(HttpStatus.BAD_REQUEST)
                    .body(Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .message(e.getMessage())
                            .status(HttpStatus.BAD_REQUEST)
                            .statusCode(HttpStatus.BAD_REQUEST.value())
                            .build());
        } catch (Exception e) {
            log.error("Erreur lors de la récupération des demandes: ", e);
            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .message("Erreur lors de la récupération des demandes")
                            .status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .statusCode(HttpStatus.INTERNAL_SERVER_ERROR.value())
                            .build());
        }
    }

    /**
     * Liste des credits par delegations
     */
    @GetMapping("/listCreditParDelegation")
    public ResponseEntity<Response> listCreditParDelegation(@NotNull Authentication authentication,
                                                            HttpServletRequest request) {
        return created(getUri()).body(getResponse(request, Map.of(
                        "listCreditParDelegation", demandeIndService.listCreditParDelegation()
                ),
                "Liste des Credits Par Délégation", OK));
    }

    @PutMapping("/updateDemandeComplete/{demandeId}")
    public ResponseEntity<Response> updateDemandeComplete(
            @NotNull Authentication authentication,
            @PathVariable(name = "demandeId") Long demandeId,
            @Valid @RequestBody DemandeIndividuel demandeIndividuel,
            HttpServletRequest request) {
        try {
            demandeIndividuel.setDemandeIndividuelId(demandeId);

            // Valider les garanties si fournies
            if (demandeIndividuel.getGaranties() != null && !demandeIndividuel.getGaranties().isEmpty()) {
                validateGaranties(demandeIndividuel.getGaranties());
            }

            // Re-contrôle bloquant de la quotité pour un crédit fonctionnaire
            CreditFonctionnaireValidator.validateDemande(demandeIndividuel);
            // Re-contrôle bloquant du groupe (somme des parts membres = montant)
            io.digiservices.ecreditservice.validation.CreditGroupeValidator.validateDemande(demandeIndividuel);

            // Le numero de membre reste modifiable en correction : meme controle SAF qu'a la creation.
            io.digiservices.ecreditservice.service.MembreSafService.Verifications verifications =
                    membreSaf.controler(demandeIndividuel);

            demandeIndService.updateDemandeComplete(demandeIndividuel);
            membreSaf.marquer(demandeId, verifications);

            // Retourner la demande mise a jour
            DemandeIndividuel updated = demandeIndService.getDemandeWithGaranties(demandeId);

            return ResponseEntity.ok(
                    Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .data(Map.of("demandeIndividuel", updated))
                            .message("Demande mise a jour avec succes")
                            .status(OK)
                            .statusCode(OK.value())
                            .build()
            );
        } catch (ValidationException e) {
            log.error("Erreur de validation: {}", e.getMessage());
            return ResponseEntity
                    .status(HttpStatus.BAD_REQUEST)
                    .body(Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .message("Erreur de validation: " + e.getMessage())
                            .status(HttpStatus.BAD_REQUEST)
                            .statusCode(HttpStatus.BAD_REQUEST.value())
                            .build());
        } catch (ApiException e) {
            log.error("Erreur: {}", e.getMessage());
            return ResponseEntity
                    .status(HttpStatus.BAD_REQUEST)
                    .body(Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .message(e.getMessage())
                            .status(HttpStatus.BAD_REQUEST)
                            .statusCode(HttpStatus.BAD_REQUEST.value())
                            .build());
        } catch (Exception e) {
            log.error("Erreur lors de la mise a jour de la demande: ", e);
            return ResponseEntity
                    .status(HttpStatus.INTERNAL_SERVER_ERROR)
                    .body(Response.builder()
                            .timeStamp(System.currentTimeMillis())
                            .message("Erreur lors de la mise a jour: " + e.getMessage())
                            .status(HttpStatus.INTERNAL_SERVER_ERROR)
                            .statusCode(HttpStatus.INTERNAL_SERVER_ERROR.value())
                            .build());
        }
    }




    private URI getUri() {
        return URI.create("/demandeInd");
    }
}
