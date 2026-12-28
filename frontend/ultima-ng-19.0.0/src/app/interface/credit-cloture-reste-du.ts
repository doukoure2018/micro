/**
 * La page « Crédits clôturés avec reste dû » (V240).
 *
 * SAF2000 clôture un crédit (état C, solde nul) lors d'un paiement qui ne couvre pas la somme
 * due : le crédit sort du portefeuille mais son plan garde des échéances ouvertes. Les compteurs
 * portent sur la totalité du stock, la liste sur ce que le filtre retient.
 */

export type FamilleCloture =
    | 'REFINANCEMENT_PROBABLE'
    | 'CLOTURE_SANS_PAIEMENT'
    | 'CAPITAL_NON_REMBOURSE'
    | 'INTERETS_NON_ENCAISSES'
    | 'PLAN_NON_MIS_A_JOUR'
    // Second volet (V244) : crédits vivants sans échéancier
    | 'PAYE_NON_SOLDE'
    | 'PLAN_AMPUTE'
    | 'ECHEANCES_FERMEES'
    | 'ECHEANCES_A_ZERO'
    | 'PLAN_EPUISE'
    // Troisième volet (V245) : crédits clos, capital non encaissé
    | 'ECHEANCE_NON_ENCAISSEE'
    | 'CLOS_SANS_PAIEMENT'
    | 'PLAN_SOLDE_CAPITAL_DU';

/**
 * Les trois volets du même journal. CLOTURE : crédit clos par SAF dont le plan garde un reste dû.
 * SANS_ECHEANCIER (V244) : crédit vivant (état D) qui porte un solde alors que son plan n'a plus
 * rien à appeler. CAPITAL_NON_ENCAISSE (V245) : crédit clos, plan soldé, dont le capital décaissé
 * dépasse ce que les reçus ET les mouvements montrent encaissé.
 */
export type VoletCloture = 'CLOTURE' | 'SANS_ECHEANCIER' | 'CAPITAL_NON_ENCAISSE';

export interface LigneCreditCloture {
    id: number;
    codAgencia: string | null;
    desAgencia: string | null;
    numCredito: number;
    codCliente: string | null;
    nomCliente: string | null;
    tipCredito: number | null;
    monCredito: number | null;
    fecApertura: string | null;
    fecVencimiento: string | null;
    fecCancelacion: string | null;
    idCuenta: string | null;

    nbEcheances: number | null;
    resteCapital: number | null;
    resteInterets: number | null;
    resteAutres: number | null;
    resteTotal: number | null;
    capitalPaye: number | null;
    nbPaiements: number | null;

    typeDerniereOp: number | null;
    libelleDerniereOp: string | null;
    dateDerniereOp: string | null;
    montantDerniereOp: number | null;
    agenceDerniereOp: string | null;
    prelevementDu: number | null;
    prelevementPaye: number | null;
    creditSuivant: number | null;
    soldeCompteRemb: number | null;

    famille: FamilleCloture;
    familleLibelle: string;
    prelevementPartiel: boolean;
    recuperableSurCompte: boolean;

    saisiPar: string | null;
    nomSaisiPar: string | null;
    dateSaisie: string | null;
    agentCredit: string | null;
    nomAgentCredit: string | null;

    detecteAt: string | null;
    dernierVuAt: string | null;
    familleChangeeAt: string | null;
    signaleAt: string | null;
    corrigeAt: string | null;
    fermetureMotif: string | null;
    resteALaCorrection: number | null;
    familleALaCorrection: string | null;
    verifieSafAt: string | null;
    verificationConclusion: string | null;
    verificationLibelle: string | null;

    traitePar: string | null;
    traiteAt: string | null;
    commentaire: string | null;
    joursDepuisPriseEnCharge: number | null;
    /** Relève du courriel : famille alertée, et pour les intérêts seuls, au-delà du seuil d'alerte. */
    estATraiter: boolean;

    /** Second volet (V244) : ce que SAF affiche et ce que le plan appelle encore. */
    volet: VoletCloture;
    indEstado: string | null;
    monSaldo: number | null;
    nbLignesPlan: number | null;
    nbEcheancesPrevues: number | null;
    capitalOuvert: number | null;
    derniereEcheance: string | null;
    derniereFermeture: string | null;

    /** Troisième volet (V245) : ce qui a été décaissé et ce que chaque témoin montre encaissé. */
    monDecaisse: number | null;
    /** Le capital des mouvements de paiement ; capitalPaye porte celui des reçus. */
    capitalMouvements: number | null;
    dernierRecu: string | null;
    typeDernierRecu: number | null;
    libelleDernierRecu: string | null;
    capitalPlanFerme: number | null;
}

export interface CompteurCloture {
    cle: string;
    libelle: string;
    nb: number;
    nbATraiter: number;
    nbRecuperables: number;
    resteTotal: number;
    resteCapital: number;
    /** Second volet : le solde SAF cumulé des crédits du regroupement. */
    soldeSaf: number | null;
}

