import { useState } from 'react';
import { Linking, Pressable, ScrollView, Text, View } from 'react-native';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { EtatDeVersion, PAGE_DE_TELECHARGEMENT } from '@/version/controle';
import { CIBLE_MIN, couleurs, espaces, texte } from '@/ui/theme';

/**
 * Ce que l'agent voit quand une version plus recente est en ligne.
 *
 * <p>Deux formes. Une version simplement disponible se signale par un bandeau en bas de
 * l'ecran, que l'agent peut remettre a plus tard : il est peut-etre en pleine visite. Une
 * version obligatoire couvre tout l'ecran, sans issue : la direction a decide que l'ancienne
 * ne devait plus servir. Dans les deux cas le bouton ouvre la page de telechargement dans le
 * navigateur ; la nouvelle version s'installe par-dessus, sans rien perdre des saisies.</p>
 */
export function MiseAJour({ etat }: { etat: EtatDeVersion }) {
  const marges = useSafeAreaInsets();
  const [remise, setRemise] = useState(false);

  if (etat.etat === 'A_JOUR') return null;
  const ouvrir = () => void Linking.openURL(PAGE_DE_TELECHARGEMENT);

  if (etat.etat === 'OBLIGATOIRE') {
    return (
      <View style={{ position: 'absolute', top: 0, right: 0, bottom: 0, left: 0, zIndex: 100,
                     backgroundColor: couleurs.fond, paddingTop: marges.top, paddingBottom: marges.bottom }}>
        <ScrollView contentContainerStyle={{ flexGrow: 1, justifyContent: 'center', padding: espaces.xxl }}>
          <Text style={{ fontSize: texte.titre, fontWeight: '700', color: couleurs.texte, marginBottom: espaces.m }}>
            Mise a jour necessaire
          </Text>
          <Text style={{ fontSize: texte.corps, color: couleurs.texteSecondaire, lineHeight: 22 }}>
            La version {etat.versionNom} de Digi-CRG doit etre installee pour continuer. Vos saisies
            restent sur ce telephone : la nouvelle version s'installe par-dessus celle-ci, sans rien effacer.
          </Text>
          {etat.notes ? (
            <View style={{ marginTop: espaces.l, padding: espaces.l, borderRadius: 10,
                           backgroundColor: couleurs.surface, borderWidth: 1, borderColor: couleurs.bord }}>
              <Text style={{ fontSize: texte.petit, fontWeight: '600', color: couleurs.texte, marginBottom: espaces.xs }}>
                Dans cette version
              </Text>
              <Text style={{ fontSize: texte.petit, color: couleurs.texteSecondaire, lineHeight: 20 }}>{etat.notes}</Text>
            </View>
          ) : null}
          <Pressable onPress={ouvrir} accessibilityRole="button"
            style={{ marginTop: espaces.xxl, minHeight: CIBLE_MIN + 8, borderRadius: 10, alignItems: 'center',
                     justifyContent: 'center', backgroundColor: couleurs.vert }}>
            <Text style={{ color: '#FFFFFF', fontSize: texte.sousTitre, fontWeight: '600' }}>Telecharger la mise a jour</Text>
          </Pressable>
          <Text style={{ marginTop: espaces.l, fontSize: texte.minuscule, color: couleurs.texteSecondaire, textAlign: 'center' }}>
            Ne desinstallez pas l'application : vous perdriez les saisies non transmises.
          </Text>
        </ScrollView>
      </View>
    );
  }

  if (remise) return null;
  return (
    <View style={{ position: 'absolute', left: espaces.m, right: espaces.m, bottom: marges.bottom + espaces.m, zIndex: 90,
                   backgroundColor: couleurs.vertFonce, borderRadius: 12, padding: espaces.l,
                   elevation: 6, shadowColor: '#000', shadowOpacity: 0.25, shadowRadius: 8, shadowOffset: { width: 0, height: 3 } }}>
      <Text style={{ color: '#FFFFFF', fontSize: texte.corps, fontWeight: '600' }}>
        La version {etat.versionNom} est disponible
      </Text>
      <Text style={{ color: '#D7E6DD', fontSize: texte.petit, marginTop: 2 }}>
        Elle s'installe par-dessus celle-ci, sans rien effacer.
      </Text>
      <View style={{ flexDirection: 'row', justifyContent: 'flex-end', gap: espaces.s, marginTop: espaces.m }}>
        <Pressable onPress={() => setRemise(true)} accessibilityRole="button"
          style={{ minHeight: CIBLE_MIN, paddingHorizontal: espaces.l, justifyContent: 'center' }}>
          <Text style={{ color: '#D7E6DD', fontSize: texte.corps, fontWeight: '600' }}>Plus tard</Text>
        </Pressable>
        <Pressable onPress={ouvrir} accessibilityRole="button"
          style={{ minHeight: CIBLE_MIN, paddingHorizontal: espaces.l, justifyContent: 'center',
                   borderRadius: 8, backgroundColor: '#FFFFFF' }}>
          <Text style={{ color: couleurs.vertFonce, fontSize: texte.corps, fontWeight: '700' }}>Mettre a jour</Text>
        </Pressable>
      </View>
    </View>
  );
}
