import { FiltresMembresAnomalie } from '@/interface/membre-anomalie';
import { inject, Injectable } from '@angular/core';
import { StorageService } from './storage.service';
import { HttpClient, HttpErrorResponse, HttpHeaders, HttpParams } from '@angular/common/http';
import { JwtHelperService } from '@auth0/angular-jwt';
import { catchError, map, Observable, tap, throwError, of } from 'rxjs';
import { IResponse } from '@/interface/response';
import { BrouillonRapport } from '@/interface/rapport-mensuel';
import { DonneesSaf } from '@/interface/donnees-saf';
import { shareReplay } from 'rxjs/operators';
import { IUser } from '@/interface/user';
import { Key } from '@/enum/cache.key';
import { IAuthentication } from '@/interface/IAuthentication';
import { environment } from 'src/environments/environment';
import { ProcessCreditInd } from '@/interface/process.credit.ind';
import { Appreciation } from '@/interface/appreciation';
import { CreditRequest } from '@/interface/creditRequest';
import { Delegation } from '@/interface/delegation';
import { Agence } from '@/interface/agence';
import { MotifAnalyse } from '@/interface/motif.analyse';
import { DemandeUpdateRequest } from '@/interface/DemandeUpdateRequest';
import { CreateStockDto } from '@/interface/CreateStockDto';
import { DemandeIndividuel } from '@/interface/demande-individuel.interface';
import { Avis } from '@/interface/avis';
import { PersonnePhysique } from '@/interface/personnePhysique';
import { ArreteCaisse } from '@/interface/arrete-caisse';
import { FiltresCreditsClotures } from '@/interface/credit-cloture-reste-du';

/** Filtres de l'etat TT1 (echeances de la periode). */
/**
 * Filtres de l'ecran « Credits octroyes ». Les trois identifiants sont ceux de la descente
 * delegation → agence → point de service ; le serveur les verifie contre le perimetre du
 * compte, ils ne font donc que RESSERRER ce que l'on a deja le droit de voir.
 */
export interface FiltresCreditsOctroyes {
    niveau?: string;
    delegationId?: number | null;
    agenceId?: number | null;
    posId?: number | null;
    du?: string | null;
    au?: string | null;
    recherche?: string | null;
}

export interface FiltresTT1 {
    du: string;
    au: string;
    etat: string;
    codAgencia?: string | null;
    agenceId?: number | null;
    delegationId?: number | null;
    recherche?: string | null;
}

@Injectable()
export class UserService {
    private readonly server: string = environment.apiBaseUrl;
    private readonly authorizationServer: string = environment.authServer;

    private jwt = new JwtHelperService();
    private storage = inject(StorageService);
    private http = inject(HttpClient);

    constructor() {}

    login(credentials: { username: string; password: string }) {
        return this.http.post<IResponse>(`${environment.authServer}/api/login`, credentials, {
            headers: new HttpHeaders({
                'Content-Type': 'application/json'
            }),
            withCredentials: true
        });
    }

    register$ = (user: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/register`, user).pipe(tap(console.log), catchError(this.handleError));

    verifyAccountToken$ = (token: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/verify/account?token=${token}`).pipe(tap(console.log), catchError(this.handleError));

