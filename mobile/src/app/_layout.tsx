import { useEffect, useState } from 'react';
import { Stack, usePathname, useRouter, useSegments } from 'expo-router';
import { ActivityIndicator, Linking, View } from 'react-native';
import { config } from '@/config';
import { journal, journalErreur } from '@/journal';
import { SafeAreaProvider } from 'react-native-safe-area-context';
import NetInfo from '@react-native-community/netinfo';
import { AppState } from 'react-native';
import { cleDeLaBase, jetonValide, profilGarde } from '@/auth/session';
import { changerEtatSession, useEtatSession } from '@/auth/etat';
import { ouvrir } from '@/db/base';
import { enregistrerTacheDeFond } from '@/sync/tacheDeFond';
import { declarerLAppareil, surToucheDUneNotification } from '@/sync/notifications';
import { memoriserLeJetonDeLAppareil } from '@/sync/appareil';
import { synchroniser } from '@/sync/moteur';
import { cheminDeLEcran } from '@/ui/ecrans';
import { couleurs } from '@/ui/theme';
import { BoutonDeconnexion } from '@/ui/BoutonDeconnexion';
import { BoutonNotifications } from '@/ui/BoutonNotifications';
import { MenuPrincipal } from '@/ui/MenuPrincipal';
import { MiseAJour } from '@/ui/MiseAJour';
import { useControleDeVersion } from '@/version/controle';

/**
 * L'ossature de l'application : ouvre la base locale, place l'agent sur le bon ecran, et
 * declenche une synchronisation au retour du reseau comme au retour au premier plan.
 *
 * <p>Trois chemins mènent a la meme transmission — le reveil du systeme, le retour du
 * reseau, l'ouverture de l'application — parce qu'aucun des trois ne se promet lui-meme.</p>
 */
