/**
 * Le journal de developpement : chaque etape (ecran ouvert, connexion, retour du navigateur,
 * appel au serveur) s'ecrit dans le terminal de Metro, horodatee a la milliseconde.
 *
 * <p>Il ne parle qu'en developpement (`__DEV__`) : une construction de production reste muette.
 * Il n'ecrit jamais un secret : le code d'autorisation, l'etat et les jetons sont masques
 * avant d'etre ecrits, meme en developpement.</p>
 */

const SECRETS = /([?&#](?:code|state|access_token|refresh_token|id_token|code_verifier)=)[^&#\s]+/g;

/** Masque ce qui ne doit jamais apparaitre dans un journal (code, etat, jetons). */
export function masquer(texte: string): string {
  return texte.replace(SECRETS, '$1…');
}

function heure(): string {
  const d = new Date();
  const p = (n: number, l = 2) => String(n).padStart(l, '0');
  return `${p(d.getHours())}:${p(d.getMinutes())}:${p(d.getSeconds())}.${p(d.getMilliseconds(), 3)}`;
}

function formater(details: unknown): string {
  if (details === undefined) return '';
  if (typeof details === 'string') return ` ${masquer(details)}`;
  if (details instanceof Error) return ` ${details.name}: ${masquer(details.message)}`;
  try {
    return ` ${masquer(JSON.stringify(details))}`;
  } catch {
    return ` ${String(details)}`;
  }
}

/** Une ligne de journal : `[digi 19:25:53.301] [connexion] retour du navigateur {…}`. */
export function journal(domaine: string, message: string, details?: unknown): void {
  if (!__DEV__) return;
  console.log(`[digi ${heure()}] [${domaine}] ${message}${formater(details)}`);
}

/** Meme chose pour une anomalie : sort en jaune dans Metro. */
export function journalErreur(domaine: string, message: string, details?: unknown): void {
  if (!__DEV__) return;
  console.warn(`[digi ${heure()}] [${domaine}] ${message}${formater(details)}`);
}
