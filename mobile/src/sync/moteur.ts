import NetInfo from '@react-native-community/netinfo';
import { api, ErreurReseau, ErreurServeur } from '@/api/client';
import { jetonValide, lireJetons } from '@/auth/session';
import type {
  CreditPortefeuille, DossierVue, EntreeReferentiel, Indicateurs, JournalNotifications, LotTraite,
} from '@/api/types';
import {
  aTransmettre, appliquerSort, appliquerSortReclamation, compterParEtat, majReferentiels,
  marquerEnvoi, marquerPhoto, photosATransmettre, purger, reclamationsATransmettre,
  remplacerDossiers, remplacerPortefeuille, rendreALaFile,
} from '@/db/visites';
import { ajouterPhotoAuFormulaire } from '@/sync/fichier';
import { jetonDeLAppareil } from '@/sync/appareil';
import {
  appliquerSortAgri, parcellesATransmettre, recoltesATransmettre, visitesAgriATransmettre,
} from '@/db/agri';
import {
  lecturesARemonter, lecturesRemontees, remplacerNotifications,
} from '@/db/notifications';
import { CLES, ecrireEtat, lireEtat } from '@/db/base';
import { rangerIndicateurs } from '@/portefeuille/risque';

/**
 * Le moteur de synchronisation : il vide la file, puis rafraichit la copie locale.
 *
 * <p>Deux principes, et tout le reste en decoule.</p>
 *
 * <p><b>On envoie avant de recevoir.</b> Le travail de l'agent part en premier ; si la
 * connexion casse en route, c'est la mise a jour du portefeuille qui attend, jamais une
 * visite.</p>
 *
 * <p><b>Un echec ne perd rien.</b> Une saisie partie mais sans reponse revient dans la file
 * et repart au prochain essai : le serveur la reconnaitra a son identifiant et repondra
 * « doublon » plutot que de l'ecrire deux fois.</p>
 */

export type ResultatSync = {
  transmises: number;
  refusees: number;
  doublons: number;
  photos: number;
  reclamations: number;
  agri: number;
  creditsRecus: number;
  horsConnexion: boolean;
  erreur: string | null;
};

let enCours = false;
let dernierEssai = 0;

/**
 * Intervalle minimal entre deux synchronisations AUTOMATIQUES.
 *
 * <p>Trois declencheurs mènent ici — le reveil du systeme, le retour du reseau, l'ouverture de
 * l'application — et ils se suivent de pres : au premier essai sur un telephone, le serveur a
 * recu dix demandes de portefeuille en deux minutes. Chacune interroge SAF. Sur un forfait de
 * terrain, c'est de la donnee payee pour rien.</p>
 *
 * <p>Le bouton « Synchroniser maintenant » n'est pas concerne : quand l'agent demande, on y va.</p>
 */
const INTERVALLE_MIN_MS = 120_000;

export async function synchroniser(options: { force?: boolean } = {}): Promise<ResultatSync> {
  const vide: ResultatSync = {
    transmises: 0, refusees: 0, doublons: 0, photos: 0, reclamations: 0, agri: 0,
    creditsRecus: 0, horsConnexion: false, erreur: null,
  };
  if (enCours) {
    return vide;
  }
  if (!options.force && Date.now() - dernierEssai < INTERVALLE_MIN_MS) {
    return vide;
  }
  dernierEssai = Date.now();
  const reseau = await NetInfo.fetch();
  if (!reseau.isConnected) {
    return { ...vide, horsConnexion: true };
  }
  const jeton = await jetonValide();
  if (!jeton) {
    // Pas de jeton utilisable. Si la session est toujours la, c'est que le renouvellement n'a
    // pas pu joindre le serveur : une panne de reseau, pas une session finie.
    return (await lireJetons())
      ? { ...vide, horsConnexion: true }
      : { ...vide, erreur: SESSION_EXPIREE };
  }

  enCours = true;
  try {
    return await passer(jeton, options, vide);
  } catch (e) {
    if (e instanceof ErreurReseau) {
      return { ...vide, horsConnexion: true };
    }
    // Le serveur refuse le jeton alors que le telephone le croyait bon (horloge deréglee,
    // jeton revoque) : on le renouvelle et on recommence UNE fois. Si le renouvellement est
    // refuse lui aussi, la session est finie et l'agent est ramene a la connexion.
    if (e instanceof ErreurServeur && e.jetonPerime) {
      const frais = await jetonValide({ forcer: true });
      if (!frais) {
        return { ...vide, erreur: SESSION_EXPIREE };
      }
      try {
        return await passer(frais, options, vide);
      } catch (e2) {
        if (e2 instanceof ErreurReseau) {
          return { ...vide, horsConnexion: true };
        }
        return { ...vide, erreur: e2 instanceof ErreurServeur && e2.jetonPerime
          ? SESSION_EXPIREE : e2 instanceof Error ? e2.message : 'Erreur inconnue' };
      }
    }
    return { ...vide, erreur: e instanceof Error ? e.message : 'Erreur inconnue' };
  } finally {
    enCours = false;
  }
}

