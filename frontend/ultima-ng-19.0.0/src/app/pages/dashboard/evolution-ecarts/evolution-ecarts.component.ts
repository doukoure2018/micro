import { IResponse } from '@/interface/response';
import { HabilitationService } from '@/service/habilitation.service';
import { UserService } from '@/service/user.service';
import { CommonModule } from '@angular/common';
import { HttpResponse } from '@angular/common/http';
import { Component, DestroyRef, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute } from '@angular/router';
import { FormsModule } from '@angular/forms';
import { MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ChartModule } from 'primeng/chart';
import { CheckboxModule } from 'primeng/checkbox';
import { DialogModule } from 'primeng/dialog';
import { InputNumberModule } from 'primeng/inputnumber';
import { InputTextModule } from 'primeng/inputtext';
import { ProgressSpinnerModule } from 'primeng/progressspinner';
import { SelectModule } from 'primeng/select';
import { SelectButtonModule } from 'primeng/selectbutton';
import { TableModule } from 'primeng/table';
import { TagModule } from 'primeng/tag';
import { TextareaModule } from 'primeng/textarea';
import { ToastModule } from 'primeng/toast';
import { TooltipModule } from 'primeng/tooltip';

/** Un point de la courbe du réseau. */
interface PointJour {
    jour: string;
    module: string;
    ecartTotal: number;
    soldeClient?: number;
    soldeComptable?: number;
    nbLignes?: number;
    nbConcordantes?: number;
    nbEcarts?: number;
    pointsLus?: number;
    pointsAttendus?: number;
    complete: boolean;
    horodatage?: string;
    /** L'instant des données (sauvegarde de production), V222. */
    dateDonnees?: string | null;
    /** V228 : la borne de numéro de mouvement de la copie lue ; absente avant l'outil v1.18.0. */
    borneMouvement?: number | null;
}

/** Une ligne du tableau : un point de service, ou un compte comptable d'un point de service. */
interface LignePhoto {
    codAgencia: string;
    libellePoint?: string;
    codAgence?: string;
    libelleAgence?: string;
    codDelegation?: string;
    libelleDelegation?: string;
    compteComptable?: string;
    produits?: string;
    nbComptes?: number;
    ecart: number;
    soldeClient?: number;
    soldeComptable?: number;
    etat?: string;
    ecartVeille?: number;
    variation?: number;
}

interface PointSerie {
    jour: string;
    ecart: number;
    nbComptes?: number;
}

/** Une variation : un couple (point de service, compte comptable) dont l'écart a changé entre deux photos. */
interface VariationCouple {
    codAgencia: string;
    libellePoint?: string;
    libelleAgence?: string;
    libelleDelegation?: string;
    compteComptable: string;
    produits?: string;
    ecartReference?: number | null;
    ecartJour?: number | null;
    variation: number;
    variationClient?: number;
    variationComptable?: number;
    etatReference?: string;
    etatJour?: string;
    statut: string;
    cote?: string | null;
    explication?: string;
    suiviId?: number | null;
    suiviEtat?: string | null;
    /** Le résumé des opérations de la fenêtre, poussé par l'outil (V221), ou absent. */
    operations?: {
        fenetreDu?: string;
        fenetreAu?: string;
        nbOperations?: number;
        nbAnomalies?: number;
        montantAnomalies?: number;
        nbSansEcriture?: number;
        montantSansEcriture?: number;
        nbSansMouvement?: number;
        montantSansMouvement?: number;
        operationDominante?: string | null;
        nbComptesClients?: number | null;
        /** Ce que les mouvements du flux ont fait au solde client : à comparer à Δ client. */
        montantNetFlux?: number | null;
        /** V223 : comptes clients dont le solde ne suit pas ses mouvements ; null = non calculé. */
        nbDivergences?: number | null;
        montantDivergences?: number | null;
        /** V224 : la décomposition de la variation et la cause en une phrase. */
        resteSoldes?: number | null;
        nonExplique?: number | null;
        /** V228 : paires à cheval sur deux fenêtres (mouvement ici, écriture dans la voisine). */
        nbDecalage?: number | null;
        montantDecalage?: number | null;
        verdict?: string | null;
    } | null;
}

interface JourCouple {
    jour: string;
    dateDonnees?: string | null;
    ecart: number;
    soldeClient?: number;
    soldeComptable?: number;
    etat?: string;
    variation?: number | null;
    variationClient?: number | null;
    variationComptable?: number | null;
    operations?: VariationCouple['operations'];
}

interface HistoriqueCouple {
    module: string;
    codAgencia: string;
    libellePoint?: string;
    libelleAgence?: string;
    libelleDelegation?: string;
    compteComptable: string;
    produits?: string;
    jours: JourCouple[];
    suivis: Suivi[];
}

interface EcritureSansMouvement {
    numeroEcriture?: number;
    ligne?: number;
    date?: string;
    systeme?: string;
    type?: string;
    libelleType?: string;
    libelle?: string;
    sens?: string;
    montant: number;
    usager?: string;
    classe?: string;
}

interface DivergenceSolde {
    compteClient: string;
    produit?: string;
    soldeAvant?: number | null;
    soldeApres?: number | null;
    deltaSolde?: number;
    mouvementsNet?: number;
    reste: number;
    note?: string;
}

interface CompteClientTouche {
    compteClient: string;
    produit?: string;
    nbMouvements?: number;
    montantNet?: number;
    nbAnomalies?: number;
    montantAnomalies?: number;
}

/** Une fiche de suivi de correction (V220). */
interface Suivi {
    id: number;
    module: string;
    codAgencia: string;
    libellePoint?: string;
    compteComptable: string;
    jourConstat: string;
    jourReference: string;
    ecartReference?: number | null;
    ecartConstat?: number | null;
    variation: number;
    etat: string;
    explication?: string;
    typeOperation?: string;
    referenceEcriture?: string;
    creePar?: string;
    creeLe?: string;
    modifiePar?: string;
    modifieLe?: string;
    corrigeeLe?: string;
    jourDernier?: string;
    ecartDernier?: number | null;
    photosSansEffet?: number;
    confirmeeLe?: string;
    jourConfirmation?: string;
    evenements?: { id: number; etat: string; commentaire?: string; auteur: string; survenuLe: string }[];
}

/** Un compte comptable, tous points de service confondus. */
interface VariationCompte {
    compteComptable: string;
    produits?: string;
    nbPoints: number;
    variationNette: number;
    variationAbsolue: number;
    coteDominant?: string | null;
    nbApparus: number;
    nbAggraves: number;
    nbReduits: number;
    nbResolus: number;
    nbNouvelles: number;
    nbDisparues: number;
    nbMouvements: number;
    /** De combien les écarts du compte se sont éloignés de zéro (absent d'une réponse d'un serveur plus ancien). */
    creuse?: number | null;
    /** De combien ils s'en sont rapprochés. */
    resorbe?: number | null;
}

interface PointExclu {
    codAgencia: string;
    libellePoint?: string;
    dansJour: boolean;
    dansReference: boolean;
}

interface Variations {
    photo: PointJour | null;
    reference: PointJour | null;
    seuil: number;
    pointsCompares: number;
    pointsExclus: PointExclu[];
    nbCouples: number;
    sommeAggravations?: number | null;
    sommeResolutions?: number | null;
    partCinqPremiers?: number | null;
    comptes: VariationCompte[];
    couples: VariationCouple[];
}

/**
 * Évolution des écarts de rapprochement (V217).
 *
 * L'outil de bureau rapproche les encours clients avec la comptabilité générale et fige son
 * écart total chaque matin. Cet écran lit ces photos : la courbe du réseau, le tableau du jour
 * par point de service, et la courbe d'un point de service avec ses comptes comptables.
 *
 * Rien n'est calculé ici. Le calcul vit dans l'outil, qui lit SAF depuis le réseau interne ;
 * digi reçoit, range et affiche. Une photo incomplète est signalée comme telle : un total qui
 * baisse parce que des points de service n'ont pas été lus ne doit jamais ressembler à une
 * amélioration.
 */
