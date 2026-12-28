-- V244 : crédits vivants sans échéancier (DSIG, 28/12/2026)
--
-- Le journal des crédits clôturés avec reste dû (V240) reçoit un second volet. Le premier
-- porte sur des crédits clos (état C, solde nul) dont le plan garde des échéances ouvertes ;
-- le second sur des crédits VIVANTS (état D) qui portent un solde alors que leur plan n'a
-- plus rien à appeler : plus aucune échéance ouverte, des échéances ouvertes à zéro, ou un
-- plan plus court que prévu dont la dernière ligne est déjà échue.
--
-- Mesure du 28/12/2026 sur la production : 342 crédits sans aucune échéance ouverte
-- (1,03 milliard GNF de solde) et 67 plans arrêtés avant le terme. Ces crédits n'ont jamais
-- de retard dans les calculs : le retard se lit sur les échéances.
--
-- Même table, même suivi, même écran : seul le volet change. Les lignes existantes restent
-- au volet CLOTURE par la valeur par défaut, sans réécriture ligne à ligne.

ALTER TABLE credit_cloture_anomalie
    ADD COLUMN volet                VARCHAR(20)   NOT NULL DEFAULT 'CLOTURE',
    ADD COLUMN ind_estado           VARCHAR(2),               -- l'état du crédit dans SAF (D)
    ADD COLUMN mon_saldo            NUMERIC(20,2),            -- le solde que SAF affiche
    ADD COLUMN nb_lignes_plan       INTEGER,                  -- lignes présentes dans le plan
    ADD COLUMN nb_echeances_prevues INTEGER,                  -- PR_CREDITOS.CANT_CUOTAS
    ADD COLUMN capital_ouvert       NUMERIC(20,2),            -- capital des échéances ouvertes
    ADD COLUMN derniere_echeance    DATE,                     -- date de la dernière ligne du plan
    ADD COLUMN derniere_fermeture   DATE;                     -- dernière échéance fermée le

ALTER TABLE credit_cloture_anomalie
    ADD CONSTRAINT chk_cclo_volet CHECK (volet IN ('CLOTURE', 'SANS_ECHEANCIER'));

-- Cinq familles de plus. Aucune ligne existante n'en sort : la contrainte est recréée validée.
ALTER TABLE credit_cloture_anomalie DROP CONSTRAINT chk_cclo_famille;
ALTER TABLE credit_cloture_anomalie ADD CONSTRAINT chk_cclo_famille CHECK (famille IN
    ('REFINANCEMENT_PROBABLE', 'CLOTURE_SANS_PAIEMENT', 'CAPITAL_NON_REMBOURSE',
     'INTERETS_NON_ENCAISSES', 'PLAN_NON_MIS_A_JOUR',
     'PAYE_NON_SOLDE', 'PLAN_AMPUTE', 'ECHEANCES_FERMEES', 'ECHEANCES_A_ZERO', 'PLAN_EPUISE'));

-- Une seule ligne ouverte par crédit ET par volet. Un crédit ne peut pas être dans les deux
-- à la fois (clos ou vivant), mais il peut avoir une ligne close dans l'un et ouverte dans l'autre.
DROP INDEX IF EXISTS uq_credit_cloture_anomalie_ouverte;
CREATE UNIQUE INDEX uq_credit_cloture_anomalie_ouverte
    ON credit_cloture_anomalie (volet, cod_agencia, num_credito) WHERE corrige_at IS NULL;

CREATE INDEX IF NOT EXISTS idx_credit_cloture_anomalie_volet
    ON credit_cloture_anomalie (volet, famille) WHERE corrige_at IS NULL;

COMMENT ON COLUMN credit_cloture_anomalie.volet IS
'CLOTURE : credit clos par SAF (etat C, solde nul) dont le plan garde un reste du (V240). SANS_ECHEANCIER : credit vivant (etat D) qui porte un solde alors que son plan n''a plus rien a appeler (V244). Les deux volets sont rapproches separement : une lecture SAF en echec pour l''un ne referme jamais les lignes de l''autre.';
COMMENT ON COLUMN credit_cloture_anomalie.mon_saldo IS
'Volet SANS_ECHEANCIER : le solde affiche par SAF (PR_CREDITOS.MON_SALDO) au dernier passage.';
COMMENT ON COLUMN credit_cloture_anomalie.capital_ouvert IS
'Volet SANS_ECHEANCIER : le capital encore porte par les echeances ouvertes. reste_capital = mon_saldo - capital_ouvert, la part du solde qu''aucune echeance ne porte ; il vaut 0 pour la famille PAYE_NON_SOLDE, ou rien n''est du.';
COMMENT ON COLUMN credit_cloture_anomalie.nb_lignes_plan IS
'Volet SANS_ECHEANCIER : le nombre de lignes du plan (hors echeance 0), a comparer a nb_echeances_prevues. nb_echeances reste le nombre d''echeances OUVERTES.';
