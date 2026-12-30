import { useState } from 'react';
import {
  ActivityIndicator, Modal, Pressable, ScrollView, StyleSheet, Text, View,
} from 'react-native';
import { useRouter } from 'expo-router';
import { Ionicons } from '@expo/vector-icons';
import { useSafeAreaInsets } from 'react-native-safe-area-context';
import { compterReclamationsEnAttente, dossiersLocaux, portefeuilleLocal } from '@/db/visites';
import { compterAgriEnAttente } from '@/db/agri';
import { compterNonLues } from '@/db/notifications';
import { FONCTIONS } from '@/config';
import { estOuverte } from '@/db/base';
import { etatDeLaFile } from '@/sync/moteur';
import { estAgricole } from '@/portefeuille/produits';
import { useDeconnexion } from '@/ui/BoutonDeconnexion';
import { CIBLE_MIN, couleurs, espaces, texte } from '@/ui/theme';

type Chemin = '/portefeuille' | '/dossiers' | '/risque' | '/reclamations' | '/synchronisation'
  | '/notifications' | '/agri' | '/simulateur';

type Entree = {
  chemin: Chemin;
  icone: React.ComponentProps<typeof Ionicons>['name'];
  libelle: string;
  compte: number;
  teinte: string;
};

/**
 * Le menu de l'accueil, ouvert par le bouton en haut a gauche : les ecrans de l'agent, et la
 * deconnexion tout en bas, a part, pour qu'on ne la touche pas en cherchant autre chose.
 *
 * <p>Les chiffres (dossiers a reprendre, saisies en attente, notifications non lues) sont relus
 * a chaque ouverture, dans la copie locale : le menu s'ouvre sans reseau.</p>
 */
export function MenuPrincipal() {
  const router = useRouter();
  const marges = useSafeAreaInsets();
  const { enCours, demander } = useDeconnexion();
  const [ouvert, setOuvert] = useState(false);
  const [entrees, setEntrees] = useState<Entree[]>(construire({}));

  async function ouvrir() {
    setOuvert(true);
    if (!estOuverte()) return;
    try {
      const [dossiers, reclamations, file, notifications, credits, agri] = await Promise.all([
        dossiersLocaux(false), compterReclamationsEnAttente(), etatDeLaFile(),
        compterNonLues(), portefeuilleLocal(), compterAgriEnAttente(),
      ]);
      setEntrees(construire({
        retards: credits.filter((c) => !c.horsCreditsVivants && (c.joursRetard ?? 0) > 0).length,
        dossiers: dossiers.filter((d) => d.attendLAgent).length,
        reclamations,
        file: file.compte.EN_ATTENTE + file.compte.ENVOI,
        notifications,
        // La collecte agricole n'est proposee qu'a l'agent qui porte des credits agricoles.
        agri: credits.some((c) => !c.horsCreditsVivants && estAgricole(c.produit)) || agri > 0
          ? agri : null,
      }));
    } catch {
      // Les chiffres sont un confort : le menu reste utilisable sans eux.
    }
  }

  function aller(chemin: Chemin) {
    setOuvert(false);
    router.push(chemin);
  }

  return (
    <>
      <Pressable accessibilityRole="button" accessibilityLabel="Ouvrir le menu"
                 onPress={() => void ouvrir()} hitSlop={8}
                 style={({ pressed }) => [s.declencheur, pressed && s.appuye]}>
        <Ionicons name="menu" size={26} color="#FFFFFF" />
      </Pressable>

      <Modal visible={ouvert} transparent animationType="fade"
             onRequestClose={() => setOuvert(false)}>
        <View style={s.fond}>
          <View style={[s.panneau, { paddingTop: marges.top + espaces.m, paddingBottom: marges.bottom + espaces.m }]}>
            <View style={s.tete}>
              <Text style={s.titre}>Menu</Text>
              <Pressable accessibilityRole="button" accessibilityLabel="Fermer le menu"
                         onPress={() => setOuvert(false)} hitSlop={8} style={s.fermer}>
                <Ionicons name="close" size={26} color={couleurs.texte} />
              </Pressable>
            </View>

            <ScrollView contentContainerStyle={{ gap: 2 }}>
              {entrees.map((e) => (
                <Pressable key={e.chemin} accessibilityRole="button"
                           accessibilityLabel={e.compte > 0 ? `${e.libelle}, ${e.compte}` : e.libelle}
                           onPress={() => aller(e.chemin)}
                           style={({ pressed }) => [s.entree, pressed && s.entreeAppuyee]}>
                  <View style={[s.icone, { backgroundColor: `${e.teinte}1A` }]}>
                    <Ionicons name={e.icone} size={22} color={e.teinte} />
                  </View>
                  <Text style={s.libelle}>{e.libelle}</Text>
                  {e.compte > 0 ? (
                    <View style={[s.badge, { backgroundColor: e.teinte }]}>
                      <Text style={s.badgeTexte}>{e.compte > 99 ? '99+' : e.compte}</Text>
                    </View>
                  ) : null}
                  <Ionicons name="chevron-forward" size={18} color={couleurs.texteSecondaire} />
                </Pressable>
              ))}
            </ScrollView>

            {/* Tout en bas, separee du reste : on ne se deconnecte pas par megarde. */}
            <Pressable accessibilityRole="button" accessibilityLabel="Se deconnecter"
                       disabled={enCours}
                       onPress={() => { setOuvert(false); void demander(); }}
                       style={({ pressed }) => [s.deconnexion, pressed && s.entreeAppuyee]}>
              {enCours
                ? <ActivityIndicator color={couleurs.rouge} />
                : <Ionicons name="log-out-outline" size={22} color={couleurs.rouge} />}
              <Text style={s.deconnexionTexte}>Se deconnecter</Text>
            </Pressable>
          </View>
          {/* Toucher a cote du panneau le ferme. */}
          <Pressable style={{ flex: 1 }} accessibilityLabel="Fermer le menu"
                     onPress={() => setOuvert(false)} />
        </View>
      </Modal>
    </>
  );
}

