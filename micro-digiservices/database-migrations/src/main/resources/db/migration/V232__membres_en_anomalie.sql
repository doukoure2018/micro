-- =====================================================================================
-- V232 : membres en anomalie — lot 1, relevé quotidien et courriel (demande du 03/12/2026)
-- =====================================================================================
--
-- Chaque matin, digi lit dans la SAUVEGARDE de SAF les personnes physiques créées depuis le
-- 04/12/2026 et retient celles dont la fiche ne respecte pas les critères de la page BI
-- « Adhésions en anomalie – Personnes physiques ». Chaque membre retenu porte l'usager SAF
-- qui l'a créé : celui du compte le plus ANCIEN du membre (CC.CC_CUENTA_EFECTIVO), figé au
-- premier relevé pour qu'un compte ouvert plus tard par un autre agent ne déplace pas la
-- responsabilité.
--
-- Différence avec les crédits négatifs : un membre reste dans le courriel CHAQUE jour tant
-- que sa fiche n'est pas corrigée. Le journal sert donc à compter les jours et à constater la
-- correction, pas à faire taire le déjà-connu.
--
-- Lecture seule sur SAF : digi n'y écrit jamais.

CREATE TABLE IF NOT EXISTS membre_anomalie (
    id                    BIGSERIAL     PRIMARY KEY,
    cod_cliente           VARCHAR(20)   NOT NULL,
    nom_cliente           VARCHAR(150),
    cod_agence            VARCHAR(5),              -- point de service du membre (CL_CLIENTES.COD_AGENCIA)
    des_agence            VARCHAR(100),
    date_adhesion         DATE,                    -- FEC_INGRESO
    -- Codes séparés par des virgules : NAISSANCE, AGE, TELEPHONE, PIECE, NUMERO_PIECE,
    -- EXPIRATION, PROFESSION, SECTEUR, NOM, NOM_CHIFFRES
    anomalies             VARCHAR(200)  NOT NULL,  -- telles que le dernier relevé les a vues
    anomalies_initiales   VARCHAR(200)  NOT NULL,  -- telles qu'au premier relevé ; jamais réécrites
    -- Le créateur, figé au premier relevé
    cree_par              VARCHAR(40),             -- code de l'usager SAF ; NULL = inconnu
    nom_cree_par          VARCHAR(150),
    source_createur       VARCHAR(10),             -- COMPTE : compte le plus ancien ; PIECE : saisie de la pièce
    num_cuenta            VARCHAR(40),             -- le compte qui a désigné l'usager
    -- Vie de la ligne
    detecte_at            TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    copie_detection       TIMESTAMP,               -- date des données de la sauvegarde lue ce jour-là
    dernier_vu_at         TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    corrige_at            TIMESTAMPTZ,
    copie_correction      TIMESTAMP,               -- la sauvegarde qui a montré la fiche corrigée
    fermeture_motif       VARCHAR(20),             -- CORRIGE : plus aucun défaut ; DISPARU : plus lu dans SAF
    CONSTRAINT chk_membre_anomalie_motif CHECK (fermeture_motif IS NULL OR fermeture_motif IN ('CORRIGE', 'DISPARU')),
    CONSTRAINT chk_membre_anomalie_source CHECK (source_createur IS NULL OR source_createur IN ('COMPTE', 'PIECE'))
);

-- Une seule ligne ouverte par membre : un membre corrigé puis de nouveau fautif rouvre une ligne.
CREATE UNIQUE INDEX IF NOT EXISTS uq_membre_anomalie_ouvert
    ON membre_anomalie (cod_cliente) WHERE corrige_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_membre_anomalie_agence
    ON membre_anomalie (cod_agence) WHERE corrige_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_membre_anomalie_cree_par
    ON membre_anomalie (cree_par) WHERE corrige_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_membre_anomalie_corrige
    ON membre_anomalie (corrige_at DESC) WHERE corrige_at IS NOT NULL;

COMMENT ON TABLE membre_anomalie IS
'Personnes physiques SAF creees depuis le 04/12/2026 dont la fiche ne respecte pas les criteres de la BI, avec l''usager qui les a creees (compte le plus ancien). Une ligne ouverte par membre, fermee quand la sauvegarde montre la fiche corrigee. Lecture seule sur SAF.';
COMMENT ON COLUMN membre_anomalie.cree_par IS
'Usager du compte le plus ancien du membre (CC.CC_CUENTA_EFECTIVO.COD_USUARIO), fige au premier releve ; a defaut de compte, usager qui a saisi la piece d''identite (source_createur = PIECE).';
COMMENT ON COLUMN membre_anomalie.copie_detection IS
'Instant ou la sauvegarde lue a ete prise sur la production : la liste parle de cet instant, pas de l''heure du releve.';

-- Un relevé par passage utile. C'est ce qui permet de reconnaître une sauvegarde non
-- renouvelée (même date de copie que le relevé précédent) et de ne prévenir qu'une fois.
CREATE TABLE IF NOT EXISTS membre_anomalie_releve (
    id              BIGSERIAL    PRIMARY KEY,
    releve_at       TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    statut          VARCHAR(20)  NOT NULL,   -- FAIT : liste relevée ; NON_RENOUVELEE : avertissement envoyé
    date_copie      TIMESTAMP,               -- NULL si la base ne laisse pas lire son historique
    nb_lus          INTEGER,
    nb_anomalies    INTEGER,                 -- membres en anomalie à l'issue du relevé
    nb_nouveaux     INTEGER,
    nb_corriges     INTEGER,
    nb_courriels    INTEGER,
    CONSTRAINT chk_membre_anomalie_releve_statut CHECK (statut IN ('FAIT', 'NON_RENOUVELEE'))
);
CREATE INDEX IF NOT EXISTS idx_membre_anomalie_releve_at ON membre_anomalie_releve (releve_at DESC);

COMMENT ON TABLE membre_anomalie_releve IS
'Un releve des membres en anomalie par sauvegarde lue. date_copie identique au releve precedent = sauvegarde non renouvelee : pas de liste, un avertissement.';

-- -------------------------------------------------------------------------------------
-- La rubrique : qui reçoit le courriel (et, au lot 2, qui voit l'écran)
-- -------------------------------------------------------------------------------------
-- Une rubrique propre plutôt que CREDITS_NEGATIFS : la correction ne se fait pas à la DSIG
-- mais en agence, et la liste des destinataires évoluera autrement (sociétariat, direction
-- commerciale). Au départ la DSIG seule, le temps de confirmer les règles sur quelques jours
-- d'envoi (décision du 03/12/2026) ; l'écran des habilitations ouvre le reste sans migration.
INSERT INTO habilitation_rubrique (code, libelle, famille, ordre) VALUES
    ('ANOMALIES_MEMBRES', 'Membres en anomalie (personnes physiques)', 'SAF et rapprochement', 37)
ON CONFLICT (code) DO NOTHING;

INSERT INTO habilitation_role_rubrique (role, service, rubrique_code) VALUES
    ('SUPER_ADMIN', '*', 'ANOMALIES_MEMBRES')
ON CONFLICT DO NOTHING;

INSERT INTO habilitation_departement_rubrique (departement_id, rubrique_code)
SELECT d.id, 'ANOMALIES_MEMBRES'
  FROM habilitation_departement d
 WHERE d.service = 'DSIG'
   AND d.code IN ('OPERATIONNEL', 'RESPONSABLE')
ON CONFLICT DO NOTHING;
