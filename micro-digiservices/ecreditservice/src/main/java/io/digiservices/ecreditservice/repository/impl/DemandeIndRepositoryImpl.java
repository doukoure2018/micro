package io.digiservices.ecreditservice.repository.impl;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.PropertyNamingStrategies;
import io.digiservices.clients.UserClient;
import io.digiservices.ecreditservice.dto.*;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.query.DemandeIndQuery;
import io.digiservices.ecreditservice.repository.DemandeIndRepository;
import io.digiservices.ecreditservice.validation.CreditFonctionnaireValidator;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import org.springframework.jdbc.core.simple.JdbcClient;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.sql.*;
import java.sql.Date;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.stream.Collectors;

import static io.digiservices.ecreditservice.query.DemandeIndQuery.*;
import static io.digiservices.ecreditservice.query.IndividuelQuery.SELECT_INDIVIDUEL_BY_NUMERO_MEMBRE;


@Service
@RequiredArgsConstructor
@Slf4j
public class DemandeIndRepositoryImpl implements DemandeIndRepository {
    private final JdbcClient jdbcClient;
    private final UserClient userClient;
    private final JdbcTemplate jdbcTemplate;
    private final ObjectMapper objectMapper;

    @Override
    public void addNewDemandeInd(DemandeIndividuel demandeIndividuel) {
//        try {
//            jdbcClient.sql(INSERT_NEW_DEMANDE_IND_QUERY)
//                    .paramSource(getParamSource(demandeIndividuel))
//                    .update();
//        } catch (EmptyResultDataAccessException exception) {
//            log.error(exception.getMessage());
//            throw new ApiException("No user found by email");
//        } catch (Exception e) {
//            log.error(e.getMessage());
//            throw new ApiException("An error occurred please try again");
//        }
    }

