# DIGI-CRG mobile — l'application des agents de crédit

Lot 1 : le recouvrement hors ligne. Un agent saisit une visite sur le terrain, sans réseau,
et elle part d'elle-même quand une connexion revient.

## Ce qui commande toute l'architecture

**La saisie ne dépend jamais du réseau.** Une visite s'écrit d'abord dans la base locale, puis
entre dans une file. L'agent ferme l'écran en sachant que c'est gardé ; la transmission est
l'affaire du moteur de synchronisation, pas la sienne.

**Chaque saisie porte un identifiant créé sur le téléphone.** C'est lui qui rend une
transmission rejouable : si la connexion casse après l'envoi mais avant la réponse, la saisie
repart au prochain essai et le serveur répond « doublon » au lieu de l'écrire deux fois.

**Trois chemins mènent à la même transmission** : le réveil du système en arrière-plan, le
retour du réseau, et l'ouverture de l'application. Aucun des trois ne se promet lui-même,
surtout sur iPhone ; le plus rapide gagne, et les deux autres ne font rien.

## Démarrer

```bash
cd mobile
npm install
npx expo start            # développement, sur le serveur de TEST par défaut
npm run verifier          # TypeScript, sans rien compiler
npx expo-doctor           # cohérence des versions Expo
```

L'environnement se choisit à la construction, par `EXPO_PUBLIC_ENV`, et vaut **test** par
défaut : une application lancée sans rien préciser ne touche jamais aux vraies données.

| | test | prod |
|---|---|---|
| API et serveur d'autorisation | `test.digi-creditrural-io.com` | `digi-creditrural-io.com` |

## Construire

```bash
npx eas-cli@latest build --profile test --platform android        # APK interne
npx eas-cli@latest build --profile production --platform all      # magasins
```

Les dossiers `android/` et `ios/` sont régénérés par `npx expo prebuild` et ignorés par git :
rien ne s'y modifie à la main.

## Diffuser : un APK, ou une mise à jour à chaud

Deux voies mènent aux téléphones, et le choix ne dépend que d'une question : **le changement
touche-t-il au code natif ?** (une dépendance ajoutée ou mise à jour, `app.json`, une permission,
l'icône, la version d'Expo).

| | Mise à jour à chaud | Nouvel APK |
|---|---|---|
| Quand | écrans, textes, calculs, correctifs : du JavaScript seul | tout changement natif |
| Commande | `npm run maj:prod -- --message "ce qui change"` | `eas build --profile recette --platform android` |
| Arrive | seule, à la deuxième ouverture de l'application | par la page `/application-mobile`, à installer |
| Version | inchangée | **monter `version` dans `app.json`** avant de construire |

**La règle qui tient tout : `runtimeVersion` suit `version` (`app.json`).** Une mise à jour à
chaud n'est reçue que par les APK de la même version. Monter la version à chaque APK garantit
qu'un lot écrit pour le nouveau code natif n'arrive jamais sur un ancien APK, où il planterait.
À l'inverse, publier une mise à jour à chaud qui a besoin d'un module natif absent de l'APK en
service casse l'application au démarrage : dans le doute, construire un APK.

**Deux canaux** : `test` (profil `test`) et `production` (profils `recette` et `production`).
Le canal est gravé dans l'APK, et c'est lui qui choisit le serveur visé (`src/config.ts`) : un
APK de production parle à la production même si un lot a été publié avec la mauvaise variable.

**Essayer avant de diffuser** : `npm run maj:test -- --message "…"`, ouvrir deux fois un APK de
test, vérifier, puis seulement `maj:prod`. Une mise à jour ratée se retire en republiant la
précédente : `npx eas-cli@latest update:republish --branch production`.

L'écran « Application mobile — diffusion » de la plateforme montre, compte par compte, la
version de l'APK et la date du code en service : c'est là qu'on voit si un lot est arrivé.

## Ce que porte l'application

| Dossier | Rôle |
|---|---|
| `src/config.ts` | l'environnement visé et les quelques limites (taille des lots, durée de la file) |
| `src/api/` | le client HTTP et les types partagés avec le serveur |
| `src/auth/` | OAuth 2.0 avec PKCE, jetons dans le trousseau, renouvellement silencieux |
| `src/db/` | la base locale chiffrée : copie du portefeuille, listes fermées, file d'attente |
| `src/sync/` | le moteur de synchronisation et la tâche de fond |
| `src/app/` | les écrans (Expo Router) |

## Quatre points de sécurité

- **Aucun mot de passe ne passe par l'application.** L'agent le tape sur la page du serveur
  d'autorisation, dans le navigateur du téléphone. L'application ne voit que le code de retour.
- **La base locale est chiffrée** par SQLCipher, activé par le greffon `expo-sqlite`
  (`useSQLCipher`). La clé vit dans le trousseau du système, jamais dans le code, et se pose
  par `PRAGMA key` en toute première instruction : une seule lecture faite avant, et la base
  reste illisible pour le reste de la session. Un téléphone perdu ne livre ni les noms des
  membres, ni les montants, ni les positions.
  **Conséquence pratique : le chiffrement n'existe que dans une construction native.** Expo Go
  ouvrira la base en clair ; la recette du chiffrement se fait donc sur l'APK de test.
- **Un code PIN ouvre l'application.** L'agent le choisit juste après sa première connexion
  (4 chiffres, saisis deux fois) et le saisit à chaque ouverture, à la place de son adresse et
  de son mot de passe — y compris hors connexion. Le code ne quitte pas le téléphone : seule
  une empreinte salée est gardée dans le trousseau (`src/auth/pin.ts`). Code oublié ou cinq
  codes faux : retour par le mot de passe, sans perte des saisies en attente.
- **Le blocage d'un compte coupe l'application** : le renouvellement du jeton est refusé, la
  session est effacée, la base locale devient illisible. En revanche une panne de réseau ne
  déconnecte personne : un agent en brousse garde sa session et continue de saisir.

## Ce que le lot 1 ne fait pas encore

- Les photos : la table locale existe, l'envoi reste à écrire.
- Les notifications poussées : l'appareil se déclare, l'envoi viendra avec le canal serveur.
- Les réclamations et la collecte agricole : lots 2 et 3.
- La vue du directeur d'agence : les écrans existent en maquette, pas encore en code.

## Notifications poussées : les deux fichiers Firebase

Le projet Firebase est `digi-crg`, l'application Android `com.digiservices.digicrg`.

1. **`google-services.json`** (Firebase → Paramètres du projet → Vos applications → Android →
   télécharger). À poser à la racine de `mobile/`. Il est ignoré par git (dépôt public) mais
   `.easignore` le laisse monter dans la construction EAS, et `app.json` le déclare dans
   `android.googleServicesFile`. Installé le 17/11/2026.
2. **La clé de compte de service FCM** (Firebase → Paramètres du projet → Comptes de service →
   Générer une nouvelle clé privée, fichier `digi-crg-firebase-adminsdk-….json`). C'est elle qui
   autorise Expo Push à notifier les téléphones : un secret, à ne poser nulle part dans le dépôt.
   Elle se confie une fois à EAS :

   ```bash
   npx eas-cli@latest credentials --platform android
   # → production (ou test) → Google Service Account → FCM V1 → Upload a new service account key
   ```

Après ces deux étapes, reconstruire l'APK de test (`--profile test`) : les appareils déclarés
recevront les notifications.
