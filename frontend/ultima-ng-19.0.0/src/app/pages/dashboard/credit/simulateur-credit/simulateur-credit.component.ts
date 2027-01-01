import { IResponse } from '@/interface/response';
import { DepartSimulation, RepriseSimulation, codePeriodicite, etatNavigation } from '@/interface/simulation-credit';
import { UserService } from '@/service/user.service';
import { CommonModule, registerLocaleData } from '@angular/common';
import { HttpResponse } from '@angular/common/http';
import localeFr from '@angular/common/locales/fr';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { DatePickerModule } from 'primeng/datepicker';
import { InputNumberModule } from 'primeng/inputnumber';
import { SelectModule } from 'primeng/select';
import { SelectButtonModule } from 'primeng/selectbutton';
import { TableModule } from 'primeng/table';
import { ToastModule } from 'primeng/toast';
import { TooltipModule } from 'primeng/tooltip';
import { Observable, Subject, catchError, debounceTime, map, of, switchMap, tap } from 'rxjs';

registerLocaleData(localeFr, 'fr-FR');

interface Produit {
    code: number;
    libelle: string;
    tauxAnnuel?: number | null;
    base: string;
    mode: string;
    montantMin?: number | null;
    montantMax?: number | null;
    dureeMaxJours?: number | null;
    agricole: boolean;
}

interface Choix {
    code: string;
    libelle: string;
    mois?: number;
}

interface LigneSimulation {
    numero: number;
    dateEcheance: string;
    jours: number;
    capitalRestantAvant: number;
    capital: number;
    interet: number;
    montant: number;
    capitalRestantApres: number;
}

interface Simulation {
    typeCredit?: number | null;
    libelleProduit?: string | null;
    montant: number;
    tauxAnnuel: number;
    tauxMensuel: number;
    dureeMois: number;
    differeMois: number;
    periodicite: string;
    periodiciteLibelle: string;
    nombreEcheances: number;
    miseEnPlace: string;
    base: string;
    baseLibelle: string;
    mode: string;
    modeLibelle: string;
    premiereEcheanceSaisie: boolean;
    regleAgricole: boolean;
    lignes: LigneSimulation[];
    totalCapital: number;
    totalInterets: number;
    totalARembourser: number;
    echeanceMax: number;
    numeroEcheanceMax: number;
    coutPourcent: number;
    datePremiereEcheance: string;
    dateDerniereEcheance: string;
    /** Frais retenus à l'ouverture : absents en saisie libre. */
    frais?: { categorie: string; libelle: string; tauxPourcent?: number | null; montant: number }[] | null;
    totalFrais?: number | null;
    montantNet?: number | null;
    coutTotal?: number | null;
    echeanceSupportable?: number | null;
    reperesSaf: {
        plazoCreditoJours: number;
        cantCuotas: number;
        perCuota: string;
        tasaInteresAnnuelle: number;
        tipCalendario: number;
        tipCuota: string;
        fecInicioPlan: string;
    };
    alertes: string[];
}

type Usage = 'REMBOURSER' | 'EMPRUNTER';

/**
 * Simulateur de crédit : simulation libre pour l'agent d'accueil, l'agent de crédit, le
 * DA, le DR et la DE. Aucune formule ici : chaque modification renvoie les paramètres au serveur,
 * qui calcule l'échéancier avec les règles de SAF. Rien n'est enregistré.
 */