@Component({
    selector: 'app-evolution-ecarts',
    standalone: true,
    imports: [CommonModule, FormsModule, ButtonModule, ChartModule, CheckboxModule, DialogModule, InputNumberModule, InputTextModule, ProgressSpinnerModule, SelectModule, SelectButtonModule, TableModule, TagModule, TextareaModule, ToastModule, TooltipModule],
    providers: [MessageService],
    template: `
        <p-toast></p-toast>
        <div class="card">
            <div class="flex flex-wrap items-start justify-between gap-3 mb-4">
                <div>
                    <h2 class="text-xl font-semibold m-0">Évolution des écarts de rapprochement</h2>
                    <p class="text-sm text-gray-500 mt-1 mb-0 max-w-3xl">
                        Écart entre les encours des comptes clients et la comptabilité générale, figé chaque matin par
                        l'outil de rapprochement. Une photo par jour et par module : la dernière de la journée fait foi.
                    </p>
                </div>
                <div class="flex flex-wrap items-center gap-2">
                    <p-selectButton [options]="vues" [(ngModel)]="vue" optionLabel="label" optionValue="value" [allowEmpty]="false"
                        (onChange)="changerVue()"></p-selectButton>
                    <p-select [options]="modules" [(ngModel)]="module" optionLabel="label" optionValue="value"
                        (onChange)="charger()" styleClass="w-56"
                        pTooltip="Le module du tableau et des indicateurs ; la courbe montre les trois" tooltipPosition="bottom"></p-select>
                    <p-select [options]="fenetres" [(ngModel)]="jours" optionLabel="label" optionValue="value"
                        (onChange)="chargerCourbe()" styleClass="w-40"></p-select>
                    <button pButton icon="pi pi-refresh" label="Actualiser" class="p-button-outlined p-button-sm"
                        [loading]="chargement()" (click)="charger()"></button>
                </div>
            </div>

            @if (jourLu) {
            <div class="mb-3 p-2 border-l-4 border-blue-400 bg-blue-50 rounded text-sm flex flex-wrap items-center justify-between gap-2">
                <span><i class="pi pi-calendar mr-2"></i>Photo du {{ jourLong(jourLu) }} ouverte depuis un lien (courriel des variations).</span>
                <button pButton label="Revenir à la photo la plus récente" class="p-button-text p-button-sm" (click)="revenirAuPlusRecent()"></button>
            </div>
            }

            @if (chargement()) {
            <div class="flex justify-center py-8"><p-progressSpinner styleClass="w-3rem h-3rem"></p-progressSpinner></div>
            } @else if (!photo()) {
            <div class="p-4 border-l-4 border-gray-400 bg-gray-50 rounded text-sm">
                <div class="font-semibold text-gray-800"><i class="pi pi-info-circle mr-2"></i>Aucune photo enregistrée</div>
                <p class="text-gray-600 mt-2 mb-0">
                    L'outil de rapprochement n'a encore poussé aucune photo pour ce module. La première arrive au
                    prochain passage de la tâche de 7 h 45, ou dès qu'un rapprochement est lancé depuis le poste.
                </p>
            </div>
            } @else {
            <!-- Les indicateurs du jour photographié -->
            <div class="grid grid-cols-1 md:grid-cols-4 gap-3 mb-4">
                <div class="border rounded p-3">
                    <div class="text-xs text-gray-500">Écart total ({{ photo()!.jour | date: 'dd/MM/yyyy' }})</div>
                    <div class="text-2xl font-semibold" [class.text-red-600]="photo()!.ecartTotal !== 0">
                        {{ photo()!.ecartTotal | number: '1.2-2' }}
                    </div>
                    <div class="text-xs text-gray-500">GNF</div>
                </div>
                <div class="border rounded p-3">
                    <div class="text-xs text-gray-500">Variation depuis la photo précédente</div>
                    <div class="text-2xl font-semibold" [class.text-red-600]="(variationReseau() || 0) > 0"
                        [class.text-green-700]="(variationReseau() || 0) < 0">
                        {{ variationReseau() === null ? '—' : (variationReseau()! | number: '1.2-2') }}
                    </div>
                    <div class="text-xs text-gray-500">{{ variationReseau() === null ? 'pas de photo antérieure' : 'GNF' }}</div>
                </div>
                <div class="border rounded p-3">
                    <div class="text-xs text-gray-500">Lignes en écart</div>
                    <div class="text-2xl font-semibold">{{ photo()!.nbEcarts ?? '—' }}</div>
                    <div class="text-xs text-gray-500">sur {{ photo()!.nbLignes ?? '—' }} rapprochées</div>
                </div>
                <div class="border rounded p-3" [class.bg-orange-50]="!photo()!.complete">
                    <div class="text-xs text-gray-500">Points de service lus</div>
                    <div class="text-2xl font-semibold" [class.text-orange-700]="!photo()!.complete">
                        {{ photo()!.pointsLus ?? '—' }}<span class="text-base text-gray-500"> / {{ photo()!.pointsAttendus ?? '—' }}</span>
                    </div>
                    <div class="text-xs" [class.text-orange-700]="!photo()!.complete" [class.text-gray-500]="photo()!.complete">
                        {{ photo()!.complete ? 'photo complète' : 'photo incomplète' }}
                    </div>
                </div>
            </div>

            @if (!photo()!.complete) {
            <div class="mb-4 p-3 border-l-4 border-orange-400 bg-orange-50 rounded text-sm text-orange-800">
                <i class="pi pi-exclamation-triangle mr-2"></i>
                {{ (photo()!.pointsAttendus || 0) - (photo()!.pointsLus || 0) }} point(s) de service n'ont pas pu être lus ce jour-là
                (calendrier non aligné, agence en clôture, lecture trop longue). Leur écart manque au total :
                une baisse ne veut pas dire une amélioration.
            </div>
            }

            <!-- La courbe du réseau -->
            <div class="border rounded p-3 mb-4">
                <div class="flex items-center justify-between mb-1">
                    <div class="text-sm font-medium">Écart total du réseau, jour par jour — les trois modules</div>
                    <div class="text-xs text-gray-500">les jours incomplets sont marqués en orange · un module sans photo laisse un trou, jamais un zéro</div>
                </div>
                <p-chart type="line" [data]="graphReseau()" [options]="optionsCourbe" height="260px"></p-chart>
            </div>

            @if (vue === 'JOUR') {
            <!-- Le tableau du jour -->
            <div class="flex items-center justify-between mb-2">
                <h3 class="text-base font-semibold m-0">Points de service au {{ photo()!.jour | date: 'dd/MM/yyyy' }}</h3>
                <span class="text-xs text-gray-500">{{ points().length }} point(s) de service · cliquez une ligne pour son détail</span>
            </div>
            <p-table [value]="points()" styleClass="p-datatable-sm" [paginator]="points().length > 20" [rows]="20"
                [scrollable]="true" selectionMode="single" (onRowSelect)="ouvrirPoint($event.data)">
                <ng-template pTemplate="header">
                    <tr>
                        <th>Délégation</th><th>Agence</th><th>Point de service</th>
                        <th class="text-right">Écart (GNF)</th>
                        <th class="text-right">Variation</th>
                        <th class="text-right">Solde client</th>
                        <th class="text-right">Solde comptable</th>
                        <th class="text-right">Comptes</th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-l>
                    <tr [pSelectableRow]="l" class="cursor-pointer">
                        <td class="text-xs">{{ l.libelleDelegation || '—' }}</td>
                        <td class="text-xs">{{ l.libelleAgence || '—' }}</td>
                        <td class="font-medium">{{ l.libellePoint || l.codAgencia }}<span class="text-xs text-gray-500"> ({{ l.codAgencia }})</span></td>
                        <td class="text-right font-semibold" [class.text-red-600]="l.ecart !== 0">{{ l.ecart | number: '1.2-2' }}</td>
                        <td class="text-right text-sm" [class.text-red-600]="(l.variation || 0) > 0" [class.text-green-700]="(l.variation || 0) < 0">
                            {{ l.variation === null || l.variation === undefined ? '—' : (l.variation | number: '1.2-2') }}
                        </td>
                        <td class="text-right text-sm">{{ l.soldeClient | number: '1.2-2' }}</td>
                        <td class="text-right text-sm">{{ l.soldeComptable | number: '1.2-2' }}</td>
                        <td class="text-right text-sm">{{ l.nbComptes ?? '—' }}</td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr><td colspan="8" class="text-center text-gray-500 py-4">Aucun point de service dans votre périmètre pour cette photo.</td></tr>
                </ng-template>
            </p-table>
            } @else {
            <!-- L'onglet Variations : entrer par ce qui a bougé -->
            <div class="flex flex-wrap items-end justify-between gap-3 mb-3">
                <div>
                    <h3 class="text-base font-semibold m-0">Ce qui a bougé entre deux photos</h3>
                    <div class="text-xs text-gray-500 mt-1">
                        @if (variations()?.reference) {
                        du {{ variations()!.reference!.jour | date: 'dd/MM/yyyy' }} au {{ variations()!.photo!.jour | date: 'dd/MM/yyyy' }}
                        @if (variations()!.reference!.dateDonnees && variations()!.photo!.dateDonnees) {
                        <span pTooltip="Les opérations de la fenêtre sont lues entre ces deux instants de sauvegarde de la production, pas entre deux jours calendaires" tooltipPosition="bottom">
                            (données SAF du {{ variations()!.reference!.dateDonnees | date: 'dd/MM HH:mm' }} au {{ variations()!.photo!.dateDonnees | date: 'dd/MM HH:mm' }})</span>
                        }
                        @if (variations()!.reference!.borneMouvement && variations()!.photo!.borneMouvement) {
                        <span pTooltip="SAF date un retrait au guichet de la clôture de la caisse, pas du retrait : les mouvements de comptes clients sont bornés par leur numéro, qui suit l'ordre réel. Une paire à cheval sur deux fenêtres n'est pas une anomalie." tooltipPosition="bottom">
                            · mouvements n° {{ variations()!.reference!.borneMouvement! + 1 }} à {{ variations()!.photo!.borneMouvement }}</span>
                        } @else if (variations()!.photo!.dateDonnees) {
                        <span class="text-orange-700" pTooltip="Une des deux photos ne porte pas de borne de numéro de mouvement (antérieure à l'outil v1.18.0) : les retraits d'une caisse clôturée après la sauvegarde peuvent tomber dans la mauvaise fenêtre et paraître des soldes qui ne suivent pas." tooltipPosition="bottom">
                            · fenêtre des mouvements par date</span>
                        }
                        · {{ variations()!.pointsCompares }} point(s) de service comparés
                        · variations sous {{ variations()!.seuil | number: '1.0-0' }} GNF masquées
                        } @else {
                        la photo précédente sert de référence ; choisissez un autre jour pour lire une semaine d'un coup
                        }
                    </div>
                </div>
                <div class="flex flex-wrap items-center gap-2">
                    <p-select [options]="joursReference()" [(ngModel)]="reference" optionLabel="label" optionValue="value"
                        placeholder="Photo précédente" [showClear]="true" (onChange)="chargerVariations()" styleClass="w-48"
                        pTooltip="La photo à laquelle comparer le jour lu" tooltipPosition="bottom"></p-select>
                    <p-inputNumber [(ngModel)]="seuil" [min]="0" [useGrouping]="true" suffix=" GNF" inputStyleClass="w-36"
                        (onBlur)="chargerVariations()" pTooltip="Variation en dessous de laquelle un couple ne s'affiche pas" tooltipPosition="bottom"></p-inputNumber>
                    <p-selectButton [options]="vuesVariations" [(ngModel)]="vueVariations" optionLabel="label" optionValue="value" [allowEmpty]="false" (onChange)="changerVueVariations()"></p-selectButton>
                    <button pButton icon="pi pi-refresh" class="p-button-outlined p-button-sm" [loading]="chargementVariations()" (click)="chargerVariations()"></button>
                    <button pButton icon="pi pi-file-excel" label="Exporter en Excel" class="p-button-success p-button-outlined p-button-sm"
                        [loading]="exportVariationsEnCours()" [disabled]="!variations()?.reference" (click)="exporterVariations()"
                        pTooltip="Le classeur de cette comparaison, jusqu'aux transactions : écritures sans mouvement, mouvements sans écriture, comptes clients touchés, soldes divergents" tooltipPosition="bottom"></button>
                    @if (peutEcrireSuivi) {
                    <button pButton icon="pi pi-envelope" label="Courriel du jour (essai)" class="p-button-outlined p-button-sm"
                        [loading]="courrielEnCours() === 'JOUR'" (click)="essaiCourriel('JOUR')"
                        pTooltip="Le courriel des variations du matin, envoyé à vous seul, sur la photo la plus récente" tooltipPosition="bottom"></button>
                    <button pButton icon="pi pi-calendar" label="Semaine (essai)" class="p-button-outlined p-button-sm"
                        [loading]="courrielEnCours() === 'SEMAINE'" (click)="essaiCourriel('SEMAINE')"
                        pTooltip="L'état de la semaine du lundi, envoyé à vous seul" tooltipPosition="bottom"></button>
                    <button pButton icon="pi pi-send" class="p-button-text p-button-sm" [loading]="courrielEnCours() === 'RENVOI'"
                        (click)="renvoyerCourriel()"
                        pTooltip="Renvoyer le courriel du jour à tous ses destinataires (envoi du matin en échec, photo arrivée tard)" tooltipPosition="bottom"></button>
                    }
                </div>
            </div>

            @if (chargementVariations()) {
            <div class="flex justify-center py-8"><p-progressSpinner styleClass="w-3rem h-3rem"></p-progressSpinner></div>
            } @else if (!variations()?.reference) {
            <div class="p-4 border-l-4 border-gray-400 bg-gray-50 rounded text-sm">
                <div class="font-semibold text-gray-800"><i class="pi pi-info-circle mr-2"></i>Rien à comparer encore</div>
                <p class="text-gray-600 mt-2 mb-0">Une seule photo existe pour ce module. La première variation se lira dès la photo suivante.</p>
            </div>
            } @else {
            <div class="grid grid-cols-2 md:grid-cols-4 gap-3 mb-3">
                <div class="border rounded p-3">
                    <div class="text-xs text-gray-500">Couples qui bougent</div>
                    <div class="text-2xl font-semibold">{{ variations()!.nbCouples }}</div>
                    <div class="text-xs text-gray-500">(point de service, compte comptable)</div>
                </div>
                <div class="border rounded p-3">
                    <div class="text-xs text-gray-500">Écarts qui se creusent</div>
                    <div class="text-2xl font-semibold text-red-600">{{ (variations()!.sommeAggravations || 0) | number: '1.2-2' }}</div>
                    <div class="text-xs text-gray-500">GNF, en valeur absolue</div>
                </div>
                <div class="border rounded p-3">
                    <div class="text-xs text-gray-500">Écarts qui se résorbent</div>
                    <div class="text-2xl font-semibold text-green-700">{{ (variations()!.sommeResolutions || 0) | number: '1.2-2' }}</div>
                    <div class="text-xs text-gray-500">GNF, en valeur absolue</div>
                </div>
                <div class="border rounded p-3">
                    <div class="text-xs text-gray-500">Part des 5 premiers comptes</div>
                    <div class="text-2xl font-semibold">
                        {{ variations()!.partCinqPremiers === null || variations()!.partCinqPremiers === undefined ? '—' : (variations()!.partCinqPremiers! | percent: '1.0-0') }}
                    </div>
                    <div class="text-xs text-gray-500">de la variation absolue du réseau</div>
                </div>
            </div>

            @if (variations()!.pointsExclus.length) {
            <div class="mb-3 p-3 border-l-4 border-orange-400 bg-orange-50 rounded text-sm text-orange-800">
                <i class="pi pi-exclamation-triangle mr-2"></i>
                {{ variations()!.pointsExclus.length }} point(s) de service présents dans une seule des deux photos sont comptés à part et absents
                des tableaux : une disparition due à une photo incomplète n'est pas une correction.
                <span class="text-xs" [pTooltip]="libellePointsExclus()" tooltipPosition="bottom"><u>Lesquels ?</u></span>
            </div>
            }

            @if (vueVariations === 'COMPTE') {
            <p-table [value]="variations()!.comptes" dataKey="compteComptable" styleClass="p-datatable-sm" [scrollable]="true"
                [paginator]="variations()!.comptes.length > 25" [rows]="25" [expandedRowKeys]="comptesDeplies">
                <ng-template pTemplate="header">
                    <tr>
                        <th style="width: 3rem"></th>
                        <th>Compte comptable</th><th>Produits</th>
                        <th class="text-right">PS qui bougent</th>
                        <th class="text-right" pTooltip="De combien les écarts du compte se sont éloignés de zéro">Creusé (GNF)</th>
                        <th class="text-right" pTooltip="De combien les écarts du compte se sont rapprochés de zéro">Résorbé (GNF)</th>
                        <th class="text-right" pTooltip="Somme signée des variations. Rouge quand le compte se creuse plus qu'il ne se résorbe, vert dans le cas inverse : le signe seul ne dit pas si le compte va mieux.">Variation nette (GNF)</th>
                        <th class="text-right">Variation absolue (GNF)</th>
                        <th>Côté dominant</th>
                        <th class="text-right" pTooltip="apparus / aggravés / réduits / résolus">App. / Agg. / Réd. / Rés.</th>
                        <th class="text-right" pTooltip="lignes nouvelles / disparues / mouvements">Nouv. / Disp. / Mouv.</th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-c let-expanded="expanded">
                    <tr>
                        <td><button type="button" pButton [pRowToggler]="c" class="p-button-text p-button-rounded p-button-plain p-button-sm"
                                [icon]="expanded ? 'pi pi-chevron-down' : 'pi pi-chevron-right'"></button></td>
                        <td class="font-mono text-xs font-semibold">{{ c.compteComptable }}</td>
                        <td class="text-xs">{{ c.produits || '—' }}</td>
                        <td class="text-right">{{ c.nbPoints }}</td>
                        <td class="text-right text-red-600">{{ c.creuse | number: '1.2-2' }}</td>
                        <td class="text-right text-green-700">{{ c.resorbe | number: '1.2-2' }}</td>
                        <td class="text-right font-semibold" [class.text-red-600]="(c.creuse || 0) > (c.resorbe || 0)" [class.text-green-700]="(c.creuse || 0) < (c.resorbe || 0)">{{ c.variationNette | number: '1.2-2' }}</td>
                        <td class="text-right">{{ c.variationAbsolue | number: '1.2-2' }}</td>
                        <td><p-tag [value]="c.coteDominant || '—'" [severity]="severiteCote(c.coteDominant)"></p-tag></td>
                        <td class="text-right text-sm"><span class="text-red-600">{{ c.nbApparus }}</span> / <span class="text-red-600">{{ c.nbAggraves }}</span> / <span class="text-green-700">{{ c.nbReduits }}</span> / <span class="text-green-700">{{ c.nbResolus }}</span></td>
                        <td class="text-right text-sm">{{ c.nbNouvelles }} / {{ c.nbDisparues }} / {{ c.nbMouvements }}</td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="expandedrow" let-c>
                    <tr>
                        <td colspan="11" class="bg-gray-50 p-2">
                            <p-table [value]="couplesParCompte().get(c.compteComptable) || []" styleClass="p-datatable-sm" [scrollable]="true">
                                <ng-template pTemplate="header">
                                    <tr>
                                        <th>Point de service</th><th>Agence</th>
                                        <th class="text-right">Écart réf. (GNF)</th><th class="text-right">Écart du jour (GNF)</th>
                                        <th class="text-right">Variation</th><th>Statut</th><th>Côté</th><th>Cause</th><th>Opérations de la fenêtre</th><th>Suivi</th>
                                    </tr>
                                </ng-template>
                                <ng-template pTemplate="body" let-v>
                                    <tr>
                                        <td class="text-sm">{{ v.libellePoint || v.codAgencia }}<span class="text-xs text-gray-500"> ({{ v.codAgencia }})</span></td>
                                        <td class="text-xs">{{ v.libelleAgence || '—' }}</td>
                                        <td class="text-right text-sm">{{ v.ecartReference === null || v.ecartReference === undefined ? '—' : (v.ecartReference | number: '1.2-2') }}</td>
                                        <td class="text-right text-sm">{{ v.ecartJour === null || v.ecartJour === undefined ? '—' : (v.ecartJour | number: '1.2-2') }}</td>
                                        <td class="text-right font-semibold" [class.text-red-600]="sensEcart(v) > 0" [class.text-green-700]="sensEcart(v) < 0">{{ v.variation | number: '1.2-2' }}</td>
                                        <td><p-tag [value]="v.statut" [severity]="severiteStatut(v.statut)"></p-tag></td>
                                        <td class="text-xs">{{ v.cote || '—' }}</td>
                                        <td class="text-xs" [class.font-medium]="v.operations?.verdict" [pTooltip]="v.explication" tooltipPosition="top">{{ v.operations?.verdict || v.explication }}</td>
                                        <td class="text-xs" [pTooltip]="detailOperations(v)" tooltipPosition="top">{{ resumeOperations(v) }}</td>
                                        <td class="whitespace-nowrap">
                                            <p-tag *ngIf="v.suiviEtat" [value]="libelleEtatSuivi(v.suiviEtat)" [severity]="severiteSuivi(v.suiviEtat)" class="mr-1"></p-tag>
                                            <button *ngIf="peutEcrireSuivi" pButton type="button" [icon]="v.suiviId ? 'pi pi-pencil' : 'pi pi-plus'" class="p-button-text p-button-sm p-button-rounded"
                                                [pTooltip]="v.suiviId ? 'Faire avancer la fiche' : 'Prendre en charge'" (click)="ouvrirSuivi(v)"></button>
                                                                                    <button pButton type="button" icon="pi pi-history" class="p-button-text p-button-sm p-button-rounded"
                                                                                        pTooltip="La fiche du couple dans le temps : chaque jour, sa cause, ses fiches de suivi" (click)="ouvrirHistorique(v.codAgencia, v.compteComptable)"></button>
                                                                                    <button pButton type="button" icon="pi pi-users" class="p-button-text p-button-sm p-button-rounded"
                                                                                        [disabled]="!v.operations?.nbComptesClients && !v.operations?.nbSansMouvement" pTooltip="Le détail : écritures sans mouvement, soldes divergents, comptes clients touchés" (click)="ouvrirClients(v)"></button>
                                                                                    <button pButton type="button" icon="pi pi-external-link" class="p-button-text p-button-sm p-button-rounded"
                                                pTooltip="Copier la commande qui ouvre les opérations dans l’outil de rapprochement"
                                                (click)="copierCommande(v)"></button>
                                        </td>
                                    </tr>
                                </ng-template>
                            </p-table>
                        </td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr><td colspan="11" class="text-center text-gray-500 py-4">Aucun compte comptable n'a bougé au-dessus du seuil entre ces deux photos.</td></tr>
                </ng-template>
            </p-table>
            } @else if (vueVariations === 'COUPLE') {
            <div class="flex items-center gap-2 mb-2">
                <p-select [options]="statuts" [(ngModel)]="statutFiltre" placeholder="Tous les statuts" [showClear]="true" styleClass="w-56" (onChange)="statutFiltreSignal.set(statutFiltre)"></p-select>
                <p-checkbox [(ngModel)]="nonTraiteesSeulement" [binary]="true" inputId="nonTraitees" (onChange)="nonTraiteesSignal.set(nonTraiteesSeulement)"></p-checkbox>
                <label for="nonTraitees" class="text-sm">non traitées seulement</label>
                <span class="text-xs text-gray-500">{{ couplesFiltres().length }} couple(s) · les plus grosses variations d'abord</span>
            </div>
            <p-table [value]="couplesFiltres()" styleClass="p-datatable-sm" [scrollable]="true" [paginator]="couplesFiltres().length > 25" [rows]="25">
                <ng-template pTemplate="header">
                    <tr>
                        <th>Délégation</th><th>Agence</th><th>Point de service</th><th>Compte comptable</th>
                        <th class="text-right">Écart réf. (GNF)</th><th class="text-right">Écart du jour (GNF)</th>
                        <th class="text-right">Variation</th><th class="text-right">Δ client</th><th class="text-right">Δ comptabilité</th>
                        <th>Statut</th><th>Côté</th><th>Cause</th><th>Opérations de la fenêtre</th><th>Suivi</th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-v>
                    <tr>
                        <td class="text-xs">{{ v.libelleDelegation || '—' }}</td>
                        <td class="text-xs">{{ v.libelleAgence || '—' }}</td>
                        <td class="text-sm font-medium">{{ v.libellePoint || v.codAgencia }}<span class="text-xs text-gray-500"> ({{ v.codAgencia }})</span></td>
                        <td class="font-mono text-xs">{{ v.compteComptable }}</td>
                        <td class="text-right text-sm">{{ v.ecartReference === null || v.ecartReference === undefined ? '—' : (v.ecartReference | number: '1.2-2') }}</td>
                        <td class="text-right text-sm">{{ v.ecartJour === null || v.ecartJour === undefined ? '—' : (v.ecartJour | number: '1.2-2') }}</td>
                        <td class="text-right font-semibold" [class.text-red-600]="sensEcart(v) > 0" [class.text-green-700]="sensEcart(v) < 0">{{ v.variation | number: '1.2-2' }}</td>
                        <td class="text-right text-sm">{{ v.variationClient === null || v.variationClient === undefined ? '—' : (v.variationClient | number: '1.2-2') }}</td>
                        <td class="text-right text-sm">{{ v.variationComptable === null || v.variationComptable === undefined ? '—' : (v.variationComptable | number: '1.2-2') }}</td>
                        <td><p-tag [value]="v.statut" [severity]="severiteStatut(v.statut)"></p-tag></td>
                        <td class="text-xs">{{ v.cote || '—' }}</td>
                        <td class="text-xs max-w-md" [class.font-medium]="v.operations?.verdict" [pTooltip]="v.explication" tooltipPosition="top">{{ v.operations?.verdict || v.explication }}</td>
                        <td class="text-xs" [pTooltip]="detailOperations(v)" tooltipPosition="top">{{ resumeOperations(v) }}</td>
                        <td class="whitespace-nowrap">
                            <p-tag *ngIf="v.suiviEtat" [value]="libelleEtatSuivi(v.suiviEtat)" [severity]="severiteSuivi(v.suiviEtat)" class="mr-1"></p-tag>
                            <button *ngIf="peutEcrireSuivi" pButton type="button" [icon]="v.suiviId ? 'pi pi-pencil' : 'pi pi-plus'" class="p-button-text p-button-sm p-button-rounded"
                                [pTooltip]="v.suiviId ? 'Faire avancer la fiche' : 'Prendre en charge'" (click)="ouvrirSuivi(v)"></button>
                                                    <button pButton type="button" icon="pi pi-history" class="p-button-text p-button-sm p-button-rounded"
                                                        pTooltip="La fiche du couple dans le temps : chaque jour, sa cause, ses fiches de suivi" (click)="ouvrirHistorique(v.codAgencia, v.compteComptable)"></button>
                                                    <button pButton type="button" icon="pi pi-users" class="p-button-text p-button-sm p-button-rounded"
                                                        [disabled]="!v.operations?.nbComptesClients && !v.operations?.nbSansMouvement" pTooltip="Le détail : écritures sans mouvement, soldes divergents, comptes clients touchés" (click)="ouvrirClients(v)"></button>
                                                    <button pButton type="button" icon="pi pi-external-link" class="p-button-text p-button-sm p-button-rounded"
                                pTooltip="Copier la commande qui ouvre les opérations dans l’outil de rapprochement"
                                (click)="copierCommande(v)"></button>
                        </td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr><td colspan="14" class="text-center text-gray-500 py-4">Aucune variation au-dessus du seuil entre ces deux photos.</td></tr>
                </ng-template>
            </p-table>
            } @else {
            <!-- Le suivi des corrections : la liste de travail -->
            <div class="flex flex-wrap items-center gap-2 mb-2">
                <p-select [options]="filtresSuivi" [(ngModel)]="filtreSuivi" optionLabel="label" optionValue="value" styleClass="w-56" (onChange)="chargerSuivis()"></p-select>
                <span class="text-xs text-gray-500">{{ suivis().length }} fiche(s) · la photo suivante confirme les corrections, personne ne ferme une fiche à la main</span>
            </div>
            @if (chargementSuivis()) {
            <div class="flex justify-center py-6"><p-progressSpinner styleClass="w-2rem h-2rem"></p-progressSpinner></div>
            } @else {
            <p-table [value]="suivis()" styleClass="p-datatable-sm" [scrollable]="true" [paginator]="suivis().length > 25" [rows]="25">
                <ng-template pTemplate="header">
                    <tr>
                        <th>Point de service</th><th>Compte comptable</th><th>Constat</th>
                        <th class="text-right">Écart avant</th><th class="text-right">Variation</th>
                        <th>État</th><th>Explication</th><th>Opération</th><th>Écriture</th><th>Dernière photo</th><th>Par</th><th></th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-f>
                    <tr>
                        <td class="text-sm">{{ f.libellePoint || f.codAgencia }}<span class="text-xs text-gray-500"> ({{ f.codAgencia }})</span></td>
                        <td class="font-mono text-xs">{{ f.compteComptable }}</td>
                        <td class="text-xs">{{ f.jourConstat | date: 'dd/MM' }} vs {{ f.jourReference | date: 'dd/MM' }}</td>
                        <td class="text-right text-sm">{{ f.ecartReference === null || f.ecartReference === undefined ? '—' : (f.ecartReference | number: '1.2-2') }}</td>
                        <td class="text-right font-semibold" [class.text-red-600]="f.variation > 0" [class.text-green-700]="f.variation < 0">{{ f.variation | number: '1.2-2' }}</td>
                        <td><p-tag [value]="libelleEtatSuivi(f.etat)" [severity]="severiteSuivi(f.etat)"></p-tag></td>
                        <td class="text-xs text-gray-600 max-w-xs truncate" [pTooltip]="f.explication">{{ f.explication || '—' }}</td>
                        <td class="text-xs">{{ f.typeOperation || '—' }}</td>
                        <td class="text-xs font-mono">{{ f.referenceEcriture || '—' }}</td>
                        <td class="text-xs">
                            @if (f.jourDernier) { {{ f.jourDernier | date: 'dd/MM' }} : {{ f.ecartDernier | number: '1.2-2' }}
                                <span *ngIf="f.photosSansEffet" class="text-orange-700"> · {{ f.photosSansEffet }} sans effet</span> } @else { — }
                        </td>
                        <td class="text-xs">{{ f.modifiePar || f.creePar || '—' }}<br><span class="text-gray-500">{{ f.modifieLe | date: 'dd/MM HH:mm' }}</span></td>
                        <td class="whitespace-nowrap"><button *ngIf="peutEcrireSuivi" pButton type="button" icon="pi pi-pencil" class="p-button-text p-button-sm p-button-rounded" [disabled]="f.etat === 'CONFIRMEE'"
                                pTooltip="Faire avancer la fiche" (click)="ouvrirFiche(f)"></button><button pButton type="button" icon="pi pi-history" class="p-button-text p-button-sm p-button-rounded"
                                pTooltip="La fiche du couple dans le temps" (click)="ouvrirHistorique(f.codAgencia, f.compteComptable)"></button></td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr><td colspan="12" class="text-center text-gray-500 py-4">Aucune fiche pour ce filtre.{{ peutEcrireSuivi ? ' Une fiche s\'ouvre depuis une variation, par le bouton « + ».' : ' Le suivi est écrit par la DSIG et la comptabilité ; vous le lisez sur votre périmètre.' }}</td></tr>
                </ng-template>
            </p-table>
            }
            }
            <p class="text-xs text-gray-500 mt-3 mb-0">
                Le côté dit quel solde a bougé : « client seul » oriente vers des mouvements sans écriture, « comptabilité seule » vers une
                écriture manuelle ou passée sur un autre compte. Pour voir les opérations, ouvrez le point de service et le compte dans l'outil
                de rapprochement sur la fenêtre entre les deux photos.
            </p>
            }
            }
            }
        </div>

        <!-- Le détail d'un point de service -->
        <p-dialog [header]="titrePoint()" [(visible)]="afficherPoint" [modal]="true" [style]="{ width: '92vw', maxWidth: '1200px' }" [dismissableMask]="true">
            @if (chargementPoint()) {
            <div class="flex justify-center py-6"><p-progressSpinner styleClass="w-2rem h-2rem"></p-progressSpinner></div>
            } @else {
            <div class="border rounded p-3 mb-4">
                <div class="text-sm font-medium mb-1">Écart de ce point de service, jour par jour ({{ libelleModule() }})</div>
                <p-chart type="line" [data]="graphPoint()" [options]="optionsPoint" height="220px"></p-chart>
            </div>
            <div class="text-sm font-medium mb-2">Comptes comptables au {{ photo()?.jour | date: 'dd/MM/yyyy' }}</div>
            <p-table [value]="comptes()" styleClass="p-datatable-sm" [scrollable]="true">
                <ng-template pTemplate="header">
                    <tr>
                        <th>Compte comptable</th><th>Produits</th>
                        <th class="text-right">Comptes</th>
                        <th class="text-right">Solde client</th>
                        <th class="text-right">Solde comptable</th>
                        <th class="text-right">Écart (GNF)</th>
                        <th class="text-right">Variation</th>
                        <th>État</th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-c>
                    <tr>
                        <td class="font-mono text-xs">{{ c.compteComptable }}</td>
                        <td class="text-xs">{{ c.produits || '—' }}</td>
                        <td class="text-right text-sm">{{ c.nbComptes ?? '—' }}</td>
                        <td class="text-right text-sm">{{ c.soldeClient | number: '1.2-2' }}</td>
                        <td class="text-right text-sm">{{ c.soldeComptable | number: '1.2-2' }}</td>
                        <td class="text-right font-semibold" [class.text-red-600]="c.ecart !== 0">{{ c.ecart | number: '1.2-2' }}</td>
                        <td class="text-right text-sm" [class.text-red-600]="(c.variation || 0) > 0" [class.text-green-700]="(c.variation || 0) < 0">
                            {{ c.variation === null || c.variation === undefined ? '—' : (c.variation | number: '1.2-2') }}
                        </td>
                        <td><p-tag [value]="c.etat || '—'" [severity]="c.ecart === 0 ? 'success' : 'danger'"></p-tag></td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr><td colspan="8" class="text-center text-gray-500 py-4">Aucun compte comptable dans cette photo.</td></tr>
                </ng-template>
            </p-table>
            <p class="text-xs text-gray-500 mt-3 mb-0">
                Un écart total qui ne bouge pas peut cacher deux comptes qui bougent en sens contraire : c'est cette
                table qui le dit. Pour comprendre une ligne, ouvrez ses mouvements dans l'outil de rapprochement.
            </p>
            }
        </p-dialog>

        <!-- La fiche de suivi d'une variation (V220) -->
        <p-dialog [header]="titreSuivi()" [(visible)]="afficherSuivi" [modal]="true" [style]="{ width: '92vw', maxWidth: '860px' }" [dismissableMask]="true">
            @if (variationChoisie(); as v) {
            <div class="grid grid-cols-2 md:grid-cols-4 gap-3 mb-3 text-sm">
                <div class="border rounded p-2"><div class="text-xs text-gray-500">Écart de référence</div><div class="font-semibold">{{ v.ecartReference === null || v.ecartReference === undefined ? '—' : (v.ecartReference | number: '1.2-2') }}</div></div>
                <div class="border rounded p-2"><div class="text-xs text-gray-500">Écart du jour</div><div class="font-semibold">{{ v.ecartJour === null || v.ecartJour === undefined ? '—' : (v.ecartJour | number: '1.2-2') }}</div></div>
                <div class="border rounded p-2"><div class="text-xs text-gray-500">Variation</div><div class="font-semibold" [class.text-red-600]="sensEcart(v) > 0" [class.text-green-700]="sensEcart(v) < 0">{{ v.variation | number: '1.2-2' }}</div></div>
                <div class="border rounded p-2"><div class="text-xs text-gray-500">Statut · côté</div><div class="text-xs">{{ v.statut }}<br>{{ v.cote || '—' }}</div></div>
            </div>
            <p class="text-xs text-gray-600 mt-0 mb-2">{{ v.explication }}</p>
            @if (v.operations?.verdict) {
            <div class="mb-3 p-3 border-l-4 border-blue-500 bg-blue-50 rounded text-sm">
                <div class="font-semibold">Cause</div>
                <div>{{ v.operations!.verdict }}</div>
                <div class="text-xs text-gray-600 mt-2">
                    Décomposition de la variation ({{ v.variation | number: '1.2-2' }}) :
                    mouvements sans écriture {{ (v.operations!.montantSansEcriture || 0) | number: '1.2-2' }} ·
                    écritures sans mouvement {{ (v.operations!.montantSansMouvement || 0) | number: '1.2-2' }} ·
                    soldes clients qui ne suivent pas {{ (v.operations!.resteSoldes || 0) | number: '1.2-2' }} ·
                    @if (v.operations!.montantDecalage) {
                    <span pTooltip="Mouvement dans cette fenêtre, écriture comptable dans la voisine (caisse clôturée après la sauvegarde) : se compense à la photo suivante, ce n'est pas une anomalie" tooltipPosition="top">à cheval sur deux fenêtres {{ v.operations!.montantDecalage | number: '1.2-2' }} ({{ v.operations!.nbDecalage ?? 0 }}) ·</span>
                    }
                    non expliqué {{ (v.operations!.nonExplique || 0) | number: '1.2-2' }}
                </div>
            </div>
            }
            @if (v.operations) {
            <div class="mb-3 p-2 border rounded text-xs bg-gray-50">
                <b>Opérations de la fenêtre</b> ({{ v.operations.fenetreDu | date: 'dd/MM' }} → veille du {{ v.operations.fenetreAu | date: 'dd/MM' }}) :
                {{ v.operations.nbOperations ?? 0 }} mouvement(s), {{ v.operations.nbAnomalies ?? 0 }} en anomalie pour {{ (v.operations.montantAnomalies || 0) | number: '1.2-2' }} GNF ·
                sans écriture : {{ v.operations.nbSansEcriture ?? 0 }} ({{ (v.operations.montantSansEcriture || 0) | number: '1.2-2' }}) ·
                écritures sans mouvement : {{ v.operations.nbSansMouvement ?? 0 }} ({{ (v.operations.montantSansMouvement || 0) | number: '1.2-2' }})
                <span *ngIf="v.operations.operationDominante"> · dominante : {{ v.operations.operationDominante }}</span>
                <span *ngIf="v.operations.nbComptesClients"> · {{ v.operations.nbComptesClients }} compte(s) client(s) touché(s)</span>
                @if (resteSoldes(v) !== null) {
                <div class="mt-1" [class.text-red-700]="soldesNeSuiventPas(v)">
                    Mouvements nets du flux : {{ v.operations.montantNetFlux | number: '1.2-2' }} · Δ solde client : {{ v.variationClient | number: '1.2-2' }}
                    · reste : <b>{{ resteSoldes(v)! | number: '1.2-2' }}</b>
                    <span *ngIf="soldesNeSuiventPas(v)"> — les soldes des comptes clients ne suivent pas leurs mouvements : à instruire côté SAF (soldes non recalculés, comptes rattachés ailleurs)</span>
                </div>
                }
            </div>
            }
            }
            @if (ficheChoisie(); as f) {
            <div class="mb-3 p-3 border-l-4 rounded text-sm" [class.border-green-500]="f.etat === 'CONFIRMEE'" [class.bg-green-50]="f.etat === 'CONFIRMEE'" [class.border-blue-400]="f.etat !== 'CONFIRMEE'" [class.bg-blue-50]="f.etat !== 'CONFIRMEE'">
                <div class="font-semibold">Fiche n° {{ f.id }} · {{ libelleEtatSuivi(f.etat) }}</div>
                <div class="text-xs text-gray-600 mt-1">
                    ouverte le {{ f.creeLe | date: 'dd/MM/yyyy HH:mm' }} par {{ f.creePar || '—' }}
                    @if (f.jourDernier) { · dernière photo le {{ f.jourDernier | date: 'dd/MM' }} : écart {{ f.ecartDernier | number: '1.2-2' }} }
                    @if (f.photosSansEffet) { · {{ f.photosSansEffet }} photo(s) sans effet }
                </div>
                @if (f.evenements?.length) {
                <ul class="text-xs mt-2 mb-0 pl-4">
                    @for (e of f.evenements; track e.id) {
                    <li>{{ e.survenuLe | date: 'dd/MM HH:mm' }} — <b>{{ libelleEtatSuivi(e.etat) }}</b> par {{ e.auteur }}<span *ngIf="e.commentaire"> : {{ e.commentaire }}</span></li>
                    }
                </ul>
                }
            </div>
            }
            @if (!ficheChoisie() || ficheChoisie()!.etat !== 'CONFIRMEE') {
            <div class="grid grid-cols-1 md:grid-cols-2 gap-3">
                <div class="flex flex-col gap-1">
                    <label class="text-xs text-gray-600" for="suiviEtat">État</label>
                    <p-select inputId="suiviEtat" [options]="etatsSuivi" [(ngModel)]="formulaireSuivi.etat" optionLabel="label" optionValue="value" styleClass="w-full"></p-select>
                </div>
                <div class="flex flex-col gap-1">
                    <label class="text-xs text-gray-600" for="suiviType">Type d'opération en cause</label>
                    <input pInputText id="suiviType" [(ngModel)]="formulaireSuivi.typeOperation" placeholder="ex. frais de tenue de compte 35/03" />
                </div>
                <div class="flex flex-col gap-1 md:col-span-2">
                    <label class="text-xs text-gray-600" for="suiviExplication">Explication</label>
                    <textarea pTextarea id="suiviExplication" rows="3" [(ngModel)]="formulaireSuivi.explication" placeholder="Ce qui a été trouvé derrière la variation"></textarea>
                </div>
                <div class="flex flex-col gap-1">
                    <label class="text-xs text-gray-600" for="suiviEcriture">Référence de l'écriture SAF (obligatoire pour « Corrigée dans SAF »)</label>
                    <input pInputText id="suiviEcriture" [(ngModel)]="formulaireSuivi.referenceEcriture" placeholder="n° d'écriture de régularisation" />
                </div>
                <div class="flex flex-col gap-1">
                    <label class="text-xs text-gray-600" for="suiviCommentaire">Commentaire du journal</label>
                    <input pInputText id="suiviCommentaire" [(ngModel)]="formulaireSuivi.commentaire" />
                </div>
            </div>
            <p class="text-xs text-gray-500 mt-3 mb-3">
                « Confirmée » n'est pas proposé : c'est la photo du lendemain qui le pose, quand l'écart du couple revient au niveau d'avant la variation ou à zéro.
                Deux photos sans effet renvoient la fiche à « À instruire ».
            </p>
            <div class="flex justify-end gap-2">
                <button pButton type="button" label="Annuler" class="p-button-text" (click)="afficherSuivi = false"></button>
                <button pButton type="button" label="Enregistrer" icon="pi pi-check" [loading]="enregistrementSuivi()" (click)="enregistrerSuivi()"></button>
            </div>
            }
        </p-dialog>

        <!-- La fiche d'un couple dans le temps -->
        <p-dialog [header]="titreHistorique()" [(visible)]="afficherHistorique" [modal]="true" [style]="{ width: '94vw', maxWidth: '1300px' }" [dismissableMask]="true">
            @if (chargementHistorique()) {
            <div class="flex justify-center py-6"><p-progressSpinner styleClass="w-2rem h-2rem"></p-progressSpinner></div>
            } @else {
            @if (historique(); as h) {
            <div class="flex flex-wrap items-center justify-between gap-2 mb-2">
                <div class="text-xs text-gray-600">{{ h.libelleDelegation || '—' }} · {{ h.libelleAgence || '—' }} · produits {{ h.produits || '—' }} · {{ h.jours.length }} jour(s) photographié(s)</div>
                <p-select [options]="fenetres" [(ngModel)]="joursHistorique" optionLabel="label" optionValue="value" styleClass="w-36" (onChange)="rechargerHistorique()"></p-select>
            </div>
            <div class="border rounded p-3 mb-3">
                <div class="text-sm font-medium mb-1">Écart du couple, jour par jour</div>
                <p-chart type="line" [data]="graphHistorique()" [options]="optionsPoint" height="200px"></p-chart>
            </div>
            <p-table [value]="h.jours" styleClass="p-datatable-sm" [scrollable]="true" [paginator]="h.jours.length > 15" [rows]="15">
                <ng-template pTemplate="header">
                    <tr><th>Jour</th><th>Données SAF</th><th class="text-right">Écart (GNF)</th><th class="text-right">Variation</th><th class="text-right">Δ client</th><th class="text-right">Δ comptabilité</th><th>Cause</th><th>Opérations</th><th></th></tr>
                </ng-template>
                <ng-template pTemplate="body" let-j>
                    <tr>
                        <td class="whitespace-nowrap font-medium">{{ j.jour | date: 'dd/MM/yyyy' }}</td>
                        <td class="text-xs text-gray-500 whitespace-nowrap">{{ j.dateDonnees ? (j.dateDonnees | date: 'dd/MM HH:mm') : '—' }}</td>
                        <td class="text-right font-semibold" [class.text-red-600]="j.ecart !== 0">{{ j.ecart | number: '1.2-2' }}</td>
                        <td class="text-right" [class.text-red-600]="(j.variation || 0) > 0" [class.text-green-700]="(j.variation || 0) < 0">{{ j.variation === null || j.variation === undefined ? '—' : (j.variation | number: '1.2-2') }}</td>
                        <td class="text-right text-sm">{{ j.variationClient === null || j.variationClient === undefined ? '—' : (j.variationClient | number: '1.2-2') }}</td>
                        <td class="text-right text-sm">{{ j.variationComptable === null || j.variationComptable === undefined ? '—' : (j.variationComptable | number: '1.2-2') }}</td>
                        <td class="text-xs max-w-md">{{ j.operations?.verdict || (j.variation ? 'cause non calculée pour ce jour' : '') }}</td>
                        <td class="text-xs">{{ resumeOperationsJour(j) }}</td>
                        <td><button pButton type="button" icon="pi pi-users" class="p-button-text p-button-sm p-button-rounded"
                                [disabled]="!j.operations?.nbComptesClients && !j.operations?.nbSansMouvement" pTooltip="Le détail de ce jour" (click)="ouvrirClientsDuJour(h, j)"></button></td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr><td colspan="9" class="text-center text-gray-500 py-4">Aucune photo pour ce couple.</td></tr>
                </ng-template>
            </p-table>
            <div class="text-sm font-semibold mt-4 mb-1">Fiches de suivi du couple</div>
            @if (!h.suivis.length) {
            <p class="text-xs text-gray-500 mt-0">Aucune fiche de suivi n'a été ouverte sur ce couple.</p>
            } @else {
            @for (f of h.suivis; track f.id) {
            <div class="mb-2 p-3 border rounded text-sm" [class.bg-green-50]="f.etat === 'CONFIRMEE'">
                <div class="flex flex-wrap items-center gap-2">
                    <span class="font-semibold">Fiche n° {{ f.id }}</span>
                    <p-tag [value]="libelleEtatSuivi(f.etat)" [severity]="severiteSuivi(f.etat)"></p-tag>
                    <span class="text-xs text-gray-600">constat du {{ f.jourConstat | date: 'dd/MM/yyyy' }} (réf. {{ f.jourReference | date: 'dd/MM' }}) · variation {{ f.variation | number: '1.2-2' }} · ouverte par {{ f.creePar || '—' }}</span>
                    <button *ngIf="peutEcrireSuivi" pButton type="button" icon="pi pi-pencil" class="p-button-text p-button-sm p-button-rounded ml-auto" [disabled]="f.etat === 'CONFIRMEE'" pTooltip="Faire avancer la fiche" (click)="ouvrirFiche(f)"></button>
                </div>
                <div class="text-xs text-gray-700 mt-1" *ngIf="f.explication">{{ f.explication }}</div>
                <ul class="text-xs mt-1 mb-0 pl-4" *ngIf="f.evenements?.length">
                    @for (e of f.evenements; track e.id) {
                    <li>{{ e.survenuLe | date: 'dd/MM HH:mm' }} — <b>{{ libelleEtatSuivi(e.etat) }}</b> par {{ e.auteur }}<span *ngIf="e.commentaire"> : {{ e.commentaire }}</span></li>
                    }
                </ul>
            </div>
            }
            }
            }
            }
        </p-dialog>

        <!-- Les comptes clients touchés (V222) -->
        <p-dialog [header]="titreClients()" [(visible)]="afficherClients" [modal]="true" [style]="{ width: '92vw', maxWidth: '900px' }" [dismissableMask]="true">
            @if (chargementClients()) {
            <div class="flex justify-center py-6"><p-progressSpinner styleClass="w-2rem h-2rem"></p-progressSpinner></div>
            } @else {
            @if (coupleClients(); as v) {
            @if (v.operations?.nbDivergences !== null && v.operations?.nbDivergences !== undefined) {
            <div class="mb-4">
                <div class="text-sm font-semibold mb-1" [class.text-red-700]="v.operations!.nbDivergences">
                    Soldes qui ne suivent pas leurs mouvements : {{ v.operations!.nbDivergences }} compte(s)
                    <span *ngIf="v.operations!.nbDivergences"> · somme des restes {{ v.operations!.montantDivergences | number: '1.2-2' }} GNF</span>
                </div>
                <p class="text-xs text-gray-600 mt-0 mb-2">
                    Pour chaque compte : solde à la photo de référence, solde à la photo du jour, variation, mouvements nets de la fenêtre,
                    et le reste que les mouvements n'expliquent pas. C'est la réponse à « lequel des comptes n'a pas suivi ».
                    Les 30 plus gros restes sont emportés.
                </p>
                @if (v.operations!.nbDivergences) {
                <p-table [value]="divergences()" styleClass="p-datatable-sm" [scrollable]="true" [paginator]="divergences().length > 10" [rows]="10">
                    <ng-template pTemplate="header">
                        <tr><th>Compte client</th><th>Produit</th><th class="text-right">Solde avant</th><th class="text-right">Solde après</th><th class="text-right">Δ solde</th><th class="text-right">Mouvements nets</th><th class="text-right">Reste (GNF)</th><th>Lecture</th></tr>
                    </ng-template>
                    <ng-template pTemplate="body" let-d>
                        <tr>
                            <td class="font-mono text-xs">{{ d.compteClient }}</td>
                            <td class="text-xs">{{ d.produit || '—' }}</td>
                            <td class="text-right text-sm">{{ d.soldeAvant === null || d.soldeAvant === undefined ? '—' : (d.soldeAvant | number: '1.2-2') }}</td>
                            <td class="text-right text-sm">{{ d.soldeApres === null || d.soldeApres === undefined ? '—' : (d.soldeApres | number: '1.2-2') }}</td>
                            <td class="text-right text-sm">{{ d.deltaSolde | number: '1.2-2' }}</td>
                            <td class="text-right text-sm">{{ d.mouvementsNet | number: '1.2-2' }}</td>
                            <td class="text-right font-semibold text-red-700">{{ d.reste | number: '1.2-2' }}</td>
                            <td class="text-xs">{{ d.note }}</td>
                        </tr>
                    </ng-template>
                    <ng-template pTemplate="emptymessage">
                        <tr><td colspan="8" class="text-center text-gray-500 py-3">Chargement…</td></tr>
                    </ng-template>
                </p-table>
                } @else {
                <p class="text-xs text-green-700 mb-0">Tous les soldes de ce couple ont bougé du montant de leurs mouvements.</p>
                }
            </div>
            } @else if (soldesNeSuiventPas(v)) {
            <p class="text-xs text-orange-700 mt-0 mb-3">Les soldes ne suivent pas les mouvements (reste {{ resteSoldes(v)! | number: '1.2-2' }} GNF), mais la photo de référence ne portait pas encore les soldes par compte client : les comptes divergents seront nommés à partir de la prochaine photo.</p>
            }
            @if (v.operations?.nbSansMouvement) {
            <div class="mb-4">
                <div class="text-sm font-semibold mb-1 text-orange-800">Écritures comptables sans mouvement client : {{ v.operations!.nbSansMouvement }} · {{ (v.operations!.montantSansMouvement || 0) | number: '1.2-2' }} GNF</div>
                <p class="text-xs text-gray-600 mt-0 mb-2">Les corrections et régularisations passées par la comptabilité sur ce compte dans la fenêtre, sans opération de compte client en face. Montant signé dans le sens de l'écart.</p>
                <p-table [value]="ecritures()" styleClass="p-datatable-sm" [scrollable]="true">
                    <ng-template pTemplate="header">
                        <tr><th>Date</th><th>N° écriture</th><th>Système / type</th><th>Libellé</th><th>Sens</th><th class="text-right">Montant (GNF)</th><th>Usager</th></tr>
                    </ng-template>
                    <ng-template pTemplate="body" let-e>
                        <tr>
                            <td class="text-xs whitespace-nowrap">{{ e.date | date: 'dd/MM HH:mm' }}</td>
                            <td class="font-mono text-xs">{{ e.numeroEcriture }}<span *ngIf="e.ligne"> / {{ e.ligne }}</span></td>
                            <td class="text-xs">{{ e.systeme }} {{ e.type }} <span class="text-gray-500">{{ e.libelleType }}</span></td>
                            <td class="text-xs">{{ e.libelle }}</td>
                            <td class="text-xs text-center">{{ e.sens }}</td>
                            <td class="text-right font-semibold">{{ e.montant | number: '1.2-2' }}</td>
                            <td class="text-xs">{{ e.usager }}</td>
                        </tr>
                    </ng-template>
                    <ng-template pTemplate="emptymessage">
                        <tr><td colspan="7" class="text-center text-gray-500 py-3">Chargement…</td></tr>
                    </ng-template>
                </p-table>
            </div>
            }
            <div class="text-sm font-semibold mb-1">Comptes clients touchés par les mouvements de la fenêtre</div>
            <p class="text-xs text-gray-600 mt-0 mb-2">
                Fenêtre {{ v.operations?.fenetreDu | date: 'dd/MM HH:mm' }} → {{ v.operations?.fenetreAu | date: 'dd/MM HH:mm' }} ·
                {{ v.operations?.nbComptesClients ?? 0 }} compte(s) client(s) touché(s), les {{ clients().length }} premiers emportés par la photo, anomalies d'abord.
                Montants signés dans le sens du solde client.
            </p>
            }
            <p-table [value]="clients()" styleClass="p-datatable-sm" [scrollable]="true" [paginator]="clients().length > 15" [rows]="15">
                <ng-template pTemplate="header">
                    <tr><th>Compte client</th><th>Produit</th><th class="text-right">Mouvements</th><th class="text-right">Net (GNF)</th><th class="text-right">Anomalies</th><th class="text-right">Montant anomalies (GNF)</th></tr>
                </ng-template>
                <ng-template pTemplate="body" let-c>
                    <tr [class.bg-orange-50]="c.nbAnomalies">
                        <td class="font-mono text-xs">{{ c.compteClient }}</td>
                        <td class="text-xs">{{ c.produit || '—' }}</td>
                        <td class="text-right text-sm">{{ c.nbMouvements ?? 0 }}</td>
                        <td class="text-right font-semibold" [class.text-red-600]="(c.montantNet || 0) < 0" [class.text-green-700]="(c.montantNet || 0) > 0">{{ c.montantNet | number: '1.2-2' }}</td>
                        <td class="text-right text-sm">{{ c.nbAnomalies ?? 0 }}</td>
                        <td class="text-right text-sm">{{ c.montantAnomalies | number: '1.2-2' }}</td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr><td colspan="6" class="text-center text-gray-500 py-4">La photo de ce jour n'a pas emporté de comptes clients pour ce couple (outil antérieur à la v1.14.0, ou couple non lu).</td></tr>
                </ng-template>
            </p-table>
            <p class="text-xs text-gray-500 mt-3 mb-0">Pour le détail mouvement par mouvement d'un compte client, ouvrez la commande copiée dans l'outil de rapprochement.</p>
            }
        </p-dialog>
    `
})
export class EvolutionEcartsComponent {
    private readonly userService = inject(UserService);
    private readonly habilitations = inject(HabilitationService);
    private readonly messageService = inject(MessageService);

