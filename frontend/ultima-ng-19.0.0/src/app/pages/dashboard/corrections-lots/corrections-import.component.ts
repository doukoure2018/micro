import { IResponse } from '@/interface/response';
import { UserService } from '@/service/user.service';
import { CommonModule } from '@angular/common';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { RouterModule } from '@angular/router';
import { ConfirmationService, MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { ProgressBarModule } from 'primeng/progressbar';
import { SelectModule } from 'primeng/select';
import { TableModule } from 'primeng/table';
import { TagModule } from 'primeng/tag';
import { TextareaModule } from 'primeng/textarea';
import { ToastModule } from 'primeng/toast';
import { TooltipModule } from 'primeng/tooltip';
import { LIBELLES_FICHE, LIBELLES_LOT, dateFr, severiteFiche, severiteLot, telechargerCsv } from './outils-lots';

/**
 * Page « Import des corrections » du directeur d'agence (V230, lot 1).
 *
 * Le DA dépose la liste Excel des personnes physiques à corriger, lit le compte rendu, puis
 * confirme : c'est la confirmation qui crée le lot et fait partir le compteur de jours. Tant que
 * ce lot n'est pas terminé (chaque fiche validée dans SAF ou écartée avec motif), l'import est
 * fermé et l'écran dit pourquoi. Le DA y écarte aussi les fiches qu'aucune correction ne peut
 * régler, et valide celles d'un agent seul sur son point de service.
 */
@Component({
    selector: 'app-corrections-import',
    standalone: true,
    imports: [
        CommonModule,
        FormsModule,
        RouterModule,
        ButtonModule,
        ConfirmDialogModule,
        DialogModule,
        InputTextModule,
        ProgressBarModule,
        SelectModule,
        TableModule,
        TagModule,
        TextareaModule,
        ToastModule,
        TooltipModule
    ],
    providers: [MessageService, ConfirmationService],
    template: `
        <p-toast></p-toast>
        <p-confirmDialog></p-confirmDialog>
        <div class="card">
            <div class="flex flex-wrap justify-between items-center gap-3 mb-3">
                <h2 class="text-xl font-bold m-0">Import des personnes physiques à corriger</h2>
                <button pButton type="button" icon="pi pi-refresh" label="Actualiser" class="p-button-text" [loading]="chargement()" (click)="charger()"></button>
            </div>

            @if (erreur()) {
            <div class="p-3 rounded border border-red-300 bg-red-50 text-red-800">{{ erreur() }}</div>
            }

            <!-- ============ Le format du fichier, toujours visible ============ -->
            <div class="p-4 rounded-lg border border-gray-200 bg-gray-50 mb-4">
                <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                    <h3 class="text-base font-semibold m-0"><i class="pi pi-file-excel mr-2 text-green-700"></i>Format du fichier Excel à importer</h3>
                </div>
                <p class="mt-0 mb-2 text-sm text-gray-700">Un classeur <b>.xlsx</b> (ou .xls), lu sur sa <b>première feuille</b>, avec une ligne d'en-têtes puis une ligne par membre à corriger.</p>
                <p class="mt-0 mb-2 text-sm p-2 rounded bg-green-50 border border-green-200 text-green-900">
                    <b>Déposez l'export de la BI tel quel</b> (« Clients particuliers en anomalie »). La colonne <b>CODE CLIENT</b> donne le membre, et chaque
                    <b>cellule vide</b> (date de naissance, téléphone 1, pièce, numéro de pièce, date d'expiration, profession, secteur d'activité) est lue comme l'anomalie à corriger.
                </p>
                <ul class="text-sm text-gray-700 mt-3 mb-0 pl-5 list-disc">
                    <li><b>CODE CLIENT</b> — les 11 chiffres du numéro SAF ; ses 3 premiers chiffres sont le point de service, qui doit appartenir à votre agence.</li>
                    <li>Ne retirez aucune colonne et ne videz aucune cellule : c'est la cellule vide qui dit ce qui est à corriger, et l'agent le voit dans sa liste.</li>
                    <li>Un membre <b>déjà corrigé et validé dans SAF</b> est refusé, sauf si l'export de la BI le montre encore avec un champ vide : il entre alors dans le lot comme une <b>reprise</b>.</li>
                    <li>Une correction n'est acceptée que si elle renseigne le champ signalé. L'activité <b>199 « A NE PAS UTILISER »</b> est refusée : la BI la lit comme un secteur non renseigné.</li>
                    <li>Un numéro répété n'est compté qu'une fois. La ligne « Filtres appliqués » de la BI est ignorée.</li>
                    <li>{{ plafond() }} fiches au plus par lot.</li>
                </ul>
            </div>

            <!-- ============ Le score du DA (V239) ============ -->
            @if (scoreDa(); as d) {
            <div class="p-3 rounded-lg border mb-4 flex flex-wrap items-center gap-x-8 gap-y-2 text-sm" [class.bg-green-50]="d.classe === 'A'" [class.bg-red-50]="d.classe === 'D'">
                <div><span class="text-gray-600">Votre score sur les corrections</span><br />
                    @if (d.score != null) {<b class="text-xl">{{ d.score | number: '1.0-0' : 'fr' }}</b> / 100 <p-tag [value]="d.classe" [severity]="d.classe === 'A' ? 'success' : d.classe === 'B' ? 'info' : d.classe === 'C' ? 'warn' : 'danger'"></p-tag>}
                    @else {<p-tag value="Non noté" severity="secondary"></p-tag> <span class="text-gray-600">{{ d.motifNonNote }}</span>}
                </div>
                <div><span class="text-gray-600">Stock d'anomalies SAF</span><br /><b>{{ d.stockReference ?? '—' }}</b>@if (d.stockActuel != null && d.stockActuel !== d.stockReference) { → {{ d.stockActuel }}}</div>
                <div><span class="text-gray-600">Importées / validées</span><br /><b>{{ d.importees }}</b>@if (d.couverturePct != null) { ({{ d.couverturePct | number: '1.0-0' : 'fr' }} %)} · <b class="text-green-700">{{ d.validees }}</b>@if (d.assainissementPct != null) { ({{ d.assainissementPct | number: '1.0-0' : 'fr' }} %)}</div>
                <div><span class="text-gray-600">Attendent votre validation</span><br /><b [class.text-red-600]="d.aValiderAnciennes > 0">{{ d.aValider }}</b>@if (d.aValiderAgeMax > 0) { (jusqu'à {{ d.aValiderAgeMax }} j)}</div>
                <div><span class="text-gray-600">Lots</span><br />{{ d.lots }}@if (d.tailleMediane != null) { · médiane {{ d.tailleMediane | number: '1.0-0' : 'fr' }}}@if (d.signalPetitsLots) { <p-tag value="petits lots" severity="warn"></p-tag>}</div>
                <div class="text-xs text-gray-600 basis-full">Le score se mesure en fiches rapportées au stock d'anomalies de l'agence vu par SAF, jamais en lots : assainissement {{ d.ptsAssainissement }}, couverture {{ d.ptsCouverture }}, délai {{ d.ptsDelai }}, réactivité {{ d.ptsReactivite }}, qualité d'import {{ d.ptsQualite }}. Calcul du {{ date(d.jour) }}.</div>
            </div>
            }

            <!-- ============ Un lot est en cours ============ -->
            @if (lot(); as l) {
            <div class="p-4 rounded-lg border border-blue-200 bg-blue-50 mb-4">
                <div class="flex flex-wrap items-center gap-x-8 gap-y-2">
                    <div><span class="text-sm text-gray-600">Lot importé le</span><br /><b>{{ date(l.dateImport) }}</b> · {{ l.nomFichier }}</div>
                    <div><span class="text-sm text-gray-600">Depuis</span><br /><b class="text-lg">J+{{ l.jours }}</b></div>
                    <div><span class="text-sm text-gray-600">Fiches</span><br /><b>{{ total()?.importees }}</b> importées · <b>{{ total()?.restantes }}</b> restantes</div>
                    <div><span class="text-sm text-gray-600">État</span><br /><p-tag [value]="libelleLot(total()?.etat)" [severity]="severiteLot(total()?.etat)"></p-tag></div>
                    <div class="flex-1" style="min-width: 200px">
                        <span class="text-sm text-gray-600">Avancement : {{ total()?.avancement }} %</span>
                        <p-progressBar [value]="total()?.avancement || 0" [showValue]="false" [style]="{ height: '10px' }"></p-progressBar>
                    </div>
                </div>
                @if (blocage()) {
                <p class="mt-3 mb-0 text-blue-900"><i class="pi pi-lock mr-2"></i>{{ blocage() }}</p>
                }
            </div>

            <h3 class="text-base font-semibold mt-0">Avancement par point de service</h3>
            <p-table [value]="parPs()" styleClass="p-datatable-sm mb-4" [rowHover]="true">
                <ng-template pTemplate="header">
                    <tr>
                        <th>Point de service</th>
                        <th class="text-right">Importées</th>
                        <th class="text-right">À corriger</th>
                        <th class="text-right">À valider</th>
                        <th class="text-right">Rejetées</th>
                        <th class="text-right">Validées SAF</th>
                        <th class="text-right">Écartées</th>
                        <th class="text-right">Restantes</th>
                        <th>Avancement</th>
                        <th class="text-right" pTooltip="Fiches validées par jour sur les 7 derniers jours">Rythme</th>
                        <th>Fin prévue</th>
                        <th></th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-ps>
                    <tr>
                        <td><b>{{ ps.libelle }}</b> <span class="text-gray-500">({{ ps.cle }})</span></td>
                        <td class="text-right">{{ ps.importees }}</td>
                        <td class="text-right">{{ ps.aCorriger }}</td>
                        <td class="text-right">{{ ps.aValider }}</td>
                        <td class="text-right" [class.text-red-600]="ps.rejetees > 0">{{ ps.rejetees }}</td>
                        <td class="text-right text-green-700">{{ ps.validees }}</td>
                        <td class="text-right">{{ ps.ecartees }}</td>
                        <td class="text-right font-semibold">{{ ps.restantes }}</td>
                        <td style="min-width: 120px"><p-progressBar [value]="ps.avancement" [style]="{ height: '14px' }"></p-progressBar></td>
                        <td class="text-right">{{ ps.rythme }}</td>
                        <td>{{ ps.restantes === 0 ? 'Terminé' : ps.finPrevue ? date(ps.finPrevue) : 'Rien validé cette semaine' }}</td>
                        <td><button pButton type="button" icon="pi pi-filter" class="p-button-text p-button-sm" pTooltip="Voir les fiches de ce point de service" (click)="filtrerPs(ps.cle)"></button></td>
                    </tr>
                </ng-template>
            </p-table>

            <div class="flex flex-wrap items-center gap-3 mb-2">
                <h3 class="text-base font-semibold m-0">Fiches du lot</h3>
                <p-select [options]="optionsEtat" [(ngModel)]="filtreEtat" (onChange)="filtrer()" optionLabel="label" optionValue="value" [style]="{ minWidth: '220px' }"></p-select>
                <p-select [options]="optionsPs()" [(ngModel)]="filtrePs" (onChange)="filtrer()" optionLabel="label" optionValue="value" [style]="{ minWidth: '220px' }"></p-select>
                <input pInputText type="text" [(ngModel)]="recherche" (input)="filtrer()" placeholder="Numéro ou nom du membre" />
                <span class="text-sm text-gray-600">{{ fichesFiltrees().length }} fiche(s)</span>
            </div>
            <p-table [value]="fichesFiltrees()" styleClass="p-datatable-sm" [paginator]="true" [rows]="25" [rowsPerPageOptions]="[25, 50, 100]" [rowHover]="true">
                <ng-template pTemplate="header">
                    <tr>
                        <th>N° membre</th>
                        <th>Membre</th>
                        <th>Point de service</th>
                        <th>À corriger</th>
                        <th>État</th>
                        <th>Saisie par</th>
                        <th></th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-f>
                    <tr>
                        <td class="font-mono">{{ f.codCliente }}</td>
                        <td>{{ f.nomMembre }} @if (!f.safVerifie) {<i class="pi pi-question-circle text-orange-500 ml-1" pTooltip="Accepté sous réserve : SAF n'a pas pu confirmer ce numéro à l'import"></i>}</td>
                        <td>{{ f.pointVente }}</td>
                        <td>{{ f.observation }} @if (f.reprise) {<span class="ml-1 px-2 py-0.5 rounded bg-orange-100 text-orange-800 text-xs font-semibold whitespace-nowrap" [title]="'Déjà corrigé et validé le ' + date(f.corrigeAvantLe) + ' : le fichier le montre encore en anomalie'">Reprise</span>}</td>
                        <td>
                            <p-tag [value]="libelleFiche(f.etat)" [severity]="severiteFiche(f.etat)"></p-tag>
                            @if (f.etat === 'ECARTEE') {<div class="text-xs text-gray-600 mt-1">{{ f.motifEcartLibelle }}{{ f.commentaireEcart ? ' — ' + f.commentaireEcart : '' }}</div>}
                        </td>
                        <td>{{ f.saisiPar }}</td>
                        <td class="whitespace-nowrap text-right">
                            @if (f.etat === 'A_VALIDER') {
                            <a pButton class="p-button-sm p-button-outlined mr-1" icon="pi pi-check" label="Contrôler et valider" [routerLink]="['/dashboards/correction-en-attente/detail', f.codCliente]" [queryParams]="retourLot"
                                pTooltip="À utiliser quand l'agent est seul sur son point de service : une correction n'est pas validée par celui qui l'a saisie"></a>
                            }
                            @if (f.etat !== 'VALIDEE' && f.etat !== 'ECARTEE') {
                            <button pButton type="button" class="p-button-sm p-button-text p-button-secondary" icon="pi pi-sign-out" label="Écarter" (click)="ouvrirEcart(f)"></button>
                            }
                        </td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage"><tr><td colspan="7" class="text-center text-gray-500 py-4">Aucune fiche pour ce filtre</td></tr></ng-template>
            </p-table>
            }

            <!-- ============ Aucun lot en cours : l'import est ouvert ============ -->
            @if (!chargement() && !lot() && !erreur()) {
            <div class="p-4 rounded-lg border border-green-200 bg-green-50 mb-4">
                <p class="mt-0"><i class="pi pi-unlock mr-2"></i><b>Aucun lot en cours : vous pouvez importer.</b>
                    Déposez la liste Excel des personnes physiques à corriger de votre agence, au format décrit ci-dessus.</p>
                <div class="flex flex-wrap items-center gap-3">
                    <input #champFichier type="file" accept=".xlsx,.xls" (change)="choisir($event)" />
                    <button pButton type="button" icon="pi pi-search" label="Analyser le fichier" [disabled]="!fichier" [loading]="analyse()" (click)="analyser()"></button>
                </div>
                @if (analyse()) {
                <p class="mb-0 mt-3 text-sm text-gray-700">Chaque numéro est vérifié dans SAF : l'analyse d'un gros fichier peut prendre une à deux minutes.</p>
                }
            </div>

            @if (rapport(); as r) {
            <div class="p-4 rounded-lg border border-gray-200 mb-4">
                <h3 class="text-base font-semibold mt-0">Compte rendu de « {{ r.nomFichier }} »</h3>
                <!-- digi juge chaque membre sur sa fiche SAF : fichier non filtré ou SAF illisible, le DA le lit ici -->
                @if (r.avertissement) {
                <div class="mb-3 p-3 rounded border border-orange-300 bg-orange-50 text-orange-900">
                    <i class="pi pi-exclamation-triangle mr-2"></i>{{ r.avertissement }}
                </div>
                } @else if (r.controleSaf) {
                <p class="text-sm text-gray-600 mb-3"><i class="pi pi-check-circle mr-1 text-green-600"></i>Chaque membre a été contrôlé sur sa fiche SAF : seuls ceux réellement en anomalie sont retenus.</p>
                }
                <div class="flex flex-wrap gap-x-8 gap-y-2 mb-3">
                    <div><b>{{ r.nbLignes }}</b> ligne(s) lues</div>
                    <div class="text-green-700"><b>{{ r.acceptees.length }}</b> acceptée(s)</div>
                    <div [class.text-red-600]="r.refusees.length > 0"><b>{{ r.refusees.length }}</b> refusée(s)</div>
                    @if (r.controleSaf) {
                    <div [class.text-orange-700]="r.nbConformes > 0"><b>{{ r.nbConformes }}</b> conforme(s) dans SAF, écartée(s)</div>
                    }
                    <div><b>{{ r.nbDoublons }}</b> doublon(s) ignoré(s)</div>
                    <div><b>{{ sousReserve() }}</b> acceptée(s) sous réserve (SAF n'a pas répondu)</div>
                    <div><b>{{ dejaEnCours() }}</b> déjà en cours de correction dans digi</div>
                    <div [class.text-orange-700]="reprises().length > 0"><b>{{ reprises().length }}</b> reprise(s) : déjà corrigé(s), encore en anomalie</div>
                </div>
                @if (reprises().length) {
                <p class="mb-1 font-semibold">Reprises — membres déjà corrigés que le fichier montre encore en anomalie :</p>
                <p-table [value]="reprises()" styleClass="p-datatable-sm mb-3" [paginator]="reprises().length > 10" [rows]="10">
                    <ng-template pTemplate="header"><tr><th>Membre</th><th>Nom</th><th>Point de service</th><th>Corrigé le</th><th>Anomalie restante</th></tr></ng-template>
                    <ng-template pTemplate="body" let-a>
                        <tr><td class="font-mono">{{ a.codCliente }}</td><td>{{ a.nom }}</td><td>{{ a.pointVente }}</td><td>{{ date(a.corrigeLe) }}</td><td>{{ a.observation }}</td></tr>
                    </ng-template>
                </p-table>
                }
                @if (repartition().length) {
                <p class="mb-1 font-semibold">Répartition par point de service :</p>
                <div class="flex flex-wrap gap-2 mb-3">
                    @for (p of repartition(); track p.code) {
                    <span class="px-2 py-1 rounded bg-gray-100 text-sm">{{ p.libelle }} ({{ p.code }}) : <b>{{ p.nb }}</b></span>
                    }
                </div>
                }
                @if (r.refusees.length) {
                <div class="flex items-center gap-3 mb-1">
                    <span class="font-semibold">Lignes refusées</span>
                    <button pButton type="button" icon="pi pi-download" label="Télécharger" class="p-button-text p-button-sm" (click)="telechargerRefusees()"></button>
                </div>
                <p-table [value]="r.refusees" styleClass="p-datatable-sm mb-3" [paginator]="r.refusees.length > 10" [rows]="10">
                    <ng-template pTemplate="header"><tr><th style="width: 90px">Ligne</th><th>Valeur lue</th><th>Motif du refus</th></tr></ng-template>
                    <ng-template pTemplate="body" let-x><tr><td>{{ x.ligne }}</td><td class="font-mono">{{ x.valeur }}</td><td>{{ x.motif }}</td></tr></ng-template>
                </p-table>
                }
                @if (r.blocage) {
                <div class="p-3 rounded border border-orange-300 bg-orange-50 text-orange-900">{{ r.blocage }}</div>
                } @else {
                <button pButton type="button" icon="pi pi-check" label="Confirmer l'import" [loading]="importEnCours()" (click)="confirmer()"></button>
                <span class="ml-3 text-sm text-gray-600">La confirmation crée le lot, prévient les agents et fait partir le compteur de jours.</span>
                }
            </div>
            }
            }

            <!-- ============ Les lots passés ============ -->
            @if (historique().length) {
            <h3 class="text-base font-semibold">Lots de l'agence</h3>
            <p-table [value]="historique()" styleClass="p-datatable-sm">
                <ng-template pTemplate="header"><tr><th>Importé le</th><th>Par</th><th>Fichier</th><th class="text-right">Fiches</th><th class="text-right">Refusées à l'import</th><th>Statut</th><th>Terminé le</th></tr></ng-template>
                <ng-template pTemplate="body" let-h>
                    <tr>
                        <td>{{ date(h.dateImport) }}</td>
                        <td>{{ h.importeParNom }}</td>
                        <td>{{ h.nomFichier }}</td>
                        <td class="text-right">{{ h.nbAcceptees }}</td>
                        <td class="text-right">{{ h.nbRefusees }}</td>
                        <td><p-tag [value]="h.statut === 'TERMINE' ? 'Terminé' : 'En cours'" [severity]="h.statut === 'TERMINE' ? 'success' : 'info'"></p-tag></td>
                        <td>{{ date(h.dateFin) }}</td>
                    </tr>
                </ng-template>
            </p-table>
            }
        </div>

        <p-dialog header="Écarter une fiche du lot" [(visible)]="ecartVisible" [modal]="true" [style]="{ width: '34rem' }">
            @if (ficheAEcarter) {
            <p class="mt-0"><b>{{ ficheAEcarter.nomMembre }}</b> · {{ ficheAEcarter.codCliente }}</p>
            <p class="text-sm text-gray-700">Une fiche écartée sort du lot sans être corrigée : réservez ce geste aux cas qu'aucune correction ne peut régler. Chaque écart reste visible dans le suivi.</p>
            <label class="font-semibold block mb-1">Motif *</label>
            <p-select [options]="motifs()" [(ngModel)]="motifEcart" optionLabel="libelle" optionValue="code" placeholder="Choisir le motif" [style]="{ width: '100%' }" appendTo="body"></p-select>
            <label class="font-semibold block mb-1 mt-3">Précision</label>
            <textarea pTextarea [(ngModel)]="commentaireEcart" rows="2" maxlength="300" class="w-full"></textarea>
            }
            <ng-template pTemplate="footer">
                <button pButton type="button" label="Annuler" class="p-button-text" (click)="ecartVisible = false"></button>
                <button pButton type="button" label="Écarter la fiche" icon="pi pi-sign-out" [disabled]="!motifEcart" [loading]="ecartEnCours()" (click)="ecarter()"></button>
            </ng-template>
        </p-dialog>
    `
})
export class CorrectionsImportComponent implements OnInit {
    private userService = inject(UserService);
    private destroyRef = inject(DestroyRef);
    private messageService = inject(MessageService);
    private confirmationService = inject(ConfirmationService);

    chargement = signal(false);
    erreur = signal<string | null>(null);
    lot = signal<any | null>(null);
    total = signal<any | null>(null);
    blocage = signal<string | null>(null);
    scoreDa = signal<any | null>(null);
    parPs = signal<any[]>([]);
    historique = signal<any[]>([]);
    motifs = signal<{ code: string; libelle: string }[]>([]);
    plafond = signal<number>(1000);

    fiches = signal<any[]>([]);
    fichesFiltrees = signal<any[]>([]);
    optionsPs = signal<{ label: string; value: string | null }[]>([{ label: 'Tous les points de service', value: null }]);
    filtreEtat: string | null = 'RESTANTES';
    filtrePs: string | null = null;
    recherche = '';
    readonly optionsEtat = [
        { label: 'Fiches restantes', value: 'RESTANTES' },
        { label: 'Toutes les fiches', value: null },
        { label: 'À corriger', value: 'A_CORRIGER' },
        { label: 'Corrigées, à valider', value: 'A_VALIDER' },
        { label: 'Rejetées, à reprendre', value: 'REJETEE' },
        { label: 'Validées dans SAF', value: 'VALIDEE' },
        { label: 'Écartées', value: 'ECARTEE' }
    ];

    fichier: File | null = null;
    analyse = signal(false);
    importEnCours = signal(false);
    rapport = signal<any | null>(null);
    sousReserve = signal(0);
    dejaEnCours = signal(0);
    reprises = signal<any[]>([]);
    repartition = signal<{ code: string; libelle: string; nb: number }[]>([]);

    ecartVisible = false;
    ficheAEcarter: any | null = null;
    motifEcart: string | null = null;
    commentaireEcart = '';
    ecartEnCours = signal(false);


    /** Constante : un objet créé dans le gabarit changerait de référence à chaque passe de détection. */
    readonly retourLot = { retour: 'lot' };
    readonly date = dateFr;
    readonly severiteFiche = severiteFiche;
    readonly severiteLot = severiteLot;
    libelleFiche = (e: string) => LIBELLES_FICHE[e] || e;
    libelleLot = (e: string) => LIBELLES_LOT[e] || e || '';

    ngOnInit(): void {
        this.charger();
    }

    charger(): void {
        this.chargement.set(true);
        this.erreur.set(null);
        this.userService
            .monLotCorrections$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    const m = (r.data as any)?.monLot || {};
                    this.lot.set(m.lot || null);
                    this.total.set(m.total || null);
                    this.blocage.set(m.blocage || null);
                    this.scoreDa.set(m.scoreDa || null);
                    this.parPs.set(m.parPointDeService || []);
                    this.historique.set(m.historique || []);
                    this.motifs.set(m.motifsEcart || []);
                    this.plafond.set(m.plafond || 1000);
                    this.optionsPs.set([{ label: 'Tous les points de service', value: null }, ...(m.parPointDeService || []).map((p: any) => ({ label: `${p.libelle} (${p.cle})`, value: p.cle }))]);
                    this.chargement.set(false);
                    if (m.lot) {
                        this.chargerFiches(m.lot.id);
                    } else {
                        this.fiches.set([]);
                        this.fichesFiltrees.set([]);
                    }
                },
                error: (e) => {
                    this.chargement.set(false);
                    this.erreur.set(typeof e === 'string' ? e : e?.message || "Impossible de lire le lot de l'agence");
                }
            });
    }

    private chargerFiches(lotId: number): void {
        this.userService
            .fichesLotCorrections$(lotId)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.fiches.set((r.data as any)?.fiches || []);
                    this.filtrer();
                },
                error: () => this.messageService.add({ severity: 'error', summary: 'Fiches indisponibles', detail: 'Impossible de lire les fiches du lot ; réessayez.', life: 6000 })
            });
    }

    filtrerPs(code: string): void {
        this.filtrePs = code;
        this.filtrer();
    }

    filtrer(): void {
        const texte = this.recherche.trim().toLowerCase();
        this.fichesFiltrees.set(
            this.fiches().filter(
                (f) =>
                    (this.filtreEtat == null || (this.filtreEtat === 'RESTANTES' ? f.etat !== 'VALIDEE' && f.etat !== 'ECARTEE' : f.etat === this.filtreEtat)) &&
                    (this.filtrePs == null || f.codePs === this.filtrePs) &&
                    (!texte || String(f.codCliente).includes(texte) || String(f.nomMembre || '').toLowerCase().includes(texte))
            )
        );
    }

    choisir(evenement: Event): void {
        const champ = evenement.target as HTMLInputElement;
        this.fichier = champ.files && champ.files.length ? champ.files[0] : null;
        this.rapport.set(null);
    }

    analyser(): void {
        if (!this.fichier) return;
        this.analyse.set(true);
        this.rapport.set(null);
        this.userService
            .analyserLotCorrections$(this.fichier)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    const rapport = (r.data as any)?.rapport;
                    const acceptees: any[] = rapport?.acceptees || [];
                    this.sousReserve.set(acceptees.filter((a) => !a.safVerifie).length);
                    this.dejaEnCours.set(acceptees.filter((a) => a.correctionEnCours).length);
                    this.reprises.set(acceptees.filter((a) => a.reprise));
                    const parPs = new Map<string, { code: string; libelle: string; nb: number }>();
                    for (const a of acceptees) {
                        const p = parPs.get(a.codePs) || { code: a.codePs, libelle: a.pointVente || a.codePs, nb: 0 };
                        p.nb++;
                        parPs.set(a.codePs, p);
                    }
                    this.repartition.set([...parPs.values()].sort((x, y) => y.nb - x.nb));
                    this.rapport.set(rapport);
                    this.analyse.set(false);
                },
                error: (e) => {
                    this.analyse.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Analyse impossible', detail: typeof e === 'string' ? e : e?.message || 'Fichier refusé', life: 9000 });
                }
            });
    }

    telechargerRefusees(): void {
        const r = this.rapport();
        if (!r) return;
        telechargerCsv(
            'lignes_refusees.csv',
            ['Ligne', 'Valeur lue', 'Motif du refus'],
            r.refusees.map((x: any) => [x.ligne, x.valeur, x.motif])
        );
    }

    confirmer(): void {
        const r = this.rapport();
        if (!this.fichier || !r) return;
        this.confirmationService.confirm({
            header: "Confirmer l'import",
            message: `Créer un lot de ${r.acceptees.length} fiche(s) ? Vous ne pourrez plus importer tant que ce lot ne sera pas terminé.`,
            acceptLabel: 'Oui, créer le lot',
            rejectLabel: 'Annuler',
            accept: () => {
                this.importEnCours.set(true);
                this.userService
                    .importerLotCorrections$(this.fichier!)
                    .pipe(takeUntilDestroyed(this.destroyRef))
                    .subscribe({
                        next: (rep: IResponse) => {
                            this.importEnCours.set(false);
                            this.rapport.set(null);
                            this.fichier = null;
                            this.messageService.add({ severity: 'success', summary: 'Lot créé', detail: rep.message || '', life: 8000 });
                            this.charger();
                        },
                        error: (e) => {
                            this.importEnCours.set(false);
                            this.messageService.add({ severity: 'error', summary: 'Import refusé', detail: typeof e === 'string' ? e : e?.message || 'Import refusé', life: 9000 });
                        }
                    });
            }
        });
    }


    ouvrirEcart(fiche: any): void {
        this.ficheAEcarter = fiche;
        this.motifEcart = null;
        this.commentaireEcart = '';
        this.ecartVisible = true;
    }

    ecarter(): void {
        if (!this.ficheAEcarter || !this.motifEcart) return;
        this.ecartEnCours.set(true);
        this.userService
            .ecarterFicheLot$(this.ficheAEcarter.id, this.motifEcart, this.commentaireEcart)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: () => {
                    this.ecartEnCours.set(false);
                    this.ecartVisible = false;
                    this.messageService.add({ severity: 'success', summary: 'Fiche écartée', detail: 'La fiche est sortie du lot.', life: 5000 });
                    this.charger();
                },
                error: (e) => {
                    this.ecartEnCours.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Écart refusé', detail: typeof e === 'string' ? e : e?.message || 'Écart refusé', life: 8000 });
                }
            });
    }
}
