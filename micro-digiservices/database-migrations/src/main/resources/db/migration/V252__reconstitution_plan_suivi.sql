-- V252 : reconstitution du plan d'un crédit de SAF, lot 3 : la liste de travail.
--
-- La liste de travail n'est pas une nouvelle détection : ce sont les crédits vivants sans
-- échéancier que digi relève déjà chaque heure (credit_cloture_anomalie, volet SANS_ECHEANCIER,
-- V244). Cette table y ajoute, crédit par crédit, ce que dit le contrôle de la reconstitution
-- (le plan peut-il être reconstitué, et sinon quel contrôle bloque) et la décision d'écarter un
-- crédit de la liste. L'avancement, lui, se lit dans reconstitution_plan (V251).

CREATE TABLE reconstitution_plan_suivi (
    cod_agencia            VARCHAR(10)  NOT NULL,
    num_credito            BIGINT       NOT NULL,
    -- Le dernier contrôle : l'aperçu de la reconstitution, joué sans rien écrire
    -- RECONSTITUABLE : aucun contrôle bloquant, des lignes à écrire ; BLOQUE : au moins un contrôle
    -- bloquant (ou crédit illisible) ; RIEN_A_ECRIRE : le plan est déjà celui que le script produirait.
    verdict                VARCHAR(16),
    nb_bloquants           INTEGER,
    nb_attentions          INTEGER,
    bloquant               VARCHAR(120),          -- le premier contrôle bloquant
    constat                VARCHAR(500),          -- ce qu'il constate
    lignes_ajoutees        INTEGER,
    lignes_modifiees       INTEGER,
    cant_cuotas            INTEGER,
    echeances_selon_duree  INTEGER,               -- ce que la durée du contrat imposerait (information)
    tip_credito            VARCHAR(10),
    mon_saldo              NUMERIC(20,2),         -- le solde de l'anomalie au contrôle : s'il change, le contrôle est rejoué
    controle_at            TIMESTAMPTZ,
    -- Un crédit écarté de la liste par une personne de l'équipe, avec son motif
    ecarte_at              TIMESTAMPTZ,
    ecarte_par_user_id     BIGINT,
    ecarte_par_nom         VARCHAR(150),
    ecarte_motif           VARCHAR(500),
    PRIMARY KEY (cod_agencia, num_credito),
    CONSTRAINT chk_rps_verdict CHECK (verdict IS NULL OR verdict IN ('RECONSTITUABLE', 'BLOQUE', 'RIEN_A_ECRIRE'))
);

CREATE INDEX idx_rps_controle ON reconstitution_plan_suivi (controle_at);
