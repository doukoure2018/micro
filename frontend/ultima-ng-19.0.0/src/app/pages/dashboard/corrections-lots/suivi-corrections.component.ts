import { IResponse } from '@/interface/response';
import { UserService } from '@/service/user.service';
import { CommonModule, registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';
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

registerLocaleData(localeFr);

/** Les cinq états d'une fiche, dans l'ordre de la barre : du pas commencé au terminé. */
const PARTS = [
    { cle: 'aCorriger', libelle: 'Pas commencées', couleur: '#c9ced6', min: 0 },
    { cle: 'aValider', libelle: 'Saisies, à valider', couleur: '#f59e0b', min: 12 },
    { cle: 'rejetees', libelle: 'Rejetées', couleur: '#d92d20', min: 8 },
    { cle: 'validees', libelle: 'Validées dans SAF', couleur: '#16a34a', min: 10 },
    { cle: 'ecartees', libelle: 'Écartées', couleur: '#6b7280', min: 6 }
];

/** Le verdict d'une ligne (calculé par le serveur sur le rythme) : libellé, couleur, et rang du plus en retard au plus avancé. */
const VERDICTS: { [k: string]: { libelle: string; severite: 'success' | 'info' | 'warn' | 'danger' | 'secondary'; rang: number } } = {
    DELAI_DEPASSE: { libelle: 'Délai dépassé', severite: 'danger', rang: 0 },
    PAS_DEMARRE: { libelle: 'Pas démarré', severite: 'danger', rang: 1 },
    TRES_EN_RETARD: { libelle: 'Très en retard', severite: 'danger', rang: 2 },
    EN_RETARD: { libelle: 'En retard', severite: 'warn', rang: 3 },
    IMPORTE_AUJOURDHUI: { libelle: "Importé aujourd'hui", severite: 'info', rang: 4 },
    DANS_LES_TEMPS: { libelle: 'Dans les temps', severite: 'success', rang: 5 },
    PAS_D_IMPORT: { libelle: "Pas d'import", severite: 'secondary', rang: 6 },
    TERMINE: { libelle: 'Terminé', severite: 'success', rang: 7 }
};

const nombre = (n: number, decimales = 0) => new Intl.NumberFormat('fr-FR', { maximumFractionDigits: decimales }).format(n || 0);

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
                    <label class="flex items-center gap-2 text-sm"><p-toggleswitch [(ngModel)]="tous" (onChange)="charger()"></p-toggleswitch>Inclure aussi les lots terminés depuis plus de {{ suivi()?.parametres?.joursSansImport ?? 30 }} jours</label>
                    <button pButton type="button" icon="pi pi-file-excel" label="Exporter" class="p-button-outlined p-button-success" [loading]="exportEnCours()" (click)="exporter()"></button>
                    @if (peutRegler()) {
                    <button pButton type="button" icon="pi pi-sliders-h" label="Paliers" class="p-button-outlined" (click)="ouvrirParametres()"></button>
                    <button pButton type="button" icon="pi pi-verified" label="Contrôle SAF" class="p-button-outlined" [loading]="controleEnCours() && !controleVisible" (click)="simulerControleSaf()"
                        pTooltip="Vérifie dans SAF les fiches encore à corriger : celles qui sont conformes peuvent être clôturées."></button>
                    <button pButton type="button" icon="pi pi-star" label="Score des DA" class="p-button-outlined" [loading]="scoreEnCours()" (click)="recalculerScoreDa()"
                        pTooltip="Relance la photo SAF du stock d'anomalies (si elle manque aujourd'hui) et le calcul du score des directeurs d'agence."></button>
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
            <!-- Le verdict du niveau affiché, en une phrase : c'est ce qu'on lit en premier -->
            @if (vue(); as v) {
            <div class="flex flex-wrap items-center gap-4 p-4 rounded-xl border mb-4" [ngClass]="v.bandeau.classe">
                <i class="pi text-3xl" [ngClass]="v.bandeau.icone"></i>
                <div class="flex-1" style="min-width: 260px">
                    <div class="text-xs font-semibold uppercase tracking-wide">{{ v.bandeau.titre }}</div>
                    <div class="text-xl font-bold leading-snug">{{ v.bandeau.phrase }}</div>
                    @if (v.bandeau.detail) {<div class="text-sm mt-1 text-gray-700">{{ v.bandeau.detail }}</div>}
                </div>
            </div>

            <div class="grid grid-cols-1 xl:grid-cols-3 gap-4 mb-4">
                <!-- Où en sont les fiches : une seule barre -->
                <div class="xl:col-span-2 p-4 rounded-xl border">
                    <div class="font-semibold">Où en sont les {{ s.total.importees | number: '1.0-0' : 'fr' }} fiches importées</div>
                    <div class="flex h-8 rounded-lg overflow-hidden mt-3" style="gap: 2px">
                        @for (part of v.parts; track part.cle) {
                        <div [style.flex]="part.n + ' 1 0'" [style.min-width.px]="part.min" [style.background]="part.couleur" [pTooltip]="part.libelle + ' : ' + part.n"></div>
                        }
                    </div>
                    <div class="grid grid-cols-2 md:grid-cols-5 gap-3 mt-4">
                        @for (part of v.legende; track part.cle) {
                        <div>
                            <div class="flex items-center gap-2 text-sm text-gray-600"><span class="inline-block rounded-sm" style="width: 10px; height: 10px" [style.background]="part.couleur"></span>{{ part.libelle }}</div>
                            <div class="text-2xl font-bold" [class.text-green-700]="part.cle === 'validees'">{{ part.n | number: '1.0-0' : 'fr' }}</div>
                            <div class="text-xs text-gray-500">{{ part.pct }}</div>
                        </div>
                        }
                    </div>
                </div>

                <!-- Le rythme réel face au rythme nécessaire -->
                <div class="p-4 rounded-xl border">
                    <div class="font-semibold">Rythme : validations par jour</div>
                    @if (v.rythme; as ry) {
                    <div class="mt-4">
                        <div class="flex justify-between text-sm text-gray-600"><span>Nécessaire pour finir en {{ s.parametres.joursRetard }} jours</span><b class="text-gray-900">{{ ry.necessaireTexte }}</b></div>
                        <div class="h-3 rounded-full bg-gray-800 mt-1"></div>
                    </div>
                    <div class="mt-4">
                        <div class="flex justify-between text-sm text-gray-600"><span>Réalisé ces derniers jours</span><b [ngClass]="ry.couleurTexte">{{ s.total.rythme | number: '1.0-1' : 'fr' }}</b></div>
                        <div class="h-3 rounded-full bg-gray-200 mt-1"><div class="h-3 rounded-full" [ngClass]="ry.couleurBarre" [style.width.%]="ry.pct" style="min-width: 6px"></div></div>
                    </div>
                    <div class="text-sm text-gray-700 mt-4">{{ ry.phrase }}</div>
                    } @else {
                    <div class="text-sm text-gray-600 mt-4">Aucun lot en cours dans ce périmètre.</div>
                    }
                    <div class="flex justify-between text-sm text-gray-600 mt-4 pt-3 border-t"><span>Lot ouvert le plus ancien</span><b class="text-gray-900">{{ s.total.jours != null ? 'J+' + s.total.jours : '—' }}</b></div>
                    <div class="flex justify-between text-sm text-gray-600 mt-1"><span>Fin prévue à ce rythme</span><b class="text-gray-900">{{ finPrevue(s.total) }}</b></div>
                </div>
            </div>
            }

            <!-- 1. L'avancement, ligne par ligne -->
            <h3 class="text-base font-semibold">{{ titreNiveau() }}</h3>
            <p-table [value]="s.lignes" styleClass="p-datatable-sm mb-4" [rowHover]="true" sortMode="single" sortField="_rang" [sortOrder]="1">
                <ng-template pTemplate="header">
                    <tr>
                        <th pSortableColumn="libelle">{{ enteteNiveau() }} <p-sortIcon field="libelle"></p-sortIcon></th>
                        <th style="min-width: 180px">Avancement des fiches</th>
                        <th class="text-right" pTooltip="Fiches qu'aucun agent n'a encore saisies">Pas commencées</th>
                        <th class="text-right" pTooltip="Correction saisie, pas encore validée dans SAF">À valider</th>
                        <th class="text-right">Rejetées</th>
                        <th class="text-right">Validées SAF</th>
                        <th class="text-right" pSortableColumn="restantes">Restantes <p-sortIcon field="restantes"></p-sortIcon></th>
                        <th pTooltip="Validations par jour : ce qui se fait, face à ce qu'il faut pour finir dans le délai">Rythme réel / nécessaire</th>
                        <th>Fin prévue</th>
                        <th pSortableColumn="_rang">Verdict <p-sortIcon field="_rang"></p-sortIcon></th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-l>
                    <tr class="cursor-pointer" (click)="descendre(l)">
                        <td>
                            <b class="text-blue-700">{{ l.libelle || '(non rattaché)' }}</b>
                            @if (s.niveau === 'PS') {<span class="text-gray-500"> ({{ l.cle }})</span>}
                            <div class="text-xs text-gray-600">{{ sousTitre(l) }}@if (l.importePar) { · DA : {{ l.importePar }}}</div>
                        </td>
                        <td>
                            <div class="flex h-4 rounded overflow-hidden" style="gap: 1px">
                                @for (part of l._parts; track part.cle) {
                                <div [style.flex]="part.n + ' 1 0'" [style.min-width.px]="part.min / 2" [style.background]="part.couleur" [pTooltip]="part.libelle + ' : ' + part.n"></div>
                                }
                            </div>
                        </td>
                        <td class="text-right">{{ l.aCorriger }}</td>
                        <td class="text-right">{{ l.aValider }}</td>
                        <td class="text-right" [class.text-red-600]="l.rejetees > 0">{{ l.rejetees }}</td>
                        <td class="text-right text-green-700">{{ l.validees }}</td>
                        <td class="text-right font-semibold">{{ l.restantes }}</td>
                        <td class="whitespace-nowrap"><b [ngClass]="l._couleurRythme">{{ l.rythme | number: '1.0-1' : 'fr' }}</b> / {{ l._necessaire }}</td>
                        <td>{{ finPrevue(l) }}</td>
                        <td><p-tag [value]="l._verdict" [severity]="l._severite"></p-tag></td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr><td colspan="10" class="text-center text-gray-500 py-4">{{ s.niveau === 'PS' ? 'Aucun lot ' + (tous ? '' : 'récent ') + 'dans cette agence.' : 'Aucune ligne dans ce périmètre.' }}</td></tr>
                </ng-template>
            </p-table>

            <!-- 2. Ce qui bouge chaque jour, et où agir en premier -->
            @if (vue(); as v) {
            <div class="grid grid-cols-1 xl:grid-cols-2 gap-4 mb-4">
                <div class="p-4 rounded-xl border">
                    <div class="font-semibold">Activité de chaque jour</div>
                    <p class="text-sm text-gray-600 mt-0 mb-2">Corrections saisies et fiches validées dans SAF, jour par jour. La ligne pointillée est le rythme nécessaire.</p>
                    @if (v.activite) {
                    <div style="height: 230px"><p-chart type="bar" [data]="v.activite" [options]="optionsActivite" height="230px"></p-chart></div>
                    } @else {
                    <div class="text-sm text-gray-500 py-6 text-center">Aucune saisie ni validation sur les quatorze derniers jours.</div>
                    }
                </div>
                <div class="p-4 rounded-xl border">
                    <div class="font-semibold">Où agir en premier</div>
                    @if (v.actions.length) {
                    <div class="flex flex-col gap-3 mt-3">
                        @for (a of v.actions; track $index) {
                        <div class="flex gap-3 items-start">
                            <span class="flex items-center justify-center rounded-full font-bold text-sm" style="flex: none; width: 26px; height: 26px" [ngClass]="a.classe">{{ $index + 1 }}</span>
                            <div class="text-sm"><b>{{ a.titre }}</b>{{ a.suite }}</div>
                        </div>
                        }
                    </div>
                    } @else {
                    <div class="text-sm text-gray-500 py-6 text-center">Rien à signaler dans ce périmètre.</div>
                    }
                </div>
            </div>
            }

            <!-- 3. L'évolution : restantes face à la trajectoire attendue (quand les lots ont assez d'âge pour la lire) -->
            @if (s.total.jours > 14 && courbe(); as c) {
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

            <!-- 4. Les directeurs d'agence : en fiches rapportées au stock SAF, jamais en lots -->
            <h3 class="text-base font-semibold mt-4">Directeurs d'agence <span class="font-normal text-gray-600">— score sur 100 en fiches rapportées au stock d'anomalies de l'agence (SAF), jamais en lots · {{ s.scoreDa?.jour ? 'calcul du ' + date(s.scoreDa.jour) : 'aucun calcul encore' }}, période de {{ s.parametres.scorePeriodeJours }} jours</span></h3>
            @if (!s.scoreDa?.lignes?.length) {
            <div class="p-4 rounded-xl border bg-gray-50 text-sm text-gray-700 mb-4">
                <p class="m-0"><i class="pi pi-info-circle mr-2"></i>Le score n'est pas encore calculé. Il se calcule chaque nuit à 04h20 GMT après la photo du stock d'anomalies de chaque point de service dans SAF.</p>
                @if (peutRegler()) {
                <p class="mt-2 mb-0">Pour ne pas attendre : <button pButton type="button" icon="pi pi-star" label="Lancer la photo SAF et le calcul" class="p-button-sm" [loading]="scoreEnCours()" (click)="recalculerScoreDa()"></button> <span class="text-gray-600">(185 points de service, 10 à 20 minutes ; actualisez ensuite la page).</span></p>
                }
            </div>
            } @else {
            <p-table [value]="s.scoreDa.lignes" styleClass="p-datatable-sm mb-4" [rowHover]="true" sortMode="single" sortField="_scoreTri" [sortOrder]="1">
                <ng-template pTemplate="header">
                    <tr>
                        <th pSortableColumn="agence">Agence · DA <p-sortIcon field="agence"></p-sortIcon></th>
                        <th class="text-right" pTooltip="Personnes physiques en anomalie dans SAF au début de la période, puis à la dernière photo">Stock SAF</th>
                        <th style="min-width: 150px" pTooltip="Fiches importées sur la période, rapportées au stock de référence">Importées / stock</th>
                        <th style="min-width: 150px" pTooltip="Fiches validées dans SAF sur la période, rapportées au stock de référence">Validées / stock</th>
                        <th class="text-right" pTooltip="Moyenne des délais import → validée dans SAF, chaque fiche comptant une fois">Délai (j)</th>
                        <th class="text-right" pTooltip="Fiches saisies par les agents que le DA n'a pas encore validées, et l'attente la plus longue">À valider par le DA</th>
                        <th pTooltip="Information seule : nombre de lots et taille médiane. Le signal s'allume quand les lots sont petits face au stock">Lots</th>
                        <th pSortableColumn="_scoreTri" pTooltip="Au survol : les cinq composantes">Score <p-sortIcon field="_scoreTri"></p-sortIcon></th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-d>
                    <tr>
                        <td><b class="text-blue-700">{{ d.agence }}</b> <span class="text-gray-500 text-sm">({{ d.delegation }})</span><div class="text-xs text-gray-600">{{ d.daNom || 'DA non identifié' }}</div></td>
                        <td class="text-right">{{ d.stockReference ?? '—' }}@if (d.stockActuel != null && d.stockActuel !== d.stockReference) {<span class="text-gray-500"> → {{ d.stockActuel }}</span>}</td>
                        <td>
                            <div class="flex items-center gap-2"><div class="flex-1 h-3 rounded bg-gray-200 overflow-hidden"><div class="h-3 bg-orange-400" [style.width.%]="pct(d.couverturePct)"></div></div><span class="text-sm whitespace-nowrap">{{ d.importees }}{{ d.couverturePct != null ? ' · ' + nombre(d.couverturePct, 1) + ' %' : '' }}</span></div>
                        </td>
                        <td>
                            <div class="flex items-center gap-2"><div class="flex-1 h-3 rounded bg-gray-200 overflow-hidden"><div class="h-3 bg-green-600" [style.width.%]="pct(d.assainissementPct)"></div></div><span class="text-sm whitespace-nowrap">{{ d.validees }}{{ d.assainissementPct != null ? ' · ' + nombre(d.assainissementPct, 1) + ' %' : '' }}</span></div>
                        </td>
                        <td class="text-right" [class.text-red-600]="d.delaiPondere > 15">{{ d.delaiPondere != null ? nombre(d.delaiPondere, 1) : '—' }}</td>
                        <td class="text-right" [class.text-red-600]="d.aValiderAnciennes > 0">{{ d.aValider }}@if (d.aValiderAgeMax > 0) {<span class="text-xs text-gray-600"> (jusqu'à {{ d.aValiderAgeMax }} j)</span>}</td>
                        <td class="whitespace-nowrap">{{ d.lots }}{{ d.tailleMediane != null ? ' · méd. ' + nombre(d.tailleMediane, 0) : '' }}@if (d.signalPetitsLots) { <p-tag value="petits lots" severity="warn" pTooltip="Taille médiane des lots inférieure au seuil face au stock : importer plus large."></p-tag>}</td>
                        <td class="whitespace-nowrap" [pTooltip]="composantes(d)" tooltipPosition="left">
                            @if (d.score != null) {<b class="text-lg">{{ nombre(d.score, 0) }}</b> <p-tag [value]="d.classe" [severity]="severiteClasse(d.classe)"></p-tag>}
                            @else {<p-tag value="N" severity="secondary"></p-tag> <span class="text-xs text-gray-600">{{ d.motifNonNote }}</span>}
                        </td>
                    </tr>
                </ng-template>
            </p-table>
            }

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
                <ng-template pTemplate="header"><tr><th>Agent</th><th class="text-right">Corrections saisies</th><th class="text-right">Validations</th><th class="text-right">Validations en 7 j</th><th class="text-right" pTooltip="Fiches dont il a retouché la saisie d'un autre agent avant de valider">Retouches</th></tr></ng-template>
                <ng-template pTemplate="body" let-a>
                    <tr><td>{{ a.nom }}</td><td class="text-right">{{ a.saisies }}</td><td class="text-right">{{ a.validations }}</td><td class="text-right" [class.text-red-600]="a.validations7j === 0">{{ a.validations7j }}</td><td class="text-right" [class.text-blue-700]="a.retouches > 0">{{ a.retouches || 0 }}</td></tr>
                </ng-template>
                <ng-template pTemplate="emptymessage"><tr><td colspan="5" class="text-center text-gray-500 py-3">Aucun agent actif sur ce point de service.</td></tr></ng-template>
            </p-table>
            <h4>Fiches des lots ouverts</h4>
            <p-table [value]="psFiches()" styleClass="p-datatable-sm" [paginator]="true" [rows]="15">
                <ng-template pTemplate="header"><tr><th>N° membre</th><th>Membre</th><th>À corriger</th><th>Importée le</th><th>Depuis</th><th>État</th><th>Saisie par</th></tr></ng-template>
                <ng-template pTemplate="body" let-f>
                    <tr>
                        <td class="font-mono">{{ f.codCliente }}</td><td>{{ f.nomMembre }}</td><td>{{ f.observation }} @if (f.reprise) {<span class="ml-1 px-2 py-0.5 rounded bg-orange-100 text-orange-800 text-xs font-semibold whitespace-nowrap" [title]="'Déjà corrigé et validé le ' + date(f.corrigeAvantLe) + ' : le fichier le montre encore en anomalie'">Reprise</span>}</td><td>{{ date(f.dateImport) }}</td><td>J+{{ f.jours }}</td>
                        <td><p-tag [value]="libelleFiche(f.etat)" [severity]="severiteFiche(f.etat)"></p-tag>@if (f.etat === 'ECARTEE') {<div class="text-xs text-gray-600 mt-1">{{ f.motifEcartLibelle }}</div>}@if (f.retouchee) {<div class="text-xs text-blue-700 mt-1" [title]="'Champs retouchés : ' + (f.retoucheeChamps || '')">après retouche par {{ f.retoucheePar || 'le valideur' }}</div>}</td>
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

        <p-dialog header="Paliers de suivi et score des DA" [(visible)]="parametresVisible" [modal]="true" [style]="{ width: '40rem' }" [maximizable]="true">
            <div class="grid grid-cols-2 gap-3 items-center">
                <label>À surveiller à partir de J+</label><p-inputNumber [(ngModel)]="reglage.joursSurveiller" [min]="1" [max]="365"></p-inputNumber>
                <label>… si moins de (% terminé)</label><p-inputNumber [(ngModel)]="reglage.pctSurveiller" [min]="1" [max]="100"></p-inputNumber>
                <label>En retard à partir de J+</label><p-inputNumber [(ngModel)]="reglage.joursRetard" [min]="1" [max]="365"></p-inputNumber>
                <label>Critique à partir de J+</label><p-inputNumber [(ngModel)]="reglage.joursCritique" [min]="1" [max]="730"></p-inputNumber>
                <label>Fiches au plus par lot</label><p-inputNumber [(ngModel)]="reglage.plafondLot" [min]="1" [max]="20000"></p-inputNumber>
                <label>Agence « sans import » après (jours)</label><p-inputNumber [(ngModel)]="reglage.joursSansImport" [min]="1" [max]="365"></p-inputNumber>
            </div>
            <h4 class="mt-4 mb-2">Score des directeurs d'agence</h4>
            <div class="grid grid-cols-2 gap-3 items-center">
                <label>Période glissante (jours)</label><p-inputNumber [(ngModel)]="reglage.scorePeriodeJours" [min]="1" [max]="730"></p-inputNumber>
                <label>Points : assainissement (validées / stock)</label><p-inputNumber [(ngModel)]="reglage.scorePoidsAssainissement" [min]="0" [max]="100"></p-inputNumber>
                <label>Points : couverture (importées / stock)</label><p-inputNumber [(ngModel)]="reglage.scorePoidsCouverture" [min]="0" [max]="100"></p-inputNumber>
                <label>Points : délai</label><p-inputNumber [(ngModel)]="reglage.scorePoidsDelai" [min]="0" [max]="100"></p-inputNumber>
                <label>Points : réactivité du DA</label><p-inputNumber [(ngModel)]="reglage.scorePoidsReactivite" [min]="0" [max]="100"></p-inputNumber>
                <label>Points : qualité d'import</label><p-inputNumber [(ngModel)]="reglage.scorePoidsQualite" [min]="0" [max]="100"></p-inputNumber>
                <label>Délai : plein jusqu'à (jours)</label><p-inputNumber [(ngModel)]="reglage.scoreDelaiPleinJours" [min]="0" [max]="730"></p-inputNumber>
                <label>Délai : nul à partir de (jours)</label><p-inputNumber [(ngModel)]="reglage.scoreDelaiNulJours" [min]="1" [max]="730"></p-inputNumber>
                <label>Qualité : pleine jusqu'à (% refusées)</label><p-inputNumber [(ngModel)]="reglage.scoreQualitePleinePct" [min]="0" [max]="100"></p-inputNumber>
                <label>Qualité : nulle à partir de (% refusées)</label><p-inputNumber [(ngModel)]="reglage.scoreQualiteNullePct" [min]="1" [max]="100"></p-inputNumber>
                <label>Réactivité : saisie « en attente » après (jours)</label><p-inputNumber [(ngModel)]="reglage.scoreReactiviteJours" [min]="0" [max]="365"></p-inputNumber>
                <label>Non noté sous (anomalies au stock)</label><p-inputNumber [(ngModel)]="reglage.scoreStockMin" [min]="0" [max]="100000"></p-inputNumber>
                <label>Signal petits lots : médiane sous (% du stock)</label><p-inputNumber [(ngModel)]="reglage.scorePetitsLotsPct" [min]="0" [max]="100"></p-inputNumber>
                <label>… et plus de (fiches restant à importer)</label><p-inputNumber [(ngModel)]="reglage.scorePetitsLotsReste" [min]="0" [max]="100000"></p-inputNumber>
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
    /** Ce que l'écran montre d'un coup d'œil, calculé une fois à la réception (jamais dans le gabarit). */
    vue = signal<any | null>(null);

    readonly optionsActivite = {
        maintainAspectRatio: false,
        plugins: { legend: { position: 'bottom' } },
        scales: { y: { beginAtZero: true, ticks: { precision: 0 } }, x: { grid: { display: false } } }
    };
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

    /** Recalcul du score des DA (DSIG). */
    scoreEnCours = signal(false);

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

    readonly nombre = nombre;

    pct(v: any): number {
        return v == null ? 0 : Math.max(0, Math.min(100, Number(v)));
    }

    severiteClasse(c: string): 'success' | 'info' | 'warn' | 'danger' | 'secondary' {
        return c === 'A' ? 'success' : c === 'B' ? 'info' : c === 'C' ? 'warn' : c === 'D' ? 'danger' : 'secondary';
    }

    /** Les cinq composantes du score, pour l'infobulle. */
    composantes(d: any): string {
        if (d.score == null) return d.motifNonNote || 'Non noté';
        return `Assainissement ${nombre(d.ptsAssainissement, 1)} · couverture ${nombre(d.ptsCouverture, 1)} · délai ${nombre(d.ptsDelai, 1)} · réactivité ${nombre(d.ptsReactivite, 1)} · qualité ${nombre(d.ptsQualite, 1)}`;
    }

    recalculerScoreDa(): void {
        this.scoreEnCours.set(true);
        this.userService
            .recalculerScoreDaCorrections$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.scoreEnCours.set(false);
                    const bilan = (r.data as any)?.bilan;
                    this.messageService.add({ severity: 'info', summary: 'Score des DA', detail: bilan?.resume || r.message || '', life: 10000 });
                    if (!bilan?.lance) this.charger();
                },
                error: (e) => {
                    this.scoreEnCours.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Recalcul refusé', detail: typeof e === 'string' ? e : e?.message || '', life: 8000 });
                }
            });
    }

    /** « Terminé », la date prévue, ou l'aveu qu'aucune date ne peut être annoncée. */
    finPrevue(l: any): string {
        if (!l) return '';
        if (l.verdict === 'PAS_D_IMPORT') return '—';
        if (l.etat === 'TERMINE' || l.restantes === 0) return 'Terminé';
        return l.finPrevue ? dateFr(l.finPrevue) : 'Rien validé en 7 j';
    }

    /** Sous le nom d'une ligne : ses fiches et l'âge du lot, ou la date de fin, ou l'absence d'import. */
    sousTitre(l: any): string {
        if (l.verdict === 'PAS_D_IMPORT') {
            return l.dernierImport ? `Aucun lot récent · dernier import le ${dateFr(l.dernierImport)}` : 'Aucun import';
        }
        const fiches = `${nombre(l.importees)} fiches`;
        if (l.jours != null) return `${fiches} · J+${l.jours}`;
        if (l.verdict === 'TERMINE' && l.dernierLotFin) return `${fiches} · terminé le ${dateFr(l.dernierLotFin)}`;
        return fiches;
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
                    this.construireVue(s);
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

    /** Parts de la barre d'une ligne : seuls les états non vides, dans l'ordre. */
    private parts(l: any): any[] {
        return PARTS.filter((p) => (l[p.cle] || 0) > 0).map((p) => ({ ...p, n: l[p.cle] }));
    }

    /** Tout ce que le haut de l'écran affiche : verdict, répartition, rythme, activité, priorités. */
    private construireVue(s: any): void {
        const t = s.total || {};
        const delai = s.parametres?.joursRetard ?? 30;
        const lieu = s.niveau === 'PS' ? "L'agence" : s.niveau === 'AGENCE' ? 'La délégation' : 'Le réseau';
        for (const d of s.scoreDa?.lignes || []) {
            d._scoreTri = d.score == null ? 1e6 : Number(d.score);
        }
        for (const l of s.lignes || []) {
            const v = VERDICTS[l.verdict] || VERDICTS['TERMINE'];
            l._parts = this.parts(l);
            l._verdict = v.libelle;
            l._severite = v.severite;
            l._rang = v.rang * 1e7 - (l.restantes || 0);
            l._necessaire = l.rythmeNecessaire == null ? 'délai dépassé' : nombre(l.rythmeNecessaire, 1) + ' par jour';
            l._couleurRythme = v.severite === 'danger' ? 'text-red-700' : v.severite === 'warn' ? 'text-orange-700' : 'text-gray-900';
        }

        const importees = t.importees || 0;
        const legende = PARTS.map((p) => ({ ...p, n: t[p.cle] || 0, pct: importees ? nombre((100 * (t[p.cle] || 0)) / importees, 1) + ' %' : '' }));

        // Le bandeau : une phrase, selon le verdict du niveau
        const fin = this.finPrevue(t);
        const faits = `${nombre(t.avancement, 1)} % des fiches traitées` + (t.jours != null ? ` en ${t.jours} jour${t.jours > 1 ? 's' : ''}` : '');
        const besoin = t.rythmeNecessaire == null ? '' : `Pour terminer chaque lot en ${delai} jours, il faut ${nombre(Math.ceil(t.rythmeNecessaire))} validations par jour ; il s'en fait ${nombre(t.rythme, 1)}.`;
        const rouge = { classe: 'bg-red-50 border-red-300 text-red-900', icone: 'pi-exclamation-triangle text-red-600' };
        const orange = { classe: 'bg-orange-50 border-orange-300 text-orange-900', icone: 'pi-exclamation-circle text-orange-600' };
        const vert = { classe: 'bg-green-50 border-green-300 text-green-900', icone: 'pi-check-circle text-green-600' };
        const gris = { classe: 'bg-gray-50 border-gray-300 text-gray-900', icone: 'pi-info-circle text-gray-500' };
        let bandeau: any;
        switch (t.verdict) {
            case 'DELAI_DEPASSE':
                bandeau = { ...rouge, titre: `${lieu} a dépassé le délai`, phrase: `${nombre(t.restantes)} fiches restent à traiter, au-delà des ${delai} jours.`, detail: fin === 'Rien validé en 7 j' ? 'Aucune validation ces sept derniers jours.' : `À ce rythme, fin le ${fin}.` };
                break;
            case 'PAS_DEMARRE':
                bandeau = { ...rouge, titre: `${lieu} n'a pas démarré`, phrase: `${nombre(importees)} fiches importées, aucune correction saisie.`, detail: besoin };
                break;
            case 'TRES_EN_RETARD':
                bandeau = { ...rouge, titre: `${lieu} n'est pas dans les temps`, phrase: `${faits}.` + (fin !== 'Rien validé en 7 j' ? ` À ce rythme, fin le ${fin}.` : ' Aucune validation ces derniers jours.'), detail: besoin };
                break;
            case 'EN_RETARD':
                bandeau = { ...orange, titre: `${lieu} prend du retard`, phrase: `${faits}. À ce rythme, fin le ${fin}.`, detail: besoin };
                break;
            case 'DANS_LES_TEMPS':
                bandeau = { ...vert, titre: `${lieu} est dans les temps`, phrase: `${faits}. À ce rythme, fin le ${fin}.`, detail: besoin };
                break;
            case 'IMPORTE_AUJOURDHUI':
                bandeau = { ...gris, titre: "Lots importés aujourd'hui", phrase: `${nombre(importees)} fiches viennent d'être importées.`, detail: 'Le rythme se lira à partir de demain.' };
                break;
            default:
                bandeau = importees ? { ...vert, titre: 'Terminé', phrase: `Les ${nombre(importees)} fiches sont traitées.`, detail: '' } : { ...gris, titre: 'Aucun lot', phrase: 'Aucun lot récent dans ce périmètre.', detail: '' };
        }

        // Le rythme réel face au nécessaire
        let rythme: any = null;
        if (t.rythmeNecessaire > 0) {
            const ratio = t.rythme / t.rythmeNecessaire;
            rythme = {
                necessaireTexte: nombre(Math.ceil(t.rythmeNecessaire)),
                pct: Math.min(100, Math.round(ratio * 100)),
                couleurBarre: ratio >= 1 ? 'bg-green-600' : ratio >= 0.5 ? 'bg-orange-500' : 'bg-red-600',
                couleurTexte: ratio >= 1 ? 'text-green-700' : ratio >= 0.5 ? 'text-orange-700' : 'text-red-700',
                phrase: ratio >= 1 ? 'Le rythme suffit pour finir dans le délai.' : t.rythme > 0 ? `Il faut aller ${nombre(1 / ratio, ratio > 0.5 ? 1 : 0)} fois plus vite.` : 'Aucune validation ces derniers jours.'
            };
        } else if (t.verdict === 'DELAI_DEPASSE') {
            rythme = { necessaireTexte: 'délai dépassé', pct: 0, couleurBarre: 'bg-red-600', couleurTexte: 'text-red-700', phrase: 'Le délai est dépassé : chaque jour compte.' };
        }

        // L'activité par jour, depuis le premier jour où il s'est passé quelque chose
        const jours: any[] = s.activite || [];
        const debut = jours.findIndex((j) => j.saisies > 0 || j.validees > 0);
        const utiles = debut < 0 ? [] : jours.slice(Math.max(0, debut - 1));
        const activite = utiles.length
            ? {
                  labels: utiles.map((j) => dateFr(j.jour).substring(0, 5)),
                  datasets: [
                      { type: 'bar', label: 'Saisies', data: utiles.map((j) => j.saisies), backgroundColor: '#f59e0b', borderRadius: 3 },
                      { type: 'bar', label: 'Validées dans SAF', data: utiles.map((j) => j.validees), backgroundColor: '#16a34a', borderRadius: 3 },
                      ...(t.rythmeNecessaire > 0
                          ? [{ type: 'line', label: 'Rythme nécessaire', data: utiles.map(() => Math.ceil(t.rythmeNecessaire)), borderColor: '#1f2937', borderDash: [6, 4], borderWidth: 2, pointRadius: 0, fill: false }]
                          : [])
                  ]
              }
            : null;

        // Où agir en premier : des phrases tirées des chiffres du niveau
        const lignes: any[] = s.lignes || [];
        const nom = (l: any) => l.libelle || '(non rattaché)';
        const rougeRond = 'bg-red-100 text-red-700', orangeRond = 'bg-orange-100 text-orange-700', grisRond = 'bg-gray-100 text-gray-700';
        const actions: any[] = [];
        const nonDemarres = lignes.filter((l) => l.verdict === 'PAS_DEMARRE').sort((a, b) => b.restantes - a.restantes);
        if (nonDemarres.length) {
            actions.push({
                classe: rougeRond,
                titre: nonDemarres.length === 1 ? `${nom(nonDemarres[0])} n'a rien commencé` : `${nonDemarres.length} n'ont rien commencé`,
                suite: nonDemarres.length === 1 ? ` : ${nombre(nonDemarres[0].importees)} fiches importées, aucune saisie.` : ` : ${nonDemarres.slice(0, 3).map((l) => `${nom(l)} (${nombre(l.importees)})`).join(', ')}${nonDemarres.length > 3 ? '…' : ''}.`
            });
        }
        const depasses = lignes.filter((l) => l.verdict === 'DELAI_DEPASSE').sort((a, b) => b.restantes - a.restantes);
        if (depasses.length) {
            actions.push({ classe: rougeRond, titre: `${depasses.length} au-delà du délai de ${delai} jours`, suite: ` : ${depasses.slice(0, 3).map((l) => `${nom(l)} (${nombre(l.restantes)} restantes)`).join(', ')}${depasses.length > 3 ? '…' : ''}.` });
        }
        if (t.aValider > 0) {
            const premier = [...lignes].sort((a, b) => (b.aValider || 0) - (a.aValider || 0))[0];
            actions.push({
                classe: orangeRond,
                titre: `${nombre(t.aValider)} fiche${t.aValider > 1 ? 's' : ''} saisie${t.aValider > 1 ? 's attendent' : ' attend'} une validation`,
                suite: (premier?.aValider > 0 && lignes.length > 1 ? `, dont ${nombre(premier.aValider)} à ${nom(premier)}` : '') + ' : le travail est fait, il manque le valideur.'
            });
        }
        if (t.rejetees > 0) {
            const premier = [...lignes].sort((a, b) => (b.rejetees || 0) - (a.rejetees || 0))[0];
            actions.push({ classe: orangeRond, titre: `${nombre(t.rejetees)} fiche${t.rejetees > 1 ? 's rejetées' : ' rejetée'} à reprendre`, suite: premier?.rejetees > 0 && lignes.length > 1 ? `, dont ${nombre(premier.rejetees)} à ${nom(premier)}.` : '.' });
        }
        const sansImport = (s.agencesSansImport || []).length;
        if (sansImport > 0) {
            const lignesSansImport = lignes.filter((l) => l.verdict === 'PAS_D_IMPORT');
            actions.push({
                classe: grisRond,
                titre: `${sansImport} agence${sansImport > 1 ? 's' : ''} sans import`,
                suite: ` : ni lot ouvert, ni import depuis ${s.parametres?.joursSansImport} jours` + (lignesSansImport.length ? ` (${lignesSansImport.map(nom).join(', ')}).` : ' (liste plus bas).')
            });
        }
        const terminees = lignes.filter((l) => l.verdict === 'TERMINE' && l.importees > 0);
        if (terminees.length && s.niveau !== 'PS') {
            actions.push({ classe: 'bg-green-100 text-green-700', titre: `${terminees.length} ${s.niveau === 'AGENCE' ? 'agence' : 'délégation'}${terminees.length > 1 ? 's ont' : ' a'} tout terminé`, suite: ` : ${terminees.map((l) => `${nom(l)} (${nombre(l.importees)})`).join(', ')}.` });
        }

        this.vue.set({ bandeau, parts: this.parts(t), legende, rythme, activite, actions });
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
