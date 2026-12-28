/* ============================================================================================
   LOT 2 - TROISIEME MESURE : deux temoins (recus ET mouvements)
   ============================================================================================
   A lancer dans SSMS sur la PRODUCTION (SRV-VM-1, base BDCRG). LECTURE SEULE : aucun INSERT,
   UPDATE ou DELETE sur SAF, seulement des tables temporaires de session (#...).

   Ce que les deux premieres mesures (28/12/2026) ont montre : aucun temoin seul n'est fiable.
     - PR_RECIBOS est incomplet : 78 000 recus en 2022 pour 575 000 mouvements de paiement,
       et il manque encore des recus en 2026 (612/486009 : le paiement du 11/02/2026 est dans
       PR_MOVIMIENTOS, pas dans PR_RECIBOS).
     - Le solde avant le premier recu (SAL_ANT) peut deja etre ampute (345/544167 : 16,5 M
       decaisses, premier recu sur un solde de 8,25 M).
     - PR_MOVIMIENTOS garde des operations en double (558/276326, 29/02/2024) et commence
       vraiment en 2019.

   Regle mise a l'essai : le capital manque de facon CONFIRMEE quand ni les recus ni les
   mouvements ne le montrent encaisse :
       manque = montant decaisse - MAX(capital des recus, capital des mouvements 4 et 40)
   Les credits ouverts avant 2021 sont comptes a part (historique incomplet des deux cotes).

   Resultats :
     N0  types de mouvement portant du capital (y a-t-il un type d'annulation ?) ;
     N1  volumes par temoin : confirme / recu absent / mouvement absent ;
     N2  confirmes : echeances ouvertes (volet 1), refinancement, type du dernier recu ;
     N3  coeur du lot 2 : le manque est-il un nombre entier d'echeances ;
     N4  coeur : cloture le jour du dernier recu ou longtemps apres ;
     N5  coeur : le plan confirme-t-il ;
     N6  coeur : les 40 plus gros de 2026 ;
     N7  « recu absent » sur credits recents : volume et 15 plus gros de 2026 ;
     N8  trois dossiers complets : 362/494933, 102/522014 (clotures par operation 40, une
         echeance manquante), 357/486813 (clos 426 jours apres le dernier paiement).
   ============================================================================================ */

SET NOCOUNT ON;
DECLARE @debut DATE = '2025-01-01';
DECLARE @seuil DECIMAL(20,2) = 1000;
DECLARE @t0 DATETIME2 = SYSDATETIME();

IF OBJECT_ID('tempdb..#C')  IS NOT NULL DROP TABLE #C;
IF OBJECT_ID('tempdb..#RA') IS NOT NULL DROP TABLE #RA;
IF OBJECT_ID('tempdb..#MV') IS NOT NULL DROP TABLE #MV;
IF OBJECT_ID('tempdb..#PL') IS NOT NULL DROP TABLE #PL;
IF OBJECT_ID('tempdb..#F')  IS NOT NULL DROP TABLE #F;
IF OBJECT_ID('tempdb..#M')  IS NOT NULL DROP TABLE #M;
IF OBJECT_ID('tempdb..#X')  IS NOT NULL DROP TABLE #X;

-- ------------------------------------------------------------------ les credits clos depuis @debut
SELECT C.COD_EMPRESA, C.COD_AGENCIA, C.NUM_CREDITO, C.COD_CLIENTE, C.TIP_CREDITO,
       ISNULL(C.MON_DESEMBOLSADO, 0) AS DECAISSE, C.CANT_CUOTAS, C.FEC_APERTURA, C.FEC_CANCELACION,
       CASE WHEN YEAR(C.FEC_CANCELACION) >= 2026 THEN '2026' ELSE '2025' END AS PERIODE,
       CASE WHEN C.FEC_APERTURA < '2021-01-01' THEN '2. OUVERT AVANT 2021' ELSE '1. OUVERT DEPUIS 2021' END AS ANCIENNETE
