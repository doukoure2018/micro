package io.digiservices.ebanking.repository;

import io.digiservices.ebanking.dto.CompteDTO;
import io.digiservices.ebanking.dto.FicheSignaletiqueResponseDTO;
import io.digiservices.ebanking.dto.TransactionCompteDTO;
import io.digiservices.ebanking.dto.UpdateFicheSignaletiqueDTO;
import io.digiservices.ebanking.exception.ApiException;
import io.digiservices.ebanking.utils.SensMouvement;
import jakarta.persistence.*;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.orm.jpa.JpaSystemException;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.JdbcTemplate;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
@Slf4j
@Repository
public class FicheSignaletiqueRepository {

    @PersistenceContext
    private EntityManager entityManager;

    private final JdbcTemplate middlewareJdbcTemplate;

    public FicheSignaletiqueRepository(@Qualifier("middlewareJdbcTemplate") JdbcTemplate middlewareJdbcTemplate) {
        this.middlewareJdbcTemplate = middlewareJdbcTemplate;
    }

    @Transactional
    public Map<String, Object> updateFicheSignaletique(UpdateFicheSignaletiqueDTO dto) {

        // Validation des longueurs critiques avant l'appel
        validateCriticalLengths(dto);

        StoredProcedureQuery storedProcedure = entityManager
                .createStoredProcedureQuery("CL.SP_UPDATE_FICHE_SIGNALETIQUE_CLIENT");

        // Déclaration des paramètres
        registerParameters(storedProcedure);

        // Définir les valeurs avec troncation préventive
        setParameterValues(storedProcedure, dto);

        // Sous-prefecture : transmise seulement si la procedure SAF a recu le parametre @p_cod_canton.
        // L'envoyer a une procedure qui ne le connait pas ferait echouer TOUTES les validations.
        if (dto.getCodCanton() != null && !dto.getCodCanton().isBlank()) {
            if (!sousPrefectureTransmise() && !lireSousPrefectureTransmise()) {
                throw new ApiException("La procédure SAF de mise à jour de la fiche ne reçoit pas encore la "
                        + "sous-préfecture (@p_cod_canton) : la correction n'a pas été envoyée.");
            }
            storedProcedure.registerStoredProcedureParameter("p_cod_canton", String.class, ParameterMode.IN);
            storedProcedure.setParameter("p_cod_canton", truncate(dto.getCodCanton().trim(), 5));
        }

        // Exécuter la procédure
        storedProcedure.execute();

        // Récupérer les résultats
        Integer resultCode = (Integer) storedProcedure.getOutputParameterValue("p_result_code");
        String resultMessage = (String) storedProcedure.getOutputParameterValue("p_result_message");

        Map<String, Object> result = new HashMap<>();
        result.put("code", resultCode);
        result.put("message", resultMessage);

        return result;
    }

    private static final long VALIDITE_CAPACITE_MS = 5 * 60 * 1000L;
    private volatile Boolean sousPrefectureTransmise;
    private volatile long sousPrefectureLueA;

    /**
     * La procedure CL.SP_UPDATE_FICHE_SIGNALETIQUE_CLIENT recoit-elle @p_cod_canton ? Lu dans le
     * catalogue SAF et garde cinq minutes : le jour ou la procedure est modifiee dans SAF, digi
     * transmet la sous-prefecture sans redeploiement ; si elle est retablie, il cesse de meme.
     */
    @Transactional(readOnly = true)
    public boolean sousPrefectureTransmise() {
        Boolean connu = sousPrefectureTransmise;
        if (connu != null && System.currentTimeMillis() - sousPrefectureLueA < VALIDITE_CAPACITE_MS) {
            return connu;
        }
        return lireSousPrefectureTransmise();
    }

    private boolean lireSousPrefectureTransmise() {
        boolean oui = false;
        try {
            Object n = entityManager.createNativeQuery(
                    "SELECT COUNT(*) FROM sys.parameters "
                            + "WHERE object_id = OBJECT_ID('CL.SP_UPDATE_FICHE_SIGNALETIQUE_CLIENT') "
                            + "AND name = '@p_cod_canton'").getSingleResult();
            oui = n instanceof Number nombre && nombre.intValue() > 0;
        } catch (Exception e) {
            log.warn("Capacite « sous-prefecture » de la procedure SAF illisible, consideree absente : {}", e.getMessage());
        }
        sousPrefectureTransmise = oui;
        sousPrefectureLueA = System.currentTimeMillis();
        return oui;
    }

