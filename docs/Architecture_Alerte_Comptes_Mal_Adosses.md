# Alerte des comptes de remboursement mal adossés — architecture de développement

*DSIG · 15/12/2026 · même modèle que l'alerte des crédits négatifs*

L'alerte repose sur trois briques : une requête SQL dans SAF, une tâche horaire dans `ecreditservice` qui tient un journal des anomalies, et le canal de courriel commun à toutes les alertes.

## 1. Le principe

Un crédit est **mal adossé** quand il n'est pas clos dans SAF et que son compte de remboursement (`PR_CREDITOS.ID_CUENTA`) n'est pas un compte `014` (remboursement crédit) ou `011` (dépôt à vue fonctionnaire). Le type se lit aux positions 4 à 6 du numéro de compte. Chaque anomalie est rangée dans une des cinq familles :

| Famille | Sens |
|---|---|
| `PAS_DE_COMPTE` | aucun compte saisi |
| `COMPTE_INEXISTANT` | le numéro n'existe pas dans `CC.CC_CUENTA_EFECTIVO` |
| `COMPTE_AUTRE_CLIENT` | le compte appartient à un autre membre |
| `COMPTE_NON_ACTIF` | le compte n'est pas à l'état `A` |
| `TYPE_NON_AUTORISE` | le compte existe mais n'est ni `014` ni `011` |

Script d'origine (T-SQL, lecture seule) : `docs/compteremboursementmaladosse`. La surveillance en corrige deux angles morts : les contrôles « compte d'un autre client » et « compte non actif » s'appliquent aussi aux comptes `014`/`011`, ce qui fait apparaître les cas les plus graves.

## 2. Le parcours d'une alerte

```
SAF PRODUCTION (SQL Server, via le VPN bancaire)
   │  requête SQL_COMPTES_MAL_ADOSSES (lecture seule)
   ▼
ebanking ── GET /ebanking/portefeuille/comptes-mal-adosses
   │  (PortefeuilleRepository, base PRODUCTION forcée)
   ▼
ecreditservice ── CompteMalAdosseService.surveiller()
   │  chaque heure à HH:25, de 06h à 20h GMT
   │  compare au journal credit_compte_anomalie (Postgres, V196)
   ▼
événement PORTEFEUILLE_ALERTE ──► Kafka ──► notificationservice ──► courriel
   │
   └─► écran « Comptes mal adossés » (/ecredit/comptes-mal-adosses)
```

### ebanking : la lecture SAF

Seul `ebanking` parle à SAF. Il expose la liste des anomalies déjà classées par famille. La lecture se fait toujours sur la base PRODUCTION et non sur la sauvegarde de la veille, car un compte corrigé le matin doit sortir de la liste le jour même.

Réglage : `saf.compte-remboursement.types=014,011`.

### ecreditservice : la tâche horaire

C'est le cœur du dispositif (`@Scheduled`, réglage `credit.compte.cron`, par défaut `0 25 6-20 * * *` GMT). À chaque passage :

1. **Si SAF est en clôture** (le compte de lecture est désactivé après 17h), le passage est noté « IGNORE » (en pause), pas en échec.
2. **Il lit la liste complète** des anomalies.
3. **Il la compare au journal** `credit_compte_anomalie`, clé par clé (`agence-numéro de crédit`) :
   - anomalie déjà connue : la ligne est rafraîchie, sans nouveau courriel ;
   - anomalie connue dont la **famille a changé** (par exemple, un compte fermé après coup) : elle est signalée, si elle ne l'a jamais été ;
   - anomalie **nouvelle** : une ligne est créée et l'anomalie est signalée ;
   - ligne du journal **absente** de la liste SAF : l'anomalie a été corrigée dans SAF, la ligne est close (`cloreLesAbsents`).
4. **Au tout premier passage**, le stock entre comme « déjà connu », sinon des milliers de courriels seraient partis. Un seul **état des lieux** par famille est envoyé à la place.
5. **Il écrit le résultat** dans le journal des exécutions (SUCCES, ECHEC ou IGNORE, avec la durée et les chiffres).

### Le filtre « à alerter »

Une anomalie n'entre dans le courriel que si deux conditions sont réunies :

- le crédit est **vivant**, selon `credit.compte.etats-alerte` (par défaut `D,J`) ;
- sa famille est **grave**, selon `credit.compte.familles-alerte` : toutes sauf `TYPE_NON_AUTORISE`.

Les autres anomalies restent visibles à l'écran, sans courriel.

### Le courriel

Le service ne l'envoie pas lui-même. Il publie un événement `PORTEFEUILLE_ALERTE`, qui passe par Kafka jusqu'à `notificationservice`, et c'est ce dernier qui envoie le courriel. Chaque envoi est tracé dans le journal des envois.

- **Destinataires :** les porteurs de l'habilitation `CREDITS_NEGATIFS`, par rôle ou par département. C'est exprès : la décision du 31/10/2026 était d'avoir exactement les mêmes destinataires que l'alerte des crédits négatifs, et une habilitation commune empêche les deux listes de diverger.
- **Pas de courriel au DA.**

