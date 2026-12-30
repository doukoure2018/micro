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
    annonceAt: string | null;
    annoncePar: string | null;
    annonceNotifications: number | null;
    annonceSms: number | null;
    /** Empreinte du certificat de signature : deux versions ne se remplacent que si elle est identique. */
    certificatSha256: string | null;
}

/** Un compte dans le parc des téléphones. */
export interface LigneDuParc {
    userId: number;
    nom: string;
    role: string;
    pointVente: string | null;
    telephone: string | null;
    versionNom: string | null;
    versionCode: number | null;
    modele: string | null;
    dernierContactAt: string | null;
    /** Date du code en service : celle de l'APK, ou de la dernière mise à jour à chaud. */
    contenuAt: string | null;
    etat: 'A_JOUR' | 'A_METTRE_A_JOUR' | 'BLOQUEE' | 'NON_INSTALLEE';
}

export interface ParcMobile {
    codeEnLigne: number | null;
    codeMinimum: number | null;
    aJour: number;
    aMettreAJour: number;
    bloquees: number;
    nonInstallees: number;
    lignes: LigneDuParc[];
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
    codeMinimum: number | null;
}
