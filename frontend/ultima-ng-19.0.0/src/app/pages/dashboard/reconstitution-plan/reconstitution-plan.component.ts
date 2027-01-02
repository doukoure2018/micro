import { ApercuReconstitution, CapacitesReconstitution, DemandeReconstitution, DroitsReconstitution, LigneListeTravail, ListeTravail } from '@/interface/reconstitution-plan';
import { IResponse } from '@/interface/response';
import { ReconstitutionPlanService } from '@/service/reconstitution-plan.service';
import { CommonModule } from '@angular/common';
import { HttpErrorResponse, HttpResponse } from '@angular/common/http';
import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { SelectModule } from 'primeng/select';
import { TableModule } from 'primeng/table';
import { TabsModule } from 'primeng/tabs';
import { TagModule } from 'primeng/tag';
import { TextareaModule } from 'primeng/textarea';
import { ToastModule } from 'primeng/toast';

/**
 * Page « Reconstitution du plan » : l'aperçu (lot 1, 01/01/2027) et l'écriture (lot 2, 02/01/2027).
 *
 * On saisit l'agence et le numéro d'un crédit ; le serveur lit SAF à l'instant et rend les
 * contrôles, le plan tel qu'il est et le plan tel qu'il serait reconstitué, selon les règles du
 * script de la DSIG. L'aperçu n'écrit rien.
 *
 * L'écriture passe par deux personnes de l'équipe : l'une pose la demande avec un motif, l'autre
 * la valide en retapant le numéro du crédit. Une reconstitution effectuée peut être remise à son
 * état initial tant que le crédit n'a pas bougé. Tant que le serveur n'a pas sa clé, les boutons
 * d'écriture n'apparaissent pas.
 *
 * La liste de travail (lot 3) montre les crédits vivants sans échéancier que digi relève déjà
 * chaque heure, avec le verdict du contrôle de la reconstitution pour chacun : reconstituable, ou
 * bloqué et par quel contrôle. L'équipe part de cette liste au lieu de crédits signalés un par un.
 *
 * Le nombre d'échéances est CANT_CUOTAS, seule référence, comme dans le script V3.6 : si SAF l'a réécrit,
 * le contrôle « Échéances dans la durée du crédit » bloque et la valeur se corrige d'abord dans SAF.
 */
type ModeAction = 'DEMANDER' | 'VALIDER' | 'REFUSER' | 'ANNULER' | 'ECARTER';

/** Ce que le dialogue de confirmation porte : le crédit visé et de quoi le décrire. */
interface ActionReconstitution {
    mode: ModeAction;
    id: number | null;
    agence: string;
    credit: number;
    lignesAjoutees: number;
    lignesModifiees: number;
    lignesAvant: number;
    demandeParNom: string | null;
}