@Component({
    selector: 'app-simulateur-credit',
    standalone: true,
    imports: [CommonModule, FormsModule, ButtonModule, DatePickerModule, InputNumberModule, SelectModule, SelectButtonModule, TableModule, ToastModule, TooltipModule],
    providers: [MessageService],
    template: `
        <p-toast></p-toast>

        <div class="card">
            <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                <h2 class="text-xl font-bold m-0">Simulateur de crédit</h2>
                <p-selectbutton [options]="usages" [(ngModel)]="usage" optionLabel="libelle" optionValue="code" [allowEmpty]="false" (onChange)="changerUsage()"></p-selectbutton>
            </div>
            <p class="text-sm text-gray-500 mb-4">
                Simulation <strong>non contractuelle</strong>. Les chiffres sont calculés avec les règles de SAF et les frais sont ceux du barème du produit ; rien n'est enregistré, ni dans digi ni dans SAF.
            </p>

            @if (depart(); as d) {
                <div class="px-4 py-3 mb-4 rounded border bg-blue-50 border-blue-200 text-blue-900 text-sm">
                    <div class="flex flex-wrap items-center justify-between gap-3">
                        <div>
                            <i class="pi pi-folder-open mr-2"></i>Variante du <strong>{{ d.libelle }}</strong>. Le dossier n'est pas modifié : la simulation sert à préparer une proposition ou un avis.
                        </div>
                        <div class="flex flex-wrap items-center gap-2">
                            @if (d.variantes.length > 1) {
                                <p-selectbutton [options]="d.variantes" [(ngModel)]="varianteChoisie" optionLabel="libelle" [allowEmpty]="false" (onChange)="appliquerVariante()"></p-selectbutton>
                            }
                            <button pButton label="Retour au dossier" icon="pi pi-arrow-left" class="p-button-sm p-button-outlined" (click)="retourDossier()"></button>
                        </div>
                    </div>
                    @if (produitDossierAbsent(); as type) {
                        <div class="mt-2"><i class="pi pi-info-circle mr-2"></i>Le type de crédit de ce dossier ({{ type }}) n'est pas encore ouvert au simulateur : choisissez le produit le plus proche.</div>
                    }
                </div>
            }

            @if (!catalogueDisponible()) {
                <div class="px-4 py-3 mb-4 rounded border bg-orange-50 border-orange-200 text-orange-800 text-sm">
                    <i class="pi pi-exclamation-triangle mr-2"></i>Le catalogue des produits de SAF est momentanément indisponible. La simulation reste possible en saisie libre : indiquez vous-même le taux, la base de calcul
                    et le mode d'intérêt.
                </div>
            }

            <div class="grid grid-cols-12 gap-6">
                <!-- ============ Paramètres ============ -->
                <div class="col-span-12 lg:col-span-4">
                    <div class="rounded border border-gray-200 p-4">
                        <h3 class="text-base font-semibold mt-0 mb-3">Paramètres</h3>

                        @if (catalogueDisponible()) {
                            <div class="flex flex-col mb-3">
                                <label class="text-xs text-gray-500 mb-1">Type de crédit</label>
                                <p-select
                                    [options]="produits()"
                                    [(ngModel)]="typeCredit"
                                    optionLabel="libelle"
                                    optionValue="code"
                                    placeholder="Choisir un produit"
                                    [filter]="true"
                                    filterBy="libelle"
                                    appendTo="body"
                                    styleClass="w-full"
                                    (onChange)="changerProduit()"
                                ></p-select>
                                @if (produit(); as p) {
                                    <small class="text-gray-500 mt-1">
                                        Usage du produit :
                                        @if (p.tauxAnnuel != null) {
                                            {{ p.tauxAnnuel | number: '1.0-2' : 'fr-FR' }} % l'an
                                        } @else {
                                            taux libre
                                        }
                                    </small>
                                }
                            </div>
                        }

                        @if (usage === 'REMBOURSER') {
                            <div class="flex flex-col mb-3">
                                <label class="text-xs text-gray-500 mb-1">Montant du crédit (GNF)</label>
                                <p-inputnumber [(ngModel)]="montant" locale="fr-FR" [min]="0" [maxFractionDigits]="0" styleClass="w-full" inputStyleClass="w-full" (ngModelChange)="recalculer()"></p-inputnumber>
                            </div>
                        } @else {
                            <div class="flex flex-col mb-3">
                                <label class="text-xs text-gray-500 mb-1">Ce que le membre peut payer par échéance (GNF)</label>
                                <p-inputnumber
                                    [(ngModel)]="echeanceSupportable"
                                    locale="fr-FR"
                                    [min]="0"
                                    [maxFractionDigits]="0"
                                    styleClass="w-full"
                                    inputStyleClass="w-full"
                                    (ngModelChange)="recalculer()"
                                ></p-inputnumber>
                            </div>
                        }

                        <div class="grid grid-cols-2 gap-3 mb-3">
                            <div class="flex flex-col">
                                <label class="text-xs text-gray-500 mb-1">Taux (% l'an)</label>
                                <p-inputnumber [(ngModel)]="tauxAnnuel" locale="fr-FR" [min]="0" [max]="100" [maxFractionDigits]="2" styleClass="w-full" inputStyleClass="w-full" (ngModelChange)="recalculer()"></p-inputnumber>
                                @if (tauxAnnuel != null) {
                                    <small class="text-gray-500 mt-1">soit {{ tauxAnnuel / 12 | number: '1.0-3' : 'fr-FR' }} % par mois</small>
                                }
                            </div>
                            <div class="flex flex-col">
                                <label class="text-xs text-gray-500 mb-1">Périodicité</label>
                                <p-select [options]="periodicites()" [(ngModel)]="periodicite" optionLabel="libelle" optionValue="code" appendTo="body" styleClass="w-full" [disabled]="mode === 'IN_FINE'" (onChange)="recalculer()"></p-select>
                            </div>
                            <div class="flex flex-col">
                                <label class="text-xs text-gray-500 mb-1">Durée totale (mois)</label>
                                <p-inputnumber [(ngModel)]="dureeMois" [min]="1" [max]="120" [maxFractionDigits]="0" styleClass="w-full" inputStyleClass="w-full" (ngModelChange)="recalculer()"></p-inputnumber>
                            </div>
                            <div class="flex flex-col">
                                <label class="text-xs text-gray-500 mb-1">dont différé (mois)</label>
                                <p-inputnumber [(ngModel)]="differeMois" [min]="0" [max]="119" [maxFractionDigits]="0" styleClass="w-full" inputStyleClass="w-full" [disabled]="mode === 'IN_FINE'" (ngModelChange)="recalculer()"></p-inputnumber>
                            </div>
                            <div class="flex flex-col">
                                <label class="text-xs text-gray-500 mb-1">Mise en place</label>
                                <p-datepicker [(ngModel)]="miseEnPlace" dateFormat="dd/mm/yy" appendTo="body" styleClass="w-full" inputStyleClass="w-full" (ngModelChange)="recalculer()"></p-datepicker>
                            </div>
                            <div class="flex flex-col">
                                <label class="text-xs text-gray-500 mb-1">Première échéance</label>
                                <p-datepicker
                                    [(ngModel)]="premiereEcheance"
                                    dateFormat="dd/mm/yy"
                                    [showClear]="true"
                                    placeholder="calculée"
                                    appendTo="body"
                                    styleClass="w-full"
                                    inputStyleClass="w-full"
                                    (ngModelChange)="recalculer()"
                                ></p-datepicker>
                            </div>
                        </div>

                        <div class="flex flex-col mb-3">
                            <label class="text-xs text-gray-500 mb-1">Mode de remboursement</label>
                            <p-select [options]="modes()" [(ngModel)]="mode" optionLabel="libelle" optionValue="code" appendTo="body" styleClass="w-full" (onChange)="changerMode()"></p-select>
                            @if (mode === 'IN_FINE') {
                                <small class="text-gray-500 mt-1">Capital et intérêts sont payés ensemble, au terme de la durée : ni périodicité ni différé.</small>
                            } @else if (mode === 'INTERETS_PERIODIQUES') {
                                <small class="text-gray-500 mt-1">Chaque échéance ne paie que les intérêts ; le capital est remboursé avec la dernière.</small>
                            } @else if (mode === 'ANNUITE') {
                                <small class="text-gray-500 mt-1">Toutes les échéances sont égales : la part de capital grandit, celle des intérêts diminue.</small>
                            }
                        </div>
                        <div class="flex flex-col mb-1">
                            <label class="text-xs text-gray-500 mb-1">Base de calcul</label>
                            <p-select [options]="bases()" [(ngModel)]="base" optionLabel="libelle" optionValue="code" appendTo="body" styleClass="w-full" [disabled]="mode === 'LINEAIRE'" (onChange)="recalculer()"></p-select>
                            @if (mode === 'LINEAIRE') {
                                <small class="text-gray-500 mt-1">En linéaire, l'intérêt se compte par mois entiers, quel que soit le calendrier.</small>
                            }
                        </div>

                        <button pButton label="Réinitialiser" icon="pi pi-undo" class="p-button-text p-button-sm mt-3" (click)="reinitialiser()"></button>
                    </div>
                </div>

                <!-- ============ Résultat ============ -->
                <div class="col-span-12 lg:col-span-8">
                    @if (erreur(); as e) {
                        <div class="px-4 py-3 mb-4 rounded border bg-red-50 border-red-200 text-red-800 text-sm"><i class="pi pi-times-circle mr-2"></i>{{ e }}</div>
                    }

                    @if (simulation(); as s) {
                        @if (s.alertes.length > 0) {
                            <div class="px-4 py-3 mb-4 rounded border bg-orange-50 border-orange-200 text-orange-800 text-sm">
                                @for (a of s.alertes; track a) {
                                    <div><i class="pi pi-exclamation-triangle mr-2"></i>{{ a }}</div>
                                }
                            </div>
                        }

                        <div class="flex flex-wrap gap-3 mb-4" [class.opacity-60]="chargement()">
                            @if (s.echeanceSupportable != null) {
                                <div class="px-4 py-3 rounded border bg-green-50 border-green-200">
                                    <div class="text-xs text-green-700">Montant maximal</div>
                                    <div class="text-2xl font-bold text-green-800">{{ s.montant | number: '1.0-0' : 'fr-FR' }}</div>
                                </div>
                            }
                            <div class="px-4 py-3 rounded border bg-blue-50 border-blue-200">
                                <div class="text-xs text-blue-700">Échéance la plus élevée (n° {{ s.numeroEcheanceMax }})</div>
                                <div class="text-2xl font-bold text-blue-800">{{ s.echeanceMax | number: '1.0-0' : 'fr-FR' }}</div>
                            </div>
                            <div class="px-4 py-3 rounded border bg-gray-50 border-gray-200">
                                <div class="text-xs text-gray-600">Total des intérêts</div>
                                <div class="text-2xl font-bold text-gray-800">{{ s.totalInterets | number: '1.0-0' : 'fr-FR' }}</div>
                            </div>
                            <div class="px-4 py-3 rounded border bg-gray-50 border-gray-200">
                                <div class="text-xs text-gray-600">Total à rembourser</div>
                                <div class="text-2xl font-bold text-gray-800">{{ s.totalARembourser | number: '1.0-0' : 'fr-FR' }}</div>
                            </div>
                            <div class="px-4 py-3 rounded border bg-gray-50 border-gray-200">
                                <div class="text-xs text-gray-600">Intérêts rapportés au montant</div>
                                <div class="text-2xl font-bold text-gray-800">{{ s.coutPourcent | number: '1.0-2' : 'fr-FR' }} <span class="text-sm font-normal">%</span></div>
                            </div>
                        </div>

                        @if (s.frais?.length) {
                            <div class="flex flex-wrap gap-3 mb-2" [class.opacity-60]="chargement()">
                                <div class="px-4 py-3 rounded border bg-amber-50 border-amber-200">
                                    <div class="text-xs text-amber-700">Frais retenus à l'ouverture</div>
                                    <div class="text-2xl font-bold text-amber-800">{{ s.totalFrais | number: '1.0-0' : 'fr-FR' }}</div>
                                </div>
                                <div class="px-4 py-3 rounded border bg-green-50 border-green-200">
                                    <div class="text-xs text-green-700">Montant reçu par le membre</div>
                                    <div class="text-2xl font-bold text-green-800">{{ s.montantNet | number: '1.0-0' : 'fr-FR' }}</div>
                                </div>
                                <div class="px-4 py-3 rounded border bg-gray-50 border-gray-200">
                                    <div class="text-xs text-gray-600">Coût du crédit (intérêts + frais)</div>
                                    <div class="text-2xl font-bold text-gray-800">{{ s.coutTotal | number: '1.0-0' : 'fr-FR' }}</div>
                                </div>
                            </div>
                            <p class="text-sm text-gray-500 mb-4">
                                @for (f of s.frais; track f.libelle; let dernier = $last) {
                                    {{ f.libelle }}
                                    @if (f.tauxPourcent != null) {
                                        ({{ f.tauxPourcent | number: '1.0-2' : 'fr-FR' }} %)
                                    }
                                    : {{ f.montant | number: '1.0-0' : 'fr-FR' }}{{ dernier ? '' : ' · ' }}
                                }
                            </p>
                        }

                        <p-table [value]="s.lignes" styleClass="p-datatable-sm" [paginator]="s.lignes.length > 24" [rows]="24">
                            <ng-template pTemplate="caption">
                                <span class="font-semibold">Échéancier — {{ s.nombreEcheances }} échéance(s), {{ s.periodiciteLibelle.toLowerCase() }}, du {{ s.datePremiereEcheance | date: 'dd/MM/yyyy' }} au
                                    {{ s.dateDerniereEcheance | date: 'dd/MM/yyyy' }}</span>
                            </ng-template>
                            <ng-template pTemplate="header">
                                <tr>
                                    <th>N°</th>
                                    <th>Date</th>
                                    <th class="text-right">Jours</th>
                                    <th class="text-right">Capital</th>
                                    <th class="text-right">Intérêts</th>
                                    <th class="text-right">Échéance</th>
                                    <th class="text-right">Reste dû</th>
                                </tr>
                            </ng-template>
                            <ng-template pTemplate="body" let-l>
                                <tr>
                                    <td>{{ l.numero }}</td>
                                    <td>{{ l.dateEcheance | date: 'dd/MM/yyyy' }}</td>
                                    <td class="text-right">{{ l.jours }}</td>
                                    <td class="text-right">{{ l.capital | number: '1.0-0' : 'fr-FR' }}</td>
                                    <td class="text-right">{{ l.interet | number: '1.0-0' : 'fr-FR' }}</td>
                                    <td class="text-right" [class.font-bold]="l.numero === s.numeroEcheanceMax">{{ l.montant | number: '1.0-0' : 'fr-FR' }}</td>
                                    <td class="text-right">{{ l.capitalRestantApres | number: '1.0-0' : 'fr-FR' }}</td>
                                </tr>
                            </ng-template>
                            <ng-template pTemplate="footer">
                                <tr>
                                    <td colspan="3" class="font-bold">Total</td>
                                    <td class="text-right font-bold">{{ s.totalCapital | number: '1.0-0' : 'fr-FR' }}</td>
                                    <td class="text-right font-bold">{{ s.totalInterets | number: '1.0-0' : 'fr-FR' }}</td>
                                    <td class="text-right font-bold">{{ s.totalARembourser | number: '1.0-0' : 'fr-FR' }}</td>
                                    <td></td>
                                </tr>
                            </ng-template>
                        </p-table>

                        @if (s.regleAgricole) {
                            <p class="text-xs text-gray-500 mt-2">Crédit agricole : la première échéance tombe à la fin du différé et porte un mois d'intérêts de plus que le différé (règle du 18/09/2026).</p>
                        }

                        <div class="px-4 py-3 mt-4 rounded border bg-gray-50 border-gray-200 text-sm">
                            <div class="font-semibold mb-1">Repères pour la saisie dans SAF</div>
                            <div>
                                Durée {{ s.reperesSaf.plazoCreditoJours }} jours · {{ s.reperesSaf.cantCuotas }} échéance(s) · périodicité {{ s.reperesSaf.perCuota }} · taux {{ s.reperesSaf.tasaInteresAnnuelle | number: '1.0-2' : 'fr-FR' }} % l'an
                            </div>
                            <div>Type de calendrier {{ s.reperesSaf.tipCalendario }} ({{ s.baseLibelle }}) · type d'échéance {{ s.reperesSaf.tipCuota }} · début du plan le {{ s.reperesSaf.fecInicioPlan | date: 'dd/MM/yyyy' }}</div>
                        </div>

                        <div class="flex flex-wrap gap-2 mt-4">
                            <button pButton label="Imprimer la fiche" icon="pi pi-print" class="p-button-outlined" (click)="imprimer()"></button>
                            <button pButton label="Export Excel" icon="pi pi-file-excel" class="p-button-outlined" (click)="exporter()" [loading]="exportEnCours()"></button>
                            <button pButton label="Épingler pour comparer" icon="pi pi-thumbtack" class="p-button-outlined" (click)="epingler()" [disabled]="epingles().length >= 3"></button>
                            @if (peutCreerDemande() && !depart()) {
                                <button pButton label="Créer la demande" icon="pi pi-file-plus" (click)="creerDemande()" pTooltip="Ouvre la réception d'une demande avec ces modalités ; tout y reste modifiable"></button>
                            }
                        </div>
                    } @else if (!erreur()) {
                        <div class="px-4 py-10 rounded border border-dashed border-gray-300 text-center text-gray-500">
                            <i class="pi pi-calculator text-3xl mb-3 block"></i>
                            {{ invite() }}
                        </div>
                    }

                    <!-- ============ Comparaison ============ -->
                    @if (epingles().length > 0) {
                        <h3 class="text-base font-semibold mt-6 mb-2">Scénarios épinglés</h3>
                        <p-table [value]="epingles()" styleClass="p-datatable-sm">
                            <ng-template pTemplate="header">
                                <tr>
                                    <th>Scénario</th>
                                    <th class="text-right">Montant</th>
                                    <th class="text-right">Échéance la plus élevée</th>
                                    <th class="text-right">Intérêts</th>
                                    <th class="text-right">Total à rembourser</th>
                                    <th class="text-right">Coût</th>
                                    <th>Dernière échéance</th>
                                    <th style="width: 3rem"></th>
                                </tr>
                            </ng-template>
                            <ng-template pTemplate="body" let-e let-i="rowIndex">
                                <tr>
                                    <td>
                                        <strong>{{ e.libelleProduit || 'Saisie libre' }}</strong>
                                        <div class="text-xs text-gray-500">
                                            {{ e.dureeMois }} mois{{ e.differeMois > 0 ? ' dont ' + e.differeMois + ' de différé' : '' }} · {{ e.nombreEcheances }} éch. · {{ e.tauxAnnuel | number: '1.0-2' : 'fr-FR' }} % ·
                                            {{ e.modeLibelle }}{{ e.mode === 'LINEAIRE' ? '' : ' · ' + e.baseLibelle }}
                                        </div>
                                    </td>
                                    <td class="text-right">{{ e.montant | number: '1.0-0' : 'fr-FR' }}</td>
                                    <td class="text-right font-bold">{{ e.echeanceMax | number: '1.0-0' : 'fr-FR' }}</td>
                                    <td class="text-right">{{ e.totalInterets | number: '1.0-0' : 'fr-FR' }}</td>
                                    <td class="text-right">{{ e.totalARembourser | number: '1.0-0' : 'fr-FR' }}</td>
                                    <td class="text-right">{{ e.coutPourcent | number: '1.0-2' : 'fr-FR' }} %</td>
                                    <td>{{ e.dateDerniereEcheance | date: 'dd/MM/yyyy' }}</td>
                                    <td><button pButton icon="pi pi-times" class="p-button-text p-button-sm p-button-danger" pTooltip="Retirer" (click)="retirer(i)"></button></td>
                                </tr>
                            </ng-template>
                        </p-table>
                    }
                </div>
            </div>
        </div>
    `
})
export class SimulateurCreditComponent implements OnInit {
    private readonly userService = inject(UserService);
    private readonly messageService = inject(MessageService);
    private readonly destroyRef = inject(DestroyRef);
    private readonly router = inject(Router);

