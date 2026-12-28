# Alerte des crédits clôturés avec reste dû : architecture de développement

*DSIG · 15/12/2026 · même modèle que l'alerte des comptes mal adossés ([Architecture_Alerte_Comptes_Mal_Adosses.md](Architecture_Alerte_Comptes_Mal_Adosses.md))*

L'alerte repose sur trois briques : une requête SQL dans SAF, une tâche horaire dans `ecreditservice` qui tient un journal des anomalies, et le canal de courriel commun à toutes les alertes. Elle est un palliatif en attendant un correctif de l'éditeur.

## 1. Le principe

SAF2000 clôture un crédit (état `C`, `MON_SALDO = 0`) lors d'un paiement qui ne couvre pas la somme due, par le prélèvement automatique (`PR_BIT_PAGO_MASIVO`) ou par un paiement ordinaire. Le crédit sort du portefeuille et du PAR, mais son plan de paiement garde des échéances ouvertes : l'argent n'a jamais été encaissé.

**Mesure du 15/12/2026 :** 3 680 crédits clôturés entre 2022 et 2026 avec un reste dû supérieur à 1 000 GNF, pour 3,26 milliards GNF, dont 874 avec du capital non remboursé (1,39 milliard). Le flux continue : 20 à 35 nouveaux cas par mois. Juste après la clôture, l'argent est souvent encore sur le compte de remboursement : la détection rapide permet de régulariser.

Un crédit est en anomalie si :

- il est à l'état `C` avec `MON_SALDO = 0` ;
- il a été clôturé (`FEC_CANCELACION`) à partir de la **date de départ, une date fixe** ;
- il garde au moins une échéance à l'état `A` (hors échéance 0) ;
- son reste total dépasse **strictement** le seuil, sans reste de capital ni d'intérêts négatif.

**Reste dû** = somme de `SAL_PRINCIPAL`, `SAL_INT`, `SAL_COMISION` et `SAL_POLIZA` sur les **seules** échéances à l'état `A`. Une échéance à l'état `C` porte en général zéro dans ces colonnes (mesure du 28/12/2026 : 43 094 échéances fermées sur 2 049 060 gardent du capital) ; elle garde ses montants d'origine quand le crédit a été soldé d'un coup, par un remboursement anticipé par exemple, car SAF ne remet alors pas le plan à zéro. Il ne faut donc jamais additionner les échéances fermées.

Chaque crédit est rangé dans **une seule** famille, dans cet ordre de priorité :

| Famille | Règle | Courriel |
|---|---|---|
| `REFINANCEMENT_PROBABLE` | un autre crédit du client ouvert à ±15 jours de la clôture | non |
| `CLOTURE_SANS_PAIEMENT` | aucun reçu hors décaissement | toujours |
| `CAPITAL_NON_REMBOURSE` | reste de capital > 0 et capital payé < montant octroyé | toujours |
| `INTERETS_NON_ENCAISSES` | capital soldé, il reste des intérêts ou des frais | au-delà du seuil d'alerte intérêts |
| `PLAN_NON_MIS_A_JOUR` | tous les autres cas | non |

Deux indicateurs sont calculés pour chaque crédit et affichés à l'écran, dans l'export et dans le courriel :

- **prélèvement partiel** : la dernière ligne de prélèvement automatique a prélevé moins que ce qui était dû ;
- **récupérable sur le compte** : le solde du compte de remboursement couvre le reste dû.

Script de référence (T-SQL, lecture seule) : `docs/credits_clotures_reste_du.sql`.

## 2. Le parcours d'une alerte

```
SAF PRODUCTION (SQL Server, via le VPN bancaire)
   │  requête SQL_CREDITS_CLOTURES_RESTE_DU (lecture seule, délai long)
   │  + CreditClotureResteDuRegle (famille et indicateurs, en Java)
   ▼
ebanking ── GET /ebanking/portefeuille/credits-clotures-reste-du?dateDebut=…&seuil=…
   ▼
ecreditservice ── CreditClotureResteDuService.surveiller()
   │  chaque heure à HH:40, de 06h à 20h GMT (15 min après les comptes mal adossés,
   │  même minute que les comptes hors agence : un seul fil d'ordonnancement, l'une attend l'autre)
   │  compare au journal credit_cloture_anomalie (Postgres, V240)
   ▼
événement PORTEFEUILLE_ALERTE ──► Kafka ──► notificationservice ──► courriel
   │
   └─► écran « Crédits clôturés avec reste dû » (/ecredit/credits-clotures-reste-du)
```

