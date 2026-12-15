-- =====================================================================================
-- V240 : crédits clôturés avec reste dû — détection, alerte, suivi (DSIG, 15/12/2026)
-- =====================================================================================
--
-- SAF2000 clôture un crédit (état C, MON_SALDO = 0) lors d'un paiement qui ne couvre pas la
-- somme due, que ce soit par le prélèvement automatique (PR_BIT_PAGO_MASIVO) ou par un paiement
-- ordinaire. Le crédit sort du portefeuille et du PAR, mais son plan de paiement garde des
-- échéances ouvertes : l'argent n'a jamais été encaissé.
--
-- Mesure du 15/12/2026 : 3 680 crédits clôturés entre 2022 et 2026 avec un reste dû supérieur à
-- 1 000 GNF, pour 3,26 milliards GNF, dont 874 avec du capital non remboursé (1,39 milliard).
-- Le flux continue : 20 à 35 nouveaux cas par mois. Juste après la clôture, l'argent est
-- souvent encore sur le compte de remboursement : la détection rapide permet de régulariser.
-- Cette alerte est un palliatif en attendant un correctif de l'éditeur.
--
-- Même dispositif que les comptes mal adossés (V196, V197, V199, V200, V203) : la surveillance
-- lit la PRODUCTION toutes les heures, et ce journal retient ce qui est déjà connu pour que le
-- courriel ne signale que le nouveau.
--
-- Une différence de fond : la date de départ de la surveillance est FIXE (réglage
-- credit.cloture.date-debut). Une fenêtre glissante ferait sortir de la liste SAF des crédits
-- toujours en anomalie, que le passage suivant refermerait à tort comme « corrigés ». Une ligne
-- n'est donc fermée que si le crédit n'est plus en anomalie dans SAF : plan soldé, ou crédit
-- rouvert.