    /**
     * Ecrire le suivi de correction demande la rubrique SUIVI_ECARTS (DSIG operationnel,
     * comptabilite). Les DR, DA et RA lisent l'ecran sur leur perimetre (V225) sans ces boutons :
     * le serveur refuserait de toute facon, mais un bouton qui echoue est un bouton de trop.
     */
    get peutEcrireSuivi(): boolean {
        return this.habilitations.peut('SUIVI_ECARTS');
    }
    private readonly destroyRef = inject(DestroyRef);

    readonly modules = [
        { label: 'Comptes clients', value: 'COMPTES' },
        { label: 'Crédits', value: 'CREDITS' },
        { label: 'Dépôts à terme', value: 'DAT' }
    ];
    readonly fenetres = [
        { label: '30 jours', value: 30 },
        { label: '60 jours', value: 60 },
        { label: '90 jours', value: 90 },
        { label: '1 an', value: 365 }
    ];

    readonly vues = [
        { label: 'Situation du jour', value: 'JOUR' },
        { label: 'Variations', value: 'VARIATIONS' }
    ];
    readonly vuesVariations = [
        { label: 'Par compte comptable', value: 'COMPTE' },
        { label: 'Par point de service', value: 'COUPLE' },
        { label: 'Suivi des corrections', value: 'SUIVI' }
    ];
    readonly etatsSuivi = [
        { label: 'À instruire', value: 'A_INSTRUIRE' },
        { label: 'Expliquée', value: 'EXPLIQUEE' },
        { label: 'Corrigée dans SAF', value: 'CORRIGEE_SAF' },
        { label: 'Écart structurel accepté (Direction financière)', value: 'STRUCTUREL' }
    ];
    readonly filtresSuivi = [
        { label: 'Fiches vivantes', value: '' },
        { label: 'À instruire', value: 'A_INSTRUIRE' },
        { label: 'Expliquées', value: 'EXPLIQUEE' },
        { label: 'Corrigées dans SAF', value: 'CORRIGEE_SAF' },
        { label: 'Confirmées par la photo', value: 'CONFIRMEE' },
        { label: 'Écarts structurels', value: 'STRUCTUREL' },
        { label: 'Toutes', value: 'TOUTES' }
    ];
    readonly statuts = ['Écart apparu', 'Écart aggravé', 'Écart réduit', 'Écart résolu', 'Ligne nouvelle', 'Ligne disparue', 'Mouvement'];

