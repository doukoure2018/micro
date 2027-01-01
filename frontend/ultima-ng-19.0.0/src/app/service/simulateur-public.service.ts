import { inject, Injectable } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { environment } from 'src/environments/environment';
import { IResponse } from '@/interface/response';

/** Ce que le visiteur saisit. Ni taux, ni mode, ni base : le serveur les tire du produit. */
export interface SaisiePublique {
    typeCredit: number;
    montant: number;
    dureeMois: number;
    differeMois: number;
    /** ME, BI, TR ou SE. */
    rythme: string;
    /** aaaa-mm-jj */
    miseEnPlace: string;
}

/**
 * Le simulateur de crédit de la page publique : deux adresses sans connexion. Aucune formule
 * n'est dans le navigateur, le serveur calcule avec le moteur du simulateur du personnel.
 */
@Injectable({ providedIn: 'root' })
export class SimulateurPublicService {
    private readonly base = `${environment.apiBaseUrl}/ecredit/public/simulateur`;
    private readonly http = inject(HttpClient);

    produits(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.base}/produits`);
    }

    simuler(saisie: SaisiePublique): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/echeancier`, saisie);
    }
}
