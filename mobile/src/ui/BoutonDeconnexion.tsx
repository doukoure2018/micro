import { useState } from 'react';
import { ActivityIndicator, Alert, Pressable, StyleSheet, Text } from 'react-native';
import { Ionicons } from '@expo/vector-icons';
import { deconnecter, saisiesNonTransmises } from '@/auth/deconnexion';
import { CIBLE_MIN } from '@/ui/theme';

/**
 * Le bouton de deconnexion, en haut a droite de la barre de l'ecran d'ouverture.
 *
 * <p>Une icone seule, blanche, sans libelle ni fond : iOS enferme deja tout bouton de barre
 * dans sa propre pastille translucide, et un libelle ajoute dedans donnait un bouton pale et
 * a l'etroit (capture du 14/12). L'icone seule est la forme que le systeme attend la ; le mot
 * est dans la confirmation, et pour les lecteurs d'ecran.</p>
 *
 */
/**
 * La demande de deconnexion, partagee par le bouton de barre (ecran equipe) et le menu de
 * l'accueil : meme confirmation, meme avertissement sur les saisies non transmises.
 */
export function useDeconnexion(): { enCours: boolean; demander: () => Promise<void> } {
  const [enCours, setEnCours] = useState(false);

  async function demander() {
    const enAttente = await saisiesNonTransmises();
    const message = enAttente > 0
      ? `${enAttente} saisie(s) ne sont pas encore transmises. Elles restent sur ce telephone et partiront quand vous vous reconnecterez avec ce compte. Synchronisez d'abord si vous avez du reseau.`
      : 'Pour revenir, il faudra votre adresse et votre mot de passe, avec du reseau, puis choisir un nouveau code PIN.';
    Alert.alert('Se deconnecter ?', message, [
      { text: 'Annuler', style: 'cancel' },
      {
        text: 'Se deconnecter',
        style: 'destructive',
        onPress: async () => {
          setEnCours(true);
          try {
            await deconnecter();
          } finally {
            setEnCours(false);
          }
        },
      },
    ]);
  }

  return { enCours, demander };
}

export function BoutonDeconnexion() {
  const { enCours, demander } = useDeconnexion();

  return (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel="Se deconnecter"
      disabled={enCours}
      onPress={demander}
      hitSlop={8}
      style={({ pressed }) => [s.bouton, pressed && s.appuye]}
    >
      {enCours
        ? <ActivityIndicator color="#FFFFFF" />
        : <Ionicons name="log-out-outline" size={24} color="#FFFFFF" />}
    </Pressable>
  );
}

const s = StyleSheet.create({
  bouton: {
    minWidth: CIBLE_MIN, minHeight: CIBLE_MIN, alignItems: 'center', justifyContent: 'center',
  },
  appuye: { opacity: 0.6 },
});
