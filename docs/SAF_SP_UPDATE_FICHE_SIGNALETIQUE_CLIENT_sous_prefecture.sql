-- =====================================================================================
-- SAF (BDCRG) — CL.SP_UPDATE_FICHE_SIGNALETIQUE_CLIENT : ajout de la sous-préfecture
-- Préparé le 05/12/2026 à partir du texte de la procédure relevé le même jour (sp_helptext).
--
-- Pourquoi : digi envoyait la préfecture et le district, jamais la sous-préfecture. Une correction
-- qui change la sous-préfecture d'un membre (cas 51300001095 : Faranah 201 / district 323, SAF
-- resté sur Passayah 209) ne pouvait donc pas aboutir.
--
-- Ce qui change — quatre ajouts, tous marqués « 05/12/2026 », rien d'autre :
--   1. un paramètre facultatif @p_cod_canton, placé en dernier (valeur par défaut NULL) ;
--   2. un contrôle : si la sous-préfecture est fournie, le trio préfecture / sous-préfecture /
--      district doit exister dans PA.PA_DISTRITOS, sinon la procédure s'arrête sans rien écrire ;
--   3. la mise à jour de CL_DIR_CLIENTES écrit COD_CANTON quand il est fourni ;
--   4. la création d'une adresse pose COD_CANTON quand il est fourni.
-- Sans @p_cod_canton, la procédure se comporte exactement comme avant.
--
-- Ordre de passage :
--   a. l'exécuter d'abord sur la copie de sauvegarde (PROJET4) et y rejouer les essais du bas ;
--   b. garder le texte actuel de la procédure (retour arrière = le réexécuter en ALTER) ;
--   c. l'exécuter en production. digi détecte le nouveau paramètre tout seul, en cinq minutes
--      au plus, et commence à transmettre la sous-préfecture. Aucun redéploiement.
-- =====================================================================================
USE [BDCRG]
GO

-- Procédure stockée pour la mise à jour de la fiche signalétique du client
-- Cette procédure peut maintenant :
-- 1. Mettre à jour un client existant
-- 2. Créer un nouveau client s'il n'existe pas
-- 3. Gérer automatiquement les références manquantes

ALTER PROCEDURE [CL].[SP_UPDATE_FICHE_SIGNALETIQUE_CLIENT]
    @p_cod_empresa VARCHAR(5) = '00000',  -- Valeur par défaut pour l'entreprise
    @p_tel_principal VARCHAR(20),
    @p_cod_cliente VARCHAR(50),
    @p_tel_otro VARCHAR(20),
    @p_nom_cliente VARCHAR(100),
    @p_nom_client VARCHAR(100),
    @p_prenom_client VARCHAR(100),
    @p_fec_vencim DATE,
    @p_fech_nacimiento DATE,
    @p_lieux_naiss VARCHAR(100),
    @p_nationalite VARCHAR(50),
    @p_num_id VARCHAR(50),
    @p_nom_beneficiario VARCHAR(100),
    @p_relac_beneficiario VARCHAR(50),
    @p_det_direccion VARCHAR(MAX),
    @p_cod_provincia VARCHAR(20),
    @p_cod_actividad VARCHAR(20),
    @p_cod_profesion VARCHAR(20),
    @p_cod_sector VARCHAR(20),
    @p_ind_sexo VARCHAR(10),
    @p_est_civil VARCHAR(20),
    @p_type_habit VARCHAR(50),
    @p_nbr_annee INTEGER,
    @p_type_entre VARCHAR(50),
    @p_nbr_annee2 INTEGER,
    @p_nbr_enfant INTEGER,
    @p_district VARCHAR(100),
    @p_agence VARCHAR(100),
    @p_pays VARCHAR(50),
    @p_type_piece VARCHAR(50),
    @p_id_user INTEGER,
    @p_statut_clt VARCHAR(20),
    @p_id_manager_agent INTEGER,
    @p_date_attente DATE,
    @p_nature VARCHAR(50),
    @p_code_agence VARCHAR(20),
    @p_prov_serv_destino VARCHAR(50),
    @p_conjoint VARCHAR(100),
    @p_result_code INT OUTPUT,
    @p_result_message NVARCHAR(500) OUTPUT,
    -- 05/12/2026 : sous-préfecture (COD_CANTON). Facultative et en dernier : un appel qui ne la
    -- fournit pas se comporte exactement comme avant (la sous-préfecture de la fiche est conservée).
    @p_cod_canton VARCHAR(5) = NULL
