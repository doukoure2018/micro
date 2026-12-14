import { View } from 'react-native';
import type { Risque } from '@/portefeuille/risque';
import { pourcent } from '@/portefeuille/risque';

/**
 * La balance agee en une barre : chaque tranche a sa largeur, part de l'encours. Une tranche
 * non vide mais minuscule garde 3 points de large : un credit en retard ne doit pas
 * disparaitre de la barre parce que son montant est petit.
 */
export function BarreBalance({ risque, hauteur = 12 }: { risque: Risque; hauteur?: number }) {
  const total = risque.encours;
  const description = risque.tranches
    .filter((t) => t.nombre > 0)
    .map((t) => `${t.libelle} ${pourcent(t.taux)}`)
    .join(', ');
  return (
    <View accessible accessibilityRole="image"
          accessibilityLabel={`Balance agee : ${description || 'aucun credit'}`}
          style={{ flexDirection: 'row', height: hauteur, borderRadius: hauteur / 2,
                   overflow: 'hidden', backgroundColor: '#EEF1EC' }}>
      {total > 0
        ? risque.tranches.filter((t) => t.nombre > 0).map((t) => (
            <View key={t.cle} style={{ flexGrow: t.encours, flexBasis: 0, minWidth: 3,
                                       backgroundColor: t.teinte }} />
          ))
        : null}
    </View>
  );
}