    resetPassword$ = (form: FormData) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/resetpassword`, form).pipe(tap(console.log), catchError(this.handleError));

    verifyPasswordToken$ = (token: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/verify/password?token=${token}`).pipe(tap(console.log), catchError(this.handleError));

    createNewPassword$ = (request: { userUuid: string; token: string; password: string; confirmPassword: string }) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/resetpassword/reset`, request).pipe(tap(console.log), catchError(this.handleError));

    validateCode$ = (form: FormData) => <Observable<IAuthentication>>this.http.post<IAuthentication>(`${this.authorizationServer}/oauth2/token`, form).pipe(tap(console.log), catchError(this.handleError));

    getInstanceUser$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/instanceUser`).pipe(tap(console.log), catchError(this.handleError));

    // ── Page « Mon profil » : contacts et vérification par code (V172) ──
    // Tout porte sur l'utilisateur connecté : aucune de ces routes ne prend d'identifiant.
    /** Corriger le numéro de membre d'un dossier : le serveur vérifie le nouveau numéro contre SAF (V185). */
    corrigerNumeroMembre$ = (demandeId: number, numero: string, motif?: string): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/ecredit/membres/dossiers/${demandeId}/numero`, { numero, motif }).pipe(catchError(this.handleError));

    profilContacts$ = (): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/user/profil/contacts`).pipe(catchError(this.handleError));

    demanderCodeContact$ = (canal: 'EMAIL' | 'SMS', destination: string): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/user/profil/contacts/code`, { canal, destination }).pipe(catchError(this.handleError));

    confirmerCodeContact$ = (canal: 'EMAIL' | 'SMS', code: string): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/user/profil/contacts/confirmation`, { canal, code }).pipe(catchError(this.handleError));

    contactsEquipe$ = (): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/user/profil/contacts/equipe`).pipe(catchError(this.handleError));

    saisirContactAgent$ = (agentUserId: number, canal: 'EMAIL' | 'SMS', valeur: string): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/user/profil/contacts/equipe/saisie`, { agentUserId, canal, valeur }).pipe(catchError(this.handleError));

    profile$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/profile`).pipe(tap(console.log), catchError(this.handleError));

    getAllCreditos$ = (codCliente: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/seachCreditos/${codCliente}`).pipe(tap(console.log), catchError(this.handleError));

    getAllPlanPagosByCreditos$ = (numCredito: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/getPlanPagos/${numCredito}`).pipe(tap(console.log), catchError(this.handleError));

    // Synthese DG : anciennete du membre (date d'adhesion) + comptes d'epargne (soldes SAF)
    getAgriInfo$ = (codCliente: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/agri-info/${codCliente}`).pipe(catchError(this.handleError));

    getComptesClient$ = (codCliente: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/comptes/${codCliente}`).pipe(catchError(this.handleError));

    getHistoCreditsSaf$ = (codCliente: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/histo-credits-saf/${codCliente}`).pipe(catchError(this.handleError));

    // Flux mouvements (depots/retraits) des comptes d'epargne — synthese DG
    getMouvementsResume$ = (codCliente: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/mouvements-resume/${codCliente}`).pipe(catchError(this.handleError));

    getMouvementsCompte$ = (numCuenta: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/mouvements-compte/${numCuenta}`).pipe(catchError(this.handleError));

    // Reseau geolocalise des points de vente (SUPER_ADMIN import/export + carte)
    importReseau$ = (file: File) => {
        const fd = new FormData();
        fd.append('file', file);
        return <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/reseau/import`, fd).pipe(catchError(this.handleError));
    };

    exportReseau$ = () => this.http.get(`${this.server}/user/reseau/export`, { responseType: 'blob' });

    getReseauPoints$ = (delegation?: string, type?: string) => {
        const q: string[] = [];
        if (delegation) q.push(`delegation=${encodeURIComponent(delegation)}`);
        if (type) q.push(`type=${encodeURIComponent(type)}`);
        const qs = q.length ? `?${q.join('&')}` : '';
        return <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/reseau/points${qs}`).pipe(catchError(this.handleError));
    };

    // Soumission publique d'un point (lien WhatsApp, GPS auto) + moderation SUPER_ADMIN
    soumettrePoint$ = (dto: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/reseau/public/soumettre`, dto).pipe(catchError(this.handleError));

    getSoumissions$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/reseau/soumissions`).pipe(catchError(this.handleError));

    validerSoumission$ = (id: number, localisation?: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/reseau/soumissions/${id}/valider`, localisation || {}).pipe(catchError(this.handleError));

    rejeterSoumission$ = (id: number) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/reseau/soumissions/${id}/rejeter`, {}).pipe(catchError(this.handleError));
    // Mise en place analyse de credit
    addPromoteur$ = (promoteurData: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addPromoteur`, promoteurData).pipe(tap(console.log), catchError(this.handleError));
    addEntreprise$ = (entrepriseData: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addEntreprise`, entrepriseData).pipe(tap(console.log), catchError(this.handleError));
    addBillanPersonnel$ = (bilanPersonnel: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addBillanPersonnel`, bilanPersonnel).pipe(tap(console.log), catchError(this.handleError));
    addBilanEntreprise$ = (bilanEntreprise: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addBillanEntreprise`, bilanEntreprise).pipe(tap(console.log), catchError(this.handleError));
    addResultatBrutActuel$ = (compteExploitation: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addResultatBrutActuel`, compteExploitation).pipe(tap(console.log), catchError(this.handleError));
    addResultatBrutPrevisionnel$ = (compteExploitation: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addResultatBrutPrevisionnel`, compteExploitation).pipe(tap(console.log), catchError(this.handleError));

    updateChargesActuelles$ = (compteExploitation: any) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/updateChargesActuelles`, compteExploitation).pipe(tap(console.log), catchError(this.handleError));

    updateChargesPrevisionnelles$ = (compteExploitation: any) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/updateChargesPrevisionnelles`, compteExploitation).pipe(tap(console.log), catchError(this.handleError));

    addDemandeCredit$ = (demandeCreditData: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addDemandeCredit`, demandeCreditData).pipe(tap(console.log), catchError(this.handleError));

    submitCompleteDemande$ = (demande: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/submitCompleteDemande`, demande).pipe(tap(console.log), catchError(this.handleError));

    // fin Mise en place analyse de credit

    listUser$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/list`).pipe(tap(console.log), catchError(this.handleError));

    listRoles$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/roles`).pipe(tap(console.log), catchError(this.handleError));

    createAccount$ = (user: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/createAccount`, user).pipe(tap(console.log), catchError(this.handleError));

    searchClientes$ = (codeMembre: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/search?query=${codeMembre}`).pipe(tap(console.log), catchError(this.handleError));

    getTypeCreditos$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ebanking/typeCredit`).pipe(tap(console.log), catchError(this.handleError));

    //addDemandeInd$ = (demandeIndividuel: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addDemandeInd`, demandeIndividuel).pipe(tap(console.log), catchError(this.handleError));

    getAllAgencesByDelegationId$ = (delegationId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ebanking/agences/${delegationId}`).pipe(tap(console.log), catchError(this.handleError));

    getAllPointVenteByAgenceId$ = (agenceId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/listPointVenteByAgence/${agenceId}`).pipe(tap(console.log), catchError(this.handleError));

    getAllDemandeAttente$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/attente`).pipe(tap(console.log), catchError(this.handleError));

    updateDemandeIndividuel$ = (statut: string, codUsuarios: string, demandeindividuel_id: number) =>
        <Observable<IResponse>>this.http.patch<IResponse>(`${this.server}/ecredit/update/${statut}/${codUsuarios}/${demandeindividuel_id}`, {}).pipe(tap(console.log), catchError(this.handleError));

    getDetailDemandeIndividuel$ = (demandeindividuel_id: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/detail/${demandeindividuel_id}`).pipe(tap(console.log), catchError(this.handleError));

    getListUsuariosByCodAgencia$ = (codAgencia: string, codPuesto: string, indActivo: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/getListUsuariosByCodAgencia/${codAgencia}/${codPuesto}/${indActivo}`).pipe(tap(console.log), catchError(this.handleError));

    getInformationAgence$ = (agenceId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ebanking/agence/${agenceId}`).pipe(tap(console.log), catchError(this.handleError));

    //getInfoPointService$ = (pointvente_id: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ebanking/pointvente/${pointvente_id}`).pipe(tap(console.log), catchError(this.handleError));

    getAllDemandeCreditByDate$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/selection`).pipe(tap(console.log), catchError(this.handleError));

    // add document pour la selection
    addDocuments$ = (demandeindividuelId: number, formData: FormData) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/image/${demandeindividuelId}`, formData).pipe(tap(console.log), catchError(this.handleError));

    getAllDocuments$ = (demandeindividuelId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/images/${demandeindividuelId}`).pipe(tap(console.log), catchError(this.handleError));

    deleteDocument$ = (selection_id: number, demandeindividuel_id: number) =>
        <Observable<IResponse>>this.http.delete<IResponse>(`${this.server}/ecredit/${selection_id}/${demandeindividuel_id}/delecteDocument`).pipe(tap(console.log), catchError(this.handleError));

    existNumeroMembre$ = (numeroMembre: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/existNumeroMembre/${numeroMembre}`).pipe(tap(console.log), catchError(this.handleError));

    addFicherSignaletique$ = (individuel: any, numeroMembre: string) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addIndividuel/${numeroMembre}`, individuel).pipe(tap(console.log), catchError(this.handleError));

    getLastDemandeInd$ = (numeroMembre: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/lastDemandeInd/${numeroMembre}`).pipe(tap(console.log), catchError(this.handleError));

    startCredit$ = (numeroMembre: string) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/startCredit/${numeroMembre}`, {}).pipe(tap(console.log), catchError(this.handleError));

    getInstanceCredit$ = (numeroMembre: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/credit/${numeroMembre}`).pipe(tap(console.log), catchError(this.handleError));

    processCreditInd$ = (referenceCredit: string, creditProcessParams: ProcessCreditInd, individuelId: number) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/process-credit/${referenceCredit}}/${individuelId}`, creditProcessParams).pipe(tap(console.log), catchError(this.handleError));

    getListCreditEnAttente$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/listCredit`).pipe(tap(console.log), catchError(this.handleError));

    viewInstanceCredit$ = (referenceCredit: string, numeroMembre: string, userId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/viewCredit/${referenceCredit}/${numeroMembre}/${userId}`).pipe(tap(console.log), catchError(this.handleError));

    addNoteProfile$ = (referenceCredit: string, noteProfile: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addNoteProfile/${referenceCredit}`, noteProfile).pipe(tap(console.log), catchError(this.handleError));

    addNoteAnalyse$ = (referenceCredit: string, noteAnalyse: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addNoteAnalyse/${referenceCredit}`, noteAnalyse).pipe(tap(console.log), catchError(this.handleError));

    addNoteGarantie$ = (referenceCredit: string, noteGarantie: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addNoteGarantie/${referenceCredit}`, noteGarantie).pipe(tap(console.log), catchError(this.handleError));

    calculateNotesAndUpdateCredit(threshold: number, appreciation: Appreciation) {
        return this.http.post<IResponse>(`${this.server}/ecredit/calculate/${threshold}`, appreciation).pipe(catchError(this.handleError));
    }

    detailCreditInd$ = (referenceCredit: string, numeroMembre: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/viewDetailCredit/${referenceCredit}/${numeroMembre}`).pipe(tap(console.log), catchError(this.handleError));

    startMiseEnPlaceCredit$ = (referenceCredit: string, numeroMembre: string, userId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/startInsertingCredit/${referenceCredit}/${numeroMembre}/${userId}`).pipe(tap(console.log), catchError(this.handleError));

    miseEnPlaceCredit$ = (referenceCredit: string, request: CreditRequest) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/processInsertingCredit/${referenceCredit}`, request).pipe(tap(console.log), catchError(this.handleError));

    updateInfoCredit$ = (referenceCredit: string) => <Observable<IResponse>>this.http.patch<IResponse>(`${this.server}/ecredit/updateStateCredit/${referenceCredit}`, {}).pipe(tap(console.log), catchError(this.handleError));

    // Delegation
    addDelegation$ = (delegationForm: Delegation) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/addDelegation`, delegationForm).pipe(tap(console.log), catchError(this.handleError));

    getDelegationById$ = (id_delegation: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/delegation/${id_delegation}`).pipe(tap(console.log), catchError(this.handleError));

    getAllDelegation$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/getAllDelegations`).pipe(tap(console.log), catchError(this.handleError));

    // Agence

    addAgence$ = (agenceForm: Agence) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/addAgence`, agenceForm).pipe(tap(console.log), catchError(this.handleError));

    getAllAgenceByDelegationId$ = (delegationId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/getAllAgences/${delegationId}`).pipe(tap(console.log), catchError(this.handleError));

    getAgenceById$ = (agence_id: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/agence/${agence_id}`).pipe(tap(console.log), catchError(this.handleError));

    //Point de service
    addPointeVente$ = (pointVenteForm: Agence) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/user/addPointVente`, pointVenteForm).pipe(tap(console.log), catchError(this.handleError));

    getAllPointventesByAgenceId$ = (agence_id: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/getAllPointVentes/${agence_id}`).pipe(tap(console.log), catchError(this.handleError));

    getPointVenteById$ = (idPs: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/pointvente/${idPs}`).pipe(tap(console.log), catchError(this.handleError));

    getUserSaf$ = (codUser: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/user/getUserSaf/${codUser}`).pipe(tap(console.log), catchError(this.handleError));

    listAnalyseCreditsEncours$ = (statut: string, userId?: number): Observable<IResponse> => {
        // Construire l'URL de base
        let url = `${this.server}/ecredit/getAllCreditOngoing/${statut}`;

        // Ajouter userId seulement s'il est valide
        if (userId && !isNaN(userId) && userId > 0) {
            url += `?userId=${userId}`;
        }

        return this.http.get<IResponse>(url).pipe(
            tap((response) => console.log('Réponse analyse crédits:', response)),
            catchError(this.handleError)
        );
    };

    obtenirResumeCredit$ = (demandeCreditId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/resumeCredit/${demandeCreditId}`).pipe(tap(console.log), catchError(this.handleError));

    // Synthèse de l'analyse financière (Bilan d'activité)
    /** V152 : proposition de l'agent (montant, durée, périodicité, taux) ; nombre d'échéances et traite calculés par le serveur. */
    enregistrerPropositionAnalyse$ = (demandeIndividuelId: number, body: { montantPropose: number; dureeProposee: number; periodiciteProposee: string; tauxInteretPropose: number }) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/bilan_finance/proposition/${demandeIndividuelId}`, body).pipe(catchError(this.handleError));
    /** V152 : supprime la proposition de l'agent -> les valeurs proposées reprennent celles de la demande. */
    reprendreDemandePropositionAnalyse$ = (demandeIndividuelId: number) =>
        <Observable<IResponse>>this.http.delete<IResponse>(`${this.server}/ecredit/bilan_finance/proposition/${demandeIndividuelId}`).pipe(catchError(this.handleError));
    getSyntheseAnalyseFinanciere$ = (demandeIndividuelId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/bilan_finance/synthese/demande/${demandeIndividuelId}`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Récupère uniquement les personnes caution d'une demande, sans dépendre d'une synthèse.
     * Utile pour les petits crédits (< 50M) qui n'ont pas de bilan/synthèse.
     */
    getPersonnesCautionByDemande$ = (demandeId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/bilan_finance/personnes-caution/${demandeId}`).pipe(catchError(this.handleError));

    startNewDemandeInd$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/newDemandeInd`).pipe(tap(console.log), catchError(this.handleError));

    getInfoAdministrative$ = (delegationId: number, agenceId: number, pointVenteId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/info/${delegationId}/${agenceId}/${pointVenteId}`).pipe(tap(console.log), catchError(this.handleError));

    // Get Information Credit Detailed
    getCreditDataDetailed$ = (referenceCredit: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/get-credit-detailed/${referenceCredit}`).pipe(tap(console.log), catchError(this.handleError));

    updateCreditDataPartial$ = (referenceCredit: string, individuelId: number, creditProcessParams: ProcessCreditInd) =>
        <Observable<IResponse>>this.http.patch<IResponse>(`${this.server}/ecredit/update-credit-partial/${referenceCredit}/${individuelId}`, creditProcessParams).pipe(tap(console.log), catchError(this.handleError));

    addMotifAnalyse$ = (motifAnalyse: MotifAnalyse, demandeCreditId: number) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addMotif/${demandeCreditId}`, motifAnalyse).pipe(tap(console.log), catchError(this.handleError));

    obtenirAnalyseCompleteCredit$ = (demandeCreditId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/analyseComplete/${demandeCreditId}`).pipe(tap(console.log), catchError(this.handleError));

    updateAnalyseComplet$ = (demandeUpdateRequest: DemandeUpdateRequest) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/analyseComplet/update`, demandeUpdateRequest).pipe(tap(console.log), catchError(this.handleError));

    // Services pour la gestion des stocks
    createStock$ = (stockDto: CreateStockDto) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/stock`, stockDto).pipe(tap(console.log), catchError(this.handleError));

    updateStock$ = (idCmd: number, stockDto: any) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/stock/${idCmd}`, stockDto).pipe(tap(console.log), catchError(this.handleError));

    updateStockStatus$ = (idCmd: number, statusDto: any) => <Observable<IResponse>>this.http.patch<IResponse>(`${this.server}/ecredit/stock/${idCmd}/status`, statusDto).pipe(tap(console.log), catchError(this.handleError));

    getAllStockEncours$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/stock/encours`).pipe(tap(console.log), catchError(this.handleError));

    getAllStock$ = (page: number = 0, size: number = 10) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/stock?page=${page}&size=${size}`).pipe(tap(console.log), catchError(this.handleError));

    getStockById$ = (idCmd: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/stock/${idCmd}`).pipe(tap(console.log), catchError(this.handleError));

    getStockByUser$ = (userId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/stock/user/${userId}`).pipe(tap(console.log), catchError(this.handleError));

    getStockStatistics$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/stock/statistics`).pipe(tap(console.log), catchError(this.handleError));

    approveStock$ = (idCmd: number, traitePar: number, observations?: string) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/stock/${idCmd}/approve?traitePar=${traitePar}${observations ? '&observations=' + observations : ''}`, {}).pipe(tap(console.log), catchError(this.handleError));

    rejectStock$ = (idCmd: number, traitePar: number, motif: string, observations?: string) =>
        <Observable<IResponse>>(
            this.http.post<IResponse>(`${this.server}/ecredit/stock/${idCmd}/reject?traitePar=${traitePar}&motif=${motif}${observations ? '&observations=' + observations : ''}`, {}).pipe(tap(console.log), catchError(this.handleError))
        );

    getStockEncoursByDelegation$ = (delegationId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/stock/encours/${delegationId}`).pipe(tap(console.log), catchError(this.handleError));

    getCategoriesStock$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/listCategorieStock`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Valider une commande
     */
    validateCommand(idCmd: number, observations?: string): Observable<any> {
        const body = {
            stateValidation: 'VALIDER',
            observations: observations || null
        };

        return this.http.put(`${this.server}/ecredit/update/stock/${idCmd}`, body);
    }

    /**
     * Rejeter une commande
     */
    rejectCommand(idCmd: number, motif: string, observations?: string): Observable<any> {
        const body = {
            stateValidation: 'REJETER',
            motif: motif,
            observations: observations || null
        };

        return this.http.put(`${this.server}/ecredit/update/stock/${idCmd}`, body);
    }

    /**
     * Alternative: Endpoints séparés si vous les préférez
     */
    validateCommandDirect(idCmd: number, observations?: string): Observable<any> {
        const body = observations ? { observations } : {};
        return this.http.put(`${this.server}/ecredit/validate/${idCmd}`, body);
    }

    rejectCommandDirect(idCmd: number, motif: string, observations?: string): Observable<any> {
        const body = {
            motif: motif,
            observations: observations || null
        };
        return this.http.put(`${this.server}/ecredit/reject/${idCmd}`, body);
    }

    // Analyse de credit
    getDossierCredit$ = (dossierId: number): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/dossiers/${dossierId}`).pipe(tap(console.log), catchError(this.handleError));

    getClient$ = (clientId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/clients/${clientId}`).pipe(tap(console.log), catchError(this.handleError));

    getClients$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/clients`).pipe(tap(console.log), catchError(this.handleError));

    createClient$ = (clientData: any) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/clients`, clientData).pipe(tap(console.log), catchError(this.handleError));
    // Prévisions de trésorerie

    // ✅ Initialiser les prévisions pour un dossier
    initializePrevisions$ = (dossierId: number, nbMois: number = 12): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/ecredit/dossiers/${dossierId}/previsions/init?nbMois=${nbMois}`, {}).pipe(tap(console.log), catchError(this.handleError));

    // ✅ Récupérer UNE prévision par son ID
    getPrevisionById$ = (previsionId: number): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/previsions/${previsionId}`).pipe(tap(console.log), catchError(this.handleError));

    getPrevisionsTresorerie$ = (dossierId: number): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/dossiers/${dossierId}/previsions`).pipe(tap(console.log), catchError(this.handleError));

    updatePrevisionsTresorerie$ = (dossierId: number, previsionData: any) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/previsions/${dossierId}`, previsionData).pipe(tap(console.log), catchError(this.handleError));

    importPrevisionsTresorerie$ = (dossierId: number, formData: FormData) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/previsions/${dossierId}/import`, formData).pipe(tap(console.log), catchError(this.handleError));

    exportPrevisionsTresorerie$ = (dossierId: number) => <Observable<Blob>>this.http.get(`${this.server}/ecredit/previsions/${dossierId}/export`, { responseType: 'blob' }).pipe(catchError(this.handleError));

    analyserCapaciteRemboursement$ = (dossierId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/previsions/${dossierId}/analyse`).pipe(tap(console.log), catchError(this.handleError));

    getCategoriesEncaissement$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/categories/encaissement`).pipe(tap(console.log), catchError(this.handleError));

    getCategoriesDecaissement$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/categories/decaissement`).pipe(tap(console.log), catchError(this.handleError));

    // user.service.ts
    savePrevisionsTresorerie$ = (dossierId: number, previsions: any): Observable<IResponse> => {
        if (!dossierId || dossierId === 0) {
            return throwError(() => new Error('ID du dossier invalide'));
        }

        return this.http.post<IResponse>(`${this.server}/ecredit/dossiers/${dossierId}/previsions`, previsions).pipe(tap(console.log), catchError(this.handleError));
    };

    // Créer un dossier de crédit
    createDossierCredit$ = (dossierData: any): Observable<IResponse> => this.http.post<IResponse>(`${this.server}/ecredit/dossiers`, dossierData).pipe(tap(console.log), catchError(this.handleError));
    // Récupérer les dossiers d'un client
    getDossiersByClient$ = (clientId: number): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/clients/${clientId}/dossiers`).pipe(tap(console.log), catchError(this.handleError));
    // Récupérer les lignes d'encaissement
    getLignesEncaissement$ = (previsionId: number): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/previsions/${previsionId}/encaissements`).pipe(tap(console.log), catchError(this.handleError));

    // Récupérer les lignes de décaissement
    getLignesDecaissement$ = (previsionId: number): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/previsions/${previsionId}/decaissements`).pipe(tap(console.log), catchError(this.handleError));

    saveEncaissements$ = (previsionId: number, lignes: any[]): Observable<IResponse> => this.http.post<IResponse>(`${this.server}/ecredit/previsions/${previsionId}/encaissements`, lignes).pipe(tap(console.log), catchError(this.handleError));

    saveDecaissements$ = (previsionId: number, lignes: any[]): Observable<IResponse> => this.http.post<IResponse>(`${this.server}/ecredit/previsions/${previsionId}/decaissements`, lignes).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Créer une nouvelle demande individuelle avec garanties
     * Utilise la procédure stockée pour insérer la demande et ses garanties
     * @param demandeIndividuel - Objet contenant toutes les informations de la demande et les garanties
     * @returns Observable<IResponse> avec l'ID de la demande créée
     */
    addDemandeIndWithGaranties$ = (demandeIndividuel: DemandeIndividuel): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/ecredit/addDemandeInd`, demandeIndividuel).pipe(
            tap((response) => {
                console.log('Demande avec garanties créée:', response);
                if (response.data && response.data.demandeId) {
                    console.log('ID de la demande créée:', response.data.demandeId);
                }
            }),
            catchError(this.handleError)
        );

    /**
     * Récupérer une demande individuelle avec toutes ses garanties
     * @param demandeId - ID de la demande à récupérer
     * @returns Observable<IResponse> contenant la demande complète avec ses garanties
     */
    getDemandeWithGaranties$ = (demandeId: number): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/ecredit/${demandeId}`).pipe(
            tap((response) => {
                console.log('Demande avec garanties récupérée:', response);
                if (response.data && response.data.demandeIndividuel) {
                    const garanties = response.data.demandeIndividuel.garanties;
                    console.log(`Nombre de garanties: ${garanties ? garanties.length : 0}`);
                }
            }),
            catchError(this.handleError)
        );

    /**
     * Récupérer toutes les demandes en attente avec leurs garanties
     * @param agenceId - ID de l'agence (optionnel)
     * @param pointventeId - ID du point de vente (optionnel)
     * @returns Observable<IResponse> contenant la liste des demandes
     */
    getDemandesEnAttenteWithGaranties$ = (agenceId?: number, pointventeId?: number): Observable<IResponse> => {
        let url = `${this.server}/ecredit/demandes/attente`;
        const params: string[] = [];

        if (agenceId) {
            params.push(`agenceId=${agenceId}`);
        }
        if (pointventeId) {
            params.push(`pointventeId=${pointventeId}`);
        }

        if (params.length > 0) {
            url += `?${params.join('&')}`;
        }

        return this.http.get<IResponse>(url).pipe(
            tap((response) => console.log('Demandes en attente avec garanties:', response)),
            catchError(this.handleError)
        );
    };

    /**
     * Mettre à jour le statut d'une demande avec garanties
     * @param demandeId - ID de la demande
     * @param statut - Nouveau statut
     * @param codUsuarios - Code de l'utilisateur effectuant la mise à jour
     * @returns Observable<IResponse>
     */
    updateStatutDemandeWithGaranties$ = (demandeId: number, statut: string, codUsuarios: string): Observable<IResponse> =>
        this.http.put<IResponse>(`${this.server}/ecredit/demandes/${demandeId}/statut?statut=${statut}&codUsuarios=${codUsuarios}`, {}).pipe(
            tap((response) => console.log('Statut de la demande mis à jour:', response)),
            catchError(this.handleError)
        );

    /**
     * Valider une demande avec ses garanties
     * @param demandeId - ID de la demande à valider
     * @returns Observable<IResponse>
     */
    validerDemandeWithGaranties$ = (demandeId: number): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/ecredit/demandes/${demandeId}/valider`, {}).pipe(
            tap((response) => console.log('Demande validée:', response)),
            catchError(this.handleError)
        );

    /**
     * Rejeter une demande avec ses garanties
     * @param demandeId - ID de la demande à rejeter
     * @param motif - Motif du rejet
     * @returns Observable<IResponse>
     */
    rejeterDemandeWithGaranties$ = (demandeId: number, motif: string): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/ecredit/demandes/${demandeId}/rejeter`, { motif }).pipe(
            tap((response) => console.log('Demande rejetée:', response)),
            catchError(this.handleError)
        );

    /**
     * Obtenir les statistiques des garanties par type
     * @returns Observable<IResponse>
     */
    getStatistiquesGaranties$ = (): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/ecredit/demandes/statistiques/garanties`).pipe(
            tap((response) => console.log('Statistiques des garanties:', response)),
            catchError(this.handleError)
        );

    /**
     * Rechercher des demandes avec garanties par critères
     * @param criteres - Objet contenant les critères de recherche
     * @returns Observable<IResponse>
     */
    searchDemandesWithGaranties$ = (criteres: { numeroMembre?: string; typeGarantie?: string; montantMin?: number; montantMax?: number; dateDebut?: string; dateFin?: string; statut?: string }): Observable<IResponse> => {
        const params = new URLSearchParams();
        Object.keys(criteres).forEach((key) => {
            const value = criteres[key as keyof typeof criteres];
            if (value !== undefined && value !== null && value !== '') {
                params.append(key, value.toString());
            }
        });

        return this.http.get<IResponse>(`${this.server}/ecredit/demandes/search?${params.toString()}`).pipe(
            tap((response) => console.log('Résultats de recherche:', response)),
            catchError(this.handleError)
        );
    };

    /**
     * Exporter les demandes avec garanties en Excel
     * @param filtres - Filtres à appliquer pour l'export
     * @returns Observable<Blob>
     */
    exportDemandesWithGaranties$ = (filtres?: { dateDebut?: string; dateFin?: string; statut?: string; agenceId?: number }): Observable<Blob> => {
        const params = new URLSearchParams();
        if (filtres) {
            Object.keys(filtres).forEach((key) => {
                const value = filtres[key as keyof typeof filtres];
                if (value !== undefined && value !== null) {
                    params.append(key, value.toString());
                }
            });
        }

        return this.http.get(`${this.server}/ecredit/demandes/export?${params.toString()}`, { responseType: 'blob' }).pipe(
            tap(() => console.log('Export des demandes généré')),
            catchError(this.handleError)
        );
    };

    /**
     * Obtenir l'historique d'une demande avec garanties
     * @param demandeId - ID de la demande
     * @returns Observable<IResponse>
     */
    getHistoriqueDemandeWithGaranties$ = (demandeId: number): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/ecredit/demandes/${demandeId}/historique`).pipe(
            tap((response) => console.log('Historique de la demande:', response)),
            catchError(this.handleError)
        );

    /**
     * Modifier les garanties d'une demande existante
     * @param demandeId - ID de la demande
     * @param garanties - Nouvelles garanties
     * @returns Observable<IResponse>
     */
    updateGarantiesDemande$ = (demandeId: number, garanties: any[]): Observable<IResponse> =>
        this.http.put<IResponse>(`${this.server}/ecredit/demandes/${demandeId}/garanties`, { garanties }).pipe(
            tap((response) => console.log('Garanties mises à jour:', response)),
            catchError(this.handleError)
        );

    /**
     * Calculer la capacité d'emprunt basée sur les garanties
     * @param garanties - Liste des garanties
     * @returns Observable<IResponse>
     */
    calculerCapaciteEmprunt$ = (garanties: any[]): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/ecredit/demandes/calculer-capacite`, { garanties }).pipe(
            tap((response) => console.log("Capacité d'emprunt calculée:", response)),
            catchError(this.handleError)
        );

    /**
     * @deprecated Utiliser addDemandeIndWithGaranties$ à la place
     * Ancienne méthode conservée pour compatibilité
     */
    addDemandeInd$ = (demandeIndividuel: any): Observable<IResponse> => {
        console.warn('addDemandeInd$ est déprécié. Utilisez addDemandeIndWithGaranties$ à la place.');
        return this.addDemandeIndWithGaranties$(demandeIndividuel);
    };

    /**
     * Récupérer toutes les demandes avec garanties selon les critères
     * @param agenceId - ID de l'agence (optionnel)
     * @param pointVenteId - ID du point de vente (optionnel)
     * @returns Observable<IResponse> contenant la liste des demandes avec leurs garanties
     */
    /** V148 : scope EN_COURS (dossiers en traitement) | CLOTURES (approuvés niveau final ou rejetés) | TOUS. */
    getAllDemandesWithGaranties$ = (agenceId?: number, pointVenteId?: number, scope: 'EN_COURS' | 'CLOTURES' | 'TOUS' = 'TOUS'): Observable<IResponse> => {
        let url = `${this.server}/ecredit/all-with-garanties`;
        const params: string[] = [`scope=${scope}`];

        if (agenceId) {
            params.push(`agenceId=${agenceId}`);
        }
        if (pointVenteId) {
            params.push(`pointVenteId=${pointVenteId}`);
        }

        if (params.length > 0) {
            url += `?${params.join('&')}`;
        }

        return this.http.get<IResponse>(url).pipe(
            tap((response) => {
                console.log('Toutes les demandes avec garanties récupérées:', response);
                if (response.data && response.data.demandeAttentes) {
                    console.log(`Nombre total de demandes: ${response.data.count}`);
                }
            }),
            catchError(this.handleError)
        );
    };

    /**
     * Créer un nouvel avis
     */
    createAvis$(avis: Avis): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.server}/ecredit/avis`, avis).pipe(catchError(this.handleError));
    }

    // ── Lots de corrections importés par le DA (V230) ──
    /** DSIG : repasse les fiches « à corriger » des lots ouverts au contrôle SAF ; sans appliquer, simulation. */
    controleSafLotsCorrections$ = (appliquer: boolean) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/corrections/lots/controle-saf?appliquer=${appliquer}`, {}).pipe(catchError(this.handleError));
    monLotCorrections$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/corrections/lots/mon-lot`).pipe(catchError(this.handleError));
    /** DSIG : relance la photo SAF du stock d'anomalies (si absente aujourd'hui) et le score des DA (V239). */
    recalculerScoreDaCorrections$ = () => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/corrections/lots/score-da/recalculer`, {}).pipe(catchError(this.handleError));
    analyserLotCorrections$ = (file: File) => {
        const fd = new FormData();
        fd.append('file', file);
        return <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/corrections/lots/analyser`, fd).pipe(catchError(this.handleError));
    };
    importerLotCorrections$ = (file: File) => {
        const fd = new FormData();
        fd.append('file', file);
        return <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/corrections/lots`, fd).pipe(catchError(this.handleError));
    };
    fichesLotCorrections$ = (lotId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/corrections/lots/${lotId}/fiches`).pipe(catchError(this.handleError));
    ecarterFicheLot$ = (ficheId: number, motif: string, commentaire: string) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/corrections/lots/fiches/${ficheId}/ecarter`, { motif, commentaire }).pipe(catchError(this.handleError));
    correctionsAFaire$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/corrections/lots/a-faire`).pipe(catchError(this.handleError));
    private parametresSuiviCorrections(f: { delegationId: number | null; agenceId: number | null; tous: boolean }): string {
        const q: string[] = [`tous=${f.tous}`];
        if (f.delegationId != null) q.push(`delegationId=${f.delegationId}`);
        if (f.agenceId != null) q.push(`agenceId=${f.agenceId}`);
        return q.join('&');
    }
    suiviCorrections$ = (f: { delegationId: number | null; agenceId: number | null; tous: boolean }) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/corrections/lots/suivi?${this.parametresSuiviCorrections(f)}`).pipe(catchError(this.handleError));
    exportSuiviCorrections$ = (f: { delegationId: number | null; agenceId: number | null; tous: boolean }) =>
        this.http.get(`${this.server}/ecredit/corrections/lots/suivi/export?${this.parametresSuiviCorrections(f)}`, { responseType: 'blob' });
    pointDeServiceCorrections$ = (codePs: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/corrections/lots/points-de-service/${codePs}`).pipe(catchError(this.handleError));
    reglerParametresCorrections$ = (parametres: any) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/corrections/lots/parametres`, parametres).pipe(catchError(this.handleError));

    /** Les avis d'un dossier avec l'identité et les contacts de leurs auteurs (synthèse DE / DG, V229). */
    getAvisActeurs$(demandeId: number): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/avis-acteurs`).pipe(catchError(this.handleError));
    }

    /**
     * Récupérer tous les avis d'une demande
     */
    getAvisByDemande$(demandeId: number): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/avis/demande/${demandeId}`).pipe(catchError(this.handleError));
    }

    /**
     * Mettre à jour un avis
     */
    updateAvis$(avisId: number, avis: Avis): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/avis/${avisId}`, avis).pipe(catchError(this.handleError));
    }

    /**
     * Supprimer un avis
     */
    deleteAvis$(avisId: number): Observable<IResponse> {
        return this.http.delete<IResponse>(`${this.server}/ecredit/avis/${avisId}`).pipe(catchError(this.handleError));
    }

    /**
     * Effectuer le rapprochement de caisse
     */
    checkReconciliation$(dateDebut: string, dateFin: string): Observable<IResponse> {
        const params = {
            dateDebut: dateDebut,
            dateFin: dateFin
        };
        return this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/check`, { params }).pipe(catchError(this.handleError));
    }

    /**
     * Rapprochement audit : permet de choisir le point de service
     */
    checkReconciliationAudit$(pointVenteCode: string, dateDebut: string, dateFin: string): Observable<IResponse> {
        const params = { pointVenteCode, dateDebut, dateFin };
        return this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/audit`, { params }).pipe(catchError(this.handleError));
    }

    /**
     * Récupérer tous les points de vente (toutes agences) - pour le module audit
     */
    getAllPointVentesAudit$ = (): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/points-vente`).pipe(catchError(this.handleError));

    // Méthode pour rejeter une demande (spécifique au DA)

    // Add these methods to your existing UserService
    // Correction annomalie
    getFicheSignaletique$ = (codCliente: string) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/fiche-signaletique/${codCliente}`).pipe(tap(console.log), catchError(this.handleError));

    /** Périmètre d'action de l'agent : code de son point de service (préfixe des numéros membre). */
    getPerimetreAgent$ = (): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/perimetre/agent`).pipe(catchError(this.handleError));

    addPersonnePhysique$ = (personnePhysique: PersonnePhysique) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/addPersonnePhysique`, personnePhysique).pipe(tap(console.log), catchError(this.handleError));

    getListPPAttente$ = (): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/listPPAttente`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Récupère la personne physique depuis PostgreSQL (Correction APRES)
     */
    getPersonnePhysique$ = (codCliente: string): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/personnePhysique/${codCliente}`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Rejeter une correction avec motif
     */
    rejetCorrection$ = (motifCorrection: any): Observable<IResponse> => this.http.post<IResponse>(`${this.server}/ecredit/rejetCorrection`, motifCorrection).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Ajouter un motif de correction
     */
    addMotifCorrection$ = (motifCorrection: any): Observable<IResponse> => this.http.post<IResponse>(`${this.server}/ecredit/addMotifCorrection`, motifCorrection).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Update fiche signalétique in SAF SQL Server from PostgreSQL data
     */
    /** Référentiel SAF des secteurs économiques (liste {code, libelle}) : seuls ces codes passent la validation SAF. */
    getSecteursSaf$ = (): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/reference/secteurs-saf`).pipe(catchError(this.handleError));
    /** Activités économiques lues dans SAF (CL_ACTIVIDAD_ECONOMICA) : seuls ces codes passent la clé étrangère SAF. */
    getActivitesSaf$ = (): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/reference/activites-saf`).pipe(catchError(this.handleError));

    /** V238 : le valideur retouche la saisie puis valide, en un envoi (champs = trace de ce qu'il a change). */
    retoucherEtValiderCorrection$ = (codCliente: string, corps: { fiche: any; champs: any[] }): Observable<IResponse> =>
        this.http.put<IResponse>(`${this.server}/ecredit/corrections/${codCliente}/retoucher-et-valider`, corps).pipe(catchError(this.erreurDeValidation));

    updateFicheSignaletique$ = (updateData: any): Observable<IResponse> =>
        this.http.put<IResponse>(`${this.server}/ecredit/update/fiche-signaletique`, updateData).pipe(tap(console.log), catchError(this.erreurDeValidation));

    /**
     * Un refus de validation d'une correction PP garde, en plus du message, le champ de la fiche en cause
     * (data.champ, V238 lot 2) pour que l'ecran le mette en evidence au lieu de laisser chercher.
     */
    private erreurDeValidation = (httpErrorResponse: HttpErrorResponse): Observable<never> => {
        const corps = httpErrorResponse.error;
        if (corps && typeof corps === 'object' && corps.message) {
            return throwError(() => ({ message: `${corps.message}`, champ: corps.data?.champ ?? null }));
        }
        return this.handleError(httpErrorResponse);
    };

    // Mettre à jour la personne physique
    updatePersonnePhysique$(personnePhysique: PersonnePhysique): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/updatePersonnePhysique`, personnePhysique).pipe(tap(console.log), catchError(this.handleError));
    }
    /**
     * Récupère la fiche signalétique d'un client avec les soldes
     * @param codCliente Code du client
     * @returns Observable<IResponse> contenant la fiche signalétique avec soldes
     */
    getFicheSignaletiqueWithSolde$ = (codCliente: string): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/ecredit/fiche-signaletique-with-solde/${codCliente}`).pipe(
            tap((response) => {
                console.log('Fiche signalétique avec soldes récupérée:', response);
                if (response.data?.metadata) {
                    console.log('Métadonnées:', response.data.metadata);
                }
            }),
            catchError(this.handleError)
        );

    /**
     * Les 5 derniers mouvements d'un compte du client, Production et Middleware côte à côte
     * (ligne dépliable du tableau de rapprochement). Chaque appel est journalisé côté serveur.
     */
    getDernieresTransactionsCompte$ = (codCliente: string, numCuenta: string, limite = 5): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/ecredit/fiche-signaletique-with-solde/${codCliente}/comptes/${numCuenta}/dernieres-transactions`, { params: { limite } }).pipe(catchError(this.handleError));

    /**
     * Récupérer la liste des agents de crédit par agence
     */
    getListAgentCredit$ = (agenceId: number): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/user/list/agent-credit/${agenceId}`).pipe(
            tap((response) => console.log('Liste agents crédit:', response)),
            catchError(this.handleError)
        );

    /**
     * Activer la rotation pour un agent
     */
    activateRotation$ = (rotationRequest: { userId: number; pointVenteId: number }): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/user/rotation/activate`, rotationRequest).pipe(
            tap((response) => console.log('Rotation activée:', response)),
            catchError(this.handleError)
        );

    /**
     * Désactiver la rotation pour un agent
     */
    deactivateRotation$ = (userId: number): Observable<IResponse> =>
        this.http.post<IResponse>(`${this.server}/user/rotation/deactivate/${userId}`, {}).pipe(
            tap((response) => console.log('Rotation désactivée:', response)),
            catchError(this.handleError)
        );

    /**
     * Vérifier la disponibilité d'un agent sur un point de vente
     */
    checkAgentDisponibility$ = (userId: number, pointVenteId: number): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/user/disponibility/${userId}/${pointVenteId}`).pipe(
            tap((response) => console.log('Disponibilité agent:', response)),
            catchError(this.handleError)
        );
    handleError = (httpErrorResponse: HttpErrorResponse): Observable<never> => {
        console.log(httpErrorResponse);
        let error: string = 'An error occurred. Please try again.';
        if (httpErrorResponse.error instanceof ErrorEvent) {
            error = `A client error occurred - ${httpErrorResponse.error.message}`;
            return throwError(() => error);
        }
        if (httpErrorResponse.error.message) {
            error = `${httpErrorResponse.error.message}`;
            return throwError(() => error);
        }
        if (httpErrorResponse.error.error) {
            error = `Please login in again`;
            return throwError(() => error);
        }
        return throwError(() => error);
    };

    getListPPRejet$ = (): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/listRejet`).pipe(tap(console.log), catchError(this.handleError));

    // ==================== SERVICES POUR LA SUGGESTION DE QUANTITÉ (DE) ====================

    /**
     * Suggérer une modification de quantité pour un bon validé par le DR
     * @param idCmd ID du bon de commande
     * @param suggestionDto DTO contenant la quantité suggérée et le motif
     */
    suggererQuantite$(idCmd: number, suggestionDto: { qteSuggeree: number; motifQte?: string; observations?: string; garderQuantite?: boolean }): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/stock/${idCmd}/suggestion-quantite`, suggestionDto).pipe(
            tap((response) => console.log('Suggestion de quantité:', response)),
            catchError(this.handleError)
        );
    }

    getCorrectionStatsByDelegation$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/corrections/stats/delegations`).pipe(tap(console.log), catchError(this.handleError));

    getCorrectionStatsByDelegationWithPeriod$ = (dateDebut: string, dateFin: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/corrections/stats/delegations/period?dateDebut=${dateDebut}&dateFin=${dateFin}`).pipe(tap(console.log), catchError(this.handleError));

    getCorrectionStatsByAgence$ = (delegationId: number, dateDebut?: string | null, dateFin?: string | null) =>
        this.http
            .get<IResponse>(`${this.server}/ecredit/corrections/stats/delegations/${delegationId}/by-agency`, {
                params: { ...(dateDebut ? { dateDebut } : {}), ...(dateFin ? { dateFin } : {}) }
            })
            .pipe(catchError(this.handleError));

    getCorrectionStatsByPointVente$ = (agenceId: number, dateDebut?: string | null, dateFin?: string | null) =>
        this.http
            .get<IResponse>(`${this.server}/ecredit/corrections/stats/by-agency/${agenceId}/by-point`, {
                params: { ...(dateDebut ? { dateDebut } : {}), ...(dateFin ? { dateFin } : {}) }
            })
            .pipe(catchError(this.handleError));

    /** Fiches d'un point de service, filtrables par statut et par période. */
    getCorrectionsByPointVente$ = (codeAgence: string, statut?: string | null, dateDebut?: string | null, dateFin?: string | null) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/corrections/pointvente/${codeAgence}/personnes`, {
                params: {
                    ...(statut ? { statut } : {}),
                    ...(dateDebut ? { dateDebut } : {}),
                    ...(dateFin ? { dateFin } : {})
                }
            })
            .pipe(catchError(this.handleError));

    getCorrectionEvolutionByDay$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/corrections/evolution/by-day`).pipe(tap(console.log), catchError(this.handleError));

    getCorrectionEvolutionByWeek$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/corrections/evolution/by-week`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Garder la quantité actuelle sans modification
     * @param idCmd ID du bon de commande
     * @param observations Observations optionnelles
     */
    garderQuantite$(idCmd: number, observations?: string): Observable<IResponse> {
        const body = observations ? { observations } : {};
        return this.http.put<IResponse>(`${this.server}/ecredit/stock/${idCmd}/garder-quantite`, body).pipe(
            tap((response) => console.log('Quantité conservée:', response)),
            catchError(this.handleError)
        );
    }

    /**
     * Récupérer les bons validés par le DR pour une délégation (pour le DE)
     * @param delegationId ID de la délégation
     */
    getStockValidesPourDE$(delegationId: number): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/stock/valides-pour-de/${delegationId}`).pipe(
            tap((response) => console.log('Bons validés pour DE:', response)),
            catchError(this.handleError)
        );
    }

    /**
     * Récupérer tous les bons validés par le DR (toutes délégations)
     */
    getAllStockValidesPourDE$(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/stock/tous-valides-pour-de`).pipe(
            tap((response) => console.log('Tous les bons validés pour DE:', response)),
            catchError(this.handleError)
        );
    }

    /**
     * Validation finale par le DE
     * Passe le state_validation de 'VALIDE' à 'ACCEPTE'
     */
    validationFinaleDE$(idCmd: number, observations?: string): Observable<IResponse> {
        const body = observations ? { observations } : {};
        return this.http.put<IResponse>(`${this.server}/ecredit/stock/${idCmd}/validation-finale-de`, body).pipe(
            tap((response) => console.log('Validation finale DE:', response)),
            catchError(this.handleError)
        );
    }

    /**
     * Récupérer tous les bons acceptés par le DE pour la logistique
     */
    getStockAcceptesPourLogistique$(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/stock/acceptes-logistique`).pipe(
            tap((response) => console.log('Bons acceptés pour logistique:', response)),
            catchError(this.handleError)
        );
    }

    /**
     * Récupérer les bons acceptés par délégation pour la logistique
     */
    getStockAcceptesParDelegation$(delegationId: number): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/stock/acceptes-logistique/${delegationId}`).pipe(
            tap((response) => console.log('Bons acceptés par délégation:', response)),
            catchError(this.handleError)
        );
    }

    /**
     * Validation finale par la logistique
     * Change le status de 'ENCOURS' à 'ACCEPT'
     * Le bon disparaît de la vue logistique
     */
    validationLogistique$(idCmd: number, observations?: string): Observable<IResponse> {
        const body = observations ? { observations } : {};
        return this.http.put<IResponse>(`${this.server}/ecredit/stock/${idCmd}/validation-logistique`, body).pipe(
            tap((response) => console.log('Validation logistique:', response)),
            catchError(this.handleError)
        );
    }

    /**
     * Récupérer la synthèse des bons de commande par délégation
     */
    getSyntheseDelegations$ = (): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/ecredit/synthese-delegations`).pipe(
            tap((response) => console.log('Synthèse délégations:', response)),
            catchError(this.handleError)
        );

    /**
     * Récupérer les bons de commande d'une délégation spécifique
     */
    getBonsCommandeParDelegation$ = (delegation: string): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/ecredit/bons-commande-delegation?delegation=${encodeURIComponent(delegation)}`).pipe(
            tap((response) => console.log('Bons commande délégation:', response)),
            catchError(this.handleError)
        );

    // ==================== BACKOFFICE ETATS DOCUMENTS ====================

    /**
     * Récupérer toutes les délégations
     */
    getAllDelegationsBackoffice$ = (): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/backoffice/delegations`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Récupérer tous les états de documents (toutes délégations)
     */
    getAllEtatsDocuments$ = (page: number = 0, size: number = 20): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/backoffice/etats?page=${page}&size=${size}`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Récupérer les états par délégation
     */
    getEtatsByDelegation$ = (delegationId: number, page: number = 0, size: number = 20, statut?: string): Observable<IResponse> => {
        let url = `${this.server}/ecredit/backoffice/delegations/${delegationId}/etats?page=${page}&size=${size}`;
        if (statut) {
            url += `&statut=${statut}`;
        }
        return this.http.get<IResponse>(url).pipe(tap(console.log), catchError(this.handleError));
    };

    /**
     * Récupérer le détail d'un état
     */
    getEtatDocumentDetail$ = (etatId: number): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/backoffice/etats/${etatId}/detail`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Valider un état (ENCOURS -> VALIDE)
     */
    validerEtatDocument$ = (etatId: number): Observable<IResponse> => this.http.put<IResponse>(`${this.server}/ecredit/backoffice/etats/${etatId}/valider`, {}).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Accepter un état (VALIDE -> ACCEPTE)
     */
    accepterEtatDocument$ = (etatId: number): Observable<IResponse> => this.http.put<IResponse>(`${this.server}/ecredit/backoffice/etats/${etatId}/accepter`, {}).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Rejeter un état
     */
    rejeterEtatDocument$ = (etatId: number, motif?: string): Observable<IResponse> => this.http.put<IResponse>(`${this.server}/ecredit/backoffice/etats/${etatId}/rejeter`, { motif }).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Supprimer définitivement une demande (état) et tous ses documents associés
     */
    deleteEtatDocument$ = (etatId: number): Observable<IResponse> => this.http.delete<IResponse>(`${this.server}/ecredit/backoffice/etats/${etatId}`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Canal+ ÉTAPE 1 (obligatoire) : consulter le statut de l'abonnement du décodeur
     * (existe ? contrat Active ?) avant toute actualisation. Traitement ~60 s.
     */
    checkDecodeur$ = (numAbonne: string): Observable<any> =>
        this.http.get<any>(`${this.server}/ecredit/decodeur/check`, { params: { numAbonne } });

    /**
     * Canal+ ÉTAPE 2 : actualiser les chaînes d'un décodeur (réactivation).
     * À n'appeler qu'après un check avec existe=true et statut=Active.
     * Le téléphone n'est plus saisi par l'agent : le backend envoie un numéro
     * de service par défaut pour le SMS de confirmation.
     * Pas de catchError générique : le composant a besoin du corps brut des erreurs
     * (429 cooldown avec temps restant, 422 contrat non actif, 400 CGA_ERROR...).
     */
    actualiserDecodeur$ = (numAbonne: string): Observable<any> =>
        this.http.post<any>(`${this.server}/ecredit/decodeur/reactivation`, { numAbonne });

    /**
     * Récupérer les statistiques par délégation
     */
    getStatsEtatsDocuments$ = (): Observable<IResponse> => this.http.get<IResponse>(`${this.server}/ecredit/backoffice/stats`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Récupérer la liste des crédits groupés par délégation
     * @returns Observable<IResponse> contenant la liste des crédits par délégation
     */
    getListCreditParDelegation$ = (): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/ecredit/listCreditParDelegation`).pipe(
            tap((response) => {
                console.log('Liste crédits par délégation:', response);
                if (response.data?.listCreditParDelegation) {
                    console.log(`Nombre de délégations: ${response.data.listCreditParDelegation.length}`);
                }
            }),
            catchError(this.handleError)
        );
    /**
     *  Functionnaly for logout
     */
    logOut(): void {
        localStorage.removeItem(Key.TOKEN);
        localStorage.removeItem(Key.REFRESH_TOKEN);
    }

    isTokenExpired = (): boolean => {
        const token = this.storage.get(Key.TOKEN);

        // Si pas de token ou token vide, considérer comme expiré
        if (!token || token === '' || token === 'null' || token === 'undefined') {
            return true;
        }

        try {
            const result = this.jwt.isTokenExpired(token);
            if (result instanceof Promise) {
                // If a Promise is returned, consider token as expired (or handle async if needed)
                console.warn('isTokenExpired returned a Promise, treating as expired.');
                return true;
            }
            return result;
        } catch (error) {
            console.error("Erreur lors de la vérification d'expiration du token:", error);
            return true; // En cas d'erreur, considérer comme expiré
        }
    };

    /** Rôles/autorités du JWT (claim "authorities", sans préfixe ROLE_). */
    getAuthorities = (): string[] => {
        try {
            const token = this.storage.get(Key.TOKEN);
            if (!token) return [];
            const decoded: any = this.jwt.decodeToken(token);
            const auth = decoded?.authorities ?? decoded?.role;
            if (Array.isArray(auth)) return auth.map((a) => String(a).trim());
            if (typeof auth === 'string') return auth.split(',').map((a) => a.trim());
            return [];
        } catch {
            return [];
        }
    };

    hasRole = (role: string): boolean => this.getAuthorities().includes(role);

    isAuthenticated = (): boolean => {
        const token = this.storage.get(Key.TOKEN);

        // Vérifier si le token existe ET n'est pas expiré
        if (!token || token === '' || token === 'null' || token === 'undefined') {
            return false;
        }

        try {
            return !this.jwt.isTokenExpired(token);
        } catch (error) {
            console.error("Erreur lors de la vérification d'authentification:", error);
            return false;
        }
    };

    // ========================================
    // AUTORISATION UTILISATEUR
    // ========================================

    /**
     * Mettre à jour l'autorisation d'un utilisateur
     */
    updateUserAuthorization$ = (userId: number, isAuthorized: boolean) => this.http.put<IResponse>(`${this.server}/user/authorization/${userId}?isAuthorized=${isAuthorized}`, {}).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Récupérer le statut d'autorisation d'un utilisateur
     */
    getUserAuthorizationStatus$ = (userId: number) => this.http.get<IResponse>(`${this.server}/user/authorization/${userId}/status`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Récupérer tous les utilisateurs par rôle
     */
    getUsersByRole$ = (roleName: string) => this.http.get<IResponse>(`${this.server}/user/by-role/${roleName}`).pipe(tap(console.log), catchError(this.handleError));

    /**
     * Récupérer tous les utilisateurs d'un point de vente
     */
    getUsersByPointVente$ = (pointventeId: number) => this.http.get<IResponse>(`${this.server}/user/by-pointvente/${pointventeId}`).pipe(tap(console.log), catchError(this.handleError));

    updateUserRole$ = (userId: number, role: string) => this.http.put<IResponse>(`${this.server}/user/role/${userId}?role=${role}`, {}).pipe(tap(console.log), catchError(this.handleError));

    updateUserLocation$ = (userId: number, delegationId: number | null, agenceId: number | null, pointventeId: number | null) => {
        let params = new HttpParams();
        if (delegationId !== null && delegationId !== undefined) params = params.set('delegationId', String(delegationId));
        if (agenceId !== null && agenceId !== undefined) params = params.set('agenceId', String(agenceId));
        if (pointventeId !== null && pointventeId !== undefined) params = params.set('pointventeId', String(pointventeId));
        return this.http.put<IResponse>(`${this.server}/user/location/${userId}`, {}, { params }).pipe(tap(console.log), catchError(this.handleError));
    };

    getUserById$ = (userId: number): Observable<IUser> =>
        this.http.get<IUser>(`${this.server}/user/getUser/${userId}`).pipe(tap(console.log), catchError(this.handleError));

    updateUserById$ = (userId: number, payload: { firstName: string; lastName: string; email: string; phone?: string; address?: string; bio?: string }): Observable<IResponse> =>
        this.http.patch<IResponse>(`${this.server}/user/profile/${userId}`, payload).pipe(tap(console.log), catchError(this.handleError));

    updateUserService$ = (userId: number, service: string): Observable<IResponse> =>
        this.http.put<IResponse>(`${this.server}/user/service/${userId}?service=${encodeURIComponent(service)}`, {}).pipe(tap(console.log), catchError(this.handleError));

    /** Admin : définir un nouveau mot de passe pour un utilisateur par son ID. */
    updateUserPasswordById$ = (userId: number, password: string, confirmPassword: string): Observable<IResponse> =>
        this.http.put<IResponse>(`${this.server}/user/password/${userId}`, { password, confirmPassword }).pipe(tap(console.log), catchError(this.handleError));

    /** Admin : activer / désactiver le compte d'un utilisateur par son ID. */
    /** Admin : bloquer (motif obligatoire) ou débloquer définitivement un compte (V182). */
    bloquerCompte$ = (userId: number, bloquer: boolean, motif: string | null): Observable<IResponse> =>
        this.http.put<IResponse>(`${this.server}/user/comptes/${userId}/blocage`, { bloquer, motif }).pipe(catchError(this.handleError));
    getJournalCompte$ = (userId: number): Observable<IResponse> =>
        this.http.get<IResponse>(`${this.server}/user/comptes/${userId}/journal`).pipe(catchError(this.handleError));
    toggleUserEnabled$ = (userId: number): Observable<IResponse> =>
        this.http.patch<IResponse>(`${this.server}/user/enabled/${userId}`, {}).pipe(tap(console.log), catchError(this.handleError));

    // ==================== INFO PERSONNEL ====================

    /**
     * Importer le fichier du personnel (Excel)
     * Format attendu: Matricule | Nom | Prénom
     */
    updateBadgeSiege(id: number, actif: boolean): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/info-personnel/${id}/badge?actif=${actif}`, {}).pipe(catchError(this.handleError));
    }

    /** V150 : corriger le nom / prénom d'un personnel (matricule inchangé). */
    updateNomPersonnel(id: number, nom: string, prenom: string): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/info-personnel/${id}/nom`, { nom, prenom }).pipe(catchError(this.handleError));
    }

    addInfoPersonnel(personnel: { matricule: string; nom: string; prenom: string; numeroCompte?: string }): Observable<IResponse> {
        return this.http.post<IResponse>(`${this.server}/ecredit/salaire/info-personnel`, personnel).pipe(catchError(this.handleError));
    }

    importInfoPersonnel(file: File): Observable<IResponse> {
        const formData = new FormData();
        formData.append('file', file);

        return this.http.post<IResponse>(`${this.server}/ecredit/salaire/import/info-personnel`, formData).pipe(catchError(this.handleError));
    }

    /**
     * Récupérer les personnels avec filtre optionnel par statut
     */
    getAllInfoPersonnel(statut?: string): Observable<IResponse> {
        const timestamp = new Date().getTime();
        let params = new HttpParams().set('_t', timestamp.toString());
        if (statut) {
            params = params.set('statut', statut);
        }
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/info-personnel`, { params });
    }

    /**
     * Récupérer uniquement les personnels actifs
     */
    getActiveInfoPersonnel(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/info-personnel/active`);
    }

    /**
     * Mettre à jour le statut d'un personnel
     */
    updateInfoPersonnelStatut(id: number, statut: string): Observable<IResponse> {
        const params = new HttpParams().set('statut', statut);
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/info-personnel/${id}/statut`, null, { params });
    }

    /**
     * Activer un personnel
     */
    activateInfoPersonnel(id: number): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/info-personnel/${id}/activate`, {});
    }

    /**
     * Désactiver un personnel
     */
    deactivateInfoPersonnel(id: number): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/info-personnel/${id}/deactivate`, {});
    }

    /**
     * Récupérer un personnel par matricule
     */
    getInfoPersonnelByMatricule(matricule: string): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/info-personnel/matricule/${matricule}`);
    }

    /**
     * Récupérer un personnel par ID
     */
    getInfoPersonnelById(id: number): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/info-personnel/${id}`).pipe(catchError(this.handleError));
    }

    /**
     * Compter le nombre de personnels
     */
    countInfoPersonnel(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/info-personnel/count`).pipe(catchError(this.handleError));
    }

    /**
     * Mettre à jour le numéro de compte d'un personnel
     */
    updateNumeroCompte(matricule: string, numeroCompte: string): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/info-personnel/${matricule}/numero-compte`, null, { params: { numeroCompte } });
    }

    /**
     * Vérifier si le numéro de compte est défini pour un matricule
     */
    checkNumeroCompte(matricule: string): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/info-personnel/${matricule}/check-numero-compte`).pipe(catchError(this.handleError));
    }

    // ==================== AVANCE SALAIRE ====================

    /**
     * Importer le fichier des avances salaire (Excel)
     * Format attendu: Matricule | NET A PAYER
     */
    importAvanceSalaire(file: File): Observable<IResponse> {
        const formData = new FormData();
        formData.append('file', file);
        return this.http.post<IResponse>(`${this.server}/ecredit/salaire/import/avance-salaire`, formData);
    }

    /**
     * Récupérer toutes les avances salaire
     */
    getAllAvanceSalaire(): Observable<IResponse> {
        const timestamp = new Date().getTime();
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/avance-salaire?_t=${timestamp}`);
    }

    /**
     * Récupérer MON avance salaire (utilise le matricule du compte)
     */
    getMyAvanceSalaire(): Observable<IResponse> {
        const timestamp = new Date().getTime();
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/avance-salaire/me?_t=${timestamp}`);
    }
    /**
     * Récupérer les avances par utilisateur
     */
    getAvanceSalaireByUser(userId: number): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/avance-salaire/user/${userId}`).pipe(catchError(this.handleError));
    }

    /**
     * Récupérer une avance par ID
     */
    getAvanceSalaireById(id: number): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/avance-salaire/${id}`).pipe(catchError(this.handleError));
    }

    getAvanceSalaireByMatricule(matricule: string): Observable<IResponse> {
        return this.getAllAvanceSalaire().pipe(
            map((response) => {
                if (response.data?.avances) {
                    const avances = response.data.avances as any[];
                    const avance = avances.find((a) => a.matricule === matricule);

                    if (avance) {
                        // Créer une nouvelle réponse avec le bon type
                        const newResponse: IResponse = {
                            ...response,
                            data: {
                                ...response.data,
                                avance: avance
                            } as any
                        };
                        return newResponse;
                    }
                }
                // Simuler une erreur 404
                throw { status: 404, message: 'Aucune avance trouvée pour ce matricule' };
            })
        );
    }

    /**
     * Récupérer avances par statut
     */
    getAvanceSalaireByStatut(statut: string): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/avance-salaire/statut/${statut}`).pipe(catchError(this.handleError));
    }

    /**
     * Mettre à jour le statut d'une avance
     */
    updateAvanceSalaireStatut(id: number, statut: string): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/avance-salaire/${id}/statut?statut=${statut}`, {}).pipe(catchError(this.handleError));
    }

    /**
     * Supprimer toutes les avances d'un utilisateur
     */
    deleteAvanceSalaireByUser(userId: number): Observable<IResponse> {
        return this.http.delete<IResponse>(`${this.server}/ecredit/salaire/avance-salaire/user/${userId}`).pipe(catchError(this.handleError));
    }

    /**
     * Vider la table avance_salaire (reset mensuel)
     */
    truncateAvanceSalaire(): Observable<IResponse> {
        return this.http.delete<IResponse>(`${this.server}/ecredit/salaire/avance-salaire/truncate`).pipe(catchError(this.handleError));
    }

    // ==================== DEMANDE SALARY ====================

    /**
     * Créer une demande d'avance sur salaire
     */
    createDemandeSalary(matricule: string, amount: number, numeroCompte?: string): Observable<IResponse> {
        let params = new HttpParams().set('matricule', matricule).set('amount', amount.toString());

        if (numeroCompte) {
            params = params.set('numeroCompte', numeroCompte);
        }

        return this.http.post<IResponse>(`${this.server}/ecredit/salaire/demande-salary`, null, { params });
    }

    /**
     * Récupérer toutes les demandes de salaire
     */
    getAllDemandeSalary(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/demande-salary`).pipe(catchError(this.handleError));
    }

    /**
     * Récupérer les demandes de salaire de l'utilisateur connecté
     */
    getMyDemandeSalary(): Observable<IResponse> {
        const timestamp = new Date().getTime();
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/demande-salary/me?_t=${timestamp}`);
    }

    /**
     * Récupérer une demande par ID
     */
    getDemandeSalaryById(id: number): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/demande-salary/${id}`).pipe(catchError(this.handleError));
    }

    /**
     * Récupérer demandes par statut
     */
    getDemandeSalaryByStatut(statut: string): Observable<IResponse> {
        const timestamp = new Date().getTime();
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/demande-salary/statut/${statut}?_t=${timestamp}`);
    }

    /**
     * Annuler une demande de salaire
     */
    annulerDemandeSalary(id: number): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/demande-salary/${id}/annuler`, {}).pipe(catchError(this.handleError));
    }

    /**
     * Rejeter une demande de salaire
     */
    rejeterDemandeSalary(id: number): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/demande-salary/${id}/rejeter`, {}).pipe(catchError(this.handleError));
    }

    /**
     * Valider une demande de salaire
     */
    validerDemandeSalary(id: number): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/demande-salary/${id}/valider`, {}).pipe(catchError(this.handleError));
    }

    /**
     * Confirmer une demande de salaire
     */
    confirmerDemandeSalary(id: number): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/demande-salary/${id}/confirmer`, {}).pipe(catchError(this.handleError));
    }

    /**
     * Créer MA demande d'avance (utilise le matricule du compte)
     */
    createMyDemandeSalary(amount: number, numeroCompte?: string): Observable<IResponse> {
        let params = new HttpParams().set('amount', amount.toString());

        if (numeroCompte) {
            params = params.set('numeroCompte', numeroCompte);
        }

        return this.http.post<IResponse>(`${this.server}/ecredit/salaire/demande-salary/me`, null, { params });
    }

    /**
     * Valider plusieurs demandes en une seule opération
     */
    validerMultipleDemandeSalary(ids: number[]): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/demande-salary/valider-multiple`, ids);
    }

    /**
     * Récupérer les demandes groupées par date
     */
    getDemandesGroupedByDate(statut: string): Observable<IResponse> {
        const timestamp = new Date().getTime();
        const params = new HttpParams().set('statut', statut).set('_t', timestamp.toString());
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/demande-salary/grouped-by-date`, { params });
    }

    /**
     * Confirmer plusieurs demandes en une seule opération (DF)
     */
    confirmerMultipleDemandeSalary(ids: number[]): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/demande-salary/confirmer-multiple`, ids);
    }

    /**
     * Exporter les demandes en Excel
     */
    exportDemandesExcel(ids?: number[]): Observable<Blob> {
        return this.http.post(`${this.server}/ecredit/salaire/demande-salary/export-excel`, ids || [], {
            responseType: 'blob'
        });
    }

    /**
     * Exporter toutes les demandes confirmées en Excel
     */
    exportAllConfirmedDemandesExcel(): Observable<Blob> {
        return this.http.get(`${this.server}/ecredit/salaire/demande-salary/export-excel/confirmer`, {
            responseType: 'blob'
        });
    }

    // ==================== AUTHORIZE SALAIRE ====================

    /**
     * Récupérer l'état d'autorisation des demandes
     */
    getAuthorizeSalaire(): Observable<IResponse> {
        const timestamp = new Date().getTime();
        return this.http.get<IResponse>(`${this.server}/ecredit/salaire/authorize?_t=${timestamp}`);
    }

    /**
     * Mettre à jour l'autorisation
     */
    updateAuthorizeSalaire(isAuthorized: boolean, message?: string): Observable<IResponse> {
        let params = new HttpParams().set('isAuthorized', isAuthorized.toString());
        if (message) {
            params = params.set('message', message);
        }
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/authorize`, null, { params });
    }

    /**
     * Activer les demandes
     */
    enableAuthorizeSalaire(): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/authorize/enable`, {});
    }

    /**
     * Désactiver les demandes
     */
    disableAuthorizeSalaire(): Observable<IResponse> {
        return this.http.put<IResponse>(`${this.server}/ecredit/salaire/authorize/disable`, {});
    }

    /**
     * Récupérer tous les arrêtés pour le suivi
     */
    getAllArretesForSuivi$(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/arrete-caisse/suivi`);
    }

    /**
     * Récupérer le dernier arrêté de chaque point de vente
     */
    getLatestArretesByPointvente$(): Observable<IResponse> {
        return this.http.get<IResponse>(`${this.server}/ecredit/arrete-caisse/suivi/latest`);
    }

    /**
     * Situation de conformité des arrêtés par point de vente (tolérance J-1 ouvré)
     */
    getSituationArretesPointvente$(date?: string): Observable<IResponse> {
        const params = date ? `?date=${date}` : '';
        return this.http.get<IResponse>(`${this.server}/ecredit/arrete-caisse/suivi/situation${params}`);
    }

    /**
     * Helper: Parser une date (String ISO ou Array Java)
     */
    parseDate(date: string | number[] | null): Date | null {
        if (!date) return null;

        if (Array.isArray(date)) {
            // Format Java: [year, month, day, hour?, min?, sec?, nano?]
            const [year, month, day, hour = 0, minute = 0, second = 0] = date;
            return new Date(year, month - 1, day, hour, minute, second);
        }

        return new Date(date);
    }

    /**
     * Helper: Formater une date pour affichage
     */
    formatDate(date: string | number[] | null): string {
        const parsed = this.parseDate(date);
        if (!parsed) return '-';

        const day = parsed.getDate().toString().padStart(2, '0');
        const month = (parsed.getMonth() + 1).toString().padStart(2, '0');
        const year = parsed.getFullYear();

        return `${day}/${month}/${year}`;
    }

    /**
     * Helper: Formater datetime pour affichage
     */
    formatDateTime(date: string | number[] | null): string {
        const parsed = this.parseDate(date);
        if (!parsed) return '-';

        const day = parsed.getDate().toString().padStart(2, '0');
        const month = (parsed.getMonth() + 1).toString().padStart(2, '0');
        const year = parsed.getFullYear();
        const hour = parsed.getHours().toString().padStart(2, '0');
        const minute = parsed.getMinutes().toString().padStart(2, '0');

        return `${day}/${month}/${year} ${hour}:${minute}`;
    }

    /**
     * Helper: Formater montant
     */
    formatMontant(montant: number): string {
        return new Intl.NumberFormat('fr-FR').format(montant) + ' GNF';
    }

    // ==================== VALIDATION DA ====================

    validerBilanDA$ = (demandeId: number) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/bilan_finance/validation-da/${demandeId}/bilan/valider`, {}).pipe(catchError(this.handleError));

    rejeterBilanDA$ = (demandeId: number, body: { motifRejet: string; sectionsARevoir: string[]; instructionsAc?: string }) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/bilan_finance/validation-da/${demandeId}/bilan/rejeter`, body).pipe(catchError(this.handleError));

    validerFluxDA$ = (demandeId: number) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/bilan_finance/validation-da/${demandeId}/flux/valider`, {}).pipe(catchError(this.handleError));

    rejeterFluxDA$ = (demandeId: number, body: { motifRejet: string; sectionsARevoir: string[]; instructionsAc?: string }) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/bilan_finance/validation-da/${demandeId}/flux/rejeter`, body).pipe(catchError(this.handleError));

    getStatutValidationDA$ = (demandeId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/bilan_finance/validation-da/${demandeId}/statut`).pipe(catchError(this.handleError));

    getDemandesRejetees$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/bilan_finance/validation-da/rejets`).pipe(catchError(this.handleError));

    getDemandesValideesIds$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/bilan_finance/validation-da/validees-ids`).pipe(catchError(this.handleError));

    // ==================== WORKFLOW HIERARCHIQUE ====================

    approuverAC$ = (demandeId: number, avis: string) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/approuver-ac`, { avis }).pipe(catchError(this.handleError));

    resoumettreCorrection$ = (demandeId: number) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/resoumettre-correction`, {}).pipe(catchError(this.handleError));

    // DA
    getAValiderDA$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/a-valider-da`).pipe(catchError(this.handleError));

    validerDA$ = (demandeId: number, avis: string) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/valider-da`, { avis }).pipe(catchError(this.handleError));

    rejeterDA$ = (demandeId: number, body: { motifRejet: string; sectionsARevoir: string[]; instructions?: string }) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/rejeter-da`, body).pipe(catchError(this.handleError));

    // Renvoi DA -> agent (erreur de destination) puis resoumission par l'agent
    // ===== Annulation du dossier de crédit (V163) : l'agent demande, le DA tranche =====

    /** Rotation, lot 1 : le DA reattribue un dossier en cours a un autre agent de credit du meme point de service. */
    reattribuerDossier$ = (demandeId: number, agentUserId: number, motif: string) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/reattribuer`, { agentUserId, motif }).pipe(catchError(this.handleError));

    /** Rotation guidee (V170) : transfert de la charge d'un agent a un agent du meme point de service. */
    transfererChargeAgent$ = (agentUserId: number, versAgentUserId: number, motif: string, nouveauPointVenteId: number | null) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/agents/${agentUserId}/transferer`, { versAgentUserId, motif, nouveauPointVenteId }).pipe(catchError(this.handleError));

    getTransfertsAAcquitter$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/agents/transferts/a-acquitter`).pipe(catchError(this.handleError));

    getDossiersTransfert$ = (id: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/agents/transferts/${id}/dossiers`).pipe(catchError(this.handleError));

    acquitterTransfert$ = (id: number) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/agents/transferts/${id}/acquitter`, {}).pipe(catchError(this.handleError));

    getDossiersAReattribuer$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/agents/dossiers-a-reattribuer`).pipe(catchError(this.handleError));

    getChargeAgent$ = (userId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/agents/${userId}/charge`).pipe(catchError(this.handleError));

    /**
     * Rotation : a qui la charge de cet agent peut etre reprise. Resolu par le serveur, qui part
     * du point de service ou la charge se trouve ; l'ecran ne connait que les agents de l'agence
     * du responsable connecte et ne peut donc pas faire ce calcul lui-meme.
     */
    /**
     * Rotation : les points de service ou l'on peut envoyer un agent. Le serveur decide de
     * l'etendue selon le role — son agence pour un RA, tout le reseau pour un DA et au-dessus.
     */
    getPointsDeServiceDestination$ = () =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/agents/points-de-service-destination`).pipe(catchError(this.handleError));

    getCandidatsRepriseCharge$ = (userId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/agents/${userId}/candidats-reprise`).pipe(catchError(this.handleError));

    // ===== Annulation du dossier (V163, puis V216 : à toute étape, par tout rôle) =====
    /** Ce que la page doit savoir avant d'afficher le bouton : mode (DIRECTE / DEMANDEE / REFUS), tenant, raison, réouverture. */
    droitAnnulationDossier$ = (demandeId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/droit-annulation`).pipe(catchError(this.handleError));
    /** Le bouton unique : le serveur annule sur-le-champ (tenant de l'étape) ou enregistre une demande. */
    annulerDossier$ = (demandeId: number, motifCode: string, motif: string) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/annuler-dossier`, { motifCode, motif }).pipe(catchError(this.handleError));
    validerAnnulationDossier$ = (demandeId: number) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/valider-annulation`, {}).pipe(catchError(this.handleError));
    refuserAnnulationDossier$ = (demandeId: number, motifRefus: string) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/refuser-annulation`, { motifRefus }).pipe(catchError(this.handleError));
    reouvrirDossier$ = (demandeId: number, motif: string) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/reouvrir-dossier`, { motif }).pipe(catchError(this.handleError));
    /** La file du décideur connecté (DA, DR, DE, DG, DSIG) : les demandes dont il est le tenant. */
    getAnnulationsADecider$ = () =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/annulations-a-decider`).pipe(catchError(this.handleError));
    getAnnulationsAValiderDA$ = () => this.getAnnulationsADecider$();
    // ===== Evolution des ecarts de rapprochement (V217) =====
    /** La courbe du reseau : un module, les N derniers jours photographies. */
    getCourbeEcarts$ = (module: string, jours: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/courbe`, { params: { module, jours } }).pipe(catchError(this.handleError));
    /** La photo la plus recente et le tableau des points de service, bornes au perimetre. */
    getSituationEcarts$ = (module: string, jour?: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/situation`, { params: jour ? { module, jour } : { module } }).pipe(catchError(this.handleError));
    /** Les comptes comptables d'un point de service, pour la photo affichee. */
    /** Les variations entre deux photos : ce qui a bougé, par compte comptable et par couple (PS, compte). */
    getVariationsEcarts$ = (module: string, jour?: string, reference?: string, seuil?: number) => {
        const params: Record<string, string> = { module };
        if (jour) params['jour'] = jour;
        if (reference) params['reference'] = reference;
        if (seuil !== undefined && seuil !== null) params['seuil'] = String(seuil);
        return <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/variations`, { params }).pipe(catchError(this.handleError));
    };

    /** Le suivi de correction des variations (V220). */
    getSuivisEcarts$ = (module: string, etat?: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/suivis`, { params: etat ? { module, etat } : { module } }).pipe(catchError(this.handleError));

    getSuiviEcart$ = (id: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/suivis/${id}`).pipe(catchError(this.handleError));

    ouvrirSuiviEcart$ = (creation: any) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/suivis`, creation).pipe(catchError(this.handleError));

    changerSuiviEcart$ = (id: number, changement: any) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/suivis/${id}`, changement).pipe(catchError(this.handleError));

    /** Les variations en classeur Excel, sur la même comparaison que l'écran. */
    exportVariationsEcarts$ = (module: string, jour?: string, reference?: string, seuil?: number) => {
        const params: Record<string, string> = { module };
        if (jour) params['jour'] = jour;
        if (reference) params['reference'] = reference;
        if (seuil !== undefined && seuil !== null) params['seuil'] = String(seuil);
        return this.http.get(`${this.server}/ecredit/rapprochement/ecarts/variations/export`, { params, responseType: 'blob', observe: 'response' });
    };

    /** Le courriel des variations (V226) : essai au seul demandeur, JOUR ou SEMAINE. */
    essaiCourrielVariations$ = (type: 'JOUR' | 'SEMAINE') =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/courriel/essai`, null, { params: { type } }).pipe(catchError(this.handleError));

    /** Renvoie le courriel d'un jour à tous ses destinataires. */
    renvoyerCourrielVariations$ = (type: 'JOUR' | 'SEMAINE', jour: string) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/courriel/renvoyer`, null, { params: { type, jour } }).pipe(catchError(this.handleError));

    /** Les comptes clients touchés par un couple (PS, compte comptable) dans la photo d'un jour (V222). */
    getComptesClientsEcarts$ = (module: string, codAgencia: string, compte: string, jour?: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/points/${codAgencia}/comptes/${encodeURIComponent(compte)}/clients`, { params: jour ? { module, jour } : { module } }).pipe(catchError(this.handleError));

    /** Les comptes clients dont le solde ne suit pas ses mouvements, pour un couple et un jour (V223). */
    getDivergencesEcarts$ = (module: string, codAgencia: string, compte: string, jour?: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/points/${codAgencia}/comptes/${encodeURIComponent(compte)}/divergences`, { params: jour ? { module, jour } : { module } }).pipe(catchError(this.handleError));

    /** Les écritures comptables sans mouvement client d'un couple (V224) : les corrections. */
    getEcrituresSansMouvementEcarts$ = (module: string, codAgencia: string, compte: string, jour?: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/points/${codAgencia}/comptes/${encodeURIComponent(compte)}/ecritures`, { params: jour ? { module, jour } : { module } }).pipe(catchError(this.handleError));

    /** La fiche d'un couple (PS, compte comptable) dans le temps : ses jours, leurs causes, ses fiches de suivi. */
    getHistoriqueCoupleEcarts$ = (module: string, codAgencia: string, compte: string, jours: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/points/${codAgencia}/comptes/${encodeURIComponent(compte)}/historique`, { params: { module, jours } }).pipe(catchError(this.handleError));

    getJoursEcarts$ = (module: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/jours`, { params: { module } }).pipe(catchError(this.handleError));

    getComptesEcarts$ = (module: string, codAgencia: string, jour?: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/points/${codAgencia}/comptes`, { params: jour ? { module, jour } : { module } }).pipe(catchError(this.handleError));
    /** La courbe d'un point de service. */
    getSerieEcartsPoint$ = (module: string, codAgencia: string, jours: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapprochement/ecarts/points/${codAgencia}/courbe`, { params: { module, jours } }).pipe(catchError(this.handleError));

    getAnnulationsAC$ = () =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/annulations-ac`).pipe(catchError(this.handleError));

    renvoyerAgent$ = (demandeId: number, motif: string) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/renvoyer-agent`, { motif }).pipe(catchError(this.handleError));

    getRenvoyeesAC$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/renvoyees-ac`).pipe(catchError(this.handleError));

    resoumettreDA$ = (demandeId: number, body: { delegationId: number | null; agenceId: number | null; posId: number | null }) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/resoumettre-da`, body).pipe(catchError(this.handleError));

    getDemandesAffecteesDA$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/demandes-affectees-da`).pipe(catchError(this.handleError));

    annulerAffectation$ = (demandeId: number) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/annuler-affectation`, {}).pipe(catchError(this.handleError));

    getEnCorrectionAC$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/en-correction`).pipe(catchError(this.handleError));

    getEnCorrectionDRForAC$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/en-correction-dr-ac`).pipe(catchError(this.handleError));

    getEnCorrectionDEForAC$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/en-correction-de-ac`).pipe(catchError(this.handleError));

    getEnAttenteDA$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/en-attente-da`).pipe(catchError(this.handleError));

    getSuiviValidationAC$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/suivi-validation`).pipe(catchError(this.handleError));

    // Demandes renseignées (analyse soumise) mais NON approuvées par l'agent -> rappel
    getAApprouverAC$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/a-approuver-ac`).pipe(catchError(this.handleError));

    getEnCorrectionDR$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/en-correction-dr`).pipe(catchError(this.handleError));

    // ==================== ACCUEIL (reception des demandes) ====================

    marquerReception$ = (demandeId: number) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/marquer-reception`, {}).pipe(catchError(this.handleError));

    getAgentsCreditEligibles$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/agents-credit-eligibles`).pipe(catchError(this.handleError));

    getMesReceptions$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/mes-receptions`).pipe(catchError(this.handleError));

    rediligenterAccueil$ = (demandeId: number) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/rediligenter-accueil`, {}).pipe(catchError(this.handleError));

    // DA - reception / affectation
    // ==================== Portefeuille credits SAF (phase 1) ====================

    getPortefeuilleAgences$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/agences`).pipe(catchError(this.handleError));

    getPortefeuilleCredits$ = (codAgencia: string, statut: string, tranche: string | null, recherche: string | null, page: number, size: number) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/portefeuille/credits`, {
                    params: { codAgencia, statut, page, size, ...(tranche ? { tranche } : {}), ...(recherche ? { recherche } : {}) }
                })
                .pipe(catchError(this.handleError))
        );

    getPortefeuilleIndicateurs$ = (codAgencia: string, statut: string, tranche: string | null, recherche: string | null) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/portefeuille/indicateurs`, {
                    params: { codAgencia, statut, ...(tranche ? { tranche } : {}), ...(recherche ? { recherche } : {}) }
                })
                .pipe(catchError(this.handleError))
        );

    exportPortefeuille$ = (codAgencia: string, statut: string, tranche: string | null, recherche: string | null) =>
        this.http.get(`${this.server}/ecredit/portefeuille/export`, {
            params: { codAgencia, statut, ...(tranche ? { tranche } : {}), ...(recherche ? { recherche } : {}) },
            responseType: 'blob',
            observe: 'response'
        });

    // TT1 (lots 1-2) : echeances de la periode sur le perimetre de l'utilisateur.
    // codAgencia = un point de service precis ; agenceId / delegationId = descente depuis la synthese ; sinon tout le perimetre.
    // ==================== Credits octroyes (DA / DR / directions) ====================

    private paramsCreditsOctroyes(f: FiltresCreditsOctroyes): { [k: string]: string | number } {
        const p: { [k: string]: string | number } = {};
        if (f.niveau) p['niveau'] = f.niveau;
        if (f.delegationId) p['delegationId'] = f.delegationId;
        if (f.agenceId) p['agenceId'] = f.agenceId;
        if (f.posId) p['posId'] = f.posId;
        if (f.du) p['du'] = f.du;
        if (f.au) p['au'] = f.au;
        if (f.recherche) p['recherche'] = f.recherche;
        return p;
    }

    getCreditsOctroyesSynthese$ = (f: FiltresCreditsOctroyes) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/credits-octroyes/synthese`, { params: this.paramsCreditsOctroyes(f) })
                .pipe(catchError(this.handleError))
        );

    getCreditsOctroyes$ = (f: FiltresCreditsOctroyes, page: number, size: number) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/credits-octroyes`, { params: { ...this.paramsCreditsOctroyes(f), page, size } })
                .pipe(catchError(this.handleError))
        );

    /** Le rapprochement avec SAF : seul appel de cet ecran qui lit la base bancaire. */
    getCreditsOctroyesSituation$ = (f: FiltresCreditsOctroyes) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/credits-octroyes/situation`, { params: this.paramsCreditsOctroyes(f) })
                .pipe(catchError(this.handleError))
        );

    getCreditOctroyeSituationFinanciere$ = (demandeIndividuelId: number) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/credits-octroyes/${demandeIndividuelId}/situation-financiere`)
                .pipe(catchError(this.handleError))
        );

    getCreditOctroyeMouvements$ = (demandeIndividuelId: number, numCuenta: string, limite = 5) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/credits-octroyes/${demandeIndividuelId}/comptes/${numCuenta}/mouvements`, { params: { limite } })
                .pipe(catchError(this.handleError))
        );

    private paramsTT1(f: FiltresTT1): { [k: string]: string | number } {
        const p: { [k: string]: string | number } = { du: f.du, au: f.au, etat: f.etat };
        if (f.codAgencia) p['codAgencia'] = f.codAgencia;
        if (f.agenceId) p['agenceId'] = f.agenceId;
        if (f.delegationId) p['delegationId'] = f.delegationId;
        if (f.recherche) p['recherche'] = f.recherche;
        return p;
    }

    getPortefeuilleEcheances$ = (f: FiltresTT1, page: number, size: number) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/portefeuille/echeances`, { params: { ...this.paramsTT1(f), page, size } })
                .pipe(catchError(this.handleError))
        );

    getPortefeuilleEcheancesIndicateurs$ = (f: FiltresTT1) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/portefeuille/echeances/indicateurs`, { params: this.paramsTT1(f) })
                .pipe(catchError(this.handleError))
        );

    /** Synthese par niveau (ps, agence, delegation, ou 'auto' = le plus haut niveau du profil). */
    getPortefeuilleEcheancesSynthese$ = (f: FiltresTT1, niveau: string) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/portefeuille/echeances/synthese`, { params: { ...this.paramsTT1(f), niveau } })
                .pipe(catchError(this.handleError))
        );

    exportPortefeuilleEcheances$ = (f: FiltresTT1) =>
        this.http.get(`${this.server}/ecredit/portefeuille/echeances/export`, {
            params: this.paramsTT1(f),
            responseType: 'blob',
            observe: 'response'
        });

    // ==================== Affectation des credits aux agents (V159) ====================

    getPortefeuilleAffectations$ = (codAgencia: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/affectations`, { params: { codAgencia } }).pipe(catchError(this.handleError));

    affecterCredits$ = (body: { codAgencia: string; numCreditos: number[]; agentUserId: number; motif?: string; typeAffectation?: string }) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/portefeuille/affectations`, body).pipe(catchError(this.handleError));

    getContentieux$ = (codAgencia?: string) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/portefeuille/affectations/contentieux`, codAgencia ? { params: { codAgencia } } : {})
            .pipe(catchError(this.handleError));

    passerAuContentieux$ = (body: { codAgencia: string; numCreditos: number[]; motif?: string; agentUserId?: number }) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/portefeuille/affectations/contentieux`, body).pipe(catchError(this.handleError));

    leverContentieux$ = (body: { codAgencia: string; numCreditos: number[]; motif?: string }) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/portefeuille/affectations/contentieux/lever`, body).pipe(catchError(this.handleError));

    desaffecterCredits$ = (body: { codAgencia: string; numCreditos: number[]; motif?: string; typeAffectation?: string }) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/portefeuille/affectations/desaffecter`, body).pipe(catchError(this.handleError));

    getCompteurAffectations$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/affectations/compteur`).pipe(catchError(this.handleError));

    getSyntheseAffectations$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/affectations/synthese`).pipe(catchError(this.handleError));

    exportAffectations$ = (codAgencia: string) =>
        this.http.get(`${this.server}/ecredit/portefeuille/affectations/export`, { params: { codAgencia }, responseType: 'blob', observe: 'response' });

    exportSyntheseAffectations$ = () => this.http.get(`${this.server}/ecredit/portefeuille/affectations/synthese/export`, { responseType: 'blob', observe: 'response' });

    // Appréciation des agents de crédit (V164)
    getScoresAgents$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/scores`).pipe(catchError(this.handleError));
    getFicheScoreAgent$ = (agentUserId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/scores/${agentUserId}`).pipe(catchError(this.handleError));
    recalculerScoresAgents$ = () => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/portefeuille/scores/recalculer`, {}).pipe(catchError(this.handleError));
    exportScoresAgents$ = () => this.http.get(`${this.server}/ecredit/portefeuille/scores/export`, { responseType: 'blob', observe: 'response' });

    // ==================== Portefeuille a risque par agent et par produit (lot 1, 29/10/2026) ====================
    getPortefeuilleRisque$ = (codAgencia: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/risque`, { params: { codAgencia } }).pipe(catchError(this.handleError));
    getPortefeuilleRisqueCredits$ = (codAgencia: string, tipCredito: number | null, agent: string | null, tranche: string | null) => {
        const params: Record<string, string | number> = { codAgencia };
        if (tipCredito !== null && tipCredito !== undefined) params['tipCredito'] = tipCredito;
        if (agent) params['agent'] = agent;
        if (tranche) params['tranche'] = tranche;
        return <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/risque/credits`, { params }).pipe(catchError(this.handleError));
    };
    // ---------------------------------------------------------------- score de confiance (lots 1 a 3)

    /** Repartition des classes de confiance, derniere photo mensuelle, bornee au perimetre. */
    repartitionConfiance$ = (mois?: string) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/score-confiance/repartition`, { params: mois ? { mois } : {} })
            .pipe(catchError(this.handleError));

    /** Membres passes dans une classe moins bonne d'un mois sur l'autre. */
    degradationsConfiance$ = (mois?: string) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/score-confiance/degradations`, { params: mois ? { mois } : {} })
            .pipe(catchError(this.handleError));

    /** Historique du score d'un membre : ce qui a ete vu, et quand. */
    historiqueConfiance$ = (numeroMembre: string) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/score-confiance/historique/${numeroMembre}`)
            .pipe(catchError(this.handleError));

    /** Relance la photo mensuelle (habilitation ADMIN_OUTILS exigee cote serveur). */
    photoConfiance$ = (mois?: string) =>
        <Observable<IResponse>>this.http
            .post<IResponse>(`${this.server}/ecredit/score-confiance/photo`, {}, { params: mois ? { mois } : {} })
            .pipe(catchError(this.handleError));

    /**
     * Lance le test retrospectif. Il tourne en tache de fond : la reponse dit seulement qu'il
     * est parti, le resultat se lit avec resultatCalibrage$.
     */
    calibrerConfiance$ = (date: string, limite = 300) =>
        <Observable<IResponse>>this.http
            .post<IResponse>(`${this.server}/ecredit/score-confiance/calibrer`, {}, { params: { date, limite } })
            .pipe(catchError(this.handleError));

    /** Avancee et resultat du test retrospectif a une date donnee. */
    resultatCalibrage$ = (date: string) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/score-confiance/calibrage`, { params: { date } })
            .pipe(catchError(this.handleError));

    exportPortefeuilleRisque$ = (codAgencia: string) => this.http.get(`${this.server}/ecredit/portefeuille/risque/export`, { params: { codAgencia }, responseType: 'blob', observe: 'response' });
    // Lot 2 : perimetre (produit en direct, agents par la photo), familles et seuils
    getPortefeuilleRisqueReseau$ = (niveau: string, agenceId: number | null, delegationId: number | null) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/risque/reseau`, { params: this.paramsRisqueReseau(niveau, agenceId, delegationId) }).pipe(catchError(this.handleError));
    exportPortefeuilleRisqueReseau$ = (niveau: string, agenceId: number | null, delegationId: number | null) =>
        this.http.get(`${this.server}/ecredit/portefeuille/risque/reseau/export`, { params: this.paramsRisqueReseau(niveau, agenceId, delegationId), responseType: 'blob', observe: 'response' });
    private paramsRisqueReseau(niveau: string, agenceId: number | null, delegationId: number | null): Record<string, string | number> {
        const params: Record<string, string | number> = { niveau: niveau || 'auto' };
        if (agenceId !== null && agenceId !== undefined) params['agenceId'] = agenceId;
        if (delegationId !== null && delegationId !== undefined) params['delegationId'] = delegationId;
        return params;
    }
    lancerPhotoRisque$ = () => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/portefeuille/risque/photo`, {}).pipe(catchError(this.handleError));
    getFamillesRisque$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/risque/familles`).pipe(catchError(this.handleError));
    enregistrerFamilleRisque$ = (body: { tipCredito: number; libelleSaf?: string | null; famille?: string | null; libelleCourt?: string | null; seuilPar30?: number | null; seuilPar90?: number | null }) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/portefeuille/risque/familles`, body).pipe(catchError(this.handleError));
    enregistrerSeuilsRisque$ = (body: { seuilPar30: number; seuilPar90: number }) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/portefeuille/risque/seuils`, body).pipe(catchError(this.handleError));

    // Barometre d'usage de la plateforme (V174, lot 1) : DG, DE, DSIG et DR.
    getUsagePlateforme$ = (jour?: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/usage${jour ? '?jour=' + jour : ''}`).pipe(catchError(this.handleError));
    exportUsagePlateforme$ = (jour?: string) =>
        this.http.get(`${this.server}/ecredit/usage/export${jour ? '?jour=' + jour : ''}`, { responseType: 'blob', observe: 'response' });
    getTendanceUsage$ = (semaines = 12) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/usage/tendance?semaines=${semaines}`).pipe(catchError(this.handleError));

    getHistoriqueAffectation$ = (codAgencia: string, numCredito: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/affectations/${codAgencia}/${numCredito}/historique`).pipe(catchError(this.handleError));

    // ==================== « Donnees SAF au … » (aiguillage production / sauvegarde) ====================

    private donneesSaf$?: Observable<DonneesSaf | null>;
    private donneesSafDepuis = 0;

    /** Un appel au plus par minute, partage entre les pages (le message « restauration en cours » doit disparaitre vite). */
    getDonneesSaf$ = (): Observable<DonneesSaf | null> => {
        if (!this.donneesSaf$ || Date.now() - this.donneesSafDepuis > 60000) {
            this.donneesSafDepuis = Date.now();
            this.donneesSaf$ = this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/donnees-saf`).pipe(
                map((r) => (r.data?.donneesSaf || null) as DonneesSaf | null),
                catchError(() => of(null)),
                shareReplay(1)
            );
        }
        return this.donneesSaf$;
    };

    // ==================== Rapports du reseau : indicateurs mensuels (V167) ====================

    getRapportMensuel$ = (annee: number, mois: number, module = 'MENSUEL') =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapports/mensuels`, { params: { annee, mois, module } }).pipe(catchError(this.handleError));

    getRapportAnnuel$ = (module: string, annee: number, codAgencia: string | null, agenceId: number | null) =>
        <Observable<IResponse>>(
            this.http
                .get<IResponse>(`${this.server}/ecredit/rapports/mensuels/annuel`, { params: { module, annee, ...(codAgencia ? { codAgencia } : {}), ...(agenceId ? { agenceId } : {}) } })
                .pipe(catchError(this.handleError))
        );

    enregistrerBrouillonRapportMensuel$ = (id: number, body: BrouillonRapport) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/rapports/mensuels/${id}/brouillon`, body).pipe(catchError(this.handleError));

    soumettreRapportMensuel$ = (annee: number, mois: number, codes: string[], module = 'MENSUEL') =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/rapports/mensuels/soumettre`, { module, annee, mois, codes }).pipe(catchError(this.handleError));

    validerRapportMensuel$ = (ids: number[]) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/rapports/mensuels/valider`, { ids }).pipe(catchError(this.handleError));

    renvoyerRapportMensuel$ = (ids: number[], motif: string) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/rapports/mensuels/renvoyer`, { ids, motif }).pipe(catchError(this.handleError));

    consoliderRapportMensuel$ = (annee: number, mois: number, module = 'MENSUEL') =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/rapports/mensuels/consolider`, { module, annee, mois, codes: [] }).pipe(catchError(this.handleError));

    actualiserControleSafRapportMensuel$ = (annee: number, mois: number) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/rapports/mensuels/controle-saf`, { module: 'MENSUEL', annee, mois, codes: [] }).pipe(catchError(this.handleError));

    getDesignationsRapport$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/rapports/mensuels/designations`).pipe(catchError(this.handleError));

    designerAgentRapport$ = (codAgencia: string, agentUserId: number) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/rapports/mensuels/designations`, { codAgencia, agentUserId }).pipe(catchError(this.handleError));

    retirerAgentRapport$ = (codAgencia: string, agentUserId: number) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/rapports/mensuels/designations/retirer`, { codAgencia, agentUserId }).pipe(catchError(this.handleError));

    exportRapportMensuel$ = (annee: number, mois: number, module = 'MENSUEL', agenceId: number | null = null) =>
        this.http.get(`${this.server}/ecredit/rapports/mensuels/export`, { params: { annee, mois, module, ...(agenceId ? { agenceId } : {}) }, responseType: 'blob', observe: 'response' });

    getPortefeuilleEcheancier$ = (codAgencia: string, numCredito: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/credits/${codAgencia}/${numCredito}/echeancier`).pipe(catchError(this.handleError));
    // Cautions connues de digi pour un client SAF (lot 2 du 24/10/2026).
    // Credits a solde negatif dans SAF (V177) : page reservee au service DSIG.
    getCreditsNegatifs$ = (corriges = false) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/credits-negatifs?corriges=${corriges}`).pipe(catchError(this.handleError));
    suiviCreditNegatif$ = (id: number, commentaire: string | null, traite: boolean) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/credits-negatifs/${id}/suivi`, { commentaire, traite }).pipe(catchError(this.handleError));
    verifierCreditNegatif$ = (id: number) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/credits-negatifs/${id}/verifier`, {}).pipe(catchError(this.handleError));
    completerPreuveCreditNegatif$ = (id: number) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/credits-negatifs/${id}/completer-preuve`, {}).pipe(catchError(this.handleError));
    verifierCreditsNegatifsPrisEnCharge$ = () =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/credits-negatifs/verifier-pris-en-charge`, {}).pipe(catchError(this.handleError));
    exportCreditsNegatifs$ = (corriges = false) =>
        this.http.get(`${this.server}/ecredit/credits-negatifs/export?corriges=${corriges}`, { responseType: 'blob', observe: 'response' });
    // Dossier SAF d'un credit negatif : les 5 tables du script d'extraction DSIG (29/10/2026)
    // ==================== Journaux du service Audit (lot 2, 30/10/2026) ====================
    getAuditDecisions$ = (f: { dossier: number | null; acteur: string | null; evenement: string | null; etat: string | null; du: string | null; au: string | null }, page: number, size: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/audit/decisions`, { params: { ...this.paramsAudit(f), page, size } }).pipe(catchError(this.handleError));
    getAuditDecisionsSynthese$ = () =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/audit/decisions/synthese`).pipe(catchError(this.handleError));
    exportAuditDecisions$ = (f: { dossier: number | null; acteur: string | null; evenement: string | null; etat: string | null; du: string | null; au: string | null }) =>
        this.http.get(`${this.server}/ecredit/audit/decisions/export`, { params: this.paramsAudit(f), responseType: 'blob', observe: 'response' });
    private paramsAudit(f: { dossier: number | null; acteur: string | null; evenement: string | null; etat: string | null; du: string | null; au: string | null }): Record<string, string | number> {
        const p: Record<string, string | number> = {};
        if (f.dossier !== null && f.dossier !== undefined) p['dossier'] = f.dossier;
        if (f.acteur) p['acteur'] = f.acteur;
        if (f.evenement) p['evenement'] = f.evenement;
        if (f.etat) p['etat'] = f.etat;
        if (f.du) p['du'] = f.du;
        if (f.au) p['au'] = f.au;
        return p;
    }
    getAuditAnnulations$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/audit/annulations`).pipe(catchError(this.handleError));
    exportAuditAnnulations$ = () => this.http.get(`${this.server}/ecredit/audit/annulations/export`, { responseType: 'blob', observe: 'response' });
    getAuditNumerosMembre$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/audit/numeros-membre`).pipe(catchError(this.handleError));
    exportAuditNumerosMembre$ = () => this.http.get(`${this.server}/ecredit/audit/numeros-membre/export`, { responseType: 'blob', observe: 'response' });
    getAuditComptes$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/audit/comptes`).pipe(catchError(this.handleError));
    exportAuditComptes$ = () => this.http.get(`${this.server}/ecredit/audit/comptes/export`, { responseType: 'blob', observe: 'response' });
    // ==================== Actions sensibles, delais et derogations (lot 3, 30/10/2026) ====================
    getAuditActions$ = (f: { type: string | null; compte: string | null; recherche: string | null; du: string | null; au: string | null }, page: number, size: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/audit/actions`, { params: { ...this.paramsActions(f), page, size } }).pipe(catchError(this.handleError));
    getAuditActionsSynthese$ = () =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/audit/actions/synthese`).pipe(catchError(this.handleError));
    exportAuditActions$ = (f: { type: string | null; compte: string | null; recherche: string | null; du: string | null; au: string | null }) =>
        this.http.get(`${this.server}/ecredit/audit/actions/export`, { params: this.paramsActions(f), responseType: 'blob', observe: 'response' });
    private paramsActions(f: { type: string | null; compte: string | null; recherche: string | null; du: string | null; au: string | null }): Record<string, string | number> {
        const p: Record<string, string | number> = {};
        if (f.type) p['type'] = f.type;
        if (f.compte) p['compte'] = f.compte;
        if (f.recherche) p['recherche'] = f.recherche;
        if (f.du) p['du'] = f.du;
        if (f.au) p['au'] = f.au;
        return p;
    }
    getAuditDelais$ = (seuilJours: number | null) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/audit/delais`, { params: seuilJours ? { seuilJours } : {} }).pipe(catchError(this.handleError));
    exportAuditDelais$ = (seuilJours: number | null) =>
        this.http.get(`${this.server}/ecredit/audit/delais/export`, { params: seuilJours ? { seuilJours } : {}, responseType: 'blob', observe: 'response' });

    getTendanceRisque$ = (jours = 30, agenceId: number | null = null, delegationId: number | null = null) => {
        const p: Record<string, string | number> = { jours };
        if (agenceId) p['agenceId'] = agenceId;
        if (delegationId) p['delegationId'] = delegationId;
        return <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/risque/tendance`, { params: p }).pipe(catchError(this.handleError));
    };

    // ==================== Synthese hebdomadaire de direction (V198) ====================
    getSyntheseDirection$ = (reference: string | null = null) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/synthese-direction`, { params: reference ? { reference } : {} })
            .pipe(catchError(this.handleError));
    getSyntheseDirectionHistorique$ = (limite = 12) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/synthese-direction/historique`, { params: { limite } })
            .pipe(catchError(this.handleError));
    getSyntheseDirectionDelegations$ = (semaine: string) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/synthese-direction/delegations`, { params: { semaine } })
            .pipe(catchError(this.handleError));
    essaiSyntheseDirection$ = () =>
        <Observable<IResponse>>this.http
            .post<IResponse>(`${this.server}/ecredit/synthese-direction/essai`, {})
            .pipe(catchError(this.handleError));
    envoyerSyntheseDirection$ = () =>
        <Observable<IResponse>>this.http
            .post<IResponse>(`${this.server}/ecredit/synthese-direction/envoyer`, {})
            .pipe(catchError(this.handleError));

    /**
     * Le volet lateral : ce qui attend l'utilisateur connecte, l'etat des donnees, et ses
     * agents. Aucun parametre — le jeton dit de qui il s'agit, et une ressource qui accepterait
     * un identifiant permettrait de lire le tableau d'un collegue.
     */
    getMonTableau$ = () =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/mon-tableau`).pipe(catchError(this.handleError));

    // ==================== Comptes de remboursement mal adosses (V196, lot 2) ====================
    getComptesMalAdosses$ = (f: { famille: string | null; etat: string | null; agence: string | null; saisiPar: string | null; recherche: string | null; inclureCorriges: boolean; tout: boolean }) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/comptes-mal-adosses`, { params: this.paramsMalAdosses(f) }).pipe(catchError(this.handleError));
    suiviCompteMalAdosse$ = (id: number, traite: boolean, commentaire: string | null) =>
        <Observable<IResponse>>this.http
            .post<IResponse>(`${this.server}/ecredit/comptes-mal-adosses/${id}/suivi`, {}, { params: commentaire ? { traite, commentaire } : { traite } })
            .pipe(catchError(this.handleError));
    /**
     * Confronte une anomalie a la production, tout de suite. La surveillance horaire referme
     * deja les anomalies corrigees, mais une fois par heure : l'agence qui vient de corriger
     * un compte verrait sa ligne rester « a traiter » jusqu'au passage suivant.
     */
    verifierCompteMalAdosse$ = (id: number) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/comptes-mal-adosses/${id}/verifier`, {}).pipe(catchError(this.handleError));
    /** Les anomalies prises en charge et encore ouvertes, confrontees d'un coup. */
    verifierPrisesEnChargeMalAdosses$ = () =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/comptes-mal-adosses/verifier-prises-en-charge`, {}).pipe(catchError(this.handleError));
    getDossierCompteMalAdosse$ = (id: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/comptes-mal-adosses/${id}/dossier`).pipe(catchError(this.handleError));
    exportComptesMalAdosses$ = (f: { famille: string | null; etat: string | null; agence: string | null; saisiPar: string | null; recherche: string | null; inclureCorriges: boolean; tout: boolean }) =>
        this.http.get(`${this.server}/ecredit/comptes-mal-adosses/export`, { params: this.paramsMalAdosses(f), responseType: 'blob', observe: 'response' });
    private paramsMalAdosses(f: { famille: string | null; etat: string | null; agence: string | null; saisiPar: string | null; recherche: string | null; inclureCorriges: boolean; tout: boolean }): Record<string, string | boolean> {
        const p: Record<string, string | boolean> = { inclureCorriges: f.inclureCorriges, tout: f.tout };
        if (f.famille) p['famille'] = f.famille;
        if (f.etat) p['etat'] = f.etat;
        if (f.agence) p['agence'] = f.agence;
        if (f.saisiPar) p['saisiPar'] = f.saisiPar;
        if (f.recherche) p['recherche'] = f.recherche;
        return p;
    }

    // ==================== Crédits clôturés avec reste dû (V240) ====================
    getCreditsCloturesResteDu$ = (f: FiltresCreditsClotures) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/credits-clotures-reste-du`, { params: this.paramsClotures(f) }).pipe(catchError(this.handleError));
    suiviCreditCloture$ = (id: number, traite: boolean, commentaire: string | null) =>
        <Observable<IResponse>>this.http
            .post<IResponse>(`${this.server}/ecredit/credits-clotures-reste-du/${id}/suivi`, {}, { params: commentaire ? { traite, commentaire } : { traite } })
            .pipe(catchError(this.handleError));
    /** Confronte un crédit à la base de production, tout de suite : s'il a été régularisé, la ligne se referme. */
    verifierCreditCloture$ = (id: number) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/credits-clotures-reste-du/${id}/verifier`, {}).pipe(catchError(this.handleError));
    verifierPrisesEnChargeClotures$ = () =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/credits-clotures-reste-du/verifier-prises-en-charge`, {}).pipe(catchError(this.handleError));
    getDossierCreditCloture$ = (id: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/credits-clotures-reste-du/${id}/dossier`).pipe(catchError(this.handleError));
    /** V242 : rétablit le crédit dans SAF (solde = capital ouvert, état C → D). Réservé à l'équipe opérationnelle de la DSIG. Le motif part dans le corps (accents). */
    retablirCreditCloture$ = (id: number, motif: string, numeroConfirme: number, leverRefinancement: boolean) =>
        <Observable<IResponse>>(
            this.http
                .post<IResponse>(`${this.server}/ecredit/credits-clotures-reste-du/${id}/retablir`, { motif, numeroConfirme, leverRefinancement })
                .pipe(catchError(this.handleError))
        );
    /** V242 : le journal des rétablissements, et le droit de ce compte d'en faire ou d'en annuler. */
    getRetablissementsCredits$ = () =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/credits-clotures-reste-du/retablissements`, { params: { _t: Date.now() } }).pipe(catchError(this.handleError));
    /** V242 : remet un crédit rétabli à son état initial dans SAF ; refusé si le crédit a changé depuis. */
    annulerRetablissementCredit$ = (retablissementId: number, motif: string, numeroConfirme: number) =>
        <Observable<IResponse>>(
            this.http
                .post<IResponse>(`${this.server}/ecredit/credits-clotures-reste-du/retablissements/${retablissementId}/annuler`, { motif, numeroConfirme })
                .pipe(catchError(this.handleError))
        );
    exportRetablissementsCredits$ = () => this.http.get(`${this.server}/ecredit/credits-clotures-reste-du/retablissements/export`, { responseType: 'blob', observe: 'response' });
    exportCreditsClotures$ = (f: FiltresCreditsClotures) =>
        this.http.get(`${this.server}/ecredit/credits-clotures-reste-du/export`, { params: this.paramsClotures(f), responseType: 'blob', observe: 'response' });
    private paramsClotures(f: FiltresCreditsClotures): Record<string, string | boolean> {
        const p: Record<string, string | boolean> = { recuperables: f.recuperables, inclureCorriges: f.inclureCorriges, tout: f.tout };
        // Le volet n'est envoyé que pour le second : sans lui, le serveur lit CLOTURE.
        if (f.volet && f.volet !== 'CLOTURE') p['volet'] = f.volet;
        if (f.famille) p['famille'] = f.famille;
        if (f.agence) p['agence'] = f.agence;
        if (f.saisiPar) p['saisiPar'] = f.saisiPar;
        if (f.recherche) p['recherche'] = f.recherche;
        return p;
    }

    // ==================== Comptes ouverts hors de l'agence du client (V214, lot 2) ====================
    getComptesHorsAgence$ = (f: { situation: string | null; etat: string | null; agence: string | null; agenceAgent: string | null; creePar: string | null; recherche: string | null; inclureCorriges: boolean; tout: boolean }) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/comptes-hors-agence`, { params: this.paramsHorsAgence(f) }).pipe(catchError(this.handleError));
    suiviCompteHorsAgence$ = (id: number, traite: boolean, commentaire: string | null) =>
        <Observable<IResponse>>this.http
            .post<IResponse>(`${this.server}/ecredit/comptes-hors-agence/${id}/suivi`, {}, { params: commentaire ? { traite, commentaire } : { traite } })
            .pipe(catchError(this.handleError));
    /** Confronte un compte a la production, tout de suite, sans attendre le passage horaire. */
    verifierCompteHorsAgence$ = (id: number) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/comptes-hors-agence/${id}/verifier`, {}).pipe(catchError(this.handleError));
    /** Les comptes pris en charge et encore ouverts, confrontes d'un coup. */
    verifierPrisesEnChargeHorsAgence$ = () =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/comptes-hors-agence/verifier-prises-en-charge`, {}).pipe(catchError(this.handleError));
    getDossierCompteHorsAgence$ = (id: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/comptes-hors-agence/${id}/dossier`).pipe(catchError(this.handleError));
    exportComptesHorsAgence$ = (f: { situation: string | null; etat: string | null; agence: string | null; agenceAgent: string | null; creePar: string | null; recherche: string | null; inclureCorriges: boolean; tout: boolean }) =>
        this.http.get(`${this.server}/ecredit/comptes-hors-agence/export`, { params: this.paramsHorsAgence(f), responseType: 'blob', observe: 'response' });
    private paramsHorsAgence(f: { situation: string | null; etat: string | null; agence: string | null; agenceAgent: string | null; creePar: string | null; recherche: string | null; inclureCorriges: boolean; tout: boolean }): Record<string, string | boolean> {
        const p: Record<string, string | boolean> = { inclureCorriges: f.inclureCorriges, tout: f.tout };
        if (f.situation) p['situation'] = f.situation;
        if (f.etat) p['etat'] = f.etat;
        if (f.agence) p['agence'] = f.agence;
        if (f.agenceAgent) p['agenceAgent'] = f.agenceAgent;
        if (f.creePar) p['creePar'] = f.creePar;
        if (f.recherche) p['recherche'] = f.recherche;
        return p;
    }


    // ==================== Membres en anomalie (V233, lot 2) ====================
    getMembresAnomalie$ = (f: FiltresMembresAnomalie) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/membres-anomalie`, { params: this.paramsMembresAnomalie(f) }).pipe(catchError(this.handleError));
    exportMembresAnomalie$ = (f: FiltresMembresAnomalie) =>
        this.http.get(`${this.server}/ecredit/membres-anomalie/export`, { params: this.paramsMembresAnomalie(f), responseType: 'blob', observe: 'response' });
    // V234 : relit dans SAF production les fiches ouvertes du périmètre (ou une seule) et ferme les corrigées.
    verifierMembresAnomalie$ = () => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/membres-anomalie/verifier`, {}).pipe(catchError(this.handleError));
    verifierMembreAnomalie$ = (id: number) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/membres-anomalie/${id}/verifier`, {}).pipe(catchError(this.handleError));
    private paramsMembresAnomalie(f: FiltresMembresAnomalie): Record<string, string | boolean> {
        const p: Record<string, string | boolean> = { tout: f.tout };
        if (f.etat) p['etat'] = f.etat;
        if (f.agence) p['agence'] = f.agence;
        if (f.creePar) p['creePar'] = f.creePar;
        if (f.anomalie) p['anomalie'] = f.anomalie;
        if (f.recherche) p['recherche'] = f.recherche;
        return p;
    }

    // Habilitations par departement (V178) : le porte-cles du compte connecte.
    getHabilitations$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/habilitations/moi`).pipe(catchError(this.handleError));
    // Verification d'un numero de membre dans SAF production, a la saisie d'une demande (26/10/2026).
    verifierMembreSaf$ = (numero: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/membres/${encodeURIComponent(numero)}/verification`).pipe(catchError(this.handleError));
    getMembresInconnus$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/membres/inconnus`).pipe(catchError(this.handleError));
    // Etat du jour de la plateforme (lot 3) : poste de supervision de la DSIG.
    getEtatDuJour$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/usage/etat-du-jour`).pipe(catchError(this.handleError));
    getMatriceHabilitations$ = (service?: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/habilitations/matrice${service ? '?service=' + encodeURIComponent(service) : ''}`).pipe(catchError(this.handleError));
    reglerHabilitation$ = (departementId: number, rubrique: string, accorde: boolean) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/habilitations/matrice`, { departementId, rubrique, accorde }).pipe(catchError(this.handleError));
    basculerHabilitations$ = (actif: boolean) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/habilitations/bascule?actif=${actif}`, {}).pipe(catchError(this.handleError));
    getDepartementDuCompte$ = (userId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/habilitations/comptes/${userId}/departement`).pipe(catchError(this.handleError));
    affecterDepartementHabilitation$ = (userId: number, departementId: number | null) =>
        <Observable<IResponse>>(
            this.http
                .put<IResponse>(`${this.server}/ecredit/habilitations/comptes/${userId}/departement${departementId ? '?departementId=' + departementId : ''}`, {})
                .pipe(catchError(this.handleError))
        );
    getDepartementsHabilitation$ = (service?: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/habilitations/departements${service ? '?service=' + encodeURIComponent(service) : ''}`).pipe(catchError(this.handleError));

    getCautionsClient$ = (codCliente: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/portefeuille/clients/${codCliente}/cautions`).pipe(catchError(this.handleError));

    getAAffecterDA$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/a-affecter-da`).pipe(catchError(this.handleError));

    affecterAC$ = (demandeId: number, agentUserId: number) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/affecter-ac`, { agentUserId }).pipe(catchError(this.handleError));

    annulerAccueil$ = (demandeId: number, motif: string) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/annuler-accueil`, { motif }).pipe(catchError(this.handleError));

    // AC - demandes affectees par le DA
    getMesAffectationsAC$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/mes-affectations-ac`).pipe(catchError(this.handleError));

    prendreEnChargeAC$ = (demandeId: number) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/prendre-en-charge-ac`, {}).pipe(catchError(this.handleError));

    // ==================== CREDIT GROUPE (analyse agricole CAS / CAS-R) ====================

    getAnalyseAgricole$ = (demandeId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/groupe/analyse-agricole/${demandeId}`).pipe(catchError(this.handleError));

    saveAnalyseAgricole$ = (demandeId: number, analyse: any) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/groupe/analyse-agricole/${demandeId}`, analyse).pipe(catchError(this.handleError));

    // ==================== ECHEANCIER PREVISIONNEL AVEC MORATOIRE (V147) ====================

    /** Aperçu en saisie : même calcul que le backend (capital constant, intérêt mensuel sur capital restant). */
    simulerEcheancier$ = (p: { montant: number; taux: number; duree: number; moratoire: number; nombreEcheances: number; dateOctroi?: string | null }) => {
        let params = new HttpParams()
            .set('montant', String(p.montant))
            .set('taux', String(p.taux ?? 0))
            .set('duree', String(p.duree))
            .set('moratoire', String(p.moratoire ?? 0))
            .set('nombreEcheances', String(p.nombreEcheances));
        if (p.dateOctroi) {
            params = params.set('dateOctroi', p.dateOctroi);
        }
        return <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/echeancier/simulation`, { params }).pipe(catchError(this.handleError));
    };

    /** Échéancier d'une demande enregistrée (modalités sollicitées). */
    getEcheancierDemande$ = (demandeId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/echeancier/demande/${demandeId}`).pipe(catchError(this.handleError));

    // ==================== SIMULATEUR DE CREDIT (lot 1, capital constant) ====================

    /** Produits ouverts au simulateur et listes de choix (périodicités, bases, modes). */
    getSimulateurReferentiel$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/simulateur/referentiel`).pipe(catchError(this.handleError));

    /** Combien le membre remboursera : échéancier calculé par le serveur. */
    simulerCredit$ = (simulation: Record<string, unknown>) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/simulateur/echeancier`, simulation).pipe(catchError(this.handleError));

    /** Combien le membre peut emprunter, d'après ce qu'il peut payer par échéance. */
    simulerCapaciteCredit$ = (simulation: Record<string, unknown>) =>
        <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/simulateur/capacite`, simulation).pipe(catchError(this.handleError));

    exportSimulationCredit$ = (simulation: Record<string, unknown>) => this.http.post(`${this.server}/ecredit/simulateur/export`, simulation, { responseType: 'blob', observe: 'response' });

    // ==================== CREDIT FONCTIONNAIRE (analyse charges & quotite) ====================

    getAnalyseChargesFonctionnaire$ = (demandeId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/fonctionnaire/analyse-charges/${demandeId}`).pipe(catchError(this.handleError));

    saveAnalyseChargesFonctionnaire$ = (demandeId: number, analyse: any) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/fonctionnaire/analyse-charges/${demandeId}`, analyse).pipe(catchError(this.handleError));

    getPiecesDemande$ = (demandeId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/fonctionnaire/pieces/${demandeId}`).pipe(catchError(this.handleError));

    /** Dossier de pré-saisie (V236) : membre SAF, crédits et score, verdict Renouvellement, demande de référence, anti-doublon. */
    getPreSaisie$ = (numeroMembre: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/demandes/pre-saisie/${encodeURIComponent(numeroMembre)}`).pipe(catchError(this.handleError));

    /** Lecture DA d'un dossier : dossier d'origine, champs modifiés, crédit en cours et score à la saisie. */
    getRenouvellementDossier$ = (demandeId: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/demandes/pre-saisie/dossiers/${demandeId}/renouvellement`).pipe(catchError(this.handleError));

    /** Pré-saisie par clé secondaire : agence SAF + numéro de crédit → membre titulaire + dossier. */
    getPreSaisieParCredit$ = (codAgencia: string, numCredito: number) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/demandes/pre-saisie/par-credit/${encodeURIComponent(codAgencia)}/${numCredito}`).pipe(catchError(this.handleError));

    /** Anti-doublon : demande encore en cours d'un membre (ni rejetée ni validée définitivement). */
    getDemandeEnCours$ = (numeroMembre: string) =>
        <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/demande-en-cours/${numeroMembre}`).pipe(catchError(this.handleError));

    /** Transformation d'un crédit existant (avant intégration) en crédit fonctionnaire. */
    transformerEnFonctionnaire$ = (demandeId: number, extension: any) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/demande/${demandeId}/transformer-fonctionnaire`, extension).pipe(catchError(this.handleError));

    uploadPieceDemande$ = (demandeId: number, typePiece: string, file: File) => {
        const formData = new FormData();
        formData.append('typePiece', typePiece);
        formData.append('file', file);
        return <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/fonctionnaire/pieces/${demandeId}`, formData).pipe(catchError(this.handleError));
    };

    deletePieceDemande$ = (pieceJointeId: number) =>
        <Observable<IResponse>>this.http.delete<IResponse>(`${this.server}/ecredit/fonctionnaire/pieces/${pieceJointeId}`).pipe(catchError(this.handleError));

    // DA - gestion des fonctions d'agence
    getAgentsAgence$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/agents-agence`).pipe(catchError(this.handleError));

    setAgentFonction$ = (userId: number, fonction: 'ACCUEIL' | 'CREDIT' | 'CONTENTIEUX', actif: boolean) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/agents/${userId}/fonction`, { fonction, actif }).pipe(catchError(this.handleError));

    getMesFonctions$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/mes-fonctions`).pipe(catchError(this.handleError));

    // ==================== CAMPAGNES SMS (environnement digital) ====================

    creerCampagneSms$ = (nom: string, message: string) => <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/sms/campagnes`, { nom, message }).pipe(catchError(this.handleError));

    chargerRepertoireCampagne$ = (campagneId: number, repertoireId: number) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/sms/campagnes/${campagneId}/charger-repertoire/${repertoireId}`, {}).pipe(catchError(this.handleError));

    // Repertoires de diffusion (charges en amont par le responsable digital)
    getRepertoiresSms$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/sms/repertoires`).pipe(catchError(this.handleError));

    rechargerRepertoireSms$ = (repertoireId: number, fichier: File) => {
        const formData = new FormData();
        formData.append('fichier', fichier);
        return <Observable<IResponse>>this.http.post<IResponse>(`${this.server}/ecredit/sms/repertoires/${repertoireId}/recharger`, formData).pipe(catchError(this.handleError));
    };

    /** Les numeros d'un repertoire, page par page, avec recherche d'un numero precis. */
    getNumerosRepertoireSms$ = (repertoireId: number, page = 0, size = 50, recherche = '') =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/sms/repertoires/${repertoireId}/numeros`, {
                params: recherche ? { page, size, recherche } : { page, size }
            })
            .pipe(catchError(this.handleError));

    /** Historique des chargements d'un repertoire (journalise depuis aout, affiche depuis le lot 0). */
    getChargementsRepertoireSms$ = (repertoireId: number) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/sms/repertoires/${repertoireId}/chargements`)
            .pipe(catchError(this.handleError));

    // ---------------------------------------------------------------- desinscription SMS (lot 1)

    /** Liste des numeros exclus des campagnes, avec recherche. */
    getOptoutSms$ = (recherche = '', page = 0, size = 50) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/sms/optout`, {
                params: recherche ? { recherche, page, size } : { page, size }
            })
            .pipe(catchError(this.handleError));

    /** Etat et histoire d'un numero : exclu ou non, depuis quand, sur quelle demande. */
    rechercherOptoutSms$ = (telephone: string) =>
        <Observable<IResponse>>this.http
            .get<IResponse>(`${this.server}/ecredit/sms/optout/${encodeURIComponent(telephone)}`)
            .pipe(catchError(this.handleError));

    /** Retire un numero des campagnes. Motif obligatoire. */
    exclureSms$ = (telephone: string, origine: string, motif: string) =>
        <Observable<IResponse>>this.http
            .post<IResponse>(`${this.server}/ecredit/sms/optout`, { telephone, origine, motif })
            .pipe(catchError(this.handleError));

    /** Reinscrit un numero. Reserve a l'administrateur cote serveur. */
    leverOptoutSms$ = (telephone: string, motif: string) =>
        <Observable<IResponse>>this.http
            .post<IResponse>(`${this.server}/ecredit/sms/optout/lever`, { telephone, motif })
            .pipe(catchError(this.handleError));

    getCampagnesSms$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/sms/campagnes`).pipe(catchError(this.handleError));

    getCampagneSmsStats$ = (campagneId: number) => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/sms/campagnes/${campagneId}/stats`).pipe(catchError(this.handleError));

    getDestinatairesSms$ = (campagneId: number, statut?: string, page = 0, size = 50) => {
        const filtre = statut ? `&statut=${statut}` : '';
        return <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/sms/campagnes/${campagneId}/destinataires?page=${page}&size=${size}${filtre}`).pipe(catchError(this.handleError));
    };

    lancerCampagneSms$ = (campagneId: number) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/sms/campagnes/${campagneId}/lancer`, {}).pipe(catchError(this.handleError));

    pauseCampagneSms$ = (campagneId: number) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/sms/campagnes/${campagneId}/pause`, {}).pipe(catchError(this.handleError));

    reprendreCampagneSms$ = (campagneId: number) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/sms/campagnes/${campagneId}/reprendre`, {}).pipe(catchError(this.handleError));

    annulerCampagneSms$ = (campagneId: number) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/sms/campagnes/${campagneId}/annuler`, {}).pipe(catchError(this.handleError));

    // DR
    getAValiderDR$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/a-valider-dr`).pipe(catchError(this.handleError));

    validerDR$ = (demandeId: number, avis: string) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/valider-dr`, { avis }).pipe(catchError(this.handleError));

    rejeterDR$ = (demandeId: number, body: { motifRejet: string; sectionsARevoir: string[]; instructions?: string }) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/rejeter-dr`, body).pipe(catchError(this.handleError));

    // DE
    getAValiderDE$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/a-valider-de`).pipe(catchError(this.handleError));

    getSuiviGlobalDE$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/suivi-global-de`).pipe(catchError(this.handleError));

    // DA / DR - suivi des credits de leur reseau (perimetre impose cote serveur : agence pour DA, delegation pour DR)
    getSuiviGlobalReseau$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/suivi-global-reseau`).pipe(catchError(this.handleError));

    getValidesDE$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/valides-de`).pipe(catchError(this.handleError));

    // DI (Direction Inspection) - credits valides par le DR, tout le reseau
    getInspectionCreditsDR$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/inspection-credits-dr`).pipe(catchError(this.handleError));

    validerDE$ = (demandeId: number, avis: string) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/valider-de`, { avis }).pipe(catchError(this.handleError));

    rejeterDE$ = (demandeId: number, body: { motifRejet: string; sectionsARevoir: string[]; instructions?: string }) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/rejeter-de`, body).pipe(catchError(this.handleError));

    // DR lists for correction
    getEnCorrectionDE$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/en-correction-de`).pipe(catchError(this.handleError));

    /** Les dossiers rejetes par le DR (sa delegation), en attente de correction par le DA. */
    getRejetsDrEnAttente$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/rejets-dr-en-attente`).pipe(catchError(this.handleError));

    // DG (Directeur General)
    getAValiderDG$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/a-valider-dg`).pipe(catchError(this.handleError));

    getValidesDG$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/valides-dg`).pipe(catchError(this.handleError));

    validerDG$ = (demandeId: number, avis: string) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/valider-dg`, { avis }).pipe(catchError(this.handleError));

    rejeterDG$ = (demandeId: number, motifRejet: string) => <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/rejeter-dg`, { motifRejet }).pipe(catchError(this.handleError));

    // DE : confirmation du rejet DG
    getRejetsDGAConfirmer$ = () => <Observable<IResponse>>this.http.get<IResponse>(`${this.server}/ecredit/workflow/rejets-dg-a-confirmer`).pipe(catchError(this.handleError));

    confirmerRejetDG$ = (demandeId: number, instructions: string, sectionsARevoir: string[]) =>
        <Observable<IResponse>>this.http.put<IResponse>(`${this.server}/ecredit/workflow/${demandeId}/confirmer-rejet-dg`, { instructions, sectionsARevoir }).pipe(catchError(this.handleError));

    // ==================== CORRECTION DEMANDE COMPLETE ====================

    updateDemandeComplete$ = (demandeId: number, demande: any): Observable<IResponse> => this.http.put<IResponse>(`${this.server}/ecredit/updateDemandeComplete/${demandeId}`, demande).pipe(catchError(this.handleError));
}