AS
BEGIN
    SET NOCOUNT ON;

    BEGIN TRY
        BEGIN TRANSACTION;

        -- Initialiser les variables de retour
        SET @p_result_code = 0;
        SET @p_result_message = 'Succès';

        -- Variables locales pour les valeurs par défaut
        DECLARE @v_cat_cliente VARCHAR(5) = 'PER'; -- Catégorie par défaut
        DECLARE @v_cod_profesion VARCHAR(5) = NULL;
        DECLARE @v_cod_actividad VARCHAR(5) = NULL;
        DECLARE @v_cod_sector VARCHAR(5) = NULL;

        -- Vérifier si la catégorie existe, sinon utiliser la valeur par défaut
        IF @p_nature IS NOT NULL AND EXISTS (SELECT 1 FROM [CL].[CL_CATEG_CLIENTES] WHERE COD_EMPRESA = @p_cod_empresa AND CAT_CLIENTE = @p_nature)
        BEGIN
            SET @v_cat_cliente = @p_nature;
        END
        ELSE IF EXISTS (SELECT 1 FROM [CL].[CL_CATEG_CLIENTES] WHERE COD_EMPRESA = @p_cod_empresa AND CAT_CLIENTE = 'PER')
        BEGIN
            SET @v_cat_cliente = 'PER';
        END
        ELSE
        BEGIN
            -- Prendre la première catégorie disponible si 'PER' n'existe pas
            SELECT TOP 1 @v_cat_cliente = CAT_CLIENTE
            FROM [CL].[CL_CATEG_CLIENTES]
            WHERE COD_EMPRESA = @p_cod_empresa
            ORDER BY CAT_CLIENTE;
        END

        -- Vérifier les codes de référence pour CL_PERSONAS_FISICAS
        IF @p_cod_profesion IS NOT NULL AND EXISTS (SELECT 1 FROM [CL].[CL_CAT_PROFESIONES] WHERE COD_EMPRESA = @p_cod_empresa AND COD_PROFESION = @p_cod_profesion)
            SET @v_cod_profesion = @p_cod_profesion;

        IF @p_cod_actividad IS NOT NULL AND EXISTS (SELECT 1 FROM [CL].[CL_ACTIVIDAD_ECONOMICA] WHERE COD_EMPRESA = @p_cod_empresa AND COD_ACTIVIDAD = @p_cod_actividad)
            SET @v_cod_actividad = @p_cod_actividad;

        IF @p_cod_sector IS NOT NULL AND EXISTS (SELECT 1 FROM [CL].[CL_SECTOR_ECONOMICO] WHERE COD_EMPRESA = @p_cod_empresa AND COD_SECTOR = @p_cod_sector)
            SET @v_cod_sector = @p_cod_sector;

        -- 1. Mise à jour ou création dans CL_CLIENTES
        IF EXISTS (SELECT 1 FROM [CL].[CL_CLIENTES] WHERE COD_EMPRESA = @p_cod_empresa AND COD_CLIENTE = @p_cod_cliente)
        BEGIN
            -- UPDATE si le client existe
