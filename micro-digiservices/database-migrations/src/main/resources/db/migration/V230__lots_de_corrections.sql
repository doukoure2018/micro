-- =====================================================================================
-- V230 : les lots de corrections importes par le DA, leur suivi et leurs relances
-- Demande DSIG du 2026-12-02 (proposition https://claude.ai/artifact/DmcHTUMeKScgL1B8GU3gVk)
-- =====================================================================================
--
-- Jusqu'ici digi ne voyait une fiche a corriger que lorsqu'un agent la saisissait : aucune
-- liste de depart, donc ni reste a faire, ni delai, ni relance (1 242 fiches en attente depuis
-- 106 jours en moyenne au 02/12/2026). Le DA importe desormais la liste des personnes
-- physiques a corriger : un import = un lot, suivi fiche par fiche jusqu'a SAF.
--
-- L'etat d'une fiche en cours n'est PAS stocke ici : il se lit dans personne_physique
-- (correction_statut), que le circuit de correction existant tient deja. Seule la FIN d'une
-- fiche est figee (validee dans SAF, ou ecartee avec motif), pour qu'un lot termine le reste.

-- ------------------------------------------------------------------------------ les lots
CREATE TABLE IF NOT EXISTS correction_lot (
    id                  BIGSERIAL    PRIMARY KEY,
    agence_id           BIGINT       NOT NULL,
    delegation_id       BIGINT,
    importe_par_user_id BIGINT       NOT NULL,
    importe_par_nom     VARCHAR(150),
    nom_fichier         VARCHAR(255),
    date_import         TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    nb_lignes           INTEGER      NOT NULL DEFAULT 0,
    nb_acceptees        INTEGER      NOT NULL DEFAULT 0,
    nb_refusees         INTEGER      NOT NULL DEFAULT 0,
    statut              VARCHAR(20)  NOT NULL DEFAULT 'EN_COURS' CHECK (statut IN ('EN_COURS', 'TERMINE')),
    date_fin            TIMESTAMP
);

-- La regle « un lot a la fois » tenue par la base : deux imports simultanes du meme DA ne
-- peuvent pas ouvrir deux lots.
CREATE UNIQUE INDEX IF NOT EXISTS ux_correction_lot_ouvert ON correction_lot (agence_id) WHERE statut = 'EN_COURS';
CREATE INDEX IF NOT EXISTS idx_correction_lot_delegation ON correction_lot (delegation_id, statut);

COMMENT ON TABLE correction_lot IS
    'V230 : un import Excel de personnes physiques a corriger, fait par un DA. Un seul lot EN_COURS par agence ; TERMINE quand chaque fiche est validee dans SAF ou ecartee avec motif.';

-- ---------------------------------------------------------------------------- les fiches
CREATE TABLE IF NOT EXISTS correction_lot_fiche (
    id                 BIGSERIAL    PRIMARY KEY,
    lot_id             BIGINT       NOT NULL REFERENCES correction_lot (id) ON DELETE CASCADE,
    cod_cliente        VARCHAR(20)  NOT NULL,
    code_ps            VARCHAR(10)  NOT NULL,           -- point de service SAF du membre = 3 premiers chiffres
    nom_membre         VARCHAR(150),
    observation        VARCHAR(500),                    -- ce qui est a corriger, si le fichier le dit
    saf_verifie        BOOLEAN      NOT NULL DEFAULT FALSE,  -- faux = accepte sous reserve (SAF indisponible)
    etat_final         VARCHAR(20)  CHECK (etat_final IN ('VALIDEE', 'ECARTEE')),
    date_fin           TIMESTAMP,
    valide_par_user_id BIGINT,
    motif_ecart        VARCHAR(40),
    commentaire_ecart  VARCHAR(300),
    ecarte_par_user_id BIGINT,
    CONSTRAINT ux_correction_lot_fiche UNIQUE (lot_id, cod_cliente)
);

CREATE INDEX IF NOT EXISTS idx_correction_lot_fiche_client ON correction_lot_fiche (cod_cliente);
CREATE INDEX IF NOT EXISTS idx_correction_lot_fiche_ps ON correction_lot_fiche (code_ps, etat_final);

COMMENT ON TABLE correction_lot_fiche IS
    'V230 : une personne physique a corriger dans un lot. etat_final nul = en cours (etat lu dans personne_physique.correction_statut) ; VALIDEE = validee dans SAF apres l''import ; ECARTEE = sortie du lot par le DA avec motif.';

-- ------------------------------------------------------------------- les motifs d'ecart
CREATE TABLE IF NOT EXISTS correction_lot_motif_ecart (
    code    VARCHAR(40)  PRIMARY KEY,
    libelle VARCHAR(140) NOT NULL,
    ordre   INT          NOT NULL DEFAULT 0,
    actif   BOOLEAN      NOT NULL DEFAULT TRUE
);

INSERT INTO correction_lot_motif_ecart (code, libelle, ordre) VALUES
    ('DECEDE',         'Membre décédé',                        10),
    ('COMPTE_CLOTURE', 'Compte clôturé',                       20),
    ('INTROUVABLE',    'Membre introuvable',                   30),
    ('DEJA_CONFORME',  'Fiche déjà conforme dans SAF',         40),
    ('INCONNU_SAF',    'Numéro de membre inconnu de SAF',      50)
ON CONFLICT (code) DO NOTHING;

-- ------------------------------------------------------------- les reglages de la DSIG
CREATE TABLE IF NOT EXISTS correction_lot_parametre (
    id                SMALLINT  PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    jours_surveiller  INT       NOT NULL DEFAULT 15,
    pct_surveiller    INT       NOT NULL DEFAULT 50,
    jours_retard      INT       NOT NULL DEFAULT 30,
    jours_critique    INT       NOT NULL DEFAULT 45,
    plafond_lot       INT       NOT NULL DEFAULT 1000,
    jours_sans_import INT       NOT NULL DEFAULT 30,
    modifie_par       VARCHAR(150),
    modifie_le        TIMESTAMP
);
INSERT INTO correction_lot_parametre (id) VALUES (1) ON CONFLICT (id) DO NOTHING;

COMMENT ON TABLE correction_lot_parametre IS
    'V230 : paliers de retard et plafond d''un lot (arbitrages du 02/12/2026 : J+15 a surveiller sous 50 %, J+30 en retard, J+45 critique, 1 000 fiches par lot).';

-- ------------------------------------------------- les relances deja parties (une par palier)
CREATE TABLE IF NOT EXISTS correction_lot_relance (
    lot_id     BIGINT      NOT NULL REFERENCES correction_lot (id) ON DELETE CASCADE,
    palier     VARCHAR(20) NOT NULL,
    date_envoi TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (lot_id, palier)
);

-- ----------------------------------------------------------------------- les habilitations
INSERT INTO habilitation_rubrique (code, libelle, famille, ordre) VALUES
    ('CORRECTIONS_IMPORT',   'Import des personnes physiques à corriger (lot du DA)',      'Clients', 51),
    ('CORRECTIONS_SUIVI',    'Suivi des lots de corrections',                              'Clients', 52),
    ('COURRIEL_CORRECTIONS', 'Courriel du lundi sur les lots de corrections (directions)', 'Clients', 53)
ON CONFLICT (code) DO NOTHING;

INSERT INTO habilitation_role_rubrique (role, service, rubrique_code) VALUES
    ('DA',      '*',           'CORRECTIONS_IMPORT'),
    ('DA',      '*',           'CORRECTIONS_SUIVI'),
    ('DR',      '*',           'CORRECTIONS_SUIVI'),
    ('DG',      '*',           'CORRECTIONS_SUIVI'),
    ('MANAGER', 'DE',          'CORRECTIONS_SUIVI'),
    ('MANAGER', 'DI',          'CORRECTIONS_SUIVI'),
    ('MANAGER', 'DC',          'CORRECTIONS_SUIVI'),
    ('MANAGER', 'Societariat', 'CORRECTIONS_SUIVI'),
    ('DG',      '*',           'COURRIEL_CORRECTIONS'),
    ('MANAGER', 'DE',          'COURRIEL_CORRECTIONS'),
    ('MANAGER', 'DI',          'COURRIEL_CORRECTIONS'),
    ('MANAGER', 'DC',          'COURRIEL_CORRECTIONS')
ON CONFLICT DO NOTHING;

-- La DSIG suit et recoit le courriel : departements operationnel et responsable.
INSERT INTO habilitation_departement_rubrique (departement_id, rubrique_code)
SELECT d.id, r.code
  FROM habilitation_departement d
 CROSS JOIN (VALUES ('CORRECTIONS_SUIVI'), ('COURRIEL_CORRECTIONS')) AS r(code)
 WHERE d.service = 'DSIG' AND d.code IN ('OPERATIONNEL', 'RESPONSABLE')
ON CONFLICT DO NOTHING;