export default function Ossature() {
  const [pret, setPret] = useState(false);
  const { connecte, deverrouille } = useEtatSession();
  const segments = useSegments();
  const router = useRouter();
  const chemin = usePathname();
  // Une version plus recente est-elle en ligne ? Demande au serveur a l'ouverture et au retour
  // au premier plan ; declare aussi au serveur la version installee ici (suivi du parc).
  const version = useControleDeVersion(connecte);

  // Journal de developpement : chaque ecran ouvert, chaque changement de session, chaque
  // passage en arriere-plan, chaque lien qui rouvre l'application. Muet en production.
  useEffect(() => {
    journal('ecran', `ouvert : ${chemin}`);
  }, [chemin]);

  useEffect(() => {
    journal('session', 'etat', { pret, connecte, deverrouille });
  }, [pret, connecte, deverrouille]);

  useEffect(() => {
    journal('demarrage', `application lancee, environnement ${config.nom}`, { serveur: config.base });
    void Linking.getInitialURL().then((url) => {
      if (url) journal('lien', 'ouverte par un lien (demarrage a froid)', url);
    });
    const surLien = Linking.addEventListener('url', ({ url }) => journal('lien', 'lien recu', url));
    const surEtat = AppState.addEventListener('change', (etat) => journal('app', `etat : ${etat}`));
    return () => {
      surLien.remove();
      surEtat.remove();
    };
  }, []);

  useEffect(() => {
    (async () => {
      try {
      // Le jeton d'abord : si le serveur refuse de le renouveler, la session est effacee, et
      // le profil lu ensuite est deja absent — l'agent va a la connexion, pas dans une
      // application qui ne peut plus rien transmettre.
      const jeton = await jetonValide();
      const profil = await profilGarde();
      if (profil) {
        // La base s'ouvre meme sans jeton valable : hors connexion, l'agent doit retrouver
        // son portefeuille et pouvoir saisir.
        await ouvrir(profil.userId, await cleDeLaBase());
        // Connecte, mais pas encore deverrouille : le code PIN est demande a chaque ouverture.
        changerEtatSession({ connecte: true, deverrouille: false });
        if (jeton) {
          void enregistrerTacheDeFond();
          // Le telephone se declare AVANT la premiere synchronisation : le serveur saura a
          // quel appareil annoncer ce qui est parti tout seul.
          memoriserLeJetonDeLAppareil(await declarerLAppareil());
          void synchroniser();
        }
      }
      journal('demarrage', 'session relue', { profil: profil ? profil.userId : null, jetonValide: !!jeton });
      setPret(true);
      } catch (e) {
        // Comportement inchange (l'ecran d'attente reste) : on ne fait que le dire.
        journalErreur('demarrage', 'echec a l ouverture', e);
        throw e;
      }
    })();
  }, []);

  useEffect(() => {
    if (!pret) return;
    // Trois etats, trois places : pas de profil sur ce telephone → l'adresse et le mot de
    // passe ; un profil mais pas encore de code saisi → le code PIN (a choisir la premiere
    // fois, a saisir ensuite) ; les deux → l'application.
    const ecran = segments[0] as string | undefined;
    if (!connecte) {
      if (ecran !== 'connexion') {
        journal('aiguillage', `pas de session : ${ecran ?? '/'} -> /connexion`);
        router.replace('/connexion');
      }
    } else if (!deverrouille) {
      if (ecran !== 'pin') {
        journal('aiguillage', `session sans code PIN saisi : ${ecran ?? '/'} -> /pin`);
        router.replace('/pin' as never);
      }
    } else if (ecran === 'connexion' || ecran === 'pin') {
      journal('aiguillage', `session ouverte : ${ecran} -> /`);
      router.replace('/');
    }
  }, [pret, connecte, deverrouille, segments, router]);

  /**
   * Toucher une notification doit mener a l'ecran dont elle parle, sinon elle ne sert a rien :
   * l'agent qui lit « 7 echeances dans 3 jours » sur son ecran verrouille veut la liste, pas
   * l'accueil. L'ecran voyage dans la notification ; s'il est inconnu, on ne bouge pas.
   */
  useEffect(() => {
    // Apres la connexion seulement : ouvrir un ecran qu'on ne peut pas encore lire ferait
    // un aller-retour par l'ecran de connexion sous les yeux de l'agent. Et apres le code PIN :
    // une notification touchee ne doit pas ouvrir l'application a la place du code.
    if (!connecte || !deverrouille) return;
    return surToucheDUneNotification((ecran, parametres) => {
      const chemin = cheminDeLEcran(ecran, parametres);
      journal('notification', `touchee : ${ecran ?? '—'} -> ${chemin ?? 'aucun ecran'}`);
      if (chemin) router.push(chemin as never);
    });
  }, [connecte, deverrouille, router]);

  useEffect(() => {
    if (!connecte) return;
    const surReseau = NetInfo.addEventListener((etat) => {
      if (etat.isConnected) void synchroniser();
    });
    const surPremierPlan = AppState.addEventListener('change', (etat) => {
      if (etat === 'active') void synchroniser();
    });
    return () => {
      surReseau();
      surPremierPlan.remove();
    };
  }, [connecte]);

  // Tant que la base n'est pas ouverte, aucun ecran ne monte : un ecran qui lit avant
  // l'ouverture echoue sans rien afficher, et l'agent ne voit qu'une page vide.
  if (!pret) {
    return (
      <SafeAreaProvider>
        <View style={{ flex: 1, alignItems: 'center', justifyContent: 'center',
                       backgroundColor: couleurs.fond }}>
          <ActivityIndicator color={couleurs.vert} />
        </View>
      </SafeAreaProvider>
    );
  }

  return (
    <SafeAreaProvider>
      <Stack screenOptions={{
        headerStyle: { backgroundColor: couleurs.vert },
        headerTintColor: '#FFFFFF',
        headerTitleStyle: { fontWeight: '600' },
        contentStyle: { backgroundColor: couleurs.fond },
      }}>
        {/* La sortie est en haut a droite de l'ecran d'ouverture de chacun : l'accueil pour
            l'agent, l'equipe pour le directeur d'agence. Aucun des deux n'a de retour. */}
        {/* Accueil : le menu a gauche (deconnexion tout en bas), la cloche a droite. */}
        <Stack.Screen name="index" options={{ title: "Aujourd'hui",
          headerLeft: () => <MenuPrincipal />,
          headerRight: () => <BoutonNotifications /> }} />
        <Stack.Screen name="connexion" options={{ headerShown: false }} />
        <Stack.Screen name="pin" options={{ headerShown: false, gestureEnabled: false }} />
        <Stack.Screen name="portefeuille" options={{ title: 'Mon portefeuille' }} />
        <Stack.Screen name="risque" options={{ title: 'Mon portefeuille a risque' }} />
        <Stack.Screen name="produits" options={{ title: 'PAR par produit' }} />
        <Stack.Screen name="societariat" options={{ title: 'Societariat' }} />
        <Stack.Screen name="credit/[cle]" options={{ title: 'Credit' }} />
        <Stack.Screen name="visite/[cle]" options={{ title: 'Visite de recouvrement' }} />
        <Stack.Screen name="synchronisation" options={{ title: 'Synchronisation' }} />
        <Stack.Screen name="equipe" options={{ title: 'Mon equipe',
          headerRight: () => <BoutonDeconnexion /> }} />
        <Stack.Screen name="dossiers" options={{ title: 'Mes dossiers' }} />
        <Stack.Screen name="simulateur" options={{ title: 'Simulateur de credit' }} />
        <Stack.Screen name="reclamations" options={{ title: 'Reclamations' }} />
        <Stack.Screen name="notifications" options={{ title: 'Notifications' }} />
        <Stack.Screen name="agri/index" options={{ title: 'Collecte agricole' }} />
        <Stack.Screen name="agri/[cle]" options={{ title: 'Parcelle' }} />
      </Stack>
      {/* Par-dessus les ecrans : plein ecran si la mise a jour est obligatoire, bandeau sinon.
          Le bandeau attend le code PIN : il ne doit pas couvrir le clavier de saisie. */}
      {version.etat === 'OBLIGATOIRE' || deverrouille ? <MiseAJour etat={version} /> : null}
    </SafeAreaProvider>
  );
}