    module = 'COMPTES';
    jours = 30;
    vue: 'JOUR' | 'VARIATIONS' = 'JOUR';
    vueVariations: 'COMPTE' | 'COUPLE' | 'SUIVI' = 'COMPTE';
    nonTraiteesSeulement = false;
    filtreSuivi = '';
    /** Le jour de la photo de référence ; null = la photo précédente. */
    reference: string | null = null;
    /**
     * Le jour lu, quand l'écran est ouvert par un lien du courriel des variations
     * (?jour=…&reference=…) ; null = la photo la plus récente.
     */
    jourLu: string | null = null;
    /** La référence du lien, appliquée une fois au premier chargement (charger() remet la référence à zéro). */
    private referenceDuLien: string | null = null;
    readonly courrielEnCours = signal<'JOUR' | 'SEMAINE' | 'RENVOI' | null>(null);
    /** Variation absolue en dessous de laquelle un couple ne s'affiche pas (seuil d'écart mineur de l'outil). */
    seuil = 1000;
    statutFiltre: string | null = null;
    comptesDeplies: Record<string, boolean> = {};

    readonly chargementVariations = signal(false);
    readonly exportVariationsEnCours = signal(false);
    readonly suivis = signal<Suivi[]>([]);
    readonly chargementSuivis = signal(false);
    afficherSuivi = false;
    readonly enregistrementSuivi = signal(false);
    readonly variationChoisie = signal<VariationCouple | null>(null);
    readonly ficheChoisie = signal<Suivi | null>(null);
    formulaireSuivi: { etat: string; explication: string; typeOperation: string; referenceEcriture: string; commentaire: string } =
        { etat: 'A_INSTRUIRE', explication: '', typeOperation: '', referenceEcriture: '', commentaire: '' };
    readonly nonTraiteesSignal = signal(false);
    readonly variations = signal<Variations | null>(null);
    readonly joursConnus = signal<string[]>([]);