    private void validateCriticalLengths(UpdateFicheSignaletiqueDTO dto) {
        // Validation des champs les plus critiques
        if (dto.getDetDireccion() != null && dto.getDetDireccion().length() > 80) {
            log.warn("DET_DIRECCION trop long: {} caractères (max 80)", dto.getDetDireccion().length());
        }

        if (dto.getTelPrincipal() != null && dto.getTelPrincipal().length() > 15) {
            log.warn("TEL_PRINCIPAL trop long: {} caractères (max 15)", dto.getTelPrincipal().length());
        }

        if (dto.getCodCliente() != null && dto.getCodCliente().length() > 15) {
            log.warn("COD_CLIENTE trop long: {} caractères (max 15)", dto.getCodCliente().length());
        }
    }

    private void registerParameters(StoredProcedureQuery storedProcedure) {
        // Paramètres d'entrée
        storedProcedure.registerStoredProcedureParameter("p_cod_empresa", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_tel_principal", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_cod_cliente", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_tel_otro", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_nom_cliente", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_nom_client", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_prenom_client", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_fec_vencim", Date.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_fech_nacimiento", Date.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_lieux_naiss", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_nationalite", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_num_id", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_nom_beneficiario", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_relac_beneficiario", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_det_direccion", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_cod_provincia", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_cod_actividad", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_cod_profesion", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_cod_sector", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_ind_sexo", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_est_civil", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_type_habit", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_nbr_annee", Integer.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_type_entre", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_nbr_annee2", Integer.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_nbr_enfant", Integer.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_district", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_agence", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_pays", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_type_piece", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_id_user", Integer.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_statut_clt", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_id_manager_agent", Integer.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_date_attente", Date.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_nature", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_code_agence", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_prov_serv_destino", String.class, ParameterMode.IN);
        storedProcedure.registerStoredProcedureParameter("p_conjoint", String.class, ParameterMode.IN);

        // Paramètres de sortie
        storedProcedure.registerStoredProcedureParameter("p_result_code", Integer.class, ParameterMode.OUT);
        storedProcedure.registerStoredProcedureParameter("p_result_message", String.class, ParameterMode.OUT);
    }

    private void setParameterValues(StoredProcedureQuery storedProcedure, UpdateFicheSignaletiqueDTO dto) {
        // Définir les valeurs avec troncation selon les limites exactes de la BD
        storedProcedure.setParameter("p_cod_empresa", truncate("00000", 5));
        storedProcedure.setParameter("p_tel_principal", truncate(dto.getTelPrincipal(), 15));
        storedProcedure.setParameter("p_cod_cliente", truncate(dto.getCodCliente(), 15));
        storedProcedure.setParameter("p_tel_otro", truncate(dto.getTelOtro(), 15));
        storedProcedure.setParameter("p_nom_cliente", truncate(majuscules(dto.getNomCliente()), 80));
        storedProcedure.setParameter("p_nom_client", truncate(majuscules(dto.getNomClient()), 20));
        storedProcedure.setParameter("p_prenom_client", truncate(majuscules(dto.getPrenomClient()), 20));
        storedProcedure.setParameter("p_fec_vencim", dto.getFecVencim() != null ? Date.valueOf(dto.getFecVencim()) : null);
        storedProcedure.setParameter("p_fech_nacimiento", dto.getFechNacimiento() != null ? Date.valueOf(dto.getFechNacimiento()) : null);
        storedProcedure.setParameter("p_lieux_naiss", truncate(dto.getLieuxNaiss(), 30));
        storedProcedure.setParameter("p_nationalite", truncate(dto.getNationalite(), 30));
        storedProcedure.setParameter("p_num_id", truncate(dto.getNumId(), 30));
        storedProcedure.setParameter("p_nom_beneficiario", truncate(dto.getNomBeneficiario(), 40));
        storedProcedure.setParameter("p_relac_beneficiario", truncate(dto.getRelacBeneficiario(), 20));
        storedProcedure.setParameter("p_det_direccion", truncate(dto.getDetDireccion(), 80)); // MAX 80!
        storedProcedure.setParameter("p_cod_provincia", truncate(dto.getCodProvincia(), 5));
        storedProcedure.setParameter("p_cod_actividad", truncate(dto.getCodActividad(), 5));
        storedProcedure.setParameter("p_cod_profesion", truncate(dto.getCodProfesion(), 5));
        storedProcedure.setParameter("p_cod_sector", truncate(dto.getCodSector(), 5));
        storedProcedure.setParameter("p_ind_sexo", truncate(dto.getIndSexo(), 1));
        storedProcedure.setParameter("p_est_civil", truncate(dto.getEstCivil(), 1));
        storedProcedure.setParameter("p_type_habit", truncate(dto.getTypeHabit(), 2));
        storedProcedure.setParameter("p_nbr_annee", dto.getNbrAnnee());
        storedProcedure.setParameter("p_type_entre", truncate(dto.getTypeEntre(), 2));
        storedProcedure.setParameter("p_nbr_annee2", dto.getNbrAnnee2());
        storedProcedure.setParameter("p_nbr_enfant", dto.getNbrEnfant());
        storedProcedure.setParameter("p_district", truncate(dto.getDistrict(), 5));
        storedProcedure.setParameter("p_agence", truncate(dto.getAgence(), 80));
        storedProcedure.setParameter("p_pays", truncate(dto.getPays(), 5));
        storedProcedure.setParameter("p_type_piece", truncate(dto.getTypePiece(), 5));
        storedProcedure.setParameter("p_id_user", dto.getIdUser());
        storedProcedure.setParameter("p_statut_clt", truncate(dto.getStatutClt(), 1));
        storedProcedure.setParameter("p_id_manager_agent", dto.getIdManagerAgent());
        storedProcedure.setParameter("p_date_attente", dto.getDateAttente() != null ? Date.valueOf(dto.getDateAttente()) : null);
        storedProcedure.setParameter("p_nature", truncate(dto.getNature(), 50));
        storedProcedure.setParameter("p_code_agence", truncate(dto.getCodeAgence(), 5));
        storedProcedure.setParameter("p_prov_serv_destino", truncate(dto.getProvServDestino(), 15));
        storedProcedure.setParameter("p_conjoint", truncate(dto.getConjoint(), 15));
    }

