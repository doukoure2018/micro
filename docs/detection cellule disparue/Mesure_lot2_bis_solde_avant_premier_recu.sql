/* ============================================================================================
   LOT 2 - SECONDE MESURE : le juge corrige (solde avant le premier recu connu)
   ============================================================================================
   A lancer dans SSMS sur la PRODUCTION (SRV-VM-1, base BDCRG). LECTURE SEULE : aucun INSERT,
   UPDATE ou DELETE sur SAF, seulement des tables temporaires de session (#...).

   Ce que la premiere mesure (28/12/2026) a montre. Le juge « montant decaisse - capital des
   recus » est FAUX pour les credits anciens : dans les trois dossiers lus, PR_RECIBOS ne
   commence qu'au 31/05/2023 ou au 31/08/2023, alors que PR_MOVIMIENTOS porte des paiements
   depuis 2022. Tout ce qui a ete paye avant cette date etait compte comme « manquant ».
   513/312004 et 513/311996 sont en realite entierement rembourses.

   Le juge corrige ne suppose rien sur l'historique :
       manque = solde avant le premier recu connu (SAL_ANT) - capital de tous les recus connus
   Sur les trois dossiers il donne 0, 0 et 1 041 666,67 (558/276326 : une echeance jamais
   encaissee, que le plan confirme).

   Ce que cette mesure doit dire :
     M0  ou commence l'historique des recus, annee par annee, face aux mouvements de paiement ;
     M1  volumes avec le juge corrige, selon que l'historique du credit est complet ou partiel ;
     M2  credits radies (mouvement 93), refinancement probable, type du dernier recu ;
     M3  taille du manque ;
     M4  cloture le jour du dernier recu, ou longtemps apres (cloture sans paiement) ;
     M5  le plan confirme-t-il ;
     M6  mois d'ouverture (une cohorte ?) ;
     M7  les 40 plus gros de 2026, hors radies, hors refinancement, hors volet 1 ;
     M8  trois dossiers complets : 704/487341, 345/544167, 612/486009.
   ============================================================================================ */

SET NOCOUNT ON;
DECLARE @debut DATE = '2025-01-01';
DECLARE @seuil DECIMAL(20,2) = 1000;
DECLARE @t0 DATETIME2 = SYSDATETIME();

IF OBJECT_ID('tempdb..#C')  IS NOT NULL DROP TABLE #C;
IF OBJECT_ID('tempdb..#RA') IS NOT NULL DROP TABLE #RA;
IF OBJECT_ID('tempdb..#PL') IS NOT NULL DROP TABLE #PL;
IF OBJECT_ID('tempdb..#F')  IS NOT NULL DROP TABLE #F;
IF OBJECT_ID('tempdb..#M')  IS NOT NULL DROP TABLE #M;
IF OBJECT_ID('tempdb..#X')  IS NOT NULL DROP TABLE #X;

PRINT '=== M0a. HISTORIQUE DES RECUS, par annee ===';
SELECT 'M0a' AS RESULTAT, YEAR(FEC_RECIBO) AS ANNEE, COUNT(*) AS RECUS,
       MIN(FEC_RECIBO) AS PREMIER, MAX(FEC_RECIBO) AS DERNIER
FROM PR.PR_RECIBOS
WHERE TIP_TRANSACCION <> 3
GROUP BY YEAR(FEC_RECIBO)
ORDER BY 2;

PRINT '=== M0b. MOUVEMENTS DE PAIEMENT (types 4 et 40), par annee ===';
SELECT 'M0b' AS RESULTAT, YEAR(FEC_MOVIMIENTO) AS ANNEE, COUNT(*) AS MOUVEMENTS,
       COUNT(DISTINCT NUM_RECIBO) AS RECUS_CITES
FROM PR.PR_MOVIMIENTOS
WHERE TIP_TRANSACCION IN (4, 40)
GROUP BY YEAR(FEC_MOVIMIENTO)
ORDER BY 2;

-- ------------------------------------------------------------------ les credits clos depuis @debut
SELECT C.COD_EMPRESA, C.COD_AGENCIA, C.NUM_CREDITO, C.COD_CLIENTE, C.TIP_CREDITO,
       ISNULL(C.MON_CREDITO, 0) AS MON_CREDITO, ISNULL(C.MON_DESEMBOLSADO, 0) AS MON_DESEMBOLSADO,
       C.CANT_CUOTAS, C.FEC_APERTURA, C.FEC_CANCELACION,
       CASE WHEN YEAR(C.FEC_CANCELACION) >= 2026 THEN '2026' ELSE '2025' END AS PERIODE