const SESSION_EXPIREE = 'Session expiree : reconnectez-vous avec votre mot de passe';

/** Une passe complete : envoyer, puis recevoir. Elle leve ses erreurs, l'appelant les trie. */
async function passer(jeton: string, options: { force?: boolean }, vide: ResultatSync):
    Promise<ResultatSync> {
  {
    // « L'agent a demande » ou « c'est parti tout seul » : le serveur n'annonce que le second,
    // car annoncer une transmission a quelqu'un qui regarde l'ecran est du bruit.
    const envoi = await envoyerLesSaisies(jeton, options.force ? 'ECRAN' : 'FOND');
    // Les photos suivent les saisies, jamais l'inverse : le serveur refuse une photo dont il
    // ne connait pas encore la visite.
    const photos = await envoyerLesPhotos(jeton);
    const reclamations = await envoyerLesReclamations(jeton);
    const agri = await envoyerLaCollecteAgricole(jeton);
    const recu = await rafraichirLaCopie(jeton);
    await purger();
    await ecrireEtat(CLES.derniereSyncReussie, new Date().toISOString());
    return {
      ...envoi, photos, reclamations, agri, creditsRecus: recu,
      horsConnexion: false, erreur: null,
    };
  }
}

async function envoyerLesSaisies(jeton: string, origine: 'FOND' | 'ECRAN') {
  let transmises = 0;
  let refusees = 0;
  let doublons = 0;

  // Par lots, tant qu'il en reste : une file de cent saisies part en cinq envois plutot
  // qu'en un seul que la moindre coupure ferait recommencer.
  for (;;) {
    const lot = await aTransmettre();
    if (lot.length === 0) {
      break;
    }
    const identifiants = lot.map((v) => v.identifiantClient);
    await marquerEnvoi(identifiants);
    try {
      const data = await api.post<{ lot: LotTraite }>(
        '/ecredit/mobile/sync', jeton,
        { jetonAppareil: jetonDeLAppareil(), origine, visites: lot });
      const sorts = data?.lot?.sorts ?? [];
      for (const s of sorts) {
        await appliquerSort(s.identifiantClient, s.sort, s.motif);
        if (s.sort === 'ACCEPTEE') transmises += 1;
        else if (s.sort === 'DOUBLON') doublons += 1;
        else refusees += 1;
      }
      // Le serveur n'a rien dit de certaines : elles retournent dans la file.
      const repondues = new Set(sorts.map((s) => s.identifiantClient));
      await rendreALaFile(identifiants.filter((i) => !repondues.has(i)));
      if (sorts.length === 0) {
        break;
      }
    } catch (e) {
      // Parti sans reponse : la saisie revient dans la file. Le serveur l'a peut-etre
      // ecrite ; au prochain essai il repondra « doublon », et rien ne sera ecrit deux fois.
      await rendreALaFile(identifiants);
      throw e;
    }
  }
  return { transmises, refusees, doublons };
}

