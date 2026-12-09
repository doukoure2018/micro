import { CreditSaf } from '@/interface/portefeuille-affectation';

/**
 * Une ligne de ventilation du portefeuille à risque : un produit, une famille, un agent, un
 * croisement agent × produit, ou un niveau de la hiérarchie (délégation, agence, point de service).
 */
export interface LigneRisque {
    cle: string;
    libelle: string;
    tipCredito?: number | null;
    famille?: string | null;
    libelleCourt?: string | null;
    produit?: string | null;
    agentUserId?: number | null;
    nonAffecte: boolean;
    disponible?: boolean | null;
    niveau?: 'DELEGATION' | 'AGENCE' | 'PS' | null;
    id?: number | null;
    code?: string | null;
    rattachement?: string | null;
    nbPointsService?: number | null;
    nbCredits: number;
    encours: number;
    nbEnRetard: number;
    impaye: number;
    encoursPar30: number;
    nbPar30: number;
    tauxPar30: number; // en pourcentage
    encoursPar60: number;
    nbPar60: number;
    tauxPar60: number;
    encoursPar90: number;
    nbPar90: number;
    tauxPar90: number;
    encoursPar120: number;
    nbPar120: number;
    tauxPar120: number;
    encoursPar180: number;
    nbPar180: number;
    tauxPar180: number;
    encoursPar712: number;
    nbPar712: number;
    tauxPar712: number;
    /** Encours des crédits en retard d'au moins un jour : encours − encoursRetard = portefeuille à jour. */
    encoursRetard: number;
    /** Portefeuille à jour (PAJ) : crédits sans aucune échéance impayée. */
    encoursAJour: number;
    nbAJour: number;
    tauxAJour: number;
    /**
     * Balance âgée : sept tranches EXCLUSIVES (à jour, 1-29, 30-89, 90-119, 120-179, 180-711,
     * 712 j et plus — le découpage du rapport, plus les trois tranches qui bouclent la somme) dont
     * la somme redonne l'encours. Nulle pour une ligne lue dans une photo antérieure à la V235.
     */
    ventilation?: TrancheVentilation[] | null;
    /** Faux pour une ligne d'une photo antérieure à la V235 : PAR 180, PAR 712 et balance âgée inconnus. */
    tranchesEtendues: boolean;
    nbContentieuxDeclares: number;
    seuilPar30?: number | null; // seuil propre à la famille, sinon le seuil général
    seuilPar90?: number | null;
}

/** Une tranche exclusive de la balance âgée d'une ligne ; `cle` est aussi le filtre de la liste des crédits. */
export interface TrancheVentilation {
    cle: CleTrancheExclusive;
    libelle: string;
    debut?: number | null;
    fin?: number | null;
    nbCredits: number;
    encours: number;
    taux: number; // part de l'encours de la ligne, en pourcentage
}

export type CleTrancheExclusive = 'AJOUR' | 'R1' | 'R30' | 'R90' | 'R120' | 'R180' | 'R712';

/** Bornes des PAR cumulés, dans l'ordre des colonnes. */
export const BORNES_PAR = [30, 60, 90, 120, 180, 712] as const;

/**
 * Les sept tranches exclusives, dans l'ordre : mêmes clés et libellés que le serveur. Le PAR 60
 * reste un cumul affiché, sans tranche propre : le découpage du rapport va de 30 à 90.
 * `debut` est la borne du cumul qui ouvre la tranche (1 = tous les retards).
 */
export const TRANCHES_EXCLUSIVES: { cle: CleTrancheExclusive; libelle: string; debut: number }[] = [
    { cle: 'AJOUR', libelle: 'À jour', debut: 0 },
    { cle: 'R1', libelle: '1 à 29 j', debut: 1 },
    { cle: 'R30', libelle: '30 à 89 j', debut: 30 },
    { cle: 'R90', libelle: '90 à 119 j', debut: 90 },
    { cle: 'R120', libelle: '120 à 179 j', debut: 120 },
    { cle: 'R180', libelle: '180 à 711 j', debut: 180 },
    { cle: 'R712', libelle: '712 j et plus', debut: 712 }
];

/** Un point de service lu en direct (lot 1). */
export interface PortefeuilleRisque {
    codAgencia: string;
    desAgencia: string;
    dateLecture: string;
    seuilPar30: number;
    seuilPar90: number;
    estAgent: boolean;
    peutParametrer: boolean;
    utilisateurId: number;
    total: LigneRisque;
    parProduit: LigneRisque[];
    parFamille: LigneRisque[];
    /** Par filière agricole. Vide quand SAF n'a pas répondu : l'onglet est alors masqué. */
    parFiliere?: LigneRisque[];
    parAgent: LigneRisque[];
    croisement: LigneRisque[];
}

/** Un périmètre (lot 2) : produit en direct, agents par la photo du matin. */
export interface RisqueReseau {
    niveau: 'delegation' | 'agence' | 'ps';
    niveaux: string[];
    agenceId?: number | null;
    agence?: string | null;
    delegationId?: number | null;
    delegation?: string | null;
    nbPointsService: number;
    dateLecture: string;
    datePhoto?: string | null;
    photoEnCours: boolean;
    /** Faux si la photo lue est antérieure à la V235 : PAR 180, PAR 712 et balance âgée par agent indisponibles jusqu'à la prochaine. */
    photoTranchesEtendues: boolean;
    seuilPar30: number;
    seuilPar90: number;
    peutParametrer: boolean;
    peutPhotographier: boolean;
    total: LigneRisque;
    parNiveau: LigneRisque[];
    parProduit: LigneRisque[];
    parFamille: LigneRisque[];
    parAgent: LigneRisque[];
}

export interface CreditRisque {
    credit: CreditSaf;
    agentUserId?: number | null;
    agentNom?: string | null;
    contentieuxDeclare: boolean;
}

/** Un type de crédit SAF et la famille que la Direction de l'exploitation lui a donnée. */
export interface FamilleProduit {
    tipCredito: number;
    libelleSaf?: string | null;
    famille?: string | null;
    libelleCourt?: string | null;
    seuilPar30?: number | null;
    seuilPar90?: number | null;
    nbCredits: number;
    encours: number;
    modifiePar?: string | null;
    modifieLe?: string | null;
}

export const NON_AFFECTE = 'NON_AFFECTE';
/** Filtre de la liste des crédits : vide, en retard, PAR cumulé (N j et plus) ou tranche exclusive. */
export type TrancheRisque = '' | 'retard' | '30' | '60' | '90' | '120' | '180' | '712' | CleTrancheExclusive;

/** Familles proposées à la Direction de l'exploitation ; la saisie reste libre. */
export const FAMILLES_PROPOSEES = ['Agricole et campagne', 'Trésorerie et commerce', 'Équipement', 'Habitat', 'Consommation et salariés', 'Groupe et solidaire', 'Autres'];

// ==================== La tendance, lue dans les photos quotidiennes (lot 3) ====================

export interface JourTendance {
    date: string;
    nbCredits: number;
    encours: number | null;
    par30: number | null;
    par60: number | null;
    par90: number | null;
    par120: number | null;
}

/**
 * `tranchesCompletesDepuis` est la première photo portant les quatre tranches : avant cette
 * date, PAR 60 et PAR 120 valent zéro faute d'exister encore, et les tracer donnerait une
 * chute qui n'a jamais eu lieu.
 */
export interface TendanceRisque {
    jours: number;
    nbPointsService: number;
    tranchesCompletesDepuis: string;
    serie: JourTendance[];
}
