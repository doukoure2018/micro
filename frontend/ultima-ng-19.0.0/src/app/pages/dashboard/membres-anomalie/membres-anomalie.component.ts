import { FiltresMembresAnomalie, GroupeMembreAnomalie, LigneMembreAnomalie, SituationMembresAnomalie, VerificationMembresAnomalie } from '@/interface/membre-anomalie';
import { IResponse } from '@/interface/response';
import { UserService } from '@/service/user.service';
import { CommonModule } from '@angular/common';
import { HttpResponse } from '@angular/common/http';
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
import { ToggleSwitchModule } from 'primeng/toggleswitch';
import { TooltipModule } from 'primeng/tooltip';

/**
 * Page « Membres en anomalie » (V233, lot 2).
 *
 * Chaque matin, digi lit dans la sauvegarde SAF les personnes physiques créées depuis le
 * 04/12/2026 et retient celles dont la fiche ne respecte pas les critères de la BI. Cette page
 * montre le journal de ces relevés : ce qui reste à corriger, depuis quand, par qui le membre a
 * été créé, et ce qui a été corrigé.
 *
 * Elle ne lit pas SAF et ne modifie rien : la correction se fait dans SAF, le relevé du lendemain
 * la constate. Le DA et le RA voient leur agence, le DR sa délégation, les directions le réseau.
 */
