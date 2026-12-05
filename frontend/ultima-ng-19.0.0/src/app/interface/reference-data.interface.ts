// src/app/interface/reference-data.interface.ts
import { GEO_SAF } from './reference-geo-saf';

export interface ReferenceOption {
    code: string;
    label: string;
    codEmpresa?: string;
}

export interface DistrictOption extends ReferenceOption {
    codPays: string;
    codProvincia: string;
    codCanton?: string;
    codDistrito: string;
}

export class ReferenceData {
    // Secteurs d'activité
    static readonly SECTORS: ReferenceOption[] = [
        { code: '101', label: 'PRIMAIRE', codEmpresa: '00000' },
        { code: '102', label: 'SECONDAIRE', codEmpresa: '00000' },
        { code: '103', label: 'TERTIAIRE', codEmpresa: '00000' },
        { code: '104', label: 'QUATERNAIRE', codEmpresa: '00000' }
    ];

    // Activités
    static readonly ACTIVITIES: ReferenceOption[] = [
        { code: '101', label: 'AGRICULTURE ELEVAGE ET PECHE', codEmpresa: '00000' },
        { code: '102', label: 'COMMERCE', codEmpresa: '00000' },
        { code: '103', label: 'HOTELERIE ET RESTAURATION', codEmpresa: '00000' },
        { code: '104', label: 'ARTISANAT', codEmpresa: '00000' },
        { code: '105', label: 'SERVICE ET FORMATION', codEmpresa: '00000' },
        { code: '106', label: 'TRANSPORT ET AUTRES', codEmpresa: '00000' },
        { code: '107', label: 'IMMOBILIER ET LOGEMENT', codEmpresa: '00000' },
        { code: '108', label: 'BATIMENTS ET TRAVAUX PUBLICS', codEmpresa: '00000' },
        { code: '109', label: 'MINES ET GEOLOGIE', codEmpresa: '00000' },
        { code: '110', label: 'FONCTIONNAIRES ET SALARIES', codEmpresa: '00000' }
    ];

    // Professions
    static readonly PROFESSIONS: ReferenceOption[] = [
        { code: '101', label: 'CULTIVATEUR', codEmpresa: '00000' },
        { code: '102', label: 'ARTISAN', codEmpresa: '00000' },
        { code: '103', label: 'MECANICIEN', codEmpresa: '00000' },
        { code: '104', label: 'CHAUFFEUR', codEmpresa: '00000' },
        { code: '105', label: 'COMMERCANT', codEmpresa: '00000' },
        { code: '106', label: 'ENTREPRENEUR', codEmpresa: '00000' },
        { code: '107', label: 'ETUDIANT', codEmpresa: '00000' },
        { code: '108', label: 'FONCTIONNAIRE', codEmpresa: '00000' },
        { code: '109', label: 'JOURNALIER', codEmpresa: '00000' },
        { code: '110', label: 'MENAGERE', codEmpresa: '00000' },
        { code: '111', label: 'PECHEUR', codEmpresa: '00000' },
        { code: '112', label: 'EMPLOYE DE BUREAU', codEmpresa: '00000' },
        { code: '113', label: 'TECHNICIEN', codEmpresa: '00000' },
        { code: '114', label: 'TRAVAILLEUR AUTONOME', codEmpresa: '00000' },
        { code: '115', label: 'ACHETEUR', codEmpresa: '00000' },
        { code: '116', label: 'INFORMATICIEN', codEmpresa: '00000' },
        { code: '117', label: 'ETALAGISTE', codEmpresa: '00000' },
        { code: '118', label: 'PHARMACIEN', codEmpresa: '00000' },
        { code: '119', label: 'GARGOTIERE', codEmpresa: '00000' },
        { code: '120', label: 'TAILLEUR', codEmpresa: '00000' },
        { code: '121', label: 'FERAILLEUR', codEmpresa: '00000' },
        { code: '122', label: 'MACON', codEmpresa: '00000' },
        { code: '123', label: 'SALARIE SECT. PRIVE', codEmpresa: '00000' },
        { code: '124', label: 'MILITAIRE', codEmpresa: '00000' },
        { code: '125', label: 'GENDARME', codEmpresa: '00000' },
        { code: '126', label: 'POLICIER', codEmpresa: '00000' },
        { code: '127', label: 'DOUANIER', codEmpresa: '00000' },
        { code: '128', label: 'CAMBISTE', codEmpresa: '00000' },
        { code: '129', label: 'TRANSITEUR', codEmpresa: '00000' },
        { code: '130', label: 'COMPTABLE', codEmpresa: '00000' },
        { code: '131', label: 'ENSEIGNANT', codEmpresa: '00000' },
        { code: '132', label: 'MEDECIN', codEmpresa: '00000' },
        { code: '133', label: 'SAGE FEMME', codEmpresa: '00000' },
        { code: '134', label: 'MATRONE', codEmpresa: '00000' },
        { code: '135', label: 'AGENT TECH. DE SANTE', codEmpresa: '00000' },
        { code: '136', label: 'TOLIER', codEmpresa: '00000' },
        { code: '137', label: 'SOUDEUR', codEmpresa: '00000' },
        { code: '138', label: 'MENUISIER', codEmpresa: '00000' },
        { code: '139', label: 'PEINTRE', codEmpresa: '00000' },
        { code: '140', label: 'JUGE', codEmpresa: '00000' },
        { code: '141', label: 'AVOCAT', codEmpresa: '00000' },
        { code: '142', label: 'SCULPTEUR', codEmpresa: '00000' },
        { code: '143', label: 'ARTISTE', codEmpresa: '00000' },
        { code: '144', label: 'ARCHITECTE', codEmpresa: '00000' },
        { code: '145', label: 'ELECTRICIEN', codEmpresa: '00000' },
        { code: '146', label: 'PHOTOGRAPHE', codEmpresa: '00000' },
        { code: '147', label: 'FORGERON', codEmpresa: '00000' },
        { code: '998', label: 'BIJOUTIER', codEmpresa: '00000' },
        { code: '999', label: 'AUTRES PROFESSIONS', codEmpresa: '00000' }
    ];

