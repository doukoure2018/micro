-- V245 : crédits clos dont le capital n'a pas été encaissé (DSIG, 28/12/2026)
--
-- Troisième volet du journal des crédits clôturés avec reste dû (V240, V244). Les deux
-- premiers se lisent sur le plan de paiement : des échéances restées ouvertes sur un crédit
-- clos (CLOTURE), ou un crédit vivant que plus aucune échéance n'appelle (SANS_ECHEANCIER).
-- Celui-ci porte sur des crédits clos dont le plan est entièrement fermé, alors que le
-- capital décaissé n'a jamais été encaissé en totalité.
--
-- Aucun témoin n'est fiable seul (trois mesures du 28/12/2026 sur la production) :
-- PR_RECIBOS est incomplet (il manque encore des reçus en 2026) et PR_MOVIMIENTOS garde des
-- opérations en double. Le capital encaissé est donc le PLUS GRAND des deux totaux, et le
-- capital manque quand ni l'un ni l'autre ne le montre encaissé :
--     manque = décaissé - MAX(capital des reçus, capital des mouvements de paiement)
--
-- Mesure du 28/12/2026 (clôtures de 2026, mouvements 4 et 40 seuls) : 296 crédits,
-- 256,5 millions GNF, hors refinancements probables (39 crédits, 27,8 millions).
--
-- Même table, même suivi, même écran : seul le volet change.

ALTER TABLE credit_cloture_anomalie
    ADD COLUMN mon_decaisse       NUMERIC(20,2),   -- PR_CREDITOS.MON_DESEMBOLSADO
    ADD COLUMN capital_mouvements NUMERIC(20,2),   -- capital des mouvements de paiement (4, 7, 11, 40)
    ADD COLUMN dernier_recu       DATE,            -- date du dernier reçu de paiement
    ADD COLUMN type_dernier_recu  INTEGER,         -- son type : 40 = opération de clôture anticipée
    ADD COLUMN capital_plan_ferme NUMERIC(20,2);   -- capital resté inscrit sur des échéances fermées

ALTER TABLE credit_cloture_anomalie DROP CONSTRAINT chk_cclo_volet;
ALTER TABLE credit_cloture_anomalie
    ADD CONSTRAINT chk_cclo_volet CHECK (volet IN ('CLOTURE', 'SANS_ECHEANCIER', 'CAPITAL_NON_ENCAISSE'));

-- Trois familles de plus (REFINANCEMENT_PROBABLE existe déjà). La liste reprend celle de V244,
-- dernière définition en date : aucune ligne existante n'en sort.
ALTER TABLE credit_cloture_anomalie DROP CONSTRAINT chk_cclo_famille;
ALTER TABLE credit_cloture_anomalie ADD CONSTRAINT chk_cclo_famille CHECK (famille IN
    ('REFINANCEMENT_PROBABLE', 'CLOTURE_SANS_PAIEMENT', 'CAPITAL_NON_REMBOURSE',
     'INTERETS_NON_ENCAISSES', 'PLAN_NON_MIS_A_JOUR',
     'PAYE_NON_SOLDE', 'PLAN_AMPUTE', 'ECHEANCES_FERMEES', 'ECHEANCES_A_ZERO', 'PLAN_EPUISE',
     'ECHEANCE_NON_ENCAISSEE', 'CLOS_SANS_PAIEMENT', 'PLAN_SOLDE_CAPITAL_DU'));

COMMENT ON COLUMN credit_cloture_anomalie.volet IS
'CLOTURE : credit clos par SAF (etat C, solde nul) dont le plan garde un reste du (V240). SANS_ECHEANCIER : credit vivant (etat D) qui porte un solde alors que son plan n''a plus rien a appeler (V244). CAPITAL_NON_ENCAISSE : credit clos, plan entierement ferme, dont le capital decaisse depasse ce que les recus ET les mouvements montrent encaisse (V245). Les volets sont rapproches separement : une lecture SAF en echec pour l''un ne referme jamais les lignes d''un autre.';
COMMENT ON COLUMN credit_cloture_anomalie.mon_decaisse IS
'Volet CAPITAL_NON_ENCAISSE : le montant decaisse (PR_CREDITOS.MON_DESEMBOLSADO).';
COMMENT ON COLUMN credit_cloture_anomalie.capital_mouvements IS
'Volet CAPITAL_NON_ENCAISSE : le capital des mouvements de paiement du credit dans son agence (PR_MOVIMIENTOS, types 4, 7, 11 et 40). capital_paye porte celui des recus (PR_RECIBOS). reste_capital = mon_decaisse - le plus grand des deux.';
COMMENT ON COLUMN credit_cloture_anomalie.dernier_recu IS
'Volet CAPITAL_NON_ENCAISSE : la date du dernier recu de paiement. Une cloture plus de 30 jours apres est une cloture sans paiement.';
COMMENT ON COLUMN credit_cloture_anomalie.type_dernier_recu IS
'Volet CAPITAL_NON_ENCAISSE : le type du dernier recu. 40 = operation de cloture anticipee, qui clot le credit sans remettre le plan a zero.';
COMMENT ON COLUMN credit_cloture_anomalie.capital_plan_ferme IS
'Volet CAPITAL_NON_ENCAISSE : le capital reste inscrit (SAL_PRINCIPAL) sur des echeances fermees. Indicatif : apres une operation 40 le plan garde ses montants d''origine.';
