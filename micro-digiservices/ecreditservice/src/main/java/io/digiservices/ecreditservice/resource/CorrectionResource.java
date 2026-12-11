package io.digiservices.ecreditservice.resource;

import feign.FeignException;
import io.digiservices.clients.EbankingClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.UpdateFicheSignaletiqueDTO;

import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.domain.Response;

import io.digiservices.ecreditservice.dto.MotifCorrection;
import io.digiservices.ecreditservice.dto.PersonnePhysique;
import io.digiservices.ecreditservice.dto.CorrectionDelegationStat;
import io.digiservices.ecreditservice.dto.CorrectionAgenceStat;
import io.digiservices.ecreditservice.dto.CorrectionPointVenteStat;
import io.digiservices.ecreditservice.dto.CorrectionEvolutionStat;
import io.digiservices.ecreditservice.exception.ValidationException;
import io.digiservices.ecreditservice.repository.ConsultationTransactionsRepository;
import io.digiservices.ecreditservice.repository.RetoucheCorrectionRepository;
import io.digiservices.ecreditservice.dto.RetoucheValidationDTO;
import io.digiservices.ecreditservice.service.CorrectionService;
import io.digiservices.ecreditservice.service.PerimetreAgentService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.common.errors.ResourceNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

import static io.digiservices.ecreditservice.utils.RequestUtils.getResponse;
import static org.springframework.http.HttpStatus.*;
import static org.springframework.http.ResponseEntity.created;

@RestController
@AllArgsConstructor
@RequestMapping("/ecredit")
@Slf4j
public class CorrectionResource {

    private final EbankingClient ebankingClient;

    private final CorrectionService correctionService;
    private final io.digiservices.ecreditservice.service.PerimetreCorrectionService perimetreCorrectionService;

    private final UserClient userClient;

    private final PerimetreAgentService perimetreAgentService;
    /** V230 : la regle des deux personnes sur les fiches d'un lot importe par le DA. */
    private final io.digiservices.ecreditservice.service.CorrectionLotService correctionLots;

    private final ConsultationTransactionsRepository consultationTransactionsRepository;
    private final RetoucheCorrectionRepository retoucheRepository;
    private final io.digiservices.ecreditservice.notification.NotificationMobileService notificationsMobiles;

    /** Périmètre d'action de l'agent connecté : code de son point de service (préfixe des numéros membre). */
    @GetMapping("/perimetre/agent")
    public ResponseEntity<Response> getPerimetreAgent(@NotNull Authentication authentication,
                                                      HttpServletRequest request) {
        User user = userClient.getUserByUuid(authentication.getName());
        return ResponseEntity.ok(getResponse(request,
                Map.of("perimetre", perimetreAgentService.perimetre(user)),
                "Périmètre d'action de l'agent", OK));
    }

    /** Membre hors du point de service de l'agent -> 403 avec message explicite. */
    @ExceptionHandler(ValidationException.class)
    public ResponseEntity<Response> handlePerimetre(ValidationException e, HttpServletRequest request) {
        return ResponseEntity.status(FORBIDDEN).body(getResponse(request,
                Map.of("error", e.getMessage()), e.getMessage(), FORBIDDEN));
    }

