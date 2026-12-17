-- V242 : rétablissement d'un crédit clôturé avec reste dû (lot 2).
--
-- Digi ÉCRIT dans SAF (PR.PR_CREDITOS : MON_SALDO = capital des échéances ouvertes, IND_ESTADO
-- C -> D), un crédit à la fois. Chaque rétablissement laisse ici une ligne définitive, posée
-- AVANT l'écriture : elle porte la photo du crédit tel que SAF le montrait, ce qui permettra
-- de le remettre à son état initial (lot 3).

CREATE TABLE credit_cloture_retablissement (
    id                    BIGSERIAL PRIMARY KEY,
    anomalie_id           BIGINT REFERENCES credit_cloture_anomalie (id),
    cod_agencia           VARCHAR(5)   NOT NULL,
    num_credito           BIGINT       NOT NULL,
    cod_cliente           VARCHAR(20),
    nom_cliente           VARCHAR(150),
    -- EN_COURS : photo prise, écriture SAF demandée ; RETABLI : écrit et relu ; ECHEC : rien
    -- n'a été écrit ; A_VERIFIER : SAF n'a pas répondu et la relecture n'a pas tranché ;
    -- ANNULE : remis à l'état initial (lot 3).
    statut                VARCHAR(12)  NOT NULL DEFAULT 'EN_COURS',
    -- L'état initial, tel que SAF le montrait juste avant l'écriture
    etat_avant            VARCHAR(2)   NOT NULL,
    solde_avant           NUMERIC(20,2) NOT NULL,
    fec_cancelacion_avant DATE,
    nb_echeances          INTEGER      NOT NULL,
    capital_ouvert        NUMERIC(20,2) NOT NULL,
    interets_ouverts      NUMERIC(20,2) NOT NULL,
    reste_total           NUMERIC(20,2) NOT NULL,
    nb_recus              INTEGER      NOT NULL DEFAULT 0,
    -- Le dossier SAF complet au moment de la photo (crédit, échéances ouvertes, reçus)
    photo                 JSONB        NOT NULL,
    -- Ce que digi a écrit, puis ce que SAF montre à la relecture
    etat_ecrit            VARCHAR(2)   NOT NULL,
    solde_ecrit           NUMERIC(20,2) NOT NULL,
    etat_relu             VARCHAR(2),
    solde_relu            NUMERIC(20,2),
    refinancement_leve    BOOLEAN      NOT NULL DEFAULT FALSE,
    motif                 VARCHAR(500) NOT NULL,
    par_user_id           BIGINT       NOT NULL,
    par_nom               VARCHAR(150),
    erreur                VARCHAR(500),
    created_at            TIMESTAMPTZ  NOT NULL DEFAULT CURRENT_TIMESTAMP,
    termine_at            TIMESTAMPTZ,
    -- Retour à l'état initial (lot 3)
    annule_par_user_id    BIGINT,
    annule_par_nom        VARCHAR(150),
    annule_at             TIMESTAMPTZ,
    annule_motif          VARCHAR(500),
    CONSTRAINT chk_ccr_statut CHECK (statut IN ('EN_COURS', 'RETABLI', 'ECHEC', 'A_VERIFIER', 'ANNULE'))
);

-- Un seul rétablissement vivant par crédit : c'est aussi le verrou contre le double clic.
CREATE UNIQUE INDEX uq_ccr_credit_vivant
    ON credit_cloture_retablissement (cod_agencia, num_credito)
    WHERE statut IN ('EN_COURS', 'RETABLI', 'A_VERIFIER');

CREATE INDEX idx_ccr_created ON credit_cloture_retablissement (created_at DESC);
CREATE INDEX idx_ccr_par ON credit_cloture_retablissement (par_user_id, created_at);

-- L'alerte se referme avec un motif propre quand le crédit est rétabli depuis digi.
ALTER TABLE credit_cloture_anomalie DROP CONSTRAINT chk_cclo_fermeture;
ALTER TABLE credit_cloture_anomalie ADD CONSTRAINT chk_cclo_fermeture CHECK (fermeture_motif IS NULL
    OR fermeture_motif IN ('CORRIGE', 'HORS_PERIMETRE', 'RETABLI'));
