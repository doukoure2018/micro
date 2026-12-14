import { useCallback, useState } from 'react';
import { Pressable, ScrollView, StyleSheet, Text, View } from 'react-native';
import { Link, useFocusEffect } from 'expo-router';
import type { CreditPortefeuille } from '@/api/types';
import { portefeuilleLocal } from '@/db/visites';
import { estOuverte } from '@/db/base';
import { libelleProduit, par30, pourcent, risqueParProduit, SANS_TYPE, vivants } from '@/portefeuille/risque';
import { BarreBalance } from '@/ui/BarreBalance';
import { couleurs, espaces, montant, texte } from '@/ui/theme';

/**
 * Le PAR de l'agent par type de credit SAF, du plus risque au moins risque. Appuyer sur un
 * produit ouvre le portefeuille filtre sur ce type.
 */
export default function ParProduit() {
  const [credits, setCredits] = useState<CreditPortefeuille[]>([]);

  useFocusEffect(useCallback(() => {
    if (!estOuverte()) return;
    void (async () => setCredits(await portefeuilleLocal()))();
  }, []));

  const produits = risqueParProduit(credits);
  const total = vivants(credits);
  const encoursTotal = total.reduce((t, c) => t + (c.encours ?? 0), 0);

  return (
    <ScrollView style={{ backgroundColor: couleurs.fond }} contentContainerStyle={s.page}>
      <Text style={s.aide}>
        Vos {total.length} credits par type SAF, du plus risque au moins risque. Appuyez sur un
        produit pour ouvrir ses credits.
      </Text>

      {produits.length === 0 ? (
        <Text style={s.aide}>Aucun credit dans la copie locale : lancez une synchronisation.</Text>
      ) : produits.map((p) => {
        const r = p.risque;
        const par90 = r.par.find((x) => x.seuil === 90)?.mesure;
        const par30Mesure = r.par.find((x) => x.seuil === 30)?.mesure;
        return (
          <Link key={p.produit} asChild
                href={p.produit === SANS_TYPE ? '/portefeuille'
                  : { pathname: '/portefeuille', params: { type: p.produit } }}>
            <Pressable style={s.carte} accessibilityRole="button"
                       accessibilityLabel={`${libelleProduit(p.produit)}, PAR 30 ${pourcent(par30(r))}`}>
              <View style={s.tete}>
                <Text style={s.nom} numberOfLines={2}>{libelleProduit(p.produit)}</Text>
                <Text style={s.voir}>Voir ›</Text>
              </View>
              <Text style={s.detail}>
                {r.credits} credit{r.credits > 1 ? 's' : ''} · {montant(r.encours)} · {pourcent(p.part, 0)} de l'encours
              </Text>
              {r.encours > 0 ? <BarreBalance risque={r} /> : null}
              <View style={s.mesures}>
                <Mesure libelle="PAJ" valeur={pourcent(r.paj.taux)} detail={`${r.paj.nombre} a jour`}
                        couleur={couleurs.vert} />
                <Mesure libelle="PAR 30" valeur={pourcent(par30(r))}
                        detail={`${par30Mesure?.nombre ?? 0} credits`} couleur={couleurs.rouge} />
                <Mesure libelle="PAR 90" valeur={pourcent(par90?.taux ?? null)}
                        detail={`${par90?.nombre ?? 0} credits`} couleur={couleurs.rouge} />
              </View>
            </Pressable>
          </Link>
        );
      })}

      {produits.length > 0 ? (
        <Text style={s.aide}>
          Total des {produits.length} produits = {total.length} credits · {montant(encoursTotal)}.
        </Text>
      ) : null}
    </ScrollView>
  );
}

function Mesure({ libelle, valeur, detail, couleur }: {
  libelle: string; valeur: string; detail: string; couleur: string;
}) {
  return (
    <View style={{ flex: 1 }}>
      <Text style={s.mesureLibelle}>{libelle}</Text>
      <Text style={[s.mesureValeur, { color: couleur }]} numberOfLines={1} adjustsFontSizeToFit>{valeur}</Text>
      <Text style={s.mesureLibelle}>{detail}</Text>
    </View>
  );
}

const s = StyleSheet.create({
  page: { padding: espaces.l, gap: espaces.m, paddingBottom: espaces.xxl },
  aide: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  carte: {
    backgroundColor: couleurs.surface, borderRadius: 14, borderWidth: 1, borderColor: couleurs.bord,
    padding: 14, gap: 10,
  },
  tete: { flexDirection: 'row', justifyContent: 'space-between', alignItems: 'baseline', gap: espaces.s },
  nom: { flex: 1, fontSize: texte.sousTitre - 1, fontWeight: '600', color: couleurs.texte },
  voir: { fontSize: texte.minuscule, fontWeight: '600', color: couleurs.vert },
  detail: { fontSize: texte.petit, color: couleurs.texteSecondaire },
  mesures: { flexDirection: 'row', gap: espaces.s },
  mesureLibelle: { fontSize: texte.minuscule, color: couleurs.texteSecondaire },
  mesureValeur: { fontSize: texte.sousTitre, fontWeight: '700' },
});
