/* ============================================================================================
   LOT 1 - CREDITS VIVANTS SANS ECHEANCIER : la requete EXACTE que digi lancera chaque heure
   ============================================================================================
   A lancer dans SSMS sur la PRODUCTION (SRV-VM-1, base BDCRG), en LECTURE SEULE : aucun INSERT,
   UPDATE ou DELETE sur SAF, seulement une table temporaire de session (#lot1).

   Ce fichier est genere a partir de SQL_CREDITS_SANS_ECHEANCIER (ebanking,
   PortefeuilleRepository.java) : seuls les parametres :seuil et :aujourdhui sont devenus des
   variables. Il sert a verifier, AVANT le deploiement :
     1. que la requete s'execute (noms de colonnes) et en combien de temps (digi coupe a 110 s) ;
     2. que les volumes sont ceux mesures le 28/12/2026 (342 credits sans echeance ouverte,
        67 plans arretes avant le terme) ;
     3. que les credits jeunes a une seule ligne non echue ne sortent PAS.

   Resultats attendus : R1 volumes par constat, R2 les quatre dossiers lus le 28/12, R3 controle
   des credits jeunes, R4 un extrait de 50 lignes.
   ============================================================================================ */

SET NOCOUNT ON;
DECLARE @seuil DECIMAL(20,2) = 1000;
DECLARE @aujourdhui DATE = CAST(GETDATE() AS DATE);
DECLARE @debut DATETIME2 = SYSDATETIME();

IF OBJECT_ID('tempdb..#lot1') IS NOT NULL DROP TABLE #lot1;

;WITH vivants AS (
  SELECT C.COD_EMPRESA, C.COD_AGENCIA, C.NUM_CREDITO, C.COD_CLIENTE, C.TIP_CREDITO,
         C.IND_ESTADO, C.MON_CREDITO, C.MON_SALDO, C.CANT_CUOTAS,
         C.FEC_APERTURA, C.FEC_VENCIMIENTO,
         C.ID_CUENTA, C.COD_USUARIO, C.FEC_ADICION, C.COD_OFICIAL
  FROM PR.PR_CREDITOS C
  WHERE C.IND_ESTADO = 'D' AND C.MON_SALDO > @seuil
), c AS (
  SELECT vivants.*, P.NB_LIGNES, P.NB_OUVERTES, P.CAPITAL_OUVERT, P.RESTE_OUVERT,
         P.DERNIERE_ECHEANCE, P.DERNIERE_FERMETURE
  FROM vivants
  CROSS APPLY (
    SELECT COUNT(*) AS NB_LIGNES,
           ISNULL(SUM(CASE WHEN PP.IND_ESTADO = 'A' THEN 1 ELSE 0 END), 0) AS NB_OUVERTES,
           ISNULL(SUM(CASE WHEN PP.IND_ESTADO = 'A'
                           THEN ISNULL(PP.SAL_PRINCIPAL, 0) ELSE 0 END), 0) AS CAPITAL_OUVERT,
           ISNULL(SUM(CASE WHEN PP.IND_ESTADO = 'A'
                           THEN ISNULL(PP.SAL_PRINCIPAL, 0) + ISNULL(PP.SAL_INT, 0)
                              + ISNULL(PP.SAL_COMISION, 0) + ISNULL(PP.SAL_POLIZA, 0)
                           ELSE 0 END), 0) AS RESTE_OUVERT,
           MAX(PP.FEC_CUOTA) AS DERNIERE_ECHEANCE,
           MAX(PP.FEC_CANCELACION) AS DERNIERE_FERMETURE
    FROM PR.PR_PLAN_PAGOS PP
    WHERE PP.COD_EMPRESA = vivants.COD_EMPRESA AND PP.COD_AGENCIA = vivants.COD_AGENCIA
      AND PP.NUM_CREDITO = vivants.NUM_CREDITO AND PP.NUM_CUOTA <> 0
  ) P
  WHERE P.NB_OUVERTES = 0
     OR P.RESTE_OUVERT <= 0
     OR (P.NB_LIGNES < vivants.CANT_CUOTAS AND P.DERNIERE_ECHEANCE < @aujourdhui
         AND vivants.MON_SALDO - P.CAPITAL_OUVERT > @seuil)
)
SELECT c.COD_AGENCIA, ag.DES_AGENCIA, c.NUM_CREDITO, c.COD_CLIENTE, CL.NOM_CLIENTE,
       c.TIP_CREDITO, c.IND_ESTADO, c.MON_CREDITO, c.MON_SALDO, c.CANT_CUOTAS,
       c.FEC_APERTURA, c.FEC_VENCIMIENTO,
       c.ID_CUENTA, c.COD_USUARIO, c.FEC_ADICION, c.COD_OFICIAL,
       c.NB_LIGNES, c.NB_OUVERTES, c.CAPITAL_OUVERT, c.RESTE_OUVERT,
       c.DERNIERE_ECHEANCE, c.DERNIERE_FERMETURE,
       ISNULL(pay.CAPITAL_PAYE, 0) AS CAPITAL_PAYE,
       ISNULL(pay.NB_PAIEMENTS, 0) AS NB_PAIEMENTS,
       m.TIP_TRANSACCION AS TYPE_DERNIERE_OP, m.FEC_MOVIMIENTO AS DATE_DERNIERE_OP,
       m.MON_MOVIMIENTO AS MONTANT_DERNIERE_OP, m.COD_AGENCIA_MOV AS AGENCE_DERNIERE_OP,
       b.MON_ADEUDADO AS PRELEVEMENT_DU, b.MON_PAGO AS PRELEVEMENT_PAYE,
       cc.SAL_DISPONIBLE AS SOLDE_COMPTE_REMB,
       (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
         WHERE u.COD_EMPRESA = c.COD_EMPRESA
           AND u.COD_USUARIO = c.COD_USUARIO) AS NOM_SAISI_PAR,
       (SELECT MAX(u.NOM_USUARIO) FROM SG.SG_USUARIOS u
         WHERE u.COD_EMPRESA = c.COD_EMPRESA
           AND u.COD_USUARIO = c.COD_OFICIAL) AS NOM_AGENT_CREDIT
