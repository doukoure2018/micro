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

**Reste dû** = somme de `SAL_PRINCIPAL`, `SAL_INT`, `SAL_COMISION` et `SAL_POLIZA` sur les **seules** échéances à l'état `A`. Sur une échéance à l'état `C`, ces colonnes reprennent les montants d'origine : il ne faut jamais les additionner.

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
