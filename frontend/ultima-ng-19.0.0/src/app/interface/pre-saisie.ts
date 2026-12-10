import { DemandeIndividuel, GarantiePropose } from './demande-individuel.interface';
import { VerificationMembre } from './membre-saf';

/**
 * Dossier de pré-saisie d'une demande de crédit (GET /ecredit/demandes/pre-saisie/{numeroMembre}).
 * Un seul appel à la sortie du champ N° membre : membre SAF, crédits et score, verdict
 * Nouveau / Renouvellement calculé par le serveur, demande de référence et anti-doublon.
 * Chaque bloc porte son état, sa source et la date de sa donnée.
 */
export type EtatBloc = 'OK' | 'INDISPONIBLE' | 'ABSENT';
export type SourceBloc = 'PRODUCTION' | 'SAUVEGARDE' | 'DIGI';

export interface BlocPreSaisie<T> {
    etat: EtatBloc;
    source: SourceBloc;
    dateDonnee: string | null;
    message: string | null;
    donnees: T | null;
}

export interface CreditSyntheseMembre {
    codAgencia: string;
    desAgencia: string | null;
    numCredito: number;
    tipCredito: number | null;
    desTipCredito: string | null;
    indEstado: string | null;
    monCredito: number | null;
    monDesembolsado: number | null;
    monSaldo: number | null;
    plazoCredito: number | null;
    cantCuotas: number | null;
    fecApertura: string | null;
    fecVencimiento: string | null;
    fecCancelacion: string | null;
    datPremImp: string | null;
    monCapitalImpaye: number | null;
    monInteretImpaye: number | null;
    nbEcheances: number | null;
    nbPayees: number | null;
    nbImpayeesEchues: number | null;
    retardMaxJours: number | null;
    confirmeProduction: boolean | null;
    /** Calculés par le serveur : Annule, Transfere, Solde, Contentieux, Apure, En cours. */
    situation: string;
    solde: boolean;
    vivant: boolean;
    excluDuRang: boolean;
}

export interface SyntheseCreditsMembre {
    codCliente: string;
    dateCopie: string | null;
    credits: CreditSyntheseMembre[];
    evaluationRisque: {
        classe?: string;
        classeLibelle?: string;
        classeConduite?: string;
        scoreConfiance?: number;
        nouveauMembre?: boolean;
        creditsAnalyses?: number;
        contentieux?: boolean;
        restructurationDetectee?: boolean;
    } | null;
}

export interface ProfilRenouvellement {
    statutCredit: 'Nouveau' | 'Renouvellement';
    rangCredit: number;
    nbCreditsSoldes: number;
    nbCreditsEnCours: number;
    nbCreditsExclus: number;
    creditEnCours: CreditSyntheseMembre | null;
    dernierCreditSolde: CreditSyntheseMembre | null;
    creditEnCoursConfirmeProduction: boolean;
    message: string;
}

export interface ReferencePreSaisie {
    demande: DemandeIndividuel & { demandeIndividuelId: number; createdAt?: string; nombreAnneeHabitation?: number; nombreAnneeActivite?: number };
    validee: boolean;
    ageMois: number;
    /** Validée et récente : l'identité peut être figée. Sinon tout est seulement proposé. */
    figeable: boolean;
    garanties: GarantiePropose[];
}

export interface DoublonPreSaisie {
    enCours: boolean;
    bloquante: boolean;
    joursRefus: number;
    ageJours: number | null;
    demandeIndividuelId: number | null;
    nom: string | null;
    prenom: string | null;
    montantDemande: number | null;
    validationState: string | null;
    createdAt: string | null;
}

export interface DossierPreSaisie {
    numeroMembre: string;
    membre: VerificationMembre;
    profil: BlocPreSaisie<ProfilRenouvellement>;
    credits: BlocPreSaisie<SyntheseCreditsMembre>;
    reference: BlocPreSaisie<ReferencePreSaisie>;
    doublon: BlocPreSaisie<DoublonPreSaisie>;
    genereLe: string;
}

/** Origine d'un champ du formulaire : repris du dossier précédent, proposé par SAF, ou saisi. */
export type OrigineChamp = 'DOSSIER' | 'SAF' | 'SAISIE';

/** Champs d'identité figés quand la demande de référence est validée et récente (≤ 24 mois). */
export const CHAMPS_IDENTITE_FIGES = ['nom', 'prenom', 'sernom', 'genre', 'dateNaissance', 'lieuxNaissance', 'nomPere', 'nomMere', 'natureClient', 'categorie'] as const;

/** Champs repris du dossier précédent et laissés modifiables. */
export const CHAMPS_REPRIS_MODIFIABLES = [
    'nomPersonneMorale',
    'sigle',
    'typePiece',
    'numId',
    'situationMatrimoniale',
    'nomConjoint',
    'nombrePersonneEnCharge',
    'nombrePersonneScolarise',
    'addresseDomicileContact',
    'prefecture',
    'sousPrefecture',
    'typePropriete',
    'nombreAnneeHabitation',
    'telephone',
    'email',
    'natureActivite',
    'descriptionActivite',
    'adresseLieuActivite',
    'lieuActivite',
    'autreActivite',
    'profession',
    'secteurActivite',
    'nombreAnneeActivite'
] as const;
