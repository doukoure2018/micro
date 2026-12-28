/* ============================================================================================
   LOT 2 - CREDITS CLOTURES DONT LE CAPITAL N'A PAS ETE ENTIEREMENT PAYE : mesure prealable
   ============================================================================================
   A lancer dans SSMS sur la PRODUCTION (SRV-VM-1, base BDCRG). LECTURE SEULE : aucun INSERT,
   UPDATE ou DELETE sur SAF, seulement des tables temporaires de session (#...).

   Pourquoi cette mesure. Le script d'origine (« credits et plan pagos clotures avec restant du »)
   lit le reste sur les echeances FERMEES du plan. La mesure du 28/12/2026 a montre que ce reste
   n'est pas fiable : un credit rembourse par anticipation garde ses montants d'origine au plan
   (1 300 des 1 576 credits de 2026). Le juge retenu pour le lot 2 est donc le RECU :
       capital manquant = montant decaisse - capital des recus (hors decaissement).

   Ce que la mesure doit dire avant d'ecrire le lot 2 :
     L1  combien de credits clos depuis 2025 ont un capital manquant, et pour combien ;
         et ce que change la lecture des recus PAR AGENCE (recu d'un credit homonyme, cf. 486888) ;
     L2  comment ils se repartissent : deja suivis par le volet 1 (echeances encore ouvertes),
         vus par le script d'origine (echeances fermees portant du capital), ou vus par PERSONNE
         (plan remis a zero) ;
     L3  refinancement probable et type du dernier recu ;
     L4  part du capital manquante (jamais paye, plus de la moitie, moins de 5 %) ;
     L5  le plan confirme-t-il le montant donne par les recus ;
     L6  montant octroye ou montant decaisse : lequel sert de reference ;
     L7  les 40 plus gros de 2026, hors volet 1 et hors refinancement ;
     L8  quatre dossiers complets, un par situation, a lire ligne a ligne.
   ============================================================================================ */

SET NOCOUNT ON;
DECLARE @debut DATE = '2025-01-01';
DECLARE @seuil DECIMAL(20,2) = 1000;
DECLARE @t0 DATETIME2 = SYSDATETIME();

IF OBJECT_ID('tempdb..#C')  IS NOT NULL DROP TABLE #C;
IF OBJECT_ID('tempdb..#RA') IS NOT NULL DROP TABLE #RA;
IF OBJECT_ID('tempdb..#RN') IS NOT NULL DROP TABLE #RN;
IF OBJECT_ID('tempdb..#PL') IS NOT NULL DROP TABLE #PL;
IF OBJECT_ID('tempdb..#F')  IS NOT NULL DROP TABLE #F;
IF OBJECT_ID('tempdb..#M')  IS NOT NULL DROP TABLE #M;
IF OBJECT_ID('tempdb..#X')  IS NOT NULL DROP TABLE #X;

PRINT '=== L0. SERVEUR ET FRAICHEUR ===';
SELECT 'L0' AS RESULTAT, @@SERVERNAME AS SERVEUR, GETDATE() AS MAINTENANT,
       (SELECT MAX(FEC_APERTURA) FROM PR.PR_CREDITOS)    AS DERNIERE_OUVERTURE,
       (SELECT MAX(FEC_CANCELACION) FROM PR.PR_CREDITOS) AS DERNIERE_CLOTURE;

-- ------------------------------------------------------------------ les credits clos depuis @debut
SELECT C.COD_EMPRESA, C.COD_AGENCIA, C.NUM_CREDITO, C.COD_CLIENTE, C.TIP_CREDITO,
       ISNULL(C.MON_CREDITO, 0) AS MON_CREDITO, ISNULL(C.MON_DESEMBOLSADO, 0) AS MON_DESEMBOLSADO,
       ISNULL(C.MON_SALDO, 0) AS MON_SALDO, C.CANT_CUOTAS, C.FEC_APERTURA, C.FEC_CANCELACION,
       CASE WHEN YEAR(C.FEC_CANCELACION) >= 2026 THEN '2026' ELSE '2025' END AS PERIODE
INTO #C
FROM PR.PR_CREDITOS C
WHERE C.IND_ESTADO = 'C' AND C.FEC_CANCELACION >= @debut;

-- ------------------------------------------------------------------ leurs recus, par agence
SELECT R.COD_AGENCIA, R.NUM_CREDITO,
       SUM(ISNULL(R.MON_PRINCIPAL, 0)) AS CAPITAL, SUM(ISNULL(R.MON_INT, 0)) AS INTERETS,
       COUNT(*) AS NB_RECUS, MAX(R.FEC_RECIBO) AS DERNIER_RECU
