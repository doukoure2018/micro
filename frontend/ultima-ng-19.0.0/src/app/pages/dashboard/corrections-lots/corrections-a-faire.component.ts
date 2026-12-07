import { IResponse } from '@/interface/response';
import { UserService } from '@/service/user.service';
import { CommonModule } from '@angular/common';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { SelectModule } from 'primeng/select';
import { TableModule } from 'primeng/table';
import { TagModule } from 'primeng/tag';
import { TooltipModule } from 'primeng/tooltip';
import { LIBELLES_FICHE, dateFr, severiteFiche } from './outils-lots';

/**
 * Page « Corrections à faire » de l'agent (V230, lot 1).
 *
 * Les fiches que le directeur d'agence a importées pour le point de service de l'agent, avec le
 * nombre de jours écoulés depuis l'import. Chaque fiche ouvre l'écran qui convient à son état :
 * la correction, le contrôle avant / après, ou la reprise après rejet. Une correction n'est pas
 * validée par celui qui l'a saisie : le bouton le dit avant que le serveur ne le refuse.
 */
@Component({
    selector: 'app-corrections-a-faire',
    standalone: true,
    imports: [CommonModule, FormsModule, ButtonModule, InputTextModule, SelectModule, TableModule, TagModule, TooltipModule],
    template: `
        <div class="card">
            <div class="flex flex-wrap justify-between items-center gap-3 mb-3">
                <h2 class="text-xl font-bold m-0">Corrections à faire</h2>
                <button pButton type="button" icon="pi pi-refresh" label="Actualiser" class="p-button-text" [loading]="chargement()" (click)="charger()"></button>
            </div>
            @if (erreur()) {
            <div class="p-3 rounded border border-red-300 bg-red-50 text-red-800">{{ erreur() }}</div>
            } @else {
            <p class="text-gray-700 mt-0">Fiches de membres que votre directeur d'agence a importées pour votre point de service. Le compteur part du jour de l'import.</p>
            <div class="flex flex-wrap gap-3 mb-3">
                @for (t of tuiles(); track t.etat) {
                <button type="button" class="px-4 py-2 rounded-lg border text-left cursor-pointer" [class.border-blue-500]="filtreEtat === t.etat" [class.bg-blue-50]="filtreEtat === t.etat" (click)="choisirEtat(t.etat)">
                    <div class="text-2xl font-bold">{{ t.nb }}</div>
                    <div class="text-sm text-gray-600">{{ t.libelle }}</div>
                </button>
                }
            </div>
            <div class="flex flex-wrap items-center gap-3 mb-2">
                <input pInputText type="text" [(ngModel)]="recherche" (input)="filtrer()" placeholder="Numéro ou nom du membre" />
                <span class="text-sm text-gray-600">{{ fichesFiltrees().length }} fiche(s)</span>
            </div>
            <p-table [value]="fichesFiltrees()" styleClass="p-datatable-sm" [paginator]="true" [rows]="25" [rowsPerPageOptions]="[25, 50, 100]" [rowHover]="true">
                <ng-template pTemplate="header">
                    <tr>
                        <th>N° membre</th>
                        <th>Membre</th>
                        <th>À corriger</th>
                        <th>Importée le</th>
                        <th>Depuis</th>
                        <th>État</th>
                        <th></th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-f>
                    <tr>
                        <td class="font-mono">{{ f.codCliente }}</td>
                        <td>{{ f.nomMembre }}</td>
                        <td>{{ f.observation }} @if (f.reprise) {<span class="ml-1 px-2 py-0.5 rounded bg-orange-100 text-orange-800 text-xs font-semibold whitespace-nowrap" [title]="'Déjà corrigé et validé le ' + date(f.corrigeAvantLe) + ' : le fichier le montre encore en anomalie'">Reprise</span>}</td>
                        <td>{{ date(f.dateImport) }}</td>
                        <td><span class="font-semibold" [class.text-red-600]="f.jours >= 30" [class.text-orange-600]="f.jours >= 15 && f.jours < 30">J+{{ f.jours }}</span></td>
                        <td>
                            <p-tag [value]="libelle(f.etat)" [severity]="severite(f.etat)"></p-tag>
                            @if (f.etat === 'A_VALIDER' && f.saisiPar) {<div class="text-xs text-gray-600 mt-1">saisie par {{ f.saisiPar }}</div>}
                        </td>
                        <td class="text-right whitespace-nowrap">
                            @if ((f.etat === 'A_CORRIGER' || f.etat === 'REJETEE') && !peutCorriger()) {
                            <span class="text-sm text-gray-600" pTooltip="La saisie d'une correction est réservée aux agents habilités de votre point de service."><i class="pi pi-lock mr-1"></i>À saisir par un agent habilité</span>
                            } @else if (f.etat === 'A_CORRIGER') {
                            <button pButton type="button" class="p-button-sm" icon="pi pi-user-edit" label="Corriger" (click)="ouvrir(f)"></button>
                            } @else if (f.etat === 'REJETEE') {
                            <button pButton type="button" class="p-button-sm p-button-danger" icon="pi pi-replay" label="Reprendre" (click)="ouvrir(f)"></button>
                            } @else if (f.etat === 'A_VALIDER' && !peutValider()) {
                            <span class="text-sm text-gray-600"><i class="pi pi-user mr-1"></i>À valider par un agent de crédit</span>
                            } @else if (f.etat === 'A_VALIDER' && f.saisiParUserId === moi() && !peutValiderSesSaisies()) {
                            <span class="text-sm text-gray-600" pTooltip="Une correction est validée par une autre personne que celle qui l'a saisie : un autre agent de votre point de service, ou votre directeur d'agence.">
                                <i class="pi pi-user mr-1"></i>À valider par un collègue
                            </span>
                            } @else if (f.etat === 'A_VALIDER') {
                            <button pButton type="button" class="p-button-sm p-button-success" icon="pi pi-check" label="Contrôler et valider" (click)="ouvrir(f)"></button>
                            }
                        </td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr><td colspan="7" class="text-center text-gray-500 py-4">{{ fiches().length ? 'Aucune fiche pour ce filtre' : "Aucune fiche à corriger : votre directeur d'agence n'a pas de lot en cours pour votre point de service." }}</td></tr>
                </ng-template>
            </p-table>
            }
        </div>
    `
})
export class CorrectionsAFaireComponent implements OnInit {
    private userService = inject(UserService);
    private destroyRef = inject(DestroyRef);
    private router = inject(Router);