    /**
     * SAF porte le nom et le prenom de l'associe en majuscules. Tout ce qui part vers la procedure
     * passe ici : une saisie en minuscules ne doit jamais arriver telle quelle dans la fiche du membre.
     */
    static String majuscules(String valeur) {
        if (valeur == null) return null;
        return valeur.trim().replaceAll("\\s+", " ").toUpperCase(java.util.Locale.ROOT);
    }

    private String truncate(String value, int maxLength) {
        if (value == null) return null;

        if (value.length() > maxLength) {
            log.warn("Valeur tronquée: '{}' de {} à {} caractères",
                    value.substring(0, Math.min(20, value.length())) + "...",
                    value.length(),
                    maxLength);
            return value.substring(0, maxLength);
        }

        return value;
    }


    /**
     * Afficher la liste complete de la fiche signaletique
     */
    @Transactional(readOnly = true, timeout = 60) // Add timeout to transaction
    public FicheSignaletiqueResponseDTO getFicheSignaletique(String codEmpresa, String codCliente) {
        log.debug("Récupération fiche signalétique - Entreprise: {}, Client: {}", codEmpresa, codCliente);

        // Start timing for monitoring
        long startTime = System.currentTimeMillis();

        try {
            // Create native query with timeout hints
            Query query = entityManager.createNativeQuery(
                    "EXEC [CL].[SP_GET_FICHE_SIGNALETIQUE_CLIENT] :p_cod_empresa, :p_cod_cliente"
            );

            // Set parameters
            query.setParameter("p_cod_empresa", codEmpresa != null ? codEmpresa : "00000");
            query.setParameter("p_cod_cliente", codCliente);

            // CRITICAL: Add timeout settings
            query.setHint("javax.persistence.query.timeout", 60000); // 60 seconds in milliseconds
            query.setHint("org.hibernate.timeout", 60); // 60 seconds
            query.setHint("org.hibernate.readOnly", true); // Optimize for read-only
            query.setHint("org.hibernate.fetchSize", 50); // Optimize fetch size
            query.setHint("org.hibernate.comment", "FicheSignaletique-" + codCliente); // For monitoring

            // Execute with timeout protection
            List<Object[]> results;
            try {
                results = query.getResultList();
            } catch (QueryTimeoutException e) {
                log.error("Timeout après {} ms pour client: {}",
                        System.currentTimeMillis() - startTime, codCliente);
                throw new ApiException("La requête a pris trop de temps (>60s). Veuillez réessayer.");
            } catch (PersistenceException e) {
                if (e.getCause() instanceof SQLException) {
                    SQLException sqlEx = (SQLException) e.getCause();
                    if ("HYT00".equals(sqlEx.getSQLState()) || // SQL Server timeout
                            "HY008".equals(sqlEx.getSQLState()) || // Operation cancelled
                            sqlEx.getMessage().contains("timeout") ||
                            sqlEx.getMessage().contains("timed out")) {
                        log.error("SQL Timeout après {} ms pour client: {}",
                                System.currentTimeMillis() - startTime, codCliente);
                        throw new ApiException("Timeout base de données. Veuillez réessayer dans quelques instants.");
                    }
                }
                throw e; // Re-throw if not timeout related
            }

            // Check results
            if (results == null || results.isEmpty()) {
                log.info("Aucun client trouvé pour le code: {} (durée: {} ms)",
                        codCliente, System.currentTimeMillis() - startTime);

                // Return empty DTO instead of null for better handling
                FicheSignaletiqueResponseDTO emptyDto = new FicheSignaletiqueResponseDTO();
                emptyDto.setCodCliente(codCliente);
                emptyDto.setClientExists(false);
                return emptyDto;
            }

            // Map first result
            Object[] row = results.get(0);

            // Check if client exists flag is false (assuming it's the last column)
            if (row.length > 0 && row[row.length - 1] != null) {
                Boolean clientExists = convertToBoolean(row[row.length - 1]);
                if (!clientExists) {
                    log.info("Client marqué comme inexistant: {} (durée: {} ms)",
                            codCliente, System.currentTimeMillis() - startTime);
                    FicheSignaletiqueResponseDTO emptyDto = new FicheSignaletiqueResponseDTO();
                    emptyDto.setCodCliente(codCliente);
                    emptyDto.setClientExists(false);
                    return emptyDto;
                }
            }

            // Map to DTO
            FicheSignaletiqueResponseDTO dto = mapResultToDTO(row);

            long duration = System.currentTimeMillis() - startTime;
            log.debug("Fiche signalétique récupérée avec succès pour le client: {} (durée: {} ms)",
                    codCliente, duration);

            // Log warning if query was slow
            if (duration > 30000) { // More than 30 seconds
                log.warn("⚠️ Requête lente détectée - Client: {}, Durée: {} ms", codCliente, duration);
            }

            return dto;

        } catch (ApiException e) {
            // Re-throw API exceptions as-is
            throw e;
        } catch (DataAccessResourceFailureException e) {
            log.error("Erreur de connexion à la base de données après {} ms",
                    System.currentTimeMillis() - startTime, e);
            throw new ApiException("Impossible de se connecter à la base de données. Veuillez réessayer.");
        } catch (DataAccessException e) {
            log.error("Erreur JPA/Data Access après {} ms pour client: {}",
                    System.currentTimeMillis() - startTime, codCliente, e);

            // Check for connection issues
            if (e.getCause() instanceof SQLException) {
                SQLException sqlEx = (SQLException) e.getCause();
                if (sqlEx.getSQLState() != null && sqlEx.getSQLState().startsWith("08")) {
                    throw new ApiException("Connexion à la base de données perdue. Veuillez réessayer.");
                }
            }

            throw new ApiException("Erreur technique lors de la récupération des données. Code: " + codCliente);
        } catch (Exception e) {
            log.error("Erreur inattendue après {} ms lors de la récupération de la fiche signalétique",
                    System.currentTimeMillis() - startTime, e);
            throw new ApiException("Erreur inattendue lors de la récupération de la fiche signalétique");
        }
    }