INTO #C
FROM PR.PR_CREDITOS C
WHERE C.IND_ESTADO = 'C' AND C.FEC_CANCELACION >= @debut;

-- ------------------------------------------------------------------ leurs recus, dans leur agence
SELECT c.NUM_CREDITO,
       SUM(ISNULL(R.MON_PRINCIPAL, 0)) AS CAPITAL_RECUS, COUNT(*) AS NB_RECUS,
       MIN(R.FEC_RECIBO) AS PREMIER_RECU, MAX(R.FEC_RECIBO) AS DERNIER_RECU,
       MAX(ISNULL(R.SAL_ANT, 0)) AS SAL_ANT_MAX
INTO #RA
FROM #C c
JOIN PR.PR_RECIBOS R ON R.NUM_CREDITO = c.NUM_CREDITO AND R.COD_AGENCIA = c.COD_AGENCIA
WHERE R.TIP_TRANSACCION <> 3
GROUP BY c.NUM_CREDITO;

-- ------------------------------------------------------------------ leur plan, dans leur agence
SELECT P.NUM_CREDITO, COUNT(*) AS NB_LIGNES,
       SUM(CASE WHEN P.IND_ESTADO = 'A' THEN 1 ELSE 0 END) AS NB_OUVERTES,
       SUM(CASE WHEN P.IND_ESTADO = 'C' AND P.SAL_PRINCIPAL > 0 THEN P.SAL_PRINCIPAL ELSE 0 END) AS CAP_FERME
INTO #PL
FROM PR.PR_PLAN_PAGOS P
JOIN #C c ON c.NUM_CREDITO = P.NUM_CREDITO AND c.COD_AGENCIA = P.COD_AGENCIA
WHERE P.NUM_CUOTA <> 0
GROUP BY P.NUM_CREDITO;

-- ------------------------------------------------------------------ la fiche de chaque credit
SELECT c.*,
       ISNULL(ra.NB_RECUS, 0) AS NB_RECUS, ISNULL(ra.CAPITAL_RECUS, 0) AS CAPITAL_RECUS,
       ra.PREMIER_RECU, ra.DERNIER_RECU, ISNULL(ra.SAL_ANT_MAX, 0) AS SAL_ANT_MAX,
       ISNULL(p1.SAL_ANT, 0) AS SAL_ANT_PREMIER,
       dr.TIP_TRANSACCION AS TYPE_DERNIER_RECU,
       ISNULL(dr.SAL_ANT, 0) - ISNULL(dr.MON_PRINCIPAL, 0) AS SOLDE_APRES_DERNIER_RECU,
       ISNULL(p1.SAL_ANT, 0) - ISNULL(ra.CAPITAL_RECUS, 0) AS MANQUE,
       CASE WHEN ra.NUM_CREDITO IS NULL THEN '3. AUCUN RECU'
            WHEN ABS(ISNULL(p1.SAL_ANT, 0) - c.MON_DESEMBOLSADO) <= @seuil THEN '1. HISTORIQUE COMPLET (1er recu = montant decaisse)'
            ELSE '2. HISTORIQUE PARTIEL (1er recu sous le montant decaisse)' END AS HISTORIQUE,
       ISNULL(pl.NB_LIGNES, 0) AS NB_LIGNES, ISNULL(pl.NB_OUVERTES, 0) AS NB_OUVERTES,
       ISNULL(pl.CAP_FERME, 0) AS CAP_FERME
INTO #F
FROM #C c
LEFT JOIN #RA ra ON ra.NUM_CREDITO = c.NUM_CREDITO
LEFT JOIN #PL pl ON pl.NUM_CREDITO = c.NUM_CREDITO
OUTER APPLY (SELECT TOP 1 r.SAL_ANT
             FROM PR.PR_RECIBOS r
             WHERE r.NUM_CREDITO = c.NUM_CREDITO AND r.COD_AGENCIA = c.COD_AGENCIA AND r.TIP_TRANSACCION <> 3
             ORDER BY r.FEC_RECIBO ASC, r.NUM_SECUENCIA ASC) p1
OUTER APPLY (SELECT TOP 1 r.TIP_TRANSACCION, r.SAL_ANT, r.MON_PRINCIPAL
             FROM PR.PR_RECIBOS r
             WHERE r.NUM_CREDITO = c.NUM_CREDITO AND r.COD_AGENCIA = c.COD_AGENCIA AND r.TIP_TRANSACCION <> 3
             ORDER BY r.FEC_RECIBO DESC, r.NUM_SECUENCIA DESC) dr;