INTO #RA
FROM PR.PR_RECIBOS R
JOIN #C c ON c.NUM_CREDITO = R.NUM_CREDITO
WHERE R.TIP_TRANSACCION <> 3
GROUP BY R.COD_AGENCIA, R.NUM_CREDITO;

-- les memes, toutes agences confondues (la lecture actuelle de digi)
SELECT NUM_CREDITO, SUM(CAPITAL) AS CAPITAL, SUM(NB_RECUS) AS NB_RECUS, COUNT(*) AS NB_AGENCES
INTO #RN
FROM #RA
GROUP BY NUM_CREDITO;

-- ------------------------------------------------------------------ leur plan, dans leur agence
SELECT P.COD_AGENCIA, P.NUM_CREDITO, COUNT(*) AS NB_LIGNES,
       SUM(CASE WHEN P.IND_ESTADO = 'A' THEN 1 ELSE 0 END) AS NB_OUVERTES,
       SUM(CASE WHEN P.IND_ESTADO = 'A' THEN ISNULL(P.SAL_PRINCIPAL, 0) ELSE 0 END) AS CAP_OUVERT,
       SUM(CASE WHEN P.IND_ESTADO = 'C' AND P.SAL_PRINCIPAL > 0 THEN P.SAL_PRINCIPAL ELSE 0 END) AS CAP_FERME,
       SUM(CASE WHEN P.IND_ESTADO = 'C' AND P.SAL_INT > 0 THEN P.SAL_INT ELSE 0 END) AS INT_FERME
INTO #PL
FROM PR.PR_PLAN_PAGOS P
JOIN #C c ON c.NUM_CREDITO = P.NUM_CREDITO AND c.COD_AGENCIA = P.COD_AGENCIA
WHERE P.NUM_CUOTA <> 0
GROUP BY P.COD_AGENCIA, P.NUM_CREDITO;

-- ------------------------------------------------------------------ la fiche de chaque credit
SELECT c.*,
       ISNULL(ra.CAPITAL, 0)  AS PAYE_AGENCE,  ISNULL(ra.NB_RECUS, 0) AS NB_RECUS_AGENCE,
       ISNULL(ra.INTERETS, 0) AS INTERETS_PAYES, ra.DERNIER_RECU,
       ISNULL(rn.CAPITAL, 0)  AS PAYE_TOUTES,  ISNULL(rn.NB_AGENCES, 0) AS NB_AGENCES_RECUS,
       c.MON_DESEMBOLSADO - ISNULL(ra.CAPITAL, 0) AS MANQUANT_AGENCE,
       c.MON_DESEMBOLSADO - ISNULL(rn.CAPITAL, 0) AS MANQUANT_TOUTES,
       ISNULL(pl.NB_LIGNES, 0) AS NB_LIGNES, ISNULL(pl.NB_OUVERTES, 0) AS NB_OUVERTES,
       ISNULL(pl.CAP_OUVERT, 0) AS CAP_OUVERT, ISNULL(pl.CAP_FERME, 0) AS CAP_FERME,
       ISNULL(pl.INT_FERME, 0) AS INT_FERME,
       CASE WHEN pl.NUM_CREDITO IS NULL        THEN '4. AUCUNE LIGNE AU PLAN'
            WHEN pl.NB_OUVERTES > 0            THEN '1. ECHEANCES ENCORE OUVERTES (deja suivi, volet 1)'
            WHEN pl.CAP_FERME > @seuil         THEN '2. ECHEANCES FERMEES PORTANT DU CAPITAL (vu par le script d origine)'
            ELSE                                    '3. PLAN REMIS A ZERO (vu par personne)'
       END AS SITUATION_PLAN
INTO #F
FROM #C c
LEFT JOIN #RA ra ON ra.NUM_CREDITO = c.NUM_CREDITO AND ra.COD_AGENCIA = c.COD_AGENCIA
LEFT JOIN #RN rn ON rn.NUM_CREDITO = c.NUM_CREDITO
LEFT JOIN #PL pl ON pl.NUM_CREDITO = c.NUM_CREDITO AND pl.COD_AGENCIA = c.COD_AGENCIA;