    /** Les jours proposés comme référence : ceux d'avant la photo lue. */
    readonly joursReference = computed(() => {
        const courant = this.photo()?.jour;
        return this.joursConnus()
            .filter((j) => !courant || j < courant)
            .map((j) => ({ label: this.jourLong(j), value: j }));
    });

    /** Les couples d'un compte, calculés une fois : jamais un tableau neuf par rendu. */
    readonly couplesParCompte = computed(() => {
        const parCompte = new Map<string, VariationCouple[]>();
        for (const v of this.variations()?.couples || []) {
            const liste = parCompte.get(v.compteComptable) || [];
            liste.push(v);
            parCompte.set(v.compteComptable, liste);
        }
        return parCompte;
    });

    readonly couplesFiltres = computed(() => {
        const couples = this.variations()?.couples || [];
        const statut = this.statutFiltreSignal();
        const nonTraitees = this.nonTraiteesSignal();
        return couples
            .filter((v) => !statut || v.statut === statut)
            .filter((v) => !nonTraitees || !v.suiviEtat || v.suiviEtat === 'A_INSTRUIRE');
    });
    readonly statutFiltreSignal = signal<string | null>(null);

    readonly libellePointsExclus = computed(() =>
        (this.variations()?.pointsExclus || [])
            .map((p) => `${p.libellePoint || p.codAgencia} (${p.codAgencia}) : ${p.dansJour ? 'absent de la référence' : 'absent du jour'}`)
            .join(' · ')
    );

