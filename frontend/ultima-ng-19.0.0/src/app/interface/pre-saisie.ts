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

/** Fiche signalétique SAF telle que la rend ebanking (codes SAF + libellés calculés). */
export interface FicheSignaletiqueSaf {
    codCliente?: string;
    nomCliente?: string;
    nombreComplet?: string;
    primerNombre?: string | null;
    segundoNombre?: string | null;
    primerApellido?: string | null;
    segundoApellido?: string | null;
    indSexo?: string | null;
    sexeLibelle?: string | null;
    fechNacimiento?: string | null;
    lugarNacimiento?: string | null;
    nacionalidad?: string | null;
    estCivil?: string | null;
    estatCivilLibelle?: string | null;
    nomConyugue?: string | null;
    numHijos?: number | null;
    cantDependientes?: number | null;
    codTipoId?: string | null;
    numId?: string | null;
    fecVencim?: string | null;
    telPrincipal?: string | null;
    telSecundario?: string | null;
    telOtro?: string | null;
    detDireccion?: string | null;
    codProvincia?: string | null;
    codCanton?: string | null;
    codDistrito?: string | null;
    codProfesion?: string | null;
    codActividad?: string | null;
    codSector?: string | null;
    puesto?: string | null;
    lugarTrabajo?: string | null;
    dirTrabajo?: string | null;
    salario?: number | null;
    tenenciaVivienda?: string | null;
    typeHabitationLibelle?: string | null;
    antiguedadResidencia?: number | null;
    tenenciaPuesto?: string | null;
    typeTravailLibelle?: string | null;
    antiguedadPuesto?: number | null;
    catCliente?: string | null;
    indRelacion?: string | null;
    statutClientLibelle?: string | null;
    fecIngreso?: string | null;
    codAgencia?: string | null;
    clientExists?: boolean;
    [cle: string]: unknown;
}

export interface CompteSaf {
    codAgencia?: string;
    numCuenta: string;
    categorieLibelle?: string | null;
    codProducto?: string | null;
    statutCompte?: string | null;
    indEstado?: string | null;
    fecApertura?: string | null;
    fecUltMovimiento?: string | null;
    joursSansMouvement?: number | null;
    salDisponible?: number | null;
    salDisponibleMiddleware?: number | null;
    ecartDisponible?: number | null;
    rapprochementOk?: boolean | null;
}

export interface ComptesSaf {
    comptes?: CompteSaf[];
    totalComptes?: number;
    comptesActifs?: number;
    comptesInactifs?: number;
    totalSoldeDisponible?: number | null;
    totalSoldeDisponibleMiddleware?: number | null;
    ecartTotalDisponible?: number | null;
    rapprochementGlobalOk?: boolean | null;
    rapprochementPartiel?: boolean | null;
    comptesAvecEcart?: number | null;
    sourceSoldes?: string | null;
}

export interface DossierPreSaisie {
    numeroMembre: string;
    membre: VerificationMembre;
    profil: BlocPreSaisie<ProfilRenouvellement>;
    credits: BlocPreSaisie<SyntheseCreditsMembre>;
    reference: BlocPreSaisie<ReferencePreSaisie>;
    doublon: BlocPreSaisie<DoublonPreSaisie>;
    fiche: BlocPreSaisie<FicheSignaletiqueSaf>;
    comptes: BlocPreSaisie<ComptesSaf>;
    soldesAutorises: boolean;
    dansPerimetre: boolean;
    genereLe: string;
}

/** Un champ du formulaire que SAF peut proposer, avec la valeur prête à copier et son affichage. */
export interface ChampSaf {
    champ: string;
    libelle: string;
    valeur: unknown;
    affichage: string;
}

const SEXE_SAF: Record<string, string> = { M: 'Masculin', F: 'Feminin' };
const ETAT_CIVIL_SAF: Record<string, string> = { S: 'Celebataire', C: 'Marie', D: 'Divorce', V: 'Veuf' };

function texte(...parts: (string | null | undefined)[]): string {
    return parts
        .map((p) => (p || '').trim())
        .filter((p) => p.length)
        .join(' ');
}