### ebanking : la lecture SAF et le classement

Seul `ebanking` parle à SAF. La lecture se fait toujours sur la base PRODUCTION : la régularisation se fait juste après la clôture, et la sauvegarde de la veille arriverait trop tard.

La requête reprend la requête de référence, avec quatre précautions :

- le filtre sur la clôture passe **avant** le calcul des restes, car `PR_PLAN_PAGOS` est volumineuse ;
- les lectures annexes (dernière opération, prélèvement, crédit suivant) passent par des `OUTER APPLY … TOP 1`, qui ramènent une ligne par crédit ;
- toutes les jointures portent `COD_EMPRESA`, sauf `PR_BIT_PAGO_MASIVO`, où la présence de cette colonne n'est pas confirmée ;
- la requête utilise le délai long (110 s).

La date de départ et le seuil ne sont **pas** réglés dans ebanking : ecreditservice les transmet à chaque appel, si bien que la règle n'a qu'un endroit où se régler.

**Le classement est en Java, à un seul endroit** : `CreditClotureResteDuRegle`, dans le module `clients`. Ebanking l'applique à la liste, et ecreditservice le rejoue sur le dossier d'un seul crédit lors d'une vérification à la demande. Les comptes mal adossés avaient dû entretenir deux versions de leur règle, une en SQL et une en Java ; ici, il n'y en a qu'une.

### ecreditservice : la tâche horaire

À chaque passage :

1. **Si SAF est en clôture** (le compte de lecture est désactivé après 17h), le passage est noté « IGNORE » (en pause), pas en échec.
2. **Il lit la liste complète** en transmettant la date de départ et le seuil.
3. **Il la compare au journal** `credit_cloture_anomalie`, clé par clé (`agence-numéro de crédit`) :
   - crédit déjà connu : la ligne est rafraîchie (restes, solde du compte, indicateurs), sans nouveau courriel ;
   - crédit connu dont la **famille a changé** : il est signalé, s'il ne l'a jamais été ;
   - crédit **nouveau** : une ligne est créée, et le crédit est signalé s'il relève du courriel ;
   - ligne absente de la liste SAF : le crédit n'est plus en anomalie (plan soldé ou crédit rouvert), la ligne est close.
4. **Au tout premier passage**, le stock entre comme « déjà connu », avec un seul **état des lieux** par famille et non un courriel par crédit.
5. **Il écrit le résultat** dans le journal des exécutions (`CREDIT_CLOTURE_RESTE_DU` : SUCCES, ECHEC ou IGNORE, durée, chiffres).

**Pourquoi une date de départ fixe.** Avec une fenêtre glissante, un crédit toujours en anomalie finirait par sortir de la liste SAF parce qu'il vieillit, et `cloreLesAbsents` le refermerait à tort comme « régularisé ». Avec une date fixe, l'absence d'un crédit dans la liste signifie bien qu'il n'est plus en anomalie. Pour la même raison, **reculer** la date de départ après la mise en service refermerait à tort les lignes clôturées avant la nouvelle date.

**« À traiter ».** La colonne `a_traiter` est posée par le service à chaque passage, à partir des réglages : familles alertées, et seuil pour les intérêts seuls. L'écran, la relance, « Mon tableau » et le courriel partagent donc exactement la même définition.

### Le courriel

