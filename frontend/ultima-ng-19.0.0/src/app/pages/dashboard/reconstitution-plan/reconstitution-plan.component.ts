import { ApercuReconstitution, DroitsReconstitution, SourceEcheances } from '@/interface/reconstitution-plan';
import { IResponse } from '@/interface/response';
import { ReconstitutionPlanService } from '@/service/reconstitution-plan.service';
import { CommonModule } from '@angular/common';
import { HttpErrorResponse, HttpResponse } from '@angular/common/http';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { SelectModule } from 'primeng/select';
import { TableModule } from 'primeng/table';
import { TabsModule } from 'primeng/tabs';
import { TagModule } from 'primeng/tag';
import { ToastModule } from 'primeng/toast';

/**
 * Page « Reconstitution du plan » (lot 1, 01/01/2027) : l'aperçu.
 *
 * On saisit l'agence et le numéro d'un crédit ; le serveur lit SAF à l'instant et rend les
 * contrôles, le plan tel qu'il est et le plan tel qu'il serait reconstitué, selon les règles du
 * script de la DSIG. Rien n'est écrit dans SAF : l'écriture est l'objet du lot 2.
 *
 * Le nombre d'échéances vient de CANT_CUOTAS, comme dans le script ; on peut demander à la place
 * celui que donne la durée du contrat, pour les crédits dont SAF a réécrit CANT_CUOTAS.
 */