    readonly chargement = signal(false);
    readonly photo = signal<PointJour | null>(null);
    readonly points = signal<LignePhoto[]>([]);
    /** Une courbe par module : les trois se lisent ensemble. */
    readonly courbes = signal<Record<string, PointJour[]>>({});

    afficherPoint = false;
    readonly chargementPoint = signal(false);
    readonly pointChoisi = signal<LignePhoto | null>(null);
    readonly comptes = signal<LignePhoto[]>([]);
    readonly seriePoint = signal<PointSerie[]>([]);

    /** Le jour précédent de la courbe : c'est lui qui donne la variation du réseau. */
    readonly variationReseau = computed<number | null>(() => {
        const serie = this.courbes()[this.module] || [];
        if (serie.length < 2) return null;
        const dernier = serie[serie.length - 1];
        const avant = serie[serie.length - 2];
        return dernier.ecartTotal - avant.ecartTotal;
    });

    /** Le détail ne porte qu'une série : sa légende n'apprend rien. */
    readonly optionsPoint = {
        maintainAspectRatio: false,
        plugins: { legend: { display: false } },
        scales: {
            y: { ticks: { callback: (v: any) => new Intl.NumberFormat('fr-FR', { notation: 'compact' }).format(v) } }
        }
    };

    readonly libelleModule = computed(() => this.modules.find((m) => m.value === this.module)?.label || this.module);

    readonly titrePoint = computed(() => {
        const p = this.pointChoisi();
        return p ? `${p.libellePoint || p.codAgencia} (${p.codAgencia})` : 'Point de service';
    });

    /**
     * Les trois modules sur un même graphe, une ligne chacun.
     *
     * Les trois écarts se lisent ensemble ou pas du tout : un écart qui passe des comptes
     * clients aux dépôts à terme ne se voit sur aucune courbe prise isolément. L'axe des jours
     * est l'union des jours photographiés ; un module sans photo ce jour-là laisse un trou
     * (`null`), jamais un zéro, qui se lirait comme une concordance.
     *
     * Un jour incomplet porte un point orange plus gros : sa baisse ne veut pas dire une
     * amélioration, elle peut venir de points de service non lus.
     */
    readonly graphReseau = computed(() => {
        const courbes = this.courbes();
        const jours = [...new Set(this.modules.flatMap((m) => (courbes[m.value] || []).map((p) => p.jour)))].sort();
        return {
            labels: jours.map((j) => this.jourCourt(j)),
            datasets: this.modules.map((m) => {
                const serie = courbes[m.value] || [];
                const parJour = new Map(serie.map((p) => [p.jour, p]));
                const couleur = this.COULEURS[m.value];
                return {
                    label: m.label,
                    data: jours.map((j) => (parJour.has(j) ? parJour.get(j)!.ecartTotal : null)),
                    borderColor: couleur,
                    backgroundColor: couleur,
                    pointBackgroundColor: jours.map((j) => (parJour.get(j)?.complete === false ? '#f97316' : couleur)),
                    pointRadius: jours.map((j) => (parJour.has(j) ? (parJour.get(j)!.complete ? 3 : 6) : 0)),
                    spanGaps: true,
                    fill: false,
                    tension: 0.25
                };
            })
        };
    });

