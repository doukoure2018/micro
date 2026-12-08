/**
 * La page « Membres en anomalie » (V233, lot 2).
 *
 * Les personnes physiques créées dans SAF depuis le 04/12/2026 dont la fiche ne respecte pas les
 * critères de la BI, avec l'usager qui a créé le membre. Les tuiles et les synthèses portent sur
 * tout le périmètre du compte ; la liste, sur ce que le filtre retient.
 */

export interface LigneMembreAnomalie {
    id: number;
    codCliente: string;
    nomCliente: string | null;
    codAgence: string | null;
    desAgence: string | null;
    dateAdhesion: string | null;
    /** Codes séparés par des virgules : EXPIRATION, SECTEUR… */
    anomalies: string;
    anomaliesLibelles: string[];
    anomaliesInitiales: string | null;
    /** null = inconnu : le membre n'a aucun compte et personne n'a saisi sa pièce. */
    creePar: string | null;
    nomCreePar: string | null;
    /** COMPTE : compte le plus ancien ; PIECE : saisie de la pièce, faute de compte. */
    sourceCreateur: string | null;
    agenceUsager: string | null;
    usagerAutrePointService: boolean;
    numCuenta: string | null;
    detecteAt: string | null;
    corrigeAt: string | null;
    /** CORRIGE : fiche devenue conforme ; DISPARU : SAF ne rend plus le membre. */
    fermetureMotif: string | null;
    /** Jours en anomalie : jusqu'à aujourd'hui, ou jusqu'à la correction. */
    jours: number;
    /** Entré au journal par le dernier relevé. */
    nouveau: boolean;
    /** Dernière vérification dans SAF production (bouton « Vérifier dans SAF », V234). */
    verifieProdAt: string | null;
    verifiePar: string | null;
}

/** Ce qu'une vérification dans SAF production a constaté. */
export interface VerificationMembresAnomalie {
    verifiees: number;
    corrigees: number;
    toujoursEnAnomalie: number;
    introuvables: number;
    dateLecture: string | null;
    message: string;
}

export interface GroupeMembreAnomalie {
    cle: string;
    libelle: string;
    nb: number;
    nbNouveaux: number;
    plusAncienJours: number;
}

export interface ReleveMembreAnomalie {
    releveAt: string;
    statut: 'FAIT' | 'NON_RENOUVELEE' | string;
    dateCopie: string | null;
    nbLus: number | null;
    nbAnomalies: number | null;
    nbNouveaux: number | null;
    nbCorriges: number | null;
    nbCourriels: number | null;
}

export interface SituationMembresAnomalie {
    portee: string;
    toutReseau: boolean;
    depuis: string;
    dernierReleveAt: string | null;
    dateCopie: string | null;
    sauvegardeNonRenouvelee: boolean;
    nbOuvertes: number;
    nbNouvelles: number;
    plusAncienJours: number;
    nbCorrigees30j: number;
    nbDisparues30j: number;
    delaiMoyenJours: number | null;
    parPointService: GroupeMembreAnomalie[];
    parUsager: GroupeMembreAnomalie[];
    parAnomalie: GroupeMembreAnomalie[];
    releves: ReleveMembreAnomalie[];
    lignes: LigneMembreAnomalie[];
    message: string;
}

export interface FiltresMembresAnomalie {
    etat: string | null;
    agence: string | null;
    creePar: string | null;
    anomalie: string | null;
    recherche: string | null;
    tout: boolean;
}