INTO #C
FROM PR.PR_CREDITOS C
WHERE C.IND_ESTADO = 'C' AND C.FEC_CANCELACION >= @debut AND ISNULL(C.MON_DESEMBOLSADO, 0) > 0;

-- ------------------------------------------------------------------ temoin 1 : les recus
SELECT c.NUM_CREDITO, SUM(ISNULL(R.MON_PRINCIPAL, 0)) AS CAPITAL, COUNT(*) AS NB, MAX(R.FEC_RECIBO) AS DERNIER
INTO #RA
FROM #C c
JOIN PR.PR_RECIBOS R ON R.NUM_CREDITO = c.NUM_CREDITO AND R.COD_AGENCIA = c.COD_AGENCIA
WHERE R.TIP_TRANSACCION <> 3
GROUP BY c.NUM_CREDITO;

-- ------------------------------------------------------------------ temoin 2 : les mouvements
SELECT c.NUM_CREDITO, SUM(ISNULL(V.MON_PRINCIPAL, 0)) AS CAPITAL, COUNT(*) AS NB, MAX(V.FEC_MOVIMIENTO) AS DERNIER
INTO #MV
FROM #C c
JOIN PR.PR_MOVIMIENTOS V ON V.NUM_CREDITO = c.NUM_CREDITO AND V.COD_AGENCIA = c.COD_AGENCIA
WHERE V.TIP_TRANSACCION IN (4, 40)
GROUP BY c.NUM_CREDITO;

PRINT '=== N0. TYPES DE MOUVEMENT PORTANT DU CAPITAL, sur les credits clos depuis 2025 ===';
SELECT 'N0' AS RESULTAT, V.TIP_TRANSACCION, COUNT(*) AS MOUVEMENTS,
       SUM(ISNULL(V.MON_PRINCIPAL, 0)) AS CAPITAL,
       SUM(CASE WHEN V.MON_PRINCIPAL < 0 THEN 1 ELSE 0 END) AS NB_NEGATIFS,
       MIN(LEFT(V.OBSERVACIONES, 40)) AS EXEMPLE_OBSERVATION
FROM #C c
JOIN PR.PR_MOVIMIENTOS V ON V.NUM_CREDITO = c.NUM_CREDITO AND V.COD_AGENCIA = c.COD_AGENCIA
WHERE ISNULL(V.MON_PRINCIPAL, 0) <> 0 OR V.TIP_TRANSACCION NOT IN (1, 3, 4, 9, 31, 40)
GROUP BY V.TIP_TRANSACCION
ORDER BY V.TIP_TRANSACCION;

-- ------------------------------------------------------------------ le plan, dans l'agence
SELECT P.NUM_CREDITO, COUNT(*) AS NB_LIGNES,
       SUM(CASE WHEN P.IND_ESTADO = 'A' THEN 1 ELSE 0 END) AS NB_OUVERTES,
       SUM(CASE WHEN P.IND_ESTADO = 'C' AND P.SAL_PRINCIPAL > 0 THEN P.SAL_PRINCIPAL ELSE 0 END) AS CAP_FERME,
       SUM(ISNULL(P.MON_PRINCIPAL, 0)) AS CAPITAL_DU_PLAN
INTO #PL
FROM PR.PR_PLAN_PAGOS P
JOIN #C c ON c.NUM_CREDITO = P.NUM_CREDITO AND c.COD_AGENCIA = P.COD_AGENCIA
WHERE P.NUM_CUOTA <> 0
GROUP BY P.NUM_CREDITO;

