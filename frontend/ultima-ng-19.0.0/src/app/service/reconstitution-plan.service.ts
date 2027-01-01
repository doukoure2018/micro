import { HttpClient, HttpResponse } from '@angular/common/http';
import { inject, Injectable } from '@angular/core';
import { Observable } from 'rxjs';
import { environment } from 'src/environments/environment';
import { IResponse } from '@/interface/response';
import { SourceEcheances } from '@/interface/reconstitution-plan';

/**
 * Reconstitution du plan de paiement d'un crédit de SAF, lot 1 : l'aperçu. Trois lectures,
 * aucune écriture ; le calcul est fait par le serveur, qui vérifie aussi l'habilitation.
 */
@Injectable({ providedIn: 'root' })
export class ReconstitutionPlanService {
    private readonly base = `${environment.apiBaseUrl}/ecredit/reconstitution-plan`;
    private readonly http = inject(HttpClient);

    droits(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.base}/droits`);
    }

    apercu(agence: string, credit: string, echeances: SourceEcheances): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.base}/apercu`, { params: { agence, credit, echeances } });
    }

    exporter(agence: string, credit: string, echeances: SourceEcheances): Observable<HttpResponse<Blob>> {
        return this.http.get(`${this.base}/export`, { params: { agence, credit, echeances }, responseType: 'blob', observe: 'response' });
    }
}