PRINT '=== L1. VOLUMES, ET CE QUE CHANGE LA LECTURE DES RECUS PAR AGENCE ===';
SELECT 'L1' AS RESULTAT, PERIODE,
       COUNT(*) AS CREDITS_CLOS,
       SUM(CASE WHEN MON_DESEMBOLSADO <= 0 THEN 1 ELSE 0 END) AS JAMAIS_DECAISSES,
       SUM(CASE WHEN MANQUANT_AGENCE > @seuil AND MON_DESEMBOLSADO > 0 THEN 1 ELSE 0 END) AS MANQUANT_PAR_AGENCE,
       SUM(CASE WHEN MANQUANT_AGENCE > @seuil AND MON_DESEMBOLSADO > 0 THEN MANQUANT_AGENCE ELSE 0 END) AS MONTANT_PAR_AGENCE,
       SUM(CASE WHEN MANQUANT_TOUTES > @seuil AND MON_DESEMBOLSADO > 0 THEN 1 ELSE 0 END) AS MANQUANT_TOUTES_AGENCES,
       SUM(CASE WHEN MANQUANT_TOUTES > @seuil AND MON_DESEMBOLSADO > 0 THEN MANQUANT_TOUTES ELSE 0 END) AS MONTANT_TOUTES_AGENCES,
       SUM(CASE WHEN MANQUANT_AGENCE > @seuil AND MANQUANT_TOUTES <= @seuil AND MON_DESEMBOLSADO > 0 THEN 1 ELSE 0 END) AS MASQUES_PAR_UN_RECU_HOMONYME,
       SUM(CASE WHEN NB_AGENCES_RECUS > 1 THEN 1 ELSE 0 END) AS CREDITS_A_RECUS_DE_PLUSIEURS_AGENCES,
       SUM(CASE WHEN MANQUANT_AGENCE < -@seuil THEN 1 ELSE 0 END) AS TROP_PERCU_PAR_AGENCE
FROM #F
GROUP BY PERIODE
ORDER BY PERIODE;

-- ------------------------------------------------------------------ la population du lot 2
SELECT f.*,
       CASE WHEN f.NB_RECUS_AGENCE = 0                                THEN '1. AUCUN RECU (100 %)'
            WHEN f.MANQUANT_AGENCE >= f.MON_DESEMBOLSADO * 0.50       THEN '2. PLUS DE LA MOITIE'
            WHEN f.MANQUANT_AGENCE >= f.MON_DESEMBOLSADO * 0.05       THEN '3. DE 5 % A 50 %'
            ELSE                                                           '4. MOINS DE 5 %'
       END AS PART_MANQUANTE,
       nx.NUM_CREDITO AS CREDIT_SUIVANT,
       dr.TIP_TRANSACCION AS TYPE_DERNIER_RECU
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
             WHERE r.NUM_CREDITO = f.NUM_CREDITO AND r.COD_AGENCIA = f.COD_AGENCIA
               AND r.TIP_TRANSACCION <> 3
             ORDER BY r.FEC_RECIBO DESC, r.NUM_SECUENCIA DESC) dr
WHERE f.MON_DESEMBOLSADO > 0 AND f.MANQUANT_AGENCE > @seuil;

PRINT '=== L2. OU SONT-ILS AUJOURD HUI : volet 1, script d origine, ou personne ===';
SELECT 'L2' AS RESULTAT, PERIODE, SITUATION_PLAN, COUNT(*) AS CREDITS,
       SUM(MANQUANT_AGENCE) AS CAPITAL_MANQUANT, SUM(CAP_FERME) AS CAPITAL_AU_PLAN_FERME,
       SUM(CAP_OUVERT) AS CAPITAL_AU_PLAN_OUVERT
FROM #M
GROUP BY PERIODE, SITUATION_PLAN
ORDER BY PERIODE, SITUATION_PLAN;

PRINT '=== L3. HORS VOLET 1 : refinancement probable et type du dernier recu ===';
SELECT 'L3' AS RESULTAT, PERIODE,
       CASE WHEN CREDIT_SUIVANT IS NOT NULL THEN 'AUTRE CREDIT DU CLIENT A 15 JOURS' ELSE 'AUCUN AUTRE CREDIT' END AS REFINANCEMENT,
       TYPE_DERNIER_RECU, COUNT(*) AS CREDITS, SUM(MANQUANT_AGENCE) AS CAPITAL_MANQUANT
FROM #M
WHERE NB_OUVERTES = 0
GROUP BY PERIODE, CASE WHEN CREDIT_SUIVANT IS NOT NULL THEN 'AUTRE CREDIT DU CLIENT A 15 JOURS' ELSE 'AUCUN AUTRE CREDIT' END,
         TYPE_DERNIER_RECU
ORDER BY PERIODE, 3, 4;