@Component({
    selector: 'app-membres-anomalie',
    standalone: true,
    imports: [CommonModule, FormsModule, ButtonModule, InputTextModule, SelectModule, TableModule, TabsModule, TagModule, ToastModule, ToggleSwitchModule, TooltipModule],
    providers: [MessageService],
    template: `
        <p-toast></p-toast>
        <div class="card">
            <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                <h2 class="text-xl font-bold m-0">Membres en anomalie</h2>
                <div class="flex items-center gap-2">
                    <button pButton icon="pi pi-refresh" class="p-button-text" (click)="charger()" [loading]="loading()"></button>
                    <button
                        pButton
                        icon="pi pi-database"
                        label="Vérifier dans SAF"
                        class="p-button-outlined"
                        [loading]="verificationEnCours()"
                        [disabled]="!d()?.nbOuvertes"
                        (click)="verifierTout()"
                        pTooltip="Relit maintenant dans SAF production toutes les fiches en anomalie de votre périmètre : celles qui ont été corrigées sortent tout de suite de la liste, sans attendre la sauvegarde de demain"
                        tooltipPosition="bottom"
                    ></button>
                    <button pButton icon="pi pi-file-excel" label="Exporter" class="p-button-success p-button-outlined" [loading]="exportEnCours()" (click)="exporter()"></button>
                </div>
            </div>
            <p class="text-sm text-gray-500 mb-3">
                Personnes physiques créées dans SAF depuis le {{ d()?.depuis | date: 'dd/MM/yyyy' }} dont la fiche est incomplète ou incohérente, avec l'usager qui a créé le membre. La correction se fait dans SAF — digi lit la sauvegarde, il n'y
                écrit pas : une fiche corrigée aujourd'hui quitte la liste demain, ou tout de suite avec « Vérifier dans SAF » (lecture de la production).
                @if (d(); as x) {
                    <span
                        >Périmètre : <b>{{ x.portee }}</b
                        >.</span
                    >
                    <span *ngIf="x.dernierReleveAt">
                        Dernier relevé le {{ x.dernierReleveAt | date: 'dd/MM/yyyy à HH:mm' }}<span *ngIf="x.dateCopie">, données SAF du {{ x.dateCopie | date: 'dd/MM/yyyy à HH:mm' }}</span
                        >.</span
                    >
                }
            </p>

            @if (d(); as x) {
                <div *ngIf="x.sauvegardeNonRenouvelee" class="p-3 mb-3 rounded bg-orange-50 text-orange-800 text-sm">
                    <i class="pi pi-exclamation-triangle mr-2"></i>La sauvegarde SAF n'a pas été renouvelée au dernier passage : la liste ci-dessous est celle du dernier relevé abouti.
                </div>

                <div class="grid grid-cols-2 md:grid-cols-4 gap-3 mb-4">
                    <div class="border rounded p-3 border-red-300">
                        <div class="text-xs text-gray-500 uppercase">À corriger</div>
                        <div class="text-xl font-bold text-red-600">{{ x.nbOuvertes | number }}</div>
                        <div class="text-xs text-gray-500">fiches en anomalie</div>
                    </div>
                    <div class="border rounded p-3">
                        <div class="text-xs text-gray-500 uppercase">Nouvelles</div>
                        <div class="text-xl font-bold">{{ x.nbNouvelles | number }}</div>
                        <div class="text-xs text-gray-500">entrées au dernier relevé</div>
                    </div>
                    <div class="border rounded p-3">
                        <div class="text-xs text-gray-500 uppercase">La plus ancienne</div>
                        <div class="text-xl font-bold" [class.text-red-600]="x.plusAncienJours >= 7">{{ x.plusAncienJours }} j</div>
                        <div class="text-xs text-gray-500">depuis son premier signalement</div>
                    </div>
                    <div class="border rounded p-3">
                        <div class="text-xs text-gray-500 uppercase">Corrigées en 30 jours</div>
                        <div class="text-xl font-bold text-green-700">{{ x.nbCorrigees30j | number }}</div>
                        <div class="text-xs text-gray-500">
                            <span *ngIf="x.delaiMoyenJours !== null">délai moyen {{ x.delaiMoyenJours | number: '1.0-1' }} j</span>
                            <span *ngIf="x.delaiMoyenJours === null">aucune correction constatée</span>
                            <span *ngIf="x.nbDisparues30j > 0" pTooltip="Membres que SAF ne rend plus : supprimés ou sortis du périmètre, pas corrigés"> · {{ x.nbDisparues30j }} disparue(s)</span>
                        </div>
                    </div>
                </div>

                <p-tabs value="0">
                    <p-tablist>
                        <p-tab value="0">Par point de service</p-tab>
                        <p-tab value="1">Par usager</p-tab>
                        <p-tab value="2">Par anomalie</p-tab>
                        <p-tab value="3">Relevés</p-tab>
                    </p-tablist>
                    <p-tabpanels>
                        <p-tabpanel value="0">
                            <p class="text-sm text-gray-500 mb-2">Le point de service du membre. Cliquez une ligne pour filtrer la liste.</p>
                            <ng-container [ngTemplateOutlet]="synthese" [ngTemplateOutletContext]="{ lignes: x.parPointService, colonne: 'Point de service', mode: 'agence' }"></ng-container>
                        </p-tabpanel>
                        <p-tabpanel value="1">
                            <p class="text-sm text-gray-500 mb-2">L'usager du compte le plus ancien du membre, c'est-à-dire du compte ouvert à sa création. Les codes « CRG… » sont des kiosques.</p>
                            <ng-container [ngTemplateOutlet]="synthese" [ngTemplateOutletContext]="{ lignes: x.parUsager, colonne: 'Usager SAF', mode: 'creePar' }"></ng-container>
                        </p-tabpanel>
                        <p-tabpanel value="2">
                            <p class="text-sm text-gray-500 mb-2">Une fiche qui cumule deux anomalies compte dans les deux lignes.</p>
                            <ng-container [ngTemplateOutlet]="synthese" [ngTemplateOutletContext]="{ lignes: x.parAnomalie, colonne: 'Anomalie', mode: 'anomalie' }"></ng-container>
                        </p-tabpanel>
                        <p-tabpanel value="3">
                            <p class="text-sm text-gray-500 mb-2">Les dix derniers passages, sur tout le réseau. Un relevé par sauvegarde : si elle n'est pas renouvelée, aucune liste n'est produite.</p>
                            <p-table [value]="x.releves" styleClass="p-datatable-sm" responsiveLayout="scroll">
                                <ng-template pTemplate="header">
                                    <tr>
                                        <th>Relevé</th>
                                        <th>Données SAF du</th>
                                        <th>Résultat</th>
                                        <th class="text-right">Membres contrôlés</th>
                                        <th class="text-right">En anomalie</th>
                                        <th class="text-right">Nouveaux</th>
                                        <th class="text-right">Corrigés</th>
                                    </tr>
                                </ng-template>
                                <ng-template pTemplate="body" let-r>
                                    <tr>
                                        <td>{{ r.releveAt | date: 'dd/MM/yyyy HH:mm' }}</td>
                                        <td>{{ r.dateCopie | date: 'dd/MM/yyyy HH:mm' }}</td>
                                        <td><p-tag [value]="r.statut === 'FAIT' ? 'Relevé fait' : 'Sauvegarde non renouvelée'" [severity]="r.statut === 'FAIT' ? 'success' : 'warn'"></p-tag></td>
                                        <td class="text-right">{{ r.nbLus | number }}</td>
                                        <td class="text-right">{{ r.nbAnomalies | number }}</td>
                                        <td class="text-right">{{ r.nbNouveaux | number }}</td>
                                        <td class="text-right">{{ r.nbCorriges | number }}</td>
                                    </tr>
                                </ng-template>
                                <ng-template pTemplate="emptymessage">
                                    <tr>
                                        <td colspan="7" class="text-center text-gray-500 py-4">Aucun relevé pour l'instant.</td>
                                    </tr>
                                </ng-template>
                            </p-table>
                        </p-tabpanel>
                    </p-tabpanels>
                </p-tabs>

                <ng-template #synthese let-lignes="lignes" let-colonne="colonne" let-mode="mode">
                    <p-table [value]="lignes" styleClass="p-datatable-sm" [paginator]="lignes.length > 15" [rows]="15" responsiveLayout="scroll">
                        <ng-template pTemplate="header">
                            <tr>
                                <th>{{ colonne }}</th>
                                <th class="text-right">En anomalie</th>
                                <th class="text-right">dont nouvelles</th>
                                <th class="text-right">La plus ancienne</th>
                            </tr>
                        </ng-template>
                        <ng-template pTemplate="body" let-l>
                            <tr class="cursor-pointer" [class.bg-blue-50]="estFiltre(mode, l)" (click)="filtrerPar(mode, l)">
                                <td>
                                    {{ l.libelle }}
                                    <span *ngIf="mode !== 'anomalie' && l.cle !== l.libelle" class="block text-xs text-gray-500">{{ l.cle }}</span>
                                </td>
                                <td class="text-right font-semibold text-red-600">{{ l.nb | number }}</td>
                                <td class="text-right">{{ l.nbNouveaux | number }}</td>
                                <td class="text-right" [class.text-red-600]="l.plusAncienJours >= 7">{{ l.plusAncienJours }} j</td>
                            </tr>
                        </ng-template>
                        <ng-template pTemplate="emptymessage">
                            <tr>
                                <td colspan="4" class="text-center text-gray-500 py-4">Aucune fiche en anomalie.</td>
                            </tr>
                        </ng-template>
                    </p-table>
                </ng-template>

                <div class="flex flex-wrap gap-3 items-center mt-4 mb-2">
                    <p-select [options]="etatOptions" [(ngModel)]="etat" optionLabel="label" optionValue="value" styleClass="w-56" appendTo="body" (onChange)="charger()"></p-select>
                    <p-select [options]="anomalieOptions" [(ngModel)]="anomalie" optionLabel="label" optionValue="value" placeholder="Toutes les anomalies" [showClear]="true" styleClass="w-72" appendTo="body" (onChange)="charger()"></p-select>
                    <input pInputText type="text" [(ngModel)]="agence" placeholder="Point de service" class="w-36" (keyup.enter)="charger()" />
                    <input pInputText type="text" [(ngModel)]="creePar" placeholder="Usager" class="w-36" (keyup.enter)="charger()" />
                    <input pInputText type="text" [(ngModel)]="recherche" placeholder="Membre, nom ou usager" class="w-64" (keyup.enter)="charger()" />
                    <button pButton icon="pi pi-search" class="p-button-outlined" (click)="charger()"></button>
                    <button pButton icon="pi pi-times" label="Effacer" class="p-button-text" (click)="effacer()"></button>
                    <div class="flex items-center gap-2 ml-auto">
                        <p-toggleswitch [(ngModel)]="tout" (onChange)="charger()"></p-toggleswitch>
                        <span class="text-sm" pTooltip="Par défaut, les fiches corrigées ne remontent qu'à 90 jours">Tout l'historique</span>
                    </div>
                </div>

                <div *ngIf="derniereVerification() as v" class="p-3 mb-3 rounded text-sm" [ngClass]="v.corrigees > 0 ? 'bg-green-50 text-green-800' : 'bg-blue-50 text-blue-800'">
                    <i class="pi pi-database mr-2"></i>{{ v.message }}
                    <span *ngIf="v.dateLecture"> Lecture de SAF production le {{ v.dateLecture | date: 'dd/MM/yyyy à HH:mm' }}.</span>
                </div>

                <p class="text-sm mb-2">{{ x.message }}</p>

                <p-table
                    [value]="x.lignes"
                    [loading]="loading()"
                    styleClass="p-datatable-sm"
                    [paginator]="x.lignes.length > 25"
                    [rows]="25"
                    [rowsPerPageOptions]="[25, 50, 100]"
                    responsiveLayout="scroll"
                    currentPageReportTemplate="{first} à {last} sur {totalRecords}"
                    [showCurrentPageReport]="true"
                >
                    <ng-template pTemplate="header">
                        <tr>
                            <th>Point de service</th>
                            <th>Membre</th>
                            <th>Adhésion</th>
                            <th>Anomalies</th>
                            <th>Créé par</th>
                            <th>Signalé le</th>
                            <th>État</th>
                            <th></th>
                        </tr>
                    </ng-template>
                    <ng-template pTemplate="body" let-l>
                        <tr [class.text-gray-500]="l.corrigeAt">
                            <td>
                                {{ l.desAgence || l.codAgence }}<span *ngIf="l.desAgence" class="block text-xs text-gray-500">{{ l.codAgence }}</span>
                            </td>
                            <td>
                                {{ l.nomCliente || '—' }}
                                <span class="block text-xs text-gray-500 font-mono">{{ l.codCliente }}</span>
                            </td>
                            <td>{{ l.dateAdhesion | date: 'dd/MM/yyyy' }}</td>
                            <td>
                                <div class="flex flex-wrap gap-1">
                                    <p-tag *ngFor="let a of l.anomaliesLibelles" [value]="a" [severity]="l.corrigeAt ? 'secondary' : 'danger'"></p-tag>
                                </div>
                            </td>
                            <td>
                                <span *ngIf="l.creePar">
                                    {{ l.nomCreePar || l.creePar }}
                                    <span class="block text-xs text-gray-500">{{ l.creePar }}</span>
                                    <span *ngIf="l.sourceCreateur === 'PIECE'" class="block text-xs text-orange-600" pTooltip="Le membre n'a aucun compte : l'usager est celui qui a saisi sa pièce d'identité">saisie de la pièce, aucun compte</span>
                                    <span *ngIf="l.usagerAutrePointService" class="block text-xs text-orange-600">usager du point de service {{ l.agenceUsager }}</span>
                                </span>
                                <span *ngIf="!l.creePar" class="text-gray-400 italic">inconnu : aucun compte</span>
                            </td>
                            <td>
                                {{ l.detecteAt | date: 'dd/MM/yyyy' }}
                                <p-tag *ngIf="l.nouveau" value="nouveau" severity="info" styleClass="ml-1"></p-tag>
                            </td>
                            <td>
                                <span *ngIf="!l.corrigeAt" class="font-semibold" [class.text-red-600]="l.jours >= 7">{{ l.jours === 0 ? "aujourd'hui" : 'depuis ' + l.jours + ' j' }}</span>
                                <span *ngIf="!l.corrigeAt && l.verifieProdAt" class="block text-xs text-gray-500" [pTooltip]="l.verifiePar ? 'Vérifié par ' + l.verifiePar : ''"
                                    >toujours en anomalie dans SAF le {{ l.verifieProdAt | date: 'dd/MM HH:mm' }}</span
                                >
                                <span *ngIf="l.corrigeAt && l.fermetureMotif === 'CORRIGE'" class="text-green-700">
                                    Corrigé le {{ l.corrigeAt | date: 'dd/MM/yyyy' }}
                                    <span class="block text-xs">en {{ l.jours }} j</span>
                                    <span *ngIf="l.verifieProdAt && l.verifieProdAt === l.corrigeAt" class="block text-xs" [pTooltip]="l.verifiePar ? 'Vérifié par ' + l.verifiePar : ''">constaté dans SAF production</span>
                                </span>
                                <span *ngIf="l.corrigeAt && l.fermetureMotif !== 'CORRIGE'" pTooltip="SAF ne rend plus ce membre : supprimé ou sorti du périmètre">
                                    N'est plus lu dans SAF
                                    <span class="block text-xs">depuis le {{ l.corrigeAt | date: 'dd/MM/yyyy' }}</span>
                                </span>
                            </td>
                            <td>
                                <button
                                    *ngIf="!l.corrigeAt"
                                    pButton
                                    icon="pi pi-database"
                                    class="p-button-text p-button-sm"
                                    [loading]="verificationLigne() === l.id"
                                    [disabled]="verificationEnCours() || verificationLigne() !== null"
                                    (click)="verifierUne(l)"
                                    pTooltip="Vérifier cette fiche dans SAF production"
                                ></button>
                            </td>
                        </tr>
                    </ng-template>
                    <ng-template pTemplate="emptymessage">
                        <tr>
                            <td colspan="8" class="text-center text-gray-500 py-4">Aucune fiche pour ces critères.</td>
                        </tr>
                    </ng-template>
                </p-table>
            }
        </div>
    `
})
export class MembresAnomalieComponent implements OnInit {
    private readonly userService = inject(UserService);
    private readonly messageService = inject(MessageService);
    private readonly destroyRef = inject(DestroyRef);