function dateFrSaf(s: string | null | undefined): string {
    if (!s) return '';
    const d = new Date(s);
    return isNaN(d.getTime()) ? '' : d.toLocaleDateString('fr-FR');
}

/**
 * Ce que la fiche SAF peut remplir dans le formulaire, champ par champ. Les codes sans
 * libellé (pièce, profession, province) ne sont pas proposés : afficher un code n'aide pas,
 * le copier serait faux.
 */
export function champsDepuisFiche(f: FicheSignaletiqueSaf | null | undefined): ChampSaf[] {
    if (!f) return [];
    const out: ChampSaf[] = [];
    const ajouter = (champ: string, libelle: string, valeur: unknown, affichage?: string) => {
        if (valeur === null || valeur === undefined || valeur === '') return;
        out.push({ champ, libelle, valeur, affichage: affichage ?? String(valeur) });
    };
    ajouter('prenom', 'Prénom(s)', texte(f.primerNombre, f.segundoNombre));
    ajouter('nom', 'Nom', texte(f.primerApellido, f.segundoApellido));
    if (f.indSexo && SEXE_SAF[f.indSexo]) ajouter('genre', 'Sexe', SEXE_SAF[f.indSexo], f.sexeLibelle || SEXE_SAF[f.indSexo]);
    if (f.fechNacimiento) ajouter('dateNaissance', 'Date de naissance', new Date(f.fechNacimiento), dateFrSaf(f.fechNacimiento));
    ajouter('lieuxNaissance', 'Lieu de naissance', f.lugarNacimiento);
    if (f.estCivil && ETAT_CIVIL_SAF[f.estCivil]) ajouter('situationMatrimoniale', 'Situation de famille', ETAT_CIVIL_SAF[f.estCivil], f.estatCivilLibelle || '');
    ajouter('nomConjoint', 'Conjoint', f.nomConyugue);
    ajouter('nombrePersonneEnCharge', 'Personnes à charge', f.cantDependientes);
    ajouter('nombrePersonneScolarise', 'Enfants', f.numHijos);
    ajouter('numId', 'Numéro de la pièce', f.numId);
    ajouter('telephone', 'Téléphone', f.telPrincipal);
    ajouter('addresseDomicileContact', 'Adresse personnelle', f.detDireccion);
    if (f.antiguedadResidencia !== null && f.antiguedadResidencia !== undefined) ajouter('nombreAnneeHabitation', "Années à l'adresse", Math.round(Number(f.antiguedadResidencia)));
    ajouter('profession', 'Profession', f.puesto);
    ajouter('adresseLieuActivite', 'Adresse du lieu de travail', f.dirTrabajo || f.lugarTrabajo);
    if (f.antiguedadPuesto !== null && f.antiguedadPuesto !== undefined) ajouter('nombreAnneeActivite', "Années d'activité", Math.round(Number(f.antiguedadPuesto)));
    return out;
}

/** Un champ dont la valeur a changé entre le dossier d'origine et la nouvelle demande (lecture DA). */
export interface ChampModifie {
    champ: string;
    libelle: string;
    avant: unknown;
    apres: unknown;
    origine: OrigineChamp | null;
}

export interface RenouvellementDossier {
    demandeIndividuelId: number;
    statutCredit: string | null;
    rangCredit: number | null;
    statutCreditSource: 'SAF' | 'SAISIE' | null;
    origine: (DemandeIndividuel & { demandeIndividuelId: number; createdAt?: string }) | null;
    champsModifies: ChampModifie[];
    nbChampsRepris: number;
    originePrefill: Record<string, OrigineChamp> | null;
    creditSafEnCours: { codAgencia?: string; numCredito?: number; produit?: string; monCredito?: number; monSaldo?: number; situation?: string; joursRetard?: number; confirmeProduction?: boolean } | null;
    scoreConfianceSaisie: { classe?: string; classeLibelle?: string; score?: number; nouveauMembre?: boolean; creditsAnalyses?: number } | null;
    identiteDeverrouilleeMotif: string | null;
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