CREATE TABLE IF NOT EXISTS credit_cloture_anomalie (
    id                   BIGSERIAL     PRIMARY KEY,

    -- Le crédit concerné (identifiants SAF, pas de FK possible)
    cod_agencia          VARCHAR(5)    NOT NULL,
    num_credito          BIGINT        NOT NULL,
    cod_cliente          VARCHAR(20),
    nom_cliente          VARCHAR(150),
    des_agencia          VARCHAR(100),
    tip_credito          INTEGER,
    mon_credito          NUMERIC(20,2),
    fec_apertura         DATE,
    fec_vencimiento      DATE,
    fec_cancelacion      DATE,                    -- la date où SAF a clôturé le crédit
    id_cuenta            VARCHAR(40),             -- le compte de remboursement

    -- Ce que le plan garde ouvert (échéances à l'état A, hors échéance 0)
    nb_echeances         INTEGER,
    reste_capital        NUMERIC(20,2),
    reste_interets       NUMERIC(20,2),
    reste_autres         NUMERIC(20,2),           -- commissions et assurance
    reste_total          NUMERIC(20,2),

    -- Ce qui a été réellement payé, et comment le crédit a été clôturé
    capital_paye         NUMERIC(20,2),
    nb_paiements         INTEGER,
    type_derniere_op     INTEGER,                 -- code SAF brut (4 paiement, 40 remboursement total...)
    date_derniere_op     DATE,
    montant_derniere_op  NUMERIC(20,2),
    agence_derniere_op   VARCHAR(5),
    prelevement_du       NUMERIC(20,2),           -- dernière ligne de PR_BIT_PAGO_MASIVO
    prelevement_paye     NUMERIC(20,2),
    credit_suivant       BIGINT,                  -- autre crédit du client ouvert à ±15 jours
    solde_compte_remb    NUMERIC(20,2),           -- solde disponible du compte au dernier passage

    -- Le classement et les deux indicateurs
    famille              VARCHAR(30)   NOT NULL,
    prelevement_partiel  BOOLEAN       NOT NULL DEFAULT FALSE,
    recuperable_sur_compte BOOLEAN     NOT NULL DEFAULT FALSE,
    -- Vrai quand la ligne relève du courriel : famille alertée, et pour les intérêts seuls, un
    -- reste au-dessus du seuil d'alerte. Calculé par le service à chaque passage, à partir des
    -- réglages : c'est lui qui définit « à traiter » à l'écran et dans la relance.
    a_traiter            BOOLEAN       NOT NULL DEFAULT FALSE,

    -- À qui le crédit est imputable
    saisi_par            VARCHAR(40),             -- COD_USUARIO, l'usager SAF qui a saisi le crédit
    nom_saisi_par        VARCHAR(150),
    date_saisie          TIMESTAMP,               -- FEC_ADICION
    agent_credit         VARCHAR(40),             -- COD_OFICIAL
    nom_agent_credit     VARCHAR(150),

    -- Vie de la ligne
    detecte_at           TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    dernier_vu_at        TIMESTAMPTZ   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    famille_changee_at   TIMESTAMPTZ,
    signale_at           TIMESTAMPTZ,             -- NULL = jamais signalée par courriel
    corrige_at           TIMESTAMPTZ,             -- la ligne est fermée
    fermeture_motif      VARCHAR(20),             -- CORRIGE ou HORS_PERIMETRE

    -- La preuve de ce qu'était l'anomalie à la fermeture. Écrite UNE fois, jamais réécrite :
    -- c'est l'erreur que V193 a dû réparer sur les crédits négatifs.
    reste_a_la_correction   NUMERIC(20,2),
    famille_a_la_correction VARCHAR(30),

    -- Vérification à la demande depuis l'écran
    verifie_saf_at          TIMESTAMPTZ,
    verification_conclusion VARCHAR(30),

    -- Suivi : digi ne régularise pas SAF, il note qui s'en occupe
    traite_par_user_id   BIGINT        REFERENCES users(user_id),
    traite_at            TIMESTAMPTZ,
    commentaire          VARCHAR(500),

    -- Relance : une même ligne n'est rappelée qu'une fois par semaine
    derniere_relance_at  TIMESTAMPTZ,
    nb_relances          INTEGER       NOT NULL DEFAULT 0,

    CONSTRAINT chk_cclo_famille CHECK (famille IN
        ('REFINANCEMENT_PROBABLE', 'CLOTURE_SANS_PAIEMENT', 'CAPITAL_NON_REMBOURSE',
         'INTERETS_NON_ENCAISSES', 'PLAN_NON_MIS_A_JOUR')),
    CONSTRAINT chk_cclo_fermeture CHECK (fermeture_motif IS NULL
        OR fermeture_motif IN ('CORRIGE', 'HORS_PERIMETRE'))
);

-- Une seule ligne ouverte par crédit : la clé de rapprochement entre deux passages.
CREATE UNIQUE INDEX IF NOT EXISTS uq_credit_cloture_anomalie_ouverte
    ON credit_cloture_anomalie (cod_agencia, num_credito) WHERE corrige_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_credit_cloture_anomalie_famille
    ON credit_cloture_anomalie (famille) WHERE corrige_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_credit_cloture_anomalie_saisi_par
    ON credit_cloture_anomalie (saisi_par) WHERE corrige_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_credit_cloture_anomalie_detecte
    ON credit_cloture_anomalie (detecte_at DESC);
CREATE INDEX IF NOT EXISTS idx_credit_cloture_anomalie_relance
    ON credit_cloture_anomalie (derniere_relance_at) WHERE corrige_at IS NULL;

COMMENT ON TABLE credit_cloture_anomalie IS
'Credits que SAF a clotures (etat C, solde nul) alors que leur plan de paiement garde un reste du. Journal des cas connus, pour que l''alerte ne signale que le nouveau. Lecture seule sur SAF : digi n''y ecrit jamais.';
COMMENT ON COLUMN credit_cloture_anomalie.famille IS
'Une seule par credit, dans cet ordre : REFINANCEMENT_PROBABLE (autre credit du client ouvert a 15 jours de la cloture), CLOTURE_SANS_PAIEMENT (aucun recu hors decaissement), CAPITAL_NON_REMBOURSE (capital restant et capital paye inferieur au montant octroye), INTERETS_NON_ENCAISSES (capital solde, interets ou frais restants), PLAN_NON_MIS_A_JOUR (tous les autres cas).';
COMMENT ON COLUMN credit_cloture_anomalie.reste_total IS
'Somme de SAL_PRINCIPAL, SAL_INT, SAL_COMISION et SAL_POLIZA sur les SEULES echeances a l''etat A. Sur une echeance a l''etat C ces colonnes reprennent les montants d''origine.';
COMMENT ON COLUMN credit_cloture_anomalie.recuperable_sur_compte IS
'Le solde disponible du compte de remboursement couvrait le reste du au dernier passage : la regularisation est possible tout de suite.';
COMMENT ON COLUMN credit_cloture_anomalie.fermeture_motif IS
'CORRIGE : le credit n''est plus en anomalie dans SAF (plan solde ou credit rouvert). HORS_PERIMETRE : ferme par une verification qui a constate que le credit sort de la regle (cloture avant la date de depart, reste negatif, credit disparu de SAF).';
COMMENT ON COLUMN credit_cloture_anomalie.reste_a_la_correction IS
'Le reste du au moment de la fermeture, fige une fois pour toutes : sans lui, on ne saurait plus ce qui avait ete regularise.';
