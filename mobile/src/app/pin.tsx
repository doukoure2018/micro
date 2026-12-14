import { useEffect, useState } from 'react';
import { ActivityIndicator, Pressable, StyleSheet, Text, View } from 'react-native';
import { Ionicons } from '@expo/vector-icons';
import { effacerSession, profilGarde } from '@/auth/session';
import { changerEtatSession } from '@/auth/etat';
import { definirPin, LONGUEUR_PIN, oublierPin, pinDefini, verifierPin } from '@/auth/pin';
import type { Profil } from '@/api/types';
import { couleurs, espaces, texte } from '@/ui/theme';

/**
 * Le code PIN : choisi une fois, juste apres la premiere connexion, puis demande a chaque
 * ouverture de l'application a la place de l'adresse et du mot de passe.
 *
 * <p>Le clavier est dessine ici, et non celui du systeme : des touches larges se frappent
 * d'une main, dehors, et le code ne passe par aucun clavier tiers qui pourrait le retenir.</p>
 *
 * <p>Tout se fait hors connexion : un agent en brousse ouvre son portefeuille avec son code.
 * Code oublie, ou cinq codes faux : il repasse par son mot de passe, donc par le reseau. Ses
 * saisies en attente ne sont pas perdues, elles restent dans la base du telephone.</p>
 */
type Etape = 'chargement' | 'saisir' | 'choisir' | 'confirmer';

const TOUCHES = ['1', '2', '3', '4', '5', '6', '7', '8', '9', '', '0', 'effacer'] as const;

export default function CodePin() {
  const [etape, setEtape] = useState<Etape>('chargement');
  const [profil, setProfil] = useState<Profil | null>(null);
  const [code, setCode] = useState('');
  const [premier, setPremier] = useState('');
  const [message, setMessage] = useState<string | null>(null);
  const [occupe, setOccupe] = useState(false);

  useEffect(() => {
    (async () => {
      const p = await profilGarde();
      setProfil(p);
      setEtape(p && (await pinDefini(p.userId)) ? 'saisir' : 'choisir');
    })();
  }, []);

  async function repasserParLeMotDePasse() {
    await oublierPin();
    await effacerSession();
    changerEtatSession({ connecte: false, deverrouille: false });
  }

  async function surCodeComplet(saisi: string) {
    if (etape === 'choisir') {
      setPremier(saisi);
      setCode('');
      setMessage(null);
      setEtape('confirmer');
      return;
    }
    if (etape === 'confirmer') {
      if (saisi !== premier || !profil) {
        setPremier('');
        setCode('');
        setMessage('Les deux codes ne sont pas identiques. Recommencez.');
        setEtape('choisir');
        return;
      }
      setOccupe(true);
      await definirPin(profil.userId, saisi);
      changerEtatSession({ deverrouille: true });
      return;
    }
    setOccupe(true);
    const resultat = await verifierPin(saisi);
    if (resultat.ok) {
      changerEtatSession({ deverrouille: true });
      return;
    }
    if (resultat.essaisRestants <= 0) {
      await repasserParLeMotDePasse();
      return;
    }
    setOccupe(false);
    setCode('');
    setMessage(resultat.essaisRestants === 1
      ? 'Code incorrect. Dernier essai avant de repasser par le mot de passe.'
      : `Code incorrect. Encore ${resultat.essaisRestants} essais.`);
  }

  function surTouche(touche: string) {
    if (occupe || etape === 'chargement') return;
    if (touche === 'effacer') {
      setCode((c) => c.slice(0, -1));
      return;
    }
    if (code.length >= LONGUEUR_PIN) return;
    const suivant = code + touche;
    setCode(suivant);
    if (suivant.length === LONGUEUR_PIN) {
      void surCodeComplet(suivant);
    }
  }

  if (etape === 'chargement') {
    return (
      <View style={[s.page, { justifyContent: 'center' }]}>
        <ActivityIndicator color={couleurs.vert} />
      </View>
    );
  }

  const titre = etape === 'saisir' ? 'Saisissez votre code PIN'
    : etape === 'choisir' ? 'Choisissez votre code PIN'
    : 'Confirmez votre code PIN';
  const aide = etape === 'saisir' ? null
    : etape === 'choisir'
      ? `${LONGUEUR_PIN} chiffres que vous serez seul a connaitre. Il remplacera votre adresse et votre mot de passe a chaque ouverture de l'application.`
      : 'Saisissez le meme code une seconde fois.';

  return (
    <View style={s.page}>
      <View style={s.entete}>
        <View style={s.logo}><Text style={s.logoTexte}>CRG</Text></View>
        {profil ? <Text style={s.nom}>{profil.nom}</Text> : null}
        <Text style={s.titre}>{titre}</Text>
        {aide ? <Text style={s.aide}>{aide}</Text> : null}
      </View>

      <View style={s.points} accessibilityLabel={`${code.length} chiffres saisis sur ${LONGUEUR_PIN}`}>
        {Array.from({ length: LONGUEUR_PIN }, (_, i) => (
          <View key={i} style={[s.point, i < code.length && s.pointPlein]} />
        ))}
      </View>

      <View style={s.zoneMessage}>
        {occupe ? <ActivityIndicator color={couleurs.vert} />
          : message ? <Text style={s.message}>{message}</Text> : null}
      </View>

      <View style={s.clavier}>
        {TOUCHES.map((touche, i) => (
          touche === ''
            ? <View key={i} style={s.toucheVide} />
            : (
              <Pressable
                key={i}
                accessibilityRole="button"
                accessibilityLabel={touche === 'effacer' ? 'Effacer le dernier chiffre' : touche}
                onPress={() => surTouche(touche)}
                style={({ pressed }) => [s.touche, touche === 'effacer' && s.toucheEffacer,
                  pressed && s.toucheAppuyee]}
              >
                {touche === 'effacer'
                  ? <Ionicons name="backspace-outline" size={28} color={couleurs.texte} />
                  : <Text style={s.toucheTexte}>{touche}</Text>}
              </Pressable>
            )
        ))}
      </View>

      {etape === 'saisir' ? (
        <Pressable accessibilityRole="button" onPress={repasserParLeMotDePasse} style={s.lien}>
          <Text style={s.lienTexte}>Code oublie ? Se reconnecter avec le mot de passe</Text>
        </Pressable>
      ) : null}
    </View>
  );
}

