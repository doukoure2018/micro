import { effacerSession } from '@/auth/session';
import { changerEtatSession } from '@/auth/etat';
import { oublierPin } from '@/auth/pin';
import { estOuverte, fermer } from '@/db/base';
import { compterReclamationsEnAttente } from '@/db/visites';
import { compterAgriEnAttente } from '@/db/agri';
import { etatDeLaFile } from '@/sync/moteur';
import { jetonDeLAppareil, memoriserLeJetonDeLAppareil } from '@/sync/appareil';
import { retirerLAppareil } from '@/sync/notifications';
import { retirerTacheDeFond } from '@/sync/tacheDeFond';

/**
 * La deconnexion : ce telephone redevient celui de personne, pour qu'un autre compte s'y
 * connecte.
 *
 * <p>L'ordre compte. L'appareil se retire du serveur TANT QUE le jeton existe — sinon les
 * notifications de l'agent qui part arriveraient a celui qui le remplace. Puis la tache de
 * fond, la base, le code PIN et enfin la session.</p>
 *
 * <p>La base n'est PAS effacee : elle est propre a chaque agent, chiffree, et ses saisies non
 * transmises partiront quand il se reconnectera ici. Effacer serait perdre une visite faite
 * en brousse parce que quelqu'un a prete son telephone.</p>
 *
 * <p>Rien ici ne doit empecher de sortir : chaque etape qui depend du reseau echoue en
 * silence, et la session locale est effacee dans tous les cas.</p>
 */
export async function deconnecter(): Promise<void> {
  try {
    await retirerLAppareil(jetonDeLAppareil());
  } catch {
    // Hors connexion : le serveur eteindra ce jeton au premier envoi refuse.
  }
  memoriserLeJetonDeLAppareil(null);
  await retirerTacheDeFond();
  try {
    await fermer();
  } catch {
    // Une base deja fermee ne retient personne.
  }
  await oublierPin();
  await effacerSession();
  changerEtatSession({ connecte: false, deverrouille: false });
}

/** Ce qui n'est pas encore parti vers le serveur, pour le dire avant de laisser sortir. */
export async function saisiesNonTransmises(): Promise<number> {
  if (!estOuverte()) return 0;
  try {
    const { compte } = await etatDeLaFile();
    return compte.EN_ATTENTE + compte.ENVOI
      + (await compterAgriEnAttente()) + (await compterReclamationsEnAttente());
  } catch {
    return 0;
  }
}
