import { useCallback, useState } from 'react';
import {
  Alert, Image, Pressable, ScrollView, StyleSheet, Text, TextInput, View,
} from 'react-native';
import { useFocusEffect, useLocalSearchParams, useRouter } from 'expo-router';
import * as Location from 'expo-location';
import * as ImagePicker from 'expo-image-picker';
import type { CreditPortefeuille, EntreeReferentiel } from '@/api/types';
import { ajouterPhoto, enregistrerVisite, liste, portefeuilleLocal } from '@/db/visites';
import { oublierLaPhoto, rangerLaPhoto } from '@/sync/fichier';
import { synchroniser } from '@/sync/moteur';
import { estOuverte } from '@/db/base';
import { couleurRetard, couleurs, espaces, montant, texte } from '@/ui/theme';

/**
 * La saisie d'une visite, sur le terrain.
 *
 * <p>Elle s'enregistre TOUJOURS dans la file locale, meme si le reseau est la : l'agent ferme
 * l'ecran en sachant que c'est garde, et la transmission est l'affaire du moteur. Rien, ici,
 * ne depend du reseau — pas meme les listes de choix, lues dans la copie locale.</p>
 */
export default function SaisieVisite() {
  const { cle } = useLocalSearchParams<{ cle: string }>();
  const morceaux = (cle ?? '').split('-');
  const codAgencia = morceaux[0] ?? '';
  const numero = morceaux[1] ?? '';
  const router = useRouter();

  const [typesContact, setTypesContact] = useState<EntreeReferentiel[]>([]);
  const [resultats, setResultats] = useState<EntreeReferentiel[]>([]);
  const [motifs, setMotifs] = useState<EntreeReferentiel[]>([]);
  const [appreciations, setAppreciations] = useState<EntreeReferentiel[]>([]);

  const [typeContact, setTypeContact] = useState('VISITE');
  const [resultat, setResultat] = useState('VU');
  const [motif, setMotif] = useState<string | null>(null);
  const [appreciation, setAppreciation] = useState<string | null>(null);
  const [promesseMontant, setPromesseMontant] = useState('');
  const [promesseDate, setPromesseDate] = useState('');
  const [remarque, setRemarque] = useState('');
  const [position, setPosition] = useState<Location.LocationObject | null>(null);
  const [photos, setPhotos] = useState<string[]>([]);
  const [enregistre, setEnregistre] = useState(false);
  const [credit, setCredit] = useState<CreditPortefeuille | null>(null);

  useFocusEffect(useCallback(() => {
    if (!estOuverte()) return;
    void (async () => {
      const tous = await portefeuilleLocal();
      setCredit(tous.find((c) => c.codAgencia === codAgencia && c.numCredito === Number(numero)) ?? null);
    })();
    void (async () => {
      setTypesContact(await liste('TYPE_CONTACT'));
      setResultats(await liste('RESULTAT'));
      setMotifs(await liste('MOTIF_RETARD'));
      setAppreciations(await liste('APPRECIATION'));
    })();
  }, [codAgencia, numero]));

  async function prendrePosition() {
    const { status } = await Location.requestForegroundPermissionsAsync();
    if (status !== 'granted') {
      Alert.alert('Position', 'La visite sera enregistree sans position.');
      return;
    }
    setPosition(await Location.getCurrentPositionAsync({ accuracy: Location.Accuracy.Balanced }));
  }

  /**
   * Prend une photo, ou en choisit une. Elle est recopiee tout de suite a un endroit sur :
   * l'appareil photo ecrit dans le cache du systeme, que le telephone vide quand la place
   * manque — une photo qui attend le reseau trois jours n'y survivrait pas.
   */
  async function ajouterUnePhoto(parAppareil: boolean) {
    const permission = parAppareil
      ? await ImagePicker.requestCameraPermissionsAsync()
      : await ImagePicker.requestMediaLibraryPermissionsAsync();
    if (!permission.granted) {
      Alert.alert('Photo', parAppareil
        ? "L'acces a l'appareil photo est refuse."
        : "L'acces aux photos est refuse.");
      return;
    }
    const options: ImagePicker.ImagePickerOptions = {
      mediaTypes: ['images'],
      quality: 0.7,
      allowsEditing: false,
    };
    const choix = parAppareil
      ? await ImagePicker.launchCameraAsync(options)
      : await ImagePicker.launchImageLibraryAsync(options);
    const prise = choix.canceled ? null : choix.assets[0];
    if (!prise) {
      return;
    }
    try {
      setPhotos((avant) => [...avant, rangerLaPhoto(prise.uri, `${Date.now()}`)]);
    } catch (e) {
      Alert.alert('Photo', "La photo n'a pas pu etre gardee sur le telephone.");
      console.warn('[visite] photo non rangee :', e);
    }
  }

  function retirerLaPhoto(uri: string) {
    oublierLaPhoto(uri);
    setPhotos((avant) => avant.filter((p) => p !== uri));
  }

  const remarqueExigee = appreciation === 'C' || appreciation === 'D';
  // Un D propose le contentieux : il engage le membre, et une photo du constat est exigee.
  const photoExigee = appreciation === 'D';
  const photoManquante = photoExigee && photos.length === 0;
  const remarqueTropCourte = remarqueExigee && remarque.trim().length < 10;
  const promesseIncomplete = (promesseMontant.trim() !== '') !== (promesseDate.trim() !== '');
  const dateInvalide = promesseDate.trim() !== '' && !dateValide(promesseDate.trim());

  async function enregistrer() {
    if (remarqueTropCourte) {
      Alert.alert('Remarque',
        `Une appreciation ${appreciation} demande une remarque d'au moins dix caracteres.`);
      return;
    }
    if (promesseIncomplete) {
      Alert.alert('Promesse', 'Une promesse demande un montant ET une date.');
      return;
    }
    if (dateInvalide) {
      Alert.alert('Promesse', 'La date promise doit etre une date a venir (AAAA-MM-JJ).');
      return;
    }
    if (photoManquante) {
      Alert.alert('Photo',
        "Une appreciation D propose le contentieux : une photo du constat est obligatoire.");
      return;
    }
    const identifiant = await enregistrerVisite({
      codAgencia,
      numCredito: Number(numero),
      codCliente: null,
      typeContact,
      resultat,
      motifRetard: motif,
      promesseMontant: promesseMontant.trim() ? Number(promesseMontant.replace(/\s/g, '')) : null,
      promesseDate: promesseDate.trim() || null,
      appreciation,
      remarque: remarque.trim() || null,
      latitude: position?.coords.latitude ?? null,
      longitude: position?.coords.longitude ?? null,
      precisionM: position?.coords.accuracy ? Math.round(position.coords.accuracy) : null,
      corrigeIdentifiantClient: null,
    });
    // Les photos sont attachees APRES la visite : la file locale les y rattache, et leur
    // envoi suivra le sien.
    for (const chemin of photos) {
      await ajouterPhoto(identifiant, chemin);
    }
    setEnregistre(true);
    // On tente la transmission tout de suite, sans l'attendre : si le reseau est la, la
    // visite part en quelques secondes ; sinon elle attend, et l'agent n'en sait rien.
    void synchroniser();
    setTimeout(() => router.back(), 900);
  }

  if (enregistre) {
    return (
      <View style={s.confirmation}>
        <Text style={s.confirmationTitre}>Visite enregistree</Text>
        <Text style={s.confirmationTexte}>
          Elle sera transmise a la prochaine connexion
          {photos.length > 0 ? ', ses photos juste apres' : ''}.
          Vous pouvez continuer votre tournee.
        </Text>
      </View>
    );
  }

  return (
    <ScrollView style={{ backgroundColor: couleurs.fond }} contentContainerStyle={s.page}>
      {/* Qui l'on visite : le nom, le produit, ce qui est du. L'agent ne saisit pas a l'aveugle. */}
      <View style={s.entete}>
        <Text style={s.nom} numberOfLines={2}>
          {credit?.nomClient ?? (credit?.codCliente ? `Membre ${credit.codCliente}` : `Credit ${codAgencia}/${numero}`)}
        </Text>
        <Text style={s.credit}>
          Credit {codAgencia}/{numero}{credit?.produit ? ` · ${credit.produit}` : ''}
        </Text>
        {credit ? (
          <View style={s.chiffres}>
            <View style={s.chiffre}>
              <Text style={s.chiffreLibelle}>Impaye</Text>
              <Text style={[s.chiffreValeur,
                            credit.montantImpaye ? { color: couleurs.rouge } : null]}>
                {montant(credit.montantImpaye)}
              </Text>
            </View>
            <View style={s.chiffre}>
              <Text style={s.chiffreLibelle}>Retard</Text>
              <Text style={[s.chiffreValeur, credit.joursRetard
                ? { color: couleurRetard(credit.joursRetard) } : null]}>
                {credit.joursRetard ? `${credit.joursRetard} j` : 'a jour'}
              </Text>
            </View>
            <View style={s.chiffre}>
              <Text style={s.chiffreLibelle}>Encours</Text>
              <Text style={s.chiffreValeur}>{montant(credit.encours)}</Text>
            </View>
          </View>
        ) : null}
      </View>

      <Groupe titre="Type de contact">
        <Choix entrees={typesContact} valeur={typeContact} surChoix={setTypeContact} />
      </Groupe>

      <Groupe titre="Resultat">
        <Choix entrees={resultats} valeur={resultat} surChoix={setResultat} />
      </Groupe>

      <Groupe titre="Motif du retard">
        <Choix entrees={motifs} valeur={motif} surChoix={(c) => setMotif(c === motif ? null : c)} />
      </Groupe>

      <Groupe titre="Promesse de paiement">
        <TextInput style={s.champ} placeholder="Montant promis (GNF)"
                   placeholderTextColor={couleurs.texteSecondaire} keyboardType="numeric"
                   value={promesseMontant} onChangeText={setPromesseMontant}
                   accessibilityLabel="Montant promis" />
        {credit?.montantImpaye ? (
          <Pressable accessibilityRole="button" style={s.lien}
                     onPress={() => setPromesseMontant(String(Math.round(credit.montantImpaye ?? 0)))}>
            <Text style={s.lienTexte}>Tout l'impaye · {montant(credit.montantImpaye)}</Text>
          </Pressable>
        ) : null}

        <Text style={s.sousTitre}>Date promise</Text>
        <View style={s.choix}>
          {RACCOURCIS_DATE.map((r) => {
            const iso = r.date();
            const actif = iso === promesseDate.trim();
            return (
              <Pressable key={r.libelle} accessibilityRole="button"
                         accessibilityState={{ selected: actif }}
                         onPress={() => setPromesseDate(actif ? '' : iso)}
                         style={[s.puce, actif && s.puceActive]}>
                <Text style={[s.puceTexte, actif && s.puceTexteActif]}>{r.libelle}</Text>
              </Pressable>
            );
          })}
        </View>
        <TextInput style={s.champ} placeholder="Autre date : AAAA-MM-JJ"
                   placeholderTextColor={couleurs.texteSecondaire}
                   value={promesseDate} onChangeText={setPromesseDate}
                   accessibilityLabel="Date promise" />
        {promesseDate.trim() && !dateInvalide ? (
          <Text style={s.confirmationDate}>
            Le {dateLongue(promesseDate.trim())} · vous recevrez un rappel deux jours avant.
          </Text>
        ) : null}
        {dateInvalide ? (
          <Text style={s.alerte}>La date promise doit etre une date a venir (AAAA-MM-JJ).</Text>
        ) : null}
        {promesseIncomplete ? (
          <Text style={s.alerte}>Une promesse demande un montant ET une date.</Text>
        ) : null}
      </Groupe>

      <Groupe titre="Appreciation de l'associe">
        <Choix entrees={appreciations} valeur={appreciation}
               surChoix={(c) => setAppreciation(c === appreciation ? null : c)} />
      </Groupe>

      <Groupe titre={remarqueExigee ? 'Remarque (obligatoire)' : 'Remarque'}>
        <TextInput style={[s.champ, s.zoneTexte]} multiline numberOfLines={4}
                   placeholder="Ce que vous avez constate"
                   placeholderTextColor={couleurs.texteSecondaire}
                   value={remarque} onChangeText={setRemarque}
                   accessibilityLabel="Remarque" />
        {remarqueTropCourte ? (
          <Text style={s.alerte}>
            Une appreciation {appreciation} demande une remarque d'au moins dix caracteres.
          </Text>
        ) : null}
      </Groupe>

      <Groupe titre={photoExigee ? 'Photo (obligatoire)' : 'Photo'}>
        {photos.length > 0 ? (
          <View style={s.vignettes}>
            {photos.map((uri) => (
              <View key={uri} style={s.vignette}>
                <Image source={{ uri }} style={s.image} accessibilityLabel="Photo du constat" />
                <Pressable accessibilityRole="button"
                           accessibilityLabel="Retirer cette photo"
                           onPress={() => retirerLaPhoto(uri)} style={s.retirer}>
                  <Text style={s.retirerTexte}>Retirer</Text>
                </Pressable>
              </View>
            ))}
          </View>
        ) : null}
        <View style={s.ligneDeux}>
          <Pressable accessibilityRole="button" style={[s.boutonSecondaire, { flex: 1 }]}
                     onPress={() => void ajouterUnePhoto(true)}>
            <Text style={s.boutonSecondaireTexte}>Prendre une photo</Text>
          </Pressable>
          <Pressable accessibilityRole="button" style={[s.boutonSecondaire, { flex: 1 }]}
                     onPress={() => void ajouterUnePhoto(false)}>
            <Text style={s.boutonSecondaireTexte}>Choisir une photo</Text>
          </Pressable>
        </View>
        {photoManquante ? (
          <Text style={s.alerte}>
            Une appreciation D propose le contentieux : une photo du constat est obligatoire.
          </Text>
        ) : null}
      </Groupe>

      <Pressable accessibilityRole="button" onPress={prendrePosition} style={s.boutonSecondaire}>
        <Text style={s.boutonSecondaireTexte}>
          {position
            ? `Position prise · ${position.coords.latitude.toFixed(4)}, ${position.coords.longitude.toFixed(4)}`
            : 'Prendre la position'}
        </Text>
      </Pressable>

      <View style={s.pied}>
        <Text style={s.piedTexte}>
          La visite est enregistree sur le telephone et transmise a la prochaine connexion.
          {photos.length > 0
            ? ` ${photos.length} photo${photos.length > 1 ? 's' : ''} partiront avec elle.`
            : ''}
        </Text>
        <Pressable accessibilityRole="button" onPress={enregistrer} style={s.bouton}>
          <Text style={s.boutonTexte}>Enregistrer la visite</Text>
        </Pressable>
      </View>
    </ScrollView>
  );
}