    /**
     * Récupère la fiche signalétique d'un client
     * @param authentication Authentication context
     * @param codCliente Code du client
     * @param request HttpServletRequest
     * @return La fiche signalétique complète
     */
    @GetMapping("/fiche-signaletique/{codCliente}")
    public ResponseEntity<Response> getFicheSignaletique(
            @NotNull Authentication authentication,
            @PathVariable("codCliente") String codCliente,
            HttpServletRequest request)
    {

        log.info("Récupération fiche signalétique via ecredit - Client: {}", codCliente);

        try {
            // Appel au service ebanking via Feign
            Map<String, Object> result = ebankingClient.getFicheSignaletique(codCliente);

            // Vérifier le statut de la réponse
            String status = (String) result.get("status");

            if ("SUCCESS".equals(status)) {
                log.info("Fiche signalétique récupérée avec succès - Client: {}", codCliente);
                return ResponseEntity.ok(
                        getResponse(request,
                                result,
                                "Fiche signalétique récupérée avec succès",
                                OK)
                );
            } else {
                log.warn("Échec de récupération - Client: {}, Status: {}", codCliente, status);
                return ResponseEntity.status(BAD_REQUEST).body(
                        getResponse(request,
                                result,
                                "Échec de récupération de la fiche signalétique",
                                BAD_REQUEST)
                );
            }

        } catch (FeignException.NotFound e) {
            log.warn("Client non trouvé: {}", codCliente);
            return ResponseEntity.status(NOT_FOUND).body(
                    getResponse(request,
                            Map.of("errorCode", "NOT_FOUND",
                                    "codCliente", codCliente,
                                    "message", "Client non trouvé"),
                            "Client non trouvé",
                            NOT_FOUND)
            );

        } catch (FeignException.BadRequest e) {
            log.error("Erreur de requête - Client: {}", codCliente, e);
            return ResponseEntity.status(BAD_REQUEST).body(
                    getResponse(request,
                            Map.of("errorCode", "BAD_REQUEST",
                                    "codCliente", codCliente,
                                    "message", "Requête invalide"),
                            "Erreur de validation",
                            BAD_REQUEST)
            );

        } catch (FeignException e) {
            log.error("Erreur Feign lors de la récupération - Client: {}", codCliente, e);

            // Déterminer le status HTTP de l'erreur Feign
            HttpStatus status = HttpStatus.resolve(e.status());
            if (status == null) {
                status = INTERNAL_SERVER_ERROR;
            }

            return ResponseEntity.status(status).body(
                    getResponse(request,
                            Map.of("errorCode", "FEIGN_ERROR",
                                    "codCliente", codCliente,
                                    "message", "Erreur de communication avec le service ebanking",
                                    "details", e.getMessage()),
                            "Erreur de communication",
                            status)
            );

        } catch (Exception e) {
            log.error("Erreur inattendue lors de la récupération - Client: {}", codCliente, e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR).body(
                    getResponse(request,
                            Map.of("errorCode", "INTERNAL_ERROR",
                                    "codCliente", codCliente,
                                    "message", "Une erreur inattendue s'est produite"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR)
            );
        }
    }


    /**
     * Derniers mouvements d'un compte du client, Production et Middleware cote a cote, pour la
     * ligne depliable du tableau de rapprochement. ebanking verifie que le compte appartient au
     * client ; chaque appel (reussi, refuse ou en erreur) est journalise pour l'audit (V162).
     */
    @GetMapping("/fiche-signaletique-with-solde/{codCliente}/comptes/{numCuenta}/dernieres-transactions")
    public ResponseEntity<Response> getDernieresTransactionsCompte(@NotNull Authentication authentication,
                                                                   @PathVariable("codCliente") String codCliente,
                                                                   @PathVariable("numCuenta") String numCuenta,
                                                                   @RequestParam(name = "limite", defaultValue = "5") int limite,
                                                                   HttpServletRequest request) {
        User user = userClient.getUserByUuid(authentication.getName());
        log.info("Dernieres transactions - user {} client {} compte {}", user.getUserId(), codCliente, numCuenta);
        try {
            Map<String, Object> result = ebankingClient.getDernieresTransactionsCompte(codCliente, numCuenta, limite);
            Map<String, Object> transactions = (Map<String, Object>) result.get("data");
            Integer nbProd = tailleListe(transactions, "production");
            Integer nbMw = tailleListe(transactions, "middleware");
            Boolean mwDispo = transactions == null ? null : (Boolean) transactions.get("middlewareDisponible");
            consultationTransactionsRepository.journaliser(user.getUserId(), user.getUsername(), user.getRole(),
                    codCliente, numCuenta, limite, "OK", nbProd, nbMw, mwDispo, null);

            Map<String, Object> data = new HashMap<>();
            data.put("transactions", transactions);
            return ResponseEntity.ok(getResponse(request, data, "Dernières transactions récupérées", OK));

        } catch (FeignException.NotFound e) {
            consultationTransactionsRepository.journaliser(user.getUserId(), user.getUsername(), user.getRole(),
                    codCliente, numCuenta, limite, "REFUSE", null, null, null, "Compte etranger au client");
            return ResponseEntity.status(NOT_FOUND).body(
                    getResponse(request, Map.of("codCliente", codCliente, "numCuenta", numCuenta),
                            "Ce compte n'appartient pas au client", NOT_FOUND));

        } catch (FeignException e) {
            log.error("ebanking injoignable pour les transactions - client {} compte {} : {}", codCliente, numCuenta, e.getMessage());
            consultationTransactionsRepository.journaliser(user.getUserId(), user.getUsername(), user.getRole(),
                    codCliente, numCuenta, limite, "ERREUR", null, null, null, e.getMessage());
            return ResponseEntity.status(SERVICE_UNAVAILABLE).body(
                    getResponse(request, Map.of("codCliente", codCliente, "numCuenta", numCuenta),
                            "Service bancaire indisponible, veuillez réessayer", SERVICE_UNAVAILABLE));
        }
    }

    private static Integer tailleListe(Map<String, Object> data, String cle) {
        if (data == null || !(data.get(cle) instanceof List<?> liste)) {
            return null;
        }
        return liste.size();
    }

    /**
     * Récupère la fiche signalétique d'un client avec les soldes
     * @param authentication Authentication context
     * @param codCliente Code du client
     * @param request HttpServletRequest
     * @return La fiche signalétique complète avec soldes
     */
    @GetMapping("/fiche-signaletique-with-solde/{codCliente}")
    public ResponseEntity<Response> getFicheSignaletiqueWithSolde(  // Fixed typo: Sole -> Solde
                                                                    @NotNull Authentication authentication,
                                                                    @PathVariable("codCliente") String codCliente,
                                                                    HttpServletRequest request)
    {
        log.info("Récupération fiche signalétique avec soldes via ecredit - Client: {}", codCliente);

        try {
            // Appel au service ebanking via Feign
            ResponseEntity<?> response = ebankingClient.getFicheSignaletiqueWithSolde(codCliente);
            Map<String, Object> result = (Map<String, Object>) response.getBody();

            // Vérifier le statut de la réponse
            String status = (String) result.get("status");

            if ("SUCCESS".equals(status)) {
                log.info("Fiche signalétique avec soldes récupérée avec succès - Client: {}", codCliente);

                // Extract and log some metadata if available
                Map<String, Object> metadata = (Map<String, Object>) result.get("metadata");
                if (metadata != null) {
                    log.debug("Client: {}, Total comptes: {}, Comptes actifs: {}",
                            codCliente,
                            metadata.get("totalComptes"),
                            metadata.get("comptesActifs"));
                }

                return ResponseEntity.ok(
                        getResponse(request,
                                result,
                                "Fiche signalétique avec soldes récupérée avec succès",
                                OK)
                );
            } else {
                log.warn("Échec de récupération avec soldes - Client: {}, Status: {}", codCliente, status);
                return ResponseEntity.status(BAD_REQUEST).body(
                        getResponse(request,
                                result,
                                "Échec de récupération de la fiche signalétique avec soldes",
                                BAD_REQUEST)
                );
            }

        } catch (FeignException.NotFound e) {
            log.warn("Client non trouvé: {}", codCliente);
            return ResponseEntity.status(NOT_FOUND).body(
                    getResponse(request,
                            Map.of("errorCode", "NOT_FOUND",
                                    "codCliente", codCliente,
                                    "message", "Client non trouvé"),
                            "Client non trouvé",
                            NOT_FOUND)
            );

        } catch (FeignException.BadRequest e) {
            log.error("Erreur de requête - Client: {}", codCliente, e);
            return ResponseEntity.status(BAD_REQUEST).body(
                    getResponse(request,
                            Map.of("errorCode", "BAD_REQUEST",
                                    "codCliente", codCliente,
                                    "message", "Requête invalide"),
                            "Erreur de validation",
                            BAD_REQUEST)
            );

        } catch (FeignException e) {
            log.error("Erreur Feign lors de la récupération avec soldes - Client: {}", codCliente, e);

            // Déterminer le status HTTP de l'erreur Feign
            HttpStatus status = HttpStatus.resolve(e.status());
            if (status == null) {
                status = INTERNAL_SERVER_ERROR;
            }

            return ResponseEntity.status(status).body(
                    getResponse(request,
                            Map.of("errorCode", "FEIGN_ERROR",
                                    "codCliente", codCliente,
                                    "message", "Erreur de communication avec le service ebanking",
                                    "details", e.getMessage()),
                            "Erreur de communication",
                            status)
            );

        } catch (Exception e) {
            log.error("Erreur inattendue lors de la récupération avec soldes - Client: {}", codCliente, e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR).body(
                    getResponse(request,
                            Map.of("errorCode", "INTERNAL_ERROR",
                                    "codCliente", codCliente,
                                    "message", "Une erreur inattendue s'est produite"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR)
            );
        }
    }

    @PutMapping("/update/fiche-signaletique")
    public ResponseEntity<Response> updateClientIndividuel(
            @NotNull Authentication authentication,
            @Valid @RequestBody UpdateFicheSignaletiqueDTO updateFicheSignaletiqueDTO,
            HttpServletRequest request) {
        return valider(authentication, updateFicheSignaletiqueDTO, request, null);
    }

    /**
     * V238 — le valideur retouche la saisie de l'agent puis valide, en un envoi. Memes droits et
     * memes controles que la validation ; la saisie retouchee n'est ecrite dans digi qu'une fois SAF
     * a jour, et l'auteur de la fiche reste l'agent (voir {@link RetoucheCorrectionRepository}).
     */
    @PutMapping("/corrections/{codCliente}/retoucher-et-valider")
    public ResponseEntity<Response> retoucherEtValider(
            @NotNull Authentication authentication,
            @PathVariable String codCliente,
            @Valid @RequestBody RetoucheValidationDTO retouche,
            HttpServletRequest request) {
        if (retouche.getFiche().getCodCliente() == null || !codCliente.equals(retouche.getFiche().getCodCliente().trim())) {
            String message = "La fiche retouchée ne correspond pas au membre demandé";
            return ResponseEntity.badRequest().body(getResponse(request, Map.of("error", message), message, BAD_REQUEST));
        }
        log.info("Retouche par le valideur avant validation - Client: {} - champs: {}", codCliente, retouche.libellesChamps());
        return valider(authentication, retouche.getFiche(), request, retouche);
    }

    private ResponseEntity<Response> valider(Authentication authentication,
                                             UpdateFicheSignaletiqueDTO updateFicheSignaletiqueDTO,
                                             HttpServletRequest request,
                                             RetoucheValidationDTO retouche) {

        log.info("Mise à jour fiche signalétique via ecredit - Client: {}",
                updateFicheSignaletiqueDTO.getCodCliente());

        // Un agent de crédit ne corrige que les membres de son point de service
        var validateur = userClient.getUserByUuid(authentication.getName());
        perimetreAgentService.exigerMembreDansPerimetre(validateur, updateFicheSignaletiqueDTO.getCodCliente());

        // V230 : une fiche d'un lot importe par le DA est validee par une autre personne que celle qui l'a saisie.
        correctionLots.exigerUnAutreValideur(validateur,
                updateFicheSignaletiqueDTO.getCodCliente());

        // Longueurs SAF (conjoint, bénéficiaire) : refus explicite avant tout appel à SAF
        String longueurs = io.digiservices.ecreditservice.validation.LongueursSaf.message(
                updateFicheSignaletiqueDTO.getConjoint(), updateFicheSignaletiqueDTO.getNomBeneficiario(),
                updateFicheSignaletiqueDTO.getRelacBeneficiario());
        if (longueurs != null) {
            log.warn("Correction PP {} refusée avant SAF : {}", updateFicheSignaletiqueDTO.getCodCliente(), longueurs);
            return refuser(request, longueurs, io.digiservices.ecreditservice.validation.LongueursSaf.champ(
                    updateFicheSignaletiqueDTO.getConjoint(), updateFicheSignaletiqueDTO.getNomBeneficiario(),
                    updateFicheSignaletiqueDTO.getRelacBeneficiario()));
        }

        try {
            // Un code de référence vide ("") violerait une clé étrangère SAF (CL_SECTOR_ECONOMICO,
            // PA_DISTRITOS...) : on reprend la valeur actuelle de la fiche SAF pour ces champs.
            completerCodesReferenceDepuisSaf(updateFicheSignaletiqueDTO);

            // Un code d'activité absent du référentiel SAF (ex. 198, hérité d'anciennes fiches) ferait
            // échouer l'UPDATE sans que l'agent puisse rien y changer : il est traité ici, avant SAF.
            List<String> avertissements = new ArrayList<>();
            String refusActivite = controlerActiviteContreSaf(updateFicheSignaletiqueDTO, avertissements);
            if (refusActivite != null) {
                log.warn("Correction PP {} refusée avant SAF : {}", updateFicheSignaletiqueDTO.getCodCliente(), refusActivite);
                return refuser(request, refusActivite, "codActividad");
            }

            // V231 : une correction qui ne leve pas l'anomalie signalee par la BI n'a pas a partir vers SAF.
            Refus refusAnomalie = refusAnomalieRestante(updateFicheSignaletiqueDTO);
            if (refusAnomalie != null) {
                log.warn("Correction PP {} refusée avant SAF : {}", updateFicheSignaletiqueDTO.getCodCliente(), refusAnomalie.message());
                return refuser(request, refusAnomalie.message(), refusAnomalie.champ());
            }

            String refusSecteur = controlerSecteurContreSaf(updateFicheSignaletiqueDTO, avertissements);
            if (refusSecteur != null) {
                log.warn("Correction PP {} refusée avant SAF : {}", updateFicheSignaletiqueDTO.getCodCliente(), refusSecteur);
                return refuser(request, refusSecteur, "codSector");
            }

            String refusDistrict = controlerDistrictContreSaf(updateFicheSignaletiqueDTO, avertissements);
            if (refusDistrict != null) {
                log.warn("Correction PP {} refusée avant SAF : {}", updateFicheSignaletiqueDTO.getCodCliente(), refusDistrict);
                return refuser(request, refusDistrict, "district");
            }

            // Call the ebanking service to update SAF ; si SAF refuse un code de référence (clé étrangère),
            // on reprend la valeur SAF actuelle de ce champ et on rejoue une fois (voir mettreAJourSafAvecReprise).
            Map<String, Object> result = mettreAJourSafAvecReprise(updateFicheSignaletiqueDTO, avertissements);
            if (!avertissements.isEmpty()) {
                result.put("avertissements", avertissements);
            }

            // Vérifier le code de retour
            Integer code = (Integer) result.get("code");

            if (code != null && code == 0) {
                log.info("Mise à jour réussie dans SAF - Client: {}", updateFicheSignaletiqueDTO.getCodCliente());

                // After successful SAF update, update the correction status in PostgreSQL
                try {
                    // Find the PersonnePhysique by codCliente
                    Optional<PersonnePhysique> personnePhysique = correctionService
                            .findPersonnePhysiqueByCodClientes(updateFicheSignaletiqueDTO.getCodCliente());

                    if (personnePhysique.isPresent()) {
                        Long idPersonnePhysique = personnePhysique.get().getId();

                        // V238 : la saisie retouchee par le valideur remplace celle de l'agent dans digi,
                        // avec sa trace — seulement maintenant que SAF l'a acceptee.
                        if (retouche != null) {
                            retoucheRepository.appliquer(retouche, validateur == null ? null : validateur.getUserId());
                            log.info("Retouche du valideur enregistrée pour le client {} : {}",
                                    updateFicheSignaletiqueDTO.getCodCliente(), retouche.libellesChamps());
                            notifierAgentDeLaRetouche(personnePhysique.get(), retouche, validateur);
                        }

                        // Update the correction status to VALIDE
                        correctionService.updateStatutPersonnePhysique(idPersonnePhysique, "VALIDE");

                        log.info("Statut de correction mis à jour à VALIDE pour le client: {}",
                                updateFicheSignaletiqueDTO.getCodCliente());

                        // Optionally, create a MotifCorrection for validation tracking
                        // V230 : la validation est signee par celui qui valide. L'ecran envoyait dans idUser
                        // l'auteur de la SAISIE, si bien que chaque validation etait attribuee au saisisseur.
                        if (validateur != null || updateFicheSignaletiqueDTO.getIdUser() != null) {
                            MotifCorrection motifValidation = new MotifCorrection();
                            motifValidation.setUserId(validateur != null ? validateur.getUserId()
                                    : updateFicheSignaletiqueDTO.getIdUser().longValue());
                            motifValidation.setLibele(retouche == null
                                    ? "Correction validée et appliquée dans le système SAF"
                                    : retouche.libelleMotif(validateur));
                            motifValidation.setCodCliente(updateFicheSignaletiqueDTO.getCodCliente());
                            motifValidation.setCodAgence(updateFicheSignaletiqueDTO.getCodeAgence());
                            motifValidation.setStatut("VALIDE");
                            motifValidation.setPersonnePhysiqueId(idPersonnePhysique);

                            correctionService.addMotifCorrection(motifValidation);

                            log.info("Motif de validation créé pour le client: {}",
                                    updateFicheSignaletiqueDTO.getCodCliente());
                        }
                    } else {
                        log.warn("PersonnePhysique non trouvée dans PostgreSQL pour le client: {}",
                                updateFicheSignaletiqueDTO.getCodCliente());
                    }
                } catch (Exception e) {
                    // Log the error but don't fail the response since SAF update succeeded
                    log.error("Erreur lors de la mise à jour du statut de correction dans PostgreSQL: {}",
                            e.getMessage());
                    // Optionally add a warning in the response
                    result.put("warning", "Mise à jour SAF réussie mais statut de correction non mis à jour");
                }

                String messageOk = avertissements.isEmpty()
                        ? "Fiche signalétique mise à jour avec succès"
                        : "Fiche signalétique mise à jour, avec réserve : " + String.join(" ; ", avertissements);
                return ResponseEntity.ok(
                        getResponse(request,
                                result,
                                messageOk,
                                OK)
                );
            } else {
                log.warn("Échec de mise à jour - Client: {}, Code: {}",
                        updateFicheSignaletiqueDTO.getCodCliente(), code);
                return ResponseEntity.badRequest().body(
                        getResponse(request,
                                result,
                                "Échec de la mise à jour",
                                BAD_REQUEST)
                );
            }
        } catch (FeignException e) {
            String messageSaf = messageErreurEbanking(e, updateFicheSignaletiqueDTO);
            log.error("Erreur lors de la mise à jour SAF - Client: {} - {}",
                    updateFicheSignaletiqueDTO.getCodCliente(), messageSaf, e);

            HttpStatus status = HttpStatus.resolve(e.status());
            if (status == null) {
                status = INTERNAL_SERVER_ERROR;
            }

            // Le message de la réponse est celui affiché à l'agent : il doit dire QUOI corriger,
            // et « champ » dit à l'écran lequel mettre en évidence (lot 2 de la retouche, V238).
            Map<String, Object> donnees = new HashMap<>();
            donnees.put("error", e.getMessage());
            donnees.put("messageSaf", messageSaf);
            donnees.put("client", updateFicheSignaletiqueDTO.getCodCliente());
            String champFk = champPourFk(cleFkDans(messageBrutEbanking(e)));
            if (champFk != null) {
                donnees.put("champ", champFk);
            }
            return ResponseEntity.status(status).body(getResponse(request, donnees, messageSaf, status));
        } catch (Exception e) {
            log.error("Erreur inattendue lors de la mise à jour - Client: {}",
                    updateFicheSignaletiqueDTO.getCodCliente(), e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR).body(
                    getResponse(request,
                            Map.of("error", e.getMessage(),
                                    "client", updateFicheSignaletiqueDTO.getCodCliente()),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR)
            );
        }
    }


    /**
     * Référentiel SAF des secteurs économiques (CL.CL_SECTOR_ECONOMICO), pour que les formulaires ne
     * proposent que des codes que SAF accepte (les codes 103/104/107/112 saisis jusqu'ici étaient refusés
     * par la clé étrangère FK_CL_PERSO_FIS_VS_CL_SECTOR). Réponse : liste {code, libelle} triée par code.
     */
    @GetMapping("/reference/secteurs-saf")
    public ResponseEntity<Response> secteursSaf(HttpServletRequest request) {
        try {
            List<Map<String, Object>> bruts = ebankingClient.getSecteursEconomiques();
            List<Map<String, String>> secteurs = new ArrayList<>();
            for (Map<String, Object> ligne : bruts == null ? List.<Map<String, Object>>of() : bruts) {
                String code = valeurCle(ligne, "COD_SECTOR");
                String libelle = valeurCle(ligne, "DES_SECTOR");
                if (code == null || code.isBlank()) continue;
                secteurs.add(Map.of("code", code.trim(), "libelle", libelle == null ? code.trim() : libelle.trim()));
            }
            secteurs.sort(java.util.Comparator.comparing(m -> m.get("code")));
            return ResponseEntity.ok(getResponse(request, Map.of("secteurs", secteurs, "count", secteurs.size()),
                    "Secteurs économiques SAF", OK));
        } catch (Exception e) {
            log.error("Secteurs SAF indisponibles : {}", e.getMessage());
            return ResponseEntity.status(org.springframework.http.HttpStatus.BAD_GATEWAY)
                    .body(getResponse(request, Map.of("error", "Référentiel SAF indisponible : " + e.getMessage()),
                            "Référentiel SAF indisponible", org.springframework.http.HttpStatus.BAD_GATEWAY));
        }
    }

    /**
     * Référentiel SAF des activités économiques (CL.CL_ACTIVIDAD_ECONOMICA), pour que les formulaires ne
     * proposent que des codes que SAF accepte. Constaté le 2026-10-20 : la liste figée du frontend et le
     * référentiel SAF (101 à 110 + 199 « à ne pas utiliser ») ne coïncident pas forcément, et 143 fiches
     * portent un code 198 que SAF refuse. Réponse : liste {code, libelle} triée par code.
     */
    @GetMapping("/reference/activites-saf")
    public ResponseEntity<Response> activitesSaf(HttpServletRequest request) {
        try {
            List<Map<String, String>> activites = new ArrayList<>();
            for (var a : activitesSafValides()) {
                activites.add(Map.of("code", a.getKey(), "libelle", a.getValue()));
            }
            activites.sort(java.util.Comparator.comparing(m -> m.get("code")));
            return ResponseEntity.ok(getResponse(request, Map.of("activites", activites, "count", activites.size()),
                    "Activités économiques SAF", OK));
        } catch (Exception e) {
            log.error("Activités SAF indisponibles : {}", e.getMessage());
            return ResponseEntity.status(org.springframework.http.HttpStatus.BAD_GATEWAY)
                    .body(getResponse(request, Map.of("error", "Référentiel SAF indisponible : " + e.getMessage()),
                            "Référentiel SAF indisponible", org.springframework.http.HttpStatus.BAD_GATEWAY));
        }
    }

    /**
     * LA regle, ecrite une seule fois : un code de reference absent du referentiel SAF bloque la
     * validation, et il y a deux cas tres differents a distinguer.
     *
     * <p>Quatre fois en deux mois le meme defaut est remonte sur un champ different — secteur vide
     * le 15/09, activite 198 le 20/10, secteur 107 le 11/11, district 398 le 11/11 — et trois fois
     * il a ete corrige par recopie. Cette methode porte la regle ; les appelants ne fournissent que
     * le referentiel du champ et son code de remplacement.</p>
     *
     * <p>Regle : un code absent du referentiel ET egal a la valeur SAF actuelle est HERITE, l'agent
     * n'y est pour rien et ne peut rien y faire depuis l'ecran de validation ; il est remplace et
     * l'agent est averti. Un code absent que l'agent a lui-meme saisi est refuse, avec la liste des
     * valeurs valides. Referentiel injoignable : on laisse passer, SAF tranchera comme avant.</p>
     *
     * @param remplacement code de substitution, ou {@code null} quand il n'y en a pas de legitime :
     *                     le code herite est alors refuse comme un autre, mais avec la liste utile.
     * @return le message de refus, ou {@code null} si la fiche peut partir vers SAF.
     */
    static String controlerCodeContreSaf(String libelle,
                                         String code,
                                         List<Map.Entry<String, String>> valides,
                                         String cleSaf,
                                         String remplacement,
                                         java.util.function.Consumer<String> ecrire,
                                         Map<String, Object> ficheSaf,
                                         String codCliente,
                                         List<String> avertissements) {
        if (code == null || code.isBlank()) {
            return null; // deja repris depuis SAF par completerCodesReferenceDepuisSaf
        }
        String propre = code.trim();
        if (valides == null || valides.isEmpty()
                || valides.stream().anyMatch(v -> v.getKey().equals(propre))) {
            return null;
        }

        String liste = valides.stream().map(v -> v.getKey() + " " + v.getValue())
                .collect(java.util.stream.Collectors.joining(", "));

        Object actuelSaf = ficheSaf == null ? null : ficheSaf.get(cleSaf);
        boolean herite = actuelSaf != null && String.valueOf(actuelSaf).trim().equals(propre);
        boolean remplacable = remplacement != null
                && valides.stream().anyMatch(v -> v.getKey().equals(remplacement));

        if (herite && remplacable) {
            ecrire.accept(remplacement);
            String avertissement = libelle + " '" + propre + "' porte par la fiche SAF n'existe pas dans le "
                    + "referentiel SAF ; il a ete remplace par '" + remplacement + "' pour que la validation "
                    + "aboutisse. A revoir : rejetez la fiche si la valeur reelle est connue, le formulaire de "
                    + "correction propose les valeurs valides.";
            log.warn("Correction PP {} : {}", codCliente, avertissement);
            avertissements.add(avertissement);
            return null;
        }
        if (herite) {
            // Herite mais aucun remplacement legitime : le dire, au lieu de laisser croire a une faute de saisie.
            return "Validation refusee avant SAF : " + libelle + " '" + propre + "' porte par la fiche SAF "
                    + "n'existe pas dans le referentiel SAF, et aucune valeur de remplacement n'est utilisable "
                    + "ici. Corrigez ce champ (bouton « Modifier ») ou rejetez la fiche ; valeurs valides : " + liste + ".";
        }
        return "Validation refusee avant SAF : " + libelle + " '" + propre + "' n'existe pas dans le referentiel "
                + "SAF. Choisissez une valeur valide : " + liste + ".";
    }

    /**
     * V231 — ce qu'une validation laisserait en anomalie dans la BI, ou {@code null}.
     *
     * <p>Trois cas, tous constatés le 03/12/2026 sur l'export BI de KALOUM : l'activité 199
     * (lue comme un secteur vide), un champ signalé vide par l'import et resté vide, et la pièce
     * d'identité dont on change le type. Ce dernier cas tient à la procédure SAF : elle écrit la
     * pièce par (membre, type), donc un autre type AJOUTE une pièce et laisse en place l'ancienne,
     * sans date d'expiration — l'anomalie reste (membres 95400208981 et 95400209114).</p>
     */
    /** Un refus avant SAF : le message pour le valideur et le champ de la fiche à mettre en évidence (ou null). */
    record Refus(String message, String champ) {
    }

    /** Invitation commune à tous les refus avant SAF depuis la V238 : corriger en place, ou rejeter. */
    static final String CORRIGER_OU_REJETER =
            " Corrigez ce champ ici (bouton « Modifier ») ou rejetez la fiche pour que l'agent la complète.";

    private ResponseEntity<Response> refuser(HttpServletRequest request, String message, String champ) {
        Map<String, Object> donnees = new HashMap<>();
        donnees.put("error", message);
        if (champ != null) {
            donnees.put("champ", champ);
        }
        return ResponseEntity.badRequest().body(getResponse(request, donnees, message, BAD_REQUEST));
    }

    /**
     * V238 lot 2 — l'agent auteur apprend ce que le valideur a changé sur sa saisie, sans avoir à
     * refaire la fiche. Cloche mobile, catégorie « dossiers » (la seule que l'application connaisse
     * pour une fiche de membre) ; un échec de notification ne remet pas en cause la validation.
     */
    private void notifierAgentDeLaRetouche(PersonnePhysique fiche, RetoucheValidationDTO retouche, User validateur) {
        if (fiche.getIdUser() == null) {
            return;
        }
        Long auteur = fiche.getIdUser().longValue();
        if (validateur != null && auteur.equals(validateur.getUserId())) {
            return;
        }
        String qui = validateur == null ? "le valideur"
                : (Objects.toString(validateur.getFirstName(), "") + " " + Objects.toString(validateur.getLastName(), "")).trim();
        int n = retouche.getChamps().size();
        String titre = "Fiche " + fiche.getCodCliente() + " validée après retouche";
        String corps = "Votre correction de la fiche de " + Objects.toString(fiche.getNomCliente(), "").trim()
                + " (n° " + fiche.getCodCliente() + ") a été validée dans SAF par " + qui + " après retouche de "
                + n + (n > 1 ? " champs : " : " champ : ") + retouche.libellesChamps()
                + ". Rien à refaire de votre côté.";
        try {
            notificationsMobiles.publier(io.digiservices.ecreditservice.notification.NotificationMobile.APublier.de(
                    auteur, io.digiservices.ecreditservice.notification.NotificationMobile.DOSSIER, titre, corps, null));
        } catch (Exception e) {
            log.warn("Retouche {} : cloche mobile non rangée pour l'agent {} : {}", fiche.getCodCliente(), auteur, e.getMessage());
        }
    }

    private Refus refusAnomalieRestante(UpdateFicheSignaletiqueDTO dto) {
        String refus = correctionLots.refusDeCorrection(dto.getCodCliente(), dto.getCodActividad(),
                dto.getFechNacimiento(), dto.getTelPrincipal(), dto.getTypePiece(), dto.getNumId(),
                dto.getFecVencim(), dto.getCodProfesion());
        if (refus != null) {
            return new Refus(refus + CORRIGER_OU_REJETER, correctionLots.champDuRefus(dto.getCodCliente(),
                    dto.getCodActividad(), dto.getFechNacimiento(), dto.getTelPrincipal(), dto.getTypePiece(),
                    dto.getNumId(), dto.getFecVencim(), dto.getCodProfesion()));
        }
        String anomalies = correctionLots.anomaliesDuMembre(dto.getCodCliente());
        if (anomalies == null || !java.util.Arrays.asList(anomalies.split(",")).contains("EXPIRATION")) {
            return null;
        }
        Map<String, Object> ficheSaf = lireFicheSaf(dto.getCodCliente());
        if (ficheSaf == null) {
            return null;
        }
        Object typeSaf = ficheSaf.get("codTipoId");
        if (!estVide(typeSaf) && estVide(ficheSaf.get("fecVencim")) && !estVide(dto.getTypePiece())
                && !String.valueOf(typeSaf).trim().equals(dto.getTypePiece().trim())) {
            String type = String.valueOf(typeSaf).trim();
            return new Refus("SAF porte pour ce membre une pièce de type " + type + " sans date "
                    + "d'expiration. Changer le type de pièce ajouterait une deuxième pièce et laisserait l'ancienne "
                    + "en anomalie. Gardez le type " + type + " et renseignez sa date d'expiration ici (bouton "
                    + "« Modifier »), ou rejetez la fiche pour que l'agent le fasse.", "fecVencim");
        }
        return null;
    }

    /** V231 — à la saisie : même règle qu'à la validation, pour que l'agent le sache tout de suite. */
    private void exigerAnomaliesLevees(PersonnePhysique pp) {
        String refus = correctionLots.refusDeCorrection(pp.getCodCliente(), pp.getCodActividad(),
                pp.getFechNacimiento(), pp.getTelPrincipal(), pp.getTypePiece(), pp.getNumId(),
                pp.getFecVencim(), pp.getCodProfesion());
        if (refus != null) {
            throw new IllegalArgumentException(refus);
        }
    }

    /** Code de remplacement, arrêté par la DSIG le 2026-10-20, d'une activité absente du référentiel SAF. */
    private static final String ACTIVITE_DE_REMPLACEMENT = "199";

    /** Les activités que SAF accepte, sous la forme (code, libellé) ; vide si SAF est injoignable. */
    private List<Map.Entry<String, String>> activitesSafValides() {
        List<Map.Entry<String, String>> valides = new ArrayList<>();
        List<io.digiservices.clients.domain.ActividaDto> bruts = ebankingClient.getAllActivida();
        for (io.digiservices.clients.domain.ActividaDto a : bruts == null ? List.<io.digiservices.clients.domain.ActividaDto>of() : bruts) {
            if (a.getId() == null || a.getId().isBlank()) continue;
            String libelle = a.getDES_ACTIVIDAD() == null ? a.getId().trim() : a.getDES_ACTIVIDAD().trim();
            valides.add(Map.entry(a.getId().trim(), libelle));
        }
        return valides;
    }

    /**
     * Contrôle l'activité économique contre le référentiel SAF AVANT l'appel de mise à jour.
     *
     * <p>Cas constaté le 2026-10-20 (fiche 32100009674) : la fiche SAF portait elle-même le code 198,
     * absent de CL.CL_ACTIVIDAD_ECONOMICA ; la correction le recopiait, SAF refusait sa propre valeur par
     * clé étrangère, et la reprise automatique ne pouvait rien proposer puisque la valeur SAF actuelle
     * était la valeur refusée. Le message demandait alors à l'agent de corriger un champ que l'écran de
     * validation n'affiche pas.</p>
     *
     * <p>Règle : un code absent du référentiel et égal à la valeur SAF actuelle est un code hérité ; il
     * est remplacé par {@link #ACTIVITE_DE_REMPLACEMENT} et l'agent en est averti. Un code absent que
     * l'agent a lui-même saisi est refusé, avec la liste des codes valides. Si SAF est injoignable, on
     * laisse passer : SAF tranchera, comme avant.</p>
     *
     * @return le message de refus, ou {@code null} si la fiche peut partir vers SAF.
     */
    private String controlerActiviteContreSaf(UpdateFicheSignaletiqueDTO dto, List<String> avertissements) {
        List<Map.Entry<String, String>> valides;
        try {
            valides = activitesSafValides();
        } catch (Exception e) {
            log.warn("Référentiel SAF des activités injoignable, contrôle sauté : {}", e.getMessage());
            return null;
        }
        return controlerCodeContreSaf("l'activité économique", dto.getCodActividad(), valides,
                "codActividad", ACTIVITE_DE_REMPLACEMENT, dto::setCodActividad,
                lireFicheSafSiNecessaire(dto, valides), dto.getCodCliente(), avertissements);
    }

    /**
     * Code de remplacement d'un secteur absent du référentiel SAF : « A NE PAS UTILISER ». Même
     * principe que {@link #ACTIVITE_DE_REMPLACEMENT} pour l'activité (décision DSIG du 20/10/2026).
     */
    private static final String SECTEUR_DE_REMPLACEMENT = "999";

    /** Les secteurs que SAF accepte, sous la forme (code, libellé) ; vide si SAF est injoignable. */
    private List<Map.Entry<String, String>> secteursSafValides() {
        return extraireSecteurs(ebankingClient.getSecteursEconomiques());
    }

    /**
     * Extrait (code, libellé) de la réponse brute d'ebanking. Le code vit dans la clé composite
     * ({@code sectorEconomicoPKId.cod_SECTOR}), d'où la recherche en profondeur.
     *
     * <p>Isolée et testée parce que son échec est SILENCIEUX et dangereux : si la forme du JSON
     * change, cette méthode rend une liste vide, le contrôle se désactive de lui-même, et on
     * revient au défaut d'aujourd'hui sans que rien ne le signale.</p>
     */
    static List<Map.Entry<String, String>> extraireSecteurs(List<Map<String, Object>> bruts) {
        List<Map.Entry<String, String>> valides = new ArrayList<>();
        for (Map<String, Object> ligne : bruts == null ? List.<Map<String, Object>>of() : bruts) {
            if (ligne == null) continue;
            String code = valeurCle(ligne, "cod_SECTOR");
            if (code == null || code.isBlank()) continue;
            String libelle = valeurCle(ligne, "des_SECTOR");
            valides.add(Map.entry(code.trim(), libelle == null || libelle.isBlank() ? code.trim() : libelle.trim()));
        }
        return valides;
    }

    /**
     * Contrôle le secteur économique contre le référentiel SAF AVANT l'appel de mise à jour.
     *
     * <p>Exactement le défaut du 20/10/2026 sur l'activité, déplacé d'un champ. Cas constaté le
     * 11/11/2026 (fiche 61400000628, agence 614) : la fiche SAF porte elle-même {@code codSector = 107},
     * absent de CL.CL_SECTOR_ECONOMICO qui ne contient que 101 PRIMAIRE, 102 SECONDAIRE, 103 TERTIAIRE,
     * 104 QUATERTIAIRE et 999 « A NE PAS UTILISER ». La correction recopie la valeur, SAF refuse sa
     * propre donnée par clé étrangère, et {@code mettreAJourSafAvecReprise} ne peut rien proposer
     * puisque la valeur SAF actuelle EST la valeur refusée. L'agent recevait alors « le secteur
     * d'activité 107 n'existe pas », pour un champ que l'écran de validation ne lui montre pas.</p>
     *
     * <p>Au 11/11/2026, 360 fiches portent un secteur hors référentiel — dont 212 en 107 — et 234
     * d'entre elles attendent une correction : ce n'est pas un cas isolé.</p>
     *
     * <p>Règle, identique à celle de l'activité : un code absent du référentiel ET égal à la valeur SAF
     * actuelle est un code hérité ; il est remplacé par {@link #SECTEUR_DE_REMPLACEMENT} et l'agent en
     * est averti. Un code absent que l'agent a lui-même saisi est refusé, avec la liste des codes
     * valides. Si SAF est injoignable, on laisse passer : SAF tranchera, comme avant.</p>
     *
     * @return le message de refus, ou {@code null} si la fiche peut partir vers SAF.
     */
    private String controlerSecteurContreSaf(UpdateFicheSignaletiqueDTO dto, List<String> avertissements) {
        List<Map.Entry<String, String>> valides;
        try {
            valides = secteursSafValides();
        } catch (Exception e) {
            log.warn("Référentiel SAF des secteurs injoignable, contrôle sauté : {}", e.getMessage());
            return null;
        }
        return controlerCodeContreSaf("le secteur d'activité", dto.getCodSector(), valides,
                "codSector", SECTEUR_DE_REMPLACEMENT, dto::setCodSector,
                lireFicheSafSiNecessaire(dto, valides), dto.getCodCliente(), avertissements);
    }

    /**
     * Code de remplacement d'un district inconnu : le « district 399 », present dans 138 couples
     * province/canton de la base — c'est le fourre-tout de SAF, l'equivalent du 199 des activites
     * et du 999 des secteurs. Il n'est substitue QUE s'il figure dans le canton du client :
     * remplacer par un code absent du canton echangerait une violation de cle contre une autre.
     */
    private static final String DISTRICT_DE_REMPLACEMENT = "399";

    /**
     * Les districts du canton du client, sous la forme (code, libelle). La cle d'un district est
     * composite (pays + province + canton + district) : un code n'est valide qu'a l'interieur de
     * son canton, d'ou la lecture ciblee plutot qu'un referentiel global.
     */
    private List<Map.Entry<String, String>> districtsSafValides(String codCanton, String codProvincia) {
        List<Map.Entry<String, String>> valides = new ArrayList<>();
        if (codCanton == null || codCanton.isBlank() || codProvincia == null || codProvincia.isBlank()) {
            return valides;
        }
        List<Map<String, Object>> bruts = ebankingClient.getDistrictsParCanton(codCanton.trim(), codProvincia.trim());
        return extraireDistricts(bruts);
    }

    /**
     * Extrait (code, libelle) des districts rendus par ebanking. Isolee et testee pour la meme
     * raison que {@link #extraireSecteurs}: un changement de forme du JSON rendrait une liste vide,
     * le controle se desactiverait en silence et le defaut reviendrait sans aucun signal.
     */
    static List<Map.Entry<String, String>> extraireDistricts(List<Map<String, Object>> bruts) {
        List<Map.Entry<String, String>> valides = new ArrayList<>();
        for (Map<String, Object> ligne : bruts == null ? List.<Map<String, Object>>of() : bruts) {
            if (ligne == null) continue;
            String code = valeurCle(ligne, "codDistrito");
            if (code == null || code.isBlank()) code = valeurCle(ligne, "COD_DISTRITO");
            if (code == null || code.isBlank()) continue;
            String libelle = valeurCle(ligne, "DES_DISTRITO");
            if (libelle == null || libelle.isBlank()) libelle = valeurCle(ligne, "des_DISTRITO");
            valides.add(Map.entry(code.trim(), libelle == null || libelle.isBlank() ? code.trim() : libelle.trim()));
        }
        return valides;
    }

    /**
     * Controle le district contre les districts du canton du client.
     *
     * <p>Cas constate le 11/11/2026 (fiche 61400000628) : SAF porte lui-meme
     * {@code codDistrito = 398} pour le canton 204 de la province 103, et ce district n'existe pas
     * dans PA.PA_DISTRITOS. 64 fiches portent 398, dont 41 en attente de correction. Le canton ne
     * figure pas dans le DTO de correction : il est lu dans la fiche SAF.</p>
     */
    private String controlerDistrictContreSaf(UpdateFicheSignaletiqueDTO dto, List<String> avertissements) {
        // Jamais la sous-prefecture venue du navigateur : seule celle de la correction enregistree compte.
        dto.setCodCanton(null);
        String code = dto.getDistrict() == null ? null : dto.getDistrict().trim();
        if (code == null || code.isEmpty()) {
            return null;
        }
        Map<String, Object> ficheSaf = lireFicheSaf(dto.getCodCliente());
        String canton = ficheSaf == null ? null : valeurCle(ficheSaf, "codCanton");
        String province = dto.getCodProvincia() != null && !dto.getCodProvincia().isBlank()
                ? dto.getCodProvincia()
                : (ficheSaf == null ? null : valeurCle(ficheSaf, "codProvincia"));

        // La sous-prefecture de la correction part vers SAF quand la procedure SAF sait la recevoir :
        // le district se juge alors dans CETTE sous-prefecture, et non plus dans celle que SAF porte.
        String cantonCorrige = null;
        try {
            cantonCorrige = correctionService.findPersonnePhysiqueByCodClientes(dto.getCodCliente())
                    .map(PersonnePhysique::getCodCanton).map(String::trim).filter(c -> !c.isEmpty()).orElse(null);
            if (cantonCorrige != null && !cantonCorrige.equals(canton == null ? null : canton.trim())
                    && sousPrefectureATransmettre(code, districtsSafValides(cantonCorrige, province),
                            Boolean.TRUE.equals(ebankingClient.sousPrefectureTransmise().get("transmise")))) {
                dto.setCodCanton(cantonCorrige);
                log.info("Correction PP {} : sous-prefecture {} transmise a SAF (SAF portait {})",
                        dto.getCodCliente(), sousPrefecture(province, cantonCorrige), sousPrefecture(province, canton));
                return null;
            }
        } catch (Exception e) {
            log.warn("Sous-prefecture de la correction non transmise pour {} : {}", dto.getCodCliente(), e.getMessage());
            dto.setCodCanton(null);
        }

        List<Map.Entry<String, String>> valides;
        try {
            valides = districtsSafValides(canton, province);
        } catch (Exception e) {
            log.warn("Référentiel SAF des districts injoignable, contrôle sauté : {}", e.getMessage());
            return null;
        }
        String refus = controlerCodeContreSaf("le district", code, valides, "codDistrito",
                DISTRICT_DE_REMPLACEMENT, dto::setDistrict, ficheSaf, dto.getCodCliente(), avertissements);
        if (refus == null) {
            return null;
        }
        // 05/12/2026 (membre 51300001095) : la correction porte sous-prefecture 201 + district 323,
        // coherents, mais SAF garde la sous-prefecture 209 que digi ne lui transmet pas. Le refus
        // reste du (SAF n'accepterait pas ce district), mais il doit dire quoi faire.
        if (cantonCorrige != null && canton != null && !cantonCorrige.equals(canton.trim())) {
            try {
                String divergence = refusSousPrefectureDivergente(code,
                        sousPrefecture(province, cantonCorrige), sousPrefecture(province, canton),
                        districtsSafValides(cantonCorrige, province), valides);
                if (divergence != null) {
                    return divergence;
                }
            } catch (Exception e) {
                log.warn("Districts de la sous-prefecture corrigee illisibles pour {}, message general conserve : {}",
                        dto.getCodCliente(), e.getMessage());
            }
        }
        return refus;
    }

    /**
     * Faut-il envoyer a SAF la sous-prefecture de la correction ? Oui si SAF sait la recevoir et si
     * le district saisi lui appartient. Sinon rien ne change : SAF garde sa sous-prefecture et le
     * district est juge contre elle, comme avant.
     */
    static boolean sousPrefectureATransmettre(String district, List<Map.Entry<String, String>> districtsCorriges,
                                              boolean safLaRecoit) {
        return safLaRecoit && district != null && districtsCorriges != null
                && districtsCorriges.stream().anyMatch(v -> v.getKey().equals(district.trim()));
    }

    /** Noms des sous-prefectures de SAF (PA.PA_CANTONES), cle « prefecture;sous-prefecture ». */
    private static final Map<String, String> SOUS_PREFECTURES = chargerSousPrefectures();

    private static Map<String, String> chargerSousPrefectures() {
        Map<String, String> noms = new java.util.HashMap<>();
        try (var flux = CorrectionResource.class.getResourceAsStream("/saf/sous-prefectures.csv")) {
            if (flux != null) {
                for (String ligne : new String(flux.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\\R")) {
                    String[] c = ligne.split(";", 3);
                    if (c.length == 3 && !ligne.startsWith("#")) {
                        noms.put(c[0].trim() + ";" + c[1].trim(), c[2].trim());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Noms des sous-prefectures illisibles, les codes seront affiches seuls : {}", e.getMessage());
        }
        return noms;
    }

    /** « 201 FARANAH », ou le code seul quand le nom est inconnu. */
    static String sousPrefecture(String province, String canton) {
        String code = canton == null ? "" : canton.trim();
        String nom = province == null ? null : SOUS_PREFECTURES.get(province.trim() + ";" + code);
        return nom == null ? code : code + " " + nom;
    }

    /**
     * Le district refuse est-il valide dans la sous-prefecture choisie dans la correction ? Si oui,
     * la cause n'est pas le district mais la sous-prefecture restee differente dans SAF : le message
     * le dit. Rend {@code null} quand ce n'est pas le cas (le message general s'applique).
     */
    static String refusSousPrefectureDivergente(String district, String cantonDigi, String cantonSaf,
                                                List<Map.Entry<String, String>> districtsDigi,
                                                List<Map.Entry<String, String>> districtsSaf) {
        if (districtsDigi == null) {
            return null;
        }
        String libelle = districtsDigi.stream().filter(v -> v.getKey().equals(district))
                .map(Map.Entry::getValue).findFirst().orElse(null);
        if (libelle == null) {
            return null;
        }
        String liste = (districtsSaf == null ? List.<Map.Entry<String, String>>of() : districtsSaf).stream()
                .map(v -> v.getKey() + " " + v.getValue())
                .collect(java.util.stream.Collectors.joining(", "));
        return "Validation refusee avant SAF : le district '" + district + " " + libelle + "' appartient a la "
                + "sous-prefecture " + cantonDigi + " choisie dans la correction, mais la fiche SAF du membre est "
                + "encore rattachee a la sous-prefecture " + cantonSaf + ". digi ne transmet pas la sous-prefecture "
                + "a SAF : faites-la corriger dans SAF (" + cantonDigi + " au lieu de " + cantonSaf + "), puis "
                + "validez a nouveau. Si le membre habite bien la sous-prefecture " + cantonSaf + ", rejetez la "
                + "fiche et choisissez un de ses districts : " + liste + ".";
    }

    /** Lit la fiche SAF seulement si un controle en a besoin (referentiel non vide). */
    private Map<String, Object> lireFicheSafSiNecessaire(UpdateFicheSignaletiqueDTO dto,
                                                         List<Map.Entry<String, String>> valides) {
        return (valides == null || valides.isEmpty()) ? null : lireFicheSaf(dto.getCodCliente());
    }

    /** Cherche une clé (insensible à la casse) au premier niveau puis dans les sous-objets (clé composite JPA). */
    @SuppressWarnings("unchecked")
    private static String valeurCle(Map<String, Object> ligne, String cle) {
        for (Map.Entry<String, Object> e : ligne.entrySet()) {
            if (e.getKey().equalsIgnoreCase(cle)) {
                return e.getValue() == null ? null : String.valueOf(e.getValue());
            }
        }
        for (Object v : ligne.values()) {
            if (v instanceof Map<?, ?> sous) {
                String trouve = valeurCle((Map<String, Object>) sous, cle);
                if (trouve != null) return trouve;
            }
        }
        return null;
    }

    @PostMapping("/addPersonnePhysique")
    public ResponseEntity<Response> insertPersonnePhysique(
            @Valid @RequestBody PersonnePhysique personnePhysique,
            HttpServletRequest request)
    {

        log.info("Endpoint - Création personne physique: {}", personnePhysique.getCodCliente());

        try {
            exigerCodesReference(personnePhysique);
            exigerAnomaliesLevees(personnePhysique);
            PersonnePhysique newPersonnePhysique = correctionService.addPersonnePhysique(personnePhysique);

            return created(getUri())
                    .body(getResponse(request,
                            Map.of("personnePhysique", newPersonnePhysique),
                            "Personne Physique créée avec succès",
                            CREATED));

        } catch (io.digiservices.ecreditservice.exception.ClientDejaExistantException e) {
            // Cas guidé : 409 + drapeau pour que le frontend propose la bascule
            // vers l'écran de mise à jour de la fiche pré-remplie
            log.warn("Création refusée, client existant: {}", e.getCodCliente());
            return ResponseEntity.status(org.springframework.http.HttpStatus.CONFLICT)
                    .body(getResponse(request,
                            Map.of("error", e.getMessage(),
                                    "codCliente", e.getCodCliente(),
                                    "dejaExistant", true),
                            e.getMessage(),
                            org.springframework.http.HttpStatus.CONFLICT));

        } catch (IllegalArgumentException e) {
            log.error("Erreur de validation: {}", e.getMessage());
            return ResponseEntity.badRequest()
                    .body(getResponse(request,
                            Map.of("error", e.getMessage()),
                            "Erreur de validation",
                            BAD_REQUEST));

        } catch (Exception e) {
            log.error("Erreur lors de la création", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur interne du serveur"),
                            "Erreur lors de la création",
                            INTERNAL_SERVER_ERROR));
        }
    }


    @GetMapping("/personnePhysique/{codCliente}")
    public ResponseEntity<Response> getPersonnePhysique(
            @PathVariable(name = "codCliente") String codCliente,
            HttpServletRequest request)
    {
        log.info("Endpoint - Récupération personne physique: {}", codCliente);

        try {
            Optional<PersonnePhysique> personnePhysique = correctionService
                    .findPersonnePhysiqueByCodClientes(codCliente);

            if (personnePhysique.isPresent()) {
                // Option 2: Si la méthode retourne Optional<MotifCorrection>
                Optional<MotifCorrection> motifOpt = correctionService.getMotifCorrectionByPersonneLast(
                        personnePhysique.get().getId()
                );

                Map<String, Object> responseData = new HashMap<>();
                responseData.put("personnePhysique", personnePhysique.get());

                // Ajouter le motif seulement s'il est présent
                motifOpt.ifPresent(motif -> responseData.put("motif", motif));
                // V238 lot 3 : la retouche du valideur, si la fiche en porte une
                retoucheRepository.lire(codCliente).ifPresent(r -> responseData.put("retouche", r));

                return ResponseEntity.ok(
                        getResponse(request,
                                responseData,
                                "Personne physique trouvée",
                                OK));
            } else {
                return ResponseEntity.status(NOT_FOUND)
                        .body(getResponse(request,
                                Map.of("codClientes", codCliente),
                                "Personne physique non trouvée",
                                NOT_FOUND));
            }

        } catch (Exception e) {
            log.error("Erreur lors de la récupération", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur interne"),
                            "Erreur lors de la récupération",
                            INTERNAL_SERVER_ERROR));
        }
    }

    @PutMapping("/updatePersonnePhysique")
    public ResponseEntity<Response> updatePersonnePhysique(
            Authentication authentication,
            @Valid @RequestBody PersonnePhysique personnePhysique,
            HttpServletRequest request) {

        log.info("Endpoint - Mise à jour personne physique: {}", personnePhysique.getCodCliente());

        try {
            // Celui qui reprend la fiche en devient l'auteur : jamais l'identifiant envoye par le navigateur.
            personnePhysique.setIdUser(null);
            if (authentication != null) {
                User auteur = userClient.getUserByUuid(authentication.getName());
                personnePhysique.setIdUser(auteur == null || auteur.getUserId() == null ? null : auteur.getUserId().intValue());
            }
            exigerCodesReference(personnePhysique);
            exigerAnomaliesLevees(personnePhysique);
            PersonnePhysique updated = correctionService.updatePersonnePhysique(personnePhysique);

            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("personnePhysique", updated),
                            "Personne physique mise à jour avec succès",
                            OK));

        } catch (ResourceNotFoundException e) {
            log.error("Personne physique non trouvée: {}", e.getMessage());
            return ResponseEntity.status(NOT_FOUND)
                    .body(getResponse(request,
                            Map.of("error", e.getMessage()),
                            "Personne physique non trouvée",
                            NOT_FOUND));

        } catch (IllegalArgumentException e) {
            log.error("Erreur de validation: {}", e.getMessage());
            return ResponseEntity.badRequest()
                    .body(getResponse(request,
                            Map.of("error", e.getMessage()),
                            "Erreur de validation",
                            BAD_REQUEST));

        } catch (Exception e) {
            log.error("Erreur lors de la mise à jour", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur interne"),
                            "Erreur lors de la mise à jour",
                            INTERNAL_SERVER_ERROR));
        }
    }

    @DeleteMapping("/personnePhysique/{codClientes}")
    public ResponseEntity<Response> deletePersonnePhysique(
            @PathVariable String codClientes,
            HttpServletRequest request) {

        log.info("Endpoint - Suppression personne physique: {}", codClientes);

        try {
            boolean deleted = correctionService.deletePersonnePhysique(codClientes);

            if (deleted) {
                return ResponseEntity.ok(
                        getResponse(request,
                                Map.of("codClientes", codClientes),
                                "Personne physique supprimée avec succès",
                                OK));
            } else {
                return ResponseEntity.status(NOT_FOUND)
                        .body(getResponse(request,
                                Map.of("codClientes", codClientes),
                                "Personne physique non trouvée",
                                NOT_FOUND));
            }

        } catch (ResourceNotFoundException e) {
            log.error("Personne physique non trouvée: {}", e.getMessage());
            return ResponseEntity.status(NOT_FOUND)
                    .body(getResponse(request,
                            Map.of("error", e.getMessage()),
                            "Personne physique non trouvée",
                            NOT_FOUND));

        } catch (Exception e) {
            log.error("Erreur lors de la suppression", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur interne"),
                            "Erreur lors de la suppression",
                            INTERNAL_SERVER_ERROR));
        }
    }