@Component({
    selector: 'app-reconstitution-plan',
    standalone: true,
    imports: [CommonModule, FormsModule, ButtonModule, DialogModule, InputTextModule, SelectModule, TableModule, TabsModule, TagModule, TextareaModule, ToastModule],
    providers: [MessageService],
    template: `
        <p-toast></p-toast>
        <div class="card">
            <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                <h2 class="text-xl font-bold m-0">Reconstitution du plan d'un crédit</h2>
                @if (droits()?.ecriture) {
                    <p-tag severity="warn" value="Écriture dans SAF activée : demande puis validation par une seconde personne"></p-tag>
                } @else {
                    <p-tag severity="info" value="Aperçu : rien n'est écrit dans SAF"></p-tag>
                }
            </div>
            <p class="text-sm text-gray-500 mb-4">
                Digi lit le crédit, son plan de paiement et ses remboursements dans la base de production de SAF, à l'instant, puis calcule le plan complet selon les règles du script de la DSIG. L'aperçu montre ce qui serait écrit, sans rien écrire.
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
                            @if (x.nbBloquants === 0 && x.lignesAjoutees + x.lignesModifiees > 0) {
                                <div class="mt-3 flex flex-wrap items-center gap-3">
                                    @if (dr.ecriture) {
                                        <button pButton type="button" icon="pi pi-send" label="Demander la reconstitution" class="p-button-sm" (click)="ouvrir('DEMANDER', null)"></button>
                                        <span class="text-gray-600">La demande n'écrit rien : une seconde personne de l'équipe devra la valider.</span>
                                    } @else {
                                        <span class="text-gray-600"><i class="pi pi-lock mr-1"></i>L'écriture dans SAF n'est pas activée sur ce serveur : l'aperçu et son export sont seuls disponibles.</span>
                                    }
                                </div>
                            }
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
                                <div class="font-semibold">{{ x.echeancesRetenues ?? '—' }} (CANT_CUOTAS)</div>
                                <div [class]="ecartEcheances() ? 'text-orange-600 font-medium' : 'text-gray-500'">La durée du contrat en imposerait {{ x.echeancesSelonDuree ?? '(non déductible)' }}</div>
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

        @if (droits(); as dr) {
            @if (dr.peutVoir) {
                <div class="card">
                    <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                        <h3 class="text-lg font-bold m-0">Liste de travail</h3>
                        <div class="flex flex-wrap items-center gap-3 text-sm text-gray-600">
                            @if (liste()?.controle; as ct) {
                                @if (ct.enCours) {
                                    <span><i class="pi pi-spin pi-spinner mr-1"></i>Contrôle en cours : {{ ct.faits }} sur {{ ct.total }}</span>
                                } @else if (ct.fin) {
                                    <span
                                        >Dernier contrôle le {{ ct.fin | date: 'dd/MM/yyyy à HH:mm' }}<span *ngIf="ct.message"> · {{ ct.message }}</span></span
                                    >
                                } @else {
                                    <span>{{ ct.message }}</span>
                                }
                            }
                            <button
                                pButton
                                type="button"
                                icon="pi pi-search"
                                class="p-button-outlined p-button-sm"
                                label="Contrôler la liste"
                                [disabled]="!!liste()?.controle?.enCours || !liste()?.lignes?.length"
                                [loading]="lancementEnCours()"
                                (click)="controlerListe()"
                            ></button>
                        </div>
                    </div>
                    <p class="text-sm text-gray-500 mb-3">
                        Les crédits vivants dont le plan n'a plus rien à appeler, relevés chaque heure dans SAF. Le contrôle joue l'aperçu de chaque crédit sans rien écrire et garde son verdict ; il tourne une fois par jour et à la demande.
                    </p>

                    @if (erreurListe(); as e) {
                        <div class="p-3 mb-3 border-round text-sm text-red-700" style="background: var(--p-red-50, #fef2f2)">{{ e }}</div>
                    }

                    @if (liste(); as li) {
                        <div class="flex flex-wrap gap-2 mb-3">
                            @for (c of li.parEtat; track c.cle) {
                                @if (c.nombre > 0) {
                                    <button
                                        type="button"
                                        class="px-3 py-2 border-round border-1 surface-border text-sm cursor-pointer"
                                        [class.surface-200]="filtreEtat() === c.cle"
                                        [class.surface-0]="filtreEtat() !== c.cle"
                                        (click)="basculerEtat(c.cle)"
                                    >
                                        <b>{{ c.nombre }}</b> {{ libelleEtat(c.cle) }}
                                    </button>
                                }
                            }
                        </div>
                        @if (li.bloquants.length) {
                            <p class="text-sm text-gray-600 mb-2">
                                Ce qui bloque :
                                @for (b of li.bloquants; track b.cle; let dernier = $last) {
                                    <span
                                        ><b>{{ b.nombre }}</b> {{ b.cle }}{{ dernier ? '.' : ' · ' }}</span
                                    >
                                }
                            </p>
                        }
                        @if (li.parProduit.length > 1) {
                            <p class="text-sm text-gray-600 mb-3">
                                Par produit :
                                @for (pr of li.parProduit; track pr.produit; let dernier = $last) {
                                    <span
                                        >produit {{ pr.produit }} : <b>{{ pr.total }}</b> crédit{{ pr.total > 1 ? 's' : '' }}, {{ pr.reconstituables }} reconstituable{{ pr.reconstituables > 1 ? 's' : '' }}{{ dernier ? '.' : ' · ' }}</span
                                    >
                                }
                                Le script de la DSIG n'est réglé que pour le produit 7 : les autres produits sont bloqués par le contrôle « Catalogue GOODUS ».
                            </p>
                        }

                        <div class="flex flex-wrap items-end gap-3 mb-3">
                            <div class="flex flex-col gap-1">
                                <label for="filtreEtat" class="text-sm font-medium">État</label>
                                <p-select inputId="filtreEtat" [options]="etatsListe" optionLabel="libelle" optionValue="cle" [ngModel]="filtreEtat()" (ngModelChange)="filtreEtat.set($event)" [style]="{ width: '16rem' }"></p-select>
                            </div>
                            <div class="flex flex-col gap-1">
                                <label for="rechercheListe" class="text-sm font-medium">Agence, crédit ou membre</label>
                                <input pInputText id="rechercheListe" [ngModel]="rechercheListe()" (ngModelChange)="rechercheListe.set($event)" placeholder="419, 487456, nom…" style="width: 16rem" />
                            </div>
                            <span class="text-sm text-gray-500 pb-2">{{ lignesFiltrees().length }} crédit{{ lignesFiltrees().length > 1 ? 's' : '' }} sur {{ li.lignes.length }}</span>
                        </div>

                        <p-table [value]="lignesFiltrees()" styleClass="p-datatable-sm" [paginator]="lignesFiltrees().length > 15" [rows]="15" [rowsPerPageOptions]="taillesDePage">
                            <ng-template pTemplate="header">
                                <tr>
                                    <th>Crédit</th>
                                    <th>Membre</th>
                                    <th>Produit</th>
                                    <th class="text-right">Solde</th>
                                    <th class="text-right">Plan</th>
                                    <th>État</th>
                                    <th>Constat</th>
                                    <th style="width: 15rem"></th>
                                </tr>
                            </ng-template>
                            <ng-template pTemplate="body" let-l>
                                <tr>
                                    <td class="whitespace-nowrap">
                                        <span class="font-semibold">{{ l.credit.codAgencia }}/{{ l.credit.numCredito }}</span>
                                        <div class="text-xs text-gray-500">{{ l.credit.desAgencia }}</div>
                                    </td>
                                    <td>
                                        {{ l.credit.nomCliente || '—' }}
                                        <div class="text-xs text-gray-500">{{ l.credit.codCliente }}</div>
                                    </td>
                                    <td>{{ l.credit.tipCredito ?? '—' }}</td>
                                    <td class="text-right whitespace-nowrap">{{ l.credit.monSaldo | number: '1.0-0' }}</td>
                                    <td class="text-right whitespace-nowrap">
                                        {{ l.credit.nbLignesPlan ?? '—' }} / {{ l.credit.nbEcheancesPrevues ?? '—' }}
                                        @if (l.credit.verdict === 'RECONSTITUABLE') {
                                            <div class="text-xs text-gray-500">+{{ l.credit.lignesAjoutees }} · {{ l.credit.lignesModifiees }} modifiée{{ (l.credit.lignesModifiees || 0) > 1 ? 's' : '' }}</div>
                                        }
                                    </td>
                                    <td><p-tag [severity]="severiteEtat(l.etat)" [value]="libelleEtat(l.etat)"></p-tag></td>
                                    <td class="text-sm">
                                        @if (l.etat === 'ECARTE') {
                                            <div>Écarté par {{ l.credit.ecarteParNom }} le {{ l.credit.ecarteAt | date: 'dd/MM/yyyy' }}</div>
                                            <div class="text-xs text-gray-500">{{ l.credit.ecarteMotif }}</div>
                                        } @else if (l.etat === 'BLOQUE') {
                                            <div class="font-medium">{{ l.credit.bloquant }}</div>
                                            <div class="text-xs text-gray-500">{{ l.credit.constat }}</div>
                                        } @else if (l.etat === 'NON_CONTROLE') {
                                            <span class="text-gray-500">Relevé le {{ l.credit.detecteAt | date: 'dd/MM/yyyy' }}, pas encore contrôlé</span>
                                        } @else if (l.credit.controleAt) {
                                            <span class="text-gray-500">Contrôlé le {{ l.credit.controleAt | date: 'dd/MM/yyyy HH:mm' }}</span>
                                        }
                                    </td>
                                    <td class="text-right whitespace-nowrap">
                                        <button pButton type="button" icon="pi pi-eye" label="Aperçu" class="p-button-text p-button-sm" (click)="voirCredit(l.credit.codAgencia, l.credit.numCredito)"></button>
                                        @if (l.etat === 'ECARTE') {
                                            <button pButton type="button" icon="pi pi-replay" label="Remettre" class="p-button-secondary p-button-outlined p-button-sm" (click)="remettre(l)"></button>
                                        } @else if (l.etat !== 'EN_DEMANDE') {
                                            <button pButton type="button" icon="pi pi-minus-circle" label="Écarter" class="p-button-secondary p-button-outlined p-button-sm" (click)="ouvrirEcart(l)"></button>
                                        }
                                    </td>
                                </tr>
                            </ng-template>
                            <ng-template pTemplate="emptymessage">
                                <tr>
                                    <td colspan="8" class="text-sm text-gray-500">{{ li.lignes.length ? 'Aucun crédit ne répond à ce filtre.' : 'Aucun crédit vivant sans échéancier relevé.' }}</td>
                                </tr>
                            </ng-template>
                        </p-table>
                    } @else if (!erreurListe()) {
                        <p class="text-sm text-gray-500"><i class="pi pi-spin pi-spinner mr-2"></i>Lecture de la liste…</p>
                    }
                </div>

                <div class="card">
                    <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                        <h3 class="text-lg font-bold m-0">Demandes et journal</h3>
                        <div class="flex items-center gap-3 text-sm text-gray-600">
                            @if (dr.ecriture) {
                                <span
                                    >Écritures du jour : <b>{{ dr.ecrituresDuJour ?? 0 }}</b> sur {{ dr.plafondJour }}</span
                                >
                            }
                            <button pButton type="button" icon="pi pi-refresh" class="p-button-text p-button-sm" label="Actualiser" [loading]="journalEnCours()" (click)="recharger()"></button>
                        </div>
                    </div>

                    @if (capacites(); as cap) {
                        <p class="text-sm text-gray-600 mb-3">
                            Compte SAF de digi sur PR.PR_PLAN_PAGOS (production) :
                            @if (cap.modification === undefined) {
                                <span class="text-orange-600">SAF n'a pas répondu, droits inconnus.</span>
                            } @else {
                                modification <b [class.text-red-600]="!cap.modification">{{ cap.modification ? 'oui' : 'non' }}</b> · ajout <b [class.text-red-600]="!cap.ajout">{{ cap.ajout ? 'oui' : 'non' }}</b> · suppression (retour à l'état
                                initial) <b [class.text-red-600]="!cap.suppression">{{ cap.suppression ? 'oui' : 'non' }}</b> · définition de la table lisible
                                <b [class.text-red-600]="!cap.catalogueLisible">{{ cap.catalogueLisible ? 'oui' : 'non' }}</b> · déclencheurs actifs <b [class.text-red-600]="(cap.declencheurs || 0) > 0">{{ cap.declencheurs ?? '?' }}</b> · cascades
                                <b [class.text-red-600]="(cap.cascades || 0) > 0">{{ cap.cascades ?? '?' }}</b> · tables qui la référencent <b>{{ cap.references ?? '?' }}</b
                                >.
                            }
                            Interrupteur côté SAF : <b>{{ cap.actif ? 'allumé' : 'éteint' }}</b
                            >.
                        </p>
                    }

                    @if (erreurJournal(); as e) {
                        <div class="p-3 mb-3 border-round text-sm text-red-700" style="background: var(--p-red-50, #fef2f2)">{{ e }}</div>
                    }

                    <p-table [value]="journal()" styleClass="p-datatable-sm" [paginator]="journal().length > 15" [rows]="15">
                        <ng-template pTemplate="header">
                            <tr>
                                <th>Demandée le</th>
                                <th>Crédit</th>
                                <th>Membre</th>
                                <th class="text-right">Plan</th>
                                <th>Statut</th>
                                <th>Demande</th>
                                <th>Suite</th>
                                <th style="width: 22rem"></th>
                            </tr>
                        </ng-template>
                        <ng-template pTemplate="body" let-d>
                            <tr>
                                <td class="whitespace-nowrap">{{ d.createdAt | date: 'dd/MM/yyyy HH:mm' }}</td>
                                <td class="font-semibold whitespace-nowrap">{{ d.codAgencia }}/{{ d.numCredito }}</td>
                                <td>
                                    {{ d.nomCliente || '—' }}
                                    <div class="text-xs text-gray-500">{{ d.codCliente }}</div>
                                </td>
                                <td class="text-right whitespace-nowrap">
                                    {{ d.lignesAvant }} → {{ d.lignesApres }}
                                    <div class="text-xs text-gray-500">+{{ d.lignesAjoutees }} · {{ d.lignesModifiees }} modifiée{{ d.lignesModifiees > 1 ? 's' : '' }}</div>
                                </td>
                                <td><p-tag [severity]="severite(d.statut)" [value]="libelle(d.statut)"></p-tag></td>
                                <td>
                                    {{ d.demandeParNom }}
                                    <div class="text-xs text-gray-500">{{ d.motif }}</div>
                                </td>
                                <td class="text-sm">
                                    @if (d.valideAt) {
                                        <div>Validée par {{ d.valideParNom }} le {{ d.valideAt | date: 'dd/MM HH:mm' }}</div>
                                    }
                                    @if (d.refuseAt) {
                                        <div>{{ d.statut === 'PERIMEE' ? 'Périmée' : 'Écartée par ' + d.refuseParNom }} le {{ d.refuseAt | date: 'dd/MM HH:mm' }}</div>
                                        <div class="text-xs text-gray-500">{{ d.refusMotif }}</div>
                                    }
                                    @if (d.erreur) {
                                        <div class="text-xs text-red-700">{{ d.erreur }}</div>
                                    }
                                    @if (d.annuleAt) {
                                        <div>Remise à l'état initial par {{ d.annuleParNom }} le {{ d.annuleAt | date: 'dd/MM HH:mm' }}</div>
                                        <div class="text-xs text-gray-500">{{ d.annuleMotif }}</div>
                                    }
                                </td>
                                <td class="text-right whitespace-nowrap">
                                    <button pButton type="button" icon="pi pi-eye" label="Aperçu" class="p-button-text p-button-sm" (click)="voirCredit(d.codAgencia, d.numCredito)"></button>
                                    @if (d.statut === 'DEMANDEE') {
                                        @if (dr.ecriture && d.demandeParUserId !== dr.userId) {
                                            <button pButton type="button" icon="pi pi-check" label="Valider" class="p-button-sm mr-1" (click)="ouvrir('VALIDER', d)"></button>
                                        }
                                        <button
                                            pButton
                                            type="button"
                                            icon="pi pi-times"
                                            [label]="d.demandeParUserId === dr.userId ? 'Retirer' : 'Refuser'"
                                            class="p-button-secondary p-button-outlined p-button-sm"
                                            (click)="ouvrir('REFUSER', d)"
                                        ></button>
                                    }
                                    @if (d.statut === 'RECONSTITUE' && dr.ecriture) {
                                        <button pButton type="button" icon="pi pi-undo" label="Remettre à l'état initial" class="p-button-warning p-button-outlined p-button-sm" (click)="ouvrir('ANNULER', d)"></button>
                                    }
                                </td>
                            </tr>
                        </ng-template>
                        <ng-template pTemplate="emptymessage">
                            <tr>
                                <td colspan="8" class="text-sm text-gray-500">Aucune demande de reconstitution.</td>
                            </tr>
                        </ng-template>
                    </p-table>
                </div>
            }
        }

        <p-dialog [header]="titreAction()" [(visible)]="dialogueVisible" [modal]="true" [style]="{ width: '560px' }">
            @if (action(); as ac) {
                <div class="mb-3 p-3 border-round surface-100 text-sm">
                    <div class="font-semibold">Crédit {{ ac.agence }}/{{ ac.credit }}</div>
                    @if (ac.mode === 'DEMANDER') {
                        <div>
                            {{ ac.lignesAjoutees }} ligne{{ ac.lignesAjoutees > 1 ? 's' : '' }} à ajouter, {{ ac.lignesModifiees }} à modifier. La demande n'écrit rien dans SAF : digi garde le plan actuel et le plan à écrire, puis attend la
                            validation d'une seconde personne.
                        </div>
                    }
                    @if (ac.mode === 'VALIDER') {
                        <div>
                            Demande de {{ ac.demandeParNom }} : {{ ac.lignesAjoutees }} ligne{{ ac.lignesAjoutees > 1 ? 's' : '' }} à ajouter, {{ ac.lignesModifiees }} à modifier. La validation <b>écrit dans la base de production de SAF</b>. SAF est
                            relu avant : si le crédit a changé depuis la demande, rien n'est écrit.
                        </div>
                    }
                    @if (ac.mode === 'REFUSER') {
                        <div>La demande est écartée. Rien n'est écrit dans SAF.</div>
                    }
                    @if (ac.mode === 'ECARTER') {
                        <div>Le crédit reste relevé par digi, mais sort du travail à faire et n'est plus contrôlé. Il peut être remis dans la liste à tout moment. Rien n'est écrit dans SAF.</div>
                    }
                    @if (ac.mode === 'ANNULER') {
                        <div>
                            Le plan revient à ses {{ ac.lignesAvant }} ligne{{ ac.lignesAvant > 1 ? 's' : '' }} d'avant : les lignes ajoutées sont retirées, les lignes modifiées retrouvent leurs valeurs. Refusé si le solde, le plan ou les
                            remboursements ont changé depuis la reconstitution.
                        </div>
                    }
                </div>
                @if (ac.mode !== 'VALIDER') {
                    <label for="motifAction" class="block text-sm font-semibold mb-2">Motif <span class="text-red-500">*</span></label>
                    <textarea pTextarea id="motifAction" [(ngModel)]="motif" rows="3" class="w-full" [autoResize]="true" maxlength="500"></textarea>
                    <small class="text-gray-500">10 caractères au moins.</small>
                }
                @if (ac.mode === 'VALIDER' || ac.mode === 'ANNULER') {
                    <label for="numeroAction" class="block text-sm font-semibold mt-3 mb-2">Retapez le numéro du crédit <span class="text-red-500">*</span></label>
                    <input pInputText id="numeroAction" [(ngModel)]="numero" inputmode="numeric" maxlength="12" autocomplete="off" style="width: 12rem" />
                }
            }
            <ng-template #footer>
                <div class="flex justify-end gap-3">
                    <button pButton type="button" label="Retour" class="p-button-secondary p-button-outlined" [disabled]="actionEnCours()" (click)="dialogueVisible = false"></button>
                    <button
                        pButton
                        type="button"
                        [label]="boutonAction()"
                        [class]="action()?.mode === 'VALIDER' || action()?.mode === 'ANNULER' ? 'p-button-warning' : ''"
                        [loading]="actionEnCours()"
                        [disabled]="!actionPrete()"
                        (click)="confirmer()"
                    ></button>
                </div>
            </ng-template>
        </p-dialog>
    `
})
export class ReconstitutionPlanComponent implements OnInit {
    private readonly service = inject(ReconstitutionPlanService);
    private readonly messageService = inject(MessageService);
    private readonly destroyRef = inject(DestroyRef);

