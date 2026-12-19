import type { CreditPortefeuille, Indicateurs } from '@/api/types';
import { CLES, ecrireEtat, lireEtat } from '@/db/base';

/**
 * Le portefeuille a risque de l'agent, calcule sur le telephone a partir de sa copie.
 *
 * <p>Meme regle que l'ecran web « Portefeuille a risque » et que la declaration BCRG : le
 * retard d'un credit est l'age de sa plus ancienne echeance impayee ({@code joursRetard}).
 * PAR N (cumule) = encours des credits a N jours ou plus ; la balance agee range chaque credit
 * dans UNE tranche, et la somme des tranches redonne l'encours.</p>
 *
 * <p>Seuls comptent les credits que SAF porte encore ({@code horsCreditsVivants} faux). Un
 * credit dont l'encours est inconnu compte dans les nombres, pas dans les montants : c'est
 * pourquoi l'ecran donne a la fois le nombre et le montant.</p>
 */

export type Tranche = {
  cle: string;
  libelle: string;
  /** Bornes du retard en jours, fin exclue ; null = sans fin. */
  debut: number;
  fin: number | null;
  teinte: string;
  texte: string;
};

/** Les tranches de l'ecran web (V235), dans l'ordre. « A jour » = aucun impaye. */
export const TRANCHES: Tranche[] = [
  { cle: 'AJOUR', libelle: 'A jour', debut: 0, fin: 1, teinte: '#1F6B45', texte: '#1F6B45' },
  { cle: 'R1', libelle: '1 a 29 j', debut: 1, fin: 30, teinte: '#9CC44A', texte: '#4F7F2A' },
  { cle: 'R30', libelle: '30 a 89 j', debut: 30, fin: 90, teinte: '#E0A400', texte: '#8A5A00' },
  { cle: 'R90', libelle: '90 a 119 j', debut: 90, fin: 120, teinte: '#E8711A', texte: '#A8480A' },
  { cle: 'R120', libelle: '120 a 179 j', debut: 120, fin: 180, teinte: '#E04A3A', texte: '#A52A1D' },
  { cle: 'R180', libelle: '180 a 711 j', debut: 180, fin: 712, teinte: '#B3261E', texte: '#A52A1D' },
  { cle: 'R712', libelle: '712 j et plus', debut: 712, fin: null, teinte: '#5E1410', texte: '#5E1410' },
];

export const SEUILS_PAR = [30, 60, 90, 120, 180, 712] as const;

export type Mesure = { nombre: number; encours: number; taux: number | null };

export type Risque = {
  credits: number;
  encours: number;
  /** Credits dont l'encours est connu : sans eux, les taux ne veulent rien dire. */
  avecMontant: number;
  paj: Mesure;
  enRetard: Mesure;
  impaye: number;
  tranches: (Tranche & Mesure)[];
  par: { seuil: number; mesure: Mesure }[];
};

export function retard(c: CreditPortefeuille): number {
  return Math.max(0, c.joursRetard ?? 0);
}

export function vivants(credits: CreditPortefeuille[]): CreditPortefeuille[] {
  return credits.filter((c) => !c.horsCreditsVivants);
}

function mesure(liste: CreditPortefeuille[], total: number): Mesure {
  const encours = liste.reduce((t, c) => t + (c.encours ?? 0), 0);
  return { nombre: liste.length, encours, taux: total > 0 ? (encours / total) * 100 : null };
}

export function calculerRisque(tous: CreditPortefeuille[]): Risque {
  const credits = vivants(tous);
  const encours = credits.reduce((t, c) => t + (c.encours ?? 0), 0);
  const dans = (debut: number, fin: number | null) =>
    credits.filter((c) => retard(c) >= debut && (fin === null || retard(c) < fin));
  return {
    credits: credits.length,
    encours,
    avecMontant: credits.filter((c) => c.encours !== null && c.encours !== undefined).length,
    paj: mesure(dans(0, 1), encours),
    enRetard: mesure(dans(1, null), encours),
    impaye: credits.reduce((t, c) => t + (retard(c) > 0 ? c.montantImpaye ?? 0 : 0), 0),
    tranches: TRANCHES.map((t) => ({ ...t, ...mesure(dans(t.debut, t.fin), encours) })),
    par: SEUILS_PAR.map((seuil) => ({ seuil, mesure: mesure(dans(seuil, null), encours) })),
  };
}

