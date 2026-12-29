import { inject, Injectable } from '@angular/core';
import { HttpClient, HttpErrorResponse, HttpHeaders, HttpParams } from '@angular/common/http';
import { catchError, firstValueFrom, Observable, throwError } from 'rxjs';
import { environment } from 'src/environments/environment';
import { IResponse } from '@/interface/response';
import { VersionMobile } from '@/interface/application-mobile';

/**
 * La diffusion de l'application mobile des agents : la page publique de téléchargement d'un
 * côté, le dépôt des versions par l'administrateur de l'autre.
 *
 * Le dépôt se fait par morceaux de 4 Mo : un APK pèse plusieurs dizaines de Mo et aucune
 * requête de cette taille ne traverse la plateforme. Le serveur répond à chaque morceau par
 * le nombre d'octets qu'il détient : après une coupure, on repart de là, jamais de zéro.
 */
@Injectable({ providedIn: 'root' })
export class ApplicationMobileService {
    private readonly racine = `${environment.apiBaseUrl}/ecredit/application-mobile`;
    private readonly base = `${this.racine}/versions`;
    private readonly publique = `${environment.apiBaseUrl}/ecredit/public/application-mobile`;
    private readonly http = inject(HttpClient);

    private static readonly MORCEAU = 4 * 1024 * 1024;
    private static readonly ESSAIS = 4;

    /** L'adresse du fichier : un lien direct, pour que le navigateur du téléphone gère le téléchargement. */
    readonly lienApk = `${this.publique}/apk`;

    versionEnLigne(): Observable<IResponse> {
        // _t : la page publique ne doit jamais annoncer une version sortie du cache.
        const params = new HttpParams().set('_t', Date.now());
        return this.http.get<IResponse>(this.publique, { params }).pipe(catchError(this.handleError));
    }

    versions(): Observable<IResponse> {
        return this.http.get<IResponse>(this.base).pipe(catchError(this.handleError));
    }

    mettreEnLigne(id: number): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/${id}/mise-en-ligne`, {}).pipe(catchError(this.handleError));
    }

    retirer(id: number): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/${id}/retrait`, {}).pipe(catchError(this.handleError));
    }

    retoucher(id: number, notes: string | null, obligatoire: boolean): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.base}/${id}`, { notes, obligatoire }).pipe(catchError(this.handleError));
    }

    /** Qui a quelle version : le parc des téléphones, compte par compte. */
    parc(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.racine}/parc`).pipe(catchError(this.handleError));
    }

    /** Annonce la version en ligne à ceux qui ne sont pas à jour : notification, et SMS si demandé. */
    annoncer(id: number, sms: boolean): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.base}/${id}/annonce`, { sms }).pipe(catchError(this.handleError));
    }

    supprimer(id: number): Observable<IResponse> {
        return this.http.delete<IResponse>(`${this.base}/${id}`).pipe(catchError(this.handleError));
    }

    /**
     * Dépose un APK : ouverture, morceaux, clôture. `avancement` reçoit la part envoyée (0 à 1).
     * Rend la version telle que le serveur l'a lue dans le manifeste du fichier.
     */
    async deposer(fichier: File, notes: string | null, obligatoire: boolean, avancement: (part: number) => void): Promise<VersionMobile> {
        const ouverture = await firstValueFrom(this.http.post<IResponse>(this.base, { nomFichier: fichier.name, taille: fichier.size, notes, obligatoire }).pipe(catchError(this.handleError)));
        const id = (ouverture.data as any).id as number;
        const enTetes = new HttpHeaders({ 'Content-Type': 'application/octet-stream' });

        let position = 0;
        let echecs = 0;
        while (position < fichier.size) {
            const morceau = fichier.slice(position, position + ApplicationMobileService.MORCEAU);
            try {
                const reponse = await firstValueFrom(this.http.put<IResponse>(`${this.base}/${id}/morceaux`, morceau, { headers: enTetes, params: new HttpParams().set('position', position) }));
                // Le serveur fait foi : il dit où il en est, que le morceau ait été écrit ou déjà reçu.
                position = (reponse.data as any).recu as number;
                echecs = 0;
                avancement(position / fichier.size);
            } catch (erreur) {
                const http = erreur as HttpErrorResponse;
                // Un refus du serveur (4xx) ne se rejoue pas ; une coupure réseau, si.
                if ((http.status >= 400 && http.status < 500) || ++echecs >= ApplicationMobileService.ESSAIS) {
                    throw http.error?.message || 'Envoi interrompu : vérifiez la connexion et recommencez le dépôt';
                }
                await new Promise((reprise) => setTimeout(reprise, 1500 * echecs));
            }
        }

        const cloture = await firstValueFrom(this.http.post<IResponse>(`${this.base}/${id}/cloture`, {}).pipe(catchError(this.handleError)));
        return (cloture.data as any).version as VersionMobile;
    }

    private handleError(erreur: HttpErrorResponse): Observable<never> {
        if (erreur.error instanceof ErrorEvent) {
            return throwError(() => `Erreur client : ${erreur.error.message}`);
        }
        return throwError(() => erreur.error?.message || `Erreur ${erreur.status}`);
    }
}
