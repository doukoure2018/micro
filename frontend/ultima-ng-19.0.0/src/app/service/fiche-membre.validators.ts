import { AbstractControl, ValidationErrors, ValidatorFn, Validators } from '@angular/forms';

/**
 * Règles de saisie d'une fiche de membre, alignées sur les contrôles de la BI
 * (MembreAnomalieVerdict côté serveur) : une correction enregistrée ne doit pas laisser
 * l'anomalie qu'elle vient lever. Partagées par le formulaire de correction et celui des
 * fiches rejetées, pour que les deux écrans appliquent la même chose.
 */

/** Activité « À ne pas utiliser » : la BI la lit comme un secteur d'activité vide. */
export const ACTIVITE_INTERDITE = '199';

/** Téléphone principal : 9 chiffres exactement, sans indicatif ni espace. */
export const telephoneMembre: ValidatorFn = Validators.pattern(/^\d{9}$/);

/** Date de naissance : ni dans le futur, ni à plus de 120 ans (fautes de frappe du type 3198 ou 1870). */
export const naissancePlausible: ValidatorFn = (c: AbstractControl): ValidationErrors | null => {
    if (!c.value) return null;
    const d = c.value instanceof Date ? c.value : new Date(c.value);
    if (isNaN(d.getTime())) return { naissance: 'invalide' };
    const aujourdhui = new Date();
    if (d > aujourdhui) return { naissance: 'future' };
    if (aujourdhui.getFullYear() - d.getFullYear() > 120) return { naissance: 'ancienne' };
    return null;
};

/** L'activité 199 ne lève pas l'anomalie « secteur d'activité ». */
export const activiteAutorisee: ValidatorFn = (c: AbstractControl): ValidationErrors | null =>
    String(c.value || '').trim() === ACTIVITE_INTERDITE ? { activiteInterdite: true } : null;

/** Message d'un champ refusé par l'une de ces règles, ou null. */
export function messageRegleMembre(c: AbstractControl | null): string | null {
    if (!c?.errors) return null;
    if (c.errors['naissance'] === 'future') return 'la date est dans le futur';
    if (c.errors['naissance']) return 'date invraisemblable';
    if (c.errors['activiteInterdite']) return "« À ne pas utiliser » n'est pas une activité : choisissez l'activité réelle";
    return null;
}