    /** Lot 2 : dossier d'où l'on vient (« Simuler une variante »), lu une fois à l'ouverture. */
    readonly depart = signal<DepartSimulation | null>(null);
    varianteChoisie: DepartSimulation['variantes'][number] | null = null;
    /** Type de crédit du dossier quand il n'est pas dans la liste du simulateur. */
    readonly produitDossierAbsent = signal<number | null>(null);
    /** Lot 2 : seul celui qui réceptionne des demandes voit « Créer la demande ». */
    readonly peutCreerDemande = signal(false);

    /** Tableaux fixes : jamais construits dans un binding (re-rendu en boucle sinon). */
    readonly usages: { code: Usage; libelle: string }[] = [
        { code: 'REMBOURSER', libelle: 'Combien rembourser' },
        { code: 'EMPRUNTER', libelle: 'Combien emprunter' }
    ];

    readonly produits = signal<Produit[]>([]);
    readonly periodicites = signal<Choix[]>([]);
    readonly bases = signal<Choix[]>([]);
    readonly modes = signal<Choix[]>([]);
    readonly catalogueDisponible = signal(true);
    readonly produit = signal<Produit | null>(null);

    readonly simulation = signal<Simulation | null>(null);
    readonly erreur = signal<string | null>(null);
    readonly chargement = signal(false);
    readonly exportEnCours = signal(false);
    readonly epingles = signal<Simulation[]>([]);
    readonly invite = signal('Choisissez un type de crédit, puis indiquez le montant et la durée.');