export type RisqueProduit = {
  produit: string;
  risque: Risque;
  /** Part de l'encours de l'agent, en %. */
  part: number | null;
};

export const SANS_TYPE = 'Sans type';

/** Le risque par type de credit SAF, du plus risque (PAR 30) au moins risque. */
export function risqueParProduit(tous: CreditPortefeuille[]): RisqueProduit[] {
  const credits = vivants(tous);
  const total = credits.reduce((t, c) => t + (c.encours ?? 0), 0);
  const parProduit = new Map<string, CreditPortefeuille[]>();
  for (const c of credits) {
    // Le libelle tel quel : le filtre du portefeuille le compare a c.produit.
    const p = c.produit && c.produit.trim() ? c.produit : SANS_TYPE;
    parProduit.set(p, [...(parProduit.get(p) ?? []), c]);
  }
  return [...parProduit.entries()]
    .map(([produit, liste]) => {
      const risque = calculerRisque(liste);
      return { produit, risque, part: total > 0 ? (risque.encours / total) * 100 : null };
    })
    .sort((a, b) => (par30(b.risque) ?? -1) - (par30(a.risque) ?? -1)
      || b.risque.credits - a.risque.credits);
}

/** Un credit en retard de 30 j et plus, et ce qu'il pese dans l'encours de l'agent. */
export type PoidsLourd = { credit: CreditPortefeuille; part: number | null };

/**
 * Les credits en retard (30 j et plus) qui pesent le plus dans l'encours, le plus lourd
 * d'abord. Un seul gros credit peut faire a lui seul le PAR d'un agent (19/12/2026 : un credit
 * de 3 Md GNF = 88,6 % de l'encours du compte 92) : l'agent doit le voir nommement, sinon son
 * taux ne lui dit pas ou agir.
 */
export function poidsLourds(tous: CreditPortefeuille[], nombre = 5): PoidsLourd[] {
  const credits = vivants(tous);
  const total = credits.reduce((t, c) => t + (c.encours ?? 0), 0);
  return credits
    .filter((c) => retard(c) >= 30 && (c.encours ?? 0) > 0)
    .sort((a, b) => (b.encours ?? 0) - (a.encours ?? 0))
    .slice(0, nombre)
    .map((credit) => ({ credit, part: total > 0 ? ((credit.encours ?? 0) / total) * 100 : null }));
}

export function par30(r: Risque): number | null {
  return r.par.find((p) => p.seuil === 30)?.mesure.taux ?? null;
}

// ------------------------------------------------------------------ « A faire aujourd'hui »

/** Une echeance dans les 7 jours suffit a faire tomber un credit a jour dans le retard. */
export const HORIZON_ECHEANCE_JOURS = 7;
/** Un retard d'une semaine au plus est « nouveau » : la plus ancienne impayee date de la semaine. */
export const NOUVEAU_RETARD_JOURS = 7;

function joursJusqua(iso: string | null, aujourdhui: Date): number | null {
  if (!iso) return null;
  const d = new Date(`${iso.substring(0, 10)}T00:00:00`);
  if (Number.isNaN(d.getTime())) return null;
  const jour = new Date(aujourdhui.getFullYear(), aujourdhui.getMonth(), aujourdhui.getDate());
  return Math.round((d.getTime() - jour.getTime()) / 86_400_000);
}

export type AFaire = {
  /** Credits a jour dont une echeance tombe dans les 7 jours, la plus proche d'abord. */
  paj: { credit: CreditPortefeuille; dansJours: number }[];
  /** Credits a jour en tout (le PAJ), pour dire combien il y en a hors de la liste. */
  nbPaj: number;
  /** Retards de moins de 30 jours : encore recuperables avant le PAR 30. */
  nouveaux: CreditPortefeuille[];
  recents: CreditPortefeuille[];
  /** Retards de 30 jours et plus, par tranche, le plus gros impaye d'abord. */
  anciens: { tranche: Tranche; credits: CreditPortefeuille[]; encours: number }[];
  nbAnciens: number;
};

