-- V251 : reconstitution du plan de paiement d'un crédit de SAF (lot 2, l'écriture).
--
-- Digi ÉCRIT dans SAF (PR.PR_PLAN_PAGOS), un crédit à la fois, selon les règles du script V3.6
-- de la DSIG. Chaque reconstitution passe par une DEMANDE, posée ici par une personne de l'équipe
-- opérationnelle avec la photo du crédit (le plan tel que SAF le porte, le plan à écrire, les
-- contrôles), puis par la VALIDATION d'une seconde personne. La ligne est définitive : c'est le
-- journal, et le plan d'avant qu'elle garde permet le retour à l'état initial.

CREATE TABLE reconstitution_plan (
    id                   BIGSERIAL PRIMARY KEY,
    cod_empresa          VARCHAR(10)   NOT NULL,
    cod_agencia          VARCHAR(10)   NOT NULL,
    num_credito          BIGINT        NOT NULL,
    cod_cliente          VARCHAR(30),
    nom_cliente          VARCHAR(150),
    tip_credito          VARCHAR(10),
    -- DEMANDEE : en attente d'une seconde personne ; REFUSEE : écartée avant toute écriture ;
    -- PERIMEE : le crédit a changé dans SAF avant la validation ; EN_COURS : écriture demandée à SAF ;
    -- RECONSTITUE : écrit et relu ; ECHEC : rien n'a été écrit ; A_VERIFIER : SAF n'a pas pu être
    -- relu après l'écriture ; ANNULE : plan remis à son état initial.
    statut               VARCHAR(12)   NOT NULL DEFAULT 'DEMANDEE',
    -- Le crédit tel que SAF le montrait à la demande : l'écriture est refusée s'il a changé
    ind_estado           VARCHAR(5)    NOT NULL,
    mon_credito          NUMERIC(20,2),
    mon_saldo            NUMERIC(20,2) NOT NULL,
    cant_cuotas          INTEGER       NOT NULL,
    nb_mouvements        INTEGER       NOT NULL,
    capital_mouvements   NUMERIC(20,2) NOT NULL,
    interets_mouvements  NUMERIC(20,2) NOT NULL,
    lignes_avant         INTEGER       NOT NULL,
    lignes_apres         INTEGER       NOT NULL,
    lignes_ajoutees      INTEGER       NOT NULL,
    lignes_modifiees     INTEGER       NOT NULL,
    nb_attentions        INTEGER       NOT NULL DEFAULT 0,
    -- Les colonnes de PR.PR_PLAN_PAGOS dans l'ordre de la table, leurs types (N, D, T), puis les
    -- deux plans, une carte « colonne -> valeur en texte » par ligne
    colonnes             JSONB         NOT NULL,
    types_colonnes       JSONB         NOT NULL,
    plan_avant           JSONB         NOT NULL,
    plan_apres           JSONB         NOT NULL,
    controles            JSONB         NOT NULL,
    motif                VARCHAR(500)  NOT NULL,
    demande_par_user_id  BIGINT        NOT NULL,
    demande_par_nom      VARCHAR(150),
    created_at           TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    -- La seconde personne : celle qui valide (et déclenche l'écriture) ou celle qui refuse
    valide_par_user_id   BIGINT,
    valide_par_nom       VARCHAR(150),
    valide_at            TIMESTAMPTZ,
    refuse_par_user_id   BIGINT,
    refuse_par_nom       VARCHAR(150),
    refuse_at            TIMESTAMPTZ,
    refus_motif          VARCHAR(500),
    erreur               VARCHAR(500),
    termine_at           TIMESTAMPTZ,
    -- Retour à l'état initial
    annule_par_user_id   BIGINT,
    annule_par_nom       VARCHAR(150),
    annule_at            TIMESTAMPTZ,
    annule_motif         VARCHAR(500),
    CONSTRAINT chk_rpl_statut CHECK (statut IN ('DEMANDEE', 'REFUSEE', 'PERIMEE', 'EN_COURS', 'RECONSTITUE',
                                                 'ECHEC', 'A_VERIFIER', 'ANNULE')),
    -- Deux personnes : celle qui demande ne valide pas
    CONSTRAINT chk_rpl_deux_personnes CHECK (valide_par_user_id IS NULL OR valide_par_user_id <> demande_par_user_id)
);

-- Une seule reconstitution en cours par crédit : c'est aussi le verrou contre le double clic.
CREATE UNIQUE INDEX uq_rpl_credit_vivant
    ON reconstitution_plan (cod_agencia, num_credito)
    WHERE statut IN ('DEMANDEE', 'EN_COURS', 'A_VERIFIER');

CREATE INDEX idx_rpl_created ON reconstitution_plan (created_at DESC);
CREATE INDEX idx_rpl_valide ON reconstitution_plan (valide_at) WHERE valide_at IS NOT NULL;
