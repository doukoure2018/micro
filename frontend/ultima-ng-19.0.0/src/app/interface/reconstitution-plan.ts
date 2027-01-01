/** Aperçu de la reconstitution du plan de paiement d'un crédit de SAF (lot 1 : aucune écriture). */

export interface DroitsReconstitution {
    /** Vrai pour l'équipe opérationnelle de la DSIG, seule à voir l'écran. */
    peutVoir: boolean;
    /** Faux au lot 1 : l'écran ne fait que montrer. */
    ecriture: boolean;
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
    /** CANT_CUOTAS, seule référence du nombre d'échéances (script V3.6). */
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