PRINT '=== L4. HORS VOLET 1 ET HORS REFINANCEMENT : part du capital manquante ===';
SELECT 'L4' AS RESULTAT, PERIODE, PART_MANQUANTE, COUNT(*) AS CREDITS,
       SUM(MANQUANT_AGENCE) AS CAPITAL_MANQUANT, SUM(MON_DESEMBOLSADO) AS DECAISSE
FROM #M
WHERE NB_OUVERTES = 0 AND CREDIT_SUIVANT IS NULL
GROUP BY PERIODE, PART_MANQUANTE
ORDER BY PERIODE, PART_MANQUANTE;

PRINT '=== L5. HORS VOLET 1 : le plan confirme-t-il le montant donne par les recus ===';
SELECT 'L5' AS RESULTAT, PERIODE,
       CASE WHEN CAP_FERME <= @seuil                          THEN '3. le plan ne porte rien'
            WHEN ABS(CAP_FERME - MANQUANT_AGENCE) <= @seuil   THEN '1. le plan porte le meme montant'
            WHEN CAP_FERME > MANQUANT_AGENCE                  THEN '2a. le plan porte PLUS que le manque'
            ELSE                                                   '2b. le plan porte MOINS que le manque'
       END AS ACCORD_PLAN_RECUS,
       COUNT(*) AS CREDITS, SUM(MANQUANT_AGENCE) AS CAPITAL_MANQUANT, SUM(CAP_FERME) AS CAPITAL_AU_PLAN
FROM #M
WHERE NB_OUVERTES = 0
GROUP BY PERIODE,
         CASE WHEN CAP_FERME <= @seuil                          THEN '3. le plan ne porte rien'
              WHEN ABS(CAP_FERME - MANQUANT_AGENCE) <= @seuil   THEN '1. le plan porte le meme montant'
              WHEN CAP_FERME > MANQUANT_AGENCE                  THEN '2a. le plan porte PLUS que le manque'
              ELSE                                                   '2b. le plan porte MOINS que le manque'
         END
ORDER BY PERIODE, 3;

PRINT '=== L6. REFERENCE : montant octroye ou montant decaisse ===';
SELECT 'L6' AS RESULTAT, PERIODE,
       SUM(CASE WHEN ABS(MON_CREDITO - MON_DESEMBOLSADO) > @seuil THEN 1 ELSE 0 END) AS OCTROYE_DIFFERENT_DU_DECAISSE,
       SUM(CASE WHEN MON_DESEMBOLSADO > 0 AND MON_CREDITO - PAYE_AGENCE > @seuil THEN 1 ELSE 0 END) AS MANQUANT_SI_REFERENCE_OCTROYE,
       SUM(CASE WHEN MON_DESEMBOLSADO > 0 AND MON_DESEMBOLSADO - PAYE_AGENCE > @seuil THEN 1 ELSE 0 END) AS MANQUANT_SI_REFERENCE_DECAISSE
FROM #F
GROUP BY PERIODE
ORDER BY PERIODE;

PRINT '=== L7. LES 40 PLUS GROS DE 2026, hors volet 1 et hors refinancement ===';
SELECT TOP 40 'L7' AS RESULTAT, COD_AGENCIA, NUM_CREDITO, COD_CLIENTE, TIP_CREDITO, MON_CREDITO, MON_DESEMBOLSADO,
       PAYE_AGENCE, MANQUANT_AGENCE, NB_RECUS_AGENCE, INTERETS_PAYES, TYPE_DERNIER_RECU, DERNIER_RECU,
       FEC_APERTURA, FEC_CANCELACION, CANT_CUOTAS, NB_LIGNES, CAP_FERME, INT_FERME, SITUATION_PLAN, PART_MANQUANTE
FROM #M
WHERE PERIODE = '2026' AND NB_OUVERTES = 0 AND CREDIT_SUIVANT IS NULL
ORDER BY MANQUANT_AGENCE DESC;