    // Types de pièces d'identité
    static readonly ID_TYPES: ReferenceOption[] = [
        { code: '101', label: "N° CARTE D'IDENTITE NATIONALE", codEmpresa: '00000' },
        { code: '102', label: 'N° PASSEPORT', codEmpresa: '00000' },
        { code: '103', label: 'N° PERMIS DE CONDUIRE', codEmpresa: '00000' },
        { code: '104', label: "N° CARTE D'IDENTITE SCOLAIRE", codEmpresa: '00000' },
        { code: '105', label: 'NUMERO MATRICULE', codEmpresa: '00000' },
        { code: '106', label: 'NUMERO DU RCCM', codEmpresa: '00000' },
        { code: '107', label: "N° CARTE D'ELECTEUR", codEmpresa: '00000' },
        { code: '108', label: 'NUMERO TELEPHONE', codEmpresa: '00000' },
        { code: '109', label: 'N° IDENTIFICATION NATIONALE (NIN)', codEmpresa: '00000' },
        { code: '110', label: "N° CARTE AUTRE D' CARTE D'ID", codEmpresa: '00000' },
        { code: '111', label: "N° CARTE D'IDENTITE NLE BIOMETRIQUE", codEmpresa: '00000' }
    ];

    // Provinces
    static readonly PROVINCES: ReferenceOption[] = [
        { code: '101', label: 'CONAKRY' },
        { code: '102', label: 'BEYLA' },
        { code: '103', label: 'BOFFA' },
        { code: '104', label: 'BOKE' },
        { code: '105', label: 'COYAH' },
        { code: '106', label: 'DABOLA' },
        { code: '107', label: 'DALABA' },
        { code: '108', label: 'DINGUIRAYE' },
        { code: '109', label: 'DUBREKA' },
        { code: '110', label: 'FARANAH' },
        { code: '111', label: 'FORECARIAH' },
        { code: '112', label: 'FRIA' },
        { code: '113', label: 'GAOUAL' },
        { code: '114', label: 'GUECKEDOU' },
        { code: '115', label: 'KANKAN' },
        { code: '116', label: 'KEROUANE' },
        { code: '117', label: 'KINDIA' },
        { code: '118', label: 'KISSIDOUGOU' },
        { code: '119', label: 'KOUBIA' },
        { code: '120', label: 'KOUNDARA' },
        { code: '121', label: 'KOUROUSSA' },
        { code: '122', label: 'LABE' },
        { code: '123', label: 'LELOUMA' },
        { code: '124', label: 'LOLA' },
        { code: '125', label: 'MACENTA' },
        { code: '126', label: 'MALI' },
        { code: '127', label: 'MAMOU' },
        { code: '128', label: 'MANDIANA' },
        { code: '129', label: "N'ZEREKORE" },
        { code: '130', label: 'PITA' },
        { code: '131', label: 'SIGUIRI' },
        { code: '132', label: 'TELIMELE' },
        { code: '133', label: 'TOUGUE' },
        { code: '134', label: 'YOMOU' }
    ];

    // Sous-préfectures et districts : référentiel SAF (PA.PA_CANTONES, PA.PA_DISTRITOS), généré
    // dans reference-geo-saf.ts. L'ancienne liste saisie à la main s'arrêtait à la préfecture 110 :
    // au-delà, elle ne proposait que le chef-lieu et « Autres localités », et douze de ses codes
    // n'existaient pas dans SAF (refus à la validation).
    private static districtsParPrefecture = new Map<string, DistrictOption[]>();

    /** Sous-préfectures d'une préfecture qui ont au moins un district dans SAF. */
    static getCantonsByProvince(provinceCode: string): ReferenceOption[] {
        const cantons = GEO_SAF[provinceCode] || {};
        return Object.keys(cantons)
            .sort((a, b) => a.localeCompare(b))
            .map((code) => ({ code, label: cantons[code][0] }));
    }

    /**
     * Nom d'une sous-préfecture. Son code seul ne suffit pas (201 = Kaloum à Conakry, Faranah à
     * Faranah) : passer la préfecture. Sans elle, on ne sait nommer que celles de Conakry.
     */
    public static getCantonName(cantonCode: string, provinceCode?: string): string {
        const canton = GEO_SAF[provinceCode || '101']?.[cantonCode];
        return canton ? canton[0] : `Sous-préfecture ${cantonCode}`;
    }

    /** Districts d'une préfecture, restreints à une sous-préfecture si elle est donnée. */
    static getDistrictsByProvince(provinceCode: string, cantonCode?: string): DistrictOption[] {
        let tous = this.districtsParPrefecture.get(provinceCode);
        if (!tous) {
            tous = [];
            const cantons = GEO_SAF[provinceCode] || {};
            for (const canton of Object.keys(cantons).sort((a, b) => a.localeCompare(b))) {
                for (const [code, label] of cantons[canton][1]) {
                    tous.push({ code, label, codPays: 'GN', codProvincia: provinceCode, codCanton: canton, codDistrito: code });
                }
            }
            this.districtsParPrefecture.set(provinceCode, tous);
        }
        return cantonCode ? tous.filter((d) => d.codCanton === cantonCode) : tous.slice();
    }
}
