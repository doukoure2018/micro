import { journal } from '@/journal';

/**
 * Les liens qui rouvrent l'application, avant que le routeur ne les prenne pour un ecran.
 *
 * <p>Sur Android, le retour du serveur d'autorisation
 * ({@code com.digiservices.digicrg:///oauth2redirect?code=…}) rouvre l'application. Le routeur
 * cherchait alors un ecran « oauth2redirect » et affichait « Unmatched Route » par-dessus la
 * connexion (essai sur telephone du 14/12/2026). Ce lien n'est pas une page : la session
 * d'autorisation l'ecoute de son cote et en lit le code. Le routeur, lui, ne doit pas bouger.</p>
 *
 * <p>Retourner une chaine vide ne declenche aucune navigation. Au demarrage a froid (l'application
 * avait ete fermee pendant la saisie du mot de passe), on ouvre l'accueil : l'ossature place
 * ensuite l'agent sur la connexion ou le code PIN selon sa session.</p>
 */
export function redirectSystemPath({ path, initial }: { path: string; initial: boolean }): string {
  if (path.includes('oauth2redirect')) {
    // initial = true : l'application avait ete fermee pendant la saisie du mot de passe ; la
    // demande de connexion en cours est alors perdue et l'agent revient sur la connexion.
    journal('lien', initial
      ? 'retour de connexion sur une application REDEMARREE : la demande en cours est perdue'
      : 'retour de connexion, application restee ouverte', path);
    return initial ? '/' : '';
  }
  journal('lien', `lien vers un ecran (initial=${initial})`, path);
  return path;
}