    // ---- Saisie
    usage: Usage = 'REMBOURSER';
    typeCredit: number | null = null;
    montant: number | null = null;
    echeanceSupportable: number | null = null;
    tauxAnnuel: number | null = null;
    dureeMois: number | null = null;
    differeMois: number | null = 0;
    periodicite = 'ME';
    miseEnPlace: Date | null = new Date();
    premiereEcheance: Date | null = null;
    base = 'FORFAIT_360';
    mode = 'DEGRESSIF';

    private readonly demandes = new Subject<void>();

    ngOnInit(): void {
        this.depart.set(etatNavigation<DepartSimulation>('depart'));
        this.varianteChoisie = this.depart()?.variantes?.[0] ?? null;
        this.verifierReception();

        this.userService
            .getSimulateurReferentiel$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    // Les clés du simulateur ne sont pas décrites dans IResponse, d'où la lecture libre
                    const d = (r.data ?? {}) as Record<string, any>;
                    this.produits.set(d['produits'] ?? []);
                    this.periodicites.set(d['periodicites'] ?? []);
                    this.bases.set(d['bases'] ?? []);
                    this.modes.set(d['modes'] ?? []);
                    this.catalogueDisponible.set(d['catalogueDisponible'] !== false);
                    if (!this.catalogueDisponible()) {
                        this.invite.set('Indiquez le montant, le taux et la durée.');
                    }
                    // Le dossier d'origine ne se lit qu'une fois les produits connus
                    this.appliquerVariante();
                },
                error: (e) => this.erreur.set(typeof e === 'string' ? e : 'Le simulateur est indisponible pour le moment.')
            });

        // Une seule simulation à la fois : la saisie suivante annule le calcul en cours
        this.demandes
            .pipe(
                debounceTime(350),
                switchMap(() => this.appel()),
                takeUntilDestroyed(this.destroyRef)
            )
            .subscribe((s) => {
                this.chargement.set(false);
                if (s !== undefined) {
                    this.simulation.set(s);
                }
            });
    }

    changerUsage(): void {
        this.simulation.set(null);
        this.erreur.set(null);
        this.recalculer();
    }

    /** Le produit apporte ses valeurs habituelles ; l'utilisateur reste libre de les modifier. */
    changerProduit(): void {
        const p = this.produits().find((x) => x.code === this.typeCredit) ?? null;
        this.produit.set(p);
        if (p) {
            this.tauxAnnuel = p.tauxAnnuel ?? this.tauxAnnuel;
            this.base = p.base;
            this.mode = p.mode;
        }
        this.recalculer();
    }

    recalculer(): void {
        this.demandes.next();
    }

    /** Une seule échéance à terme : le différé n'a plus de sens, il est remis à zéro. */
    changerMode(): void {
        if (this.mode === 'IN_FINE') {
            this.differeMois = 0;
        }
        this.recalculer();
    }

    // ------------------------------------------------------------------ lot 2 : lien avec les dossiers

    /**
     * Reprend les modalités du dossier d'origine. Le produit apporte la base et le mode d'intérêt ;
     * le taux, lui, est celui du dossier (mensuel × 12) : un écart avec le produit sera signalé.
     */
    appliquerVariante(): void {
        const d = this.depart();
        const v = this.varianteChoisie;
        if (!d || !v) {
            return;
        }
        this.usage = 'REMBOURSER';
        const p = d.typeCredit != null ? (this.produits().find((x) => x.code === d.typeCredit) ?? null) : null;
        this.produitDossierAbsent.set(this.catalogueDisponible() && d.typeCredit != null && !p ? d.typeCredit : null);
        this.typeCredit = p?.code ?? null;
        this.produit.set(p);
        if (p) {
            this.base = p.base;
            this.mode = p.mode;
        }
        this.montant = v.montant || null;
        this.dureeMois = v.dureeMois || null;
        this.differeMois = v.differeMois || 0;
        this.periodicite = codePeriodicite(v.periodicite);
        this.tauxAnnuel = v.tauxMensuel != null ? Math.round(v.tauxMensuel * 12 * 100) / 100 : (p?.tauxAnnuel ?? null);
        const octroi = d.miseEnPlace ? new Date(d.miseEnPlace + 'T00:00:00') : null;
        this.miseEnPlace = octroi && !isNaN(octroi.getTime()) ? octroi : new Date();
        this.premiereEcheance = null;
        this.recalculer();
    }

    retourDossier(): void {
        const d = this.depart();
        if (d) {
            this.router.navigateByUrl(d.retour);
        }
    }

    /** Ouvre la réception d'une demande avec les modalités simulées. Rien n'est créé ici. */
    creerDemande(): void {
        const s = this.simulation();
        if (!s) {
            return;
        }
        const simulation: RepriseSimulation = {
            typeCredit: s.typeCredit ?? null,
            libelleProduit: s.libelleProduit ?? null,
            montant: s.montant,
            dureeMois: s.dureeMois,
            differeMois: s.differeMois,
            nombreEcheances: s.nombreEcheances,
            periodicite: s.periodicite,
            tauxAnnuel: s.tauxAnnuel,
            echeanceMax: s.echeanceMax
        };
        this.router.navigate(['/dashboards/accueil/reception-demande'], { state: { simulation } });
    }

    /** L'agent d'accueil réceptionne toujours ; l'agent de crédit seulement si le DA lui a donné la fonction. */
    private verifierReception(): void {
        if (this.userService.hasRole('AGENT_ACCUEIL')) {
            this.peutCreerDemande.set(true);
            return;
        }
        if (!this.userService.hasRole('AGENT_CREDIT')) {
            return;
        }
        this.userService
            .getMesFonctions$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => this.peutCreerDemande.set((((r.data as Record<string, any> | undefined)?.['fonctions'] as string[]) ?? []).includes('ACCUEIL')),
                error: () => this.peutCreerDemande.set(false)
            });
    }

    reinitialiser(): void {
        this.typeCredit = null;
        this.produit.set(null);
        this.montant = null;
        this.echeanceSupportable = null;
        this.tauxAnnuel = null;
        this.dureeMois = null;
        this.differeMois = 0;
        this.periodicite = 'ME';
        this.miseEnPlace = new Date();
        this.premiereEcheance = null;
        this.base = 'FORFAIT_360';
        this.mode = 'DEGRESSIF';
        this.simulation.set(null);
        this.erreur.set(null);
    }

    epingler(): void {
        const s = this.simulation();
        if (!s || this.epingles().length >= 3) {
            return;
        }
        this.epingles.update((liste) => [...liste, s]);
        this.messageService.add({ severity: 'success', summary: 'Scénario épinglé', detail: 'Modifiez les paramètres pour le comparer à un autre.', life: 3000 });
    }

    retirer(index: number): void {
        this.epingles.update((liste) => liste.filter((_, i) => i !== index));
    }

    exporter(): void {
        const charge = this.charge();
        if (!charge) {
            return;
        }
        this.exportEnCours.set(true);
        this.userService
            .exportSimulationCredit$(charge)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (reponse: HttpResponse<Blob>) => {
                    this.exportEnCours.set(false);
                    const disposition = reponse.headers.get('Content-Disposition') || '';
                    const nom = /filename="?([^";]+)"?/.exec(disposition)?.[1] || 'Simulation_credit.xlsx';
                    const url = URL.createObjectURL(reponse.body as Blob);
                    const lien = document.createElement('a');
                    lien.href = url;
                    lien.download = nom;
                    lien.click();
                    URL.revokeObjectURL(url);
                },
                error: () => {
                    this.exportEnCours.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Export', detail: "Échec de l'export Excel — réessayez.", life: 6000 });
                }
            });
    }

    /** Fiche imprimable, dans une fenêtre à part pour ne pas imprimer le menu de l'application. */
    imprimer(): void {
        const s = this.simulation();
        if (!s) {
            return;
        }
        const n = (v: number, d = 0) => new Intl.NumberFormat('fr-FR', { maximumFractionDigits: d }).format(v ?? 0);
        const j = (v: string) => (v ? v.split('-').reverse().join('/') : '');
        const h = (v: string) => (v ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
        const lignes = s.lignes
            .map(
                (l) =>
                    `<tr><td>${l.numero}</td><td>${j(l.dateEcheance)}</td><td class="d">${l.jours}</td><td class="d">${n(l.capital)}</td><td class="d">${n(l.interet)}</td><td class="d"><b>${n(l.montant)}</b></td><td class="d">${n(l.capitalRestantApres)}</td></tr>`
            )
            .join('');
        const alertes = s.alertes.length ? `<p class="alerte">${s.alertes.map(h).join('<br>')}</p>` : '';
        const frais = s.frais?.length
            ? `<tr><td>Frais retenus à l'ouverture</td><td><b>${n(s.totalFrais ?? 0)} GNF</b></td><td>Montant reçu par le membre</td><td><b>${n(s.montantNet ?? 0)} GNF</b></td></tr>
                <tr><td>Détail des frais</td><td colspan="3">${s.frais.map((f) => h(f.libelle) + (f.tauxPourcent != null ? ' (' + n(f.tauxPourcent, 2) + ' %)' : '') + ' : ' + n(f.montant)).join(' · ')}</td></tr>
                <tr><td>Coût du crédit</td><td colspan="3"><b>${n(s.coutTotal ?? 0)} GNF</b> (intérêts + frais)</td></tr>`
            : '';
        const html = `<!doctype html><html lang="fr"><head><meta charset="utf-8"><title>Simulation de crédit</title><style>
            body{font-family:Arial,Helvetica,sans-serif;font-size:12px;color:#111;margin:24px}
            h1{font-size:18px;margin:0 0 4px} .sous{color:#555;margin:0 0 16px}
            table{border-collapse:collapse;width:100%;margin-top:8px} th,td{border:1px solid #bbb;padding:4px 6px} th{background:#eee;text-align:left}
            .d{text-align:right} .cles td{border:none;padding:2px 12px 2px 0} .alerte{border:1px solid #d97706;padding:6px;color:#92400e}
            .pied{margin-top:16px;color:#555;font-size:11px}
        </style></head><body>
            <h1>Simulation de crédit</h1>
            <p class="sous">Simulation non contractuelle — établie le ${j(this.iso(new Date())!)}</p>
            <table class="cles">
                <tr><td>Type de crédit</td><td><b>${h(s.libelleProduit || 'Saisie libre')}</b></td><td>Montant</td><td><b>${n(s.montant)} GNF</b></td></tr>
                <tr><td>Taux</td><td>${n(s.tauxAnnuel, 2)} % l'an (${n(s.tauxMensuel, 3)} % par mois)</td><td>Durée</td><td>${s.dureeMois} mois${s.differeMois > 0 ? ', dont ' + s.differeMois + ' de différé' : ''}</td></tr>
                <tr><td>Périodicité</td><td>${h(s.periodiciteLibelle)} — ${s.nombreEcheances} échéance(s)</td><td>Mise en place</td><td>${j(s.miseEnPlace)}</td></tr>
                <tr><td>Remboursement</td><td colspan="3">${h(s.modeLibelle)}${s.mode === 'LINEAIRE' ? '' : ' — ' + h(s.baseLibelle)}</td></tr>
                <tr><td>Échéance la plus élevée</td><td><b>${n(s.echeanceMax)} GNF</b></td><td>Total des intérêts</td><td>${n(s.totalInterets)} GNF</td></tr>
                <tr><td>Total à rembourser</td><td><b>${n(s.totalARembourser)} GNF</b></td><td>Intérêts rapportés au montant</td><td>${n(s.coutPourcent, 2)} %</td></tr>
                ${frais}
            </table>
            ${alertes}
            <table><thead><tr><th>N°</th><th>Date</th><th class="d">Jours</th><th class="d">Capital</th><th class="d">Intérêts</th><th class="d">Échéance</th><th class="d">Reste dû</th></tr></thead>
            <tbody>${lignes}<tr><td colspan="3"><b>Total</b></td><td class="d"><b>${n(s.totalCapital)}</b></td><td class="d"><b>${n(s.totalInterets)}</b></td><td class="d"><b>${n(s.totalARembourser)}</b></td><td></td></tr></tbody></table>
            <p class="pied">Cette simulation est donnée à titre indicatif. Les montants définitifs sont ceux du contrat de crédit. Elle ne vaut ni accord ni engagement du Crédit Rural de Guinée.</p>
        </body></html>`;
        const fenetre = window.open('', '_blank', 'width=900,height=700');
        if (!fenetre) {
            this.messageService.add({ severity: 'warn', summary: 'Impression', detail: 'Autorisez les fenêtres surgissantes pour imprimer la fiche.', life: 6000 });
            return;
        }
        fenetre.document.write(html);
        fenetre.document.close();
        fenetre.focus();
        setTimeout(() => fenetre.print(), 300);
    }

    // ------------------------------------------------------------------ interne

    /** undefined = rien à faire (saisie incomplète ou erreur déjà affichée). */
    private appel(): Observable<Simulation | null | undefined> {
        const charge = this.charge();
        if (!charge) {
            this.simulation.set(null);
            this.erreur.set(null);
            return of(undefined);
        }
        this.chargement.set(true);
        const flux = this.usage === 'EMPRUNTER' ? this.userService.simulerCapaciteCredit$(charge) : this.userService.simulerCredit$(charge);
        return flux.pipe(
            tap(() => this.erreur.set(null)),
            map((r: IResponse) => ((r.data as Record<string, any> | undefined)?.['simulation'] as Simulation) ?? null),
            catchError((e) => {
                this.erreur.set(typeof e === 'string' ? e : 'La simulation a échoué.');
                this.simulation.set(null);
                return of(undefined);
            })
        );
    }

    /** Les paramètres à envoyer, ou null tant que la saisie ne permet pas de calculer. */
    private charge(): Record<string, unknown> | null {
        const cible = this.usage === 'EMPRUNTER' ? this.echeanceSupportable : this.montant;
        if ((this.catalogueDisponible() && this.typeCredit == null) || !cible || !this.dureeMois || this.tauxAnnuel == null) {
            return null;
        }
        return {
            typeCredit: this.typeCredit,
            montant: this.usage === 'EMPRUNTER' ? null : this.montant,
            echeanceSupportable: this.usage === 'EMPRUNTER' ? this.echeanceSupportable : null,
            tauxAnnuel: this.tauxAnnuel,
            dureeMois: this.dureeMois,
            differeMois: this.mode === 'IN_FINE' ? 0 : (this.differeMois ?? 0),
            periodicite: this.periodicite,
            miseEnPlace: this.iso(this.miseEnPlace),
            premiereEcheance: this.iso(this.premiereEcheance),
            base: this.base,
            mode: this.mode
        };
    }

    /** Date locale au format aaaa-mm-jj (toISOString décalerait d'un jour selon le fuseau). */
    private iso(d: Date | null): string | null {
        if (!d) {
            return null;
        }
        const mm = String(d.getMonth() + 1).padStart(2, '0');
        const jj = String(d.getDate()).padStart(2, '0');
        return `${d.getFullYear()}-${mm}-${jj}`;
    }
}
