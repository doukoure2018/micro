import { useEffect, useRef, useState } from 'react';
import { AppState, Platform } from 'react-native';
import * as Application from 'expo-application';
import Constants from 'expo-constants';
import * as Updates from 'expo-updates';
import { api } from '@/api/client';
import { jetonValide } from '@/auth/session';
import { config } from '@/config';
import { journal } from '@/journal';

/**
 * L'application sait-elle qu'une version plus recente existe ?
 *
 * <p>Elle le demande au serveur a l'ouverture et a chaque retour au premier plan, et compare
 * le code de la version EN LIGNE au sien. Le sien est lu dans le paquet installe
 * (versionCode Android), pas dans la configuration embarquee : c'est le seul nombre qui dit
 * avec certitude ce qui tourne sur ce telephone.</p>
 *
 * <p><b>Sans reseau, l'application ne demande rien et ne bloque rien.</b> Elle est faite pour
 * la brousse : un agent hors connexion garde son portefeuille et ses saisies, quelle que soit
 * sa version. Le blocage ne tombe que lorsque le serveur a repondu, c'est-a-dire au moment ou
 * le telephone peut aussi telecharger la mise a jour.</p>
 */

export type EtatDeVersion =
  | { readonly etat: 'A_JOUR' }
  | { readonly etat: 'DISPONIBLE' | 'OBLIGATOIRE'; readonly versionNom: string; readonly notes: string | null };

type VersionPublique = {
  readonly disponible: boolean;
  readonly version?: {
    readonly versionNom: string;
    readonly versionCode: number;
    readonly notes: string | null;
    readonly codeMinimum: number | null;
  };
};

/** La page de telechargement : la meme que celle du QR code, avec sa notice d'installation. */
export const PAGE_DE_TELECHARGEMENT = `${config.base}/application-mobile`;

/** Entre deux questions au serveur : un retour au premier plan toutes les dix secondes n'en merite pas une. */
const INTERVALLE_MS = 10 * 60 * 1000;

/**
 * Le code de la version installee, ou null si on ne peut pas s'y fier : sur iPhone (pas d'APK
 * a telecharger) et dans Expo Go, dont le paquet n'est pas le notre.
 */
export function codeInstalle(): number | null {
  if (Platform.OS !== 'android') return null;
  if (Application.applicationId !== 'com.digiservices.digicrg') return null;
  const code = Number.parseInt(Application.nativeBuildVersion ?? '', 10);
  return Number.isFinite(code) ? code : null;
}

export function comparer(installe: number, reponse: VersionPublique | undefined): EtatDeVersion {
  const v = reponse?.disponible ? reponse.version : undefined;
  if (!v || installe >= v.versionCode) return { etat: 'A_JOUR' };
  const obligatoire = v.codeMinimum != null && installe < v.codeMinimum;
  return { etat: obligatoire ? 'OBLIGATOIRE' : 'DISPONIBLE', versionNom: v.versionNom, notes: v.notes };
}

async function demander(): Promise<EtatDeVersion | null> {
  const installe = codeInstalle();
  if (installe === null) return null;
  try {
    // Sans jeton : la question se pose aussi avant la connexion.
    const reponse = await api.get<VersionPublique>('/ecredit/public/application-mobile', null);
    const etat = comparer(installe, reponse);
    journal('version', `installee ${installe} : ${etat.etat}`);
    return etat;
  } catch {
    // Pas de reseau, serveur muet : on ne sait pas, donc on ne change rien.
    return null;
  }
}

/**
 * Dit au serveur ce qui est installe ici. C'est ce qui nourrit le suivi du parc, et cela ne
 * depend pas des notifications : un agent qui les refuse a tout de meme une version.
 */
export async function declarerLInstallation(): Promise<void> {
  const installe = codeInstalle();
  if (installe === null) return;
  try {
    const jeton = await jetonValide();
    if (!jeton) return;
    await api.post('/ecredit/mobile/installation', jeton, {
      versionNom: Application.nativeApplicationVersion ?? '',
      versionCode: installe,
      plateforme: 'ANDROID',
      modele: Constants.deviceName ?? '',
      // La date du code JavaScript qui tourne : celle de l'APK, ou celle de la derniere mise
      // a jour a chaud appliquee. Deux telephones de meme version peuvent en differer.
      contenuAt: Updates.createdAt ? Updates.createdAt.toISOString() : null,
    });
  } catch {
    // Jamais bloquant : la declaration repartira a la prochaine ouverture.
  }
}

/**
 * Les mises a jour a chaud : le code JavaScript seul, sans nouvel APK.
 *
 * <p>Au demarrage a froid, le systeme cherche deja un lot plus recent et le telecharge en
 * arriere-plan. Mais un agent laisse son application ouverte des jours : on repose donc la
 * question au retour au premier plan. Le lot telecharge n'est PAS applique sur-le-champ —
 * recharger l'application au milieu d'une visite ferait perdre l'ecran en cours. Il prend
 * effet a la prochaine ouverture, sans rien demander a l'agent.</p>
 */
async function chercherUnLot(): Promise<void> {
  if (!Updates.isEnabled) return;
  try {
    const { isAvailable } = await Updates.checkForUpdateAsync();
    if (isAvailable) {
      await Updates.fetchUpdateAsync();
      journal('version', 'mise a jour a chaud telechargee, appliquee a la prochaine ouverture');
    }
  } catch {
    // Pas de reseau, serveur de mises a jour muet : la prochaine occasion reessaiera.
  }
}

/**
 * L'etat de version, tenu a jour pour l'ossature. `connecte` declenche la declaration de
 * l'installation : une fois par lancement, des qu'un jeton existe.
 */
export function useControleDeVersion(connecte: boolean): EtatDeVersion {
  const [etat, setEtat] = useState<EtatDeVersion>({ etat: 'A_JOUR' });
  const derniere = useRef(0);
  const declaree = useRef(false);

  useEffect(() => {
    const verifier = () => {
      if (Date.now() - derniere.current < INTERVALLE_MS) return;
      derniere.current = Date.now();
      void chercherUnLot();
      void demander().then((reponse) => {
        if (reponse) setEtat(reponse);
        // Sans reponse, la prochaine occasion repose la question sans attendre dix minutes.
        else derniere.current = 0;
      });
    };
    verifier();
    const abonnement = AppState.addEventListener('change', (app) => {
      if (app === 'active') verifier();
    });
    return () => abonnement.remove();
  }, []);

  useEffect(() => {
    if (!connecte || declaree.current) return;
    declaree.current = true;
    void declarerLInstallation();
  }, [connecte]);

  return etat;
}