-- ------------------------------------------------------------------ la fiche de chaque credit
SELECT c.*,
       ISNULL(ra.CAPITAL, 0) AS RECUS, ISNULL(ra.NB, 0) AS NB_RECUS, ra.DERNIER AS DERNIER_RECU,
       ISNULL(mv.CAPITAL, 0) AS MOUVEMENTS, ISNULL(mv.NB, 0) AS NB_MOUVEMENTS, mv.DERNIER AS DERNIER_MOUVEMENT,
       c.DECAISSE - ISNULL(ra.CAPITAL, 0) AS MANQUE_RECUS,
       c.DECAISSE - ISNULL(mv.CAPITAL, 0) AS MANQUE_MOUVEMENTS,
       c.DECAISSE - CASE WHEN ISNULL(ra.CAPITAL, 0) >= ISNULL(mv.CAPITAL, 0) THEN ISNULL(ra.CAPITAL, 0) ELSE ISNULL(mv.CAPITAL, 0) END AS MANQUE,
       CASE WHEN c.DECAISSE - ISNULL(ra.CAPITAL, 0) >  @seuil AND c.DECAISSE - ISNULL(mv.CAPITAL, 0) >  @seuil THEN 'A. CONFIRME (ni recu ni mouvement)'
            WHEN c.DECAISSE - ISNULL(ra.CAPITAL, 0) >  @seuil AND c.DECAISSE - ISNULL(mv.CAPITAL, 0) <= @seuil THEN 'B. RECU ABSENT (le mouvement existe)'
            WHEN c.DECAISSE - ISNULL(ra.CAPITAL, 0) <= @seuil AND c.DECAISSE - ISNULL(mv.CAPITAL, 0) >  @seuil THEN 'C. MOUVEMENT ABSENT (le recu existe)'
            ELSE 'D. RIEN NE MANQUE' END AS TEMOIN,
       ISNULL(pl.NB_LIGNES, 0) AS NB_LIGNES, ISNULL(pl.NB_OUVERTES, 0) AS NB_OUVERTES,
       ISNULL(pl.CAP_FERME, 0) AS CAP_FERME, ISNULL(pl.CAPITAL_DU_PLAN, 0) AS CAPITAL_DU_PLAN
INTO #F
FROM #C c
LEFT JOIN #RA ra ON ra.NUM_CREDITO = c.NUM_CREDITO
LEFT JOIN #MV mv ON mv.NUM_CREDITO = c.NUM_CREDITO
LEFT JOIN #PL pl ON pl.NUM_CREDITO = c.NUM_CREDITO;

PRINT '=== N1. VOLUMES PAR TEMOIN ===';
SELECT 'N1' AS RESULTAT, PERIODE, ANCIENNETE, TEMOIN, COUNT(*) AS CREDITS,
       SUM(CASE WHEN TEMOIN LIKE 'A%' THEN MANQUE WHEN TEMOIN LIKE 'B%' THEN MANQUE_RECUS
                WHEN TEMOIN LIKE 'C%' THEN MANQUE_MOUVEMENTS ELSE 0 END) AS MONTANT,
       SUM(CASE WHEN MOUVEMENTS - DECAISSE > @seuil THEN 1 ELSE 0 END) AS MOUVEMENTS_SUPERIEURS_AU_DECAISSE,
       SUM(CASE WHEN RECUS - DECAISSE > @seuil THEN 1 ELSE 0 END) AS RECUS_SUPERIEURS_AU_DECAISSE,
       SUM(CASE WHEN ABS(CAPITAL_DU_PLAN - DECAISSE) > @seuil THEN 1 ELSE 0 END) AS PLAN_DIFFERENT_DU_DECAISSE
FROM #F
GROUP BY PERIODE, ANCIENNETE, TEMOIN
ORDER BY PERIODE, ANCIENNETE, TEMOIN;