/**
 * Les photos, une par une. Un fichier est lourd : groupees, la moindre coupure ferait tout
 * recommencer. Chacune porte son identifiant, donc un renvoi est repondu « doublon ».
 *
 * <p>Une photo refusee pour de bon est rangee REFUSEE et ne repart plus ; une photo dont la
 * visite n'est pas encore arrivee reste simplement en attente. Une coupure arrete l'envoi
 * sans rien perdre : le reste repartira.</p>
 */
async function envoyerLesPhotos(jeton: string): Promise<number> {
  let envoyees = 0;
  for (const photo of await photosATransmettre()) {
    const formulaire = new FormData();
    formulaire.append('identifiant', photo.identifiantClient);
    formulaire.append('visite', photo.visiteIdentifiant);
    if (photo.priseAt) {
      formulaire.append('priseAt', photo.priseAt);
    }
    ajouterPhotoAuFormulaire(formulaire, photo.chemin, photo.identifiantClient);
    try {
      const data = await api.envoiFichier<{ sort: { sort: string; motif: string | null } }>(
        '/ecredit/mobile/photos', jeton, formulaire);
      const sort = data?.sort?.sort;
      if (sort === 'ACCEPTEE' || sort === 'DOUBLON') {
        await marquerPhoto(photo.identifiantClient, 'TRANSMISE');
        envoyees += 1;
      } else if (data?.sort?.motif === 'Visite pas encore transmise') {
        // Refus temporaire : on la laisse en attente, elle repartira.
        continue;
      } else {
        await marquerPhoto(photo.identifiantClient, 'REFUSEE');
      }
    } catch (e) {
      if (e instanceof ErreurReseau) {
        // La connexion est tombee : les photos restantes attendront, rien n'est perdu.
        break;
      }
      throw e;
    }
  }
  return envoyees;
}

/**
 * Les reclamations, une par une : chacune porte son identifiant, donc un renvoi est repondu
 * « doublon ». Un refus definitif revient a l'agent avec son motif, comme pour une saisie.
 */
async function envoyerLesReclamations(jeton: string): Promise<number> {
  let envoyees = 0;
  for (const r of await reclamationsATransmettre()) {
    try {
      const data = await api.post<{ sort: { sort: string; motif: string | null } }>(
        '/ecredit/mobile/reclamations', jeton, r);
      const sort = data?.sort?.sort;
      if (sort === 'ACCEPTEE' || sort === 'DOUBLON') {
        await appliquerSortReclamation(r.identifiantClient, sort, null);
        envoyees += 1;
      } else if (sort === 'REFUSEE') {
        await appliquerSortReclamation(r.identifiantClient, 'REFUSEE', data?.sort?.motif ?? null);
      }
    } catch (e) {
      if (e instanceof ErreurReseau) {
        // Elle repartira : rien n'est perdu, rien n'est marque.
        break;
      }
      throw e;
    }
  }
  return envoyees;
}

/**
 * La collecte agricole, dans l'ordre : les parcelles d'abord, puis leurs passages et leurs
 * recoltes. L'ordre n'est pas un detail — le serveur refuse un passage dont il ne connait pas
 * encore la parcelle, et ce refus est temporaire : la saisie reste en attente et repartira.
 */
async function envoyerLaCollecteAgricole(jeton: string): Promise<number> {
  let envoyees = 0;
  const envois: [string, 'parcelle' | 'visite_agri' | 'recolte', unknown[]][] = [
    ['/ecredit/mobile/agri/parcelles', 'parcelle', await parcellesATransmettre()],
    ['/ecredit/mobile/agri/visites', 'visite_agri', await visitesAgriATransmettre()],
    ['/ecredit/mobile/agri/recoltes', 'recolte', await recoltesATransmettre()],
  ];
  for (const [chemin, table, saisies] of envois) {
    for (const saisie of saisies) {
      const identifiant = (saisie as { identifiantClient: string }).identifiantClient;
      try {
        const data = await api.post<{ sort: { sort: string; motif: string | null } }>(
          chemin, jeton, saisie);
        const sort = data?.sort?.sort;
        if (sort === 'ACCEPTEE' || sort === 'DOUBLON') {
          await appliquerSortAgri(table, identifiant, sort, null);
          envoyees += 1;
        } else if (data?.sort?.motif === 'Parcelle pas encore transmise') {
          // Temporaire : la parcelle suit, la saisie repartira avec elle.
          continue;
        } else if (sort === 'REFUSEE') {
          await appliquerSortAgri(table, identifiant, 'REFUSEE', data?.sort?.motif ?? null);
        }
      } catch (e) {
        if (e instanceof ErreurReseau) {
          return envoyees;
        }
        throw e;
      }
    }
  }
  return envoyees;
}

