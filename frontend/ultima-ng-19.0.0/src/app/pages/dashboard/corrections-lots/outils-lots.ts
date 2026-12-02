/**
 * Ce que les trois écrans des lots de corrections (V230) partagent : les libellés d'état, les
 * couleurs, et une date lisible quelle que soit la forme sous laquelle le serveur la rend.
 */

export const LIBELLES_FICHE: Record<string, string> = {
    A_CORRIGER: 'À corriger',
    A_VALIDER: 'Corrigée, à valider',
    REJETEE: 'Rejetée, à reprendre',
    VALIDEE: 'Validée dans SAF',
    ECARTEE: 'Écartée'
};

export const LIBELLES_LOT: Record<string, string> = {
    A_L_HEURE: "À l'heure",
    A_SURVEILLER: 'À surveiller',
    EN_RETARD: 'En retard',
    CRITIQUE: 'Critique',
    TERMINE: 'Terminé'
};

type Severite = 'success' | 'info' | 'warn' | 'danger' | 'secondary' | 'contrast';

export function severiteFiche(etat: string): Severite {
    return ({ A_CORRIGER: 'warn', A_VALIDER: 'info', REJETEE: 'danger', VALIDEE: 'success', ECARTEE: 'secondary' } as Record<string, Severite>)[etat] || 'secondary';
}

export function severiteLot(etat: string): Severite {
    return ({ A_L_HEURE: 'success', A_SURVEILLER: 'warn', EN_RETARD: 'danger', CRITIQUE: 'danger', TERMINE: 'secondary' } as Record<string, Severite>)[etat] || 'secondary';
}

/**
 * Une date du serveur en jj/mm/aaaa. Le serveur rend selon le cas une chaîne ISO (parfois à six
 * décimales, que le DatePipe d'Angular ne digère pas toujours), un tableau ou un nombre.
 */
export function dateFr(v: any): string {
    if (v == null || v === '') return '';
    if (Array.isArray(v)) {
        const [a, m, j] = v;
        return `${String(j).padStart(2, '0')}/${String(m).padStart(2, '0')}/${a}`;
    }
    if (typeof v === 'number') {
        const d = new Date(v < 1e12 ? v * 1000 : v);
        return `${String(d.getDate()).padStart(2, '0')}/${String(d.getMonth() + 1).padStart(2, '0')}/${d.getFullYear()}`;
    }
    const s = String(v);
    const m = /^(\d{4})-(\d{2})-(\d{2})/.exec(s);
    return m ? `${m[3]}/${m[2]}/${m[1]}` : s;
}

/** Télécharge un texte comme fichier CSV lisible par Excel (séparateur point-virgule, BOM UTF-8). */
export function telechargerCsv(nom: string, entetes: string[], lignes: (string | number | null | undefined)[][]): void {
    const cellule = (v: string | number | null | undefined) => `"${String(v ?? '').replace(/"/g, '""')}"`;
    const contenu = '﻿' + [entetes, ...lignes].map((l) => l.map(cellule).join(';')).join('\r\n');
    const url = URL.createObjectURL(new Blob([contenu], { type: 'text/csv;charset=utf-8' }));
    const a = document.createElement('a');
    a.href = url;
    a.download = nom;
    a.click();
    URL.revokeObjectURL(url);
}
