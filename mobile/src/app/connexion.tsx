import { useState } from 'react';
import { ActivityIndicator, Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import * as AuthSession from 'expo-auth-session';
import { config, OAUTH } from '@/config';
import { cleDeLaBase, documentDecouverte, ecrireJetons, garderProfil } from '@/auth/session';
import { changerEtatSession } from '@/auth/etat';
import { pinDefini } from '@/auth/pin';
import { ouvrir } from '@/db/base';
import { api } from '@/api/client';
import type { Profil } from '@/api/types';
import { enregistrerTacheDeFond } from '@/sync/tacheDeFond';
import { synchroniser } from '@/sync/moteur';
import { declarerLAppareil } from '@/sync/notifications';
import { memoriserLeJetonDeLAppareil } from '@/sync/appareil';
import { CIBLE_MIN, couleurs, espaces, texte } from '@/ui/theme';
import { journal, journalErreur } from '@/journal';

/**
 * L'entree dans l'application : code d'autorisation avec PKCE, sur la page du serveur
 * d'autorisation. L'agent tape son mot de passe la-bas, jamais ici.
 */
export default function Connexion() {
  const [enCours, setEnCours] = useState(false);
  const [erreur, setErreur] = useState<string | null>(null);

  // Calculee, jamais ecrite en dur : schema d'application dans une construction native,
  // adresse exp:// dans Expo Go.
  const redirection = AuthSession.makeRedirectUri({
    scheme: OAUTH.schema,
    path: OAUTH.chemin,
  });

  const [demande, , declencher] = AuthSession.useAuthRequest(
    {
      clientId: OAUTH.clientId,
      scopes: [...OAUTH.scopes],
      redirectUri: redirection,
      usePKCE: true,
    },
    documentDecouverte(),
  );

  async function seConnecter() {
    setErreur(null);
    setEnCours(true);
    journal('connexion', 'bouton Se connecter : ouverture du navigateur', {
      serveur: config.auth, redirection, demandePrete: !!demande,
    });
    try {
      const reponse = await declencher();
      // Le point cle : ce que la session d'autorisation a recu au retour du navigateur.
      // « dismiss » / « cancel » = le navigateur s'est ferme sans rendre le code.
      journal('connexion', `retour du navigateur : ${reponse?.type ?? 'aucune reponse'}`, {
        codeRecu: reponse?.type === 'success' ? !!reponse.params.code : false,
        erreur: reponse?.type === 'error' ? (reponse.error?.message ?? reponse.params?.error) : undefined,
      });
      if (reponse?.type !== 'success' || !reponse.params.code) {
        setErreur(reponse?.type === 'error' ? 'Connexion refusee' : null);
        return;
      }
      journal('connexion', 'echange du code contre le jeton…');
      const jetons = await AuthSession.exchangeCodeAsync(
        {
          clientId: OAUTH.clientId,
          code: reponse.params.code,
          redirectUri: redirection,
          extraParams: { code_verifier: demande?.codeVerifier ?? '' },
        },
        documentDecouverte(),
      );
      journal('connexion', 'jeton recu', {
        renouvelable: !!jetons.refreshToken, expireDansSecondes: jetons.expiresIn,
      });
      await ecrireJetons({
        acces: jetons.accessToken,
        rafraichissement: jetons.refreshToken ?? null,
        expireA: Date.now() + (jetons.expiresIn ?? 3600) * 1000,
      });
      const data = await api.get<{ profil: Profil }>('/ecredit/mobile/moi', jetons.accessToken);
      if (!data?.profil) {
        journalErreur('connexion', 'profil absent : compte sans acces a l application mobile');
        setErreur("Ce compte n'a pas acces a l'application mobile");
        return;
      }
      journal('connexion', 'profil recu', { userId: data.profil.userId });
      await garderProfil(data.profil);
      await ouvrir(data.profil.userId, await cleDeLaBase());
      void enregistrerTacheDeFond();
      // La premiere fois, l'agent choisit maintenant son code PIN ; c'est ce code qu'il saisira
      // aux prochaines ouvertures. S'il en a deja un sur ce telephone (session expiree apres
      // 30 jours), il vient de prouver qui il est par son mot de passe : on ne le lui redemande
      // pas. L'ossature le place sur le bon ecran d'apres cet etat.
      const pinDejaChoisi = await pinDefini(data.profil.userId);
      journal('connexion', 'connexion terminee', { pinDejaChoisi });
      changerEtatSession({ connecte: true, deverrouille: pinDejaChoisi });
      // Le telephone se declare DES la connexion. L'ossature ne le fait qu'au demarrage de
      // l'application : sur une premiere installation, l'agent se connectait et son appareil
      // restait inconnu du serveur jusqu'a ce qu'il ferme et rouvre — aucune notification ne
      // pouvait lui parvenir d'ici la, et rien ne le disait. Mesure du 17/11, premiere
      // installation reelle. On quitte l'ecran AVANT : la demande d'autorisation systeme ne
      // s'affiche pas derriere un ecran de connexion qui attendrait la reponse.
      memoriserLeJetonDeLAppareil(await declarerLAppareil());
      void synchroniser();
    } catch (e) {
      journalErreur('connexion', 'echec', e);
      setErreur(e instanceof Error ? e.message : 'Connexion impossible');
    } finally {
      setEnCours(false);
    }
  }

  return (
    <ScrollView contentContainerStyle={s.page}>
      <View style={s.entete}>
        <View style={s.logo}><Text style={s.logoTexte}>CRG</Text></View>
        <Text style={s.titre}>DIGI-CRG</Text>
        <Text style={s.sousTitre}>Credit Rural de Guinee{'\n'}agents de credit et directeurs d'agence</Text>
      </View>

      <View style={s.carte}>
        <Text style={s.carteTitre}>Connectez-vous avec votre compte digi</Text>
        <Text style={s.carteTexte}>
          Le meme identifiant et le meme mot de passe que sur l'ordinateur. La page de
          connexion securisee s'ouvre dans le navigateur du telephone.
        </Text>
        <Pressable
          accessibilityRole="button"
          disabled={!demande || enCours}
          onPress={seConnecter}
          style={({ pressed }) => [s.bouton, (pressed || enCours) && s.boutonAppuye]}
        >
          {enCours
            ? <ActivityIndicator color="#FFFFFF" />
            : <Text style={s.boutonTexte}>Se connecter</Text>}
        </Pressable>
        <Text style={s.note}>
          Aucun mot de passe n'est enregistre sur le telephone. Apres cette premiere connexion,
          vous choisirez un code PIN : c'est lui qui ouvrira l'application les fois suivantes.
        </Text>
      </View>

      {erreur ? <Text style={s.erreur}>{erreur}</Text> : null}

      <View style={s.encart}>
        <Text style={s.encartTexte}>
          Apres la premiere connexion, l'application fonctionne sans reseau : vos saisies sont
          gardees sur le telephone et transmises des qu'une connexion revient.
        </Text>
      </View>

      {!config.estProduction ? (
        <View style={{ gap: espaces.s }}>
          <Text style={s.environnement}>environnement de test</Text>
          <Text style={s.redirection} selectable>
            Redirection a declarer cote serveur :{'\n'}{redirection}
          </Text>
        </View>
      ) : null}
    </ScrollView>
  );
}

const s = StyleSheet.create({
  page: { padding: espaces.xl, paddingTop: 72, backgroundColor: couleurs.fond, flexGrow: 1 },
  entete: { marginBottom: espaces.xxl },
  logo: {
    width: 56, height: 56, borderRadius: 16, backgroundColor: couleurs.vert,
    alignItems: 'center', justifyContent: 'center',
  },
  logoTexte: { color: '#FFFFFF', fontWeight: '800', fontSize: 18 },
  titre: { fontSize: 30, fontWeight: '700', color: couleurs.texte, marginTop: espaces.m },
  sousTitre: { fontSize: 16, color: couleurs.texteSecondaire, marginTop: espaces.s, lineHeight: 22 },
  carte: {
    backgroundColor: couleurs.surface, borderRadius: 16, padding: espaces.xl,
    borderWidth: 1, borderColor: couleurs.bord, gap: espaces.m,
  },
  carteTitre: { fontSize: texte.sousTitre + 3, fontWeight: '600', color: couleurs.texte },
  carteTexte: { fontSize: texte.corps, color: '#3D4B44', lineHeight: 21 },
  bouton: {
    minHeight: 52, borderRadius: 12, backgroundColor: couleurs.vert,
    alignItems: 'center', justifyContent: 'center',
  },
  boutonAppuye: { opacity: 0.85 },
  boutonTexte: { color: '#FFFFFF', fontSize: 16, fontWeight: '600' },
  note: { fontSize: texte.petit, color: couleurs.texteSecondaire },
  erreur: {
    marginTop: espaces.l, color: couleurs.rouge, fontSize: texte.corps,
    backgroundColor: couleurs.rougeClair, padding: espaces.m, borderRadius: 10,
  },
  encart: {
    marginTop: espaces.l, backgroundColor: couleurs.vertClair, borderRadius: 14, padding: espaces.l,
  },
  encartTexte: { fontSize: texte.petit, color: couleurs.texte, lineHeight: 20 },
  environnement: {
    marginTop: espaces.xl, alignSelf: 'flex-start', fontSize: texte.minuscule,
    color: couleurs.ambre, backgroundColor: couleurs.ambreClair,
    paddingHorizontal: espaces.m, paddingVertical: espaces.xs, borderRadius: 8, overflow: 'hidden',
  },
  redirection: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  cibleMin: { minHeight: CIBLE_MIN },
});