Le service publie un événement `PORTEFEUILLE_ALERTE`, qui passe par Kafka jusqu'à `notificationservice`. Pour chaque crédit, le courriel indique : le point de service, le numéro, le client, la nature, le montant du crédit, le reste de capital, le reste d'intérêts, la date de clôture, le prélèvement partiel et le caractère récupérable (avec le solde du compte quand il l'est).

- **Destinataires :** les porteurs de la rubrique du réglage `credit.cloture.rubrique`, par défaut `CREDITS_NEGATIFS`. Ce sont les mêmes que pour les comptes mal adossés, résolus par rôle **ou** département (`porteursParRoleOuDepartement`), pour que la DE, la DF et l'inspection soient atteintes.
- **Pas de courriel au DA.**

### La relance

Une seconde tâche passe à 09h20 GMT, du lundi au vendredi, après le passage de 08h40. Elle n'envoie un courriel que s'il y a matière :

- les crédits pris en charge depuis plus de 7 jours et toujours ouverts ;
- ceux que personne n'a pris en charge depuis plus de 14 jours.

Chaque ligne n'est rappelée qu'une fois par semaine (`derniere_relance_at`, `nb_relances`).

## 3. L'écran

L'écran « Crédits clôturés avec reste dû » est rangé sous « Crédits négatifs », à côté de « Comptes mal adossés ». Il apparaît dans les deux menus, « Contrôles SAF » et « Caisse & comptes », et une ligne dans « Mon tableau » renvoie vers lui.

**Fonctions :**

- quatre tuiles : à traiter, **récupérables sur le compte** (cliquable, filtre), stock complet avec le reste dû et la part de capital, prises en charge ;
- regroupements par nature, par point de service et par usager de saisie ;
- filtres et export Excel en 4 feuilles ;
- prise en charge avec commentaire ;
- vérification à la demande : une ligne, ou toutes les prises en charge, sont confrontées tout de suite à la production ;
- bouton « dossier » : il interroge SAF et montre les échéances encore ouvertes, les reçus, la dernière opération, la dernière ligne de prélèvement automatique et le solde du compte de remboursement.

**Droits d'accès :** la lecture est ouverte à `CREDITS_NEGATIFS` et à `AUDIT_CAISSE` ; l'écriture (prise en charge, vérification) est réservée à `CREDITS_NEGATIFS`.

## 4. Où se trouve le code

| Couche | Fichier |
|---|---|
| Règle partagée (familles, indicateurs, filtre) | `clients/.../portefeuille/CreditClotureResteDuRegle.java` |
| DTO inter-services | `clients/.../portefeuille/CreditClotureResteDuDto.java`, `DossierCreditClotureSafDto.java` |
| Client Feign | `clients/.../EbankingPortefeuilleClient.java` |
| Requêtes SAF | `ebanking/.../repository/PortefeuilleRepository.java` (`SQL_CREDITS_CLOTURES_RESTE_DU`, `SQL_CLOTURE_*`) |
| Points d'entrée ebanking | `ebanking/.../controller/PortefeuilleController.java` |
| Surveillance, relance, courriels, écran | `ecreditservice/.../service/CreditClotureResteDuService.java` |
| Vérification à la demande | `ecreditservice/.../service/CreditClotureResteDuVerdict.java` |
| Journal et lectures de l'écran | `ecreditservice/.../repository/CreditClotureResteDuRepository.java` |
| Écran et export | `CreditClotureResteDuResource`, `CreditClotureResteDuExcelUtils`, `CreditClotureResteDuDtos` |
| Mon tableau | `MonTableauRepository.creditsCloturesResteDuATraiter`, `MonTableauService` |
| Table | migration V240 |
| Front | `pages/dashboard/credits-clotures-reste-du/`, `interface/credit-cloture-reste-du.ts`, `user.service.ts`, `dashboard.routes.ts`, `app.menu.ts` |
| Tests | `CreditClotureResteDuRegleTest`, `CreditClotureResteDuVerdictTest`, `CreditClotureResteDuServiceTest`, `CreditClotureResteDuSqlTest`, `CreditClotureResteDuExcelUtilsTest`, `CreditsCloturesResteDuSqlTest` (ebanking), `AlertesSafDestinatairesTest` |

### Réglages

| Clé | Défaut | Rôle |
|---|---|---|
| `credit.cloture.actif` | `true` | active la surveillance |
| `credit.cloture.cron` | `0 40 6-20 * * *` (GMT) | passage horaire, décalé de l'alerte des comptes mal adossés |
| `credit.cloture.date-debut` | `2026-01-01` | date de départ, **fixe** |
| `credit.cloture.seuil-reste` | `1000` | en GNF ; en dessous, l'écart est un arrondi |
| `credit.cloture.seuil-alerte-interets` | `100000` | en GNF ; seuil du courriel pour les intérêts seuls |
| `credit.cloture.familles-alerte` | `CLOTURE_SANS_PAIEMENT,CAPITAL_NON_REMBOURSE,INTERETS_NON_ENCAISSES` | familles qui déclenchent un courriel |
| `credit.cloture.rubrique` | `CREDITS_NEGATIFS` | rubrique dont les porteurs reçoivent l'alerte |
| `credit.cloture.relance.cron` | `0 20 9 * * MON-FRI` (GMT) | relance |
| `credit.cloture.relance.jours-pris` / `.jours-non-pris` / `.intervalle` | `7` / `14` / `7` | mêmes valeurs que les comptes mal adossés |

## 5. Limites à connaître

- **La requête n'a pas encore été exécutée par digi sur SAF.** Elle reprend la requête de référence, validée sur SAF par la DSIG, mais la version intégrée (avec l'agence, les noms et l'agent) n'a pas été jouée sur SAF depuis le poste de développement. Le premier passage après déploiement le fera.
- **Les colonnes de `PR_RECIBOS` autres que `MON_PRINCIPAL` et `TIP_TRANSACCION` ne sont pas confirmées.** Le dossier lit les reçus avec `SELECT r.*` et prend la date, le numéro, les intérêts et le total sous plusieurs noms possibles. Une colonne absente laisse le champ vide au lieu de faire échouer le dossier.
- **Les codes d'opération 9 et 11** sont affichés tels quels (« Code 9 »), sans interprétation.
- **Délai d'appel.** La requête de liste a pris **73 s** au premier passage du 15/12/2026. Le client Feign portefeuille attend 150 s (`spring.cloud.openfeign.client.config.ebankingPortefeuilleClient`) ; ebanking coupe à 110 s. L'ancien réglage `feign.client.config.default` d'ecreditservice est ignoré depuis OpenFeign 4 : les autres clients restent à 60 s, avec une nouvelle tentative sur un GET coupé.
- **Un changement de seuil** déplace des crédits d'un côté à l'autre de la règle. Un relèvement du seuil refermera comme « régularisés » les crédits passés en dessous.

## 6. Pièges pris en compte

- **Bloc de texte Java et concaténation SQL** : les requêtes construites par morceaux sont des chaînes ordinaires, et `CreditClotureResteDuSqlTest` cherche un mot-clé collé, dans les deux sens, pour toutes les combinaisons de filtres.
- **Booléen `aTraiter` et Jackson** : Lombok génère `isATraiter()`, que Jackson publie sous le nom `atraiter`. Le champ de l'écran s'appelle donc `estATraiter`.
- **Clôture SAF** : un passage pendant la clôture est une pause, pas une panne.
- **Doublons** : un crédit présent deux fois dans la liste n'est ouvert qu'une fois, et l'index unique partiel du journal reste en place.
- **Lecture seule** : `CreditsCloturesResteDuSqlTest` vérifie qu'aucune requête SAF ne contient d'instruction d'écriture.

## 7. Second volet : crédits vivants sans échéancier (V244, 28/12/2026)

Le même journal, le même écran et le même suivi portent un second volet, sous la route `/dashboards/credits-sans-echeancier`.

### Le principe

Un crédit **vivant** (état `D`) porte un solde, mais son plan de paiement n'a plus rien à appeler. Le retard se lit sur les échéances : ce crédit ne paraît donc jamais en retard, n'entre pas dans le PAR et personne n'est relancé.

Relevé du 28/12/2026 sur la production, par la requête même de digi : **346 crédits**, 1,09 milliard GNF de solde, en 23 secondes.

| Nature | Crédits | Solde SAF | Capital sans échéance |
|---|---|---|---|
| Payé mais non soldé | 133 | 128,2 M | 0 |
| Échéances manquantes | 100 | 469,7 M | 469,7 M |
| Échéances fermées, capital dû | 97 | 430,8 M | 430,8 M |
| Échéances ouvertes à zéro | 6 | 8,6 M | 7,8 M |
| Plan arrêté avant le terme | 10 | 52,9 M | 34,2 M |

Soit **213 crédits et 942,5 M** de capital qu'aucune échéance n'appelle. La mesure exploratoire du même jour annonçait 342 crédits sans échéance ouverte et 67 plans arrêtés avant le terme ; la requête n'en retient que 10 dans cette dernière nature. L'écart n'a pas été expliqué : soit les 67 comptaient des crédits sans échéance ouverte, déjà rangés ailleurs, soit leurs échéances ouvertes portent tout le solde, et la règle ne les retient pas.

**La règle** (`CreditSansEcheancierRegle`, classe pure du module `clients`, jouée par ebanking sur la liste et par ecreditservice sur le dossier d'un crédit) : état `D`, solde supérieur au seuil (1 000 GNF), et l'un des trois constats :

1. aucune échéance ouverte ;
2. des échéances ouvertes qui ne portent plus ni capital, ni intérêts, ni frais ;
3. un plan plus court que `CANT_CUOTAS` dont la dernière ligne est **déjà échue**, et qui laisse plus que le seuil sans échéance.

**Ce qui n'est pas une anomalie.** SAF ne crée que la première ligne du plan à l'octroi et complète le plan à la première échéance : le 28/12/2026, 3 793 crédits de 2026 avaient une seule ligne, aucune échue. Un plan incomplet dont la dernière ligne n'est pas échue n'est donc pas retenu. Ce point reste à confirmer par l'exploitation SAF ; le crédit 558/551319, relu après le 08/01/2027, le dira.

**Cinq natures**, une seule par crédit, dans cet ordre :

| Nature | Constat | Courriel |
|---|---|---|
| `PAYE_NON_SOLDE` « Payé mais non soldé » | les reçus couvrent le capital octroyé, SAF garde un solde et l'état `D` (336/541751) | non, page seule |
| `PLAN_AMPUTE` « Échéances manquantes » | aucune échéance ouverte, moins de lignes que prévu (558/551319) | oui |
| `ECHEANCES_FERMEES` « Échéances fermées, capital dû » | aucune échéance ouverte, plan complet (344/486888, 420/503721) | oui |
| `ECHEANCES_A_ZERO` « Échéances ouvertes à zéro » | des échéances ouvertes qui ne portent ni capital, ni intérêts, ni frais | oui |
| `PLAN_EPUISE` « Plan arrêté avant le terme » | plan incomplet déjà échu, une partie du solde sans échéance (513/486980) | oui |

**Capital sans échéance** = `MON_SALDO` moins le capital des échéances ouvertes. Il est rangé dans `reste_capital` et `reste_total` ; il vaut 0 pour un crédit payé mais non soldé, où rien n'est dû : le montant en cause est alors `mon_saldo`, conservé à part.

### Ce qui diffère du premier volet

- **Lecture SAF** : `GET /ebanking/portefeuille/credits-sans-echeancier?seuil=` (`SQL_CREDITS_SANS_ECHEANCIER`), production forcée, délai long. Le plan **et les reçus** sont joints avec `COD_AGENCIA` : `PR_RECIBOS` porte des reçus d'un autre crédit sous le même numéro (486888, agence 612). Le premier volet joint toujours les reçus sans l'agence : son comportement n'a pas été modifié.
- **Journal** : colonne `volet` (`CLOTURE` par défaut, `SANS_ECHEANCIER`), unicité par volet, et sept colonnes de plus (`ind_estado`, `mon_saldo`, `nb_lignes_plan`, `nb_echeances_prevues`, `capital_ouvert`, `derniere_echeance`, `derniere_fermeture`).
- **Rapprochement borné par volet** : `journalVide`, `ouvertes`, `cloreLesAbsents`, compteurs, synthèses, liste et relance prennent tous le volet. Les deux lectures se suivent dans la même tâche horaire, chacune dans son bloc : une lecture en échec ne referme rien, et le premier passage du second volet est un **état des lieux** unique, pas une rafale.
- **Travaux** : `CREDIT_SANS_ECHEANCIER` et `CREDIT_SANS_ECHEANCIER_RELANCE` dans `alerte_execution` et `alerte_envoi`.
- **Vérification à l'unité** : `CreditSansEcheancierVerdict`. Le dossier porte pour cela les échéances ouvertes et les reçus lus dans l'agence du crédit (`nbEcheancesAgence`, `capitalOuvertAgence`, `resteOuvertAgence`, `capitalPayeAgence`). Crédit clôturé ou solde ramené sous le seuil : régularisé ; crédit passé en contentieux ou radié : hors périmètre.
- **Écran** : mêmes tuiles, synthèses, filtres, prise en charge et export ; trois colonnes changent (solde SAF, capital sans échéance, état du plan). Le rétablissement n'y est pas proposé et le serveur le refuse : il rouvre un crédit clos.
- **Mon tableau** : une ligne « Crédits vivants sans échéancier » à côté de celle des crédits clôturés.

### Où se trouve le code

| Couche | Fichier |
|---|---|
| Règle partagée | `clients/.../portefeuille/CreditSansEcheancierRegle.java` |
| Requête SAF et point d'entrée | `PortefeuilleRepository.SQL_CREDITS_SANS_ECHEANCIER`, `findCreditsSansEcheancier`, `PortefeuilleController` |
| Vérification à la demande | `ecreditservice/.../service/CreditSansEcheancierVerdict.java` |
| Surveillance, courriels, écran, export | les classes du premier volet, bornées par le volet |
| Table | migration V244 |
| Front | le composant du premier volet, sous la route `credits-sans-echeancier` (donnée de route `volet`) |
| Tests | `CreditSansEcheancierRegleTest`, `CreditSansEcheancierVerdictTest`, et les tests du premier volet étendus |
| Contrôle avant déploiement | `docs/detection cellule disparue/Verification_requete_lot1.sql` |

### Réglages

| Clé | Défaut | Rôle |
|---|---|---|
| `credit.sans-echeancier.actif` | `true` | éteint la lecture et la relance du second volet |
| `credit.sans-echeancier.seuil-solde` | `1000` | solde en dessous duquel un crédit vivant n'est pas relevé |
| `credit.sans-echeancier.familles-alerte` | `PLAN_AMPUTE,ECHEANCES_FERMEES,ECHEANCES_A_ZERO,PLAN_EPUISE` | natures signalées par courriel |

Le cron, la rubrique des destinataires et les délais de relance sont ceux du premier volet (`credit.cloture.*`).

### Limites à connaître

- **Une ligne qui quitte la liste est refermée comme « corrigée »**, y compris si le crédit est passé en contentieux ou a été radié avec son solde. Le bouton de vérification, lui, distingue les deux cas.
- **Aucun plan** : un crédit vivant sans aucune ligne au plan (14 le 28/12/2026) est retenu comme « Échéances manquantes ».
- **Les plans complets dont les échéances ouvertes portent moins que le solde** ne sont pas retenus (écart total de 14,8 M le 28/12/2026) ; ceux qui portent plus que le solde (570 crédits) non plus.
- **La liste des reçus du dossier** n'est pas filtrée par agence : elle peut montrer le reçu d'un crédit homonyme. Le capital payé affiché pour ce volet, lui, l'est.
- **Durée** : la requête lit le plan des 30 000 crédits vivants ; elle a pris **23 s** dans SSMS le 28/12/2026 (`docs/detection cellule disparue/Verification_requete_lot1.sql`), pour une coupure à 110 s.
- **Capital payé d'avance, intérêts encore dus** : une ligne ouverte qui ne porte plus de capital mais encore des intérêts, et dont l'échéance n'est pas arrivée, n'est pas retenue (420/545386 : 112,5 M de solde, une ligne sur quatre). C'est aussi l'état normal d'un crédit jeune à capital différé. Le crédit entre dans la règle si la ligne se ferme sans que le plan soit complété.
- **Agent de crédit** : `COD_OFICIAL` est vide dans SAF pour ces crédits. Le courriel et l'écran nomment l'usager de saisie.
- **Crédits sans aucun mouvement** : parmi les « Échéances manquantes », certains n'ont ni ligne au plan, ni reçu, ni mouvement, et un solde égal au montant octroyé (802/505679, 817/502611, 703/503663). Ils sont peut-être approuvés et jamais décaissés : à faire confirmer par l'exploitation SAF.


## 8. Troisième volet : crédits clos, capital non encaissé (V245, 28/12/2026)

Écran : `/dashboards/credits-clos-capital-non-encaisse` (même composant, donnée de route `volet: 'CAPITAL_NON_ENCAISSE'`).

### Le principe

Les deux premiers volets se lisent sur le plan de paiement. Celui-ci porte sur des crédits **clos, dont le plan n'a plus aucune échéance ouverte**, alors que le capital décaissé n'a jamais été encaissé en totalité. Rien d'autre ne les signale : ils sont sortis du portefeuille et du PAR.

**Aucun témoin de SAF n'est fiable seul** (trois mesures du 28/12/2026 sur la production) :

- `PR_RECIBOS` est incomplet : 78 000 reçus en 2022 pour environ 575 000 mouvements de paiement, et il manque encore des reçus en 2026 (612/486009 : le paiement du 11/02/2026 est dans les mouvements, pas dans les reçus) ;
- `PR_MOVIMIENTOS` garde des opérations en double (558/276326, 29/02/2024) et ne commence vraiment qu'en 2019 ;
- le plan garde ses montants d'origine après une opération de clôture anticipée.

La règle retient donc un crédit seulement quand **les deux témoins concordent** :

```
capital non encaissé = MON_DESEMBOLSADO − MAX( capital des reçus hors type 3,
                                              capital des mouvements de types 4, 7, 11 et 40 )
```

au-delà du seuil (1 000 GNF), pour un crédit à l'état `C`, clos depuis la date de départ, ouvert depuis 2021, sans échéance ouverte. Un témoin gonflé (opération en double) peut cacher un manque ; il n'en invente jamais.

Deux mécanismes ont été lus dans SAF :

- **une échéance perdue** (362/494933, 102/522014, 558/276326) : le solde du crédit perd exactement une échéance sans reçu ni mouvement ; au paiement suivant, une opération 40 clôt le crédit pour quelques centimes, et la dernière échéance reste au plan, fermée, avec son capital. Encore actif le 11/11/2026, déclencheur inconnu ;
- **le plan d'un homonyme** (704/487341, 357/486813) : les 21-22/03/2025 un crédit est créé dans une autre agence sous le même numéro, et le plan du crédit d'origine devient celui de l'homonyme ; le surplus n'a plus d'échéance et le crédit est clos à la main, sans paiement.

### Les quatre natures

Une seule par crédit, dans cet ordre :

| Nature | Constat | Courriel |
|---|---|---|
| `REFINANCEMENT_PROBABLE` « Refinancement probable » | le membre a un autre crédit ouvert à quinze jours de la clôture | non |
| `ECHEANCE_NON_ENCAISSEE` « Échéance non encaissée, clôture anticipée » | le dernier reçu est une opération 40 | oui |
| `CLOS_SANS_PAIEMENT` « Clos sans paiement » | aucun reçu, ou clôture plus de trente jours après le dernier | oui |
| `PLAN_SOLDE_CAPITAL_DU` « Capital non encaissé, plan soldé » | clos par un paiement ordinaire | oui |

**Volumes vérifiés le 28/12/2026** par la requête même de digi, lancée dans SSMS sur la production (`Verification_requete_lot2.sql`, 19 s) : **319 crédits, 264,5 M GNF** de capital non encaissé sur les clôtures de 2026.

| Nature | Crédits | Capital non encaissé | Compte couvrant le manque |
|---|---|---|---|
| Échéance non encaissée, clôture anticipée | 175 | 145,8 M | 19 |
| Clos sans paiement | 2 | 18,6 M | 1 |
| Capital non encaissé, plan soldé | 104 | 73,3 M | 7 |
| Refinancement probable (sans courriel) | 38 | 26,7 M | 5 |

Soit **281 crédits / 237,8 M** signalés par courriel. Compter les mouvements de types 7 et 11 a retiré 16 crédits et 19,8 M par rapport à la mesure faite avec les seuls types 4 et 40 (335 crédits / 284,3 M). Le flux est continu : de 10 à 47 crédits par mois de clôture en 2026, 17 en décembre, dont un clos le jour même du relevé (704/330007).

Les dossiers lus le même jour sortent comme attendu : 362/494933 et 102/522014 (2 083 333,33 manquants, la douzième échéance restée au plan avec 2 083 333,37), 704/487341 (16 M) et 357/486813 (2,6 M) en « Clos sans paiement », 345/544167 (8,25 M sur 16,5 M) ; 612/486009 ne sort pas. Les trois contrôles (échéance ouverte, sous le seuil, doublon) sont à zéro.

### Ce qui diffère des deux autres volets

- **Lecture SAF** : `GET /ebanking/portefeuille/credits-clos-capital-non-encaisse?dateDebut=&ouvertureDebut=&seuil=` (`SQL_CREDITS_CAPITAL_NON_ENCAISSE`), production forcée, délai long. Reçus, mouvements et plan sont joints avec `COD_AGENCIA`.
- **Journal** : volet `CAPITAL_NON_ENCAISSE`, cinq colonnes de plus (`mon_decaisse`, `capital_mouvements`, `dernier_recu`, `type_dernier_recu`, `capital_plan_ferme`). `capital_paye` porte le capital des reçus ; `reste_capital` et `reste_total` le capital non encaissé.
- **Travaux** : `CREDIT_CAPITAL_NON_ENCAISSE` et `CREDIT_CAPITAL_NON_ENCAISSE_RELANCE`. Troisième lecture de la même tâche horaire, dans son propre bloc ; son premier passage est un état des lieux unique.
- **Vérification à l'unité** : `CreditCapitalNonEncaisseVerdict`. Le dossier porte pour cela le montant décaissé, le capital des mouvements, la date et le type du dernier reçu, lus dans l'agence. Crédit rouvert ou capital apparu encaissé : régularisé ; échéance rouverte : hors périmètre (le premier volet le reprend).
- **Écran** : les colonnes mettent en regard le montant décaissé, le capital des reçus, celui des mouvements et le capital non encaissé. Le rétablissement n'y est pas proposé et le serveur le refuse : il n'y a pas d'échéance à rouvrir.
- **Mon tableau** : une ligne « Crédits clos, capital non encaissé ».

### Où se trouve le code

| Couche | Fichier |
|---|---|
| Règle partagée | `clients/.../portefeuille/CreditCapitalNonEncaisseRegle.java` |
| Requête SAF et point d'entrée | `PortefeuilleRepository.SQL_CREDITS_CAPITAL_NON_ENCAISSE`, `findCreditsCapitalNonEncaisse`, `PortefeuilleController` |
| Vérification à la demande | `ecreditservice/.../service/CreditCapitalNonEncaisseVerdict.java` |
| Surveillance, courriels, écran, export | les classes du premier volet, bornées par le volet |
| Table | migration V245 |
| Front | le composant du premier volet, sous la route `credits-clos-capital-non-encaisse` |
| Tests | `CreditCapitalNonEncaisseRegleTest`, `CreditCapitalNonEncaisseVerdictTest`, et les tests des deux premiers volets étendus |
| Contrôle avant déploiement | `docs/detection cellule disparue/Verification_requete_lot2.sql` |

### Réglages

| Clé | Défaut | Rôle |
|---|---|---|
| `credit.capital-non-encaisse.actif` | `true` | éteint la lecture et la relance du troisième volet |
| `credit.capital-non-encaisse.date-debut` | `2026-01-01` | clôtures lues à partir de cette date. **Fixe** : la déplacer plus tard refermerait les lignes antérieures comme « corrigées » |
| `credit.capital-non-encaisse.ouverture-debut` | `2021-01-01` | crédits ouverts à partir de cette date ; avant, l'historique des deux témoins est trop incomplet |
| `credit.capital-non-encaisse.seuil` | `1000` | capital manquant en dessous duquel un crédit n'est pas relevé |
| `credit.capital-non-encaisse.familles-alerte` | `ECHEANCE_NON_ENCAISSEE,CLOS_SANS_PAIEMENT,PLAN_SOLDE_CAPITAL_DU` | natures signalées par courriel |

### Limites à connaître

- **Un signalement, pas une preuve.** Chaque ligne est à vérifier sur pièces avant toute écriture dans SAF. Les 104 clôtures par paiement ordinaire sont les moins sûres. Plusieurs sont des crédits de 2022 sur 48 échéances dont les reçus sont très incomplets (703/329820 : 117,1 M de reçus pour 144,9 M de mouvements) : le manque n'y repose que sur les mouvements.
- **Le « capital resté au plan fermé »** dépasse le manque pour les clôtures par opération 40 (232,7 M pour 145,8 M) : le plan garde ses montants d'origine. Il est indicatif et n'entre pas dans la règle.
- **Le type 11** porte du capital (4,27 milliards sur les crédits clos depuis 2025) mais son sens n'est pas établi. Il est compté comme un encaissement : c'est le choix prudent, il ne peut que retirer des crédits de la liste.
- **Les mouvements annulés** ne sont pas écartés (`IND_ESTADO` du mouvement n'est pas lu) et les opérations en double sont comptées deux fois : le capital encaissé peut être surestimé, donc des manques réels rester invisibles.
- **Reçu absent, mouvement présent** (238 crédits / 778,8 M en 2026 d'après les reçus seuls) : hors de l'alerte, ce ne sont pas des pertes.
- **Crédits ouverts avant 2021 et clôtures d'avant 2026** : non lus. 2025 compte 387 crédits / 222,5 M de même nature ; les y inclure demande de fixer `date-debut` **avant** la première mise en service.
- **Le libellé de la nature « Échéance non encaissée »** vient du cas le plus fréquent (une échéance entière pour environ la moitié des crédits clos par opération 40 dans la mesure) ; pour les autres, le manque n'est pas un nombre entier d'échéances.
- **Les natures `CAPITAL_NON_REMBOURSE` et `CLOTURE_SANS_PAIEMENT` du premier volet** comparent toujours les seuls reçus au montant du crédit : elles peuvent être mal attribuées quand des reçus manquent. Non modifié.
- **La liste des reçus du dossier** n'est pas filtrée par agence et les mouvements n'y sont pas détaillés : seul leur total est affiché.
- **Durée** : la requête lit les reçus et les mouvements de tous les crédits clos depuis la date de départ ; elle a pris **19 s** dans SSMS le 28/12/2026, pour une coupure à 110 s. Elle s'allonge avec l'année : à surveiller dans `alerte_execution`.
