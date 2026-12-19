import { useCallback, useState } from 'react';
import { Pressable, StyleSheet, Text, View } from 'react-native';
import { useFocusEffect, useRouter } from 'expo-router';
import { Ionicons } from '@expo/vector-icons';
import { compterNonLues } from '@/db/notifications';
import { CIBLE_MIN, couleurs } from '@/ui/theme';

/**
 * La cloche, en haut a droite de la barre de l'accueil (a la place de la deconnexion, passee
 * dans le menu). Le chiffre rouge dit combien de notifications attendent d'etre lues ; il se
 * relit a chaque retour sur l'accueil.
 */
export function BoutonNotifications() {
  const router = useRouter();
  const [nonLues, setNonLues] = useState(0);

  useFocusEffect(useCallback(() => {
    void compterNonLues().then(setNonLues).catch(() => setNonLues(0));
  }, []));

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={nonLues > 0 ? `Notifications, ${nonLues} non lues` : 'Notifications'}
      onPress={() => router.push('/notifications')}
      hitSlop={8}
      style={({ pressed }) => [s.bouton, pressed && s.appuye]}
    >
      <View>
        <Ionicons name="notifications-outline" size={24} color="#FFFFFF" />
        {nonLues > 0 ? (
          <View style={s.badge}>
            <Text style={s.badgeTexte}>{nonLues > 99 ? '99+' : nonLues}</Text>
          </View>
        ) : null}
      </View>
    </Pressable>
  );
}

const s = StyleSheet.create({
  bouton: {
    minWidth: CIBLE_MIN, minHeight: CIBLE_MIN, alignItems: 'center', justifyContent: 'center',
  },
  appuye: { opacity: 0.6 },
  badge: {
    position: 'absolute', top: -6, right: -10, minWidth: 18, height: 18, borderRadius: 9,
    paddingHorizontal: 4, alignItems: 'center', justifyContent: 'center',
    backgroundColor: couleurs.rouge, borderWidth: 2, borderColor: couleurs.vert,
  },
  badgeTexte: { color: '#FFFFFF', fontSize: 10, fontWeight: '700' },
});