export function aFaire(tous: CreditPortefeuille[], aujourdhui = new Date()): AFaire {
  const credits = vivants(tous);
  const aJour = credits.filter((c) => retard(c) === 0);
  const paj = aJour
    .map((credit) => ({ credit, dansJours: joursJusqua(credit.prochaineEcheance, aujourdhui) }))
    .filter((x): x is { credit: CreditPortefeuille; dansJours: number } =>
      x.dansJours !== null && x.dansJours >= 0 && x.dansJours <= HORIZON_ECHEANCE_JOURS)
    .sort((a, b) => a.dansJours - b.dansJours
      || (b.credit.prochaineEcheanceMontant ?? 0) - (a.credit.prochaineEcheanceMontant ?? 0));
  const parImpaye = (a: CreditPortefeuille, b: CreditPortefeuille) =>
    (b.montantImpaye ?? 0) - (a.montantImpaye ?? 0) || retard(b) - retard(a);
  const moinsDe30 = credits.filter((c) => retard(c) >= 1 && retard(c) < 30);
  const anciens = TRANCHES.filter((t) => t.debut >= 30).map((tranche) => {
    const liste = credits
      .filter((c) => retard(c) >= tranche.debut && (tranche.fin === null || retard(c) < tranche.fin))
      .sort(parImpaye);
    return { tranche, credits: liste, encours: liste.reduce((t, c) => t + (c.encours ?? 0), 0) };
  }).filter((g) => g.credits.length > 0);
  return {
    paj,
    nbPaj: aJour.length,
    nouveaux: moinsDe30.filter((c) => retard(c) <= NOUVEAU_RETARD_JOURS).sort(parImpaye),
    recents: moinsDe30.filter((c) => retard(c) > NOUVEAU_RETARD_JOURS)
      .sort((a, b) => retard(b) - retard(a)),
    anciens,
    nbAnciens: anciens.reduce((t, g) => t + g.credits.length, 0),
  };
}

// ------------------------------------------------------------------ la semaine precedente

/** Ecart en points de pourcentage, ou null si l'une des deux valeurs manque. */
export function ecartPoints(maintenant: number | null, avant: number | null): number | null {
  return maintenant === null || avant === null ? null : maintenant - avant;
}

export function tauxSemainePrecedente(s: Indicateurs['semainePrecedente']) {
  if (!s || !s.encours) return null;
  const pct = (v: number | null) => (v === null ? null : (v / (s.encours as number)) * 100);
  return {
    date: s.date,
    par30: pct(s.encoursPar30),
    par90: pct(s.encoursPar90),
    paj: s.encoursRetard === null ? null : pct(s.encours - s.encoursRetard),
    nbEnRetard: s.nbEnRetard,
    nbCredits: s.nbCredits,
    encours: s.encours,
  };
}

// ------------------------------------------------------------------ la copie locale

export async function indicateursLocaux(): Promise<Indicateurs | null> {
  const brut = await lireEtat(CLES.indicateurs);
  if (!brut) return null;
  try {
    return JSON.parse(brut) as Indicateurs;
  } catch {
    return null;
  }
}

export async function rangerIndicateurs(i: Indicateurs): Promise<void> {
  await ecrireEtat(CLES.indicateurs, JSON.stringify(i));
}

// ------------------------------------------------------------------ l'affichage

/** « 95,7 % » ; un taux inconnu s'ecrit « — », pas « 0 % ». */
export function pourcent(v: number | null | undefined, decimales = 1): string {
  if (v === null || v === undefined || Number.isNaN(v)) return '—';
  // Un credit de 1,3 M dans 3,4 Md : « 0,0 % » laisserait croire a une tranche vide.
  if (v > 0 && v < 0.05) return '< 0,1 %';
  return `${v.toFixed(decimales).replace('.', ',')} %`;
}

/** « +0,6 pt » / « −0,6 pt » / « = ». */
export function points(v: number | null): string {
  if (v === null) return '';
  if (Math.abs(v) < 0.05) return '=';
  return `${v > 0 ? '+' : '−'}${Math.abs(v).toFixed(1).replace('.', ',')} pt`;
}

export function libelleProduit(type: string): string {
  const mots = type.replace(/^CREDIT\s+/i, '').toLowerCase().trim();
  return mots.charAt(0).toUpperCase() + mots.slice(1);
}
