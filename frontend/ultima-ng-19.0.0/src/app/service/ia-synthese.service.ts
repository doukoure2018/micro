import { HttpClient } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { map, Observable } from 'rxjs';
import { environment } from 'src/environments/environment';

/** Une question que la synthèse IA suggère de poser avant de décider. */
export interface QuestionIa {
    destinataire: 'MEMBRE' | 'AGENT';
    texte: string;
}

/** Le contenu rendu par le modèle (V241) : il prépare la lecture du dossier, il ne décide jamais. */
export interface ContenuSyntheseIa {
    resume: string;
    pointsForts: string[];
    vigilances: string[];
    incoherences: string[];
    questions: QuestionIa[];
}

export interface SyntheseIa {
    syntheseId: number;
    statut: 'EN_COURS' | 'PRETE' | 'ECHEC';
    erreur: string | null;
    motif: 'SOUMISSION' | 'REGENERATION';
    declencheePar: string;
    versionPrompt: string;
    modele: string;
    contenu: ContenuSyntheseIa | null;
    creeLe: string;
    termineeLe: string | null;
}

export interface EtatSyntheseIa {
    actif: boolean;
    synthese: SyntheseIa | null;
}

@Injectable({ providedIn: 'root' })
export class IaSyntheseService {
    private readonly server: string = environment.apiBaseUrl;
    private http = inject(HttpClient);

    derniere$ = (demandeId: number): Observable<EtatSyntheseIa> => this.http.get<{ data: EtatSyntheseIa }>(`${this.server}/ecredit/ia/synthese/${demandeId}`).pipe(map((r) => r.data));

    regenerer$ = (demandeId: number): Observable<EtatSyntheseIa> => this.http.post<{ data: EtatSyntheseIa }>(`${this.server}/ecredit/ia/synthese/${demandeId}/regenerer`, {}).pipe(map((r) => r.data));
}