/** Une date locale au format du serveur, AAAA-MM-JJ. */
function iso(d: Date): string {
  const p = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())}`;
}

function dansJours(n: number): string {
  const d = new Date();
  d.setDate(d.getDate() + n);
  return iso(d);
}

/** Le lundi de la semaine prochaine : « il paiera la semaine prochaine ». */
function lundiProchain(): string {
  const d = new Date();
  const jusquAuLundi = ((8 - d.getDay()) % 7) || 7;
  d.setDate(d.getDate() + jusquAuLundi);
  return iso(d);
}

const RACCOURCIS_DATE: { libelle: string; date: () => string }[] = [
  { libelle: 'Demain', date: () => dansJours(1) },
  { libelle: 'Dans 3 jours', date: () => dansJours(3) },
  { libelle: 'Lundi prochain', date: lundiProchain },
  { libelle: 'Dans 7 jours', date: () => dansJours(7) },
  { libelle: 'Dans 15 jours', date: () => dansJours(15) },
];

/** Une date AAAA-MM-JJ reelle, et a venir (aujourd'hui compris). */
function dateValide(texteDate: string): boolean {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(texteDate)) return false;
  const [a = 0, m = 0, j = 0] = texteDate.split('-').map(Number);
  const d = new Date(a, m - 1, j);
  if (d.getFullYear() !== a || d.getMonth() !== m - 1 || d.getDate() !== j) return false;
  return texteDate >= iso(new Date());
}

function dateLongue(texteDate: string): string {
  const [a = 0, m = 1, j = 1] = texteDate.split('-').map(Number);
  return new Date(a, m - 1, j).toLocaleDateString('fr-FR',
    { weekday: 'long', day: 'numeric', month: 'long', year: 'numeric' });
}

function Groupe({ titre, children }: { titre: string; children: React.ReactNode }) {
  return (
    <View style={s.groupe}>
      <Text style={s.groupeTitre}>{titre}</Text>
      {children}
    </View>
  );
}

function Choix({ entrees, valeur, surChoix }:
  { entrees: EntreeReferentiel[]; valeur: string | null; surChoix: (code: string) => void }) {
  return (
    <View style={s.choix}>
      {entrees.map((e) => {
        const actif = e.code === valeur;
        return (
          <Pressable key={e.code} accessibilityRole="button"
                     accessibilityState={{ selected: actif }}
                     onPress={() => surChoix(e.code)}
                     style={[s.puce, actif && s.puceActive]}>
            <Text style={[s.puceTexte, actif && s.puceTexteActif]}>{e.libelle}</Text>
          </Pressable>
        );
      })}
    </View>
  );
}

const s = StyleSheet.create({
  page: { padding: espaces.l, gap: espaces.m, paddingBottom: espaces.xxl },
  credit: { fontSize: texte.petit, color: couleurs.texteSecondaire },
  entete: {
    backgroundColor: couleurs.surface, borderRadius: 14, padding: espaces.l,
    borderWidth: 1, borderColor: couleurs.bord, gap: 4,
  },
  nom: { fontSize: texte.titre - 4, fontWeight: '700', color: couleurs.texte },
  chiffres: { flexDirection: 'row', gap: espaces.s, marginTop: espaces.s },
  chiffre: {
    flex: 1, backgroundColor: couleurs.fond, borderRadius: 10,
    paddingVertical: espaces.s, paddingHorizontal: espaces.s,
  },
  chiffreLibelle: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  chiffreValeur: { fontSize: texte.petit, fontWeight: '700', color: couleurs.texte },
  groupe: {
    gap: espaces.s, backgroundColor: couleurs.surface, borderRadius: 14, padding: espaces.l,
    borderWidth: 1, borderColor: couleurs.bord,
  },
  sousTitre: { fontSize: texte.minuscule, fontWeight: '600', color: couleurs.texteSecondaire, marginTop: espaces.xs },
  lien: { alignSelf: 'flex-start', paddingVertical: 4 },
  lienTexte: { fontSize: texte.petit, color: couleurs.vert, fontWeight: '600' },
  confirmationDate: { fontSize: texte.petit, color: couleurs.vert, fontWeight: '600' },
  groupeTitre: { fontSize: texte.petit, fontWeight: '600', color: '#3D4B44' },
  choix: { flexDirection: 'row', flexWrap: 'wrap', gap: espaces.s },
  puce: {
    minHeight: 40, paddingHorizontal: espaces.l, justifyContent: 'center',
    borderRadius: 20, borderWidth: 1, borderColor: '#C9D0C6', backgroundColor: couleurs.surface,
  },
  puceActive: { borderWidth: 2, borderColor: couleurs.vert, backgroundColor: couleurs.vertClair },
  puceTexte: { fontSize: texte.petit, color: '#3D4B44' },
  puceTexteActif: { color: couleurs.vert, fontWeight: '600' },
  ligneDeux: { flexDirection: 'row', gap: espaces.s },
  champ: {
    minHeight: 46, borderRadius: 10, borderWidth: 1, borderColor: '#C9D0C6',
    backgroundColor: couleurs.surface, paddingHorizontal: espaces.m,
    fontSize: 16, color: couleurs.texte,
  },
  zoneTexte: { minHeight: 96, textAlignVertical: 'top', paddingTop: espaces.m },
  vignettes: { flexDirection: 'row', flexWrap: 'wrap', gap: espaces.s, marginBottom: espaces.s },
  vignette: { width: 96, gap: 4 },
  image: { width: 96, height: 96, borderRadius: 8, backgroundColor: '#E4E8E1' },
  retirer: { minHeight: 32, alignItems: 'center', justifyContent: 'center' },
  retirerTexte: { fontSize: texte.minuscule, color: couleurs.rouge, fontWeight: '600' },
  alerte: { fontSize: texte.minuscule, color: couleurs.rouge },
  boutonSecondaire: {
    minHeight: 48, borderRadius: 10, borderWidth: 1, borderColor: couleurs.bord,
    backgroundColor: couleurs.surface, alignItems: 'center', justifyContent: 'center',
  },
  boutonSecondaireTexte: { fontSize: texte.petit, color: couleurs.vert, fontWeight: '600' },
  pied: { gap: espaces.s, marginTop: espaces.s },
  piedTexte: { fontSize: texte.petit, color: couleurs.ambre },
  bouton: {
    minHeight: 52, borderRadius: 12, backgroundColor: couleurs.vert,
    alignItems: 'center', justifyContent: 'center',
  },
  boutonTexte: { color: '#FFFFFF', fontSize: 16, fontWeight: '600' },
  confirmation: {
    flex: 1, backgroundColor: couleurs.fond, alignItems: 'center',
    justifyContent: 'center', padding: espaces.xl, gap: espaces.m,
  },
  confirmationTitre: { fontSize: texte.titre, fontWeight: '600', color: couleurs.vert },
  confirmationTexte: { fontSize: texte.corps, color: couleurs.texte, textAlign: 'center' },
});