### La relance

Une seconde tâche passe à 09h10 GMT, du lundi au vendredi (`credit.compte.relance.cron`). Elle n'envoie un courriel que s'il y a matière, et rappelle deux catégories :

- les anomalies prises en charge depuis plus de 7 jours et toujours ouvertes ;
- celles qui n'ont été prises par personne depuis plus de 14 jours.

Chaque ligne n'est rappelée qu'une fois par semaine (`credit.compte.relance.intervalle`, colonnes `derniere_relance_at` et `nb_relances` de la V199). Sinon le courriel se répéterait et finirait ignoré.

## 3. L'écran

L'écran « Comptes mal adossés » est rangé sous « Crédits négatifs ».

**Fonctions :**

- tuiles de synthèse ;
- regroupements par nature, par point de service et par usager de saisie ;
- filtres et export Excel en 4 feuilles ;
- prise en charge avec commentaire ;
- bouton « dossier » : il interroge SAF et montre le compte tel qu'il est vraiment (propriétaire, état, solde), avec **les comptes `014`/`011` actifs du client**. La correction devient évidente ; une liste vide veut dire qu'il faut d'abord ouvrir un compte au client.

**Points d'entrée :** `GET /ecredit/comptes-mal-adosses`, `GET …/export`, `POST …/{id}/suivi`, `GET …/{id}/dossier` (qui appelle `GET /ebanking/portefeuille/credits/{cod}/{num}/dossier-compte`).

**Droits d'accès :** la lecture est ouverte à `CREDITS_NEGATIFS` et à `AUDIT_CAISSE` ; l'écriture est réservée à `CREDITS_NEGATIFS`.

## 4. Où se trouve le code

| Couche | Fichier |
|---|---|
| Requête SAF | `ebanking/.../repository/PortefeuilleRepository.java` (`SQL_COMPTES_MAL_ADOSSES`) |
| Point d'entrée ebanking | `ebanking/.../controller/PortefeuilleController.java` |
| Client inter-services | `clients/.../EbankingPortefeuilleClient.java`, `CompteMalAdosseDto`, `DossierCompteSafDto` |
| Surveillance, relance, courriels | `ecreditservice/.../service/CompteMalAdosseService.java` |
| Journal et lectures de l'écran | `ecreditservice/.../repository/CompteMalAdosseRepository.java` |
| Écran et export | `CompteMalAdosseResource`, `CompteMalAdosseExcelUtils` |
| Tables | migrations V196 (journal) et V199 (relances) |
| Tests | `CompteMalAdosseSqlTest`, `CompteMalAdosseVerdictTest`, `AlertesSafDestinatairesTest` |

### Réglages

| Clé | Défaut | Rôle |
|---|---|---|
| `credit.compte.actif` | `true` | active la surveillance |
| `credit.compte.cron` | `0 25 6-20 * * *` (GMT) | passage horaire |
| `credit.compte.etats-alerte` | `D,J` | états SAF qui déclenchent un courriel |
| `credit.compte.familles-alerte` | les 4 familles hors `TYPE_NON_AUTORISE` | familles qui déclenchent un courriel |
| `credit.compte.relance.cron` | `0 10 9 * * MON-FRI` (GMT) | relance |
| `saf.compte-remboursement.types` | `014,011` | types de compte autorisés (côté ebanking) |

## 5. Deux limites à connaître

- **Le gros du stock vient d'anciennes conventions, pas d'erreurs.** L'analyse du 25/11/2026 a montré que l'institution a utilisé `002` jusqu'en 2014, `008` de 2015 à 2022, puis `014` depuis 2023. La règle ne connaît que la dernière : l'essentiel des 14 221 anomalies mesurées le 31/10 est l'ancien stock jugé selon la convention d'aujourd'hui. Le vrai indicateur est le **flux de l'année** : en 2026, 0,8 % seulement des octrois sont hors convention.
- **La famille `COMPTE_NON_ACTIF` contient des faux positifs.** Les comptes d'épargne de garantie (`003`), de cotisation (`001`) et de tontine (`009`) ne sont **jamais** à l'état `A`, par construction. Sur 174 « comptes non actifs », 135 sont dans ce cas. Il reste à décider si adosser un crédit à l'épargne de garantie est une pratique légitime.

## 6. Pièges rencontrés pendant le développement

- **Bloc de texte Java et concaténation SQL** : `WHERE """ + FRAGMENT` perd l'espace de fin de ligne et produit `WHEREind_estado`. `CompteMalAdosseSqlTest` vérifie maintenant qu'aucun mot-clé SQL n'est collé à un autre mot, avant comme après.
- **Clôture SAF** : le compte de lecture est désactivé après 17h en semaine. Un passage pendant la clôture est une pause, pas une panne.
- **Doublons** : la jointure sur le compte peut ramener deux fois le même crédit ; le passage ignore le second pour ne pas violer l'unicité du journal.
