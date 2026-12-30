/**
 * Passage de témoin entre le simulateur de crédit et les dossiers (lot 2, 30/12/2026).
 *
 * Les deux sens voyagent dans l'état de navigation du routeur, jamais dans l'adresse : rien ne
 * reste dans l'historique du navigateur ni dans un lien copié, et le simulateur ne relit aucun
 * dossier. Il ne reçoit que ce que l'écran d'origine affichait déjà à son utilisateur.
 */

/** Un jeu de modalités d'un dossier, point de départ d'une variante. */
export interface VarianteDossier {
    libelle: string;
    montant: number | null;
    dureeMois: number | null;
    differeMois: number;
    /** Libellé du dossier : Mensuelle, Trimestrielle… */
    periodicite: string | null;
    /** Les dossiers portent un taux mensuel ; le simulateur raisonne à l'année. */
    tauxMensuel: number | null;
}

/** Dossier → simulateur : « Simuler une variante ». Le dossier n'est jamais modifié. */
export interface DepartSimulation {
    demandeId: number;
    /** Ce que le bandeau affiche : « dossier n° 1234 — NOM Prénom ». */
    libelle: string;
    /** Adresse de retour vers l'écran d'origine. */
    retour: string;
    /** Type de crédit SAF du dossier, s'il en porte un. */
    typeCredit: number | null;
    /** Date d'octroi prévue du dossier (aaaa-mm-jj), reprise comme mise en place. */
    miseEnPlace: string | null;
    variantes: VarianteDossier[];
}

/** Simulateur → formulaire de réception : « Créer la demande ». Tout reste modifiable. */
export interface RepriseSimulation {
    typeCredit: number | null;
    libelleProduit: string | null;
    montant: number;
    dureeMois: number;
    differeMois: number;
    nombreEcheances: number;
    /** Code SAF : ME, BI, TR, CU, SE, AN. */
    periodicite: string;
    tauxAnnuel: number;
    echeanceMax: number;
}

const PERIODICITES: { code: string; libelle: string }[] = [
    { code: 'ME', libelle: 'Mensuelle' },
    { code: 'BI', libelle: 'Bimestrielle' },
    { code: 'TR', libelle: 'Trimestrielle' },
    { code: 'CU', libelle: 'Quatrimestrielle' },
    { code: 'SE', libelle: 'Semestrielle' },
    { code: 'AN', libelle: 'Annuelle' }
];

const sansAccent = (v: string) =>
    v
        .normalize('NFD')
        .replace(/[̀-ͯ]/g, '')
        .trim()
        .toLowerCase();

/** Libellé d'un dossier → code du simulateur. « Quatrimestrielle » s'écrit aussi « Quadrimestrielle ». */
export function codePeriodicite(libelle: string | null | undefined): string {
    const l = sansAccent(libelle ?? '').replace('quatri', 'quadri');
    return PERIODICITES.find((p) => sansAccent(p.libelle) === l)?.code ?? 'ME';
}

/** Code du simulateur → libellé attendu par le formulaire de demande (qui écrit « Quatrimestrielle »). */
export function libellePeriodiciteDemande(code: string | null | undefined): string {
    if (code === 'CU') {
        return 'Quatrimestrielle';
    }
    return PERIODICITES.find((p) => p.code === code)?.libelle ?? 'Mensuelle';
}

/** Lit un objet déposé dans l'état de navigation par `router.navigate(..., { state })`. */
export function etatNavigation<T>(cle: string): T | null {
    const etat = (typeof history !== 'undefined' ? history.state : null) as Record<string, unknown> | null;
    return (etat?.[cle] as T) ?? null;
}

/** Les profils que le serveur admet au simulateur (même liste que SimulateurCreditService). */
export function peutSimulerCredit(role: string | null | undefined, service: string | null | undefined): boolean {
    if (!role) {
        return false;
    }
    return ['AGENT_ACCUEIL', 'AGENT_CREDIT', 'DA', 'RA', 'DR', 'SUPER_ADMIN'].includes(role) || (role === 'MANAGER' && (service === 'DE' || service === 'DSIG'));
}
