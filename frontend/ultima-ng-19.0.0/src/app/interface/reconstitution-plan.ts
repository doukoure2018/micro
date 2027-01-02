/** Reconstitution du plan de paiement d'un crédit de SAF : l'aperçu (lot 1) et l'écriture à deux personnes (lot 2). */

export interface DroitsReconstitution {
    /** Vrai pour l'équipe opérationnelle de la DSIG, seule à voir l'écran. */
    peutVoir: boolean;
    /** Vrai quand l'écriture dans SAF est allumée sur le serveur ET que le compte est de l'équipe. */
    ecriture: boolean;
    /** Le nombre d'écritures qu'une journée peut porter, et celles déjà parties aujourd'hui. */
    plafondJour?: number;
    ecrituresDuJour?: number;
    /** Le compte connecté : la personne qui a demandé ne valide pas. */
    userId?: number | null;
}

/** Ce que le compte SAF de digi peut faire sur PR.PR_PLAN_PAGOS ; vide si SAF n'a pas répondu. */
export interface CapacitesReconstitution {
    actif?: boolean;
    modification?: boolean;
    ajout?: boolean;
    suppression?: boolean;
    catalogueLisible?: boolean;
    declencheurs?: number;
    colonnesAutomatiques?: number;
    cascades?: number;
    references?: number;
}

export type StatutReconstitution = 'DEMANDEE' | 'REFUSEE' | 'PERIMEE' | 'EN_COURS' | 'RECONSTITUE' | 'ECHEC' | 'A_VERIFIER' | 'ANNULE';

/** Une demande de reconstitution, telle que le journal la montre. */
export interface DemandeReconstitution {
    id: number;
    codAgencia: string;
    numCredito: number;
    codCliente: string | null;
    nomCliente: string | null;
    tipCredito: string | null;
    statut: StatutReconstitution;
    monCredito: number | null;
    monSaldo: number | null;
    cantCuotas: number;
    lignesAvant: number;
    lignesApres: number;
    lignesAjoutees: number;
    lignesModifiees: number;
    nbAttentions: number;
    motif: string;
    demandeParUserId: number;
    demandeParNom: string | null;
    createdAt: string;
    valideParNom: string | null;
    valideAt: string | null;
    refuseParNom: string | null;
    refuseAt: string | null;
    refusMotif: string | null;
    erreur: string | null;
    termineAt: string | null;
    annuleParNom: string | null;
    annuleAt: string | null;
    annuleMotif: string | null;
}

export interface CreditReconstitution {
    codEmpresa: string;
    codAgencia: string;
    desAgencia: string | null;
    numCredito: number;
    codCliente: string | null;
    nomCliente: string | null;
    tipCredito: string | null;
    desTipCredito: string | null;
    indEstado: string | null;
    monCredito: number | null;
    monSaldo: number | null;
    tasaInteres: number | null;
    cantCuotas: number | null;
    perCuota: string | null;
    tipCuota: string | null;
    tipCuotaLibelle: string | null;
    tipCalendario: string | null;
    calendrierLibelle: string | null;
    plazoCredito: number | null;
    fecApertura: string | null;
    fecVencimiento: string | null;
}

export interface RemboursementsReconstitution {
    lignesAuPlan: number;
    echeancesFermees: number;
    echeancesOuvertes: number;
    capitalOuvert: number | null;
    nbMouvements: number;
    capitalDesMouvements: number | null;
    interetsDesMouvements: number | null;
    /** Montant du crédit moins son solde. */
    capitalAttendu: number | null;
}

export interface ControleReconstitution {
    /** BLOQUANT, ATTENTION ou OK. */
    niveau: string;
    controle: string;
    constat: string;
}

export interface LignePlan {
    numCuota: number;
    fecCuota: string | null;
    indEstado: string | null;
    diaInt: number | null;
    monPrincipal: number | null;
    monInt: number | null;
    monCuota: number | null;
    salPrincipal: number | null;
    salInt: number | null;
    salCredito: number | null;
    fecCancelacion: string | null;
    numRecibo: string | null;
    capitalRembourse: number | null;
    interetsRembourses: number | null;
    /** MISE_A_JOUR, AJOUTEE, LIGNE_0 ou LIGNE_0_CREEE ; absent du plan actuel. */
    action: string | null;
    modifiee: boolean;
}

export interface MouvementCredit {
    numMovimiento: number;
    fecMovimiento: string | null;
    tipTransaccion: number | null;
    monPrincipal: number | null;
    monInt: number | null;
}

export interface ApercuReconstitution {
    credit: CreditReconstitution;
    remboursements: RemboursementsReconstitution;
    /** CANT_CUOTAS, seule référence du nombre d'échéances (script V3.7). */
    echeancesRetenues: number | null;
    /** Pour information : ce que la durée du contrat imposerait. */
    echeancesSelonDuree: number | null;
    differeMois: number | null;
    capitalParEcheance: number | null;
    controles: ControleReconstitution[];
    nbBloquants: number;
    nbAttentions: number;
    calculable: boolean;
    planActuel: LignePlan[];
    planReconstitue: LignePlan[];
    lignesAjoutees: number;
    lignesModifiees: number;
    /** Les colonnes de PR.PR_PLAN_PAGOS, dans l'ordre de la table. */
    colonnes: string[];
    typesColonnes: { [colonne: string]: string };
    lignesCompletes: { [colonne: string]: string | null }[];
    mouvements: MouvementCredit[];
    luLe: string | null;
}

/** Un crédit de la liste de travail : un crédit vivant sans échéancier, son contrôle et sa dernière demande. */
export interface CreditListeTravail {
    anomalieId: number;
    codAgencia: string;
    desAgencia: string | null;
    numCredito: number;
    codCliente: string | null;
    nomCliente: string | null;
    tipCredito: number | null;
    famille: string;
    monCredito: number | null;
    monSaldo: number | null;
    nbLignesPlan: number | null;
    nbEcheancesPrevues: number | null;
    derniereEcheance: string | null;
    detecteAt: string | null;
    verdict: 'RECONSTITUABLE' | 'BLOQUE' | 'RIEN_A_ECRIRE' | null;
    nbBloquants: number | null;
    nbAttentions: number | null;
    bloquant: string | null;
    constat: string | null;
    lignesAjoutees: number | null;
    lignesModifiees: number | null;
    echeancesSelonDuree: number | null;
    controleAt: string | null;
    ecarteAt: string | null;
    ecarteParNom: string | null;
    ecarteMotif: string | null;
    demandeId: number | null;
    demandeStatut: StatutReconstitution | null;
    demandeAt: string | null;
}

export type EtatListeTravail = 'RECONSTITUABLE' | 'EN_DEMANDE' | 'RECONSTITUE' | 'A_VERIFIER' | 'BLOQUE' | 'RIEN_A_ECRIRE' | 'NON_CONTROLE' | 'ECARTE';

export interface LigneListeTravail {
    credit: CreditListeTravail;
    etat: EtatListeTravail;
}

export interface CompteurListe {
    cle: string;
    nombre: number;
}

/** Où en est le contrôle de la liste : en cours (faits sur total) ou terminé (fin, message). */
export interface ControleListe {
    enCours: boolean;
    total: number;
    faits: number;
    sansReponse: number;
    debut: string | null;
    fin: string | null;
    lancePar: string | null;
    message: string | null;
}

export interface ListeTravail {
    lignes: LigneListeTravail[];
    parEtat: CompteurListe[];
    bloquants: CompteurListe[];
    parProduit: { produit: string; total: number; reconstituables: number; bloques: number }[];
    controle: ControleListe;
}