UPDATE [CL].[CL_CLIENTES]
            SET
                NOM_CLIENTE = ISNULL(@p_nom_cliente, NOM_CLIENTE),
                TEL_PRINCIPAL = ISNULL(@p_tel_principal, TEL_PRINCIPAL),
                TEL_OTRO = ISNULL(@p_tel_otro, TEL_OTRO),
                COD_AGENCIA = ISNULL(@p_code_agence, COD_AGENCIA),
                PROV_SERV_DESTINO = ISNULL(@p_prov_serv_destino, PROV_SERV_DESTINO),
                IND_RELACION = CASE
                    WHEN @p_statut_clt = 'ACTIF' THEN 'C'
                    WHEN @p_statut_clt = 'INACTIF' THEN 'F'
                    WHEN @p_statut_clt = 'A' THEN 'C'
                    WHEN @p_statut_clt = 'I' THEN 'F'
                    ELSE IND_RELACION
                END
            WHERE COD_EMPRESA = @p_cod_empresa AND COD_CLIENTE = @p_cod_cliente;
        END
        ELSE
        BEGIN
            -- INSERT si le client n'existe pas
            INSERT INTO [CL].[CL_CLIENTES]
                (COD_EMPRESA, COD_CLIENTE, CAT_CLIENTE, NOM_CLIENTE, IND_PERSONA,
                 FEC_INGRESO, TEL_PRINCIPAL, TEL_OTRO, IND_RELACION, COD_AGENCIA,
                 PROV_SERV_DESTINO)
            VALUES
                (@p_cod_empresa, @p_cod_cliente,
                 @v_cat_cliente, -- Catégorie validée
                 @p_nom_cliente,
                 'F', -- Personne physique par défaut
                 GETDATE(), -- Date d'entrée = aujourd'hui
                 @p_tel_principal,
                 @p_tel_otro,
                 CASE
                    WHEN @p_statut_clt = 'ACTIF' OR @p_statut_clt = 'A' THEN 'C'
                    WHEN @p_statut_clt = 'INACTIF' OR @p_statut_clt = 'I' THEN 'F'
                    ELSE 'C' -- Client actif par défaut
                 END,
                 @p_code_agence,
                 @p_prov_serv_destino);
        END

        -- 2. Mise à jour ou création dans CL_PERSONAS_FISICAS
        IF EXISTS (SELECT 1 FROM [CL].[CL_PERSONAS_FISICAS] WHERE COD_EMPRESA = @p_cod_empresa AND COD_CLIENTE = @p_cod_cliente)
        BEGIN
            -- UPDATE si existe
            UPDATE [CL].[CL_PERSONAS_FISICAS]
            SET
                COD_PROFESION = COALESCE(@v_cod_profesion, COD_PROFESION),
                COD_ACTIVIDAD = COALESCE(@v_cod_actividad, COD_ACTIVIDAD),
                COD_SECTOR = COALESCE(@v_cod_sector, COD_SECTOR),
                PRIMER_NOMBRE = ISNULL(@p_prenom_client, PRIMER_NOMBRE),
                PRIMER_APELLIDO = ISNULL(@p_nom_client, PRIMER_APELLIDO),
                EST_CIVIL = ISNULL(@p_est_civil, EST_CIVIL),
                IND_SEXO = ISNULL(@p_ind_sexo, IND_SEXO),
                LUGAR_NACIMIENTO = ISNULL(@p_lieux_naiss, LUGAR_NACIMIENTO),
                NACIONALIDAD = ISNULL(@p_nationalite, NACIONALIDAD),
                NUM_HIJOS = ISNULL(@p_nbr_enfant, NUM_HIJOS),
                TENENCIA_VIVIENDA = CASE
                    WHEN @p_type_habit = 'PROPRIETAIRE' THEN 'PR'
                    WHEN @p_type_habit = 'LOCATAIRE' THEN 'AL'
                    WHEN LEN(@p_type_habit) <= 2 THEN @p_type_habit
                    ELSE TENENCIA_VIVIENDA
                END,
                ANTIGUEDAD_RESIDENCIA = ISNULL(@p_nbr_annee, ANTIGUEDAD_RESIDENCIA),
                TENENCIA_PUESTO = CASE
                    WHEN @p_type_entre = 'PERMANENT' THEN 'PR'
                    WHEN @p_type_entre = 'TEMPORAIRE' THEN 'AL'
                    WHEN LEN(@p_type_entre) <= 2 THEN @p_type_entre
                    ELSE TENENCIA_PUESTO
                END,
                ANTIGUEDAD_PUESTO = ISNULL(@p_nbr_annee2, ANTIGUEDAD_PUESTO),
                COD_CTE_CONYUGE = ISNULL(@p_conjoint, COD_CTE_CONYUGE)
            WHERE COD_EMPRESA = @p_cod_empresa AND COD_CLIENTE = @p_cod_cliente;
        END
        ELSE
        BEGIN
            -- INSERT si n'existe pas
            INSERT INTO [CL].[CL_PERSONAS_FISICAS]
                (COD_EMPRESA, COD_CLIENTE, COD_PROFESION, COD_ACTIVIDAD, COD_SECTOR,
                 PRIMER_NOMBRE, PRIMER_APELLIDO, EST_CIVIL, IND_SEXO,
                 LUGAR_NACIMIENTO, NACIONALIDAD, NUM_HIJOS, TENENCIA_VIVIENDA,
                 ANTIGUEDAD_RESIDENCIA, TENENCIA_PUESTO, ANTIGUEDAD_PUESTO, COD_CTE_CONYUGE)
            VALUES
                (@p_cod_empresa, @p_cod_cliente, @v_cod_profesion, @v_cod_actividad, @v_cod_sector,
                 @p_prenom_client, @p_nom_client,
                 ISNULL(@p_est_civil, 'S'), -- Célibataire par défaut
                 ISNULL(@p_ind_sexo, 'M'), -- Masculin par défaut
                 @p_lieux_naiss, @p_nationalite, @p_nbr_enfant,
                 CASE
                    WHEN @p_type_habit = 'PROPRIETAIRE' THEN 'PR'
                    WHEN @p_type_habit = 'LOCATAIRE' THEN 'AL'
                    WHEN LEN(@p_type_habit) <= 2 THEN @p_type_habit
                    ELSE NULL
                 END,
                 @p_nbr_annee,
                 CASE
                    WHEN @p_type_entre = 'PERMANENT' THEN 'PR'
                    WHEN @p_type_entre = 'TEMPORAIRE' THEN 'AL'
                    WHEN LEN(@p_type_entre) <= 2 THEN @p_type_entre
                    ELSE NULL
                 END,
                 @p_nbr_annee2, @p_conjoint);
        END

        -- 3. FIXED: Mise à jour de la table CL_ID_CLIENTES
        IF @p_num_id IS NOT NULL AND @p_type_piece IS NOT NULL
        BEGIN
            -- Vérifier si le type de pièce existe
            IF EXISTS (SELECT 1 FROM [CL].[CL_TIPOS_ID] WHERE COD_EMPRESA = @p_cod_empresa AND COD_TIPO_ID = @p_type_piece)
            BEGIN
                -- Check if there's ANY record for this client and document type
                IF EXISTS (SELECT 1 FROM [CL].[CL_ID_CLIENTES]
                          WHERE COD_EMPRESA = @p_cod_empresa
                          AND COD_CLIENTE = @p_cod_cliente
                          AND COD_TIPO_ID = @p_type_piece)
                BEGIN
                    -- UPDATE the existing record (there should be only one per client/doc type)
                    -- This will update both NUM_ID and FEC_VENCIM
                    UPDATE [CL].[CL_ID_CLIENTES]
                    SET NUM_ID = @p_num_id,
                        FEC_VENCIM = @p_fec_vencim
                    WHERE COD_EMPRESA = @p_cod_empresa
                    AND COD_CLIENTE = @p_cod_cliente
                    AND COD_TIPO_ID = @p_type_piece;
                END
                ELSE
                BEGIN
                    -- INSERT a new record only if no record exists for this client and document type
                    INSERT INTO [CL].[CL_ID_CLIENTES] (COD_EMPRESA, COD_CLIENTE, COD_TIPO_ID, NUM_ID, FEC_VENCIM)
                    VALUES (@p_cod_empresa, @p_cod_cliente, @p_type_piece, @p_num_id, @p_fec_vencim);
                END
            END
            -- Si le type de pièce n'existe pas, on ignore silencieusement
        END

        -- 4. Mise à jour ou création dans CL_DATOS_ASOCIADO
        IF EXISTS (SELECT 1 FROM [CL].[CL_DATOS_ASOCIADO] WHERE COD_EMPRESA = @p_cod_empresa AND COD_CLIENTE = @p_cod_cliente)
        BEGIN
            -- UPDATE si existe
            UPDATE [CL].[CL_DATOS_ASOCIADO]
            SET
                NOM_BENEFICIARIO = ISNULL(@p_nom_beneficiario, NOM_BENEFICIARIO),
                RELAC_BENEFICIARIO = ISNULL(@p_relac_beneficiario, RELAC_BENEFICIARIO),
                FECH_NACIMIENTO = ISNULL(@p_fech_nacimiento, FECH_NACIMIENTO),
                IND_ESTADO = CASE
                    WHEN @p_statut_clt = 'ACTIF' OR @p_statut_clt = 'A' THEN 'A'
                    WHEN @p_statut_clt = 'INACTIF' OR @p_statut_clt = 'I' THEN 'I'
                    ELSE IND_ESTADO
                END
            WHERE COD_EMPRESA = @p_cod_empresa AND COD_CLIENTE = @p_cod_cliente;
        END
        ELSE IF @p_nom_beneficiario IS NOT NULL OR @p_fech_nacimiento IS NOT NULL
        BEGIN
       -- INSERT seulement si on a des données à insérer
            INSERT INTO [CL].[CL_DATOS_ASOCIADO]
                (COD_EMPRESA, COD_CLIENTE, IND_ESTADO, FECH_INGRESO,
                 NOM_BENEFICIARIO, RELAC_BENEFICIARIO, FECH_NACIMIENTO)
            VALUES
                (@p_cod_empresa, @p_cod_cliente,
                 CASE
                    WHEN @p_statut_clt = 'ACTIF' OR @p_statut_clt = 'A' THEN 'A'
                    WHEN @p_statut_clt = 'INACTIF' OR @p_statut_clt = 'I' THEN 'I'
                    ELSE 'A' -- Actif par défaut
                 END,
                 GETDATE(), -- Date d'entrée
                 @p_nom_beneficiario, @p_relac_beneficiario, @p_fech_nacimiento);
        END

        -- 5. Mise à jour de la table CL_DIR_CLIENTES (si elle existe)
        IF @p_det_direccion IS NOT NULL
        BEGIN
            -- Utiliser le code pays fourni ou 'GN' par défaut (sans vérifier la table CF_PAISES)
            DECLARE @v_cod_pais VARCHAR(5) = ISNULL(@p_pays, 'GN');

            -- 05/12/2026 : sous-préfecture fournie -> le trio (préfecture, sous-préfecture, district)
            -- qui sera écrit doit exister dans PA.PA_DISTRITOS, sinon rien n'est modifié.
            IF @p_cod_canton IS NOT NULL
            BEGIN
                DECLARE @v_prov_finale VARCHAR(20) = @p_cod_provincia;
                DECLARE @v_dist_final VARCHAR(100) = @p_district;

                SELECT TOP 1
                    @v_prov_finale = ISNULL(@p_cod_provincia, COD_PROVINCIA),
                    @v_dist_final = ISNULL(@p_district, COD_DISTRITO)
                FROM [CL].[CL_DIR_CLIENTES]
                WHERE COD_EMPRESA = @p_cod_empresa
                AND COD_CLIENTE = @p_cod_cliente
                ORDER BY COD_DIRECCION;

                IF NOT EXISTS (SELECT 1 FROM [PA].[PA_DISTRITOS]
                               WHERE COD_PAIS = @v_cod_pais
                               AND COD_PROVINCIA = @v_prov_finale
                               AND COD_CANTON = @p_cod_canton
                               AND COD_DISTRITO = @v_dist_final)
                BEGIN
                    RAISERROR('Sous-prefecture refusee : le district %s n''existe pas dans la sous-prefecture %s de la prefecture %s.',
                              16, 1, @v_dist_final, @p_cod_canton, @v_prov_finale);
                END
            END

            -- Vérifier si une adresse existe déjà pour ce client (peu importe le COD_DIRECCION)
            IF EXISTS (SELECT TOP 1 1 FROM [CL].[CL_DIR_CLIENTES]
                      WHERE COD_EMPRESA = @p_cod_empresa
                      AND COD_CLIENTE = @p_cod_cliente)
            BEGIN
                -- UPDATE de la première adresse trouvée
                UPDATE [CL].[CL_DIR_CLIENTES]
                SET
                    DET_DIRECCION = LEFT(@p_det_direccion, 80), -- Limite à 80 caractères
                    COD_PROVINCIA = ISNULL(@p_cod_provincia, COD_PROVINCIA),
                    COD_CANTON = ISNULL(@p_cod_canton, COD_CANTON), -- 05/12/2026
                    COD_DISTRITO = ISNULL(@p_district, COD_DISTRITO),
                    COD_PAIS = @v_cod_pais
                WHERE COD_EMPRESA = @p_cod_empresa
                AND COD_CLIENTE = @p_cod_cliente
                AND COD_DIRECCION = (
                    -- Prendre le premier COD_DIRECCION existant
                    SELECT TOP 1 COD_DIRECCION
                    FROM [CL].[CL_DIR_CLIENTES]
                    WHERE COD_EMPRESA = @p_cod_empresa
                    AND COD_CLIENTE = @p_cod_cliente
                    ORDER BY COD_DIRECCION
                );
            END
            ELSE
            BEGIN
                -- Insérer si aucune adresse n'existe
                INSERT INTO [CL].[CL_DIR_CLIENTES]
                    (COD_EMPRESA, COD_CLIENTE, COD_DIRECCION, COD_PAIS,
                     COD_PROVINCIA, COD_DISTRITO, DET_DIRECCION)
                VALUES
                    (@p_cod_empresa, @p_cod_cliente, '1', -- Utiliser '1' comme standard
                     @v_cod_pais, @p_cod_provincia,
                     ISNULL(@p_district, '00001'), -- District par défaut si non fourni
                     LEFT(@p_det_direccion, 80));

                -- 05/12/2026 : l'insertion reste celle d'origine ; la sous-préfecture n'est posée
                -- que si elle a été fournie.
                IF @p_cod_canton IS NOT NULL
                    UPDATE [CL].[CL_DIR_CLIENTES]
                    SET COD_CANTON = @p_cod_canton
                    WHERE COD_EMPRESA = @p_cod_empresa
                    AND COD_CLIENTE = @p_cod_cliente
                    AND COD_DIRECCION = '1';
            END
        END

        COMMIT TRANSACTION;

    END TRY
    BEGIN CATCH
        IF @@TRANCOUNT > 0
            ROLLBACK TRANSACTION;

        SET @p_result_code = ERROR_NUMBER();
        SET @p_result_message = ERROR_MESSAGE();

        -- Information additionnelle pour le debug
        IF ERROR_MESSAGE() LIKE '%FK_CL_ID_CL_VS_CL_CLIEN%'
        BEGIN
            SET @p_result_message = 'Le client ' + @p_cod_cliente + ' n''existe pas dans CL_CLIENTES. ' + ERROR_MESSAGE();
        END
        ELSE IF ERROR_MESSAGE() LIKE '%FK_CL_PERSO%'
        BEGIN
            SET @p_result_message = 'Erreur de référence dans CL_PERSONAS_FISICAS. ' + ERROR_MESSAGE();
        END
        ELSE IF ERROR_MESSAGE() LIKE '%FK_%'
        BEGIN
            SET @p_result_message = 'Erreur de référence: Un code fourni n''existe pas dans les tables de référence. ' + ERROR_MESSAGE();
        END

    END CATCH