-- ------------------------------------------------------------------ quatre dossiers a lire en entier
-- Le plus gros de 2026 dans chaque situation : plan qui confirme, plan a zero, jamais paye,
-- refinancement probable.
SELECT NUM_CREDITO, COD_AGENCIA, CAS INTO #X FROM (
    SELECT * FROM (SELECT TOP 1 NUM_CREDITO, COD_AGENCIA, 'A. le plan ferme porte le manque' AS CAS FROM #M
     WHERE PERIODE = '2026' AND NB_OUVERTES = 0 AND CREDIT_SUIVANT IS NULL AND NB_RECUS_AGENCE > 0 AND CAP_FERME > @seuil
     ORDER BY MANQUANT_AGENCE DESC) a
    UNION ALL
    SELECT * FROM (SELECT TOP 1 NUM_CREDITO, COD_AGENCIA, 'B. plan remis a zero' AS CAS FROM #M
     WHERE PERIODE = '2026' AND NB_OUVERTES = 0 AND CREDIT_SUIVANT IS NULL AND NB_RECUS_AGENCE > 0 AND CAP_FERME <= @seuil
     ORDER BY MANQUANT_AGENCE DESC) b
    UNION ALL
    SELECT * FROM (SELECT TOP 1 NUM_CREDITO, COD_AGENCIA, 'C. aucun recu' AS CAS FROM #M
     WHERE PERIODE = '2026' AND NB_OUVERTES = 0 AND CREDIT_SUIVANT IS NULL AND NB_RECUS_AGENCE = 0
     ORDER BY MANQUANT_AGENCE DESC) c
    UNION ALL
    SELECT * FROM (SELECT TOP 1 NUM_CREDITO, COD_AGENCIA, 'D. refinancement probable' AS CAS FROM #M
     WHERE PERIODE = '2026' AND NB_OUVERTES = 0 AND CREDIT_SUIVANT IS NOT NULL
     ORDER BY MANQUANT_AGENCE DESC) d
) x;

PRINT '=== L8a. LES QUATRE DOSSIERS : la fiche ===';
SELECT 'L8a' AS RESULTAT, x.CAS, m.COD_AGENCIA, m.NUM_CREDITO, m.COD_CLIENTE, m.TIP_CREDITO, m.MON_CREDITO, m.MON_DESEMBOLSADO,
       m.MON_SALDO, m.PAYE_AGENCE, m.PAYE_TOUTES, m.MANQUANT_AGENCE, m.NB_RECUS_AGENCE, m.NB_AGENCES_RECUS,
       m.FEC_APERTURA, m.FEC_CANCELACION, m.CANT_CUOTAS, m.NB_LIGNES, m.CAP_FERME, m.INT_FERME, m.CREDIT_SUIVANT
FROM #X x JOIN #M m ON m.NUM_CREDITO = x.NUM_CREDITO
ORDER BY x.CAS;

PRINT '=== L8b. LES QUATRE DOSSIERS : le plan de paiement ===';
SELECT 'L8b' AS RESULTAT, x.CAS, P.COD_AGENCIA, P.NUM_CREDITO, P.NUM_CUOTA, P.FEC_CUOTA, P.FEC_CANCELACION, P.IND_ESTADO,
       P.MON_PRINCIPAL, P.MON_INT, P.SAL_PRINCIPAL, P.SAL_INT, P.SAL_CREDITO, P.NUM_RECIBO
FROM PR.PR_PLAN_PAGOS P JOIN #X x ON x.NUM_CREDITO = P.NUM_CREDITO
ORDER BY x.CAS, P.COD_AGENCIA, P.NUM_CUOTA;

PRINT '=== L8c. LES QUATRE DOSSIERS : les recus (toutes agences, pour voir un eventuel homonyme) ===';
SELECT 'L8c' AS RESULTAT, x.CAS, R.COD_AGENCIA, R.NUM_CREDITO, R.NUM_SECUENCIA, R.FEC_RECIBO, R.TIP_TRANSACCION,
       R.SAL_ANT, R.MON_PRINCIPAL, R.MON_INT, R.MON_CARGOS, R.MON_TOTAL_PAGAR, R.NUM_CUOTA, R.IND_FORMA_PAGO
FROM PR.PR_RECIBOS R JOIN #X x ON x.NUM_CREDITO = R.NUM_CREDITO
ORDER BY x.CAS, R.FEC_RECIBO, R.NUM_SECUENCIA;

PRINT '=== L8d. LES QUATRE DOSSIERS : les mouvements ===';
SELECT 'L8d' AS RESULTAT, x.CAS, M.*
FROM PR.PR_MOVIMIENTOS M JOIN #X x ON x.NUM_CREDITO = M.NUM_CREDITO
ORDER BY x.CAS, M.FEC_MOVIMIENTO;

SELECT 'FIN' AS RESULTAT, DATEDIFF(SECOND, @t0, SYSDATETIME()) AS DUREE_SECONDES;

DROP TABLE #X; DROP TABLE #M; DROP TABLE #F; DROP TABLE #PL; DROP TABLE #RN; DROP TABLE #RA; DROP TABLE #C;