-- ------------------------------------------------------------------ les confirmes, ouverts depuis 2021
SELECT f.*,
       nx.NUM_CREDITO AS CREDIT_SUIVANT,
       dr.TIP_TRANSACCION AS TYPE_DERNIER_RECU,
       CASE WHEN f.NB_OUVERTES > 0 THEN 'echeances ouvertes (volet 1)' ELSE 'aucune echeance ouverte' END AS PLAN_OUVERT,
       CASE WHEN f.DERNIER_RECU IS NULL THEN '0. aucun recu'
            WHEN DATEDIFF(DAY, f.DERNIER_RECU, f.FEC_CANCELACION) <= 1  THEN '1. cloture le jour du dernier recu'
            WHEN DATEDIFF(DAY, f.DERNIER_RECU, f.FEC_CANCELACION) <= 30 THEN '2. dans les 30 jours'
            ELSE '3. plus de 30 jours apres (cloture sans paiement)' END AS DELAI,
       CASE WHEN ISNULL(f.CANT_CUOTAS, 0) <= 0 THEN '9. nombre d echeances inconnu'
            WHEN ABS(f.MANQUE * f.CANT_CUOTAS / f.DECAISSE - ROUND(f.MANQUE * f.CANT_CUOTAS / f.DECAISSE, 0)) <= 0.01
                 AND ROUND(f.MANQUE * f.CANT_CUOTAS / f.DECAISSE, 0) = 1 THEN '1. exactement UNE echeance'
            WHEN ABS(f.MANQUE * f.CANT_CUOTAS / f.DECAISSE - ROUND(f.MANQUE * f.CANT_CUOTAS / f.DECAISSE, 0)) <= 0.01
                 AND ROUND(f.MANQUE * f.CANT_CUOTAS / f.DECAISSE, 0) >= 2 THEN '2. plusieurs echeances entieres'
            ELSE '3. autre montant' END AS MULTIPLE,
       CASE WHEN f.CAP_FERME <= @seuil                   THEN '3. le plan ne porte rien'
            WHEN ABS(f.CAP_FERME - f.MANQUE) <= @seuil   THEN '1. le plan porte le meme montant'
            WHEN f.CAP_FERME > f.MANQUE                  THEN '2a. le plan porte PLUS que le manque'
            ELSE                                              '2b. le plan porte MOINS que le manque' END AS ACCORD_PLAN
INTO #M
FROM #F f
OUTER APPLY (SELECT TOP 1 n.NUM_CREDITO
             FROM PR.PR_CREDITOS n
             WHERE n.COD_EMPRESA = f.COD_EMPRESA AND n.COD_CLIENTE = f.COD_CLIENTE
               AND n.NUM_CREDITO <> f.NUM_CREDITO
               AND n.FEC_APERTURA BETWEEN DATEADD(DAY, -15, f.FEC_CANCELACION)
                                      AND DATEADD(DAY, 15, f.FEC_CANCELACION)
             ORDER BY ABS(DATEDIFF(DAY, f.FEC_CANCELACION, n.FEC_APERTURA))) nx
OUTER APPLY (SELECT TOP 1 r.TIP_TRANSACCION
             FROM PR.PR_RECIBOS r
             WHERE r.NUM_CREDITO = f.NUM_CREDITO AND r.COD_AGENCIA = f.COD_AGENCIA AND r.TIP_TRANSACCION <> 3
             ORDER BY r.FEC_RECIBO DESC, r.NUM_SECUENCIA DESC) dr
WHERE f.TEMOIN LIKE 'A%' AND f.ANCIENNETE LIKE '1%';

PRINT '=== N2. CONFIRMES : volet 1, refinancement, type du dernier recu ===';
SELECT 'N2' AS RESULTAT, PERIODE, PLAN_OUVERT,
       CASE WHEN CREDIT_SUIVANT IS NOT NULL THEN 'autre credit a 15 jours' ELSE 'aucun autre credit' END AS REFINANCEMENT,
       TYPE_DERNIER_RECU, COUNT(*) AS CREDITS, SUM(MANQUE) AS CAPITAL_MANQUANT
FROM #M
GROUP BY PERIODE, PLAN_OUVERT,
         CASE WHEN CREDIT_SUIVANT IS NOT NULL THEN 'autre credit a 15 jours' ELSE 'aucun autre credit' END,
         TYPE_DERNIER_RECU
