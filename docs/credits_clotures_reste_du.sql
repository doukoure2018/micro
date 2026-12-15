-- =====================================================================================
-- Crédits clôturés par SAF2000 avec un reste dû sur le plan de paiement
-- Script de référence DSIG du 15/12/2026 — LECTURE SEULE (base BDCRG)
-- =====================================================================================
--
-- SAF2000 clôture un crédit (IND_ESTADO = 'C', MON_SALDO = 0) lors d'un paiement qui ne couvre
-- pas la somme due, par le prélèvement automatique (PR_BIT_PAGO_MASIVO) ou par un paiement
-- ordinaire. Le crédit sort du portefeuille, mais des échéances restent ouvertes.
--
-- Mesure du 15/12/2026 : 3 680 crédits clôturés entre 2022 et 2026 avec un reste dû
-- supérieur à 1 000 GNF, pour 3,26 milliards GNF, dont 874 avec du capital non remboursé
-- (1,39 milliard). Flux : 20 à 35 nouveaux cas par mois.
--
-- Reste dû = somme, sur les SEULES échéances à l'état 'A' (hors échéance 0), de
-- SAL_PRINCIPAL, SAL_INT, SAL_COMISION et SAL_POLIZA. Sur une échéance à l'état 'C', ces
-- colonnes reprennent les montants d'origine : ne jamais les additionner.
--
-- Codes TIP_TRANSACCION connus : 1 frais, 3 décaissement, 4 paiement, 31 approbation,
-- 40 remboursement total. Les codes 9 et 11 existent mais leur sens n'est pas confirmé.
--
-- Version intégrée à digi : PortefeuilleRepository.SQL_CREDITS_CLOTURES_RESTE_DU (ebanking),
-- avec en plus l'agence, les noms des usagers et l'agent porteur. Le classement en familles
-- est fait en Java (CreditClotureResteDuRegle), pas dans la requête.

DECLARE @dateDebut DATE = '2026-01-01';     -- date FIXE (réglage credit.cloture.date-debut)
DECLARE @seuil     NUMERIC(18,2) = 1000;    -- GNF (réglage credit.cloture.seuil-reste)

WITH c AS (
  SELECT C.COD_EMPRESA, C.COD_AGENCIA, C.NUM_CREDITO, C.COD_CLIENTE,
         C.MON_CREDITO, C.FEC_APERTURA, C.FEC_VENCIMIENTO, C.FEC_CANCELACION,
         C.ID_CUENTA, C.COD_USUARIO,
         P.NB_ECHEANCES, P.RESTE_CAPITAL, P.RESTE_INTERETS, P.RESTE_AUTRES
  FROM PR.PR_CREDITOS C
  CROSS APPLY (
    SELECT COUNT(*) AS NB_ECHEANCES,
           SUM(ISNULL(SAL_PRINCIPAL,0)) AS RESTE_CAPITAL,
           SUM(ISNULL(SAL_INT,0))       AS RESTE_INTERETS,
           SUM(ISNULL(SAL_COMISION,0) + ISNULL(SAL_POLIZA,0)) AS RESTE_AUTRES
    FROM PR.PR_PLAN_PAGOS P
    WHERE P.COD_EMPRESA = C.COD_EMPRESA AND P.NUM_CREDITO = C.NUM_CREDITO
      AND P.IND_ESTADO = 'A' AND P.NUM_CUOTA <> 0
  ) P
  WHERE C.IND_ESTADO = 'C' AND C.MON_SALDO = 0
    AND C.FEC_CANCELACION >= @dateDebut
    AND P.NB_ECHEANCES > 0
    AND P.RESTE_CAPITAL >= 0 AND P.RESTE_INTERETS >= 0
    AND P.RESTE_CAPITAL + P.RESTE_INTERETS + P.RESTE_AUTRES > @seuil
)
SELECT c.*, CL.NOM_CLIENTE,
       ISNULL(pay.CAPITAL_PAYE,0) AS CAPITAL_PAYE,
       ISNULL(pay.NB_PAIEMENTS,0) AS NB_PAIEMENTS,
       m.TIP_TRANSACCION AS TYPE_DERNIERE_OP, m.FEC_MOVIMIENTO AS DATE_DERNIERE_OP,
       m.MON_MOVIMIENTO AS MONTANT_DERNIERE_OP, m.COD_AGENCIA_MOV AS AGENCE_DERNIERE_OP,
       b.MON_ADEUDADO AS PRELEVEMENT_DU, b.MON_PAGO AS PRELEVEMENT_PAYE,
       nx.NUM_CREDITO AS CREDIT_SUIVANT,
       cc.SAL_DISPONIBLE AS SOLDE_COMPTE_REMB
FROM c
LEFT JOIN CL.CL_CLIENTES CL
       ON CL.COD_EMPRESA = c.COD_EMPRESA AND CL.COD_CLIENTE = c.COD_CLIENTE
OUTER APPLY (SELECT SUM(r.MON_PRINCIPAL) AS CAPITAL_PAYE, COUNT(*) AS NB_PAIEMENTS
             FROM PR.PR_RECIBOS r
             WHERE r.COD_EMPRESA = c.COD_EMPRESA AND r.NUM_CREDITO = c.NUM_CREDITO
               AND r.TIP_TRANSACCION <> 3) pay
OUTER APPLY (SELECT TOP 1 * FROM PR.PR_MOVIMIENTOS m
             WHERE m.COD_EMPRESA = c.COD_EMPRESA AND m.NUM_CREDITO = c.NUM_CREDITO
               AND m.TIP_TRANSACCION NOT IN (1, 31)
             ORDER BY m.FEC_MOVIMIENTO DESC, m.NUM_MOVIMIENTO DESC) m
OUTER APPLY (SELECT TOP 1 * FROM PR.PR_BIT_PAGO_MASIVO b
             WHERE b.NUM_CREDITO = c.NUM_CREDITO
             ORDER BY b.FEC_REGISTRO DESC) b
OUTER APPLY (SELECT TOP 1 n.NUM_CREDITO FROM PR.PR_CREDITOS n
             WHERE n.COD_EMPRESA = c.COD_EMPRESA AND n.COD_CLIENTE = c.COD_CLIENTE
               AND n.NUM_CREDITO <> c.NUM_CREDITO
               AND n.FEC_APERTURA BETWEEN DATEADD(DAY,-15,c.FEC_CANCELACION)
                                      AND DATEADD(DAY, 15,c.FEC_CANCELACION)
             ORDER BY ABS(DATEDIFF(DAY, c.FEC_CANCELACION, n.FEC_APERTURA))) nx
LEFT JOIN CC.CC_CUENTA_EFECTIVO cc
       ON cc.COD_EMPRESA = c.COD_EMPRESA AND cc.NUM_CUENTA = c.ID_CUENTA;

-- Familles (une seule par crédit, dans cet ordre de priorité) :
--   1. REFINANCEMENT_PROBABLE  : CREDIT_SUIVANT non nul
--   2. CLOTURE_SANS_PAIEMENT   : NB_PAIEMENTS = 0
--   3. CAPITAL_NON_REMBOURSE   : RESTE_CAPITAL > 0 et CAPITAL_PAYE < MON_CREDITO
--   4. INTERETS_NON_ENCAISSES  : RESTE_CAPITAL = 0 et RESTE_INTERETS + RESTE_AUTRES > 0
--   5. PLAN_NON_MIS_A_JOUR     : tous les autres cas
-- Indicateurs : prélèvement partiel (PRELEVEMENT_PAYE < PRELEVEMENT_DU),
--               récupérable sur le compte (SOLDE_COMPTE_REMB >= reste total).
