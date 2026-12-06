import { IResponse } from '@/interface/response';
import { UserService } from '@/service/user.service';
import { CommonModule } from '@angular/common';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ChartModule } from 'primeng/chart';
import { DialogModule } from 'primeng/dialog';
import { InputNumberModule } from 'primeng/inputnumber';
import { ProgressBarModule } from 'primeng/progressbar';
import { TableModule } from 'primeng/table';
import { TagModule } from 'primeng/tag';
import { ToastModule } from 'primeng/toast';
import { ToggleSwitchModule } from 'primeng/toggleswitch';
import { TooltipModule } from 'primeng/tooltip';
import { LIBELLES_FICHE, LIBELLES_LOT, dateFr, severiteFiche, severiteLot } from './outils-lots';

interface Etape {
    libelle: string;
    delegationId: number | null;
    agenceId: number | null;
}

/**
 * Page « Suivi des corrections » (V230, lot 2).
 *
 * Trois questions : où en est chaque lot, qui est en retard, le réseau avance-t-il. Chaque profil
 * voit son périmètre et descend par clic — réseau, délégation, agence, point de service, fiches.
 * Le serveur borne le niveau le plus haut : un DA ne voit ni ne déduit rien d'une autre agence.
 */
@Component({
    selector: 'app-suivi-corrections',
    standalone: true,
    imports: [CommonModule, FormsModule, ButtonModule, ChartModule, DialogModule, InputNumberModule, ProgressBarModule, TableModule, TagModule, ToastModule, ToggleSwitchModule, TooltipModule],
    providers: [MessageService],
    template: `
        <p-toast></p-toast>
        <div class="card">
            <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                <h2 class="text-xl font-bold m-0">Suivi des corrections</h2>
                <div class="flex flex-wrap items-center gap-3">
                    <label class="flex items-center gap-2 text-sm"><p-toggleswitch [(ngModel)]="tous" (onChange)="charger()"></p-toggleswitch>Compter aussi les lots terminés</label>
                    <button pButton type="button" icon="pi pi-file-excel" label="Exporter" class="p-button-outlined p-button-success" [loading]="exportEnCours()" (click)="exporter()"></button>
                    @if (peutRegler()) {
                    <button pButton type="button" icon="pi pi-sliders-h" label="Paliers" class="p-button-outlined" (click)="ouvrirParametres()"></button>
                    <button pButton type="button" icon="pi pi-verified" label="Contrôle SAF" class="p-button-outlined" [loading]="controleEnCours() && !controleVisible" (click)="simulerControleSaf()"
                        pTooltip="Vérifie dans SAF les fiches encore à corriger : celles qui sont conformes peuvent être clôturées."></button>
                    }
                    <button pButton type="button" icon="pi pi-refresh" class="p-button-text" [loading]="chargement()" (click)="charger()" pTooltip="Actualiser"></button>
                </div>
            </div>

            <!-- Fil d'Ariane : le chemin parcouru, chaque étape cliquable -->
            <div class="flex flex-wrap items-center gap-2 mb-3 text-sm">
                @for (e of chemin(); track $index; let dernier = $last) {
                @if (!dernier) {
                <a class="text-blue-700 cursor-pointer font-semibold" (click)="revenir($index)">{{ e.libelle }}</a><i class="pi pi-angle-right text-gray-400"></i>
                } @else {
                <span class="font-semibold">{{ e.libelle }}</span>
                }
                }
            </div>

            @if (erreur()) {
            <div class="p-3 rounded border border-red-300 bg-red-50 text-red-800">{{ erreur() }}</div>
            }

            @if (suivi(); as s) {
            <!-- Les tuiles du niveau affiché -->
            <div class="grid grid-cols-2 md:grid-cols-4 xl:grid-cols-7 gap-3 mb-4">
                <div class="p-3 rounded-lg border"><div class="text-2xl font-bold">{{ s.total.importees }}</div><div class="text-sm text-gray-600">Importées</div></div>
                <div class="p-3 rounded-lg border"><div class="text-2xl font-bold text-orange-600">{{ s.total.restantes }}</div><div class="text-sm text-gray-600">Restantes</div></div>
                <div class="p-3 rounded-lg border"><div class="text-2xl font-bold text-green-700">{{ s.total.validees }}</div><div class="text-sm text-gray-600">Validées dans SAF</div></div>
                <div class="p-3 rounded-lg border"><div class="text-2xl font-bold">{{ s.total.avancement }} %</div><div class="text-sm text-gray-600">Avancement</div></div>
                <div class="p-3 rounded-lg border"><div class="text-2xl font-bold">{{ s.total.jours != null ? 'J+' + s.total.jours : '—' }}</div><div class="text-sm text-gray-600">Lot ouvert le plus ancien</div></div>
                <div class="p-3 rounded-lg border"><div class="text-2xl font-bold">{{ s.total.rythme }}</div><div class="text-sm text-gray-600">Validées par jour (7 j)</div></div>
                <div class="p-3 rounded-lg border"><div class="text-lg font-bold">{{ finPrevue(s.total) }}</div><div class="text-sm text-gray-600">Fin prévue à ce rythme</div></div>
            </div>

            <!-- 1. L'avancement, ligne par ligne -->
            <h3 class="text-base font-semibold">{{ titreNiveau() }}</h3>
            <p-table [value]="s.lignes" styleClass="p-datatable-sm mb-4" [rowHover]="true" sortMode="single">
                <ng-template pTemplate="header">
                    <tr>
                        <th pSortableColumn="libelle">{{ enteteNiveau() }} <p-sortIcon field="libelle"></p-sortIcon></th>
                        <th class="text-right" pSortableColumn="importees">Importées <p-sortIcon field="importees"></p-sortIcon></th>
                        <th class="text-right">À corriger</th>
                        <th class="text-right" pTooltip="Correction saisie, pas encore validée dans SAF">À valider</th>
                        <th class="text-right">Rejetées</th>
                        <th class="text-right">Validées SAF</th>
                        <th class="text-right">Écartées</th>
                        <th class="text-right" pSortableColumn="restantes">Restantes <p-sortIcon field="restantes"></p-sortIcon></th>
                        <th pSortableColumn="avancement">Avancement <p-sortIcon field="avancement"></p-sortIcon></th>
                        <th class="text-right" pSortableColumn="jours" pTooltip="Jours depuis l'import du lot ouvert le plus ancien">Jours <p-sortIcon field="jours"></p-sortIcon></th>
                        <th class="text-right" pTooltip="Fiches validées par jour sur les 7 derniers jours">Rythme</th>
                        <th>Fin prévue</th>
                        <th>État</th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-l>
                    <tr class="cursor-pointer" (click)="descendre(l)">
                        <td>
                            <b class="text-blue-700">{{ l.libelle || '(non rattaché)' }}</b>
                            @if (s.niveau === 'PS') {<span class="text-gray-500"> ({{ l.cle }})</span>}
                            @if (l.importePar) {<div class="text-xs text-gray-600">DA : {{ l.importePar }}</div>}
                        </td>
                        <td class="text-right">{{ l.importees }}</td>
                        <td class="text-right">{{ l.aCorriger }}</td>
                        <td class="text-right">{{ l.aValider }}</td>
                        <td class="text-right" [class.text-red-600]="l.rejetees > 0">{{ l.rejetees }}</td>
                        <td class="text-right text-green-700">{{ l.validees }}</td>
                        <td class="text-right">{{ l.ecartees }}</td>
                        <td class="text-right font-semibold">{{ l.restantes }}</td>
                        <td style="min-width: 120px"><p-progressBar [value]="l.avancement" [style]="{ height: '14px' }"></p-progressBar></td>
                        <td class="text-right">{{ l.jours != null ? 'J+' + l.jours : '' }}</td>
                        <td class="text-right">{{ l.rythme }}</td>
                        <td>{{ finPrevue(l) }}</td>
                        <td><p-tag [value]="libelleLot(l.etat)" [severity]="severiteLot(l.etat)"></p-tag></td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr><td colspan="13" class="text-center text-gray-500 py-4">Aucun lot {{ tous ? '' : 'ouvert ' }}dans ce périmètre.</td></tr>
                </ng-template>
            </p-table>

            <!-- 3. L'évolution : restantes face à la trajectoire attendue -->
            @if (courbe(); as c) {
            <h3 class="text-base font-semibold">Évolution sur douze semaines</h3>
            <p class="text-sm text-gray-600 mt-0">Fiches restantes, face à la trajectoire qui terminerait chaque lot en {{ s.parametres.joursRetard }} jours. Une courbe au-dessus de la trajectoire est un retard qui se creuse.</p>
            <div style="height: 260px" class="mb-4"><p-chart type="line" [data]="c" [options]="optionsCourbe" height="260px"></p-chart></div>
            }

            <!-- 2. Les retards, classés -->
            <h3 class="text-base font-semibold">À interpeller <span class="font-normal text-gray-600">— points de service des lots de plus de {{ s.parametres.joursSurveiller }} jours où il reste des fiches</span></h3>
            <p-table [value]="s.aInterpeller" styleClass="p-datatable-sm mb-4" [paginator]="s.aInterpeller.length > 15" [rows]="15">
                <ng-template pTemplate="header">
                    <tr><th>Délégation</th><th>Agence</th><th>Point de service</th><th class="text-right">Jours</th><th class="text-right">Restantes</th><th class="text-right">Sur</th><th class="text-right">Validées en 7 j</th><th>État</th><th>Agents</th></tr>
                </ng-template>
                <ng-template pTemplate="body" let-p>
                    <tr class="cursor-pointer" (click)="ouvrirPs(p.codePs, p.pointVente)">
                        <td>{{ p.delegation }}</td>
                        <td>{{ p.agence }}</td>
                        <td><b class="text-blue-700">{{ p.pointVente }}</b> <span class="text-gray-500">({{ p.codePs }})</span></td>
                        <td class="text-right font-semibold">J+{{ p.jours }}</td>
                        <td class="text-right font-semibold">{{ p.restantes }}</td>
                        <td class="text-right">{{ p.importees }}</td>
                        <td class="text-right" [class.text-red-600]="p.validees7j === 0">{{ p.validees7j }}</td>
                        <td><p-tag [value]="libelleLot(p.etat)" [severity]="severiteLot(p.etat)"></p-tag></td>
                        <td class="text-sm">{{ p.agents }}</td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage"><tr><td colspan="9" class="text-center text-gray-500 py-3">Aucun point de service à interpeller.</td></tr></ng-template>
            </p-table>

            <div class="grid grid-cols-1 xl:grid-cols-2 gap-6">
                <div>
                    <h3 class="text-base font-semibold">Agences sans import <span class="font-normal text-gray-600">— ni lot ouvert, ni import depuis {{ s.parametres.joursSansImport }} jours</span></h3>
                    <p-table [value]="s.agencesSansImport" styleClass="p-datatable-sm" [paginator]="s.agencesSansImport.length > 10" [rows]="10">
                        <ng-template pTemplate="header"><tr><th>Délégation</th><th>Agence</th><th>Dernier import</th></tr></ng-template>
                        <ng-template pTemplate="body" let-a>
                            <tr><td>{{ a.delegation }}</td><td>{{ a.agence }}</td><td>{{ a.dernierImport ? date(a.dernierImport) + ' (il y a ' + a.joursDepuis + ' j)' : 'Aucun import' }}</td></tr>
                        </ng-template>
                        <ng-template pTemplate="emptymessage"><tr><td colspan="3" class="text-center text-gray-500 py-3">Toutes les agences ont un lot ouvert ou un import récent.</td></tr></ng-template>
                    </p-table>
                </div>
                <div>
                    <h3 class="text-base font-semibold">Stock ancien, hors lot <span class="font-normal text-gray-600">— corrections qui ne viennent d'aucun lot ouvert</span></h3>
                    <p-table [value]="s.horsLot" styleClass="p-datatable-sm" [paginator]="s.horsLot.length > 10" [rows]="10">
                        <ng-template pTemplate="header"><tr><th>{{ enteteNiveau() }}</th><th class="text-right">En attente</th><th class="text-right">Rejetées</th><th class="text-right">Âge moyen</th><th class="text-right">De plus de 30 j</th></tr></ng-template>
                        <ng-template pTemplate="body" let-h>
                            <tr><td>{{ h.libelle || '(non rattaché)' }}</td><td class="text-right">{{ h.enAttente }}</td><td class="text-right">{{ h.rejetees }}</td><td class="text-right">{{ h.ageMoyen }} j</td><td class="text-right">{{ h.plusDe30Jours }}</td></tr>
                        </ng-template>
                        <ng-template pTemplate="emptymessage"><tr><td colspan="5" class="text-center text-gray-500 py-3">Aucune correction hors lot.</td></tr></ng-template>
                    </p-table>
                </div>
            </div>

            @if (s.lots?.length) {
            <h3 class="text-base font-semibold mt-4">Lots de l'agence</h3>
            <p-table [value]="s.lots" styleClass="p-datatable-sm">
                <ng-template pTemplate="header"><tr><th>Importé le</th><th>Par</th><th>Fichier</th><th class="text-right">Fiches</th><th>Statut</th><th>Terminé le</th></tr></ng-template>
                <ng-template pTemplate="body" let-h>
                    <tr>
                        <td>{{ date(h.dateImport) }}</td><td>{{ h.importeParNom }}</td><td>{{ h.nomFichier }}</td><td class="text-right">{{ h.nbAcceptees }}</td>
                        <td><p-tag [value]="h.statut === 'TERMINE' ? 'Terminé' : 'En cours — J+' + h.jours" [severity]="h.statut === 'TERMINE' ? 'success' : 'info'"></p-tag></td>
                        <td>{{ date(h.dateFin) }}</td>
                    </tr>
                </ng-template>
            </p-table>
            }
            }
        </div>

        <!-- Un point de service : ses agents et ses fiches -->
        <p-dialog [header]="'Point de service ' + psLibelle" [(visible)]="psVisible" [modal]="true" [style]="{ width: '70rem' }" [maximizable]="true">
            @if (psChargement()) {
            <p>Lecture…</p>
            } @else {
            <h4 class="mt-0">Agents</h4>
            <p-table [value]="psAgents()" styleClass="p-datatable-sm mb-3">
                <ng-template pTemplate="header"><tr><th>Agent</th><th class="text-right">Corrections saisies</th><th class="text-right">Validations</th><th class="text-right">Validations en 7 j</th></tr></ng-template>
                <ng-template pTemplate="body" let-a>
                    <tr><td>{{ a.nom }}</td><td class="text-right">{{ a.saisies }}</td><td class="text-right">{{ a.validations }}</td><td class="text-right" [class.text-red-600]="a.validations7j === 0">{{ a.validations7j }}</td></tr>
                </ng-template>
                <ng-template pTemplate="emptymessage"><tr><td colspan="4" class="text-center text-gray-500 py-3">Aucun agent actif sur ce point de service.</td></tr></ng-template>
            </p-table>
            <h4>Fiches des lots ouverts</h4>
            <p-table [value]="psFiches()" styleClass="p-datatable-sm" [paginator]="true" [rows]="15">
                <ng-template pTemplate="header"><tr><th>N° membre</th><th>Membre</th><th>À corriger</th><th>Importée le</th><th>Depuis</th><th>État</th><th>Saisie par</th></tr></ng-template>
                <ng-template pTemplate="body" let-f>
                    <tr>
                        <td class="font-mono">{{ f.codCliente }}</td><td>{{ f.nomMembre }}</td><td>{{ f.observation }} @if (f.reprise) {<span class="ml-1 px-2 py-0.5 rounded bg-orange-100 text-orange-800 text-xs font-semibold whitespace-nowrap" [title]="'Déjà corrigé et validé le ' + date(f.corrigeAvantLe) + ' : le fichier le montre encore en anomalie'">Reprise</span>}</td><td>{{ date(f.dateImport) }}</td><td>J+{{ f.jours }}</td>
                        <td><p-tag [value]="libelleFiche(f.etat)" [severity]="severiteFiche(f.etat)"></p-tag>@if (f.etat === 'ECARTEE') {<div class="text-xs text-gray-600 mt-1">{{ f.motifEcartLibelle }}</div>}</td>
                        <td>{{ f.saisiPar }}</td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage"><tr><td colspan="7" class="text-center text-gray-500 py-3">Aucune fiche de lot ouvert.</td></tr></ng-template>
            </p-table>
            }
        </p-dialog>

        <!-- Les paliers, réglés par la DSIG -->
        <!-- Contrôle SAF des lots ouverts : simulation d'abord, application sur confirmation -->
        <p-dialog header="Contrôle SAF des lots en cours" [(visible)]="controleVisible" [modal]="true" [style]="{ width: '52rem' }">
            @if (controle(); as c) {
            <p class="mt-0">
                digi a relu dans la sauvegarde SAF les <b>{{ c.aCorriger }}</b> fiche(s) encore à corriger, avec les critères de la BI.
            </p>
            <div class="flex flex-wrap gap-x-8 gap-y-2 mb-3">
                <div [class.text-orange-700]="c.conformes > 0"><b>{{ c.conformes }}</b> conforme(s) dans SAF {{ c.applique ? ': clôturée(s)' : ': à clôturer' }}</div>
                <div><b>{{ c.ajustees }}</b> liste(s) d'anomalies {{ c.applique ? 'ajustée(s)' : 'à ajuster' }}</div>
                <div><b>{{ c.nonLues }}</b> absente(s) de la sauvegarde SAF</div>
            </div>
            <p-table [value]="c.parPointDeService" styleClass="p-datatable-sm" [paginator]="c.parPointDeService.length > 10" [rows]="10" sortField="conformes" [sortOrder]="-1">
                <ng-template pTemplate="header">
                    <tr><th pSortableColumn="codePs">Point de service</th><th pSortableColumn="aCorriger" class="text-right">À corriger</th><th pSortableColumn="conformes" class="text-right">Dont conformes</th></tr>
                </ng-template>
                <ng-template pTemplate="body" let-l>
                    <tr>
                        <td>{{ l.codePs }} — {{ l.pointVente || '—' }}</td>
                        <td class="text-right">{{ l.aCorriger }}</td>
                        <td class="text-right" [class.text-orange-700]="l.conformes > 0" [class.font-semibold]="l.conformes > 0">{{ l.conformes }}</td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage"><tr><td colspan="3" class="text-center text-gray-500 py-3">Aucune fiche à corriger dans les lots en cours</td></tr></ng-template>
            </p-table>
            @if (!c.applique) {
            <p class="text-sm text-gray-600 mb-0 mt-3">
                Rien n'est encore modifié. « Appliquer » clôture les fiches conformes (motif « Fiche déjà conforme dans SAF ») et met à jour les anomalies des autres.
                Les fiches déjà saisies, rejetées ou validées ne sont pas touchées. Ce contrôle passe aussi tout seul chaque matin.
            </p>
            }
            }
            <ng-template pTemplate="footer">
                <button pButton type="button" label="Fermer" class="p-button-text" (click)="controleVisible = false"></button>
                @if (controle() && !controle().applique && (controle().conformes > 0 || controle().ajustees > 0)) {
                <button pButton type="button" label="Appliquer" icon="pi pi-check" [loading]="controleEnCours()" (click)="appliquerControleSaf()"></button>
                }
            </ng-template>
        </p-dialog>

        <p-dialog header="Paliers de suivi" [(visible)]="parametresVisible" [modal]="true" [style]="{ width: '32rem' }">
            <div class="grid grid-cols-2 gap-3 items-center">
                <label>À surveiller à partir de J+</label><p-inputNumber [(ngModel)]="reglage.joursSurveiller" [min]="1" [max]="365"></p-inputNumber>
                <label>… si moins de (% terminé)</label><p-inputNumber [(ngModel)]="reglage.pctSurveiller" [min]="1" [max]="100"></p-inputNumber>
                <label>En retard à partir de J+</label><p-inputNumber [(ngModel)]="reglage.joursRetard" [min]="1" [max]="365"></p-inputNumber>
                <label>Critique à partir de J+</label><p-inputNumber [(ngModel)]="reglage.joursCritique" [min]="1" [max]="730"></p-inputNumber>
                <label>Fiches au plus par lot</label><p-inputNumber [(ngModel)]="reglage.plafondLot" [min]="1" [max]="20000"></p-inputNumber>
                <label>Agence « sans import » après (jours)</label><p-inputNumber [(ngModel)]="reglage.joursSansImport" [min]="1" [max]="365"></p-inputNumber>
            </div>
            <ng-template pTemplate="footer">
                <button pButton type="button" label="Annuler" class="p-button-text" (click)="parametresVisible = false"></button>
                <button pButton type="button" label="Enregistrer" icon="pi pi-check" [loading]="reglageEnCours()" (click)="enregistrerParametres()"></button>
            </ng-template>
        </p-dialog>
    `
})
export class SuiviCorrectionsComponent implements OnInit {
    private userService = inject(UserService);
    private destroyRef = inject(DestroyRef);
    private messageService = inject(MessageService);

