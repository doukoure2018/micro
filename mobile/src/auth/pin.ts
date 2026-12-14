import * as SecureStore from 'expo-secure-store';
import * as Crypto from 'expo-crypto';

/**
 * Le code PIN de l'agent : quatre chiffres choisis apres la premiere connexion, redemandes a
 * chaque ouverture de l'application.
 *
 * <p>Le code ne quitte jamais le telephone et le serveur ne le connait pas : il ouvre
 * l'application, pas le compte. La session, elle, reste celle du serveur d'autorisation — un
 * compte bloque coupe l'application meme si le code est bon.</p>
 *
 * <p>Seule une empreinte salee est gardee, dans le trousseau du systeme. Quatre chiffres ne
 * resistent a aucune recherche exhaustive : ce qui protege le code, c'est le trousseau et le
 * nombre d'essais, pas l'empreinte. D'ou la limite — au cinquieme code faux, le code est
 * oublie et l'agent repasse par son mot de passe.</p>
 */

const CLE_PIN = 'digicrg.pin';
const CLE_ESSAIS = 'digicrg.pin-essais';

export const LONGUEUR_PIN = 4;
export const ESSAIS_MAX = 5;

type PinGarde = { sel: string; empreinte: string; userId: number };

async function empreinteDe(sel: string, pin: string): Promise<string> {
  return Crypto.digestStringAsync(Crypto.CryptoDigestAlgorithm.SHA256, `${sel}:${pin}`);
}

async function lire(): Promise<PinGarde | null> {
  const brut = await SecureStore.getItemAsync(CLE_PIN);
  return brut ? (JSON.parse(brut) as PinGarde) : null;
}

/** Vrai si CET agent a deja choisi son code sur ce telephone. */
export async function pinDefini(userId: number): Promise<boolean> {
  const garde = await lire();
  return garde !== null && garde.userId === userId;
}

export async function definirPin(userId: number, pin: string): Promise<void> {
  const octets = await Crypto.getRandomBytesAsync(16);
  const sel = Array.from(octets, (o) => o.toString(16).padStart(2, '0')).join('');
  const garde: PinGarde = { sel, empreinte: await empreinteDe(sel, pin), userId };
  await SecureStore.setItemAsync(CLE_PIN, JSON.stringify(garde), {
    keychainAccessible: SecureStore.WHEN_UNLOCKED_THIS_DEVICE_ONLY,
  });
  await SecureStore.deleteItemAsync(CLE_ESSAIS);
}

export type Verification =
  | { ok: true }
  | { ok: false; essaisRestants: number };

/**
 * Compare le code saisi. Le compteur d'essais est ecrit AVANT la comparaison et vit dans le
 * trousseau : fermer l'application entre deux essais ne le remet pas a zero.
 */
export async function verifierPin(pin: string): Promise<Verification> {
  const garde = await lire();
  if (!garde) {
    return { ok: false, essaisRestants: 0 };
  }
  const dejaFaits = Number((await SecureStore.getItemAsync(CLE_ESSAIS)) ?? '0') || 0;
  if (dejaFaits >= ESSAIS_MAX) {
    return { ok: false, essaisRestants: 0 };
  }
  await SecureStore.setItemAsync(CLE_ESSAIS, String(dejaFaits + 1));
  if ((await empreinteDe(garde.sel, pin)) === garde.empreinte) {
    await SecureStore.deleteItemAsync(CLE_ESSAIS);
    return { ok: true };
  }
  return { ok: false, essaisRestants: ESSAIS_MAX - dejaFaits - 1 };
}

export async function oublierPin(): Promise<void> {
  await SecureStore.deleteItemAsync(CLE_PIN);
  await SecureStore.deleteItemAsync(CLE_ESSAIS);
}