function construire(c: {
  retards?: number; dossiers?: number; reclamations?: number; file?: number;
  notifications?: number; agri?: number | null;
}): Entree[] {
  const liste: Entree[] = [
    { chemin: '/portefeuille', icone: 'wallet-outline', libelle: 'Mon portefeuille',
      compte: c.retards ?? 0, teinte: couleurs.vert },
    { chemin: '/dossiers', icone: 'folder-open-outline', libelle: 'Mes dossiers de credit',
      compte: c.dossiers ?? 0, teinte: couleurs.bleu },
    { chemin: '/risque', icone: 'pie-chart-outline', libelle: 'Mon risque',
      compte: 0, teinte: couleurs.rouge },
    { chemin: '/reclamations', icone: 'megaphone-outline', libelle: 'Signaler',
      compte: c.reclamations ?? 0, teinte: couleurs.ambre },
    { chemin: '/synchronisation', icone: 'cloud-upload-outline', libelle: 'Synchroniser',
      compte: c.file ?? 0, teinte: '#2A4F9E' },
    { chemin: '/notifications', icone: 'notifications-outline', libelle: 'Notifications',
      compte: c.notifications ?? 0, teinte: couleurs.vertFonce },
  ];
  // Sursis en production (30/12/2026) : l'entree n'existe que la ou la fonction est ouverte.
  // Le simulateur se calcule en ligne : il n'a pas de compteur, et dit lui-meme « pas de reseau ».
  if (FONCTIONS.simulateurCredit) {
    liste.splice(3, 0, { chemin: '/simulateur', icone: 'calculator-outline',
      libelle: 'Simulateur de credit', compte: 0, teinte: couleurs.vertFonce });
  }
  if (c.agri !== undefined && c.agri !== null) {
    liste.splice(3, 0, { chemin: '/agri', icone: 'leaf-outline', libelle: 'Collecte agricole',
      compte: c.agri, teinte: '#4F7F2A' });
  }
  return liste;
}

const s = StyleSheet.create({
  declencheur: {
    minWidth: CIBLE_MIN, minHeight: CIBLE_MIN, alignItems: 'center', justifyContent: 'center',
  },
  appuye: { opacity: 0.6 },
  fond: { flex: 1, flexDirection: 'row', backgroundColor: 'rgba(0,0,0,0.35)' },
  panneau: {
    width: '80%', maxWidth: 360, backgroundColor: couleurs.surface,
    paddingHorizontal: espaces.l, gap: espaces.m,
  },
  tete: { flexDirection: 'row', alignItems: 'center', justifyContent: 'space-between' },
  titre: { fontSize: texte.titre - 4, fontWeight: '700', color: couleurs.texte },
  fermer: { minWidth: CIBLE_MIN, minHeight: CIBLE_MIN, alignItems: 'center', justifyContent: 'center' },
  entree: {
    flexDirection: 'row', alignItems: 'center', gap: espaces.m, minHeight: 56,
    paddingHorizontal: espaces.s, borderRadius: 12,
  },
  entreeAppuyee: { backgroundColor: couleurs.fond },
  icone: { width: 40, height: 40, borderRadius: 20, alignItems: 'center', justifyContent: 'center' },
  libelle: { flex: 1, fontSize: texte.corps, fontWeight: '600', color: couleurs.texte },
  badge: {
    minWidth: 24, height: 22, borderRadius: 11, paddingHorizontal: 6,
    alignItems: 'center', justifyContent: 'center',
  },
  badgeTexte: { color: '#FFFFFF', fontSize: 12, fontWeight: '700' },
  deconnexion: {
    flexDirection: 'row', alignItems: 'center', gap: espaces.m, minHeight: 56,
    paddingHorizontal: espaces.s, borderRadius: 12,
    borderTopWidth: 1, borderTopColor: couleurs.bord, marginTop: 'auto',
  },
  deconnexionTexte: { fontSize: texte.corps, fontWeight: '600', color: couleurs.rouge },
});
