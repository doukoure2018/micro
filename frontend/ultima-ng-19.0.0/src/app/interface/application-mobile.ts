/** Une version de l'application mobile, telle que l'administrateur la voit. */
export interface VersionMobile {
    id: number;
    statut: 'DEPOT' | 'DISPONIBLE' | 'EN_LIGNE';
    versionNom: string;
    versionCode: number;
    paquet: string;
    notes: string | null;
    obligatoire: boolean;
    nomFichier: string;
    taille: number;
    sha256: string;
    telechargements: number;
    deposePar: string;
    deposeAt: string;
    miseEnLignePar: string | null;
    miseEnLigneAt: string | null;
}

/** Ce que la page publique affiche. */
export interface VersionMobilePublique {
    versionNom: string;
    versionCode: number;
    notes: string | null;
    obligatoire: boolean;
    taille: number;
    sha256: string;
    miseEnLigneAt: string;
}