const s = StyleSheet.create({
  page: {
    flex: 1, backgroundColor: couleurs.fond, paddingHorizontal: espaces.xl, paddingTop: 64,
    paddingBottom: espaces.xl, alignItems: 'center',
  },
  entete: { alignItems: 'center', gap: espaces.s },
  logo: {
    width: 56, height: 56, borderRadius: 16, backgroundColor: couleurs.vert,
    alignItems: 'center', justifyContent: 'center', marginBottom: espaces.s,
  },
  logoTexte: { color: '#FFFFFF', fontWeight: '800', fontSize: 18 },
  nom: { fontSize: texte.corps, color: couleurs.texteSecondaire },
  titre: { fontSize: texte.titre, fontWeight: '700', color: couleurs.texte, textAlign: 'center' },
  aide: {
    fontSize: texte.petit, color: couleurs.texteSecondaire, textAlign: 'center', lineHeight: 20,
    maxWidth: 320,
  },
  points: { flexDirection: 'row', gap: espaces.xl, marginTop: espaces.xxl },
  point: {
    width: 18, height: 18, borderRadius: 9, borderWidth: 2, borderColor: couleurs.vert,
    backgroundColor: 'transparent',
  },
  pointPlein: { backgroundColor: couleurs.vert },
  zoneMessage: { minHeight: 56, justifyContent: 'center', marginTop: espaces.m },
  message: { color: couleurs.rouge, fontSize: texte.petit, textAlign: 'center' },
  clavier: {
    flexDirection: 'row', flexWrap: 'wrap', width: 288, justifyContent: 'space-between',
    rowGap: espaces.l, marginTop: espaces.s,
  },
  touche: {
    width: 80, height: 72, borderRadius: 16, backgroundColor: couleurs.surface,
    borderWidth: 1, borderColor: couleurs.bord, alignItems: 'center', justifyContent: 'center',
  },
  toucheEffacer: { backgroundColor: 'transparent', borderColor: 'transparent' },
  toucheVide: { width: 80, height: 72 },
  toucheAppuyee: { backgroundColor: couleurs.vertClair },
  toucheTexte: { fontSize: 28, fontWeight: '600', color: couleurs.texte },
  lien: { marginTop: 'auto', minHeight: 44, justifyContent: 'center' },
  lienTexte: { color: couleurs.vert, fontSize: texte.petit, fontWeight: '600', textAlign: 'center' },
});