    readonly d = signal<SituationMembresAnomalie | null>(null);
    readonly loading = signal(false);
    readonly exportEnCours = signal(false);
    readonly verificationEnCours = signal(false);
    readonly verificationLigne = signal<number | null>(null);
    readonly derniereVerification = signal<VerificationMembresAnomalie | null>(null);

    etat: string = 'OUVERTES';
    agence: string | null = null;
    creePar: string | null = null;
    anomalie: string | null = null;
    recherche: string | null = null;
    tout = false;

    // Tableaux fixes : jamais de liste fabriquée dans un binding (la page se figerait).
    readonly etatOptions = [
        { label: 'En anomalie', value: 'OUVERTES' },
        { label: 'Corrigées', value: 'CORRIGEES' },
        { label: 'Toutes', value: 'TOUTES' }
    ];

    readonly anomalieOptions = [
        { label: "Date d'expiration de la pièce", value: 'EXPIRATION' },
        { label: "Aucune pièce d'identité", value: 'PIECE' },
        { label: 'Numéro de la pièce', value: 'NUMERO_PIECE' },
        { label: "Secteur d'activité", value: 'SECTEUR' },
        { label: 'Profession', value: 'PROFESSION' },
        { label: 'Date de naissance absente', value: 'NAISSANCE' },
        { label: 'Date de naissance invraisemblable', value: 'AGE' },
        { label: 'Téléphone (9 chiffres attendus)', value: 'TELEPHONE' },
        { label: 'Nom absent', value: 'NOM' },
        { label: 'Chiffres dans le nom', value: 'NOM_CHIFFRES' }
    ];