    agence = '';
    credit = '';

    readonly droits = signal<DroitsReconstitution | null>(null);
    readonly a = signal<ApercuReconstitution | null>(null);
    readonly erreur = signal<string | null>(null);
    readonly loading = signal(false);
    readonly exportEnCours = signal(false);
    /** Vrai quand CANT_CUOTAS et la durée du contrat ne donnent pas le même nombre d'échéances. */
    readonly ecartEcheances = signal(false);

    /** Ce qui a été calculé en dernier : l'export porte sur cet aperçu, pas sur une saisie en cours. */
    private calcule: { agence: string; credit: string } | null = null;

    // ---- lot 3 : la liste de travail
    readonly liste = signal<ListeTravail | null>(null);
    readonly erreurListe = signal<string | null>(null);
    readonly lancementEnCours = signal(false);
    readonly filtreEtat = signal<string>('TOUS');
    readonly rechercheListe = signal('');
    /** Tableaux stables : jamais de tableau créé dans un binding du gabarit. */
    readonly taillesDePage = [15, 50, 100];
    readonly etatsListe = [
        { cle: 'TOUS', libelle: 'Tous les crédits' },
        { cle: 'RECONSTITUABLE', libelle: 'Reconstituables' },
        { cle: 'EN_DEMANDE', libelle: 'Demande en attente' },
        { cle: 'BLOQUE', libelle: 'Bloqués' },
        { cle: 'RIEN_A_ECRIRE', libelle: 'Plan déjà complet' },
        { cle: 'NON_CONTROLE', libelle: 'Pas encore contrôlés' },
        { cle: 'RECONSTITUE', libelle: 'Reconstitués' },
        { cle: 'A_VERIFIER', libelle: 'À vérifier dans SAF' },
        { cle: 'ECARTE', libelle: 'Écartés' }
    ];
    readonly lignesFiltrees = computed<LigneListeTravail[]>(() => {
        const lignes = this.liste()?.lignes || [];
        const etat = this.filtreEtat();
        const mots = this.rechercheListe().trim().toLowerCase();
        return lignes.filter((l) => {
            if (etat !== 'TOUS' && l.etat !== etat) {
                return false;
            }
            if (!mots) {
                return true;
            }
            const c = l.credit;
            return `${c.codAgencia}/${c.numCredito} ${c.desAgencia || ''} ${c.nomCliente || ''} ${c.codCliente || ''} ${c.bloquant || ''}`.toLowerCase().includes(mots);
        });
    });
    private suivi: ReturnType<typeof setTimeout> | null = null;