    /**
     * Helper method to convert various types to Boolean
     */
    private Boolean convertToBoolean(Object value) {
        if (value == null) return false;
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) return ((Number) value).intValue() != 0;
        if (value instanceof String) {
            String str = ((String) value).trim().toLowerCase();
            return "true".equals(str) || "1".equals(str) || "yes".equals(str);
        }
        return false;
    }
    private FicheSignaletiqueResponseDTO mapResultToDTO(Object[] row) {
        FicheSignaletiqueResponseDTO dto = new FicheSignaletiqueResponseDTO();

        try {
            int index = 0;

            // Informations de base (CL_CLIENTES)
            dto.setCodEmpresa(getString(row[index++]));
            dto.setCodCliente(getString(row[index++]));
            dto.setCatCliente(getString(row[index++]));
            dto.setNomCliente(getString(row[index++]));
            dto.setIndPersona(getString(row[index++]));
            dto.setFecIngreso(toLocalDate(row[index++]));
            dto.setTelPrincipal(getString(row[index++]));
            dto.setTelSecundario(getString(row[index++]));
            dto.setTelOtro(getString(row[index++]));
            dto.setIndRelacion(getString(row[index++]));
            dto.setFecReactivacion(toLocalDate(row[index++]));
            dto.setCodAgencia(getString(row[index++]));
            dto.setCodcteAsoCom(getString(row[index++]));
            dto.setCodcteGrpSol(getString(row[index++]));
            dto.setProvServDestino(getString(row[index++]));

            // Informations personne physique (CL_PERSONAS_FISICAS)
            dto.setCodProfesion(getString(row[index++]));
            dto.setCodActividad(getString(row[index++]));
            dto.setCodSector(getString(row[index++]));
            dto.setPrimerNombre(getString(row[index++]));
            dto.setSegundoNombre(getString(row[index++]));
            dto.setPrimerApellido(getString(row[index++]));
            dto.setSegundoApellido(getString(row[index++]));
            dto.setEstCivil(getString(row[index++]));
            dto.setIndSexo(getString(row[index++]));
            dto.setNomConyugue(getString(row[index++]));
            dto.setNacionalidad(getString(row[index++]));
            dto.setLugarNacimiento(getString(row[index++]));
            dto.setNumHijos(toInteger(row[index++]));
            dto.setTenenciaVivienda(getString(row[index++]));
            dto.setAntiguedadResidencia(toBigDecimal(row[index++]));
            dto.setCodCteConyugue(getString(row[index++]));
            dto.setTenenciaPuesto(getString(row[index++]));
            dto.setAntiguedadPuesto(toBigDecimal(row[index++]));

            // Informations d'identification (CL_ID_CLIENTES)
            dto.setCodTipoId(getString(row[index++]));
            dto.setNumId(getString(row[index++]));
            dto.setFecVencim(toLocalDate(row[index++]));

            // Informations associé (CL_DATOS_ASOCIADO)
            dto.setIndEstado(getString(row[index++]));
            dto.setFechIngresoAsociado(toLocalDate(row[index++]));
            dto.setFechInactivacion(toLocalDate(row[index++]));
            dto.setFechRenuncia(toLocalDate(row[index++]));
            dto.setCodMotRenuncia(getString(row[index++]));
            dto.setCodPlanilla(getString(row[index++]));
            dto.setTipAsociado(getString(row[index++]));
            dto.setLugarTrabajo(getString(row[index++]));
            dto.setTipTrabajo(getString(row[index++]));
            dto.setSalario(toBigDecimal(row[index++]));
            dto.setCantDependientes(toInteger(row[index++]));
            dto.setDirTrabajo(getString(row[index++]));
            dto.setNomBeneficiario(getString(row[index++]));
            dto.setRelacBeneficiario(getString(row[index++]));
            dto.setFechNacimiento(toLocalDate(row[index++]));
            dto.setNumSesion(toLong(row[index++]));
            dto.setNumArticulo(toLong(row[index++]));
            dto.setTipoUnion(getString(row[index++]));
            dto.setTipoPlanilla(getString(row[index++]));
            dto.setPuesto(getString(row[index++]));

            // Informations adresse (CL_DIR_CLIENTES)
            dto.setCodDireccion(getString(row[index++]));
            dto.setCodPais(getString(row[index++]));
            dto.setCodProvincia(getString(row[index++]));
            dto.setCodCanton(getString(row[index++]));
            dto.setCodDistrito(getString(row[index++]));
            dto.setTipDireccion(getString(row[index++]));
            dto.setApdoPostal(getString(row[index++]));
            dto.setCodPostal(getString(row[index++]));
            dto.setDetDireccion(getString(row[index++]));

            // Meta information
            dto.setClientExists(toBoolean(row[index++]));

        } catch (Exception e) {
            log.error("Erreur lors du mapping des résultats", e);
            throw new RuntimeException("Erreur lors du mapping des résultats", e);
        }

        return dto;
    }

    // Méthodes utilitaires pour la conversion des types
    private String getString(Object value) {
        if (value == null) return null;
        if (value instanceof String) {
            String str = (String) value;
            return str.trim().isEmpty() ? null : str.trim();
        }
        return value.toString().trim();
    }

    private Integer toInteger(Object value) {
        if (value == null) return null;
        if (value instanceof Integer) return (Integer) value;
        if (value instanceof Number) return ((Number) value).intValue();
        if (value instanceof String) {
            try {
                return Integer.parseInt((String) value);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private Long toLong(Object value) {
        if (value == null) return null;
        if (value instanceof Long) return (Long) value;
        if (value instanceof Number) return ((Number) value).longValue();
        if (value instanceof String) {
            try {
                return Long.parseLong((String) value);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private BigDecimal toBigDecimal(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal) return (BigDecimal) value;
        if (value instanceof Number) return new BigDecimal(value.toString());
        if (value instanceof String) {
            try {
                return new BigDecimal((String) value);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    private LocalDate toLocalDate(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDate) return (LocalDate) value;
        if (value instanceof Date) return ((Date) value).toLocalDate();
        if (value instanceof Timestamp) return ((Timestamp) value).toLocalDateTime().toLocalDate();
        if (value instanceof java.util.Date) {
            return new Date(((java.util.Date) value).getTime()).toLocalDate();
        }
        return null;
    }

    private Boolean toBoolean(Object value) {
        if (value == null) return null;
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) return ((Number) value).intValue() != 0;
        if (value instanceof String) {
            String str = ((String) value).toLowerCase();
            return "true".equals(str) || "1".equals(str) || "yes".equals(str) || "y".equals(str);
        }
        return false;
    }

    @Transactional(readOnly = true, timeout = 60)
    public List<CompteDTO> getComptesSoldes(String codEmpresa, String codCliente) {
        log.debug("Récupération des soldes - Entreprise: {}, Client: {}", codEmpresa, codCliente);

        long startTime = System.currentTimeMillis();

        try {
            // Using the SIMPLER stored procedure we created: SP_GET_SOLDES_CLIENT
            // This returns only the account/balance information
            Query query = entityManager.createNativeQuery(
                    "SELECT ce.COD_AGENCIA, ce.NUM_CUENTA, ce.COD_CATEGORIA, ce.COD_SISTEMA, " +
                            "ce.COD_PRODUCTO, ce.COD_CLIENTE, ce.COD_USUARIO, ce.FEC_ULT_MOVIMIENTO, " +
                            "ce.SAL_DISPONIBLE, ce.SAL_PROMEDIO, ce.SAL_CONGELADO, ce.SAL_TRANSITO, " +
                            "ce.SAL_RESERVA, ce.IND_ESTADO, ce.FEC_APERTURA " +
                            "FROM [CC].[CC_CUENTA_EFECTIVO] ce " +
                            "WHERE ce.COD_EMPRESA = :codEmpresa AND ce.COD_CLIENTE = :codCliente " +
                            "ORDER BY ce.FEC_ULT_MOVIMIENTO DESC"
            );

            // Set parameters
            query.setParameter("codEmpresa", codEmpresa != null ? codEmpresa : "00000");
            query.setParameter("codCliente", codCliente);

            // Add timeout settings
            query.setHint("javax.persistence.query.timeout", 60000); // 60 seconds
            query.setHint("org.hibernate.timeout", 60);
            query.setHint("org.hibernate.readOnly", true);
            query.setHint("org.hibernate.fetchSize", 50);

            // Execute query
            List<Object[]> results;
            try {
                results = query.getResultList();
            } catch (QueryTimeoutException e) {
                log.error("Timeout après {} ms pour client: {}",
                        System.currentTimeMillis() - startTime, codCliente);
                throw new ApiException("La requête des soldes a pris trop de temps (>60s).");
            }

            // Map results to DTOs
            List<CompteDTO> comptes = new ArrayList<>();

            if (results != null && !results.isEmpty()) {
                for (Object[] row : results) {
                    CompteDTO compte = mapRowToCompteDTO(row);
                    comptes.add(compte);
                }
            }

            long duration = System.currentTimeMillis() - startTime;
            log.debug("Soldes récupérés avec succès pour le client: {} ({} comptes, durée: {} ms)",
                    codCliente, comptes.size(), duration);

            if (duration > 30000) { // More than 30 seconds
                log.warn("⚠️ Requête lente détectée pour soldes - Client: {}, Durée: {} ms",
                        codCliente, duration);
            }

            return comptes;

        } catch (ApiException e) {
            throw e;
        } catch (DataAccessException e) {
            log.error("Erreur JPA/Data Access après {} ms pour client: {}",
                    System.currentTimeMillis() - startTime, codCliente, e);
            throw new ApiException("Erreur technique lors de la récupération des soldes. Code: " + codCliente);
        } catch (Exception e) {
            log.error("Erreur inattendue après {} ms lors de la récupération des soldes",
                    System.currentTimeMillis() - startTime, e);
            throw new ApiException("Erreur inattendue lors de la récupération des soldes");
        }
    }

    private CompteDTO mapRowToCompteDTO(Object[] row) {
        CompteDTO dto = new CompteDTO();

        try {
            int index = 0;

            // Map columns from CC_CUENTA_EFECTIVO table
            dto.setCodAgencia(getString(row[index++]));          // COD_AGENCIA
            dto.setNumCuenta(getString(row[index++]));           // NUM_CUENTA
            dto.setCodCategoria(getString(row[index++]));        // COD_CATEGORIA
            dto.setCodSistema(getString(row[index++]));          // COD_SISTEMA
            dto.setCodProducto(getString(row[index++]));         // COD_PRODUCTO
            // Skip COD_CLIENTE as it's redundant
            index++;                                              // COD_CLIENTE
            dto.setCodUsuario(getString(row[index++]));          // COD_USUARIO
            dto.setFecUltMovimiento(toLocalDateTime(row[index++])); // FEC_ULT_MOVIMIENTO
            dto.setSalDisponible(toBigDecimal(row[index++]));    // SAL_DISPONIBLE
            dto.setSalPromedio(toBigDecimal(row[index++]));      // SAL_PROMEDIO
            dto.setSalCongelado(toBigDecimal(row[index++]));     // SAL_CONGELADO
            dto.setSalTransito(toBigDecimal(row[index++]));      // SAL_TRANSITO
            dto.setSalReserva(toBigDecimal(row[index++]));       // SAL_RESERVA
            dto.setIndEstado(getString(row[index++]));           // IND_ESTADO
            dto.setFecApertura(toLocalDateTime(row[index++]));   // FEC_APERTURA

            // Set category label
            if (dto.getCodCategoria() != null) {
                switch (dto.getCodCategoria()) {
                    case "DEPVU":
                        dto.setCategorieLibelle("DEPOT A VUE");
                        break;
                    case "EPTON":
                        dto.setCategorieLibelle("EPARGNE TON");
                        break;
                    case "DAT":
                        dto.setCategorieLibelle("DEPOT A TERME");
                        break;
                    case "PLEPA":
                        dto.setCategorieLibelle("PLAN EPARGNE");
                        break;
                    default:
                        dto.setCategorieLibelle(dto.getCodCategoria());
                }
            }

            // Set status label
            if (dto.getIndEstado() != null) {
                switch (dto.getIndEstado()) {
                    case "A":
                        dto.setStatutCompte("ACTIF");
                        break;
                    case "I":
                        dto.setStatutCompte("INACTIF");
                        break;
                    case "B":
                        dto.setStatutCompte("BLOQUE");
                        break;
                    case "C":
                        dto.setStatutCompte("CLOTURE");
                        break;
                    case "T":
                        dto.setStatutCompte("TRANSITOIRE");
                        break;
                    case "R":
                        dto.setStatutCompte("RESERVE");
                        break;
                    default:
                        dto.setStatutCompte(dto.getIndEstado());
                }
            }

            // Calculate days without movement
            if (dto.getFecUltMovimiento() != null) {
                long daysDiff = java.time.temporal.ChronoUnit.DAYS.between(
                        dto.getFecUltMovimiento().toLocalDate(),
                        LocalDate.now()
                );
                dto.setJoursSansMouvement((int) daysDiff);
            }

        } catch (Exception e) {
            log.error("Erreur lors du mapping des résultats de compte", e);
            throw new RuntimeException("Erreur lors du mapping des résultats de compte", e);
        }

        return dto;
    }

    // Helper method for LocalDateTime conversion
    private LocalDateTime toLocalDateTime(Object value) {
        if (value == null) return null;
        if (value instanceof LocalDateTime) return (LocalDateTime) value;
        if (value instanceof Timestamp) return ((Timestamp) value).toLocalDateTime();
        if (value instanceof Date) return ((Date) value).toLocalDate().atStartOfDay();
        if (value instanceof java.util.Date) {
            return new Timestamp(((java.util.Date) value).getTime()).toLocalDateTime();
        }
        return null;
    }

    /**
     * Récupère les soldes depuis la base Middleware pour rapprochement.
     * Retourne une Map<numCuenta, CompteDTO> pour faciliter la correspondance.
     */
    public Map<String, CompteDTO> getComptesSoldesMiddleware(String codEmpresa, String codCliente) {
        log.debug("Récupération des soldes Middleware - Entreprise: {}, Client: {}", codEmpresa, codCliente);

        long startTime = System.currentTimeMillis();
        Map<String, CompteDTO> comptesMap = new HashMap<>();

        try {
            String sql = "SELECT ce.COD_AGENCIA, ce.NUM_CUENTA, ce.COD_CATEGORIA, " +
                    "ce.SAL_DISPONIBLE, ce.SAL_PROMEDIO, ce.SAL_CONGELADO, ce.SAL_TRANSITO, " +
                    "ce.SAL_RESERVA, ce.IND_ESTADO " +
                    "FROM [CC].[CC_CUENTA_EFECTIVO] ce " +
                    "WHERE ce.COD_EMPRESA = ? AND ce.COD_CLIENTE = ? " +
                    "ORDER BY ce.NUM_CUENTA";

            List<CompteDTO> comptes = middlewareJdbcTemplate.query(sql,
                    new Object[]{codEmpresa != null ? codEmpresa : "00000", codCliente},
                    (ResultSet rs, int rowNum) -> {
                        CompteDTO dto = new CompteDTO();
                        dto.setNumCuenta(rs.getString("NUM_CUENTA"));
                        dto.setCodAgencia(rs.getString("COD_AGENCIA"));
                        dto.setCodCategoria(rs.getString("COD_CATEGORIA"));
                        dto.setSalDisponible(rs.getBigDecimal("SAL_DISPONIBLE"));
                        dto.setSalPromedio(rs.getBigDecimal("SAL_PROMEDIO"));
                        dto.setSalCongelado(rs.getBigDecimal("SAL_CONGELADO"));
                        dto.setSalTransito(rs.getBigDecimal("SAL_TRANSITO"));
                        dto.setSalReserva(rs.getBigDecimal("SAL_RESERVA"));
                        dto.setIndEstado(rs.getString("IND_ESTADO"));
                        return dto;
                    });

            for (CompteDTO c : comptes) {
                comptesMap.put(c.getNumCuenta(), c);
            }

            long duration = System.currentTimeMillis() - startTime;
            log.debug("Soldes Middleware récupérés - Client: {} ({} comptes, durée: {} ms)",
                    codCliente, comptesMap.size(), duration);

        } catch (Exception e) {
            log.warn("Erreur lors de la récupération des soldes Middleware - Client: {}: {}",
                    codCliente, e.getMessage());
            // Ne pas faire échouer la requête principale si le middleware est indisponible
        }

        return comptesMap;
    }

    /**
     * Les N dernieres transactions d'un compte cote Middleware (TRANSACTIONSAF), du plus
     * recent au plus ancien. Le sens est deduit des soldes avant/apres operation.
     * Laisse remonter l'exception : l'appelant decide d'afficher « middleware indisponible ».
     */
    public List<TransactionCompteDTO> getDernieresTransactionsMiddleware(String numCuenta, int limite) {
        return middlewareJdbcTemplate.query(
                "SELECT TOP (?) NUMTRANSACTION, DATEOPERATION, MONTANT, TYPEOPERATION, MOTIFS, " +
                "       FAITPAR, SOLDEAVANTOPERATION, SOLDEAPRESOPERATION " +
                "FROM TRANSACTIONSAF " +
                "WHERE NUMCOMPTE = ? AND (ETATSAF = 'Success' OR ETATSAF IS NULL) " +
                "ORDER BY DATEOPERATION DESC, NUMTRANSACTION DESC",
                (rs, i) -> {
                    Timestamp ts = rs.getTimestamp("DATEOPERATION");
                    String type = rs.getString("TYPEOPERATION");
                    BigDecimal avant = rs.getBigDecimal("SOLDEAVANTOPERATION");
                    BigDecimal apres = rs.getBigDecimal("SOLDEAPRESOPERATION");
                    return TransactionCompteDTO.builder()
                            .source("MIDDLEWARE")
                            .numero(rs.getObject("NUMTRANSACTION") == null ? null : rs.getLong("NUMTRANSACTION"))
                            .date(ts == null ? null : ts.toLocalDateTime())
                            .sens(SensMouvement.depuisSoldesOuLibelle(avant, apres, type))
                            .montant(rs.getBigDecimal("MONTANT"))
                            .libelle(type == null ? null : type.trim())
                            .soldeApres(apres)
                            .utilisateur(rs.getString("FAITPAR"))
                            .reference(rs.getString("MOTIFS"))
                            .indicateurBrut(type)
                            .build();
                },
                limite, numCuenta);
    }
}