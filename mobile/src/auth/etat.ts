import { useSyncExternalStore } from 'react';

/**
 * Ou en est l'agent, pour toute l'application : connecte (un profil est garde sur ce
 * telephone) et deverrouille (le code PIN vient d'etre saisi, ou defini).
 *
 * <p>Cet etat vit hors de l'ossature parce que deux ecrans le changent — la connexion et le
 * code PIN — et que l'ossature doit le suivre pour placer l'agent. Garde dans l'ossature seule,
 * il restait a « non connecte » apres une connexion reussie.</p>
 *
 * <p>Il ne survit pas a la fermeture de l'application, et c'est voulu : a chaque ouverture, le
 * code PIN est redemande.</p>
 */
export type EtatSession = { connecte: boolean; deverrouille: boolean };

let etat: EtatSession = { connecte: false, deverrouille: false };
const abonnes = new Set<() => void>();

export function changerEtatSession(changement: Partial<EtatSession>): void {
  etat = { ...etat, ...changement };
  abonnes.forEach((prevenir) => prevenir());
}

export function useEtatSession(): EtatSession {
  return useSyncExternalStore(
    (prevenir) => {
      abonnes.add(prevenir);
      return () => abonnes.delete(prevenir);
    },
    () => etat,
  );
}