    /** Une couleur par module, la même partout : on compare trois lignes, pas trois écrans. */
    readonly COULEURS: Record<string, string> = {
        COMPTES: '#2563eb',
        CREDITS: '#15803d',
        DAT: '#b45309'
    };

    readonly graphPoint = computed(() => {
        const serie = this.seriePoint();
        return {
            labels: serie.map((p) => this.jourCourt(p.jour)),
            datasets: [
                {
                    label: 'Écart du point de service (GNF)',
                    data: serie.map((p) => p.ecart),
                    borderColor: '#b45309',
                    backgroundColor: 'rgba(180, 83, 9, 0.08)',
                    fill: true,
                    tension: 0.25
                }
            ]
        };
    });

    /** Trois séries : la légende est nécessaire pour savoir laquelle est laquelle. */
    readonly optionsCourbe = {
        maintainAspectRatio: false,
        plugins: { legend: { display: true, position: 'bottom' } },
        scales: {
            y: { ticks: { callback: (v: any) => new Intl.NumberFormat('fr-FR', { notation: 'compact' }).format(v) } }
        }
    };

    private readonly route = inject(ActivatedRoute);

    constructor() {
        // Le courriel des variations ouvre l'écran sur la comparaison exacte qu'il décrit.
        const q = this.route.snapshot.queryParamMap;
        const module = (q.get('module') || '').toUpperCase();
        if (this.modules.some((m) => m.value === module)) this.module = module;
        if ((q.get('vue') || '').toUpperCase() === 'VARIATIONS') this.vue = 'VARIATIONS';
        const iso = /^\d{4}-\d{2}-\d{2}$/;
        if (iso.test(q.get('jour') || '')) this.jourLu = q.get('jour');
        if (iso.test(q.get('reference') || '')) this.referenceDuLien = q.get('reference');
        this.charger();
    }

    revenirAuPlusRecent(): void {
        this.jourLu = null;
        this.referenceDuLien = null;
        this.charger();
    }