@Component({
    selector: 'app-reconstitution-plan',
    standalone: true,
    imports: [CommonModule, FormsModule, ButtonModule, InputTextModule, SelectModule, TableModule, TabsModule, TagModule, ToastModule],
    providers: [MessageService],
    template: `
        <p-toast></p-toast>
        <div class="card">
            <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                <h2 class="text-xl font-bold m-0">Reconstitution du plan d'un crédit</h2>
                <p-tag severity="info" value="Aperçu : rien n'est écrit dans SAF"></p-tag>
            </div>
            <p class="text-sm text-gray-500 mb-4">
                Digi lit le crédit, son plan de paiement et ses remboursements dans la base de production de SAF, à l'instant, puis calcule le plan complet selon les règles du script de la DSIG. L'écran montre ce qui serait écrit, sans rien écrire.
            </p>

            @if (droits(); as dr) {
                @if (!dr.peutVoir) {
                    <div class="p-4 border-round surface-100 text-sm">Cet écran est réservé à l'équipe opérationnelle de la DSIG. Votre compte n'y est pas rattaché.</div>
                } @else {
                    <form class="flex flex-wrap items-end gap-3 mb-4" (ngSubmit)="calculer()">
                        <div class="flex flex-col gap-1">
                            <label for="agence" class="text-sm font-medium">Agence</label>
                            <input pInputText id="agence" name="agence" [(ngModel)]="agence" inputmode="numeric" maxlength="6" placeholder="419" style="width: 7rem" />
                        </div>
                        <div class="flex flex-col gap-1">
                            <label for="credit" class="text-sm font-medium">Numéro du crédit</label>
                            <input pInputText id="credit" name="credit" [(ngModel)]="credit" inputmode="numeric" maxlength="12" placeholder="487456" style="width: 11rem" />
                        </div>
                        <div class="flex flex-col gap-1">
                            <label for="source" class="text-sm font-medium">Nombre d'échéances</label>
                            <p-select inputId="source" name="source" [options]="sources" optionLabel="label" optionValue="value" [(ngModel)]="source" [style]="{ width: '19rem' }"></p-select>
                        </div>
                        <button pButton type="submit" icon="pi pi-calculator" label="Calculer l'aperçu" [loading]="loading()" [disabled]="!agence.trim() || !credit.trim()"></button>
                        <button pButton type="button" icon="pi pi-file-excel" label="Exporter" class="p-button-success p-button-outlined" [loading]="exportEnCours()" [disabled]="!a()" (click)="exporter()"></button>
                    </form>

                    @if (erreur(); as e) {
                        <div class="p-3 mb-4 border-round text-sm text-red-700" style="background: var(--p-red-50, #fef2f2)">{{ e }}</div>
                    }

                    @if (a(); as x) {
                        <div class="p-3 mb-4 border-round text-sm" [style.background]="x.nbBloquants > 0 ? 'var(--p-red-50, #fef2f2)' : 'var(--p-green-50, #f0fdf4)'">
                            @if (x.nbBloquants > 0) {
                                <b class="text-red-700">Reconstitution impossible en l'état :</b>
                                {{ x.nbBloquants }} contrôle{{ x.nbBloquants > 1 ? 's' : '' }} bloquant{{ x.nbBloquants > 1 ? 's' : '' }}. Voir l'onglet « Contrôles ».
                            } @else {
                                <b class="text-green-700">Plan reconstituable :</b>
                                {{ x.echeancesRetenues }} échéance{{ (x.echeancesRetenues || 0) > 1 ? 's' : '' }}, {{ x.lignesAjoutees }} ligne{{ x.lignesAjoutees > 1 ? 's' : '' }} à ajouter, {{ x.lignesModifiees }} à modifier.
                                @if (x.nbAttentions > 0) {
                                    {{ x.nbAttentions }} point{{ x.nbAttentions > 1 ? 's' : '' }} d'attention à lire avant toute écriture.
                                }
                            }
                            <span class="text-gray-500"> SAF lu le {{ x.luLe | date: 'dd/MM/yyyy à HH:mm:ss' }}.</span>
                        </div>

                        <div class="grid grid-cols-2 md:grid-cols-4 gap-3 mb-4 text-sm">
                            <div>
                                <div class="text-gray-500">Crédit</div>
                                <div class="font-semibold">{{ x.credit.codAgencia }}/{{ x.credit.numCredito }}</div>
                                <div class="text-gray-500">{{ x.credit.desAgencia }}</div>
                            </div>
                            <div>
                                <div class="text-gray-500">Membre</div>
                                <div class="font-semibold">{{ x.credit.nomCliente || '—' }}</div>
                                <div class="text-gray-500">{{ x.credit.codCliente }}</div>
                            </div>
                            <div>
                                <div class="text-gray-500">Produit</div>
                                <div class="font-semibold">{{ x.credit.tipCredito }} {{ x.credit.desTipCredito }}</div>
                                <div class="text-gray-500">État {{ x.credit.indEstado }}</div>
                            </div>
                            <div>
                                <div class="text-gray-500">Montant · solde</div>
                                <div class="font-semibold">{{ x.credit.monCredito | number: '1.0-2' }}</div>
                                <div class="text-gray-500">Solde {{ x.credit.monSaldo | number: '1.0-2' }}</div>
                            </div>
                            <div>
                                <div class="text-gray-500">Taux · échéance</div>
                                <div class="font-semibold">{{ x.credit.tasaInteres | number: '1.0-4' }} % l'an</div>
                                <div class="text-gray-500">Type {{ x.credit.tipCuota }} : {{ x.credit.tipCuotaLibelle }}</div>
                            </div>
                            <div>
                                <div class="text-gray-500">Calendrier · périodicité</div>
                                <div class="font-semibold">{{ x.credit.tipCalendario }} : {{ x.credit.calendrierLibelle }}</div>
                                <div class="text-gray-500">
                                    Périodicité {{ x.credit.perCuota }}<span *ngIf="x.differeMois"> · différé {{ x.differeMois }} mois</span>
                                </div>
                            </div>
                            <div>
                                <div class="text-gray-500">Ouverture · terme</div>
                                <div class="font-semibold">{{ x.credit.fecApertura | date: 'dd/MM/yyyy' }}</div>
                                <div class="text-gray-500">Terme {{ x.credit.fecVencimiento | date: 'dd/MM/yyyy' }}</div>
                            </div>
                            <div>
                                <div class="text-gray-500">Nombre d'échéances</div>
                                <div class="font-semibold">{{ x.echeancesRetenues ?? '—' }} retenue{{ (x.echeancesRetenues || 0) > 1 ? 's' : '' }} ({{ x.source === 'DUREE' ? 'durée du contrat' : 'CANT_CUOTAS' }})</div>
                                <div [class]="ecartEcheances() ? 'text-orange-600 font-medium' : 'text-gray-500'">CANT_CUOTAS {{ x.credit.cantCuotas ?? '—' }} · selon la durée {{ x.echeancesSelonDuree ?? 'non déductible' }}</div>
                            </div>
                        </div>

                        <p class="text-sm text-gray-600 mb-3">
                            Remboursé selon les mouvements de SAF ({{ x.remboursements.nbMouvements }}) : capital <b>{{ x.remboursements.capitalDesMouvements | number: '1.0-2' }}</b
                            >, intérêts <b>{{ x.remboursements.interetsDesMouvements | number: '1.0-2' }}</b
                            >. Capital attendu (montant moins solde) : <b>{{ x.remboursements.capitalAttendu | number: '1.0-2' }}</b
                            >. Plan actuel : {{ x.remboursements.lignesAuPlan }} échéance{{ x.remboursements.lignesAuPlan > 1 ? 's' : '' }}, dont {{ x.remboursements.echeancesOuvertes }} ouverte{{
                                x.remboursements.echeancesOuvertes > 1 ? 's' : ''
                            }}
                            pour {{ x.remboursements.capitalOuvert | number: '1.0-2' }} de capital.
                        </p>

                        <p-tabs value="0">
                            <p-tablist>
                                <p-tab value="0">Contrôles ({{ x.controles.length }})</p-tab>
                                <p-tab value="1">Plan actuel ({{ x.planActuel.length }})</p-tab>
                                <p-tab value="2">Plan reconstitué ({{ x.planReconstitue.length }})</p-tab>
                                <p-tab value="3">Colonnes de la table</p-tab>
                            </p-tablist>
                            <p-tabpanels>
                                <p-tabpanel value="0">
                                    <p-table [value]="x.controles" styleClass="p-datatable-sm">
                                        <ng-template pTemplate="header">
                                            <tr>
                                                <th style="width: 8rem">Niveau</th>
                                                <th style="width: 18rem">Contrôle</th>
                                                <th>Constat</th>
                                            </tr>
                                        </ng-template>
                                        <ng-template pTemplate="body" let-c>
                                            <tr>
                                                <td>
                                                    <p-tag
                                                        [severity]="c.niveau === 'BLOQUANT' ? 'danger' : c.niveau === 'ATTENTION' ? 'warn' : 'success'"
                                                        [value]="c.niveau === 'BLOQUANT' ? 'Bloquant' : c.niveau === 'ATTENTION' ? 'Attention' : 'Conforme'"
                                                    ></p-tag>
                                                </td>
                                                <td class="font-medium">{{ c.controle }}</td>
                                                <td>{{ c.constat }}</td>
                                            </tr>
                                        </ng-template>
                                    </p-table>
                                </p-tabpanel>

                                <p-tabpanel value="1">
                                    <p class="text-sm text-gray-500 mb-2">Le plan tel qu'il est dans SAF au moment de la lecture.</p>
                                    <p-table [value]="x.planActuel" styleClass="p-datatable-sm" [scrollable]="true" scrollHeight="34rem">
                                        <ng-template pTemplate="header">
                                            <tr>
                                                <th>N°</th>
                                                <th>Échéance</th>
                                                <th>État</th>
                                                <th class="text-right">Jours</th>
                                                <th class="text-right">Capital prévu</th>
                                                <th class="text-right">Intérêts prévus</th>
                                                <th class="text-right">Échéance</th>
                                                <th class="text-right">Capital restant dû</th>
                                                <th class="text-right">Intérêts restants dus</th>
                                                <th class="text-right">Capital après</th>
                                                <th>Payée le</th>
                                                <th>Reçu</th>
                                            </tr>
                                        </ng-template>
                                        <ng-template pTemplate="body" let-l>
                                            <tr>
                                                <td>{{ l.numCuota }}</td>
                                                <td>{{ l.fecCuota | date: 'dd/MM/yyyy' }}</td>
                                                <td>{{ l.indEstado }}</td>
                                                <td class="text-right">{{ l.diaInt | number: '1.0-0' }}</td>
                                                <td class="text-right">{{ l.monPrincipal | number: '1.2-2' }}</td>
                                                <td class="text-right">{{ l.monInt | number: '1.2-2' }}</td>
                                                <td class="text-right">{{ l.monCuota | number: '1.2-2' }}</td>
                                                <td class="text-right">{{ l.salPrincipal | number: '1.2-2' }}</td>
                                                <td class="text-right">{{ l.salInt | number: '1.2-2' }}</td>
                                                <td class="text-right">{{ l.salCredito | number: '1.2-2' }}</td>
                                                <td>{{ l.fecCancelacion | date: 'dd/MM/yyyy' }}</td>
                                                <td>{{ l.numRecibo }}</td>
                                            </tr>
                                        </ng-template>
                                        <ng-template pTemplate="emptymessage">
                                            <tr>
                                                <td colspan="12" class="text-center text-gray-500 p-4">Ce crédit n'a aucune ligne au plan.</td>
                                            </tr>
                                        </ng-template>
                                    </p-table>
                                </p-tabpanel>

                                <p-tabpanel value="2">
                                    <p class="text-sm text-gray-500 mb-2">
                                        @if (x.calculable) {
                                            Le plan tel qu'il serait écrit. En vert, les lignes à ajouter ; en jaune, les lignes existantes qui changeraient. Une échéance n'est fermée que si les remboursements la couvrent en capital et en intérêts ;
                                            aucune date de paiement ni aucun reçu n'est inventé.
                                        } @else {
                                            Le plan n'a pas pu être calculé : un contrôle bloquant l'empêche.
                                        }
                                    </p>
                                    <p-table [value]="x.planReconstitue" styleClass="p-datatable-sm" [scrollable]="true" scrollHeight="34rem">
                                        <ng-template pTemplate="header">
                                            <tr>
                                                <th>N°</th>
                                                <th>Échéance</th>
                                                <th>État</th>
                                                <th class="text-right">Jours</th>
                                                <th class="text-right">Capital prévu</th>
                                                <th class="text-right">Intérêts prévus</th>
                                                <th class="text-right">Échéance</th>
                                                <th class="text-right">Capital restant dû</th>
                                                <th class="text-right">Intérêts restants dus</th>
                                                <th class="text-right">Capital après</th>
                                                <th>Payée le</th>
                                                <th>Reçu</th>
                                                <th>Ce qui change</th>
                                            </tr>
                                        </ng-template>
                                        <ng-template pTemplate="body" let-l>
                                            <tr [style.background]="l.action === 'AJOUTEE' || l.action === 'LIGNE_0_CREEE' ? 'var(--p-green-50, #f0fdf4)' : l.modifiee ? 'var(--p-yellow-50, #fefce8)' : null">
                                                <td>{{ l.numCuota }}</td>
                                                <td>{{ l.fecCuota | date: 'dd/MM/yyyy' }}</td>
                                                <td>{{ l.indEstado }}</td>
                                                <td class="text-right">{{ l.diaInt | number: '1.0-0' }}</td>
                                                <td class="text-right">{{ l.monPrincipal | number: '1.2-2' }}</td>
                                                <td class="text-right">{{ l.monInt | number: '1.2-2' }}</td>
                                                <td class="text-right">{{ l.monCuota | number: '1.2-2' }}</td>
                                                <td class="text-right font-medium">{{ l.salPrincipal | number: '1.2-2' }}</td>
                                                <td class="text-right font-medium">{{ l.salInt | number: '1.2-2' }}</td>
                                                <td class="text-right">{{ l.salCredito | number: '1.2-2' }}</td>
                                                <td>{{ l.fecCancelacion | date: 'dd/MM/yyyy' }}</td>
                                                <td>{{ l.numRecibo }}</td>
                                                <td>
                                                    {{ l.action === 'AJOUTEE' ? 'Ajoutée' : l.action === 'LIGNE_0_CREEE' ? 'Ligne 0 créée' : l.modifiee ? 'Modifiée' : 'Inchangée' }}
                                                </td>
                                            </tr>
                                        </ng-template>
                                        <ng-template pTemplate="emptymessage">
                                            <tr>
                                                <td colspan="13" class="text-center text-gray-500 p-4">Aucun plan calculé.</td>
                                            </tr>
                                        </ng-template>
                                    </p-table>
                                </p-tabpanel>

                                <p-tabpanel value="3">
                                    <p class="text-sm text-gray-500 mb-2">Les lignes reconstituées aux {{ x.colonnes.length }} colonnes de PR.PR_PLAN_PAGOS, dans l'ordre de la table. L'export Excel porte les mêmes.</p>
                                    <p-table [value]="x.lignesCompletes" styleClass="p-datatable-sm" [scrollable]="true" scrollHeight="34rem">
                                        <ng-template pTemplate="header">
                                            <tr>
                                                <th *ngFor="let col of x.colonnes" class="whitespace-nowrap text-xs">{{ col }}</th>
                                            </tr>
                                        </ng-template>
                                        <ng-template pTemplate="body" let-l>
                                            <tr>
                                                <td *ngFor="let col of x.colonnes" class="whitespace-nowrap text-xs" [class.text-right]="x.typesColonnes[col] === 'N'">{{ l[col] }}</td>
                                            </tr>
                                        </ng-template>
                                    </p-table>
                                </p-tabpanel>
                            </p-tabpanels>
                        </p-tabs>
                    }
                }
            } @else {
                <p class="text-sm text-gray-500"><i class="pi pi-spin pi-spinner mr-2"></i>Vérification de vos droits…</p>
            }
        </div>
    `
})
export class ReconstitutionPlanComponent implements OnInit {
    private readonly service = inject(ReconstitutionPlanService);
    private readonly messageService = inject(MessageService);
    private readonly destroyRef = inject(DestroyRef);