export interface SituationCreditsClotures {
    nbOuvertes: number;
    resteTotalOuvert: number;
    resteCapitalOuvert: number;
    nbATraiter: number;
    nbRecuperables: number;
    nbPrisesEnCharge: number;
    nbPrisesEnChargeAnciennes: number;
    nbCorrigeesCeMois: number;
    nbDetecteesAujourdhui: number;
    parFamille: CompteurCloture[];
    parAgence: CompteurCloture[];
    parUsager: CompteurCloture[];
    lignes: LigneCreditCloture[];
    nbLignesFiltrees: number;
    tronquee: boolean;
    dernierPassage: string | null;
    dateDebut: string | null;
    /** Troisième volet : seuls les crédits ouverts depuis cette date sont lus. */
    ouvertureDebut: string | null;
    seuilReste: number | null;
    seuilAlerteInterets: number | null;
    message: string;
    volet: VoletCloture;
    /** Second volet : le solde SAF cumulé des crédits ouverts au journal. */
    soldeSafOuvert: number | null;
}

export interface EcheanceOuverte {
    numCuota: number | null;
    fecCuota: string | null;
    salPrincipal: number | null;
    salInt: number | null;
    salComision: number | null;
    salPoliza: number | null;
    indEstado: string | null;
}

export interface RecuCredit {
    numero: string | null;
    date: string | null;
    tipTransaccion: number | null;
    libelleOperation: string | null;
    monPrincipal: number | null;
    monInteres: number | null;
    monTotal: number | null;
    indEstado: string | null;
}

/** Ce que SAF dit maintenant d'un crédit clôturé avec reste dû. */
export interface DossierCreditCloture {
    codAgencia: string | null;
    desAgencia: string | null;
    numCredito: number;
    codCliente: string | null;
    nomCliente: string | null;
    monCredito: number | null;
    monSaldo: number | null;
    indEstado: string | null;
    fecApertura: string | null;
    fecVencimiento: string | null;
    fecCancelacion: string | null;
    idCuenta: string | null;
    codUsuario: string | null;
    nomUsuario: string | null;
    codOficial: string | null;
    nomOficial: string | null;
    nbEcheances: number | null;
    resteCapital: number | null;
    resteInterets: number | null;
    resteAutres: number | null;
    resteTotal: number | null;
    capitalPaye: number | null;
    nbPaiements: number | null;
    creditSuivant: number | null;
    typeDerniereOp: number | null;
    libelleDerniereOp: string | null;
    dateDerniereOp: string | null;
    montantDerniereOp: number | null;
    agenceDerniereOp: string | null;
    prelevementExiste: boolean;
    prelevementDate: string | null;
    prelevementDu: number | null;
    prelevementPaye: number | null;
    soldeCompteRemb: number | null;
    etatCompteRemb: string | null;
    echeancesOuvertes: EcheanceOuverte[];
    recus: RecuCredit[];

    /** Second volet (V244) : l'état du plan, lu dans l'agence du crédit. */
    nbLignesPlan: number | null;
    nbEcheancesPrevues: number | null;
    nbEcheancesAgence: number | null;
    capitalOuvertAgence: number | null;
    resteOuvertAgence: number | null;
    derniereEcheance: string | null;
    derniereFermeture: string | null;
    capitalPayeAgence: number | null;

    /** Troisième volet (V245) : les deux témoins, lus dans l'agence du crédit. */
    monDecaisse: number | null;
    capitalMouvementsAgence: number | null;
    dernierRecuAgence: string | null;
    typeDernierRecuAgence: number | null;
    capitalPlanFerme: number | null;
}

export interface FiltresCreditsClotures {
    volet: VoletCloture;
    famille: string | null;
    agence: string | null;
    saisiPar: string | null;
    recherche: string | null;
    recuperables: boolean;
    inclureCorriges: boolean;
    tout: boolean;
}

/** Un contrôle d'éligibilité du rétablissement, tel que le serveur l'a jugé sur SAF. */
export interface ControleRetablissement {
    code: string;
    libelle: string;
    passe: boolean;
    constat: string | null;
}

/** Ce que le rétablissement d'un crédit clôturé écrirait dans SAF, sans rien écrire (lot 1). */
export interface SimulationRetablissement {
    eligible: boolean;
    bloqueRefinancement: boolean;
    motifRefus: string | null;
    etatAvant: string | null;
    soldeAvant: number | null;
    dateClotureAvant: string | null;
    etatApres: string | null;
    soldeApres: number | null;
    nbEcheances: number | null;
    capitalOuvert: number | null;
    interetsOuverts: number | null;
    autresOuverts: number | null;
    resteTotal: number | null;
    interetsSeuls: boolean;
    soldeCompteRemb: number | null;
    compteCouvreLeReste: boolean;
    creditSuivant: number | null;
    ecritureProductionPossible: boolean | null;
    controles: ControleRetablissement[];
}

/** Une ligne du journal des rétablissements (V242). */
export interface RetablissementCredit {
    id: number;
    numCredito: number;
    statut: 'EN_COURS' | 'RETABLI' | 'ECHEC' | 'A_VERIFIER' | 'ANNULE';
    etatAvant: string;
    soldeAvant: number;
    etatRelu: string | null;
    soldeRelu: number | null;
    motif: string;
    parNom: string | null;
    erreur: string | null;
    createdAt: string;
    termineAt: string | null;
    codAgencia: string;
    nomCliente: string | null;
    etatEcrit: string;
    soldeEcrit: number;
    annuleParNom: string | null;
    annuleAt: string | null;
    annuleMotif: string | null;
}

/** Ce que l'écran doit savoir pour proposer, ou non, le rétablissement. */
export interface DroitsRetablissement {
    actif: boolean;
    peutRetablir: boolean;
    dernier?: RetablissementCredit;
}