PRINT '=== M1. VOLUMES AVEC LE JUGE CORRIGE ===';
SELECT 'M1' AS RESULTAT, PERIODE, HISTORIQUE, COUNT(*) AS CREDITS_CLOS,
       SUM(CASE WHEN MANQUE > @seuil THEN 1 ELSE 0 END) AS AVEC_MANQUE,
       SUM(CASE WHEN MANQUE > @seuil THEN MANQUE ELSE 0 END) AS CAPITAL_MANQUANT,
       SUM(CASE WHEN MANQUE < -@seuil THEN 1 ELSE 0 END) AS RECUS_SUPERIEURS_AU_SOLDE,
       SUM(CASE WHEN SOLDE_APRES_DERNIER_RECU > @seuil THEN 1 ELSE 0 END) AS SOLDE_SAF_NON_NUL_AU_DERNIER_RECU,
       SUM(CASE WHEN ABS(SAL_ANT_MAX - SAL_ANT_PREMIER) > @seuil THEN 1 ELSE 0 END) AS SOLDE_REMONTE_EN_COURS_DE_VIE,
       SUM(CASE WHEN NB_RECUS > 0 AND SAL_ANT_PREMIER <= 0 THEN 1 ELSE 0 END) AS PREMIER_SOLDE_NUL
FROM #F
GROUP BY PERIODE, HISTORIQUE
ORDER BY PERIODE, HISTORIQUE;

-- ------------------------------------------------------------------ la population du lot 2
SELECT f.*,
       CASE WHEN EXISTS (SELECT 1 FROM PR.PR_MOVIMIENTOS mv
                         WHERE mv.NUM_CREDITO = f.NUM_CREDITO AND mv.COD_AGENCIA = f.COD_AGENCIA
                           AND mv.TIP_TRANSACCION = 93) THEN 'RADIE (mouvement 93)' ELSE 'NON RADIE' END AS RADIATION,
       nx.NUM_CREDITO AS CREDIT_SUIVANT,
       DATEDIFF(DAY, f.DERNIER_RECU, f.FEC_CANCELACION) AS JOURS_ENTRE_DERNIER_RECU_ET_CLOTURE
INTO #M
FROM #F f
OUTER APPLY (SELECT TOP 1 n.NUM_CREDITO
             FROM PR.PR_CREDITOS n
             WHERE n.COD_EMPRESA = f.COD_EMPRESA AND n.COD_CLIENTE = f.COD_CLIENTE
               AND n.NUM_CREDITO <> f.NUM_CREDITO
               AND n.FEC_APERTURA BETWEEN DATEADD(DAY, -15, f.FEC_CANCELACION)
                                      AND DATEADD(DAY, 15, f.FEC_CANCELACION)
             ORDER BY ABS(DATEDIFF(DAY, f.FEC_CANCELACION, n.FEC_APERTURA))) nx
WHERE f.NB_RECUS > 0 AND f.MANQUE > @seuil;

PRINT '=== M2. RADIES, REFINANCEMENT, TYPE DU DERNIER RECU, VOLET 1 ===';
SELECT 'M2' AS RESULTAT, PERIODE, RADIATION,
       CASE WHEN NB_OUVERTES > 0 THEN 'echeances ouvertes (volet 1)' ELSE 'aucune echeance ouverte' END AS PLAN_OUVERT,
       CASE WHEN CREDIT_SUIVANT IS NOT NULL THEN 'autre credit a 15 jours' ELSE 'aucun autre credit' END AS REFINANCEMENT,
       TYPE_DERNIER_RECU, COUNT(*) AS CREDITS, SUM(MANQUE) AS CAPITAL_MANQUANT
FROM #M
GROUP BY PERIODE, RADIATION,
         CASE WHEN NB_OUVERTES > 0 THEN 'echeances ouvertes (volet 1)' ELSE 'aucune echeance ouverte' END,
         CASE WHEN CREDIT_SUIVANT IS NOT NULL THEN 'autre credit a 15 jours' ELSE 'aucun autre credit' END,
         TYPE_DERNIER_RECU
ORDER BY PERIODE, RADIATION, 4, 5, 6;

-- A partir d'ici : le coeur du lot 2 = non radie, pas de refinancement, aucune echeance ouverte.
PRINT '=== M3. COEUR DU LOT 2 : taille du manque ===';
SELECT 'M3' AS RESULTAT, PERIODE,
       CASE WHEN MANQUE < 100000    THEN '1. moins de 100 000'
            WHEN MANQUE < 1000000   THEN '2. 100 000 a 1 M'
            WHEN MANQUE < 10000000  THEN '3. 1 M a 10 M'
            ELSE                         '4. 10 M et plus' END AS TAILLE,
       COUNT(*) AS CREDITS, SUM(MANQUE) AS CAPITAL_MANQUANT