    chargement = signal(false);
    erreur = signal<string | null>(null);
    moi = signal<number | null>(null);
    peutCorriger = signal(true);
    peutValider = signal(true);
    /** Agent autorisé dans le back-office : il saisit et valide ses propres corrections. */
    peutValiderSesSaisies = signal(false);
    fiches = signal<any[]>([]);
    fichesFiltrees = signal<any[]>([]);
    tuiles = signal<{ etat: string; libelle: string; nb: number }[]>([]);
    filtreEtat = 'RESTANTES';
    recherche = '';

    readonly date = dateFr;
    readonly severite = severiteFiche;
    libelle = (e: string) => LIBELLES_FICHE[e] || e;

    ngOnInit(): void {
        this.charger();
    }

    charger(): void {
        this.chargement.set(true);
        this.erreur.set(null);
        this.userService
            .correctionsAFaire$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    const a = (r.data as any)?.aFaire || {};
                    const fiches: any[] = a.fiches || [];
                    this.moi.set(a.userId ?? null);
                    this.peutCorriger.set(a.peutCorriger !== false);
                    this.peutValider.set(a.peutValider !== false);
                    this.peutValiderSesSaisies.set(a.peutValiderSesSaisies === true);
                    this.fiches.set(fiches);
                    const compte = (e: string) => fiches.filter((f) => f.etat === e).length;
                    this.tuiles.set([
                        { etat: 'RESTANTES', libelle: 'Restantes', nb: fiches.filter((f) => f.etat !== 'VALIDEE' && f.etat !== 'ECARTEE').length },
                        { etat: 'A_CORRIGER', libelle: 'À corriger', nb: compte('A_CORRIGER') },
                        { etat: 'A_VALIDER', libelle: 'Corrigées, à valider', nb: compte('A_VALIDER') },
                        { etat: 'REJETEE', libelle: 'Rejetées, à reprendre', nb: compte('REJETEE') },
                        { etat: 'VALIDEE', libelle: 'Validées dans SAF', nb: compte('VALIDEE') }
                    ]);
                    this.filtrer();
                    this.chargement.set(false);
                },
                error: (e) => {
                    this.chargement.set(false);
                    this.erreur.set(typeof e === 'string' ? e : e?.message || 'Impossible de lire vos corrections à faire');
                }
            });
    }

    choisirEtat(etat: string): void {
        this.filtreEtat = etat;
        this.filtrer();
    }

    filtrer(): void {
        const texte = this.recherche.trim().toLowerCase();
        this.fichesFiltrees.set(
            this.fiches().filter(
                (f) =>
                    (this.filtreEtat === 'RESTANTES' ? f.etat !== 'VALIDEE' && f.etat !== 'ECARTEE' : f.etat === this.filtreEtat) &&
                    (!texte || String(f.codCliente).includes(texte) || String(f.nomMembre || '').toLowerCase().includes(texte))
            )
        );
    }

    /** L'écran existant qui convient à l'état de la fiche. */
    ouvrir(f: any): void {
        if (f.etat === 'A_CORRIGER' && (f.reprise || f.saisiParUserId != null)) {
            // Reprise : le membre a déjà une correction dans digi. On rouvre CETTE correction pour la modifier ;
            // l'écran de création refuserait (« client déjà existant »).
            this.router.navigate(['/dashboards/update-correction-rejet', f.codCliente], { queryParams: { aCorriger: f.observation || null, retour: 'a-faire', reprise: 1 } });
        } else if (f.etat === 'A_CORRIGER') {
            this.router.navigate(['/dashboards/correction-physique'], { queryParams: { codCliente: f.codCliente, aCorriger: f.observation || null } });
        } else if (f.etat === 'REJETEE') {
            this.router.navigate(['/dashboards/update-correction-rejet', f.codCliente], { queryParams: { aCorriger: f.observation || null, retour: 'a-faire' } });
        } else {
            this.router.navigate(['/dashboards/correction-en-attente/detail', f.codCliente], { queryParams: { retour: 'a-faire' } });
        }
    }
}