ORDER BY PERIODE, PLAN_OUVERT, 4, 5;

-- A partir d'ici : le coeur = confirme, ouvert depuis 2021, pas de refinancement, aucune echeance ouverte.
PRINT '=== N3. COEUR : le manque est-il un nombre entier d echeances ===';
SELECT 'N3' AS RESULTAT, PERIODE, TYPE_DERNIER_RECU, MULTIPLE, COUNT(*) AS CREDITS, SUM(MANQUE) AS CAPITAL_MANQUANT
FROM #M
WHERE CREDIT_SUIVANT IS NULL AND NB_OUVERTES = 0
GROUP BY PERIODE, TYPE_DERNIER_RECU, MULTIPLE
ORDER BY PERIODE, TYPE_DERNIER_RECU, MULTIPLE;

PRINT '=== N4. COEUR : delai entre le dernier recu et la cloture ===';
SELECT 'N4' AS RESULTAT, PERIODE, DELAI, TYPE_DERNIER_RECU, COUNT(*) AS CREDITS, SUM(MANQUE) AS CAPITAL_MANQUANT
FROM #M
WHERE CREDIT_SUIVANT IS NULL AND NB_OUVERTES = 0
GROUP BY PERIODE, DELAI, TYPE_DERNIER_RECU
ORDER BY PERIODE, DELAI, TYPE_DERNIER_RECU;

PRINT '=== N5. COEUR : le plan confirme-t-il ===';
SELECT 'N5' AS RESULTAT, PERIODE, ACCORD_PLAN, COUNT(*) AS CREDITS, SUM(MANQUE) AS CAPITAL_MANQUANT,
       SUM(CAP_FERME) AS CAPITAL_AU_PLAN
FROM #M
WHERE CREDIT_SUIVANT IS NULL AND NB_OUVERTES = 0
GROUP BY PERIODE, ACCORD_PLAN
ORDER BY PERIODE, ACCORD_PLAN;

PRINT '=== N6. COEUR : les 40 plus gros de 2026 ===';
SELECT TOP 40 'N6' AS RESULTAT, COD_AGENCIA, NUM_CREDITO, COD_CLIENTE, TIP_CREDITO, DECAISSE, RECUS, MOUVEMENTS, MANQUE,
       NB_RECUS, NB_MOUVEMENTS, DERNIER_RECU, TYPE_DERNIER_RECU, FEC_APERTURA, FEC_CANCELACION, DELAI,
       CANT_CUOTAS, NB_LIGNES, CAPITAL_DU_PLAN, CAP_FERME, MULTIPLE, ACCORD_PLAN
FROM #M
WHERE PERIODE = '2026' AND CREDIT_SUIVANT IS NULL AND NB_OUVERTES = 0
ORDER BY MANQUE DESC;

PRINT '=== N7a. « RECU ABSENT » sur credits ouverts depuis 2023 : volume ===';
SELECT 'N7a' AS RESULTAT, PERIODE, YEAR(FEC_APERTURA) AS ANNEE_OUVERTURE, COUNT(*) AS CREDITS,
       SUM(MANQUE_RECUS) AS CAPITAL_SANS_RECU
FROM #F
WHERE TEMOIN LIKE 'B%' AND FEC_APERTURA >= '2023-01-01'
GROUP BY PERIODE, YEAR(FEC_APERTURA)
ORDER BY PERIODE, 3;

PRINT '=== N7b. « RECU ABSENT » : les 15 plus gros de 2026, ouverts depuis 2024 ===';
SELECT TOP 15 'N7b' AS RESULTAT, COD_AGENCIA, NUM_CREDITO, DECAISSE, RECUS, MOUVEMENTS, MANQUE_RECUS, NB_RECUS,
       NB_MOUVEMENTS, FEC_APERTURA, FEC_CANCELACION
FROM #F
WHERE TEMOIN LIKE 'B%' AND PERIODE = '2026' AND FEC_APERTURA >= '2024-01-01'
ORDER BY MANQUE_RECUS DESC;