INTO #lot1
FROM c
LEFT JOIN CL.CL_CLIENTES CL
       ON CL.COD_EMPRESA = c.COD_EMPRESA AND CL.COD_CLIENTE = c.COD_CLIENTE
LEFT JOIN CF.CF_AGENCIAS ag
       ON ag.COD_EMPRESA = c.COD_EMPRESA AND ag.COD_AGENCIA = c.COD_AGENCIA
OUTER APPLY (SELECT SUM(r.MON_PRINCIPAL) AS CAPITAL_PAYE, COUNT(*) AS NB_PAIEMENTS
             FROM PR.PR_RECIBOS r
             WHERE r.COD_EMPRESA = c.COD_EMPRESA AND r.COD_AGENCIA = c.COD_AGENCIA
               AND r.NUM_CREDITO = c.NUM_CREDITO
               AND r.TIP_TRANSACCION <> 3) pay
OUTER APPLY (SELECT TOP 1 mv.TIP_TRANSACCION, mv.FEC_MOVIMIENTO, mv.MON_MOVIMIENTO,
                    mv.COD_AGENCIA_MOV
             FROM PR.PR_MOVIMIENTOS mv
             WHERE mv.COD_EMPRESA = c.COD_EMPRESA AND mv.NUM_CREDITO = c.NUM_CREDITO
               AND mv.TIP_TRANSACCION NOT IN (1, 31)
             ORDER BY mv.FEC_MOVIMIENTO DESC, mv.NUM_MOVIMIENTO DESC) m
OUTER APPLY (SELECT TOP 1 bp.MON_ADEUDADO, bp.MON_PAGO
             FROM PR.PR_BIT_PAGO_MASIVO bp
             WHERE bp.NUM_CREDITO = c.NUM_CREDITO
             ORDER BY bp.FEC_REGISTRO DESC) b
LEFT JOIN CC.CC_CUENTA_EFECTIVO cc
       ON cc.COD_EMPRESA = c.COD_EMPRESA AND cc.NUM_CUENTA = c.ID_CUENTA;

