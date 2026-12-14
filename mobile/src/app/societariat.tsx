import { useCallback, useState } from 'react';
import { ScrollView, StyleSheet, Text, View } from 'react-native';
import { useFocusEffect } from 'expo-router';
import type { CreditPortefeuille, Indicateurs } from '@/api/types';
import { portefeuilleLocal } from '@/db/visites';
import { estOuverte } from '@/db/base';
import { indicateursLocaux, pourcent, vivants } from '@/portefeuille/risque';
import { couleurs, dateCourte, espaces, heureCourte, texte } from '@/ui/theme';

const CLASSES = ['A', 'B', 'C', 'D', 'E', 'N'] as const;
const TEINTE_CLASSE: Record<(typeof CLASSES)[number], string> = {
  A: '#1F6B45', B: '#5E9E6E', C: '#E0A400', D: '#E8711A', E: '#B3261E', N: '#B8C0BA',
};

const ETATS = {
  REJETEE: { libelle: 'rejetee', couleur: couleurs.rouge, fond: couleurs.rougeClair },
  A_CORRIGER: { libelle: 'a corriger', couleur: couleurs.ambre, fond: couleurs.ambreClair },
  A_VALIDER: { libelle: 'a valider', couleur: couleurs.bleu, fond: couleurs.bleuClair },
} as const;

/**
 * Le societariat vu par l'agent : ou en est le lot de corrections de son point de service, et
 * l'etat de la fiche des membres de son portefeuille. L'application montre ; la correction se
 * fait sur le web (ecran « Corrections a faire »).
 */
export default function Societariat() {
  const [credits, setCredits] = useState<CreditPortefeuille[]>([]);
  const [indicateurs, setIndicateurs] = useState<Indicateurs | null>(null);

  useFocusEffect(useCallback(() => {
    if (!estOuverte()) return;
    void (async () => {
      setCredits(await portefeuilleLocal());
      setIndicateurs(await indicateursLocaux());
    })();
  }, []));

  const corrections = indicateurs?.societariat?.corrections ?? null;
  const membres = indicateurs?.societariat?.membres ?? null;

  // Calcule sur le telephone : un membre sans aucun numero dans SAF ni dans son dossier digi.
  const sansTelephone = new Set(
    vivants(credits)
      .filter((c) => !c.telephone?.trim() && !c.telephoneAutre?.trim())
      .map((c) => c.codCliente ?? `${c.codAgencia}/${c.numCredito}`),
  ).size;

  return (
    <ScrollView style={{ backgroundColor: couleurs.fond }} contentContainerStyle={s.page}>
      {indicateurs ? (
        <Text style={s.aide}>
          Lu le {dateCourte(indicateurs.calculesLe)} a {heureCourte(indicateurs.calculesLe)}
        </Text>
      ) : (
        <Text style={s.aide}>Indicateurs pas encore recus : lancez une synchronisation.</Text>
      )}

      <View style={s.carte}>
        <Text style={s.libelle}>CORRECTIONS DE MON POINT DE SERVICE</Text>
        {corrections === null ? (
          <Text style={s.aide}>{indicateurs ? 'Indisponible pour le moment.' : '—'}</Text>
        ) : corrections.total === 0 ? (
          <Text style={s.corps}>Aucun lot de corrections ouvert pour votre point de service.</Text>
        ) : (
          <>
            <Text style={s.aide}>
              Lot importe par le DA le {dateCourte(corrections.importeLe)}
              {corrections.jours !== null ? ` · J+${corrections.jours}` : ''}
            </Text>
            <View style={s.avancement}>
              <Text style={s.grand}>{corrections.terminees} / {corrections.total}</Text>
              <Text style={s.corps}>
                fiches terminees · {pourcent((corrections.terminees / corrections.total) * 100, 0)}
              </Text>
            </View>
            <View style={s.jauge} accessible accessibilityRole="progressbar"
                  accessibilityValue={{ min: 0, max: corrections.total, now: corrections.terminees }}>
              <View style={{ flex: corrections.terminees, backgroundColor: couleurs.vert }} />
              <View style={{ flex: corrections.total - corrections.terminees }} />
            </View>
            <View style={s.trio}>
              <Bloc n={corrections.aCorriger} libelle="a corriger" couleur={couleurs.ambre} fond={couleurs.ambreClair} />
              <Bloc n={corrections.aValider} libelle="a valider par un autre" couleur={couleurs.bleu} fond={couleurs.bleuClair} />
              <Bloc n={corrections.rejetees} libelle="rejetees" couleur={couleurs.rouge} fond={couleurs.rougeClair} />
            </View>
            <Text style={s.aide}>Ces 7 derniers jours : {corrections.valideesSemaine} validee(s) dans SAF.</Text>
          </>
        )}
      </View>

      {corrections && corrections.aReprendre.length > 0 ? (
        <>
          <Text style={s.titre}>A reprendre en premier</Text>
          {corrections.aReprendre.map((f) => {
            const e = ETATS[f.etat];
            return (
              <View key={f.codCliente} style={s.ligne}>
                <View style={{ flex: 1 }}>
                  <Text style={s.ligneNom} numberOfLines={1}>{f.nom ?? `Membre ${f.codCliente}`}</Text>
                  <Text style={s.ligneDetail} numberOfLines={2}>
                    {f.etat === 'A_VALIDER'
                      ? (f.saisieParMoi ? 'Saisie par vous · attend un autre agent ou le DA' : 'Saisie · a valider')
                      : f.anomalies ? `Signale : ${f.anomalies}` : `Membre ${f.codCliente}`}
                  </Text>
                </View>
                <Text style={[s.pastille, { color: e.couleur, backgroundColor: e.fond }]}>{e.libelle}</Text>
              </View>
            );
          })}
        </>
      ) : null}

      <View style={s.carte}>
        <Text style={s.libelle}>MEMBRES DE MON PORTEFEUILLE</Text>
        {membres === null ? (
          <Text style={s.aide}>{indicateurs ? 'Indisponible pour le moment.' : '—'}</Text>
        ) : (
          <>
            <Text style={s.corps}>
              <Text style={{ fontWeight: '700' }}>{membres.nombre} membres</Text> pour {vivants(credits).length} credits
            </Text>
            <Text style={s.titre}>Score de confiance</Text>
            <View style={s.barre} accessible accessibilityRole="image"
                  accessibilityLabel={`Score de confiance : ${CLASSES.map((c) => `${c} ${membres.parClasse[c] ?? 0}`).join(', ')}`}>
              {CLASSES.filter((c) => (membres.parClasse[c] ?? 0) > 0).map((c) => (
                <View key={c} style={{ flex: membres.parClasse[c], backgroundColor: TEINTE_CLASSE[c] }} />
              ))}
            </View>
            <View style={s.classes}>
              {CLASSES.map((c) => (
                <View key={c} style={s.classe}>
                  <Text style={s.classeNom}>{c}</Text>
                  <Text style={s.aide}>{membres.parClasse[c] ?? 0}</Text>
                </View>
              ))}
            </View>
            <Text style={s.aide}>N = non note (nouveau membre ou score pas encore calcule).</Text>
            {membres.degrades > 0 ? (
              <Text style={[s.corps, { color: couleurs.rouge, fontWeight: '600' }]}>
                {membres.degrades} membre{membres.degrades > 1 ? 's ont' : ' a'} perdu une classe en 7 jours
              </Text>
            ) : null}
          </>
        )}
        <View style={s.indicateur}>
          <Text style={s.corps}>Aucun telephone dans SAF ni dans le dossier</Text>
          <Text style={[s.nombre, { color: sansTelephone > 0 ? couleurs.ambre : couleurs.vert }]}>
            {sansTelephone}
          </Text>
        </View>
      </View>

      <Text style={s.aide}>
        La correction d'une fiche se fait sur le web, ecran « Corrections a faire » : l'application
        montre ou en est le point de service et qui reprendre.
      </Text>
    </ScrollView>
  );
}