    ngOnInit(): void {
        this.charger();
    }

    charger(): void {
        this.loading.set(true);
        this.userService
            .getMembresAnomalie$(this.filtres())
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.d.set(((r.data as any)?.situation as SituationMembresAnomalie) || null);
                    this.loading.set(false);
                },
                error: (err) => {
                    this.loading.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Membres en anomalie', detail: err || 'Lecture impossible', life: 6000 });
                }
            });
    }

    /** Un second clic sur la même ligne retire le filtre. */
    filtrerPar(mode: string, g: GroupeMembreAnomalie): void {
        if (mode === 'agence') {
            this.agence = this.agence === g.cle ? null : g.cle;
        } else if (mode === 'creePar') {
            this.creePar = this.creePar === g.cle ? null : g.cle;
        } else {
            this.anomalie = this.anomalie === g.cle ? null : g.cle;
        }
        this.charger();
    }

    estFiltre(mode: string, g: GroupeMembreAnomalie): boolean {
        if (mode === 'agence') return this.agence === g.cle;
        if (mode === 'creePar') return this.creePar === g.cle;
        return this.anomalie === g.cle;
    }

    effacer(): void {
        this.etat = 'OUVERTES';
        this.agence = null;
        this.creePar = null;
        this.anomalie = null;
        this.recherche = null;
        this.tout = false;
        this.charger();
    }

    exporter(): void {
        this.exportEnCours.set(true);
        this.userService
            .exportMembresAnomalie$(this.filtres())
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (reponse: HttpResponse<Blob>) => {
                    this.exportEnCours.set(false);
                    const disposition = reponse.headers.get('Content-Disposition') || '';
                    const nom = /filename="?([^";]+)"?/.exec(disposition)?.[1] || 'Membres_en_anomalie.xlsx';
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

    /** Toutes les fiches ouvertes du périmètre, relues dans SAF production (V234). */
    verifierTout(): void {
        this.verificationEnCours.set(true);
        this.userService
            .verifierMembresAnomalie$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.verificationEnCours.set(false);
                    this.apresVerification(r);
                },
                error: (err) => {
                    this.verificationEnCours.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Vérification dans SAF', detail: err || 'Vérification impossible', life: 8000 });
                }
            });
    }

    verifierUne(l: LigneMembreAnomalie): void {
        this.verificationLigne.set(l.id);
        this.userService
            .verifierMembreAnomalie$(l.id)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.verificationLigne.set(null);
                    this.apresVerification(r);
                },
                error: (err) => {
                    this.verificationLigne.set(null);
                    this.messageService.add({ severity: 'error', summary: 'Vérification dans SAF', detail: err || 'Vérification impossible', life: 8000 });
                }
            });
    }

    private apresVerification(r: IResponse): void {
        const v = (r.data as any)?.verification as VerificationMembresAnomalie | undefined;
        if (v) {
            this.derniereVerification.set(v);
            this.messageService.add({ severity: v.corrigees > 0 ? 'success' : 'info', summary: 'Vérification dans SAF', detail: v.message, life: 8000 });
        }
        this.charger();
    }

    private filtres(): FiltresMembresAnomalie {
        return { etat: this.etat, agence: this.agence, creePar: this.creePar, anomalie: this.anomalie, recherche: this.recherche, tout: this.tout };
    }
}
