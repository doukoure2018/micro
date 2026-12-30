/**
 * De quel ecran parle une notification.
 *
 * <p>Le serveur ne connait pas les chemins de l'application : il nomme un ecran
 * (« portefeuille », « synchronisation »), et la correspondance est tenue ici. Un nom inconnu
 * ne mene nulle part, sans erreur : une notification plus recente que la version installee
 * doit rester lisible, pas faire planter l'ouverture.</p>
 */
const ECRANS: Record<string, string> = {
  accueil: '/',
  portefeuille: '/portefeuille',
  // Les promesses a verifier se lisent dans le portefeuille : il n'y a pas d'ecran dedie.
  recouvrement: '/portefeuille',
  synchronisation: '/synchronisation',
  reclamations: '/reclamations',
  dossiers: '/dossiers',
  equipe: '/equipe',
  agri: '/agri',
  simulateur: '/simulateur',
  notifications: '/notifications',
  // L'annonce d'une nouvelle version : l'accueil, ou le bandeau de mise a jour attend.
  application: '/',
};

export function cheminDeLEcran(
  ecran: string | null | undefined,
  parametres?: Record<string, unknown> | null,
): string | null {
  if (!ecran) return null;
  // La fiche d'un credit (rappel d'une promesse) : le credit voyage dans les parametres,
  // sous la forme « 952-546090 ». Une cle mal formee ne mene nulle part.
  if (ecran === 'credit') {
    const cle = parametres?.cle;
    return typeof cle === 'string' && /^\d+-\d+$/.test(cle) ? `/credit/${cle}` : null;
  }
  return ECRANS[ecran] ?? null;
}
