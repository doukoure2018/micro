-- V239 (11/12/2026) : score des directeurs d'agence sur les corrections des personnes physiques.
-- Proposition : https://claude.ai/artifact/MCswGwdLidNQkLcoBTKkVE. Rien ne compte un lot : tout se
-- mesure en fiches, rapportees au stock d'anomalies de l'agence vu par SAF (photo quotidienne).

-- ------------------------------------------- la photo du stock d'anomalies, par point de service SAF
CREATE TABLE IF NOT EXISTS correction_stock_agence (
    jour         DATE         NOT NULL,
    code_ps      VARCHAR(10)  NOT NULL,
    nb_membres   INT          NOT NULL DEFAULT 0,
    nb_anomalies INT          NOT NULL DEFAULT 0,
    detail       JSONB,
    date_copie   TIMESTAMP,
    releve_le    TIMESTAMP    NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (jour, code_ps)
);
COMMENT ON TABLE correction_stock_agence IS
    'V239 : par jour et point de service SAF, le nombre de personnes physiques et celles en anomalie (memes regles que l''alerte « membres en anomalie »), lues sur la sauvegarde SAF. detail = nombre par critere.';

-- ---------------------------------------------------------------- le score calcule chaque nuit
CREATE TABLE IF NOT EXISTS correction_score_da (
    jour                DATE          NOT NULL,
    agence_id           BIGINT        NOT NULL REFERENCES agence (id),
    da_nom              VARCHAR(150),
    periode_debut       DATE          NOT NULL,
    stock_jour          DATE,
    stock_reference     INT,
    stock_actuel        INT,
    importees           INT           NOT NULL DEFAULT 0,
    validees            INT           NOT NULL DEFAULT 0,
    refusees_import     INT           NOT NULL DEFAULT 0,
    deja_conformes      INT           NOT NULL DEFAULT 0,
    delai_pondere       NUMERIC(7,1),
    a_valider           INT           NOT NULL DEFAULT 0,
    a_valider_anciennes INT           NOT NULL DEFAULT 0,
    a_valider_age_max   INT,
    validees_7j         INT           NOT NULL DEFAULT 0,
    lots                INT           NOT NULL DEFAULT 0,
    taille_mediane      NUMERIC(8,1),
    couverture_pct      NUMERIC(6,1),
    assainissement_pct  NUMERIC(6,1),
    reactivite_pct      NUMERIC(6,1),
    qualite_pct         NUMERIC(6,1),
    signal_petits_lots  BOOLEAN       NOT NULL DEFAULT FALSE,
    pts_assainissement  NUMERIC(5,1),
    pts_couverture      NUMERIC(5,1),
    pts_delai           NUMERIC(5,1),
    pts_reactivite      NUMERIC(5,1),
    pts_qualite         NUMERIC(5,1),
    score               NUMERIC(5,1),
    classe              CHAR(1)       NOT NULL DEFAULT 'N',
    motif_non_note      VARCHAR(120),
    calcule_le          TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (jour, agence_id)
);
COMMENT ON TABLE correction_score_da IS
    'V239 : score /100 du directeur d''agence sur les corrections, par jour et agence, periode glissante. Classes A (>= 80), B (>= 60), C (>= 40), D, N = non note (stock de reference sous le seuil ou photo SAF absente).';

-- ------------------------------------------------------------------- les reglages du score
ALTER TABLE correction_lot_parametre
    ADD COLUMN IF NOT EXISTS score_periode_jours        INT NOT NULL DEFAULT 90,
    ADD COLUMN IF NOT EXISTS score_poids_assainissement INT NOT NULL DEFAULT 40,
    ADD COLUMN IF NOT EXISTS score_poids_couverture     INT NOT NULL DEFAULT 20,
    ADD COLUMN IF NOT EXISTS score_poids_delai          INT NOT NULL DEFAULT 20,
    ADD COLUMN IF NOT EXISTS score_poids_reactivite     INT NOT NULL DEFAULT 10,
    ADD COLUMN IF NOT EXISTS score_poids_qualite        INT NOT NULL DEFAULT 10,
    ADD COLUMN IF NOT EXISTS score_delai_plein_jours    INT NOT NULL DEFAULT 7,
    ADD COLUMN IF NOT EXISTS score_delai_nul_jours      INT NOT NULL DEFAULT 30,
    ADD COLUMN IF NOT EXISTS score_qualite_pleine_pct   INT NOT NULL DEFAULT 5,
    ADD COLUMN IF NOT EXISTS score_qualite_nulle_pct    INT NOT NULL DEFAULT 30,
    ADD COLUMN IF NOT EXISTS score_reactivite_jours     INT NOT NULL DEFAULT 2,
    ADD COLUMN IF NOT EXISTS score_stock_min            INT NOT NULL DEFAULT 10,
    ADD COLUMN IF NOT EXISTS score_petits_lots_pct      INT NOT NULL DEFAULT 5,
    ADD COLUMN IF NOT EXISTS score_petits_lots_reste    INT NOT NULL DEFAULT 50;