async function rafraichirLaCopie(jeton: string): Promise<number> {
  const depuis = await lireEtat(CLES.derniereSyncReferentiels);
  const refs = await api.get<{ referentiels: EntreeReferentiel[] }>(
    `/ecredit/mobile/referentiels${depuis ? `?depuis=${encodeURIComponent(depuis)}` : ''}`, jeton);
  if (refs?.referentiels?.length) {
    await majReferentiels(refs.referentiels);
  }
  await ecrireEtat(CLES.derniereSyncReferentiels, new Date().toISOString());

  const portefeuille = await api.get<{ credits: CreditPortefeuille[] }>(
    '/ecredit/mobile/portefeuille', jeton);
  const credits = portefeuille?.credits ?? [];
  await remplacerPortefeuille(credits);
  await ecrireEtat(CLES.dernierePhotoPortefeuille, new Date().toISOString());

  // Les dossiers suivent le portefeuille : ce sont deux copies, lues sur le terrain sans
  // reseau. Un echec ici ne doit pas perdre le portefeuille deja range.
  try {
    for (const clotures of [false, true]) {
      const reponse = await api.get<{ dossiers: DossierVue[] }>(
        `/ecredit/mobile/dossiers?scope=${clotures ? 'CLOTURES' : 'EN_COURS'}`, jeton);
      await remplacerDossiers(reponse?.dossiers ?? [], clotures);
    }
  } catch (e) {
    console.warn('[sync] dossiers non rafraichis :', e instanceof Error ? e.message : e);
  }

  await rafraichirLesIndicateurs(jeton);
  await rafraichirLesNotifications(jeton);
  return credits.length;
}

/**
 * Ce que le telephone ne calcule pas seul : le portefeuille d'il y a une semaine et le
 * societariat. Garde hors ligne comme le reste ; un echec garde la copie precedente, dont
 * l'ecran affiche la date.
 */
async function rafraichirLesIndicateurs(jeton: string): Promise<void> {
  try {
    const reponse = await api.get<{ indicateurs: Indicateurs }>('/ecredit/mobile/indicateurs', jeton);
    if (reponse?.indicateurs) {
      await rangerIndicateurs(reponse.indicateurs);
    }
  } catch (e) {
    console.warn('[sync] indicateurs non rafraichis :', e instanceof Error ? e.message : e);
  }
}

/**
 * Le journal des notifications : les lectures de l'agent montent, le journal descend.
 *
 * <p>Dans cet ordre, et pas l'inverse : sinon la descente ecraserait la lecture faite hors
 * connexion par l'etat que le serveur avait encore. Et comme tout le reste de la copie, un
 * echec ici ne doit rien emporter — le portefeuille est deja range.</p>
 */
async function rafraichirLesNotifications(jeton: string): Promise<void> {
  try {
    const lues = await lecturesARemonter();
    if (lues.length > 0) {
      await api.post('/ecredit/mobile/notifications/lues', jeton, { ids: lues });
      await lecturesRemontees(lues);
    }
    const journal = await api.get<{ journal: JournalNotifications }>(
      '/ecredit/mobile/notifications', jeton);
    await remplacerNotifications(journal?.journal?.notifications ?? []);
  } catch (e) {
    console.warn('[sync] notifications non rafraichies :', e instanceof Error ? e.message : e);
  }
}

/** Ce que l'ecran de synchronisation affiche sans rien envoyer. */
export async function etatDeLaFile() {
  const [compte, derniere] = await Promise.all([
    compterParEtat(),
    lireEtat(CLES.derniereSyncReussie),
  ]);
  return { compte, derniere };
}

export { ErreurServeur };