    /** Tableau fixe : jamais construit dans le gabarit. */
    readonly sources: { label: string; value: SourceEcheances }[] = [
        { label: 'CANT_CUOTAS (script de la DSIG)', value: 'CANT_CUOTAS' },
        { label: 'Durée du contrat', value: 'DUREE' }
    ];

    agence = '';
    credit = '';
    source: SourceEcheances = 'CANT_CUOTAS';

    readonly droits = signal<DroitsReconstitution | null>(null);
    readonly a = signal<ApercuReconstitution | null>(null);
    readonly erreur = signal<string | null>(null);
    readonly loading = signal(false);
    readonly exportEnCours = signal(false);
    /** Vrai quand CANT_CUOTAS et la durée du contrat ne donnent pas le même nombre d'échéances. */
    readonly ecartEcheances = signal(false);

    /** Ce qui a été calculé en dernier : l'export porte sur cet aperçu, pas sur une saisie en cours. */
    private calcule: { agence: string; credit: string; source: SourceEcheances } | null = null;

    ngOnInit(): void {
        this.service
            .droits()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => this.droits.set(((r.data as any)?.droits as DroitsReconstitution) || { peutVoir: false, ecriture: false }),
                error: () => this.droits.set({ peutVoir: false, ecriture: false })
            });
    }

    calculer(): void {
        const agence = this.agence.trim();
        const credit = this.credit.trim();
        if (!agence || !credit || this.loading()) {
            return;
        }
        if (!/^\d+$/.test(agence) || !/^\d+$/.test(credit)) {
            this.erreur.set("L'agence et le numéro du crédit s'écrivent en chiffres.");
            return;
        }
        const source = this.source;
        this.loading.set(true);
        this.erreur.set(null);
        this.service
            .apercu(agence, credit, source)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.loading.set(false);
                    const apercu = ((r.data as any)?.apercu as ApercuReconstitution) || null;
                    this.a.set(apercu);
                    this.calcule = apercu ? { agence, credit, source } : null;
                    this.ecartEcheances.set(!!apercu && apercu.echeancesSelonDuree != null && apercu.credit.cantCuotas != null && apercu.echeancesSelonDuree !== apercu.credit.cantCuotas);
                },
                error: (e: HttpErrorResponse) => {
                    this.loading.set(false);
                    this.a.set(null);
                    this.calcule = null;
                    this.erreur.set(e?.error?.message || "L'aperçu n'a pas pu être calculé. Réessayez dans un instant.");
                }
            });
    }

    exporter(): void {
        const c = this.calcule;
        if (!c || this.exportEnCours()) {
            return;
        }
        this.exportEnCours.set(true);
        this.service
            .exporter(c.agence, c.credit, c.source)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (reponse: HttpResponse<Blob>) => {
                    this.exportEnCours.set(false);
                    const disposition = reponse.headers.get('Content-Disposition') || '';
                    const nom = /filename="?([^";]+)"?/.exec(disposition)?.[1] || `Reconstitution_plan_${c.agence}_${c.credit}.xlsx`;
                    const url = URL.createObjectURL(reponse.body as Blob);
                    const lien = document.createElement('a');
                    lien.href = url;
                    lien.download = nom;
                    lien.click();
                    URL.revokeObjectURL(url);
                },
                error: () => {
                    this.exportEnCours.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Export', detail: "Échec de l'export", life: 6000 });
                }
            });
    }
}