-- ------------------------------------------------------------------ trois dossiers a lire en entier
SELECT NUM_CREDITO, COD_AGENCIA INTO #X FROM PR.PR_CREDITOS
WHERE (COD_AGENCIA = 362 AND NUM_CREDITO = 494933)
   OR (COD_AGENCIA = 102 AND NUM_CREDITO = 522014)
   OR (COD_AGENCIA = 357 AND NUM_CREDITO = 486813);

PRINT '=== N8a. TROIS DOSSIERS : la fiche ===';
SELECT 'N8a' AS RESULTAT, f.COD_AGENCIA, f.NUM_CREDITO, f.DECAISSE, f.RECUS, f.MOUVEMENTS, f.MANQUE_RECUS,
       f.MANQUE_MOUVEMENTS, f.TEMOIN, f.FEC_APERTURA, f.FEC_CANCELACION, f.CANT_CUOTAS, f.NB_LIGNES,
       f.CAPITAL_DU_PLAN, f.CAP_FERME
FROM #F f JOIN #X x ON x.NUM_CREDITO = f.NUM_CREDITO
ORDER BY f.NUM_CREDITO;

PRINT '=== N8b. TROIS DOSSIERS : le plan ===';
SELECT 'N8b' AS RESULTAT, P.COD_AGENCIA, P.NUM_CREDITO, P.NUM_CUOTA, P.FEC_CUOTA, P.FEC_CANCELACION, P.IND_ESTADO,
       P.MON_PRINCIPAL, P.MON_INT, P.SAL_PRINCIPAL, P.SAL_INT, P.SAL_CREDITO, P.NUM_RECIBO
FROM PR.PR_PLAN_PAGOS P JOIN #X x ON x.NUM_CREDITO = P.NUM_CREDITO AND x.COD_AGENCIA = P.COD_AGENCIA
ORDER BY P.NUM_CREDITO, P.NUM_CUOTA;

PRINT '=== N8c. TROIS DOSSIERS : les recus (toutes agences) ===';
SELECT 'N8c' AS RESULTAT, R.COD_AGENCIA, R.NUM_CREDITO, R.NUM_SECUENCIA, R.FEC_RECIBO, R.TIP_TRANSACCION,
       R.SAL_ANT, R.MON_PRINCIPAL, R.MON_INT, R.MON_TOTAL_PAGAR, R.NUM_CUOTA, R.IND_FORMA_PAGO
FROM PR.PR_RECIBOS R JOIN #X x ON x.NUM_CREDITO = R.NUM_CREDITO
ORDER BY R.NUM_CREDITO, R.FEC_RECIBO, R.NUM_SECUENCIA;

PRINT '=== N8d. TROIS DOSSIERS : les mouvements (sans le texte libre) ===';
SELECT 'N8d' AS RESULTAT, V.COD_AGENCIA, V.NUM_CREDITO, V.NUM_MOVIMIENTO, V.TIP_TRANSACCION, V.SUB_TIP_TRANSACCION,
       V.FEC_MOVIMIENTO, V.MON_MOVIMIENTO, V.MON_PRINCIPAL, V.MON_INT, V.NUM_RECIBO, V.COD_AGENCIA_MOV, V.IND_ESTADO
FROM PR.PR_MOVIMIENTOS V JOIN #X x ON x.NUM_CREDITO = V.NUM_CREDITO AND x.COD_AGENCIA = V.COD_AGENCIA
ORDER BY V.NUM_CREDITO, V.FEC_MOVIMIENTO, V.NUM_MOVIMIENTO;

SELECT 'FIN' AS RESULTAT, DATEDIFF(SECOND, @t0, SYSDATETIME()) AS DUREE_SECONDES;

DROP TABLE #X; DROP TABLE #M; DROP TABLE #F; DROP TABLE #PL; DROP TABLE #MV; DROP TABLE #RA; DROP TABLE #C;