    // ---- lot 2 : demandes, validation, retour
    readonly journal = signal<DemandeReconstitution[]>([]);
    readonly journalEnCours = signal(false);
    readonly erreurJournal = signal<string | null>(null);
    readonly capacites = signal<CapacitesReconstitution | null>(null);
    readonly action = signal<ActionReconstitution | null>(null);
    readonly actionEnCours = signal(false);
    dialogueVisible = false;
    motif = '';
    numero = '';

    ngOnInit(): void {
        this.chargerDroits(true);
        this.destroyRef.onDestroy(() => {
            if (this.suivi !== null) {
                clearTimeout(this.suivi);
            }
        });
    }

    private chargerDroits(premiere: boolean): void {
        this.service
            .droits()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    const droits = ((r.data as any)?.droits as DroitsReconstitution) || { peutVoir: false, ecriture: false };
                    this.droits.set(droits);
                    if (premiere && droits.peutVoir) {
                        this.chargerListe();
                        this.chargerJournal();
                        this.chargerCapacites();
                    }
                },
                error: () => {
                    if (premiere) {
                        this.droits.set({ peutVoir: false, ecriture: false });
                    }
                }
            });
    }

    private chargerJournal(): void {
        this.journalEnCours.set(true);
        this.service
            .journal()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.journalEnCours.set(false);
                    this.journal.set(((r.data as any)?.journal as DemandeReconstitution[]) || []);
                },
                error: (e: HttpErrorResponse) => {
                    this.journalEnCours.set(false);
                    this.erreurJournal.set(e?.error?.message || "Le journal n'a pas pu être lu.");
                }
            });
    }

    private chargerCapacites(): void {
        this.service
            .capacites()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => this.capacites.set(((r.data as any)?.capacites as CapacitesReconstitution) || {}),
                error: () => this.capacites.set({})
            });
    }

    /** Relit le journal, les droits (compteur du jour) et les capacités du compte SAF. */
    recharger(): void {
        this.erreurJournal.set(null);
        this.chargerDroits(false);
        this.chargerListe();
        this.chargerJournal();
        this.chargerCapacites();
    }

    libelle(statut: string): string {
        switch (statut) {
            case 'DEMANDEE':
                return 'En attente de validation';
            case 'REFUSEE':
                return 'Écartée';
            case 'PERIMEE':
                return 'Périmée';
            case 'EN_COURS':
                return 'Écriture en cours';
            case 'RECONSTITUE':
                return 'Reconstitué';
            case 'ECHEC':
                return 'Échec, rien écrit';
            case 'A_VERIFIER':
                return 'À vérifier dans SAF';
            case 'ANNULE':
                return "Remis à l'état initial";
            default:
                return statut;
        }
    }

    severite(statut: string): 'success' | 'info' | 'warn' | 'danger' | 'secondary' {
        switch (statut) {
            case 'RECONSTITUE':
                return 'success';
            case 'DEMANDEE':
            case 'EN_COURS':
                return 'info';
            case 'A_VERIFIER':
            case 'ECHEC':
                return 'danger';
            case 'PERIMEE':
                return 'warn';
            default:
                return 'secondary';
        }
    }

    /** Charge l'aperçu d'un crédit de la liste ou du journal : c'est lui qu'on relit avant de demander ou de valider. */
    voirCredit(agence: string, credit: number): void {
        this.agence = String(agence).trim();
        this.credit = String(credit);
        this.calculer();
        window.scrollTo({ top: 0, behavior: 'smooth' });
    }

    // ---- lot 3 : la liste de travail

    private chargerListe(): void {
        this.service
            .liste()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    const liste = ((r.data as any)?.liste as ListeTravail) || null;
                    this.liste.set(liste);
                    this.erreurListe.set(null);
                    // Tant que le contrôle tourne, la liste se relit seule
                    if (liste?.controle?.enCours) {
                        this.suivreLeControle();
                    }
                },
                error: (e: HttpErrorResponse) => this.erreurListe.set(e?.error?.message || "La liste de travail n'a pas pu être lue.")
            });
    }

    private suivreLeControle(): void {
        if (this.suivi !== null) {
            return;
        }
        this.suivi = setTimeout(() => {
            this.suivi = null;
            this.chargerListe();
        }, 3000);
    }

    controlerListe(): void {
        if (this.lancementEnCours()) {
            return;
        }
        this.lancementEnCours.set(true);
        this.service
            .controlerListe()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: () => {
                    this.lancementEnCours.set(false);
                    this.chargerListe();
                },
                error: (e: HttpErrorResponse) => {
                    this.lancementEnCours.set(false);
                    this.erreurListe.set(e?.error?.message || "Le contrôle n'a pas pu être lancé.");
                    this.chargerListe();
                }
            });
    }

    basculerEtat(etat: string): void {
        this.filtreEtat.set(this.filtreEtat() === etat ? 'TOUS' : etat);
    }

    libelleEtat(etat: string): string {
        switch (etat) {
            case 'RECONSTITUABLE':
                return 'Reconstituable';
            case 'EN_DEMANDE':
                return 'Demande en attente';
            case 'RECONSTITUE':
                return 'Reconstitué';
            case 'A_VERIFIER':
                return 'À vérifier dans SAF';
            case 'BLOQUE':
                return 'Bloqué';
            case 'RIEN_A_ECRIRE':
                return 'Plan déjà complet';
            case 'NON_CONTROLE':
                return 'Pas encore contrôlé';
            case 'ECARTE':
                return 'Écarté';
            default:
                return etat;
        }
    }

    severiteEtat(etat: string): 'success' | 'info' | 'warn' | 'danger' | 'secondary' {
        switch (etat) {
            case 'RECONSTITUABLE':
            case 'RECONSTITUE':
                return 'success';
            case 'EN_DEMANDE':
                return 'info';
            case 'BLOQUE':
                return 'warn';
            case 'A_VERIFIER':
                return 'danger';
            default:
                return 'secondary';
        }
    }

    ouvrirEcart(l: LigneListeTravail): void {
        this.action.set({ mode: 'ECARTER', id: null, agence: l.credit.codAgencia, credit: l.credit.numCredito, lignesAjoutees: 0, lignesModifiees: 0, lignesAvant: 0, demandeParNom: null });
        this.motif = '';
        this.numero = '';
        this.dialogueVisible = true;
    }

    remettre(l: LigneListeTravail): void {
        this.service
            .remettre(l.credit.codAgencia, l.credit.numCredito)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: () => this.chargerListe(),
                error: (e: HttpErrorResponse) => {
                    this.erreurListe.set(e?.error?.message || "Le crédit n'a pas pu être remis dans la liste.");
                    this.chargerListe();
                }
            });
    }

    ouvrir(mode: Exclude<ModeAction, 'ECARTER'>, d: DemandeReconstitution | null): void {
        const x = this.a();
        if (mode === 'DEMANDER') {
            if (!x || !this.calcule) {
                return;
            }
            this.action.set({ mode, id: null, agence: x.credit.codAgencia, credit: x.credit.numCredito, lignesAjoutees: x.lignesAjoutees, lignesModifiees: x.lignesModifiees, lignesAvant: x.planActuel.length, demandeParNom: null });
        } else if (d) {
            this.action.set({ mode, id: d.id, agence: d.codAgencia, credit: d.numCredito, lignesAjoutees: d.lignesAjoutees, lignesModifiees: d.lignesModifiees, lignesAvant: d.lignesAvant, demandeParNom: d.demandeParNom });
        } else {
            return;
        }
        this.motif = '';
        this.numero = '';
        this.dialogueVisible = true;
    }

    titreAction(): string {
        switch (this.action()?.mode) {
            case 'DEMANDER':
                return 'Demander la reconstitution';
            case 'VALIDER':
                return 'Valider et écrire dans SAF';
            case 'REFUSER':
                return 'Écarter la demande';
            case 'ANNULER':
                return 'Remettre le plan à son état initial';
            case 'ECARTER':
                return 'Écarter le crédit de la liste de travail';
            default:
                return '';
        }
    }

    boutonAction(): string {
        switch (this.action()?.mode) {
            case 'DEMANDER':
                return 'Enregistrer la demande';
            case 'VALIDER':
                return 'Valider et écrire dans SAF';
            case 'REFUSER':
                return 'Écarter la demande';
            case 'ANNULER':
                return "Remettre à l'état initial";
            default:
                return '';
        }
    }

    /** Le motif (10 caractères) et, pour écrire, le numéro retapé à l'identique. */
    actionPrete(): boolean {
        const ac = this.action();
        if (!ac || this.actionEnCours()) {
            return false;
        }
        const motifOk = ac.mode === 'VALIDER' || this.motif.trim().length >= 10;
        const numeroOk = (ac.mode !== 'VALIDER' && ac.mode !== 'ANNULER') || this.numero.trim() === String(ac.credit);
        return motifOk && numeroOk;
    }

    confirmer(): void {
        const ac = this.action();
        if (!ac || !this.actionPrete()) {
            return;
        }
        const motif = this.motif.trim();
        const numero = Number(this.numero.trim());
        const appel =
            ac.mode === 'DEMANDER'
                ? this.service.demander(String(ac.agence).trim(), ac.credit, motif)
                : ac.mode === 'VALIDER'
                  ? this.service.valider(ac.id as number, numero)
                  : ac.mode === 'REFUSER'
                    ? this.service.refuser(ac.id as number, motif)
                    : ac.mode === 'ECARTER'
                      ? this.service.ecarter(String(ac.agence).trim(), ac.credit, motif)
                      : this.service.annuler(ac.id as number, motif, numero);
        this.actionEnCours.set(true);
        this.erreurJournal.set(null);
        appel.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
            next: (r: IResponse) => {
                this.actionEnCours.set(false);
                this.dialogueVisible = false;
                this.messageService.add({ severity: 'success', summary: `Crédit ${ac.agence}/${ac.credit}`, detail: r.message || 'Fait', life: 8000 });
                this.apresAction(ac);
            },
            error: (e: HttpErrorResponse) => {
                this.actionEnCours.set(false);
                this.dialogueVisible = false;
                // Le message du serveur dit ce qui a été fait ou non dans SAF : il reste affiché, pas seulement en notification
                this.erreurJournal.set(`Crédit ${ac.agence}/${ac.credit} : ` + (e?.error?.message || "l'opération n'a pas abouti. Vérifiez le journal avant de recommencer."));
                this.apresAction(ac);
            }
        });
    }

    /** Après une action, réussie ou non : le journal fait foi, et l'aperçu du crédit affiché est relu. */
    private apresAction(ac: ActionReconstitution): void {
        this.chargerListe();
        if (ac.mode === 'ECARTER') {
            return;
        }
        this.chargerDroits(false);
        this.chargerJournal();
        const c = this.calcule;
        if ((ac.mode === 'VALIDER' || ac.mode === 'ANNULER') && c && c.agence === String(ac.agence).trim() && c.credit === String(ac.credit)) {
            this.agence = c.agence;
            this.credit = c.credit;
            this.calculer();
        }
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
        this.loading.set(true);
        this.erreur.set(null);
        this.service
            .apercu(agence, credit)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.loading.set(false);
                    const apercu = ((r.data as any)?.apercu as ApercuReconstitution) || null;
                    this.a.set(apercu);
                    this.calcule = apercu ? { agence, credit } : null;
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
            .exporter(c.agence, c.credit)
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