FROM #M
WHERE RADIATION = 'NON RADIE' AND CREDIT_SUIVANT IS NULL AND NB_OUVERTES = 0
GROUP BY PERIODE,
         CASE WHEN MANQUE < 100000    THEN '1. moins de 100 000'
              WHEN MANQUE < 1000000   THEN '2. 100 000 a 1 M'
              WHEN MANQUE < 10000000  THEN '3. 1 M a 10 M'
              ELSE                         '4. 10 M et plus' END
ORDER BY PERIODE, 3;

PRINT '=== M4. COEUR DU LOT 2 : cloture le jour du dernier recu, ou apres ===';
SELECT 'M4' AS RESULTAT, PERIODE,
       CASE WHEN JOURS_ENTRE_DERNIER_RECU_ET_CLOTURE <= 1  THEN '1. cloture le jour du dernier recu'
            WHEN JOURS_ENTRE_DERNIER_RECU_ET_CLOTURE <= 30 THEN '2. dans les 30 jours'
            ELSE                                                '3. plus de 30 jours apres (cloture sans paiement)' END AS DELAI,
       TYPE_DERNIER_RECU, COUNT(*) AS CREDITS, SUM(MANQUE) AS CAPITAL_MANQUANT
FROM #M
WHERE RADIATION = 'NON RADIE' AND CREDIT_SUIVANT IS NULL AND NB_OUVERTES = 0
GROUP BY PERIODE,
         CASE WHEN JOURS_ENTRE_DERNIER_RECU_ET_CLOTURE <= 1  THEN '1. cloture le jour du dernier recu'
              WHEN JOURS_ENTRE_DERNIER_RECU_ET_CLOTURE <= 30 THEN '2. dans les 30 jours'
              ELSE                                                '3. plus de 30 jours apres (cloture sans paiement)' END,
         TYPE_DERNIER_RECU
ORDER BY PERIODE, 3, 4;

PRINT '=== M5. COEUR DU LOT 2 : le plan confirme-t-il ===';
SELECT 'M5' AS RESULTAT, PERIODE,
       CASE WHEN CAP_FERME <= @seuil                 THEN '3. le plan ne porte rien'
            WHEN ABS(CAP_FERME - MANQUE) <= @seuil   THEN '1. le plan porte le meme montant'
            WHEN CAP_FERME > MANQUE                  THEN '2a. le plan porte PLUS que le manque'
            ELSE                                          '2b. le plan porte MOINS que le manque' END AS ACCORD_PLAN,
       COUNT(*) AS CREDITS, SUM(MANQUE) AS CAPITAL_MANQUANT, SUM(CAP_FERME) AS CAPITAL_AU_PLAN
FROM #M
WHERE RADIATION = 'NON RADIE' AND CREDIT_SUIVANT IS NULL AND NB_OUVERTES = 0
GROUP BY PERIODE,
         CASE WHEN CAP_FERME <= @seuil                 THEN '3. le plan ne porte rien'
              WHEN ABS(CAP_FERME - MANQUE) <= @seuil   THEN '1. le plan porte le meme montant'
              WHEN CAP_FERME > MANQUE                  THEN '2a. le plan porte PLUS que le manque'
              ELSE                                          '2b. le plan porte MOINS que le manque' END
ORDER BY PERIODE, 3;

PRINT '=== M6. COEUR DU LOT 2 : annee et mois d ouverture ===';
SELECT 'M6' AS RESULTAT,
       CASE WHEN FEC_APERTURA < '2024-01-01' THEN CONVERT(CHAR(4), YEAR(FEC_APERTURA))
            ELSE CONVERT(CHAR(7), FEC_APERTURA, 126) END AS OUVERTURE,
       COUNT(*) AS CREDITS, SUM(MANQUE) AS CAPITAL_MANQUANT
FROM #M
WHERE RADIATION = 'NON RADIE' AND CREDIT_SUIVANT IS NULL AND NB_OUVERTES = 0
GROUP BY CASE WHEN FEC_APERTURA < '2024-01-01' THEN CONVERT(CHAR(4), YEAR(FEC_APERTURA))
              ELSE CONVERT(CHAR(7), FEC_APERTURA, 126) END
ORDER BY 2;

