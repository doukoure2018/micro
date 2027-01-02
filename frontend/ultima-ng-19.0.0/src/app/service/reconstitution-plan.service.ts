import { HttpClient, HttpResponse } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from 'src/environments/environment';
import { IResponse } from '@/interface/response';

/**
 * Reconstitution du plan de paiement d'un crédit de SAF. L'aperçu (lot 1) ne fait que lire ;
 * la demande, la validation par une seconde personne et le retour à l'état initial (lot 2)
 * écrivent dans SAF. Le calcul, l'habilitation et tous les contrôles sont portés par le serveur.
 */
@Injectable({ providedIn: 'root' })
export class ReconstitutionPlanService {
    private readonly base = `${environment.apiBaseUrl}/ecredit/reconstitution-plan`;
    private readonly http = inject(HttpClient);

    droits(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.base}/droits`);
    }

    apercu(agence: string, credit: string): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.base}/apercu`, { params: { agence, credit } });
    }

    exporter(agence: string, credit: string): Observable<HttpResponse<Blob>> {
        return this.http.get(`${this.base}/export`, { params: { agence, credit }, responseType: 'blob', observe: 'response' });
    }

    /** Ce que le compte SAF de digi peut faire sur PR.PR_PLAN_PAGOS (lecture du catalogue). */
    capacites(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.base}/capacites`);
    }

    journal(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.base}/journal`);
    }

    /** Pose la demande : rien n'est écrit dans SAF. */
    demander(agence: string, credit: number, motif: string): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/demandes`, { agence, credit, motif });
    }

    /** La seconde personne valide en retapant le numéro : c'est ce qui déclenche l'écriture. */
    valider(id: number, numeroConfirme: number): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/demandes/${id}/valider`, { numeroConfirme });
    }

    refuser(id: number, motif: string): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/demandes/${id}/refuser`, { motif });
    }

    /** La liste de travail : les crédits vivants sans échéancier, leur contrôle et leur dernière demande. */
    liste(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.base}/liste`);
    }

    /** Relance le contrôle de toute la liste, en tâche de fond (lecture de SAF seulement). */
    controlerListe(): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/liste/controler`, {});
    }

    ecarter(agence: string, credit: number, motif: string): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/liste/ecarter`, { agence, credit, motif });
    }

    remettre(agence: string, credit: number): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/liste/remettre`, { agence, credit });
    }

    /** Remet le plan à son état initial. */
    annuler(id: number, motif: string, numeroConfirme: number): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/demandes/${id}/annuler`, { motif, numeroConfirme });
    }
}