function Bloc({ n, libelle, couleur, fond }: { n: number; libelle: string; couleur: string; fond: string }) {
  return (
    <View style={[s.bloc, { backgroundColor: fond }]}>
      <Text style={[s.blocN, { color: couleur }]}>{n}</Text>
      <Text style={s.blocLibelle}>{libelle}</Text>
    </View>
  );
}

const s = StyleSheet.create({
  page: { padding: espaces.l, gap: espaces.m, paddingBottom: espaces.xxl },
  aide: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  corps: { fontSize: texte.petit, color: '#3D4B44' },
  titre: { fontSize: texte.corps, fontWeight: '600', color: couleurs.texte },
  libelle: { fontSize: texte.minuscule, fontWeight: '600', color: couleurs.texteSecondaire },
  carte: {
    backgroundColor: couleurs.surface, borderRadius: 14, borderWidth: 1, borderColor: couleurs.bord,
    padding: 14, gap: 10,
  },
  avancement: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline' },
  grand: { fontSize: 24, fontWeight: '700', color: couleurs.vert },
  jauge: { flexDirection: 'row', height: 10, borderRadius: 5, overflow: 'hidden', backgroundColor: '#EEF1EC' },
  trio: { flexDirection: 'row', gap: espaces.s },
  bloc: { flex: 1, borderRadius: 10, paddingVertical: espaces.s, paddingHorizontal: 10 },
  blocN: { fontSize: 20, fontWeight: '700' },
  blocLibelle: { fontSize: texte.minuscule, color: '#3D4B44' },
  ligne: {
    flexDirection: 'row', alignItems: 'center', gap: espaces.m, backgroundColor: couleurs.surface,
    borderRadius: 12, padding: espaces.m, borderWidth: 1, borderColor: couleurs.bord, minHeight: 56,
  },
  ligneNom: { fontSize: texte.corps, fontWeight: '600', color: couleurs.texte },
  ligneDetail: { fontSize: texte.petit, color: couleurs.texteSecondaire, marginTop: 1 },
  pastille: {
    fontSize: texte.minuscule, fontWeight: '700', paddingHorizontal: espaces.s, paddingVertical: 2,
    borderRadius: 8, overflow: 'hidden',
  },
  barre: { flexDirection: 'row', height: 12, borderRadius: 6, overflow: 'hidden', backgroundColor: '#EEF1EC' },
  classes: { flexDirection: 'row' },
  classe: { flex: 1, alignItems: 'center' },
  classeNom: { fontSize: texte.petit, fontWeight: '700', color: couleurs.texte },
  indicateur: {
    flexDirection: 'row', justifyContent: 'space-between', alignItems: 'center', minHeight: 44,
    borderTopWidth: 1, borderTopColor: '#EEF1EC', paddingTop: espaces.s, gap: espaces.s,
  },
  nombre: { fontSize: texte.corps, fontWeight: '700' },
});