    @GetMapping("/listPPAttente")
    public ResponseEntity<Response> getListePersonnePhysique(@NotNull Authentication authentication,
                                                             HttpServletRequest request) {
        try {
            User user = userClient.getUserByUuid(authentication.getName());

            if (user.getPointventeId() == null) {
                log.error("Point de vente non configuré pour l'utilisateur: {}", authentication.getName());
                return ResponseEntity.status(BAD_REQUEST)
                        .body(getResponse(request,
                                Map.of("error", "Point de vente non configuré pour cet utilisateur"),
                                "Point de vente manquant",
                                BAD_REQUEST));
            }

             String codAgencia = userClient.getPointVenteClient(user.getPointventeId()).getCode();
             // get liste of personne Physique
            List<PersonnePhysique> listePPAttente = correctionService.getListePPAttente(codAgencia);
                return ResponseEntity.ok(
                        getResponse(request,
                                Map.of("listePPAttente", listePPAttente),
                                "Personne physique trouvée",
                                OK));
        } catch (Exception e) {
            log.error("Erreur lors de la récupération", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur interne"),
                            "Erreur lors de la récupération",
                            INTERNAL_SERVER_ERROR));
        }
    }


    /**
     * Create a new motif de correction
     */
    @PostMapping("/addMotifCorrection")
    public ResponseEntity<Response> insertMotifCorrection(
            @NotNull Authentication authentication,
            @Valid @RequestBody MotifCorrection motifCorrection,
            HttpServletRequest request) {

        log.info("Création d'un motif de correction pour le client: {}", motifCorrection.getCodCliente());

        // Un agent de crédit ne corrige que les membres de son point de service
        perimetreAgentService.exigerMembreDansPerimetre(
                userClient.getUserByUuid(authentication.getName()), motifCorrection.getCodCliente());

        try {
            MotifCorrection motifCorrectionNew = correctionService.addMotifCorrection(motifCorrection);

            return created(getUri())
                    .body(getResponse(request,
                            Map.of("motifCorrection", motifCorrectionNew),
                            "Motif de correction créé avec succès",
                            CREATED));

        } catch (IllegalArgumentException e) {
            log.error("Erreur de validation: {}", e.getMessage());
            return ResponseEntity.badRequest()
                    .body(getResponse(request,
                            Map.of("error", e.getMessage()),
                            "Erreur de validation",
                            BAD_REQUEST));

        } catch (Exception e) {
            log.error("Erreur lors de la création", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur interne du serveur"),
                            "Erreur lors de la création",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Get motif de correction by codCliente
     */
    @GetMapping("/motifCorrection/client/{codCliente}")
    public ResponseEntity<Response> getMotifCorrectionByClient(
            @PathVariable String codCliente,
            HttpServletRequest request) {

        log.info("Recherche des motifs de correction pour le client: {}", codCliente);

        try {
            List<MotifCorrection> motifs = correctionService.getMotifsCorrectionByClient(codCliente);

            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("motifs", motifs, "count", motifs.size()),
                            "Motifs de correction trouvés",
                            OK));

        } catch (Exception e) {
            log.error("Erreur lors de la recherche", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la recherche"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Get motif de correction by personnePhysiqueId
     */
    @GetMapping("/motifCorrection/personne/{personnePhysiqueId}")
    public ResponseEntity<Response> getMotifCorrectionByPersonne(
            @PathVariable Long personnePhysiqueId,
            HttpServletRequest request) {

        log.info("Recherche des motifs de correction pour la personne physique: {}", personnePhysiqueId);

        try {
            List<MotifCorrection> motifs = correctionService.getMotifsCorrectionByPersonne(personnePhysiqueId);

            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("motifs", motifs, "count", motifs.size()),
                            "Motifs de correction trouvés",
                            OK));

        } catch (Exception e) {
            log.error("Erreur lors de la recherche", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la recherche"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }


    /**
     * Get motif de correction by personnePhysiqueId for the last
     */
    @GetMapping("/motifCorrection/last/{personnePhysiqueId}")
    public ResponseEntity<Response> getMotifCorrectionByPersonneLast(
            @PathVariable Long personnePhysiqueId,
            HttpServletRequest request) {

        log.info("Recherche des motifs de correction pour la personne physique: {}", personnePhysiqueId);

        try {
            Optional<MotifCorrection> motif = correctionService.getMotifCorrectionByPersonneLast(personnePhysiqueId);

            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("motif", motif),
                            "Motif de correction trouvé",
                            OK));

        } catch (Exception e) {
            log.error("Erreur lors de la recherche", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la recherche"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Update statut of motif de correction
     */
    @PutMapping("/motifCorrection/{id}/statut")
    public ResponseEntity<Response> updateMotifCorrectionStatut(
            @PathVariable Long id,
            @RequestParam String statut,
            HttpServletRequest request)
    {

        log.info("Mise à jour du statut du motif de correction {} vers {}", id, statut);

        try {
            // Validate statut
            if (!Arrays.asList("EN_COURS", "VALIDE", "ANNULE", "REJETE").contains(statut)) {
                return ResponseEntity.badRequest()
                        .body(getResponse(request,
                                Map.of("error", "Statut invalide. Valeurs acceptées: EN_COURS, VALIDE, ANNULE, REJETE"),
                                "Statut invalide",
                                BAD_REQUEST));
            }

            MotifCorrection updated = correctionService.updateMotifStatut(id, statut);

            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("motifCorrection", updated),
                            "Statut mis à jour avec succès",
                            OK));

        } catch (ResourceNotFoundException e) {
            log.error("Motif de correction non trouvé: {}", id);
            return ResponseEntity.status(NOT_FOUND)
                    .body(getResponse(request,
                            Map.of("error", "Motif de correction non trouvé"),
                            "Ressource non trouvée",
                            NOT_FOUND));

        } catch (Exception e) {
            log.error("Erreur lors de la mise à jour", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la mise à jour"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Get all motifs de correction by agence
     */
    @GetMapping("/motifCorrection/agence/{codAgence}")
    public ResponseEntity<Response> getMotifsCorrectionByAgence(
            @PathVariable String codAgence,
            HttpServletRequest request) {

        log.info("Recherche des motifs de correction pour l'agence: {}", codAgence);

        try {
            List<MotifCorrection> motifs = correctionService.getMotifsCorrectionByAgence(codAgence);

            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("motifs", motifs, "count", motifs.size()),
                            "Motifs de correction trouvés pour l'agence",
                            OK));

        } catch (Exception e) {
            log.error("Erreur lors de la recherche", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la recherche"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Rejeter une correction avec motif
     */
    @PostMapping("/rejetCorrection")
    public ResponseEntity<Response> rejetCorrection(
            @Valid @RequestBody MotifCorrection motifCorrection,
            HttpServletRequest request) {

        log.info("Rejet de correction pour le client: {}", motifCorrection.getCodCliente());

        try {
            // Forcer le statut à REJETE
            motifCorrection.setStatut("REJETE");
            motifCorrection.setDateAnnulation(LocalDateTime.now());

            // Créer le motif de correction et mettre à jour le statut de la personne physique
            MotifCorrection motifCorrectionNew = correctionService.addMotifCorrection(motifCorrection);

            return ResponseEntity.ok()
                    .body(getResponse(request,
                            Map.of("motifCorrection", motifCorrectionNew,
                                    "message", "La correction a été rejetée avec succès"),
                            "Correction rejetée",
                            OK));

        } catch (IllegalArgumentException e) {
            log.error("Erreur de validation lors du rejet: {}", e.getMessage());
            return ResponseEntity.badRequest()
                    .body(getResponse(request,
                            Map.of("error", e.getMessage()),
                            "Erreur de validation",
                            BAD_REQUEST));

        } catch (Exception e) {
            log.error("Erreur lors du rejet de la correction", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur interne du serveur"),
                            "Erreur lors du rejet",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Liste de toutes les Corrections rejette par l'agent de credit
     * @param authentication
     * @param request
     * @return
     */
    @GetMapping("/listRejet")
    public ResponseEntity<Response> listRejet(@NotNull Authentication authentication,
                                                             HttpServletRequest request) {
        try {
            User user = userClient.getUserByUuid(authentication.getName());

            if (user.getPointventeId() == null) {
                log.error("Point de vente non configuré pour l'utilisateur: {}", authentication.getName());
                return ResponseEntity.status(BAD_REQUEST)
                        .body(getResponse(request,
                                Map.of("error", "Point de vente non configuré pour cet utilisateur"),
                                "Point de vente manquant",
                                BAD_REQUEST));
            }

            String codAgencia = userClient.getPointVenteClient(user.getPointventeId()).getCode();
            // get liste of personne Physique
            List<PersonnePhysique> listRejet = correctionService.listRejet(codAgencia);

            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("listRejet", listRejet),
                            "Personne physique trouvée",
                            OK));
        } catch (Exception e) {
            log.error("Erreur lors de la récupération", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur interne"),
                            "Erreur lors de la récupération",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Statistiques des corrections par délégation (EN_ATTENTE / REJETE / VALIDE)
     */
    @GetMapping("/corrections/stats/delegations")
    public ResponseEntity<Response> getCorrectionStatsByDelegation(
            org.springframework.security.core.Authentication auth, HttpServletRequest request) {
        try {
            var perimetre = perimetreCorrectionService.perimetreDe(auth.getName());
            List<CorrectionDelegationStat> stats = correctionService.getCorrectionStatsByDelegation(
                    perimetre.delegationId(), perimetre.agenceId());
            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("correctionStats", stats),
                            "Statistiques de correction par délégation récupérées avec succès",
                            OK));
        } catch (Exception e) {
            log.error("Erreur lors de la récupération des statistiques de correction par délégation", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la récupération des statistiques"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Statistiques des corrections par délégation avec filtre par période
     * @param dateDebut Date de début de la période (format: yyyy-MM-dd)
     * @param dateFin Date de fin de la période (format: yyyy-MM-dd)
     */
    @GetMapping("/corrections/stats/delegations/period")
    public ResponseEntity<Response> getCorrectionStatsByDelegationWithPeriod(
            @RequestParam("dateDebut") LocalDate dateDebut,
            @RequestParam("dateFin") LocalDate dateFin,
            org.springframework.security.core.Authentication auth, HttpServletRequest request)
    {
        try {
            log.info("Récupération des statistiques de correction par délégation pour la période du {} au {}", dateDebut, dateFin);
            
            // Validation des dates
            if (dateDebut.isAfter(dateFin)) {
                return ResponseEntity.badRequest()
                        .body(getResponse(request,
                                Map.of("error", "La date de début doit être antérieure à la date de fin"),
                                "Erreur de validation",
                                BAD_REQUEST));
            }
            
            var perimetre = perimetreCorrectionService.perimetreDe(auth.getName());
            List<CorrectionDelegationStat> stats = correctionService.getCorrectionStatsByDelegationWithPeriod(
                    dateDebut, dateFin, perimetre.delegationId(), perimetre.agenceId());
            
            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("correctionStats", stats,
                                   "dateDebut", dateDebut.toString(),
                                   "dateFin", dateFin.toString()),
                            "Statistiques de correction par délégation récupérées avec succès",
                            OK));
        } catch (Exception e) {
            log.error("Erreur lors de la récupération des statistiques de correction par délégation avec période", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la récupération des statistiques"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Statistiques des corrections par agence pour une délégation donnée
     */
    @GetMapping("/corrections/stats/delegations/{delegationId}/by-agency")
    public ResponseEntity<Response> getCorrectionStatsByAgence(
            @PathVariable(name = "delegationId") Long delegationId,
            @RequestParam(name = "dateDebut", required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate dateDebut,
            @RequestParam(name = "dateFin", required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate dateFin,
            org.springframework.security.core.Authentication auth, HttpServletRequest request) {
        try {
            var perimetre = perimetreCorrectionService.perimetreDe(auth.getName());
            List<CorrectionAgenceStat> stats = correctionService.getCorrectionStatsByAgence(
                    delegationId, dateDebut, dateFin, perimetre.delegationId(), perimetre.agenceId());
            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("correctionAgenceStats", stats),
                            "Statistiques de correction par agence récupérées avec succès",
                            OK));
        } catch (Exception e) {
            log.error("Erreur lors de la récupération des statistiques de correction par agence", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la récupération des statistiques par agence"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Statistiques des corrections par point de vente pour une agence donnée
     */
    @GetMapping("/corrections/stats/by-agency/{agenceId}/by-point")
    public ResponseEntity<Response> getCorrectionStatsByPointVente(
            @PathVariable(name = "agenceId") Long agenceId,
            @RequestParam(name = "dateDebut", required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate dateDebut,
            @RequestParam(name = "dateFin", required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate dateFin,
            org.springframework.security.core.Authentication auth, HttpServletRequest request) {
        try {
            var perimetre = perimetreCorrectionService.perimetreDe(auth.getName());
            List<CorrectionPointVenteStat> stats = correctionService.getCorrectionStatsByPointVente(
                    agenceId, dateDebut, dateFin, perimetre.delegationId(), perimetre.agenceId());
            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("correctionPointVenteStats", stats),
                            "Statistiques de correction par point de vente récupérées avec succès",
                            OK));
        } catch (Exception e) {
            log.error("Erreur lors de la récupération des statistiques de correction par point de vente", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la récupération des statistiques par point de vente"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Détails des corrections par point de vente, filtrables par statut.
     */
    @GetMapping("/corrections/pointvente/{codeAgence}/personnes")
    public ResponseEntity<Response> getCorrectionsByPointVente(
            @PathVariable("codeAgence") String codeAgence,
            @RequestParam(name = "statut", required = false) String statut,
            @RequestParam(name = "dateDebut", required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate dateDebut,
            @RequestParam(name = "dateFin", required = false)
            @org.springframework.format.annotation.DateTimeFormat(iso = org.springframework.format.annotation.DateTimeFormat.ISO.DATE)
            java.time.LocalDate dateFin,
            org.springframework.security.core.Authentication auth, HttpServletRequest request) {
        try {
            var perimetre = perimetreCorrectionService.perimetreDe(auth.getName());
            List<PersonnePhysique> personnes = correctionService.getCorrectionsByPointVente(
                    codeAgence, statut, dateDebut, dateFin, perimetre.delegationId(), perimetre.agenceId());
            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("corrections", personnes),
                            "Corrections récupérées avec succès",
                            OK));
        } catch (Exception e) {
            log.error("Erreur lors de la récupération des corrections pour le point de vente {}", codeAgence, e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la récupération des corrections"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }


    /**
     * Évolution des corrections par jour (30 derniers jours)
     */
    @GetMapping("/corrections/evolution/by-day")
    public ResponseEntity<Response> getCorrectionEvolutionByDay(HttpServletRequest request) {
        try {
            List<CorrectionEvolutionStat> stats = correctionService.getCorrectionEvolutionByDay();
            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("evolutionByDay", stats),
                            "Évolution des corrections par jour récupérée avec succès",
                            OK));
        } catch (Exception e) {
            log.error("Erreur lors de la récupération de l'évolution par jour", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la récupération de l'évolution"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Évolution des corrections par semaine (12 dernières semaines)
     */
    @GetMapping("/corrections/evolution/by-week")
    public ResponseEntity<Response> getCorrectionEvolutionByWeek(HttpServletRequest request) {
        try {
            List<CorrectionEvolutionStat> stats = correctionService.getCorrectionEvolutionByWeek();
            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of("evolutionByWeek", stats),
                            "Évolution des corrections par semaine récupérée avec succès",
                            OK));
        } catch (Exception e) {
            log.error("Erreur lors de la récupération de l'évolution par semaine", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", "Erreur lors de la récupération de l'évolution"),
                            "Erreur interne du serveur",
                            INTERNAL_SERVER_ERROR));
        }
    }

    /**
     * Debug - Test évolution (à supprimer après debug)
     */
    @GetMapping("/corrections/evolution/debug")
    public ResponseEntity<Response> debugEvolution(HttpServletRequest request) {
        try {
            List<CorrectionEvolutionStat> byDay = correctionService.getCorrectionEvolutionByDay();
            List<CorrectionEvolutionStat> byWeek = correctionService.getCorrectionEvolutionByWeek();

            return ResponseEntity.ok(
                    getResponse(request,
                            Map.of(
                                    "evolutionByDay", byDay,
                                    "evolutionByDayCount", byDay.size(),
                                    "evolutionByWeek", byWeek,
                                    "evolutionByWeekCount", byWeek.size(),
                                    "currentDate", LocalDateTime.now(),
                                    "queryUsed", "created_at >= CURRENT_DATE - 30 days"
                            ),
                            "Debug évolution",
                            OK));
        } catch (Exception e) {
            log.error("Erreur debug évolution", e);
            return ResponseEntity.status(INTERNAL_SERVER_ERROR)
                    .body(getResponse(request,
                            Map.of("error", e.getMessage(),
                                    "stackTrace", Arrays.toString(e.getStackTrace())),
                            "Erreur debug",
                            INTERNAL_SERVER_ERROR));
        }
    }

    private URI getUri() {
        return URI.create("/ecredit/personnePhysique");
    }

    // ------------------------------------------------------------------------------------
    //  Validation d'une correction PP : garde-fous contre les violations de clé étrangère SAF
    // ------------------------------------------------------------------------------------

    /**
     * Champs du DTO de mise à jour qui sont des codes de référence SAF (clé étrangère côté SQL Server),
     * avec le nom du champ correspondant dans la fiche signalétique renvoyée par ebanking.
     */
    private static final Map<String, String> CODES_REFERENCE_SAF = new LinkedHashMap<>();
    static {
        CODES_REFERENCE_SAF.put("codSector", "codSector");       // CL.CL_SECTOR_ECONOMICO
        CODES_REFERENCE_SAF.put("district", "codDistrito");      // PA.PA_DISTRITOS
        CODES_REFERENCE_SAF.put("codProvincia", "codProvincia"); // PA.PA_PROVINCIAS
        CODES_REFERENCE_SAF.put("codActividad", "codActividad"); // CL.CL_ACTIVIDAD_ECONOMICA
        CODES_REFERENCE_SAF.put("codProfesion", "codProfesion"); // CL.CL_PROFESIONES
        CODES_REFERENCE_SAF.put("typePiece", "codTipoId");       // CL.CL_TIPOS_IDENTIFICACION
        CODES_REFERENCE_SAF.put("pays", "codPais");              // PA.PA_PAISES
    }

    /** Libellés métier des clés étrangères SAF rencontrées, pour un message compréhensible par l'agent. */
    private static final Map<String, String> LIBELLES_FK_SAF = Map.of(
            "CL_SECTOR", "le secteur d'activité",
            "PA_DISTRITOS", "le district",
            "PA_PROVINCIAS", "la province",
            "CL_ACTIVIDAD", "l'activité économique",
            "CL_PROFESION", "la profession",
            "TIPOS_ID", "le type de pièce d'identité",
            "PA_PAISES", "le pays"
    );

    /**
     * Pour chaque code de référence vide dans la correction, reprend la valeur actuelle de la fiche SAF
     * (lecture best-effort : en cas d'échec de lecture, le DTO est envoyé tel quel et SAF tranchera).
     * Cause réelle constatée le 2026-09-15 : des fiches corrigées avec cod_sector = '' ou district = ''
     * (chaîne vide, pas NULL) → « L'instruction UPDATE est en conflit avec la contrainte FOREIGN KEY ».
     */
    private void completerCodesReferenceDepuisSaf(UpdateFicheSignaletiqueDTO dto) {
        Map<String, String> vides = new LinkedHashMap<>();
        for (String champ : CODES_REFERENCE_SAF.keySet()) {
            if (estVide(valeurChamp(dto, champ))) {
                vides.put(champ, CODES_REFERENCE_SAF.get(champ));
            }
        }
        if (vides.isEmpty()) {
            return;
        }
        Map<String, Object> ficheSaf = lireFicheSaf(dto.getCodCliente());
        if (ficheSaf == null) {
            log.warn("Codes de référence vides {} pour le client {} : fiche SAF illisible, envoi tel quel",
                    vides.keySet(), dto.getCodCliente());
            return;
        }
        for (Map.Entry<String, String> e : vides.entrySet()) {
            Object valeurSaf = ficheSaf.get(e.getValue());
            if (!estVide(valeurSaf)) {
                affecterChamp(dto, e.getKey(), String.valueOf(valeurSaf).trim());
                log.info("Correction PP {} : {} vide dans la correction, valeur SAF conservée '{}'",
                        dto.getCodCliente(), e.getKey(), valeurSaf);
            } else {
                // Une chaîne vide violerait la clé étrangère ; NULL laisse la procédure décider.
                affecterChamp(dto, e.getKey(), null);
                log.warn("Correction PP {} : {} vide dans la correction ET dans SAF", dto.getCodCliente(), e.getKey());
            }
        }
    }

    /**
     * Appel de mise à jour SAF avec reprise : si SAF refuse la fiche pour un code de référence inconnu
     * (clé étrangère secteur, district, province...), le champ fautif reprend la valeur SAF actuelle
     * (valide par définition) et l'appel est rejoué. Chaque reprise est consignée dans {@code avertissements}
     * pour être affichée à l'agent. Cas réel du 2026-09-15 : cod_sector présent mais absent de
     * CL_SECTOR_ECONOMICO (référentiel du formulaire ≠ référentiel SAF).
     */
    private Map<String, Object> mettreAJourSafAvecReprise(UpdateFicheSignaletiqueDTO dto, List<String> avertissements) {
        try {
            return ebankingClient.updateFicheSignaletique(dto);
        } catch (FeignException e) {
            String cleFk = cleFkDans(messageBrutEbanking(e));
            String champ = cleFk == null ? null : champPourFk(cleFk);
            if (champ == null || avertissements.size() >= CODES_REFERENCE_SAF.size()) {
                throw e;
            }
            String valeurRefusee = valeurChamp(dto, champ);
            Map<String, Object> ficheSaf = lireFicheSaf(dto.getCodCliente());
            Object valeurSaf = ficheSaf == null ? null : ficheSaf.get(CODES_REFERENCE_SAF.get(champ));
            if (estVide(valeurSaf) || String.valueOf(valeurSaf).trim().equals(valeurRefusee)) {
                throw e; // rien de mieux à proposer : l'erreur explicite remonte à l'agent
            }
            affecterChamp(dto, champ, String.valueOf(valeurSaf).trim());
            String avertissement = LIBELLES_FK_SAF.get(cleFk) + " '" + valeurRefusee
                    + "' n'existe pas dans le référentiel SAF, la valeur SAF actuelle '" + valeurSaf + "' a été conservée";
            log.warn("Correction PP {} : {} (reprise de l'appel SAF)", dto.getCodCliente(), avertissement);
            avertissements.add(avertissement);
            return mettreAJourSafAvecReprise(dto, avertissements);
        }
    }

    /** Fiche SAF actuelle (clé {@code data} de la réponse ebanking), ou {@code null} si illisible. */
    private Map<String, Object> lireFicheSaf(String codCliente) {
        try {
            Map<String, Object> reponse = ebankingClient.getFicheSignaletique(codCliente);
            if (reponse == null) {
                return null;
            }
            Object data = reponse.get("data");
            return data instanceof Map<?, ?> m ? castMap(m) : reponse;
        } catch (Exception e) {
            log.warn("Fiche SAF illisible pour le client {} : {}", codCliente, e.getMessage());
            return null;
        }
    }

    /** Message brut du corps d'erreur ebanking (JSON {code:-1, message:...}), ou {@code null}. */
    private static String messageBrutEbanking(FeignException e) {
        try {
            String corps = e.contentUTF8();
            if (corps != null && !corps.isBlank()) {
                Map<?, ?> json = new com.fasterxml.jackson.databind.ObjectMapper().readValue(corps, Map.class);
                Object m = json.get("message");
                return m == null ? null : String.valueOf(m);
            }
        } catch (Exception ignore) {
            // corps non JSON
        }
        return null;
    }

    /** Clé de {@link #LIBELLES_FK_SAF} reconnue dans un message d'erreur SAF, sinon {@code null}. */
    private static String cleFkDans(String message) {
        if (message == null) {
            return null;
        }
        for (String cle : LIBELLES_FK_SAF.keySet()) {
            if (message.contains(cle)) {
                return cle;
            }
        }
        return null;
    }

    /** Message métier affiché à l'agent quand la mise à jour SAF est refusée. */
    private String messageErreurEbanking(FeignException e, UpdateFicheSignaletiqueDTO dto) {
        String message = messageBrutEbanking(e);
        if (message == null) {
            return "Erreur de communication avec le service ebanking";
        }
        String cleFk = cleFkDans(message);
        if (cleFk != null) {
            String champ = champPourFk(cleFk);
            String valeur = champ == null ? null : valeurChamp(dto, champ);
            return "Validation refusée par SAF : " + LIBELLES_FK_SAF.get(cleFk)
                    + (valeur == null ? "" : " '" + valeur + "'")
                    + " n'existe pas dans le référentiel SAF. Corrigez ce champ dans la fiche puis revalidez.";
        }
        return message;
    }

    private static String champPourFk(String cleFk) {
        if (cleFk == null) {
            return null;
        }
        return switch (cleFk) {
            case "CL_SECTOR" -> "codSector";
            case "PA_DISTRITOS" -> "district";
            case "PA_PROVINCIAS" -> "codProvincia";
            case "CL_ACTIVIDAD" -> "codActividad";
            case "CL_PROFESION" -> "codProfesion";
            case "TIPOS_ID" -> "typePiece";
            case "PA_PAISES" -> "pays";
            default -> null;
        };
    }

    private static String valeurChamp(UpdateFicheSignaletiqueDTO dto, String champ) {
        return switch (champ) {
            case "codSector" -> dto.getCodSector();
            case "district" -> dto.getDistrict();
            case "codProvincia" -> dto.getCodProvincia();
            case "codActividad" -> dto.getCodActividad();
            case "codProfesion" -> dto.getCodProfesion();
            case "typePiece" -> dto.getTypePiece();
            case "pays" -> dto.getPays();
            default -> null;
        };
    }

    private static void affecterChamp(UpdateFicheSignaletiqueDTO dto, String champ, String valeur) {
        switch (champ) {
            case "codSector" -> dto.setCodSector(valeur);
            case "district" -> {
                // Le district reprend la valeur de SAF : la sous-prefecture de la correction ne part plus avec.
                dto.setDistrict(valeur);
                dto.setCodCanton(null);
            }
            case "codProvincia" -> dto.setCodProvincia(valeur);
            case "codActividad" -> dto.setCodActividad(valeur);
            case "codProfesion" -> dto.setCodProfesion(valeur);
            case "typePiece" -> dto.setTypePiece(valeur);
            case "pays" -> dto.setPays(valeur);
            default -> { }
        }
    }

    /**
     * Une correction PP doit porter un secteur d'activité et un district non vides : ce sont des clés
     * étrangères SAF et une chaîne vide fait échouer la validation finale (constat du 2026-09-15).
     * Levée en IllegalArgumentException → HTTP 400 « Erreur de validation » par les endpoints appelants.
     */
    private static void exigerCodesReference(PersonnePhysique pp) {
        List<String> manquants = new ArrayList<>();
        if (estVide(pp.getCodSector())) manquants.add("le secteur d'activité");
        if (estVide(pp.getDistrict())) manquants.add("le district");
        if (estVide(pp.getCodProvincia())) manquants.add("la province");
        if (!manquants.isEmpty()) {
            throw new IllegalArgumentException("Champs obligatoires manquants : " + String.join(", ", manquants)
                    + ". Ces codes doivent exister dans le référentiel SAF.");
        }
    }

    private static boolean estVide(Object v) {
        return v == null || String.valueOf(v).isBlank();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> castMap(Map<?, ?> m) {
        return (Map<String, Object>) m;
    }

}