    chargement = signal(false);
    erreur = signal<string | null>(null);
    suivi = signal<any | null>(null);
    chemin = signal<Etape[]>([]);
    courbe = signal<any | null>(null);
    titreNiveau = signal('');
    enteteNiveau = signal('');
    peutRegler = signal(false);
    exportEnCours = signal(false);
    tous = false;

    /** Où l'on se trouve : le serveur borne ces valeurs au périmètre du compte. */
    private delegationId: number | null = null;
    private agenceId: number | null = null;

    psVisible = false;
    psLibelle = '';
    psChargement = signal(false);
    psAgents = signal<any[]>([]);
    psFiches = signal<any[]>([]);

    parametresVisible = false;
    reglage: any = {};
    reglageEnCours = signal(false);

    /** Contrôle SAF des lots ouverts (DSIG) : le bilan de la simulation, puis celui de l'application. */
    controleVisible = false;
    controle = signal<any>(null);
    controleEnCours = signal(false);

    simulerControleSaf(): void {
        this.lancerControleSaf(false);
    }

    appliquerControleSaf(): void {
        this.lancerControleSaf(true);
    }

    private lancerControleSaf(appliquer: boolean): void {
        this.controleEnCours.set(true);
        this.userService
            .controleSafLotsCorrections$(appliquer)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r) => {
                    this.controleEnCours.set(false);
                    this.controle.set((r.data as any)?.bilan || null);
                    this.controleVisible = true;
                    if (appliquer) {
                        this.messageService.add({ severity: 'success', summary: 'Contrôle SAF appliqué', detail: r.message, life: 8000 });
                        this.charger();
                    }
                },
                error: (e) => {
                    this.controleEnCours.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Contrôle SAF', detail: typeof e === 'string' ? e : e?.error?.message || 'Le contrôle a échoué', life: 8000 });
                }
            });
    }

    readonly optionsCourbe = {
        maintainAspectRatio: false,
        plugins: { legend: { position: 'bottom' } },
        scales: { y: { beginAtZero: true, ticks: { precision: 0 } } }
    };

    readonly date = dateFr;
    readonly severiteFiche = severiteFiche;
    readonly severiteLot = severiteLot;
    libelleFiche = (e: string) => LIBELLES_FICHE[e] || e;
    libelleLot = (e: string) => LIBELLES_LOT[e] || e || '';

    ngOnInit(): void {
        this.userService
            .getInstanceUser$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r) => {
                    const u: any = r.data?.user;
                    this.peutRegler.set(u?.role === 'SUPER_ADMIN' || (u?.role === 'MANAGER' && String(u?.service || '').toUpperCase() === 'DSIG'));
                },
                error: () => {}
            });
        this.charger();
    }

    /** « Terminé », la date prévue, ou l'aveu qu'aucune date ne peut être annoncée. */
    finPrevue(l: any): string {
        if (!l) return '';
        if (l.etat === 'TERMINE' || l.restantes === 0) return 'Terminé';
        return l.finPrevue ? dateFr(l.finPrevue) : 'Rien validé en 7 j';
    }

    charger(): void {
        this.chargement.set(true);
        this.erreur.set(null);
        this.userService
            .suiviCorrections$({ delegationId: this.delegationId, agenceId: this.agenceId, tous: this.tous })
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    const s = (r.data as any)?.suivi;
                    this.chargement.set(false);
                    if (!s) return;
                    // Le serveur a pu ramener le niveau au périmètre du compte : on s'aligne sur lui.
                    this.delegationId = s.delegationId ?? null;
                    this.agenceId = s.agenceId ?? null;
                    this.suivi.set(s);
                    this.titreNiveau.set(s.niveau === 'PS' ? "Avancement par point de service de l'agence" : s.niveau === 'AGENCE' ? 'Avancement par agence et par DA' : 'Avancement par délégation');
                    this.enteteNiveau.set(s.niveau === 'PS' ? 'Point de service' : s.niveau === 'AGENCE' ? 'Agence' : 'Délégation');
                    this.construireChemin(s);
                    this.construireCourbe(s.evolution || []);
                },
                error: (e) => {
                    this.chargement.set(false);
                    this.erreur.set(typeof e === 'string' ? e : e?.message || 'Impossible de lire le suivi des corrections');
                }
            });
    }

    /** Le chemin ne remonte jamais au-dessus du périmètre : un DA commence à son agence, un DR à sa délégation. */
    private construireChemin(s: any): void {
        const etapes: Etape[] = [];
        if (s.perimetre === 'RESEAU') {
            etapes.push({ libelle: 'Réseau', delegationId: null, agenceId: null });
        }
        if (s.niveau === 'AGENCE' || (s.niveau === 'PS' && s.perimetre !== 'AGENCE')) {
            const delegationId = s.niveau === 'AGENCE' ? s.delegationId : s.delegationDeLAgence;
            const connu = this.chemin().find((e) => e.delegationId === delegationId && e.agenceId == null);
            etapes.push({ libelle: s.delegation || connu?.libelle || 'Délégation', delegationId, agenceId: null });
        }
        if (s.niveau === 'PS') {
            etapes.push({ libelle: s.agence || 'Agence', delegationId: null, agenceId: s.agenceId });
        }
        this.chemin.set(etapes);
    }

    private construireCourbe(points: any[]): void {
        if (!points.some((p) => p.restantes > 0 || p.attendues > 0)) {
            this.courbe.set(null);
            return;
        }
        this.courbe.set({
            labels: points.map((p) => dateFr(p.jour).substring(0, 5)),
            datasets: [
                { label: 'Fiches restantes', data: points.map((p) => p.restantes), borderColor: '#2563eb', backgroundColor: '#2563eb', tension: 0.2 },
                { label: 'Trajectoire attendue', data: points.map((p) => p.attendues), borderColor: '#9ca3af', backgroundColor: '#9ca3af', borderDash: [6, 4], tension: 0 }
            ]
        });
    }

    descendre(l: any): void {
        const s = this.suivi();
        if (!s || l.cle == null) return;
        if (s.niveau === 'DELEGATION') {
            this.chemin.update((c) => [...c, { libelle: l.libelle, delegationId: Number(l.cle), agenceId: null }]);
            this.delegationId = Number(l.cle);
            this.agenceId = null;
            this.charger();
        } else if (s.niveau === 'AGENCE') {
            this.agenceId = Number(l.cle);
            this.charger();
        } else {
            this.ouvrirPs(l.cle, l.libelle);
        }
    }

    revenir(index: number): void {
        const e = this.chemin()[index];
        this.delegationId = e.delegationId;
        this.agenceId = e.agenceId;
        this.charger();
    }

    ouvrirPs(codePs: string, libelle: string): void {
        this.psLibelle = `${libelle || ''} (${codePs})`;
        this.psVisible = true;
        this.psChargement.set(true);
        this.userService
            .pointDeServiceCorrections$(codePs)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    const p = (r.data as any)?.pointDeService || {};
                    this.psAgents.set(p.agents || []);
                    this.psFiches.set(p.fiches || []);
                    this.psChargement.set(false);
                },
                error: (e) => {
                    this.psChargement.set(false);
                    this.psVisible = false;
                    this.messageService.add({ severity: 'error', summary: 'Point de service indisponible', detail: typeof e === 'string' ? e : e?.message || '', life: 7000 });
                }
            });
    }

    exporter(): void {
        this.exportEnCours.set(true);
        this.userService
            .exportSuiviCorrections$({ delegationId: this.delegationId, agenceId: this.agenceId, tous: this.tous })
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (blob: Blob) => {
                    this.exportEnCours.set(false);
                    const url = URL.createObjectURL(blob);
                    const a = document.createElement('a');
                    a.href = url;
                    a.download = `suivi_corrections_${new Date().toISOString().substring(0, 10)}.xlsx`;
                    a.click();
                    URL.revokeObjectURL(url);
                },
                error: () => {
                    this.exportEnCours.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Export impossible', detail: "Le classeur n'a pas pu être produit ; réessayez.", life: 7000 });
                }
            });
    }

    ouvrirParametres(): void {
        this.reglage = { ...(this.suivi()?.parametres || {}) };
        this.parametresVisible = true;
    }

    enregistrerParametres(): void {
        this.reglageEnCours.set(true);
        this.userService
            .reglerParametresCorrections$(this.reglage)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: () => {
                    this.reglageEnCours.set(false);
                    this.parametresVisible = false;
                    this.messageService.add({ severity: 'success', summary: 'Paliers enregistrés', detail: 'Le suivi est recalculé avec les nouveaux paliers.', life: 5000 });
                    this.charger();
                },
                error: (e) => {
                    this.reglageEnCours.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Réglage refusé', detail: typeof e === 'string' ? e : e?.message || '', life: 8000 });
                }
            });
    }
}