    @Override
    public List<DemandeIndividuel> getListDemandeAttente(Long pointventeId, Long agenceId, Long userId) {
        try {
            log.info("Getting demande attente - PointVenteId: {}, AgenceId: {}, UserId: {}", pointventeId, agenceId, userId);

            if (pointventeId == null && agenceId == null) {
                log.warn("Both pointventeId and agenceId are null");
                return new ArrayList<>();
            }

            Map<String, Object> params = new HashMap<>();
            params.put("pointventeId", pointventeId);
            params.put("agenceId", agenceId);
            params.put("userId", userId);

            List<DemandeIndividuel> result = jdbcClient.sql(SELECT_ALL_DEMANDE_ATTENTE)
                    .params(params)
                    .query(DemandeIndividuel.class)
                    .list();

            log.info("Found {} demande attente records for pointVenteId: {}, agenceId: {}",
                    result.size(), pointventeId, agenceId);
            return result;

        } catch (EmptyResultDataAccessException exception) {
            log.info("No demande attente found for pointVenteId: {}, agenceId: {}", pointventeId, agenceId);
            return new ArrayList<>();
        } catch (Exception e) {
            log.error("Error in getListDemandeAttente: {}", e.getMessage(), e);
            throw new ApiException("An error occurred while retrieving demande attente: " + e.getMessage());
        }
    }
    @Override
    public List<DemandeIndividuel> getListDemandeAttenteNotification(Long pointventeId,Long agenceId)
    {
        try {
            return jdbcClient.sql(SELECT_ALL_DEMANDE_ATTENTE_NOTIFICATION_QUERY).params(Map.of("pointventeId",pointventeId,"agenceId",agenceId)).query(DemandeIndividuel.class).list();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No demandeInd found by email");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public int updateStatutDemandeInd(Long demandeindividuel_id, String statut, String codUsuarios) {
        try {
            return jdbcClient.sql(UPDATE_STATUT_DEMANDE).params(Map.of("demandeindividuel_id",demandeindividuel_id,"statut",statut,"codUsuarios",codUsuarios)).update();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No demandeInd found by email");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public DemandeIndividuel getDetailDemandeIndividuel(Long demandeIndividuelId) {
        try {
            return jdbcClient.sql(GET_INSTANCE_DEMANDE_INDIVIDUEL_BY_ID_QUERY).param("demandeIndividuelId",demandeIndividuelId).query(DemandeIndividuel.class).single();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No demandeInd found by email");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public List<DemandeIndividuel> getListDemandeCreditByDate(Long pointventeId, Long userId)
    {
        try {
            Map<String, Object> params = new HashMap<>();
            params.put("pointventeId", pointventeId);
            params.put("userId", userId);
            return jdbcClient.sql(SELECT_ALL_DEMANDE_ATTENTE_BY_DATE_QUERY).params(params).query(DemandeIndividuel.class).list();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No demandeInd found by email");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public Boolean existMembre(String numeroMembre) {
        try {
            return jdbcClient.sql(EXIST_NUMERO_MEMBRE).param("numeroMembre",numeroMembre).query(Boolean.class).single();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No demande existe");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public DemandeIndividuel getLastDemandeInd(String numeroMembre) {
        try {
            return jdbcClient.sql(GET_LAST_DEMANDE_INDIDIVIDUEL_BY_NUMBERO_MEMBRE_QUERY).param("numeroMembre",numeroMembre).query(DemandeIndividuel.class).single();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No demande existe");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    /**
     * Creates a new credit for a member based on their latest credit application.
     * If the member doesn't exist as an individual, creates them first.
     *
     * @param numeroMembre The member number
     * @param userId The user ID initiating the credit
     * @throws IllegalArgumentException if parameters are null or empty
     * @throws ApiException if member has no credit applications or database errors occur
     */
    @Transactional
    @Override
    public void addNewCredit(String numeroMembre, Long userId) {
        validateInputParameters(numeroMembre, userId);

        try {
            Long individuelId = getOrCreateIndividuelId(numeroMembre, userId);
            DemandeIndividuel lastDemandeCredit = getLastCreditApplication(numeroMembre);
            createNewCredit(numeroMembre, userId, individuelId, lastDemandeCredit);

        } catch (EmptyResultDataAccessException e) {
            log.error("No credit application found for member: {}", numeroMembre, e);
            throw new ApiException("No credit application found for member: " + numeroMembre);
        } catch (DataAccessException e) {
            log.error("Database error while creating credit for member: {}", numeroMembre, e);
            throw new ApiException("Database error occurred. Please try again.");
        } catch (Exception e) {
            log.error("Unexpected error while creating credit for member: {}", numeroMembre, e);
            throw new ApiException("An unexpected error occurred. Please try again.");
        }
    }

    /**
     * Validates input parameters
     */
    private void validateInputParameters(String numeroMembre, Long userId) {
        if (numeroMembre == null || numeroMembre.trim().isEmpty()) {
            throw new IllegalArgumentException("Member number cannot be null or empty");
        }
        if (userId == null) {
            throw new IllegalArgumentException("User ID cannot be null");
        }
    }

    /**
     * Gets existing individual ID or creates a new individual record
     */
    private Long getOrCreateIndividuelId(String numeroMembre, Long userId) {
        if (countNombreIndividuelQuery(numeroMembre) > 0) {
            return getExistingIndividuelId(numeroMembre);
        } else {
            return createNewIndividuel(numeroMembre, userId);
        }
    }

    /**
     * Retrieves existing individual ID
     */
    private Long getExistingIndividuelId(String numeroMembre) {
        IndividuelDto individuelDto = jdbcClient.sql(SELECT_INDIVIDUEL_BY_NUMERO_MEMBRE)
                .param("numeroMembre", numeroMembre)
                .query(IndividuelDto.class)
                .single();
        return individuelDto.getIndividuelId();
    }

    /**
     * Creates a new individual record and returns the ID
     */
    private Long createNewIndividuel(String numeroMembre, Long userId) {
        return jdbcClient.sql(INSERT_NEW_INDIVIDUEL_QUERY + " RETURNING individuel_id")
                .params(Map.of(
                        "numeroMembre", numeroMembre,
                        "userId", userId
                ))
                .query(Long.class)
                .single();
    }

    /**
     * Retrieves the last credit application for a member
     */
    private DemandeIndividuel getLastCreditApplication(String numeroMembre) {
        return jdbcClient.sql(GET_LAST_DEMANDE_INDIDIVIDUEL_BY_NUMBERO_MEMBRE_QUERY)
                .param("numeroMembre", numeroMembre)
                .query(DemandeIndividuel.class)
                .single();
    }

    /**
     * Creates a new credit record
     */
    private void createNewCredit(String numeroMembre, Long userId, Long individuelId,
                                 DemandeIndividuel lastDemandeCredit) {
        try {
            String referenceCredit = generateCreditReference(numeroMembre);

            Map<String, Object> creditParams = new HashMap<>();
            creditParams.put("referenceCredit", referenceCredit);
            creditParams.put("typeCredit", lastDemandeCredit.getTipCredito());
            creditParams.put("status", CreditStatus.ENCOURS.name());
            creditParams.put("createAt", LocalDateTime.now());
            creditParams.put("codeMembre", numeroMembre);
            creditParams.put("delegationId", lastDemandeCredit.getDelegation());
            creditParams.put("agenceId", lastDemandeCredit.getAgence());
            creditParams.put("pointventeId", lastDemandeCredit.getPos());
            creditParams.put("individuelId", individuelId);
            creditParams.put("userId", userId);
            //creditParams.put("montantCredit", lastDemandeCredit.getMontant());

            int rowsAffected = jdbcClient.sql(INSERT_START_NEW_CREDIT)
                    .params(creditParams)
                    .update();

            if (rowsAffected == 0) {
                throw new ApiException("Failed to create credit record");
            }

            log.info("Successfully created credit with reference: {} for member: {}",
                    referenceCredit, numeroMembre);

        } catch (DataAccessException e) {
            log.error("Database error while creating credit for member: {}, error: {}",
                    numeroMembre, e.getMessage(), e);
            throw new ApiException("Database error occurred while creating credit: " + e.getMessage());
        } catch (Exception e) {
            log.error("Unexpected error while creating credit for member: {}, error: {}",
                    numeroMembre, e.getMessage(), e);
            throw new ApiException("An unexpected error occurred while creating credit");
        }
    }

    /**
     * Generates a unique credit reference
     */
    private String generateCreditReference(String numeroMembre) {
        return String.format("CR-%s-%d", numeroMembre, System.currentTimeMillis());
    }

    /**
     * Credit status enum for better type safety
     */
    public enum CreditStatus {
        ENCOURS, APPROUVE, REJETE, COMPLETE
    }

    private Integer countNombreIndividuelQuery(String numeroMembre){
        return jdbcClient.sql(COUNT_NUMBER_OF_INDIVIDUEL_BY_NUMERO_MEMBRE).param("numeroMembre",numeroMembre).query(Integer.class).single();
    }

    @Override
    public List<CreditDto> getListCreditAttente(Long agenceId) {
        try {
            return jdbcClient.sql(GET_LAST_CREDIT_QUERY)
                    .param("agenceId", agenceId)
                    .query(CreditDto.class)
                    .list();
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public InstanceCreditInd getInstanceCredit(String referenceCredit) {
        try {
            return jdbcClient.sql(GET_INSTANCE_CREDIT_QUERY).param("referenceCredit",referenceCredit).query(InstanceCreditInd.class).single();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No Credit Found");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public List<ProductInd> getListProductByRef(String referenceCredit) {
        try {
            return jdbcClient.sql(SELECT_ALL_PRODUCT_BY_REF_QUERY).param("referenceCredit",referenceCredit).query(ProductInd.class).list();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No Credit Found");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public List<ChargeInd> getListChargeByRef(String referenceCredit) {
        try {
            return jdbcClient.sql(SELECT_ALL_CHARGE_BY_REF_QUERY).param("referenceCredit",referenceCredit).query(ChargeInd.class).list();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No Credit Found");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public List<Garantiepersonnecaution> getListGarantiePersonneCautionByRef(String referenceCredit) {
        try {
            return jdbcClient.sql(SELECT_ALL_GARANTIE_PERSONNE_CAUTION_BY_REF_QUERY).param("referenceCredit",referenceCredit).query(Garantiepersonnecaution.class).list();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No Credit Found");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public void addNoteProfile(String referenceCredit, NoteProfile noteProfile) {
        try {
            LocalDateTime now = LocalDateTime.now();
            jdbcClient.sql(ADD_NOTE_PROFILE_QUERY)
                    .param("referenceCredit", referenceCredit)
                    .param("note", noteProfile.getNote())
                    .param("motif", noteProfile.getMotif())
                    .param("createdAt", now)
                    .param("statusNote", "ENCOURS")
                    .param("userId", noteProfile.getUserId())
                    .update();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No Credit Found");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public void addNoteAnalyse(String referenceCredit, NoteAnalyse noteAnalyse) {
        try {
            LocalDateTime now = LocalDateTime.now();
            jdbcClient.sql(ADD_NOTE_ANALYSE_QUERY)
                    .param("referenceCredit", referenceCredit)
                    .param("note", noteAnalyse.getNote())
                    .param("motif", noteAnalyse.getMotif())
                    .param("createdAt", now)
                    .param("statusNote", "ENCOURS")
                    .param("userId", noteAnalyse.getUserId())
                    .update();

        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No Credit Found");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public void addNoteGarantie(String referenceCredit, NoteGarantie noteGarantie) {
        try {
            LocalDateTime now = LocalDateTime.now();
            jdbcClient.sql(ADD_NOTE_GARANTIE_QUERY)
                    .param("referenceCredit", referenceCredit)
                    .param("note", noteGarantie.getNote())
                    .param("motif", noteGarantie.getMotif())
                    .param("createdAt", now)
                    .param("statusNote", "ENCOURS")
                    .param("userId", noteGarantie.getUserId())
                    .update();
        } catch (EmptyResultDataAccessException exception) {
            log.error(exception.getMessage());
            throw new ApiException("No Credit Found");
        } catch (Exception e) {
            log.error(e.getMessage());
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public NoteProfile getLastNoteProfile(String referenceCredit) {
        try {
            return jdbcClient.sql(GET_LAST_NOTE_PROFILE_QUERY)
                    .param("referenceCredit", referenceCredit)
                    .query(NoteProfile.class)
                    .single();
        } catch (EmptyResultDataAccessException exception) {
            log.error("No credit found for reference: {}", referenceCredit);
            // Return empty NoteProfile instead of null
            return new NoteProfile();
        } catch (Exception e) {
            log.error("Error getting note profile: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }
    @Override
    public NoteAnalyse getLastNoteAnalyse(String referenceCredit) {
        try {
            return jdbcClient.sql(GET_LAST_NOTE_ANALYSE_QUERY)
                    .param("referenceCredit", referenceCredit)
                    .query(NoteAnalyse.class)
                    .single();
        } catch (EmptyResultDataAccessException exception) {
            log.error("No credit analysis found for reference: {}", referenceCredit);
            return new NoteAnalyse(); // Return empty object
        } catch (Exception e) {
            log.error("Error getting note analyse: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public NoteGarantie getLasteGarantie(String referenceCredit) {
        try {
            return jdbcClient.sql(GET_LAST_NOTE_GARANTIE_QUERY)
                    .param("referenceCredit", referenceCredit)
                    .query(NoteGarantie.class)
                    .single();
        } catch (EmptyResultDataAccessException exception) {
            log.error("No credit guarantee found for reference: {}", referenceCredit);
            return new NoteGarantie(); // Return empty object
        } catch (Exception e) {
            log.error("Error getting note garantie: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }
    @Override
    public ResultNote calculate_notes_and_update_credit(BigDecimal threshold, Appreciation appreciation) {
        try {
            return jdbcClient.sql(CALCULATE_NOTES_AND_UDPATE_QUERY)
                    .param("referenceCredit", appreciation.getReferenceCredit())
                    .param("userId", appreciation.getUserId())
                    .param("threshold", threshold)
                    .param("motif", appreciation.getMotif())
                    .param("montantSuggere", appreciation.getMontantSuggere())
                    .param("montantDemande", appreciation.getMontantDemande())
                    .query(ResultNote.class).single();
        } catch (EmptyResultDataAccessException exception) {
            throw new ApiException("No credit guarantee found for reference: {}");
        } catch (Exception e) {
            log.error("Error getting note garantie: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public List<CreditDto> getListCreditByPos(Long pointventeId) {
        try {
            return jdbcClient.sql(SELECT_ALL_CREDIT_QUERY)
                    .param("pointventeId", pointventeId)
                    .query(CreditDto.class)
                    .list();
        } catch (EmptyResultDataAccessException exception) {
            throw new ApiException("No Credit found");
        } catch (Exception e) {
            log.error("Error getting note garantie: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public Integer countNombreCreditAttente(Long pointventeId, Long userId) {
        try {
            Map<String, Object> countParams = new HashMap<>();
            countParams.put("pointventeId", pointventeId);
            countParams.put("userId", userId);
            return jdbcClient.sql(COUNT_NUMBER_OF_DEMANDE_IND_APPROVED)
                    .params(countParams)
                    .query(Integer.class).single();
        } catch (EmptyResultDataAccessException exception) {
            throw new ApiException("No Credit found");
        } catch (Exception e) {
            log.error("Error getting note garantie: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public Appreciation getAppreciation(String referenceCredit) {
        try {
            return jdbcClient.sql(SELECT_APPRECIATION_BY_REFERENCE_CREDIT)
                    .param("referenceCredit", referenceCredit)
                    .query(Appreciation.class).single();
        } catch (EmptyResultDataAccessException exception) {
            throw new ApiException("No Appreciation found");
        } catch (Exception e) {
            log.error("Error getting note Appreciation: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public void updateStateCredit(String referenceCredit) {
        try {
             jdbcClient.sql(UPDATE_STATE_CREDIT_STATUT_QUERY)
                    .param("referenceCredit", referenceCredit)
                    .update();
            jdbcClient.sql(UPDATE_STATE_OCCURENCE_STATUT_QUERY)
                    .param("referenceCredit", referenceCredit)
                    .update();
        } catch (EmptyResultDataAccessException exception) {
            throw new ApiException("No Appreciation found");
        } catch (Exception e) {
            log.error("Error getting note Appreciation: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public CreditDto getNewCreditByReference(String referenceCredit) {
        try {
            return jdbcClient.sql(SELECT_CREDIT_INFO_BY_REFERENCE_CREDIT)
                    .param("referenceCredit", referenceCredit)
                    .query(CreditDto.class).single();
        } catch (EmptyResultDataAccessException exception) {
            throw new ApiException("No Credit found");
        } catch (Exception e) {
            log.error("Error getting note garantie: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public CreditDto getCreditByReference(String referenceCredit) {
        try {
            return jdbcClient.sql(SELECT_CREDIT_BY_REFERENCE_CREDIT)
                    .param("referenceCredit", referenceCredit)
                    .query(CreditDto.class).single();
        } catch (EmptyResultDataAccessException exception) {
            throw new ApiException("No Credit found");
        } catch (Exception e) {
            log.error("Error getting note garantie: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }

    @Override
    public List<DemandeCredit> listDemandeAnalyseCreditByUserId() {
        try {
            return jdbcTemplate.query(
                    DemandeIndQuery.SELECT_DEMANDE_CREDIT_BY_USER_ID_QUERY,
                    (rs, rowNum) -> {
                        // Mapper les résultats vers DemandeCredit
                        DemandeCredit demande = new DemandeCredit();
                        // ... mapping des champs
                        return demande;
                    }
            );
        } catch (EmptyResultDataAccessException exception) {
            throw new ApiException("No Credit found");
        } catch (Exception e) {
            log.error("Error getting demande credit: {}", e.getMessage(), e);
            throw new ApiException("An error occurred please try again");
        }
    }

    /**
     * Ajoute une nouvelle demande individuelle avec ses garanties
     * Utilise la procédure stockée insert_demande_with_garanties V80 (55 paramètres)
     *
     * @param demandeIndividuel La demande à créer (contient les garanties)
     * @return DemandeResponse avec l'ID de la demande créée
     */
    @Override
    public DemandeResponse addNewDemandeIndWithGaranties(DemandeIndividuel demandeIndividuel) {
        log.info("Création d'une nouvelle demande pour: {} {} ({}), Nature: {}, Email: {}",
                demandeIndividuel.getPrenom(),
                demandeIndividuel.getNom(),
                demandeIndividuel.getNumeroMembre(),
                demandeIndividuel.getNatureClient(),
                demandeIndividuel.getEmail());

        Connection connection = null;
        PreparedStatement stmt = null;
        ResultSet rs = null;

        boolean isFonctionnaire = CreditFonctionnaireValidator.isFonctionnaire(demandeIndividuel)
                && demandeIndividuel.getDemandeFonctionnaire() != null;
        boolean isGroupe = io.digiservices.ecreditservice.validation.CreditGroupeValidator.isGroupe(demandeIndividuel)
                && demandeIndividuel.getDemandeGroupe() != null;

        try {
            connection = jdbcTemplate.getDataSource().getConnection();

            if (isFonctionnaire || isGroupe) {
                // Demande + extension (fonctionnaire ou groupe) dans la même transaction
                connection.setAutoCommit(false);
            }

            // Récupération des garanties depuis l'objet demande
            List<GarantiePropose> garanties = demandeIndividuel.getGaranties();

            // Création du tableau de garanties PostgreSQL
            Array garantiesArray = createGarantiesArray(connection, garanties);

            // Préparation de l'appel à la procédure stockée V94 (57 paramètres)
            stmt = connection.prepareStatement(DemandeIndQuery.CALL_INSERT_DEMANDE_WITH_GARANTIES_PROC_V5);

            // ===== Paramètres 1-4: Informations de base =====
            stmt.setString(1, demandeIndividuel.getNom());
            stmt.setString(2, demandeIndividuel.getPrenom());
            stmt.setString(3, demandeIndividuel.getTelephone());
            stmt.setString(4, demandeIndividuel.getNumeroMembre());

            // ===== Paramètres 5-7: Localisation =====
            setIntOrNull(stmt, 5, demandeIndividuel.getDelegation());
            setIntOrNull(stmt, 6, demandeIndividuel.getAgence());
            setIntOrNull(stmt, 7, demandeIndividuel.getPos());

            // ===== Paramètres 8-9: Pièce d'identité =====
            // Champs sous contrainte CHECK : une chaine vide (demande groupe, champs sans
            // objet) violerait la contrainte alors que NULL passe -> normalisation vide->NULL
            setStringOrNull(stmt, 8, demandeIndividuel.getTypePiece());
            stmt.setString(9, demandeIndividuel.getNumId());

            // ===== Paramètres 10-18: Informations personnelles =====
            if (demandeIndividuel.getDateNaissance() != null) {
                stmt.setDate(10, Date.valueOf(demandeIndividuel.getDateNaissance()));
            } else {
                stmt.setNull(10, Types.DATE);
            }
            stmt.setString(11, demandeIndividuel.getLieuxNaissance());
            setStringOrNull(stmt, 12, demandeIndividuel.getGenre());
            setStringOrNull(stmt, 13, demandeIndividuel.getSituationMatrimoniale());
            setIntOrZero(stmt, 14, demandeIndividuel.getNombrePersonneEnCharge());
            setIntOrZero(stmt, 15, demandeIndividuel.getNombrePersonneScolarise());
            stmt.setString(16, demandeIndividuel.getAddresseDomicileContact());
            setStringOrNull(stmt, 17, demandeIndividuel.getTypePropriete());
            setIntOrZero(stmt, 18, demandeIndividuel.getNombreAnneeHabitation());

            // ===== Paramètres 19-26: Activité =====
            stmt.setString(19, demandeIndividuel.getTypeActivite());
            stmt.setString(20, demandeIndividuel.getSousActivite());
            stmt.setString(21, demandeIndividuel.getSousSousActivite());
            stmt.setString(22, demandeIndividuel.getDescriptionActivite());
            setIntOrZero(stmt, 23, demandeIndividuel.getNombreAnneeActivite());
            stmt.setString(24, demandeIndividuel.getAdresseLieuActivite());
            stmt.setString(25, demandeIndividuel.getAutreActivite());
            stmt.setString(26, demandeIndividuel.getLieuActivite());

            // ===== Paramètres 27-35: Modalités de crédit =====
            stmt.setBigDecimal(27, demandeIndividuel.getMontantDemande());
            setIntOrZero(stmt, 28, demandeIndividuel.getDureeDemande());
            stmt.setString(29, demandeIndividuel.getPeriodiciteRemboursement());
            stmt.setBigDecimal(30, demandeIndividuel.getTauxInteret());
            setIntOrZero(stmt, 31, demandeIndividuel.getPeriodeDiffere());
            setIntOrZero(stmt, 32, demandeIndividuel.getNombreEcheance());
            stmt.setBigDecimal(33, demandeIndividuel.getEcheance());
            stmt.setString(34, demandeIndividuel.getObjectCredit());
            stmt.setString(35, demandeIndividuel.getDetailObjectCredit());

            // ===== Paramètres 36-42: Système =====
            stmt.setString(36, demandeIndividuel.getStatutCredit());
            setIntOrOne(stmt, 37, demandeIndividuel.getRangCredit());
            setIntOrNull(stmt, 38, demandeIndividuel.getTipCredito());
            stmt.setString(39, demandeIndividuel.getCodUsuarios());
            stmt.setString(40, defaultIfNull(demandeIndividuel.getStatutDemande(), "EN_ATTENTE"));
            stmt.setString(41, defaultIfNull(demandeIndividuel.getValidationState(), "NOUVEAU"));
            stmt.setString(42, demandeIndividuel.getCurrentActivite());

            // ===== Paramètres 43-44: Nature client =====
            stmt.setString(43, defaultIfNull(demandeIndividuel.getNatureClient(), "Demande credit Pour Particulier"));
            stmt.setString(44, demandeIndividuel.getNomPersonneMorale());

            // ===== Paramètres 45-52: Nouveaux champs V79 =====
            stmt.setString(45, demandeIndividuel.getSernom());
            stmt.setString(46, demandeIndividuel.getCategorie());
            stmt.setString(47, demandeIndividuel.getNomPere());
            stmt.setString(48, demandeIndividuel.getNomMere());
            stmt.setString(49, demandeIndividuel.getNomConjoint());
            stmt.setString(50, demandeIndividuel.getNatureActivite());
            stmt.setString(51, demandeIndividuel.getPrefecture());
            stmt.setString(52, demandeIndividuel.getSousPrefecture());

            // ===== Paramètres 53-54: Nouveaux champs V80 =====
            stmt.setString(53, demandeIndividuel.getEmail());
            stmt.setString(54, demandeIndividuel.getSigle());

            // ===== Paramètres 55-56: Nouveaux champs V94 =====
            stmt.setString(55, demandeIndividuel.getProfession());
            stmt.setString(56, demandeIndividuel.getSecteurActivite());

            // ===== Paramètre 57: Garanties =====
            stmt.setArray(57, garantiesArray);

            // Exécution
            rs = stmt.executeQuery();

            if (rs.next()) {
                Long demandeId = rs.getLong("demande_id");
                String message = rs.getString("message");
                Boolean success = rs.getBoolean("success");

                log.info("Résultat création demande - ID: {}, Success: {}, Message: {}",
                        demandeId, success, message);

                // V147 : la date d'octroi prévue n'est pas un paramètre de la fonction stockée (57 params)
                if (Boolean.TRUE.equals(success) && demandeId != null && demandeId > 0
                        && demandeIndividuel.getDateOctroiPrevue() != null) {
                    try (PreparedStatement ps = connection.prepareStatement(
                            "UPDATE demandeindividuel SET date_octroi_prevue = ? WHERE demandeindividuel_id = ?")) {
                        ps.setDate(1, Date.valueOf(demandeIndividuel.getDateOctroiPrevue()));
                        ps.setLong(2, demandeId);
                        ps.executeUpdate();
                    }
                }

                if (isFonctionnaire || isGroupe) {
                    if (Boolean.TRUE.equals(success) && demandeId != null && demandeId > 0) {
                        if (isFonctionnaire) {
                            insertDemandeFonctionnaire(connection, demandeId,
                                    demandeIndividuel.getDemandeFonctionnaire());
                        }
                        if (isGroupe) {
                            insertDemandeGroupe(connection, demandeId, demandeIndividuel);
                        }
                        connection.commit();
                    } else {
                        connection.rollback();
                    }
                }

                return DemandeResponse.builder()
                        .demandeId(demandeId)
                        .message(message)
                        .success(success)
                        .build();
            }

            rollbackQuietly(connection);
            return DemandeResponse.error("Aucun résultat retourné par la procédure");

        } catch (SQLException | RuntimeException e) {
            // RuntimeException (ex. NPE sur un champ groupe manquant) : sans ce rollback explicite, la
            // restauration de l'autocommit pouvait valider une demande sans son extension groupe
            rollbackQuietly(connection);
            log.error("Erreur lors de la création de la demande: {}", e.getMessage(), e);
            return DemandeResponse.error("Erreur base de données : " + e.getMessage());
        } finally {
            closeQuietly(rs);
            closeQuietly(stmt);
            restoreAutoCommitQuietly(connection);
            closeQuietly(connection);
        }
    }

    @Override
    public java.util.Optional<DemandeIndividuel> findDemandeEnCours(String numeroMembre) {
        return jdbcClient.sql(DemandeIndQuery.SELECT_DEMANDE_EN_COURS_BY_MEMBRE)
                .param("numeroMembre", numeroMembre)
                .query((rs, rowNum) -> {
                    DemandeIndividuel d = new DemandeIndividuel();
                    d.setDemandeIndividuelId(rs.getLong("demandeindividuel_id"));
                    d.setNom(rs.getString("nom"));
                    d.setPrenom(rs.getString("prenom"));
                    d.setMontantDemande(rs.getBigDecimal("montant_demande"));
                    d.setValidationState(rs.getString("validation_state"));
                    d.setStatutDemande(rs.getString("statut_demande"));
                    d.setCreatedAt(rs.getTimestamp("createdat") != null
                            ? rs.getTimestamp("createdat").toLocalDateTime() : null);
                    return d;
                })
                .optional();
    }

    @Override
    public String getNatureClient(Long demandeindividuelId) {
        return jdbcClient.sql(DemandeIndQuery.SELECT_NATURE_CLIENT_BY_ID)
                .param("demandeindividuelId", demandeindividuelId)
                .query(String.class)
                .optional()
                .orElse(null);
    }

    @Override
    public void transformerEnFonctionnaire(Long demandeindividuelId, DemandeFonctionnaire ext) {
        jdbcClient.sql(DemandeIndQuery.UPDATE_TRANSFORMER_NATURE_FONCTIONNAIRE)
                .param("demandeindividuelId", demandeindividuelId)
                .update();
        jdbcClient.sql(DemandeIndQuery.CALL_UPSERT_DEMANDE_FONCTIONNAIRE_NAMED)
                .param("demandeindividuelId", demandeindividuelId)
                .param("serviceEmployeur", ext.getServiceEmployeur())
                .param("departementMinistere", ext.getDepartementMinistere())
                .param("ancienneteAnnees", ext.getAncienneteAnnees())
                .param("typeContrat", ext.getTypeContrat())
                .param("matricule", ext.getMatricule())
                .param("salaireNetMensuel", ext.getSalaireNetMensuel())
                .param("autresRevenus", ext.getAutresRevenus() != null ? ext.getAutresRevenus() : BigDecimal.ZERO)
                .param("nombreEpouses", ext.getNombreEpouses() != null ? ext.getNombreEpouses() : 0)
                .param("domiciliationSalaire", Boolean.TRUE.equals(ext.getDomiciliationSalaire()))
                .query(Long.class)
                .single();
    }

    /**
     * Insère l'extension groupe solidaire + les membres sur la même connexion,
     * dans la transaction de la demande. Le numéro de demande incrémental
     * (GRP-AAAA-NNNNN) est tiré de la séquence dédiée.
     */
    private void insertDemandeGroupe(Connection connection, Long demandeId,
                                     DemandeIndividuel demande) throws SQLException {
        io.digiservices.ecreditservice.dto.DemandeGroupe groupe = demande.getDemandeGroupe();

        String numeroDemande;
        try (PreparedStatement ps = connection.prepareStatement(DemandeIndQuery.NEXT_NUMERO_DEMANDE_GROUPE_SQL);
             ResultSet seq = ps.executeQuery()) {
            seq.next();
            numeroDemande = seq.getString(1);
        }

        try (PreparedStatement ps = connection.prepareStatement(DemandeIndQuery.INSERT_DEMANDE_GROUPE_SQL)) {
            ps.setLong(1, demandeId);
            ps.setString(2, groupe.getTypeGroupe());
            ps.setString(3, groupe.getNomGroupe());
            if (groupe.getDateAdhesion() != null) {
                ps.setDate(4, Date.valueOf(groupe.getDateAdhesion()));
            } else {
                ps.setNull(4, Types.DATE);
            }
            ps.setString(5, groupe.getDistrictQuartier());
            ps.setString(6, groupe.getSecteur());
            ps.setString(7, groupe.getMandataire1());
            ps.setString(8, groupe.getContactMandataire1());
            ps.setString(9, groupe.getMandataire2());
            ps.setString(10, groupe.getContactMandataire2());
            ps.setInt(11, groupe.getNombreMembres());
            ps.setString(12, numeroDemande);
            ps.executeUpdate();
        }

        try (PreparedStatement ps = connection.prepareStatement(DemandeIndQuery.INSERT_MEMBRE_GROUPE_SQL)) {
            for (io.digiservices.ecreditservice.dto.MembreGroupe membre : demande.getMembresGroupe()) {
                ps.setLong(1, demandeId);
                ps.setString(2, membre.getNumeroMembre());
                ps.setString(3, membre.getNomPrenom());
                ps.setBigDecimal(4, membre.getMontantPercevoir());
                ps.setBigDecimal(5, membre.getMontantSollicite());
                ps.setBigDecimal(6, membre.getMontantBasePe());
                ps.setBigDecimal(7, membre.getVersementMensuelPe());
                ps.setBigDecimal(8, membre.getSalaireNetMensuel());
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    /**
     * Insère (ou met à jour en correction accueil) l'extension fonctionnaire
     * sur la même connexion, dans la transaction en cours.
     */
    private void insertDemandeFonctionnaire(Connection connection, Long demandeId,
                                            DemandeFonctionnaire ext) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement(
                DemandeIndQuery.CALL_INSERT_DEMANDE_FONCTIONNAIRE_FUNC)) {
            ps.setLong(1, demandeId);
            ps.setString(2, ext.getServiceEmployeur());
            ps.setString(3, ext.getDepartementMinistere());
            setIntOrNull(ps, 4, ext.getAncienneteAnnees());
            ps.setString(5, ext.getTypeContrat());
            ps.setString(6, ext.getMatricule());
            ps.setBigDecimal(7, ext.getSalaireNetMensuel());
            ps.setBigDecimal(8, ext.getAutresRevenus() != null ? ext.getAutresRevenus() : BigDecimal.ZERO);
            setIntOrZero(ps, 9, ext.getNombreEpouses());
            ps.setBoolean(10, Boolean.TRUE.equals(ext.getDomiciliationSalaire()));
            try (ResultSet result = ps.executeQuery()) {
                result.next();
            }
        }
    }

    private void rollbackQuietly(Connection connection) {
        try {
            if (connection != null && !connection.getAutoCommit()) {
                connection.rollback();
            }
        } catch (SQLException e) {
            log.error("Erreur lors du rollback: {}", e.getMessage());
        }
    }

    private void restoreAutoCommitQuietly(Connection connection) {
        try {
            if (connection != null && !connection.getAutoCommit()) {
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            log.error("Erreur lors de la restauration de l'auto-commit: {}", e.getMessage());
        }
    }



    /** Binde une chaine en la normalisant : vide/blanche -> NULL (contraintes CHECK). */
    private void setStringOrNull(PreparedStatement stmt, int index, String value) throws SQLException {
        if (value == null || value.trim().isEmpty()) {
            stmt.setNull(index, Types.VARCHAR);
        } else {
            stmt.setString(index, value);
        }
    }

    private void setIntOrNull(PreparedStatement stmt, int index, Integer value) throws SQLException {
        if (value != null) {
            stmt.setInt(index, value);
        } else {
            stmt.setNull(index, Types.INTEGER);
        }
    }

    private void setIntOrZero(PreparedStatement stmt, int index, Integer value) throws SQLException {
        stmt.setInt(index, value != null ? value : 0);
    }

    private void setIntOrOne(PreparedStatement stmt, int index, Integer value) throws SQLException {
        stmt.setInt(index, value != null ? value : 1);
    }

    private String defaultIfNull(String value, String defaultValue) {
        return value != null ? value : defaultValue;
    }

    /**
     * Crée un tableau PostgreSQL de type garantie_input[]
     */
    private Array createGarantiesArray(Connection connection, List<GarantiePropose> garanties)
            throws SQLException {
        if (garanties == null || garanties.isEmpty()) {
            return connection.createArrayOf("garantie_input", new Object[0]);
        }

        StringBuilder arrayLiteral = new StringBuilder("ARRAY[");
        for (int i = 0; i < garanties.size(); i++) {
            GarantiePropose g = garanties.get(i);
            if (i > 0) arrayLiteral.append(",");
            arrayLiteral.append("ROW(")
                    .append("'").append(escapeSql(g.getTypeGarantie())).append("',")
                    .append("'").append(escapeSql(g.getDescriptionGarantie())).append("',")
                    .append(g.getValeurGarantie() != null ? g.getValeurGarantie() : 0)
                    .append(")::garantie_input");
        }
        arrayLiteral.append("]::garantie_input[]");

        try (PreparedStatement ps = connection.prepareStatement("SELECT " + arrayLiteral)) {
            ResultSet rs = ps.executeQuery();
            if (rs.next()) {
                return rs.getArray(1);
            }
        }

        return connection.createArrayOf("garantie_input", new Object[0]);
    }


    private String escapeString(String value) {
        if (value == null) return "";
        return "\"" + value.replace("\"", "\\\"") + "\"";
    }

    private String escapeSql(String value) {
        if (value == null) return "";
        return value.replace("'", "''");
    }

    private void closeQuietly(AutoCloseable resource) {
        if (resource != null) {
            try {
                resource.close();
            } catch (Exception e) {
                log.warn("Erreur lors de la fermeture de la ressource: {}", e.getMessage());
            }
        }
    }


    /**
     * Ferme les ressources JDBC de manière sécurisée
     */
    private void closeResources(ResultSet resultSet, PreparedStatement statement, Connection connection) {
        try {
            if (resultSet != null) resultSet.close();
            if (statement != null) statement.close();
            if (connection != null) connection.close();
        } catch (SQLException e) {
            log.error("Erreur lors de la fermeture des ressources: {}", e.getMessage());
        }
    }



    /** Complète l'extension groupe + les membres pour une demande de nature Groupe Solidaire. */
    @Override
    public void completerGroupe(DemandeIndividuel demande) {
        if (demande == null || demande.getDemandeIndividuelId() == null
                || !io.digiservices.ecreditservice.validation.CreditGroupeValidator.isGroupe(demande)) {
            return;
        }
        try {
            demande.setDemandeGroupe(jdbcClient.sql(DemandeIndQuery.SELECT_DEMANDE_GROUPE_BY_DEMANDE)
                    .param("demandeId", demande.getDemandeIndividuelId())
                    .query(io.digiservices.ecreditservice.dto.DemandeGroupe.class)
                    .optional().orElse(null));
            demande.setMembresGroupe(jdbcClient.sql(DemandeIndQuery.SELECT_MEMBRES_GROUPE_BY_DEMANDE)
                    .param("demandeId", demande.getDemandeIndividuelId())
                    .query(io.digiservices.ecreditservice.dto.MembreGroupe.class)
                    .list());
        } catch (Exception e) {
            log.warn("Extension groupe non chargée pour la demande {}: {}",
                    demande.getDemandeIndividuelId(), e.getMessage());
        }
    }

    /** Complète l'agent de crédit affecté (id + nom) — la fonction pg du détail ne le porte pas. */
    @Override
    public void completerAgentAffecte(DemandeIndividuel demande) {
        if (demande == null || demande.getDemandeIndividuelId() == null) return;
        try {
            jdbcClient.sql(DemandeIndQuery.SELECT_AGENT_AFFECTE_BY_DEMANDE)
                    .param("demandeId", demande.getDemandeIndividuelId())
                    .query((rs, n) -> {
                        long agent = rs.getLong("agentCreditAffecte");
                        demande.setAgentCreditAffecte(rs.wasNull() ? null : agent);
                        demande.setAgentAffecteNom(rs.getString("agentAffecteNom"));
                        return 1;
                    }).optional();
        } catch (Exception e) {
            log.warn("Agent affecté non résolu pour la demande {}: {}", demande.getDemandeIndividuelId(), e.getMessage());
        }
    }

    @Override
    public DemandeIndividuel getDemandeWithGaranties(Long demandeId) {
        try {
            // Utiliser la constante de la classe DemandeIndQuery
            DemandeIndividuel demande = jdbcTemplate.queryForObject(
                    DemandeIndQuery.CALL_GET_DEMANDE_WITH_GARANTIES_FUNC,
                    new Object[]{demandeId},
                    (rs, rowNum) -> {
                        String demandeJson = rs.getString("demande_data");
                        String garantiesJson = rs.getString("garanties_data");

                        return parseDemandeFromJson(demandeJson, garantiesJson);
                    }
            );
            attachDemandeFonctionnaire(demande);
            return demande;
        } catch (EmptyResultDataAccessException e) {
            log.error("Demande non trouvée avec l'ID: {}", demandeId);
            throw new ApiException("Demande non trouvée");
        } catch (Exception e) {
            log.error("Erreur lors de la récupération de la demande: {}", e.getMessage(), e);
            throw new ApiException("Erreur lors de la récupération de la demande");
        }
    }

    @Override
    public List<DemandeIndividuel> getAllDemandesWithGaranties(Long agenceId, Long pointVenteId, Long userId) {
        return getAllDemandesWithGaranties(agenceId, pointVenteId, userId, "TOUS");
    }

    @Override
    public List<DemandeIndividuel> getAllDemandesWithGaranties(Long agenceId, Long pointVenteId, Long userId, String scope) {
        try {
            List<DemandeIndividuel> demandes = jdbcTemplate.query(
                    DemandeIndQuery.CALL_GET_ALL_DEMANDES_WITH_GARANTIES_SCOPE_FUNC,
                    new Object[]{agenceId, pointVenteId, userId, scope == null ? "TOUS" : scope},
                    (rs, rowNum) -> {
                        String demandeJson = rs.getString("demande_data");
                        String garantiesJson = rs.getString("garanties_data");

                        return parseDemandeFromJson(demandeJson, garantiesJson);
                    }
            );
            nommerLesAgentsAffectes(demandes);
            return demandes;
        } catch (EmptyResultDataAccessException e) {
            log.info("Aucune demande trouvée pour agence: {}, point de vente: {}", agenceId, pointVenteId);
            return new ArrayList<>();
        } catch (Exception e) {
            log.error("Erreur lors de la récupération des demandes: {}", e.getMessage(), e);
            throw new ApiException("Erreur lors de la récupération des demandes");
        }
    }
    /**
     * Pose le nom de l'agent de credit sur les seuls dossiers reellement affectes
     * (agent_credit_affecte renseigne) : une lecture pour toute la liste, pas une par dossier.
     * Un dossier non affecte garde un nom nul et la liste n'affiche rien.
     */
    private void nommerLesAgentsAffectes(List<DemandeIndividuel> demandes) {
        List<Long> ids = demandes.stream().map(DemandeIndividuel::getAgentCreditAffecte)
                .filter(java.util.Objects::nonNull).distinct().toList();
        if (ids.isEmpty()) {
            return;
        }
        Map<Long, String> noms = new java.util.HashMap<>();
        jdbcClient.sql("SELECT user_id, NULLIF(TRIM(CONCAT(first_name, ' ', last_name)), '') AS nom "
                        + "FROM users WHERE user_id IN (:ids)")
                .param("ids", ids)
                .query((rs, n) -> {
                    noms.put(((Number) rs.getObject("user_id")).longValue(), rs.getString("nom"));
                    return 0;
                })
                .list();
        demandes.forEach(d -> {
            if (d.getAgentCreditAffecte() != null) {
                d.setAgentAffecteNom(noms.get(d.getAgentCreditAffecte()));
            }
        });
    }

    /**
     * Charge l'extension fonctionnaire (V120) sur une demande de nature Fonctionnaire.
     */
    private void attachDemandeFonctionnaire(DemandeIndividuel demande) {
        if (demande == null || demande.getDemandeIndividuelId() == null
                || !CreditFonctionnaireValidator.isFonctionnaire(demande)) {
            return;
        }
        demande.setDemandeFonctionnaire(
                jdbcClient.sql(SELECT_DEMANDE_FONCTIONNAIRE_BY_DEMANDE_ID)
                        .param("demandeindividuelId", demande.getDemandeIndividuelId())
                        .query((rs, rowNum) -> mapDemandeFonctionnaire(rs))
                        .optional()
                        .orElse(null));
    }

    private DemandeFonctionnaire mapDemandeFonctionnaire(ResultSet rs) throws SQLException {
        BigDecimal salaire = rs.getBigDecimal("salaire_net_mensuel");
        return DemandeFonctionnaire.builder()
                .demandeFonctionnaireId(rs.getLong("demande_fonctionnaire_id"))
                .demandeindividuelId(rs.getLong("demandeindividuel_id"))
                .serviceEmployeur(rs.getString("service_employeur"))
                .departementMinistere(rs.getString("departement_ministere"))
                .ancienneteAnnees((Integer) rs.getObject("anciennete_annees"))
                .typeContrat(rs.getString("type_contrat"))
                .matricule(rs.getString("matricule"))
                .salaireNetMensuel(salaire)
                .autresRevenus(rs.getBigDecimal("autres_revenus"))
                .nombreEpouses((Integer) rs.getObject("nombre_epouses"))
                .domiciliationSalaire(rs.getBoolean("domiciliation_salaire"))
                .quotiteCessible(salaire != null ? CreditFonctionnaireValidator.quotiteCessible(salaire) : null)
                .createdAt(rs.getTimestamp("created_at") != null ? rs.getTimestamp("created_at").toLocalDateTime() : null)
                .updatedAt(rs.getTimestamp("updated_at") != null ? rs.getTimestamp("updated_at").toLocalDateTime() : null)
                .build();
    }

    @Override
    public boolean checkDemandeExists(Long demandeindividuelId) {
        return jdbcClient.sql(CHECK_DEMANDE_EXIST)
                .param("demandeindividuelId", demandeindividuelId)
                .query(Boolean.class)
                .single();
    }

    @Override
    public List<DelegationCreditDto> listCreditParDelegation() {
        log.info("Fetching credits grouped by delegation");

        List<DemandeIndividuel> allDemandes = jdbcClient.sql(DemandeIndQuery.LIST_CREDIT_PAR_DELEGATION)
                .query((rs, rowNum) -> {
                    DemandeIndividuel demande = new DemandeIndividuel();
                    demande.setDemandeIndividuelId(rs.getLong("demandeindividuel_id"));
                    demande.setNom(rs.getString("nom"));
                    demande.setPrenom(rs.getString("prenom"));
                    demande.setTelephone(rs.getString("telephone"));
                    demande.setAge(rs.getInt("age"));
                    demande.setNumeroMembre(rs.getString("numero_membre"));
                    demande.setDelegation(rs.getInt("delegation"));
                    demande.setAgence(rs.getInt("agence"));
                    demande.setPos(rs.getInt("pos"));

                    Timestamp timestamp = rs.getTimestamp("createdat");
                    if (timestamp != null) {
                        demande.setCreatedAt(timestamp.toLocalDateTime());
                    }

                    demande.setStatutDemande(rs.getString("statut_demande"));
                    demande.setValidationState(rs.getString("validation_state"));
                    demande.setStatutSelection(rs.getString("statut_selection"));
                    demande.setCurrentActivite(rs.getString("current_activite"));
                    demande.setMontantDemande(rs.getBigDecimal("montant_demande"));
                    demande.setDureeDemande(rs.getInt("duree_demande"));
                    demande.setPeriodiciteRemboursement(rs.getString("periodicite_remboursement"));
                    demande.setTauxInteret(rs.getBigDecimal("taux_interet"));
                    demande.setNombreEcheance(rs.getInt("nombre_echeance"));
                    demande.setEcheance(rs.getBigDecimal("echeance"));
                    demande.setDescriptionActivite(rs.getString("description_activite"));
                    demande.setNatureClient(rs.getString("nature_client"));
                    demande.setObjectCredit(rs.getString("object_credit"));
                    demande.setStatutCredit(rs.getString("statut_credit"));
                    demande.setRangCredit(rs.getInt("rang_credit"));

                    // Champs de jointure
                    demande.setDelegationLibele(rs.getString("delegation_libele"));
                    demande.setAgenceLibele(rs.getString("agence_libele"));
                    demande.setPointVenteLibele(rs.getString("point_vente_libele"));

                    return demande;
                })
                .list();

        // Grouper par délégation
        Map<Integer, List<DemandeIndividuel>> groupedByDelegation = allDemandes.stream()
                .filter(d -> d.getDelegation() != null)
                .collect(Collectors.groupingBy(DemandeIndividuel::getDelegation));

        // Construire la liste de DTOs
        return groupedByDelegation.entrySet().stream()
                .map(entry -> {
                    List<DemandeIndividuel> demandes = entry.getValue();
                    String delegationLibele = demandes.isEmpty() ? "Non définie"
                            : (demandes.get(0).getDelegationLibele() != null
                            ? demandes.get(0).getDelegationLibele()
                            : "Non définie");

                    // Calculer le montant total
                    BigDecimal montantTotal = demandes.stream()
                            .map(DemandeIndividuel::getMontantDemande)
                            .filter(Objects::nonNull)
                            .reduce(BigDecimal.ZERO, BigDecimal::add);

                    return DelegationCreditDto.builder()
                            .delegationId(entry.getKey().longValue())
                            .delegationLibele(delegationLibele)
                            .totalDemandes(demandes.size())
                            .montantTotal(montantTotal)
                            .demandes(demandes)
                            .build();
                })
                .sorted(Comparator.comparing(DelegationCreditDto::getDelegationLibele,
                        Comparator.nullsLast(String::compareTo)))
                .collect(Collectors.toList());
    }

    private DemandeIndividuel parseDemandeFromJson(String demandeJson, String garantiesJson) {
        try {
            // Utiliser l'objectMapper injecté qui a JavaTimeModule configuré
            // Créer une copie configurée pour snake_case
            ObjectMapper localMapper = objectMapper.copy();
            localMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);
            // Configurer pour accepter les snake_case
            localMapper.setPropertyNamingStrategy(PropertyNamingStrategies.SNAKE_CASE);

            // Parser manuellement le JSON de la demande car les noms ne correspondent pas exactement
            Map<String, Object> demandeMap = localMapper.readValue(demandeJson, new TypeReference<Map<String, Object>>() {});

            DemandeIndividuel demande = new DemandeIndividuel();

            // Mapper tous les champs manuellement
            demande.setDemandeIndividuelId(getLongValue(demandeMap, "demandeindividuel_id"));
            demande.setNom((String) demandeMap.get("nom"));
            demande.setPrenom((String) demandeMap.get("prenom"));
            demande.setTelephone((String) demandeMap.get("telephone"));
            demande.setAge(getIntegerValue(demandeMap, "age"));
            demande.setNumeroMembre((String) demandeMap.get("numero_membre"));
            demande.setMembreVerifieSaf(getBooleanValue(demandeMap, "membre_verifie_saf"));
            demande.setMembreInconnuSaf(getBooleanValue(demandeMap, "membre_inconnu_saf"));
            demande.setMembreNomSaf((String) demandeMap.get("membre_nom_saf"));
            demande.setDelegation(getIntegerValue(demandeMap, "delegation"));
            demande.setAgence(getIntegerValue(demandeMap, "agence"));
            demande.setPos(getIntegerValue(demandeMap, "pos"));

            // Champs avec underscore
            demande.setTypePiece((String) demandeMap.get("type_piece"));
            demande.setNumId((String) demandeMap.get("numid"));

            // Date de naissance
            if (demandeMap.get("date_naissance") != null) {
                demande.setDateNaissance(LocalDate.parse(demandeMap.get("date_naissance").toString()));
            }

            demande.setLieuxNaissance((String) demandeMap.get("lieux_naissance"));
            demande.setGenre((String) demandeMap.get("genre"));
            demande.setSituationMatrimoniale((String) demandeMap.get("situation_matrimoniale"));
            demande.setNombrePersonneEnCharge(getIntegerValue(demandeMap, "nombre_personne_en_charge"));
            demande.setNombrePersonneScolarise(getIntegerValue(demandeMap, "nombre_personne_scolarise"));
            demande.setAddresseDomicileContact((String) demandeMap.get("addresse_domicile_contact"));
            demande.setTypePropriete((String) demandeMap.get("type_propriete"));
            demande.setNombreAnneeHabitation(getIntegerValue(demandeMap, "nombre_annee_habitation"));

            // Activités
            demande.setTypeActivite((String) demandeMap.get("type_activite"));
            demande.setSousActivite((String) demandeMap.get("sous_activite"));
            demande.setSousSousActivite((String) demandeMap.get("sous_sous_activite"));
            demande.setDescriptionActivite((String) demandeMap.get("description_activite"));
            demande.setNombreAnneeActivite(getIntegerValue(demandeMap, "nombre_annee_activite"));
            demande.setAdresseLieuActivite((String) demandeMap.get("adresse_lieu_activite"));
            demande.setAutreActivite((String) demandeMap.get("autre_activite"));
            demande.setLieuActivite((String) demandeMap.get("lieu_activite"));

            // Circuit accueil (V149) : saisissant et motif de renvoi du DA, pour que le saisissant
            // puisse corriger et rediligenter depuis le détail
            demande.setSaisiePar(getLongValue(demandeMap, "saisie_par"));
            demande.setSaisieParRole((String) demandeMap.get("saisie_par_role"));
            demande.setMotifAnnulationDa((String) demandeMap.get("motif_annulation_da"));

            // Modalités financières
            demande.setMontantDemande(getBigDecimalValue(demandeMap, "montant_demande"));
            demande.setDureeDemande(getIntegerValue(demandeMap, "duree_demande"));
            demande.setPeriodiciteRemboursement((String) demandeMap.get("periodicite_remboursement"));
            demande.setTauxInteret(getBigDecimalValue(demandeMap, "taux_interet"));
            demande.setPeriodeDiffere(getIntegerValue(demandeMap, "periode_differe"));
            if (demandeMap.get("date_octroi_prevue") != null) {
                demande.setDateOctroiPrevue(LocalDate.parse(demandeMap.get("date_octroi_prevue").toString()));
            }
            demande.setNombreEcheance(getIntegerValue(demandeMap, "nombre_echeance"));
            demande.setEcheance(getBigDecimalValue(demandeMap, "echeance"));
            demande.setObjectCredit((String) demandeMap.get("object_credit"));
            demande.setDetailObjectCredit((String) demandeMap.get("detail_object_credit"));
            demande.setStatutCredit((String) demandeMap.get("statut_credit"));
            demande.setRangCredit(getIntegerValue(demandeMap, "rang_credit"));
            // Pre-saisie / renouvellement (V236) : le DA voit d'ou vient le dossier
            demande.setStatutCreditSource((String) demandeMap.get("statut_credit_source"));
            demande.setDemandeOrigineId(getLongValue(demandeMap, "demande_origine_id"));
            demande.setIdentiteDeverrouilleeMotif((String) demandeMap.get("identite_deverrouillee_motif"));
            demande.setCreditSafEnCours(mapOuNull(demandeMap.get("pre_saisie_credit_en_cours")));
            demande.setScoreConfianceSaisie(mapOuNull(demandeMap.get("pre_saisie_score")));

            // Système
            demande.setTipCredito(getIntegerValue(demandeMap, "tip_credito"));
            demande.setCodUsuarios((String) demandeMap.get("cod_usuarios"));
            demande.setStatutDemande((String) demandeMap.get("statut_demande"));
            demande.setValidationState((String) demandeMap.get("validation_state"));
            demande.setAgentCreditAffecte(getLongValue(demandeMap, "agent_credit_affecte"));
            demande.setCurrentActivite((String) demandeMap.get("current_activite"));
            demande.setStatutSelection((String) demandeMap.get("statut_selection"));

            // Nature du client et informations PME
            demande.setNatureClient((String) demandeMap.get("nature_client"));
            demande.setNomPersonneMorale((String) demandeMap.get("nom_personne_morale"));
            demande.setSigle((String) demandeMap.get("sigle"));

            // Informations personnelles supplémentaires
            demande.setSernom((String) demandeMap.get("sernom"));
            demande.setCategorie((String) demandeMap.get("categorie"));
            demande.setNomPere((String) demandeMap.get("nom_pere"));
            demande.setNomMere((String) demandeMap.get("nom_mere"));
            demande.setNomConjoint((String) demandeMap.get("nom_conjoint"));
            demande.setNatureActivite((String) demandeMap.get("nature_activite"));
            demande.setPrefecture((String) demandeMap.get("prefecture"));
            demande.setSousPrefecture((String) demandeMap.get("sous_prefecture"));
            demande.setEmail((String) demandeMap.get("email"));

            // Workflow hierarchique
            demande.setAvisAgentCredit((String) demandeMap.get("avis_agent_credit"));
            demande.setAvisDa((String) demandeMap.get("avis_da"));
            demande.setMotifRejetDa((String) demandeMap.get("motif_rejet_da"));
            demande.setSectionsARevoirDa((String) demandeMap.get("sections_a_revoir_da"));
            demande.setInstructionsAc((String) demandeMap.get("instructions_ac"));
            demande.setValidatedByDa((String) demandeMap.get("validated_by_da"));
            if (demandeMap.get("date_validation_da") != null) {
                demande.setDateValidationDa(LocalDateTime.parse(demandeMap.get("date_validation_da").toString()));
            }
            demande.setAvisDr((String) demandeMap.get("avis_dr"));
            demande.setMotifRejetDr((String) demandeMap.get("motif_rejet_dr"));
            demande.setSectionsARevoirDr((String) demandeMap.get("sections_a_revoir_dr"));
            demande.setInstructionsDa((String) demandeMap.get("instructions_da"));
            demande.setValidatedByDr((String) demandeMap.get("validated_by_dr"));
            if (demandeMap.get("date_validation_dr") != null) {
                demande.setDateValidationDr(LocalDateTime.parse(demandeMap.get("date_validation_dr").toString()));
            }
            demande.setAvisDe((String) demandeMap.get("avis_de"));
            demande.setMotifRejetDe((String) demandeMap.get("motif_rejet_de"));
            demande.setSectionsARevoirDe((String) demandeMap.get("sections_a_revoir_de"));
            demande.setInstructionsDr((String) demandeMap.get("instructions_dr"));
            demande.setValidatedByDe((String) demandeMap.get("validated_by_de"));
            if (demandeMap.get("date_validation_de") != null) {
                demande.setDateValidationDe(LocalDateTime.parse(demandeMap.get("date_validation_de").toString()));
            }
            // DG : motif de rejet + confirmation du rejet par le DE (retour direct chez le DE apres correction)
            demande.setMotifRejetDg((String) demandeMap.get("motif_rejet_dg"));
            demande.setValidatedByDg((String) demandeMap.get("validated_by_dg"));
            if (demandeMap.get("date_rejet_dg") != null) {
                demande.setDateRejetDg(LocalDateTime.parse(demandeMap.get("date_rejet_dg").toString()));
            }
            demande.setInstructionsDe((String) demandeMap.get("instructions_de"));
            demande.setConfirmedByDe((String) demandeMap.get("confirmed_by_de"));
            if (demandeMap.get("date_confirmation_rejet_de") != null) {
                demande.setDateConfirmationRejetDe(LocalDateTime.parse(demandeMap.get("date_confirmation_rejet_de").toString()));
            }

            // Timestamp
            if (demandeMap.get("createdat") != null) {
                String timestampStr = demandeMap.get("createdat").toString();
                demande.setCreatedAt(LocalDateTime.parse(timestampStr));
            }

            // Parser les garanties (elles sont déjà en camelCase)
            // Parser les garanties
            try {
                log.debug("Parsing garanties JSON: {}", garantiesJson);

                if (garantiesJson != null && !garantiesJson.equals("[]") && !garantiesJson.isEmpty()) {
                    // Utiliser l'objectMapper injecté qui a JavaTimeModule configuré
                    ObjectMapper garantieMapper = objectMapper.copy();
                    garantieMapper.configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false);

                    // Parser directement en liste de GarantiePropose
                    JavaType garantieListType = garantieMapper.getTypeFactory()
                            .constructCollectionType(List.class, GarantiePropose.class);

                    List<GarantiePropose> garanties = garantieMapper.readValue(garantiesJson, garantieListType);

                    log.debug("Parsed {} garanties", garanties.size());
                    demande.setGaranties(garanties);
                } else {
                    log.debug("No garanties found");
                    demande.setGaranties(new ArrayList<>());
                }
            } catch (Exception e) {
                log.error("Error parsing garanties: {}", e.getMessage());
                // En cas d'erreur, essayer le mapping manuel
                try {
                    List<Map<String, Object>> garantiesList = localMapper.readValue(
                            garantiesJson,
                            new TypeReference<List<Map<String, Object>>>() {}
                    );

                    List<GarantiePropose> garanties = new ArrayList<>();
                    for (Map<String, Object> map : garantiesList) {
                        GarantiePropose g = new GarantiePropose();
                        g.setGarantieProposeId(getLongValue(map, "garantieProposeId"));
                        g.setTypeGarantie((String) map.get("typeGarantie"));
                        g.setDescriptionGarantie((String) map.get("descriptionGarantie"));
                        g.setValeurGarantie(getBigDecimalValue(map, "valeurGarantie"));
                        g.setValeurEmprunte(getBigDecimalValue(map, "valeurEmprunte"));
                        garanties.add(g);
                    }
                    demande.setGaranties(garanties);
                } catch (Exception ex) {
                    log.error("Failed to parse garanties manually: {}", ex.getMessage());
                    demande.setGaranties(new ArrayList<>());
                }
            }

            return demande;

        } catch (Exception e) {
            log.error("Erreur lors du parsing JSON: {}", e.getMessage(), e);
            throw new ApiException("Erreur lors du traitement des données");
        }
    }

    // Méthodes utilitaires pour gérer les conversions
    /** Booleen nullable du JSON : null reste null, le dossier anterieur au controle ne doit pas passer pour « non verifie ». */
    /** Une colonne jsonb rendue par row_to_json arrive deja en objet ; tout autre contenu est ignore. */
    @SuppressWarnings("unchecked")
    private static Map<String, Object> mapOuNull(Object valeur) {
        return valeur instanceof Map<?, ?> m ? (Map<String, Object>) m : null;
    }

    private Boolean getBooleanValue(Map<String, Object> map, String key) {
        Object v = map.get(key);
        if (v == null) return null;
        if (v instanceof Boolean b) return b;
        return Boolean.valueOf(v.toString());
    }

    private Long getLongValue(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value == null) return null;
        if (value instanceof Number) {
            return ((Number) value).longValue();
        }
        return Long.parseLong(value.toString());
    }

    private Integer getIntegerValue(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value == null) return null;
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        return Integer.parseInt(value.toString());
    }

    private BigDecimal getBigDecimalValue(Map<String, Object> map, String key) {
        Object value = map.get(key);
        if (value == null) return null;
        return new BigDecimal(value.toString());
    }

    @Override
    @Transactional
    public void updateDemandeComplete(DemandeIndividuel demande) {
        try {
            log.info("Mise a jour complete de la demande {}", demande.getDemandeIndividuelId());

            Map<String, Object> params = new HashMap<>();
            params.put("demandeIndividuelId", demande.getDemandeIndividuelId());
            params.put("nom", demande.getNom());
            params.put("prenom", demande.getPrenom());
            params.put("sernom", demande.getSernom());
            params.put("telephone", demande.getTelephone());
            params.put("email", demande.getEmail());
            params.put("numeroMembre", demande.getNumeroMembre());
            params.put("typePiece", demande.getTypePiece());
            params.put("numId", demande.getNumId());
            params.put("dateNaissance", demande.getDateNaissance());
            params.put("lieuxNaissance", demande.getLieuxNaissance());
            params.put("genre", demande.getGenre());
            params.put("situationMatrimoniale", demande.getSituationMatrimoniale());
            params.put("nombrePersonneEnCharge", demande.getNombrePersonneEnCharge());
            params.put("nombrePersonneScolarise", demande.getNombrePersonneScolarise());
            params.put("addresseDomicileContact", demande.getAddresseDomicileContact());
            params.put("typePropriete", demande.getTypePropriete());
            params.put("nombreAnneeHabitation", demande.getNombreAnneeHabitation());
            params.put("typeActivite", demande.getTypeActivite());
            params.put("sousActivite", demande.getSousActivite());
            params.put("sousSousActivite", demande.getSousSousActivite());
            params.put("descriptionActivite", demande.getDescriptionActivite());
            params.put("nombreAnneeActivite", demande.getNombreAnneeActivite());
            params.put("adresseLieuActivite", demande.getAdresseLieuActivite());
            params.put("autreActivite", demande.getAutreActivite());
            params.put("lieuActivite", demande.getLieuActivite());
            params.put("natureActivite", demande.getNatureActivite());
            params.put("currentActivite", demande.getCurrentActivite());
            params.put("profession", demande.getProfession());
            params.put("secteurActivite", demande.getSecteurActivite());
            params.put("montantDemande", demande.getMontantDemande());
            params.put("dureeDemande", demande.getDureeDemande());
            params.put("periodiciteRemboursement", demande.getPeriodiciteRemboursement());
            params.put("tauxInteret", demande.getTauxInteret());
            params.put("periodeDiffere", demande.getPeriodeDiffere());
            params.put("dateOctroiPrevue", demande.getDateOctroiPrevue());
            params.put("nombreEcheance", demande.getNombreEcheance());
            params.put("echeance", demande.getEcheance());
            params.put("objectCredit", demande.getObjectCredit());
            params.put("detailObjectCredit", demande.getDetailObjectCredit());
            params.put("statutCredit", demande.getStatutCredit());
            params.put("rangCredit", demande.getRangCredit());
            params.put("tipCredito", demande.getTipCredito());
            params.put("natureClient", demande.getNatureClient());
            params.put("nomPersonneMorale", demande.getNomPersonneMorale());
            params.put("sigle", demande.getSigle());
            params.put("categorie", demande.getCategorie());
            params.put("nomPere", demande.getNomPere());
            params.put("nomMere", demande.getNomMere());
            params.put("nomConjoint", demande.getNomConjoint());
            params.put("prefecture", demande.getPrefecture());
            params.put("sousPrefecture", demande.getSousPrefecture());

            int updated = jdbcClient.sql(DemandeIndQuery.UPDATE_DEMANDE_IND_COMPLETE)
                    .params(params)
                    .update();

            if (updated == 0) {
                throw new ApiException("Demande non trouvee ou n'est pas en etat de correction (CORRECTION, CORRECTION_DR, CORRECTION_DE)");
            }

            // Remplacer les garanties si fournies
            if (demande.getGaranties() != null && !demande.getGaranties().isEmpty()) {
                jdbcClient.sql(DemandeIndQuery.DELETE_GARANTIES_BY_DEMANDE)
                        .param("demandeIndividuelId", demande.getDemandeIndividuelId())
                        .update();

                for (GarantiePropose garantie : demande.getGaranties()) {
                    jdbcClient.sql(DemandeIndQuery.INSERT_GARANTIE)
                            .param("demandeIndividuelId", demande.getDemandeIndividuelId())
                            .param("typeGarantie", garantie.getTypeGarantie())
                            .param("descriptionGarantie", garantie.getDescriptionGarantie())
                            .param("valeurGarantie", garantie.getValeurGarantie())
                            .param("valeurEmprunte", garantie.getValeurEmprunte())
                            .update();
                }
                log.info("Remplacement de {} garanties pour la demande {}", demande.getGaranties().size(), demande.getDemandeIndividuelId());
            }

            // Mettre a jour l'extension fonctionnaire si la nature est Fonctionnaire (upsert V120)
            if (CreditFonctionnaireValidator.isFonctionnaire(demande) && demande.getDemandeFonctionnaire() != null) {
                DemandeFonctionnaire ext = demande.getDemandeFonctionnaire();
                jdbcClient.sql(DemandeIndQuery.CALL_INSERT_DEMANDE_FONCTIONNAIRE_FUNC)
                        .param(demande.getDemandeIndividuelId())
                        .param(ext.getServiceEmployeur())
                        .param(ext.getDepartementMinistere())
                        .param(ext.getAncienneteAnnees())
                        .param(ext.getTypeContrat())
                        .param(ext.getMatricule())
                        .param(ext.getSalaireNetMensuel())
                        .param(ext.getAutresRevenus() != null ? ext.getAutresRevenus() : BigDecimal.ZERO)
                        .param(ext.getNombreEpouses() != null ? ext.getNombreEpouses() : 0)
                        .param(Boolean.TRUE.equals(ext.getDomiciliationSalaire()))
                        .query(Long.class)
                        .single();
                log.info("Extension fonctionnaire mise a jour pour la demande {}", demande.getDemandeIndividuelId());
            }

            // Mettre a jour l'extension groupe + remplacer les membres (nature Groupe Solidaire, V124)
            if (io.digiservices.ecreditservice.validation.CreditGroupeValidator.isGroupe(demande)
                    && demande.getDemandeGroupe() != null) {
                io.digiservices.ecreditservice.dto.DemandeGroupe groupe = demande.getDemandeGroupe();
                jdbcClient.sql(DemandeIndQuery.UPDATE_DEMANDE_GROUPE)
                        .param("demandeId", demande.getDemandeIndividuelId())
                        .param("typeGroupe", groupe.getTypeGroupe())
                        .param("nomGroupe", groupe.getNomGroupe())
                        .param("dateAdhesion", groupe.getDateAdhesion())
                        .param("districtQuartier", groupe.getDistrictQuartier())
                        .param("secteur", groupe.getSecteur())
                        .param("mandataire1", groupe.getMandataire1())
                        .param("contactMandataire1", groupe.getContactMandataire1())
                        .param("mandataire2", groupe.getMandataire2())
                        .param("contactMandataire2", groupe.getContactMandataire2())
                        .param("nombreMembres", groupe.getNombreMembres())
                        .update();
                if (demande.getMembresGroupe() != null && !demande.getMembresGroupe().isEmpty()) {
                    jdbcClient.sql(DemandeIndQuery.DELETE_MEMBRES_GROUPE)
                            .param("demandeId", demande.getDemandeIndividuelId())
                            .update();
                    for (io.digiservices.ecreditservice.dto.MembreGroupe membre : demande.getMembresGroupe()) {
                        jdbcClient.sql(DemandeIndQuery.INSERT_MEMBRE_GROUPE_NAMED)
                                .param("demandeId", demande.getDemandeIndividuelId())
                                .param("numeroMembre", membre.getNumeroMembre())
                                .param("nomPrenom", membre.getNomPrenom())
                                .param("montantPercevoir", membre.getMontantPercevoir())
                                .param("montantSollicite", membre.getMontantSollicite())
                                .param("montantBasePe", membre.getMontantBasePe())
                                .param("versementMensuelPe", membre.getVersementMensuelPe())
                                .param("salaireNetMensuel", membre.getSalaireNetMensuel())
                                .update();
                    }
                }
                log.info("Extension groupe mise a jour pour la demande {}", demande.getDemandeIndividuelId());
            }

            log.info("Demande {} mise a jour avec succes", demande.getDemandeIndividuelId());
        } catch (ApiException e) {
            throw e;
        } catch (Exception e) {
            log.error("Erreur lors de la mise a jour de la demande: {}", e.getMessage());
            throw new ApiException("Erreur lors de la mise a jour de la demande");
        }
    }

}
