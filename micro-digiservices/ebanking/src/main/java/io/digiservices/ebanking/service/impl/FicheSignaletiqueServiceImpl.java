package io.digiservices.ebanking.service.impl;

import io.digiservices.ebanking.config.SafRoutage;
import io.digiservices.ebanking.dto.CompteDTO;
import io.digiservices.ebanking.dto.DernieresTransactionsCompteDTO;
import io.digiservices.ebanking.dto.FicheSignaletiqueResponseDTO;
import io.digiservices.ebanking.dto.FicheSignaletiqueResponseSoldeDTO;
import io.digiservices.ebanking.dto.TransactionCompteDTO;
import io.digiservices.ebanking.dto.UpdateFicheSignaletiqueDTO;
import io.digiservices.ebanking.exception.ApiException;
import io.digiservices.ebanking.exception.ResourceNotFoundException;
import io.digiservices.ebanking.repository.FicheSignaletiqueRepository;
import io.digiservices.ebanking.repository.SafTertiaryRepository;
import io.digiservices.ebanking.service.FicheSignaletiqueService;
import io.digiservices.ebanking.utils.DataCleanerUtility;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.*;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class FicheSignaletiqueServiceImpl implements FicheSignaletiqueService {

    private final FicheSignaletiqueRepository repository;
    private final SafTertiaryRepository safRepository;
    private final DataCleanerUtility dataCleaner;
    private final Validator validator;

    // Thread pool for async operations
    private final ExecutorService executorService = Executors.newFixedThreadPool(5);
    /** Les taches deleguees gardent la cible SAF de la requete (production pour l'assainissement). */
    private final Executor executeur = SafRoutage.propager(executorService);

    private static final String DEFAULT_COD_EMPRESA = "00000";
    private static final int DEFAULT_TIMEOUT_SECONDS = 60;
    // Deadline plus courte sur la base Production pour basculer rapidement sur
    // le fallback Middleware quand le serveur Production est lent. Le
    // queryTimeout JDBC reste à 60s pour ne pas casser les rares cas où la
    // requête finit juste après ce seuil.
    private static final int PRODUCTION_TIMEOUT_SECONDS = 15;
    private static final int WARNING_THRESHOLD_MS = 30000; // 30 seconds

    @Override
    public boolean sousPrefectureTransmise() {
        return repository.sousPrefectureTransmise();
    }

    @Override
    @Transactional(timeout = 60) // Add transaction timeout
    public Map<String, Object> updateFicheSignaletique(UpdateFicheSignaletiqueDTO dto) {
        log.info("Mise à jour de la fiche signalétique pour le client: {}", dto.getCodCliente());
        long startTime = System.currentTimeMillis();

        try {
            // 1. Nettoyer les données
            log.debug("Étape 1: Nettoyage des données");
            UpdateFicheSignaletiqueDTO cleanedDto = cleanData(dto);

            // 2. Valider les données nettoyées
            log.debug("Étape 2: Validation des données");
            validateDTO(cleanedDto);

            // 3. Log des données nettoyées pour debug
            logCleanedData(cleanedDto);

            // 4. Appeler la procédure stockée avec timeout
            log.debug("Étape 3: Appel de la procédure stockée");

            // Execute with timeout using CompletableFuture
            CompletableFuture<Map<String, Object>> future = CompletableFuture.supplyAsync(
                    () -> repository.updateFicheSignaletique(cleanedDto),
                    executeur
            );

            Map<String, Object> result;
            try {
                result = future.get(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                log.error("Timeout lors de la mise à jour après {} ms - Client: {}",
                        System.currentTimeMillis() - startTime, dto.getCodCliente());
                throw new ApiException("La mise à jour a pris trop de temps (>60s). Veuillez réessayer.");
            } catch (InterruptedException | ExecutionException e) {
                log.error("Erreur lors de l'exécution asynchrone", e);
                throw new ApiException("Erreur lors de la mise à jour: " + e.getMessage());
            }

            // 5. Vérifier le résultat
            Integer code = (Integer) result.get("code");
            if (code != 0) {
                log.error("Erreur SQL - Code: {}, Message: {}", code, result.get("message"));
                String errorMessage = analyzeError((String) result.get("message"), cleanedDto);
                throw new ApiException(errorMessage);
            }

            long duration = System.currentTimeMillis() - startTime;
            log.info("Mise à jour réussie pour le client: {} (durée: {} ms)", dto.getCodCliente(), duration);

            if (duration > WARNING_THRESHOLD_MS) {
                log.warn("⚠️ Mise à jour lente détectée - Client: {}, Durée: {} ms", dto.getCodCliente(), duration);
            }

            return result;

        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.error("Erreur inattendue lors de la mise à jour après {} ms",
                    System.currentTimeMillis() - startTime, e);
            throw new ApiException("Erreur lors de la mise à jour: " + e.getMessage());
        }
    }

    @Override
    @Transactional(readOnly = true, timeout = 60)
    @Cacheable(value = "ficheSignaletique", key = "#codCliente", condition = "#codCliente != null")
    public FicheSignaletiqueResponseDTO getFicheSignaletique(String codCliente) {
        return getFicheSignaletique(DEFAULT_COD_EMPRESA, codCliente);
    }

    @Override
    @Transactional(readOnly = true, timeout = 60)
    @Cacheable(value = "ficheSignaletique", key = "#codEmpresa + '_' + #codCliente",
            condition = "#codCliente != null")
    public FicheSignaletiqueResponseDTO getFicheSignaletique(String codEmpresa, String codCliente) {
        log.info("Récupération de la fiche signalétique - Entreprise: {}, Client: {}",
                codEmpresa != null ? codEmpresa : DEFAULT_COD_EMPRESA, codCliente);

        long startTime = System.currentTimeMillis();

        try {
            // Validation des paramètres
            validateParameters(codCliente);

            // Utiliser l'entreprise par défaut si non fournie
            String empresa = codEmpresa != null && !codEmpresa.trim().isEmpty()
                    ? codEmpresa.trim()
                    : DEFAULT_COD_EMPRESA;

            // Execute with timeout using CompletableFuture
            CompletableFuture<FicheSignaletiqueResponseDTO> future = CompletableFuture.supplyAsync(
                    () -> {
                        try {
                            return repository.getFicheSignaletique(empresa, codCliente.trim());
                        } catch (QueryTimeoutException e) {
                            log.error("Query timeout pour client: {}", codCliente);
                            throw new ApiException("La requête a pris trop de temps. Veuillez réessayer.");
                        }
                    },
                    executeur
            );

            FicheSignaletiqueResponseDTO result;
            try {
                result = future.get(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                long duration = System.currentTimeMillis() - startTime;
                log.error("Timeout après {} ms pour client: {}", duration, codCliente);

                // Return minimal response on timeout
                FicheSignaletiqueResponseDTO timeoutResponse = new FicheSignaletiqueResponseDTO();
                timeoutResponse.setCodCliente(codCliente);
                timeoutResponse.setClientExists(null); // Unknown due to timeout
                //timeoutResponse.setMessage("Timeout - La requête a pris trop de temps");
                throw new ApiException("La récupération a pris trop de temps (>60s). Veuillez réessayer.");

            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.error("Thread interrompu lors de la récupération", e);
                throw new ApiException("Opération interrompue");

            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof ApiException) {
                    throw (ApiException) cause;
                }
                log.error("Erreur lors de l'exécution asynchrone", e);
                throw new ApiException("Erreur lors de la récupération: " + cause.getMessage());
            }

            // Vérifier si le client existe
            if (result == null || (result.getClientExists() != null && !result.getClientExists())) {
                log.warn("Client non trouvé - Entreprise: {}, Client: {}", empresa, codCliente);
                throw new ResourceNotFoundException("Client", "codCliente", codCliente);
            }

            // Post-traitement des données si nécessaire
            enrichResponseData(result);

            long duration = System.currentTimeMillis() - startTime;
            log.info("Fiche signalétique récupérée avec succès - Client: {} (durée: {} ms)",
                    codCliente, duration);

            // Log warning for slow queries
            if (duration > WARNING_THRESHOLD_MS) {
                log.warn("⚠️ Requête lente détectée - Client: {}, Durée: {} ms", codCliente, duration);
            }

            return result;

        } catch (ResourceNotFoundException | ApiException e) {
            throw e;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            log.error("Erreur inattendue après {} ms lors de la récupération de la fiche signalétique",
                    duration, e);

            // Check if it's a connection/network issue
            if (e.getMessage() != null &&
                    (e.getMessage().contains("Connection") ||
                            e.getMessage().contains("timeout") ||
                            e.getMessage().contains("timed out"))) {
                throw new ApiException("Problème de connexion à la base de données. Veuillez réessayer.");
            }

            throw new ApiException(
                    "Erreur lors de la récupération de la fiche signalétique: " + e.getMessage()
            );
        }
    }

    private UpdateFicheSignaletiqueDTO cleanData(UpdateFicheSignaletiqueDTO dto) {
        UpdateFicheSignaletiqueDTO cleaned = new UpdateFicheSignaletiqueDTO();

        // Nettoyer tous les champs en utilisant l'utilitaire
        cleaned.setTelPrincipal(dataCleaner.cleanPhoneNumber(dto.getTelPrincipal(), 15));
        cleaned.setTelOtro(dataCleaner.cleanPhoneNumber(dto.getTelOtro(), 15));
        cleaned.setCodCliente(dataCleaner.cleanCode(dto.getCodCliente(), 15));
        cleaned.setCodeAgence(dataCleaner.cleanCode(dto.getCodeAgence(), 5));
        cleaned.setCodProvincia(dataCleaner.cleanCode(dto.getCodProvincia(), 5));
        cleaned.setCodActividad(dataCleaner.cleanCode(dto.getCodActividad(), 5));
        cleaned.setCodProfesion(dataCleaner.cleanCode(dto.getCodProfesion(), 5));
        cleaned.setCodSector(dataCleaner.cleanCode(dto.getCodSector(), 5));
        cleaned.setTypePiece(dataCleaner.cleanCode(dto.getTypePiece(), 5));
        cleaned.setNomCliente(dataCleaner.cleanName(dto.getNomCliente(), 80));
        cleaned.setNomClient(dataCleaner.cleanName(dto.getNomClient(), 20));
        cleaned.setPrenomClient(dataCleaner.cleanName(dto.getPrenomClient(), 20));
        cleaned.setNomBeneficiario(dataCleaner.cleanName(dto.getNomBeneficiario(), 40));
        cleaned.setLieuxNaiss(dataCleaner.cleanName(dto.getLieuxNaiss(), 30));
        cleaned.setNationalite(dataCleaner.cleanName(dto.getNationalite(), 30));
        cleaned.setRelacBeneficiario(dataCleaner.cleanName(dto.getRelacBeneficiario(), 20));
        cleaned.setDetDireccion(dataCleaner.cleanAddress(dto.getDetDireccion(), 80));
        cleaned.setDistrict(dataCleaner.cleanCode(dto.getDistrict(), 5));
        cleaned.setCodCanton(dataCleaner.cleanCode(dto.getCodCanton(), 5));
        cleaned.setAgence(dataCleaner.cleanName(dto.getAgence(), 80));
        cleaned.setPays(dataCleaner.cleanCode(dto.getPays(), 5));
        cleaned.setNumId(dataCleaner.cleanIdentificationNumber(dto.getNumId(), 30));
        cleaned.setConjoint(dataCleaner.cleanCode(dto.getConjoint(), 15));
        cleaned.setProvServDestino(dataCleaner.cleanCode(dto.getProvServDestino(), 15));
        cleaned.setIndSexo(dataCleaner.cleanSexe(dto.getIndSexo()));
        cleaned.setEstCivil(dataCleaner.mapEtatCivil(dto.getEstCivil()));
        cleaned.setTypeHabit(dataCleaner.mapTypeHabitat(dto.getTypeHabit()));
        cleaned.setTypeEntre(dataCleaner.mapTypeEntreprise(dto.getTypeEntre()));
        cleaned.setStatutClt(dataCleaner.mapStatutClient(dto.getStatutClt()));
        cleaned.setNbrAnnee(dataCleaner.validateNumericRange(dto.getNbrAnnee(), 0, 999));
        cleaned.setNbrAnnee2(dataCleaner.validateNumericRange(dto.getNbrAnnee2(), 0, 999));
        cleaned.setNbrEnfant(dataCleaner.validateNumericRange(dto.getNbrEnfant(), 0, 99));
        cleaned.setFecVencim(dto.getFecVencim());
        cleaned.setFechNacimiento(dto.getFechNacimiento());
        cleaned.setIdUser(dto.getIdUser());
        cleaned.setIdManagerAgent(dto.getIdManagerAgent());
        cleaned.setDateAttente(dto.getDateAttente());
        cleaned.setNature(dto.getNature());

        return cleaned;
    }

    private void validateDTO(UpdateFicheSignaletiqueDTO dto) {
        Set<ConstraintViolation<UpdateFicheSignaletiqueDTO>> violations = validator.validate(dto);

        if (!violations.isEmpty()) {
            String errorMessage = violations.stream()
                    .map(ConstraintViolation::getMessage)
                    .collect(Collectors.joining(", "));
            throw new ApiException("Erreurs de validation: " + errorMessage);
        }

        if (dto.getCodCliente() == null || dto.getCodCliente().trim().isEmpty()) {
            throw new ApiException("Le code client est obligatoire");
        }
    }

    private void validateParameters(String codCliente) {
        if (codCliente == null || codCliente.trim().isEmpty()) {
            throw new ApiException("Le code client est obligatoire");
        }

        if (codCliente.length() > 15) {
            throw new ApiException("Le code client ne doit pas dépasser 15 caractères");
        }
    }

    private void logCleanedData(UpdateFicheSignaletiqueDTO dto) {
        log.debug("Données nettoyées:");
        log.debug("  - Code client: {} ({})", dto.getCodCliente(),
                dto.getCodCliente() != null ? dto.getCodCliente().length() : 0);
        log.debug("  - Tel principal: {} ({})", dto.getTelPrincipal(),
                dto.getTelPrincipal() != null ? dto.getTelPrincipal().length() : 0);
        log.debug("  - Nom client: {} ({})", dto.getNomCliente(),
                dto.getNomCliente() != null ? dto.getNomCliente().length() : 0);
        log.debug("  - Type habitat: {}", dto.getTypeHabit());
        log.debug("  - Statut client: {}", dto.getStatutClt());
        log.debug("  - État civil: {}", dto.getEstCivil());
    }

    private String analyzeError(String sqlError, UpdateFicheSignaletiqueDTO dto) {
        if (sqlError == null) return "Erreur inconnue";

        if (sqlError.contains("tronquées") || sqlError.contains("truncated")) {
            StringBuilder analysis = new StringBuilder("Données trop longues détectées. ");
            analysis.append("Vérifiez les champs suivants: ");

            if (dto.getTelPrincipal() != null && dto.getTelPrincipal().length() > 15) {
                analysis.append("Tel principal (").append(dto.getTelPrincipal().length()).append(" > 15), ");
            }
            if (dto.getNomClient() != null && dto.getNomClient().length() > 20) {
                analysis.append("Nom (").append(dto.getNomClient().length()).append(" > 20), ");
            }
            if (dto.getPrenomClient() != null && dto.getPrenomClient().length() > 20) {
                analysis.append("Prénom (").append(dto.getPrenomClient().length()).append(" > 20), ");
            }

            return analysis.toString();
        }

        if (sqlError.contains("FK_") || sqlError.contains("FOREIGN KEY")) {
            return "Erreur de référence: Un code fourni n'existe pas dans les tables de référence. " + sqlError;
        }

        if (sqlError.contains("PRIMARY KEY")) {
            return "Erreur: Ce client existe déjà ou tentative de duplication. " + sqlError;
        }

        return sqlError;
    }

    private void enrichResponseData(FicheSignaletiqueResponseDTO dto) {
        if (dto.getIndRelacion() != null) {
            switch (dto.getIndRelacion()) {
                case "C":
                    log.debug("Client actif détecté");
                    break;
                case "F":
                    log.debug("Client inactif détecté");
                    break;
                case "R":
                    log.debug("Client réactivé détecté");
                    break;
                default:
                    log.debug("Statut client: {}", dto.getIndRelacion());
            }
        }

        if (dto.getIndPersona() != null && dto.getIndPersona().equals("F")) {
            if (dto.getPrimerNombre() == null && dto.getPrimerApellido() == null) {
                log.warn("Personne physique sans nom/prénom - Client: {}", dto.getCodCliente());
            }
        }

        log.debug("Fiche signalétique enrichie - Client: {}, Nom complet: {}, Statut: {}",
                dto.getCodCliente(),
                dto.getNombreComplet(),
                dto.getStatutClientLibelle()
        );
    }

    // Clean up executor service on destroy
    @jakarta.annotation.PreDestroy
    public void cleanup() {
        executorService.shutdown();
        try {
            if (!executorService.awaitTermination(60, TimeUnit.SECONDS)) {
                executorService.shutdownNow();
            }
        } catch (InterruptedException e) {
            executorService.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }


    @Override
    public FicheSignaletiqueResponseSoldeDTO getFicheSignaletiqueWithSolde(String codCliente) {
        return getFicheSignaletiqueWithSolde(DEFAULT_COD_EMPRESA, codCliente);
    }

    public FicheSignaletiqueResponseSoldeDTO getFicheSignaletiqueWithSolde(String codEmpresa, String codCliente) {
        log.info("Récupération de la fiche signalétique avec soldes - Entreprise: {}, Client: {}",
                codEmpresa != null ? codEmpresa : DEFAULT_COD_EMPRESA, codCliente);

        long startTime = System.currentTimeMillis();

        try {
            // Validation des paramètres
            validateParameters(codCliente);

            // Utiliser l'entreprise par défaut si non fournie
            String empresa = codEmpresa != null && !codEmpresa.trim().isEmpty()
                    ? codEmpresa.trim()
                    : DEFAULT_COD_EMPRESA;

            final String client = codCliente.trim();

            // Lancer les 3 requêtes en parallèle
            CompletableFuture<FicheSignaletiqueResponseDTO> futureFiche = CompletableFuture.supplyAsync(
                    () -> repository.getFicheSignaletique(empresa, client), executeur);

            CompletableFuture<List<CompteDTO>> futureProd = CompletableFuture.supplyAsync(
                    () -> repository.getComptesSoldes(empresa, client), executeur);

            CompletableFuture<Map<String, CompteDTO>> futureMw = CompletableFuture.supplyAsync(
                    () -> repository.getComptesSoldesMiddleware(empresa, client), executeur);

            // Fiche identité (obligatoire) + Middleware (rapide, requis pour fallback)
            FicheSignaletiqueResponseDTO basicFiche;
            Map<String, CompteDTO> comptesMiddleware;
            try {
                basicFiche = futureFiche.get(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                comptesMiddleware = futureMw.get(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                futureFiche.cancel(true);
                futureMw.cancel(true);
                futureProd.cancel(true);
                long duration = System.currentTimeMillis() - startTime;
                log.error("Timeout après {} ms pour client: {}", duration, codCliente);
                throw new ApiException("La récupération a pris trop de temps (>60s). Veuillez réessayer.");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                log.error("Thread interrompu lors de la récupération", e);
                throw new ApiException("Opération interrompue");
            } catch (ExecutionException e) {
                futureProd.cancel(true);
                Throwable cause = e.getCause();
                if (cause instanceof ApiException) {
                    throw (ApiException) cause;
                }
                log.error("Erreur lors de la récupération fiche/middleware", cause != null ? cause : e);
                throw new ApiException("Erreur lors de la récupération: "
                        + (cause != null ? cause.getMessage() : e.getMessage()));
            }

            // Production : deadline courte pour fail-fast; fallback Middleware si échec.
            // La requête Production peut continuer en arrière-plan jusqu'au queryTimeout
            // JDBC (60s) — la connexion Hikari sera relâchée à ce moment-là.
            List<CompteDTO> comptesProd = null;
            boolean rapprochementPartiel = false;
            try {
                comptesProd = futureProd.get(PRODUCTION_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                log.warn("Production lente (>{}s), fallback Middleware - Client: {}",
                        PRODUCTION_TIMEOUT_SECONDS, codCliente);
                futureProd.cancel(true);
                rapprochementPartiel = true;
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                log.warn("Production indisponible ({}), fallback Middleware - Client: {}",
                        cause != null ? cause.getMessage() : e.getMessage(), codCliente);
                rapprochementPartiel = true;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                futureProd.cancel(true);
                log.warn("Thread interrompu pendant l'attente Production - Client: {}", codCliente);
                rapprochementPartiel = true;
            }

            FicheSignaletiqueResponseSoldeDTO result =
                    buildFicheWithSolde(basicFiche, comptesProd, comptesMiddleware, rapprochementPartiel);

            // Vérifier si le client existe
            if (result == null || (result.getClientExists() != null && !result.getClientExists())) {
                log.warn("Client non trouvé - Entreprise: {}, Client: {}", empresa, codCliente);
                throw new ResourceNotFoundException("Client", "codCliente", codCliente);
            }

            long duration = System.currentTimeMillis() - startTime;
            log.info("Fiche signalétique avec soldes récupérée - Client: {} (durée: {} ms, rapprochementPartiel: {})",
                    codCliente, duration, rapprochementPartiel);

            // Log warning for slow queries
            if (duration > WARNING_THRESHOLD_MS) {
                log.warn("⚠️ Requête lente détectée - Client: {}, Durée: {} ms", codCliente, duration);
            }

            return result;

        } catch (ResourceNotFoundException | ApiException e) {
            throw e;
        } catch (Exception e) {
            long duration = System.currentTimeMillis() - startTime;
            log.error("Erreur inattendue après {} ms lors de la récupération de la fiche avec soldes",
                    duration, e);
            throw new ApiException(
                    "Erreur lors de la récupération de la fiche signalétique avec soldes: " + e.getMessage()
            );
        }
    }

    private FicheSignaletiqueResponseSoldeDTO buildFicheWithSolde(
            FicheSignaletiqueResponseDTO basicFiche,
            List<CompteDTO> comptesProd,
            Map<String, CompteDTO> comptesMiddleware,
            boolean rapprochementPartiel) {

        // Choisir la source des comptes : Production si dispo, sinon synthétiser depuis Middleware
        List<CompteDTO> comptes;
        if (comptesProd != null) {
            comptes = comptesProd;
            // Enrichir chaque compte avec les soldes middleware pour rapprochement
            if (comptesMiddleware != null && !comptesMiddleware.isEmpty()) {
                for (CompteDTO compte : comptes) {
                    CompteDTO mw = comptesMiddleware.get(compte.getNumCuenta());
                    if (mw != null) {
                        compte.setSalDisponibleMiddleware(mw.getSalDisponible());
                        compte.setSalPromedioMiddleware(mw.getSalPromedio());
                        compte.setSalCongeladoMiddleware(mw.getSalCongelado());
                        compte.setSalTransitoMiddleware(mw.getSalTransito());
                        compte.setSalReservaMiddleware(mw.getSalReserva());

                        BigDecimal prodDisp = compte.getSalDisponible() != null ? compte.getSalDisponible() : BigDecimal.ZERO;
                        BigDecimal mwDisp = mw.getSalDisponible() != null ? mw.getSalDisponible() : BigDecimal.ZERO;
                        compte.setEcartDisponible(prodDisp.subtract(mwDisp));

                        BigDecimal prodProm = compte.getSalPromedio() != null ? compte.getSalPromedio() : BigDecimal.ZERO;
                        BigDecimal mwProm = mw.getSalPromedio() != null ? mw.getSalPromedio() : BigDecimal.ZERO;
                        compte.setEcartPromedio(prodProm.subtract(mwProm));

                        compte.setRapprochementOk(
                                compte.getEcartDisponible().compareTo(BigDecimal.ZERO) == 0 &&
                                compte.getEcartPromedio().compareTo(BigDecimal.ZERO) == 0
                        );
                    } else {
                        compte.setRapprochementOk(null);
                    }
                }
            }
        } else {
            // Production indisponible : on construit les comptes depuis Middleware uniquement.
            // Les soldes "Production" et les écarts ne sont pas peuplés — rapprochement impossible.
            comptes = new ArrayList<>();
            if (comptesMiddleware != null) {
                for (CompteDTO mw : comptesMiddleware.values()) {
                    comptes.add(buildCompteFromMiddleware(mw));
                }
            }
        }

        // Créer le DTO avec soldes
        FicheSignaletiqueResponseSoldeDTO dto = FicheSignaletiqueResponseSoldeDTO.builder()
                // Copy all basic fields
                .codEmpresa(basicFiche.getCodEmpresa())
                .codCliente(basicFiche.getCodCliente())
                .catCliente(basicFiche.getCatCliente())
                .nomCliente(basicFiche.getNomCliente())
                .indPersona(basicFiche.getIndPersona())
                .fecIngreso(basicFiche.getFecIngreso())
                .telPrincipal(basicFiche.getTelPrincipal())
                .telSecundario(basicFiche.getTelSecundario())
                .telOtro(basicFiche.getTelOtro())
                .indRelacion(basicFiche.getIndRelacion())
                .fecReactivacion(basicFiche.getFecReactivacion())
                .codAgencia(basicFiche.getCodAgencia())
                .codcteAsoCom(basicFiche.getCodcteAsoCom())
                .codcteGrpSol(basicFiche.getCodcteGrpSol())
                .provServDestino(basicFiche.getProvServDestino())
                // Personne physique
                .codProfesion(basicFiche.getCodProfesion())
                .codActividad(basicFiche.getCodActividad())
                .codSector(basicFiche.getCodSector())
                .primerNombre(basicFiche.getPrimerNombre())
                .segundoNombre(basicFiche.getSegundoNombre())
                .primerApellido(basicFiche.getPrimerApellido())
                .segundoApellido(basicFiche.getSegundoApellido())
                .estCivil(basicFiche.getEstCivil())
                .indSexo(basicFiche.getIndSexo())
                .nomConyugue(basicFiche.getNomConyugue())
                .nacionalidad(basicFiche.getNacionalidad())
                .lugarNacimiento(basicFiche.getLugarNacimiento())
                .numHijos(basicFiche.getNumHijos())
                .tenenciaVivienda(basicFiche.getTenenciaVivienda())
                .antiguedadResidencia(basicFiche.getAntiguedadResidencia())
                .codCteConyugue(basicFiche.getCodCteConyugue())
                .tenenciaPuesto(basicFiche.getTenenciaPuesto())
                .antiguedadPuesto(basicFiche.getAntiguedadPuesto())
                // Identification
                .codTipoId(basicFiche.getCodTipoId())
                .numId(basicFiche.getNumId())
                .fecVencim(basicFiche.getFecVencim())
                // Associé
                .indEstado(basicFiche.getIndEstado())
                .fechIngresoAsociado(basicFiche.getFechIngresoAsociado())
                .fechInactivacion(basicFiche.getFechInactivacion())
                .fechRenuncia(basicFiche.getFechRenuncia())
                .codMotRenuncia(basicFiche.getCodMotRenuncia())
                .codPlanilla(basicFiche.getCodPlanilla())
                .tipAsociado(basicFiche.getTipAsociado())
                .lugarTrabajo(basicFiche.getLugarTrabajo())
                .tipTrabajo(basicFiche.getTipTrabajo())
                .salario(basicFiche.getSalario())
                .cantDependientes(basicFiche.getCantDependientes())
                .dirTrabajo(basicFiche.getDirTrabajo())
                .nomBeneficiario(basicFiche.getNomBeneficiario())
                .relacBeneficiario(basicFiche.getRelacBeneficiario())
                .fechNacimiento(basicFiche.getFechNacimiento())
                .numSesion(basicFiche.getNumSesion())
                .numArticulo(basicFiche.getNumArticulo())
                .tipoUnion(basicFiche.getTipoUnion())
                .tipoPlanilla(basicFiche.getTipoPlanilla())
                .puesto(basicFiche.getPuesto())
                // Adresse
                .codDireccion(basicFiche.getCodDireccion())
                .codPais(basicFiche.getCodPais())
                .codProvincia(basicFiche.getCodProvincia())
                .codCanton(basicFiche.getCodCanton())
                .codDistrito(basicFiche.getCodDistrito())
                .tipDireccion(basicFiche.getTipDireccion())
                .apdoPostal(basicFiche.getApdoPostal())
                .codPostal(basicFiche.getCodPostal())
                .detDireccion(basicFiche.getDetDireccion())
                .clientExists(basicFiche.getClientExists())
                // Add compte information
                .comptes(comptes)
                .build();

        // Calculate totals
        if (comptes != null && !comptes.isEmpty()) {
            dto.setTotalComptes(comptes.size());
            dto.setComptesActifs((int) comptes.stream()
                    .filter(c -> "A".equals(c.getIndEstado()))
                    .count());
            dto.setComptesInactifs((int) comptes.stream()
                    .filter(c -> !"A".equals(c.getIndEstado()))
                    .count());

            // Sum soldes
            dto.setTotalSoldeDisponible(comptes.stream()
                    .map(CompteDTO::getSalDisponible)
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add));

            dto.setTotalSoldeMoyen(comptes.stream()
                    .map(CompteDTO::getSalPromedio)
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add));

            dto.setTotalSoldeCongelado(comptes.stream()
                    .map(CompteDTO::getSalCongelado)
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add));

            dto.setTotalSoldeTransit(comptes.stream()
                    .map(CompteDTO::getSalTransito)
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add));

            dto.setTotalSoldeReserve(comptes.stream()
                    .map(CompteDTO::getSalReserva)
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add));

            // Totaux Middleware
            BigDecimal totalMwDisp = comptes.stream()
                    .map(CompteDTO::getSalDisponibleMiddleware)
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            dto.setTotalSoldeDisponibleMiddleware(totalMwDisp);

            BigDecimal totalMwProm = comptes.stream()
                    .map(CompteDTO::getSalPromedioMiddleware)
                    .filter(Objects::nonNull)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);
            dto.setTotalSoldeMoyenMiddleware(totalMwProm);

            // Écarts globaux
            dto.setEcartTotalDisponible(dto.getTotalSoldeDisponible().subtract(totalMwDisp));
            dto.setEcartTotalMoyen(dto.getTotalSoldeMoyen().subtract(totalMwProm));

            // Comptage des comptes avec écart
            int comptesEcart = (int) comptes.stream()
                    .filter(c -> c.getRapprochementOk() != null && !c.getRapprochementOk())
                    .count();
            dto.setComptesAvecEcart(comptesEcart);
            // En mode partiel (Production indisponible), le rapprochement n'est pas calculable
            dto.setRapprochementGlobalOk(rapprochementPartiel ? null : (comptesEcart == 0));
        } else {
            dto.setTotalComptes(0);
            dto.setComptesActifs(0);
            dto.setComptesInactifs(0);
            dto.setTotalSoldeDisponible(BigDecimal.ZERO);
            dto.setTotalSoldeMoyen(BigDecimal.ZERO);
            dto.setTotalSoldeCongelado(BigDecimal.ZERO);
            dto.setTotalSoldeTransit(BigDecimal.ZERO);
            dto.setTotalSoldeReserve(BigDecimal.ZERO);
            dto.setTotalSoldeDisponibleMiddleware(BigDecimal.ZERO);
            dto.setTotalSoldeMoyenMiddleware(BigDecimal.ZERO);
            dto.setEcartTotalDisponible(BigDecimal.ZERO);
            dto.setEcartTotalMoyen(BigDecimal.ZERO);
            dto.setComptesAvecEcart(0);
            dto.setRapprochementGlobalOk(rapprochementPartiel ? null : true);
        }

        dto.setRapprochementPartiel(rapprochementPartiel);
        dto.setSourceSoldes(comptesProd != null ? "PRODUCTION" : "MIDDLEWARE_FALLBACK");

        return dto;
    }

    private CompteDTO buildCompteFromMiddleware(CompteDTO mw) {
        CompteDTO compte = new CompteDTO();
        compte.setCodAgencia(mw.getCodAgencia());
        compte.setNumCuenta(mw.getNumCuenta());
        compte.setCodCategoria(mw.getCodCategoria());
        compte.setIndEstado(mw.getIndEstado());

        // Soldes Production : on remplit avec les valeurs Middleware pour que
        // l'affichage reste cohérent (le frontend lit getSalDisponible() pour
        // les totaux). Les écarts restent à zéro et rapprochementOk reste null.
        compte.setSalDisponible(mw.getSalDisponible());
        compte.setSalPromedio(mw.getSalPromedio());
        compte.setSalCongelado(mw.getSalCongelado());
        compte.setSalTransito(mw.getSalTransito());
        compte.setSalReserva(mw.getSalReserva());

        // Soldes Middleware (mêmes valeurs — c'est l'unique source ici)
        compte.setSalDisponibleMiddleware(mw.getSalDisponible());
        compte.setSalPromedioMiddleware(mw.getSalPromedio());
        compte.setSalCongeladoMiddleware(mw.getSalCongelado());
        compte.setSalTransitoMiddleware(mw.getSalTransito());
        compte.setSalReservaMiddleware(mw.getSalReserva());

        compte.setEcartDisponible(BigDecimal.ZERO);
        compte.setEcartPromedio(BigDecimal.ZERO);
        compte.setRapprochementOk(null);

        // Libellés dérivés
        if (compte.getCodCategoria() != null) {
            switch (compte.getCodCategoria()) {
                case "DEPVU": compte.setCategorieLibelle("DEPOT A VUE"); break;
                case "EPTON": compte.setCategorieLibelle("EPARGNE TON"); break;
                case "DAT":   compte.setCategorieLibelle("DEPOT A TERME"); break;
                case "PLEPA": compte.setCategorieLibelle("PLAN EPARGNE"); break;
                default:      compte.setCategorieLibelle(compte.getCodCategoria());
            }
        }
        if (compte.getIndEstado() != null) {
            switch (compte.getIndEstado()) {
                case "A": compte.setStatutCompte("ACTIF"); break;
                case "I": compte.setStatutCompte("INACTIF"); break;
                case "B": compte.setStatutCompte("BLOQUE"); break;
                case "C": compte.setStatutCompte("CLOTURE"); break;
                case "T": compte.setStatutCompte("TRANSITOIRE"); break;
                case "R": compte.setStatutCompte("RESERVE"); break;
                default:  compte.setStatutCompte(compte.getIndEstado());
            }
        }

        return compte;
    }

    @Override
    public DernieresTransactionsCompteDTO getDernieresTransactionsCompte(String codCliente, String numCuenta, int limite) {
        validateParameters(codCliente);
        if (numCuenta == null || numCuenta.isBlank()) {
            throw new ApiException("Le numéro de compte est obligatoire");
        }
        final String client = codCliente.trim();
        final String compte = numCuenta.trim();
        final int n = Math.max(1, Math.min(limite, 20));

        // Garde-fou : jamais de mouvements d'un compte etranger au client demande
        if (!safRepository.compteAppartientAuClient(DEFAULT_COD_EMPRESA, client, compte)) {
            throw new ResourceNotFoundException("Compte du client " + client, "numCuenta", compte);
        }

        List<TransactionCompteDTO> production = safRepository.obtenerUltimosMovimientos(DEFAULT_COD_EMPRESA, compte, n);

        List<TransactionCompteDTO> middleware = List.of();
        boolean middlewareDisponible = true;
        try {
            middleware = repository.getDernieresTransactionsMiddleware(compte, n);
        } catch (Exception e) {
            middlewareDisponible = false;
            log.warn("Middleware indisponible pour les transactions du compte {} : {}", compte, e.getMessage());
        }

        log.info("Dernieres transactions - Client: {}, Compte: {} : {} prod / {} mw (mw dispo: {})",
                client, compte, production.size(), middleware.size(), middlewareDisponible);

        return DernieresTransactionsCompteDTO.builder()
                .codCliente(client)
                .numCuenta(compte)
                .limite(n)
                .production(production)
                .middleware(middleware)
                .middlewareDisponible(middlewareDisponible)
                .genereLe(LocalDateTime.now())
                .build();
    }

}