-- R0 : duree et volume
SELECT 'R0' AS RESULTAT, COUNT(*) AS CREDITS, SUM(MON_SALDO) AS SOLDE_SAF,
       DATEDIFF(MILLISECOND, @debut, SYSDATETIME()) / 1000.0 AS DUREE_SECONDES
FROM #lot1;

-- R1 : par constat. Le premier constat vrai l'emporte, comme dans la regle de digi.
SELECT 'R1' AS RESULTAT,
       CASE WHEN CAPITAL_PAYE >= MON_CREDITO - @seuil AND MON_CREDITO > 0 THEN '1. Paye mais non solde'
            WHEN NB_OUVERTES = 0 AND NB_LIGNES < CANT_CUOTAS          THEN '2. Echeances manquantes'
            WHEN NB_OUVERTES = 0                                      THEN '3. Echeances fermees, capital du'
            WHEN RESTE_OUVERT <= 0                                    THEN '4. Echeances ouvertes a zero'
            ELSE                                                           '5. Plan arrete avant le terme'
       END AS NATURE,
       COUNT(*) AS CREDITS,
       SUM(MON_SALDO) AS SOLDE_SAF,
       SUM(CASE WHEN CAPITAL_PAYE >= MON_CREDITO - @seuil AND MON_CREDITO > 0 THEN 0
                ELSE MON_SALDO - CAPITAL_OUVERT END) AS CAPITAL_SANS_ECHEANCE
FROM #lot1
GROUP BY CASE WHEN CAPITAL_PAYE >= MON_CREDITO - @seuil AND MON_CREDITO > 0 THEN '1. Paye mais non solde'
              WHEN NB_OUVERTES = 0 AND NB_LIGNES < CANT_CUOTAS          THEN '2. Echeances manquantes'
              WHEN NB_OUVERTES = 0                                      THEN '3. Echeances fermees, capital du'
              WHEN RESTE_OUVERT <= 0                                    THEN '4. Echeances ouvertes a zero'
              ELSE                                                           '5. Plan arrete avant le terme'
         END
ORDER BY 2;

-- R2 : les quatre dossiers lus le 28/12/2026.
--   558/551319 et 344/486888 et 336/541751 doivent sortir ; 604/499617 (rembourse par
--   anticipation, clos) ne doit PAS sortir.
SELECT 'R2' AS RESULTAT, COD_AGENCIA, NUM_CREDITO, MON_CREDITO, MON_SALDO, CANT_CUOTAS, NB_LIGNES,
       NB_OUVERTES, CAPITAL_OUVERT, DERNIERE_ECHEANCE, DERNIERE_FERMETURE, CAPITAL_PAYE, NB_PAIEMENTS
FROM #lot1
WHERE NUM_CREDITO IN (551319, 486888, 541751, 499617, 545386, 503721)
ORDER BY NUM_CREDITO;

-- R3 : controle. Aucun credit retenu ne doit etre un plan incomplet NON echu qui porte encore
--      un reste : attendu 0 ligne.
SELECT 'R3' AS RESULTAT, COUNT(*) AS CREDITS_JEUNES_RETENUS_A_TORT
FROM #lot1
WHERE NB_OUVERTES > 0 AND RESTE_OUVERT > 0 AND DERNIERE_ECHEANCE >= @aujourdhui;

-- R4 : extrait, les plus gros soldes d'abord.
SELECT TOP 50 'R4' AS RESULTAT, COD_AGENCIA, DES_AGENCIA, NUM_CREDITO, NOM_CLIENTE, MON_CREDITO, MON_SALDO,
       CANT_CUOTAS, NB_LIGNES, NB_OUVERTES, CAPITAL_OUVERT, RESTE_OUVERT, DERNIERE_ECHEANCE,
       DERNIERE_FERMETURE, CAPITAL_PAYE, NB_PAIEMENTS, TYPE_DERNIERE_OP, DATE_DERNIERE_OP,
       SOLDE_COMPTE_REMB, COD_USUARIO, NOM_SAISI_PAR, COD_OFICIAL, NOM_AGENT_CREDIT
FROM #lot1
ORDER BY MON_SALDO DESC;

DROP TABLE #lot1;