PRINT '=== M7. COEUR DU LOT 2 : les 40 plus gros de 2026 ===';
SELECT TOP 40 'M7' AS RESULTAT, COD_AGENCIA, NUM_CREDITO, COD_CLIENTE, TIP_CREDITO, MON_DESEMBOLSADO,
       SAL_ANT_PREMIER, CAPITAL_RECUS, MANQUE, NB_RECUS, PREMIER_RECU, DERNIER_RECU, TYPE_DERNIER_RECU,
       SOLDE_APRES_DERNIER_RECU, FEC_APERTURA, FEC_CANCELACION, JOURS_ENTRE_DERNIER_RECU_ET_CLOTURE,
       CANT_CUOTAS, NB_LIGNES, CAP_FERME, HISTORIQUE
FROM #M
WHERE PERIODE = '2026' AND RADIATION = 'NON RADIE' AND CREDIT_SUIVANT IS NULL AND NB_OUVERTES = 0
ORDER BY MANQUE DESC;

-- ------------------------------------------------------------------ trois dossiers a lire en entier
SELECT NUM_CREDITO, COD_AGENCIA INTO #X FROM PR.PR_CREDITOS
WHERE (COD_AGENCIA = 704 AND NUM_CREDITO = 487341)
   OR (COD_AGENCIA = 345 AND NUM_CREDITO = 544167)
   OR (COD_AGENCIA = 612 AND NUM_CREDITO = 486009);

PRINT '=== M8a. TROIS DOSSIERS : la fiche ===';
SELECT 'M8a' AS RESULTAT, f.COD_AGENCIA, f.NUM_CREDITO, f.MON_DESEMBOLSADO, f.SAL_ANT_PREMIER, f.CAPITAL_RECUS,
       f.MANQUE, f.NB_RECUS, f.PREMIER_RECU, f.DERNIER_RECU, f.FEC_APERTURA, f.FEC_CANCELACION,
       f.CANT_CUOTAS, f.NB_LIGNES, f.CAP_FERME, f.HISTORIQUE
FROM #F f JOIN #X x ON x.NUM_CREDITO = f.NUM_CREDITO
ORDER BY f.NUM_CREDITO;

PRINT '=== M8b. TROIS DOSSIERS : le plan ===';
SELECT 'M8b' AS RESULTAT, P.COD_AGENCIA, P.NUM_CREDITO, P.NUM_CUOTA, P.FEC_CUOTA, P.FEC_CANCELACION, P.IND_ESTADO,
       P.MON_PRINCIPAL, P.MON_INT, P.SAL_PRINCIPAL, P.SAL_INT, P.SAL_CREDITO, P.NUM_RECIBO
FROM PR.PR_PLAN_PAGOS P JOIN #X x ON x.NUM_CREDITO = P.NUM_CREDITO
ORDER BY P.NUM_CREDITO, P.COD_AGENCIA, P.NUM_CUOTA;

PRINT '=== M8c. TROIS DOSSIERS : les recus ===';
SELECT 'M8c' AS RESULTAT, R.COD_AGENCIA, R.NUM_CREDITO, R.NUM_SECUENCIA, R.FEC_RECIBO, R.TIP_TRANSACCION,
       R.SAL_ANT, R.MON_PRINCIPAL, R.MON_INT, R.MON_TOTAL_PAGAR, R.NUM_CUOTA, R.IND_FORMA_PAGO
FROM PR.PR_RECIBOS R JOIN #X x ON x.NUM_CREDITO = R.NUM_CREDITO
ORDER BY R.NUM_CREDITO, R.FEC_RECIBO, R.NUM_SECUENCIA;

PRINT '=== M8d. TROIS DOSSIERS : les mouvements (sans le texte libre) ===';
SELECT 'M8d' AS RESULTAT, M.COD_AGENCIA, M.NUM_CREDITO, M.NUM_MOVIMIENTO, M.TIP_TRANSACCION, M.SUB_TIP_TRANSACCION,
       M.FEC_MOVIMIENTO, M.MON_MOVIMIENTO, M.MON_PRINCIPAL, M.MON_INT, M.NUM_RECIBO, M.COD_AGENCIA_MOV,
       LEFT(M.OBSERVACIONES, 60) AS OBSERVATION
FROM PR.PR_MOVIMIENTOS M JOIN #X x ON x.NUM_CREDITO = M.NUM_CREDITO
ORDER BY M.NUM_CREDITO, M.FEC_MOVIMIENTO;

SELECT 'FIN' AS RESULTAT, DATEDIFF(SECOND, @t0, SYSDATETIME()) AS DUREE_SECONDES;

DROP TABLE #X; DROP TABLE #M; DROP TABLE #F; DROP TABLE #PL; DROP TABLE #RA; DROP TABLE #C;