END
GO

-- =====================================================================================
-- Essais (à lancer à la main, sur la copie de sauvegarde d'abord)
-- =====================================================================================
-- 1. Le paramètre est bien là (digi lit exactement ceci) :
-- SELECT name FROM sys.parameters
-- WHERE object_id = OBJECT_ID('CL.SP_UPDATE_FICHE_SIGNALETIQUE_CLIENT') AND name = '@p_cod_canton';

-- 2. Avant / après sur le membre du cas réel :
-- SELECT COD_CLIENTE, COD_DIRECCION, COD_PAIS, COD_PROVINCIA, COD_CANTON, COD_DISTRITO, DET_DIRECCION
-- FROM CL.CL_DIR_CLIENTES WHERE COD_EMPRESA = '00000' AND COD_CLIENTE = '51300001095';

-- 3. Adresses dont le trio n'existe pas dans le référentiel (état des lieux, lecture seule) :
-- SELECT COUNT(*) FROM CL.CL_DIR_CLIENTES d
-- WHERE NOT EXISTS (SELECT 1 FROM PA.PA_DISTRITOS p
--                   WHERE p.COD_PAIS = d.COD_PAIS AND p.COD_PROVINCIA = d.COD_PROVINCIA
--                   AND p.COD_CANTON = d.COD_CANTON AND p.COD_DISTRITO = d.COD_DISTRITO);