    essaiCourriel(type: 'JOUR' | 'SEMAINE'): void {
        this.courrielEnCours.set(type);
        this.userService
            .essaiCourrielVariations$(type)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.courrielEnCours.set(null);
                    this.messageService.add({ severity: 'success', summary: 'Courriel d’essai', detail: r.message, life: 6000 });
                },
                error: (err: any) => {
                    this.courrielEnCours.set(null);
                    this.messageService.add({ severity: 'error', summary: 'Courriel d’essai', detail: err || '', life: 8000 });
                }
            });
    }

    renvoyerCourriel(): void {
        const jour = this.variations()?.photo?.jour || this.photo()?.jour;
        if (!jour || !window.confirm(`Renvoyer le courriel des variations du ${this.jourLong(jour)} à tous ses destinataires ?`)) return;
        this.courrielEnCours.set('RENVOI');
        this.userService
            .renvoyerCourrielVariations$('JOUR', jour)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.courrielEnCours.set(null);
                    this.messageService.add({ severity: 'success', summary: 'Courriel renvoyé', detail: r.message, life: 6000 });
                },
                error: (err: any) => {
                    this.courrielEnCours.set(null);
                    this.messageService.add({ severity: 'error', summary: 'Renvoi impossible', detail: err || '', life: 8000 });
                }
            });
    }

    private jourCourt(iso: string): string {
        return iso ? iso.slice(8, 10) + '/' + iso.slice(5, 7) : '';
    }

    jourLong(iso: string): string {
        return iso ? iso.slice(8, 10) + '/' + iso.slice(5, 7) + '/' + iso.slice(0, 4) : '';
    }

    changerVue(): void {
        if (this.vue === 'VARIATIONS' && !this.variations()) {
            this.chargerVariations();
        }
    }

    severiteStatut(statut: string): 'success' | 'danger' | 'warn' | 'info' | 'secondary' {
        if (statut === 'Écart apparu' || statut === 'Écart aggravé') return 'danger';
        if (statut === 'Écart résolu' || statut === 'Écart réduit') return 'success';
        if (statut === 'Ligne nouvelle' || statut === 'Ligne disparue') return 'warn';
        return 'secondary';
    }

    readonly titreSuivi = computed(() => {
        const v = this.variationChoisie();
        const f = this.ficheChoisie();
        const point = v ? `${v.libellePoint || v.codAgencia} (${v.codAgencia}) · ${v.compteComptable}` : f ? `${f.libellePoint || f.codAgencia} (${f.codAgencia}) · ${f.compteComptable}` : '';
        return `Suivi de correction · ${point}`;
    });

    libelleEtatSuivi(etat?: string | null): string {
        switch (etat) {
            case 'A_INSTRUIRE': return 'À instruire';
            case 'EXPLIQUEE': return 'Expliquée';
            case 'CORRIGEE_SAF': return 'Corrigée dans SAF';
            case 'CONFIRMEE': return 'Confirmée par la photo';
            case 'STRUCTUREL': return 'Écart structurel accepté';
            default: return etat || '—';
        }
    }

    severiteSuivi(etat?: string | null): 'success' | 'danger' | 'warn' | 'info' | 'secondary' | 'contrast' {
        switch (etat) {
            case 'A_INSTRUIRE': return 'warn';
            case 'EXPLIQUEE': return 'info';
            case 'CORRIGEE_SAF': return 'contrast';
            case 'CONFIRMEE': return 'success';
            default: return 'secondary';
        }
    }

    /**
     * La passerelle vers l'outil de rapprochement (lot 3) : digi s'arrête au compte comptable,
     * l'outil lit les opérations depuis le réseau interne. On copie la commande prête à coller ;
     * la fenêtre est celle des deux photos comparées. Les trois modules descendent à l'opération
     * depuis la v1.13.0 de l'outil : comptes clients (module 5), crédits (numéro d'écriture), DAT
     * (émission et paiement).
     */
    /** Le résumé des opérations poussé par l'outil (lot 4), en une ligne ; « — » quand il n'a pas été lu. */
    resumeOperations(v: VariationCouple): string {
        const o = v.operations;
        if (!o) return '—';
        const clients = (o.nbComptesClients ? ` · ${o.nbComptesClients} compte(s) client(s)` : '')
            + (o.nbDivergences ? ` · ${o.nbDivergences} solde(s) divergent(s)` : '');
        const fmt = (x?: number | null) => new Intl.NumberFormat('fr-FR', { maximumFractionDigits: 0 }).format(x || 0);
        // Une écriture passée par la comptabilité sans mouvement de compte client est une anomalie
        // au même titre qu'un mouvement sans écriture : Mali, 25/11/2026, « annulation d'une
        // correction » de 10 M qui réduit l'écart de 10 M et n'apparaissait pas dans ce résumé.
        const sansMouvement = o.nbSansMouvement ? ` · ${o.nbSansMouvement} écriture(s) sans mouvement (${fmt(o.montantSansMouvement)})` : '';
        if (!o.nbAnomalies && !o.nbSansMouvement) return `${o.nbOperations ?? 0} mvt, aucune anomalie${clients}${this.soldesNeSuiventPas(v) ? ' · soldes clients ≠ mouvements' : ''}`;
        if (!o.nbAnomalies) return `${o.nbOperations ?? 0} mvt appariés${sansMouvement}${clients}${this.soldesNeSuiventPas(v) ? ' · soldes clients ≠ mouvements' : ''}`;
        return `${o.nbAnomalies} anomalie(s) · ${fmt(o.montantAnomalies)}` + (o.operationDominante ? ` · ${o.operationDominante}` : '') + sansMouvement + clients;
    }

    /**
     * Δ client − mouvements nets du flux : quand tout est apparié et que ce reste n'est pas nul,
     * ce sont les soldes des comptes clients qui ne suivent pas leurs mouvements (Sinko, 25→26/11 :
     * 303,3 M de mouvements, 119,6 M de variation du solde client).
     */
    resteSoldes(v: VariationCouple): number | null {
        const o = v.operations;
        if (!o || o.montantNetFlux === null || o.montantNetFlux === undefined || v.variationClient === null || v.variationClient === undefined) return null;
        return v.variationClient - o.montantNetFlux;
    }

    soldesNeSuiventPas(v: VariationCouple): boolean {
        const r = this.resteSoldes(v);
        return r !== null && Math.abs(r) >= (this.seuil ?? 1000);
    }

    afficherClients = false;
    readonly chargementClients = signal(false);
    readonly clients = signal<CompteClientTouche[]>([]);
    readonly divergences = signal<DivergenceSolde[]>([]);
    readonly ecritures = signal<EcritureSansMouvement[]>([]);
    readonly coupleClients = signal<VariationCouple | null>(null);
    readonly titreClients = computed(() => {
        const v = this.coupleClients();
        return v ? `Comptes clients touchés · ${v.libellePoint || v.codAgencia} (${v.codAgencia}) · ${v.compteComptable}` : 'Comptes clients touchés';
    });

    afficherHistorique = false;
    joursHistorique = 30;
    readonly chargementHistorique = signal(false);
    readonly historique = signal<HistoriqueCouple | null>(null);
    readonly titreHistorique = computed(() => {
        const h = this.historique();
        return h ? `Fiche du couple · ${h.libellePoint || h.codAgencia} (${h.codAgencia}) · ${h.compteComptable}` : 'Fiche du couple';
    });
    readonly graphHistorique = computed(() => {
        const jours = [...(this.historique()?.jours || [])].reverse();
        return {
            labels: jours.map((j) => this.jourCourt(j.jour)),
            datasets: [{ label: 'Écart du couple (GNF)', data: jours.map((j) => j.ecart), borderColor: '#2563eb', backgroundColor: 'rgba(37, 99, 235, 0.08)', fill: true, tension: 0.25 }]
        };
    });
    private coupleHistorique: { cod: string; compte: string } | null = null;

    /** La fiche d'un couple dans le temps : depuis quand, et quel jour a-t-il décroché. */
    ouvrirHistorique(codAgencia: string, compte: string): void {
        this.coupleHistorique = { cod: codAgencia, compte };
        this.historique.set(null);
        this.afficherHistorique = true;
        this.rechargerHistorique();
    }

    rechargerHistorique(): void {
        const c = this.coupleHistorique;
        if (!c) return;
        this.chargementHistorique.set(true);
        this.userService
            .getHistoriqueCoupleEcarts$(this.module, c.cod, c.compte, this.joursHistorique)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.historique.set((r.data as any)?.historique || null);
                    this.chargementHistorique.set(false);
                },
                error: (err: any) => {
                    this.chargementHistorique.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Fiche indisponible', detail: err || '', life: 7000 });
                }
            });
    }

    resumeOperationsJour(j: JourCouple): string {
        const o = j.operations;
        if (!o) return '—';
        const parts: string[] = [`${o.nbOperations ?? 0} mvt`];
        if (o.nbAnomalies) parts.push(`${o.nbAnomalies} anomalie(s)`);
        if (o.nbSansMouvement) parts.push(`${o.nbSansMouvement} écriture(s) sans mouvement`);
        if (o.nbDivergences) parts.push(`${o.nbDivergences} solde(s) divergent(s)`);
        return parts.join(' · ');
    }

    /** Le détail d'un jour de la fiche : le dialogue des comptes clients, sur la photo de ce jour-là. */
    ouvrirClientsDuJour(h: HistoriqueCouple, j: JourCouple): void {
        const v: VariationCouple = {
            codAgencia: h.codAgencia, libellePoint: h.libellePoint, libelleAgence: h.libelleAgence, libelleDelegation: h.libelleDelegation,
            compteComptable: h.compteComptable, produits: h.produits, variation: j.variation || 0,
            variationClient: j.variationClient ?? undefined, variationComptable: j.variationComptable ?? undefined,
            ecartJour: j.ecart, statut: '', operations: j.operations
        };
        this.ouvrirClients(v, j.jour);
    }

    /** Le niveau sous le compte comptable : les comptes clients qui ont bougé dans la fenêtre (V222). */
    ouvrirClients(v: VariationCouple, jour?: string): void {
        this.coupleClients.set(v);
        this.clients.set([]);
        this.divergences.set([]);
        this.ecritures.set([]);
        this.afficherClients = true;
        this.chargementClients.set(true);
        const jourPhoto = jour || this.variations()?.photo?.jour;
        if (v.operations?.nbSansMouvement) {
            this.userService
                .getEcrituresSansMouvementEcarts$(this.module, v.codAgencia, v.compteComptable, jourPhoto)
                .pipe(takeUntilDestroyed(this.destroyRef))
                .subscribe({
                    next: (r: IResponse) => this.ecritures.set((r.data as any)?.ecritures || []),
                    error: () => this.ecritures.set([])
                });
        }
        this.userService
            .getDivergencesEcarts$(this.module, v.codAgencia, v.compteComptable, jourPhoto)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => this.divergences.set((r.data as any)?.divergences || []),
                error: () => this.divergences.set([])
            });
        this.userService
            .getComptesClientsEcarts$(this.module, v.codAgencia, v.compteComptable, jourPhoto)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.clients.set((r.data as any)?.clients || []);
                    this.chargementClients.set(false);
                },
                error: (err: any) => {
                    this.chargementClients.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Comptes clients indisponibles', detail: err || '', life: 7000 });
                }
            });
    }

    detailOperations(v: VariationCouple): string {
        const o = v.operations;
        if (!o) return 'Résumé non lu par l’outil pour ce couple (budget du matin épuisé, ou module sans descente à l’opération) : utilisez la commande copiée.';
        const n = (x?: number) => new Intl.NumberFormat('fr-FR', { minimumFractionDigits: 2 }).format(x || 0);
        return `Fenêtre ${o.fenetreDu} → veille du ${o.fenetreAu} · ${o.nbOperations ?? 0} mouvement(s) · ${o.nbAnomalies ?? 0} en anomalie (${n(o.montantAnomalies)} GNF) · sans écriture ${o.nbSansEcriture ?? 0} (${n(o.montantSansEcriture)}) · écritures sans mouvement ${o.nbSansMouvement ?? 0} (${n(o.montantSansMouvement)})`;
    }

    copierCommande(v: VariationCouple): void {
        const ref = this.variations()?.reference?.jour;
        const jour = this.variations()?.photo?.jour;
        const commande = `python main.py --variation ${v.codAgencia}/${v.compteComptable} --du ${ref} --au ${jour}` + (this.module === 'COMPTES' ? '' : ` --module ${this.module}`);
        const fini = () => this.messageService.add({ severity: 'info', summary: 'Commande copiée', detail: commande, life: 9000 });
        if (navigator.clipboard?.writeText) {
            navigator.clipboard.writeText(commande).then(fini, () => this.messageService.add({ severity: 'warn', summary: 'Copie impossible', detail: commande, life: 12000 }));
        } else {
            this.messageService.add({ severity: 'warn', summary: 'À saisir dans l’outil', detail: commande, life: 12000 });
        }
    }

    /** Le classeur de la comparaison affichée : même module, même référence, même seuil. */
    exporterVariations(): void {
        this.exportVariationsEnCours.set(true);
        this.userService
            .exportVariationsEcarts$(this.module, this.jourLu || undefined, this.reference || undefined, this.seuil ?? 1000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (res: HttpResponse<Blob>) => {
                    this.exportVariationsEnCours.set(false);
                    const blob = res.body;
                    if (!blob) return;
                    const disposition = res.headers.get('content-disposition') || '';
                    const nom = /filename="?([^";]+)"?/.exec(disposition)?.[1]
                        || `Variations_ecarts_${this.module}_${this.variations()?.photo?.jour || ''}.xlsx`;
                    const url = window.URL.createObjectURL(blob);
                    const a = document.createElement('a');
                    a.href = url;
                    a.download = nom;
                    a.click();
                    window.URL.revokeObjectURL(url);
                },
                error: () => {
                    this.exportVariationsEnCours.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Export', detail: 'Export impossible', life: 7000 });
                }
            });
    }

    changerVueVariations(): void {
        if (this.vueVariations === 'SUIVI') {
            this.chargerSuivis();
        }
    }

    chargerSuivis(): void {
        this.chargementSuivis.set(true);
        this.userService
            .getSuivisEcarts$(this.module, this.filtreSuivi || undefined)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.suivis.set((r.data as any)?.suivis || []);
                    this.chargementSuivis.set(false);
                },
                error: (err: any) => {
                    this.chargementSuivis.set(false);
                    this.suivis.set([]);
                    this.messageService.add({ severity: 'error', summary: 'Suivi indisponible', detail: err || '', life: 7000 });
                }
            });
    }

    /** Depuis une variation : la fiche vivante du couple si elle existe, sinon un formulaire vierge. */
    ouvrirSuivi(v: VariationCouple): void {
        this.variationChoisie.set(v);
        this.ficheChoisie.set(null);
        this.formulaireSuivi = { etat: 'A_INSTRUIRE', explication: '', typeOperation: '', referenceEcriture: '', commentaire: '' };
        this.afficherSuivi = true;
        if (v.suiviId) {
            this.chargerFiche(v.suiviId);
        }
    }

    /** Depuis la liste de travail. */
    ouvrirFiche(f: Suivi): void {
        this.variationChoisie.set(null);
        this.ficheChoisie.set(f);
        this.formulaireSuivi = { etat: f.etat === 'CONFIRMEE' ? 'A_INSTRUIRE' : f.etat, explication: f.explication || '', typeOperation: f.typeOperation || '', referenceEcriture: f.referenceEcriture || '', commentaire: '' };
        this.afficherSuivi = true;
        this.chargerFiche(f.id);
    }

    private chargerFiche(id: number): void {
        this.userService
            .getSuiviEcart$(id)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    const f = (r.data as any)?.suivi as Suivi | undefined;
                    if (!f) return;
                    this.ficheChoisie.set(f);
                    this.formulaireSuivi = { etat: f.etat === 'CONFIRMEE' ? 'A_INSTRUIRE' : f.etat, explication: f.explication || '', typeOperation: f.typeOperation || '', referenceEcriture: f.referenceEcriture || '', commentaire: '' };
                },
                error: (err: any) => this.messageService.add({ severity: 'error', summary: 'Fiche indisponible', detail: err || '', life: 7000 })
            });
    }

    enregistrerSuivi(): void {
        const f = this.ficheChoisie();
        const v = this.variationChoisie();
        const form = this.formulaireSuivi;
        const vide = (s: string) => (s && s.trim() ? s.trim() : null);
        this.enregistrementSuivi.set(true);
        const appel = f
            ? this.userService.changerSuiviEcart$(f.id, { etat: form.etat, explication: vide(form.explication), typeOperation: vide(form.typeOperation), referenceEcriture: vide(form.referenceEcriture), commentaire: vide(form.commentaire) })
            : this.userService.ouvrirSuiviEcart$({
                  module: this.module,
                  codAgencia: v!.codAgencia,
                  libellePoint: v!.libellePoint,
                  compteComptable: v!.compteComptable,
                  jourConstat: this.variations()?.photo?.jour,
                  jourReference: this.variations()?.reference?.jour,
                  ecartReference: v!.ecartReference,
                  ecartConstat: v!.ecartJour,
                  variation: v!.variation,
                  etat: form.etat,
                  explication: vide(form.explication),
                  typeOperation: vide(form.typeOperation),
                  referenceEcriture: vide(form.referenceEcriture),
                  commentaire: vide(form.commentaire)
              });
        appel.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
            next: (r: IResponse) => {
                this.enregistrementSuivi.set(false);
                this.afficherSuivi = false;
                this.messageService.add({ severity: 'success', summary: 'Suivi enregistré', detail: r.message || '', life: 4000 });
                this.chargerVariations();
                if (this.vueVariations === 'SUIVI') {
                    this.chargerSuivis();
                }
            },
            error: (err: any) => {
                this.enregistrementSuivi.set(false);
                this.messageService.add({ severity: 'error', summary: 'Suivi refusé', detail: err || '', life: 8000 });
            }
        });
    }

    /**
     * 1 quand l'écart du couple s'éloigne de zéro, -1 quand il s'en rapproche, 0 sinon. Le signe de
     * la variation ne le dit pas : un écart de -20 M devenu -100 M baisse, et s'aggrave (03/12/2026).
     */
    sensEcart(v: { ecartJour?: number | null; ecartReference?: number | null }): number {
        const distance = Math.abs(v.ecartJour || 0) - Math.abs(v.ecartReference || 0);
        return distance > 0 ? 1 : distance < 0 ? -1 : 0;
    }

    severiteCote(cote?: string | null): 'info' | 'warn' | 'secondary' | 'contrast' {
        if (cote === 'Client seul') return 'info';
        if (cote === 'Comptabilité seule') return 'warn';
        if (cote === 'Les deux côtés') return 'contrast';
        return 'secondary';
    }

    /** Les variations entre la photo lue et sa référence, dans le périmètre du compte connecté. */
    chargerVariations(): void {
        this.statutFiltreSignal.set(this.statutFiltre);
        this.chargementVariations.set(true);
        this.comptesDeplies = {};
        this.userService
            .getVariationsEcarts$(this.module, this.jourLu || undefined, this.reference || undefined, this.seuil ?? 1000)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.variations.set((r.data as any)?.variations || null);
                    this.chargementVariations.set(false);
                },
                error: (err: any) => {
                    this.chargementVariations.set(false);
                    this.variations.set(null);
                    this.messageService.add({ severity: 'error', summary: 'Variations indisponibles', detail: err || '', life: 7000 });
                }
            });
    }

    private chargerJours(): void {
        this.userService
            .getJoursEcarts$(this.module)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => this.joursConnus.set((r.data as any)?.jours || []),
                error: () => this.joursConnus.set([])
            });
    }

    charger(): void {
        this.chargement.set(true);
        this.userService
            .getSituationEcarts$(this.module, this.jourLu || undefined)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    const situation = (r.data as any)?.situation;
                    this.photo.set(situation?.photo || null);
                    this.points.set(situation?.points || []);
                    this.chargement.set(false);
                    this.chargerCourbe();
                    this.chargerJours();
                    this.reference = this.referenceDuLien;
                    this.referenceDuLien = null;
                    this.variations.set(null);
                    if (this.vue === 'VARIATIONS') {
                        this.chargerVariations();
                    }
                },
                error: (err: any) => {
                    this.chargement.set(false);
                    this.photo.set(null);
                    this.points.set([]);
                    this.messageService.add({ severity: 'error', summary: 'Lecture impossible', detail: err || '', life: 7000 });
                }
            });
    }

    /** Les trois courbes, chargées indépendamment : un module sans photo n'empêche pas les autres. */
    chargerCourbe(): void {
        for (const m of this.modules) {
            this.userService
                .getCourbeEcarts$(m.value, this.jours)
                .pipe(takeUntilDestroyed(this.destroyRef))
                .subscribe({
                    next: (r: IResponse) => this.courbes.update((c) => ({ ...c, [m.value]: (r.data as any)?.courbe || [] })),
                    error: () => this.courbes.update((c) => ({ ...c, [m.value]: [] }))
                });
        }
    }

    ouvrirPoint(ligne: LignePhoto): void {
        this.pointChoisi.set(ligne);
        this.comptes.set([]);
        this.seriePoint.set([]);
        this.afficherPoint = true;
        this.chargementPoint.set(true);
        this.userService
            .getComptesEcarts$(this.module, ligne.codAgencia)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.comptes.set((r.data as any)?.comptes || []);
                    this.chargementPoint.set(false);
                },
                error: (err: any) => {
                    this.chargementPoint.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Détail indisponible', detail: err || '', life: 7000 });
                }
            });
        this.userService
            .getSerieEcartsPoint$(this.module, ligne.codAgencia, this.jours)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => this.seriePoint.set((r.data as any)?.serie || []),
                error: () => this.seriePoint.set([])
            });
    }
}
