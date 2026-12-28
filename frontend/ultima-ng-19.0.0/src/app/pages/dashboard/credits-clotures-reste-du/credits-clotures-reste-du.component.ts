import { CompteurCloture, DossierCreditCloture, DroitsRetablissement, RetablissementCredit, FiltresCreditsClotures, LigneCreditCloture, SimulationRetablissement, SituationCreditsClotures, VoletCloture } from '@/interface/credit-cloture-reste-du';
import { IResponse } from '@/interface/response';
import { UserService } from '@/service/user.service';
import { CommonModule } from '@angular/common';
import { HttpResponse } from '@angular/common/http';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { ConfirmationService, MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { SelectModule } from 'primeng/select';
import { TableModule } from 'primeng/table';
import { TabsModule } from 'primeng/tabs';
import { TagModule } from 'primeng/tag';
import { TextareaModule } from 'primeng/textarea';
import { ToastModule } from 'primeng/toast';
import { ToggleSwitchModule } from 'primeng/toggleswitch';
import { TooltipModule } from 'primeng/tooltip';

/**
 * Page « Crédits clôturés avec reste dû » (V240). Jumelle de la page des comptes mal adossés.
 *
 * SAF2000 clôture un crédit (état C, solde nul) lors d'un paiement qui ne couvre pas la somme due :
 * le crédit sort du portefeuille et du PAR, mais son plan garde des échéances ouvertes. Juste après
 * la clôture, l'argent est souvent encore sur le compte de remboursement : la colonne
 * « Récupérable » dit où la régularisation peut se faire tout de suite.
 *
 * La liste montre par défaut les seuls cas à traiter (ceux qui relèvent du courriel) ; les tuiles
 * portent toujours sur la totalité du stock.
 *
 * Le même écran sert le second volet du journal (V244), sous la route « credits-sans-echeancier » :
 * les crédits VIVANTS (état D) qui portent un solde alors que leur plan n'a plus rien à appeler.
 * Le volet vient des données de la route ; il change les libellés et trois colonnes, pas la mécanique.
 * Un troisième volet (V245), sous « credits-clos-capital-non-encaisse », montre les crédits clos dont
 * le capital décaissé n'apparaît encaissé ni dans les reçus ni dans les mouvements de SAF.
 */
@Component({
    selector: 'app-credits-clotures-reste-du',
    standalone: true,
    imports: [
        CommonModule,
        FormsModule,
        RouterLink,
        ButtonModule,
        ConfirmDialogModule,
        DialogModule,
        InputTextModule,
        SelectModule,
        TableModule,
        TabsModule,
        TagModule,
        TextareaModule,
        ToastModule,
        ToggleSwitchModule,
        TooltipModule
    ],
    providers: [MessageService, ConfirmationService],
    template: `
        <p-toast></p-toast>
        <p-confirmDialog></p-confirmDialog>
        <div class="card">
            <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                <h2 class="text-xl font-bold m-0">{{ sans ? 'Crédits vivants sans échéancier' : capital ? 'Crédits clos, capital non encaissé' : 'Crédits clôturés avec reste dû' }}</h2>
                <div class="flex items-center gap-2">
                    <button pButton icon="pi pi-refresh" class="p-button-text" (click)="charger()" [loading]="loading()"></button>
                    <button *ngIf="cloture" pButton icon="pi pi-replay" label="Rétablissements" class="p-button-outlined" pTooltip="Journal des crédits rétablis dans SAF depuis digi, et retour à l'état initial" (click)="ouvrirJournalRetablissements()"></button>
                    <button pButton icon="pi pi-refresh" label="Vérifier les prises en charge" class="p-button-outlined" [loading]="verifieToutEnCours()"
                        pTooltip="Confronte à la base de production tous les crédits pris en charge : ceux qui ont été régularisés dans SAF quittent la liste"
                        (click)="verifierPrisesEnCharge()"></button>
                    <button pButton icon="pi pi-file-excel" label="Exporter" class="p-button-success p-button-outlined" [loading]="exportEnCours()" (click)="exporter()"></button>
                </div>
            </div>
            <p class="text-sm text-gray-500 mb-3" *ngIf="sans">
                Ces crédits sont vivants dans SAF (état D) et portent un solde, mais leur plan de paiement n'a plus rien à appeler : plus aucune échéance
                ouverte, des échéances ouvertes à zéro, ou un plan arrêté avant le terme. Ils ne paraissent jamais en retard et personne n'est relancé.
                Un crédit jeune dont le plan n'a encore qu'une ligne non échue n'est pas retenu : SAF complète le plan à la première échéance.
                La régularisation se fait dans SAF — digi la constate au passage suivant.
                <span *ngIf="d()?.seuilReste"> Soldes au-delà de {{ d()!.seuilReste | number: '1.0-0' }} GNF.</span>
                <span *ngIf="d()?.dernierPassage"> Dernière lecture le {{ d()!.dernierPassage | date: 'dd/MM/yyyy à HH:mm' }}.</span>
                <a routerLink="/dashboards/credits-clotures-reste-du" class="ml-1 text-primary">Voir les crédits clôturés avec reste dû →</a>
            </p>
            <p class="text-sm text-gray-500 mb-3" *ngIf="capital">
                Ces crédits sont clos dans SAF et leur plan n'a plus aucune échéance ouverte, mais le capital décaissé n'apparaît encaissé en totalité
                ni dans les reçus ni dans les mouvements. Aucun des deux historiques de SAF n'étant complet, un crédit n'est retenu que si les deux
                concordent : le capital non encaissé est le montant décaissé moins le plus grand des deux totaux. Chaque ligne est à vérifier sur
                pièces avant toute écriture dans SAF.
                <span *ngIf="d()?.dateDebut">Clôtures lues depuis le {{ d()!.dateDebut | date: 'dd/MM/yyyy' }}</span><span *ngIf="d()?.ouvertureDebut">, crédits ouverts depuis le {{ d()!.ouvertureDebut | date: 'dd/MM/yyyy' }}</span><span *ngIf="d()?.seuilReste">, au-delà de {{ d()!.seuilReste | number: '1.0-0' }} GNF.</span>
                <span *ngIf="d()?.dernierPassage"> Dernière lecture le {{ d()!.dernierPassage | date: 'dd/MM/yyyy à HH:mm' }}.</span>
                <a routerLink="/dashboards/credits-clotures-reste-du" class="ml-1 text-primary">Voir les crédits clôturés avec reste dû →</a>
            </p>
            <p class="text-sm text-gray-500 mb-3" *ngIf="cloture">
                SAF a clôturé ces crédits lors d'un paiement qui ne couvrait pas la somme due : leurs échéances restent ouvertes et l'argent n'a jamais été
                encaissé. La régularisation se fait dans SAF — digi lit la base, il n'y écrit pas, et constate la régularisation au passage suivant.
                <span *ngIf="d()?.dateDebut">Clôtures surveillées depuis le {{ d()!.dateDebut | date: 'dd/MM/yyyy' }}, au-delà de {{ d()!.seuilReste | number: '1.0-0' }} GNF.</span>
                <span *ngIf="d()?.dernierPassage"> Dernière lecture le {{ d()!.dernierPassage | date: 'dd/MM/yyyy à HH:mm' }}.</span>
                <a routerLink="/dashboards/credits-sans-echeancier" class="ml-1 text-primary">Voir les crédits vivants sans échéancier →</a>
                <a routerLink="/dashboards/credits-clos-capital-non-encaisse" class="ml-1 text-primary">Voir les crédits clos au capital non encaissé →</a>
            </p>

            @if (d(); as x) {
            <div class="grid grid-cols-2 md:grid-cols-4 gap-3 mb-4">
                <div class="border rounded p-3 border-red-300">
                    <div class="text-xs text-gray-500 uppercase">À traiter</div>
                    <div class="text-xl font-bold text-red-600">{{ x.nbATraiter | number }}</div>
                    <div class="text-xs text-gray-500">signalés par courriel</div>
                </div>
                <div class="border rounded p-3 border-green-300 cursor-pointer" (click)="basculerRecuperables()"
                     [pTooltip]="sans ? 'Le solde du compte de remboursement couvre le capital sans échéance. Jamais pour un crédit payé mais non soldé, où rien n’est dû. Cliquez pour filtrer.' : capital ? 'Le solde du compte de remboursement couvre à lui seul le capital non encaissé. Cliquez pour filtrer.' : 'Le compte de remboursement couvre le reste dû : la régularisation peut se faire tout de suite. Jamais pour un refinancement probable, dont le solde peut venir du nouveau crédit. Cliquez pour filtrer.'">
                    <div class="text-xs text-gray-500 uppercase">{{ cloture ? 'Récupérables sur le compte' : 'Couverts par le compte' }}</div>
                    <div class="text-xl font-bold text-green-700">{{ x.nbRecuperables | number }}</div>
                    <div class="text-xs text-gray-500">{{ recuperables ? 'filtre actif' : 'au dernier passage' }}</div>
                </div>
                <div class="border rounded p-3">
                    <div class="text-xs text-gray-500 uppercase">Stock complet</div>
                    <div class="text-xl font-bold">{{ x.nbOuvertes | number }}</div>
                    <div class="text-xs text-gray-500" *ngIf="capital">{{ x.resteCapitalOuvert | number: '1.0-0' }} GNF de capital non encaissé</div>
                    <div class="text-xs text-gray-500" *ngIf="cloture">{{ x.resteTotalOuvert | number: '1.0-0' }} GNF dus, dont {{ x.resteCapitalOuvert | number: '1.0-0' }} de capital</div>
                    <div class="text-xs text-gray-500" *ngIf="sans">{{ x.soldeSafOuvert | number: '1.0-0' }} GNF de solde SAF, dont {{ x.resteCapitalOuvert | number: '1.0-0' }} sans échéance</div>
                </div>
                <div class="border rounded p-3">
                    <div class="text-xs text-gray-500 uppercase">Prises en charge</div>
                    <div class="text-xl font-bold">{{ x.nbPrisesEnCharge | number }}</div>
                    <div class="text-xs" [class.text-red-600]="x.nbPrisesEnChargeAnciennes > 0">
                        {{ x.nbPrisesEnChargeAnciennes }} depuis plus de 7 jours · {{ x.nbCorrigeesCeMois }} {{ cloture ? 'régularisé(s) ce mois' : 'sorti(s) de l’anomalie ce mois' }}
                    </div>
                </div>
            </div>

            <p-tabs value="0">
                <p-tablist>
                    <p-tab value="0">Par nature</p-tab>
                    <p-tab value="1">Par point de service</p-tab>
                    <p-tab value="2">Par usager de saisie</p-tab>
                </p-tablist>
                <p-tabpanels>
                    <p-tabpanel value="0">
                        <p class="text-sm text-gray-500 mb-2" *ngIf="sans">
                            « Payé mais non soldé » ne déclenche pas de courriel : les reçus couvrent le capital octroyé, c'est le solde affiché par SAF qui
                            reste à corriger. Les quatre autres natures portent un capital qu'aucune échéance n'appelle. Cliquez une ligne pour filtrer la liste.
                        </p>
                        <p class="text-sm text-gray-500 mb-2" *ngIf="capital">
                            « Refinancement probable » ne déclenche pas de courriel : le membre a un autre crédit ouvert à quinze jours de la clôture,
                            le capital y a probablement été repris. « Échéance non encaissée » : le dernier reçu est une opération de clôture anticipée.
                            « Clos sans paiement » : clôture plus de trente jours après le dernier reçu. Cliquez une ligne pour filtrer la liste.
                        </p>
                        <p class="text-sm text-gray-500 mb-2" *ngIf="cloture">
                            Le refinancement probable et le plan non mis à jour ne déclenchent pas de courriel ; les intérêts seuls, seulement au-delà de
                            {{ x.seuilAlerteInterets | number: '1.0-0' }} GNF. Cliquez une ligne pour filtrer la liste.
                        </p>
                        <ng-container [ngTemplateOutlet]="synthese" [ngTemplateOutletContext]="{ lignes: x.parFamille, colonne: 'Nature', mode: 'famille' }"></ng-container>
                    </p-tabpanel>
                    <p-tabpanel value="1">
                        <ng-container [ngTemplateOutlet]="synthese" [ngTemplateOutletContext]="{ lignes: x.parAgence, colonne: 'Point de service', mode: 'agence' }"></ng-container>
                    </p-tabpanel>
                    <p-tabpanel value="2">
                        <p class="text-sm text-gray-500 mb-2">L'usager qui a saisi le crédit dans SAF.</p>
                        <ng-container [ngTemplateOutlet]="synthese" [ngTemplateOutletContext]="{ lignes: x.parUsager, colonne: 'Usager SAF', mode: 'saisiPar' }"></ng-container>
                    </p-tabpanel>
                </p-tabpanels>
            </p-tabs>

            <ng-template #synthese let-lignes="lignes" let-colonne="colonne" let-mode="mode">
                <p-table [value]="lignes" styleClass="p-datatable-sm" [paginator]="lignes.length > 15" [rows]="15" responsiveLayout="scroll">
                    <ng-template pTemplate="header">
                        <tr>
                            <th>{{ colonne }}</th>
                            <th class="text-right">Crédits</th>
                            <th class="text-right">À traiter</th>
                            <th class="text-right">{{ cloture ? 'Récupérables' : 'Couverts' }}</th>
                            <th class="text-right">{{ sans ? 'Capital sans échéance (GNF)' : capital ? 'Capital non encaissé (GNF)' : 'Reste dû (GNF)' }}</th>
                            <th class="text-right" *ngIf="!capital">{{ sans ? 'Solde SAF (GNF)' : 'dont capital (GNF)' }}</th>
                        </tr>
                    </ng-template>
                    <ng-template pTemplate="body" let-l>
                        <tr class="cursor-pointer" (click)="filtrerPar(mode, l)">
                            <td>
                                {{ l.libelle }}
                                <span *ngIf="mode !== 'famille' && l.cle && l.cle !== l.libelle" class="block text-xs text-gray-500">{{ l.cle }}</span>
                            </td>
                            <td class="text-right">{{ l.nb | number }}</td>
                            <td class="text-right font-semibold" [class.text-red-600]="l.nbATraiter > 0">{{ l.nbATraiter | number }}</td>
                            <td class="text-right" [class.text-green-700]="l.nbRecuperables > 0">{{ l.nbRecuperables | number }}</td>
                            <td class="text-right">{{ l.resteTotal | number: '1.0-0' }}</td>
                            <td class="text-right" *ngIf="!capital">{{ (sans ? l.soldeSaf : l.resteCapital) | number: '1.0-0' }}</td>
                        </tr>
                    </ng-template>
                </p-table>
            </ng-template>

            <div class="flex flex-wrap gap-3 items-center mt-4 mb-2">
                <p-select [options]="familleOptions" [(ngModel)]="famille" optionLabel="label" optionValue="value" placeholder="Toutes les natures" [showClear]="true" styleClass="w-64" appendTo="body" (onChange)="charger()"></p-select>
                <input pInputText type="text" [(ngModel)]="agence" placeholder="Code PS" class="w-28" (keyup.enter)="charger()" />
                <input pInputText type="text" [(ngModel)]="saisiPar" placeholder="Saisi par" class="w-40" (keyup.enter)="charger()" />
                <input pInputText type="text" [(ngModel)]="recherche" placeholder="Crédit, client ou compte" class="w-56" (keyup.enter)="charger()" />
                <button pButton icon="pi pi-search" class="p-button-outlined" (click)="charger()"></button>
                <button pButton icon="pi pi-times" label="Effacer" class="p-button-text" (click)="effacer()"></button>
                <div class="flex items-center gap-2 ml-auto">
                    <p-toggleswitch [(ngModel)]="recuperables" (onChange)="charger()"></p-toggleswitch>
                    <span class="text-sm" [pTooltip]="sans ? 'Seulement les crédits dont le compte de remboursement couvre le capital sans échéance' : capital ? 'Seulement les crédits dont le compte de remboursement couvre le capital non encaissé' : 'Seulement les crédits dont le compte de remboursement couvre le reste dû'">{{ cloture ? 'Récupérables' : 'Couverts' }}</span>
                    <p-toggleswitch [(ngModel)]="tout" (onChange)="charger()"></p-toggleswitch>
                    <span class="text-sm" [pTooltip]="sans ? 'Y compris les crédits payés mais non soldés' : capital ? 'Y compris les refinancements probables' : 'Y compris les refinancements probables, les plans non mis à jour et les petits restes d’intérêts'">Tout le stock</span>
                </div>
            </div>

            <p class="text-sm mb-2" [class.text-red-600]="x.tronquee">{{ x.message }}</p>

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
                        <th>Crédit</th>
                        <th>Client</th>
                        <th>Nature</th>
                        <th class="text-right">{{ capital ? 'Décaissé (GNF)' : 'Montant (GNF)' }}</th>
                        <th class="text-right">{{ sans ? 'Solde SAF' : capital ? 'Capital encaissé' : 'Reste capital' }}</th>
                        <th class="text-right">{{ sans ? 'Sans échéance' : capital ? 'Non encaissé' : 'Reste intérêts' }}</th>
                        <th>{{ sans ? 'Plan de paiement' : 'Clôturé le' }}</th>
                        <th>Indicateurs</th>
                        <th>Saisi par</th>
                        <th>Suivi</th>
                        <th style="width:7rem"></th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-l>
                    <tr [class.bg-red-50]="l.estATraiter && !l.traiteAt">
                        <td>{{ l.desAgencia || l.codAgencia }}</td>
                        <td>
                            {{ l.numCredito }}
                            <span *ngIf="l.creditSuivant" class="block text-xs text-gray-500">suivant : {{ l.creditSuivant }}</span>
                        </td>
                        <td>{{ l.nomCliente || '—' }}<br /><span class="text-xs text-gray-500">{{ l.codCliente }}</span></td>
                        <td><p-tag [value]="l.familleLibelle" [severity]="severite(l.famille)"></p-tag></td>
                        <td class="text-right">{{ (capital ? l.monDecaisse : l.monCredito) | number: '1.0-0' }}</td>
                        @if (sans) {
                        <td class="text-right">{{ l.monSaldo | number: '1.0-0' }}</td>
                        <td class="text-right" [class.font-semibold]="(l.resteCapital || 0) > 0">{{ l.resteCapital | number: '1.0-0' }}</td>
                        <td>
                            {{ l.nbLignesPlan ?? 0 }} ligne(s) sur {{ l.nbEcheancesPrevues ?? '?' }} · {{ l.nbEcheances ?? 0 }} ouverte(s)
                            <span *ngIf="l.derniereEcheance" class="block text-xs text-gray-500">dernière échéance le {{ l.derniereEcheance | date: 'dd/MM/yyyy' }}</span>
                            <span *ngIf="l.derniereFermeture" class="block text-xs text-gray-500">dernière fermeture le {{ l.derniereFermeture | date: 'dd/MM/yyyy' }}</span>
                        </td>
                        } @else if (capital) {
                        <td class="text-right">
                            {{ l.capitalPaye | number: '1.0-0' }}
                            <span class="block text-xs text-gray-500">reçus</span>
                            {{ l.capitalMouvements | number: '1.0-0' }}
                            <span class="block text-xs text-gray-500">mouvements</span>
                        </td>
                        <td class="text-right font-semibold">{{ l.resteCapital | number: '1.0-0' }}</td>
                        <td>
                            {{ l.fecCancelacion | date: 'dd/MM/yyyy' }}
                            <span *ngIf="l.dernierRecu" class="block text-xs text-gray-500">dernier reçu le {{ l.dernierRecu | date: 'dd/MM/yyyy' }}</span>
                            <span *ngIf="l.libelleDernierRecu" class="block text-xs text-gray-500">{{ l.libelleDernierRecu }}</span>
                            <span *ngIf="!l.dernierRecu" class="block text-xs text-red-600">aucun reçu</span>
                        </td>
                        } @else {
                        <td class="text-right" [class.font-semibold]="(l.resteCapital || 0) > 0">{{ l.resteCapital | number: '1.0-0' }}</td>
                        <td class="text-right">{{ (l.resteInterets || 0) + (l.resteAutres || 0) | number: '1.0-0' }}</td>
                        <td>
                            {{ l.fecCancelacion | date: 'dd/MM/yyyy' }}
                            <span *ngIf="l.libelleDerniereOp" class="block text-xs text-gray-500">{{ l.libelleDerniereOp }}</span>
                        </td>
                        }
                        <td>
                            <p-tag *ngIf="l.recuperableSurCompte" [value]="cloture ? 'Récupérable' : 'Couvert par le compte'" severity="success" styleClass="mr-1"
                                   [pTooltip]="'Solde du compte : ' + (l.soldeCompteRemb | number: '1.0-0') + ' GNF'"></p-tag>
                            <p-tag *ngIf="l.prelevementPartiel" value="Prélèvement partiel" severity="warn"
                                   [pTooltip]="'Dû ' + (l.prelevementDu | number: '1.0-0') + ', prélevé ' + (l.prelevementPaye | number: '1.0-0') + ' GNF'"></p-tag>
                            <span *ngIf="!l.recuperableSurCompte && !l.prelevementPartiel" class="text-gray-400">—</span>
                        </td>
                        <td>
                            {{ l.nomSaisiPar || '—' }}
                            <span *ngIf="l.saisiPar" class="block text-xs text-gray-500">{{ l.saisiPar }}</span>
                            <span *ngIf="sans && (l.nomAgentCredit || l.agentCredit)" class="block text-xs text-gray-500">agent : {{ l.nomAgentCredit || l.agentCredit }}</span>
                        </td>
                        <td class="text-sm">
                            <span *ngIf="l.traiteAt">
                                {{ l.traitePar }}
                                <br />
                                <span class="text-xs" [class.text-red-600]="(l.joursDepuisPriseEnCharge || 0) >= 7">depuis {{ l.joursDepuisPriseEnCharge }} j</span>
                            </span>
                            <span *ngIf="!l.traiteAt" class="text-gray-400">—</span>
                            <div *ngIf="l.verifieSafAt" class="text-xs mt-1"
                                 [class.text-green-700]="l.verificationConclusion === 'CORRIGE'"
                                 [class.text-gray-500]="l.verificationConclusion !== 'CORRIGE'">
                                {{ l.verificationLibelle }} · vérifié le {{ l.verifieSafAt | date: 'dd/MM HH:mm' }}
                            </div>
                        </td>
                        <td>
                            <button pButton icon="pi pi-search" class="p-button-text p-button-sm" pTooltip="Ce que SAF dit maintenant" (click)="ouvrirDossier(l)"></button>
                            <button pButton icon="pi pi-refresh" class="p-button-text p-button-sm" [pTooltip]="sans ? 'Vérifier dans la base de production : si le plan a été rétabli ou le crédit soldé, la ligne quitte la liste' : capital ? 'Vérifier dans la base de production : si le capital apparaît encaissé ou si le crédit a été rouvert, la ligne quitte la liste' : 'Vérifier dans la base de production : si le crédit a été régularisé, la ligne quitte la liste'" [loading]="verifieEnCours() === l.id" (click)="verifier(l)"></button>
                            <button *ngIf="!l.traiteAt" pButton icon="pi pi-user-plus" class="p-button-text p-button-sm" pTooltip="Prendre en charge" (click)="ouvrirSuivi(l)"></button>
                            <button *ngIf="l.traiteAt" pButton icon="pi pi-undo" class="p-button-text p-button-sm" pTooltip="Rendre à traiter" (click)="rendreATraiter(l)"></button>
                        </td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr>
                        <td colspan="12" class="text-center text-gray-500 py-4">Aucun crédit pour ces critères.</td>
                    </tr>
                </ng-template>
            </p-table>
            }
        </div>

        <p-dialog header="Crédits rétablis dans SAF" [(visible)]="dialogueJournal" [modal]="true" [style]="{ width: '72rem' }">
            <div class="flex justify-content-between align-items-center mb-2">
                <span class="text-sm text-gray-600">Chaque écriture de digi dans SAF, de la plus récente à la plus ancienne. Un crédit rétabli peut être remis à son état initial tant que rien n'a bougé dessus.</span>
                <button pButton icon="pi pi-file-excel" label="Exporter" class="p-button-outlined p-button-sm" (click)="exporterRetablissements()"></button>
            </div>
            <div *ngIf="chargementJournal()" class="text-center py-4"><i class="pi pi-spin pi-spinner text-2xl"></i></div>
            <p-table [value]="journalRetablissements()" styleClass="p-datatable-sm" *ngIf="!chargementJournal()" [scrollable]="true" scrollHeight="28rem">
                <ng-template pTemplate="header">
                    <tr><th>Date</th><th>Crédit</th><th>Client</th><th>Statut</th><th class="text-right">Solde avant → écrit</th><th>État</th><th>Par</th><th>Motif</th><th></th></tr>
                </ng-template>
                <ng-template pTemplate="body" let-r>
                    <tr>
                        <td>{{ r.createdAt | date: 'dd/MM/yyyy HH:mm' }}</td>
                        <td>{{ r.numCredito }}<div class="text-xs text-gray-500">PS {{ r.codAgencia }}</div></td>
                        <td>{{ r.nomCliente }}</td>
                        <td>
                            <p-tag [value]="libelleStatutRetablissement(r.statut)" [severity]="r.statut === 'RETABLI' ? 'success' : r.statut === 'ANNULE' ? 'secondary' : r.statut === 'ECHEC' ? 'danger' : 'warn'"></p-tag>
                            <div *ngIf="r.annuleAt" class="text-xs text-gray-500">le {{ r.annuleAt | date: 'dd/MM/yyyy HH:mm' }} par {{ r.annuleParNom }}</div>
                        </td>
                        <td class="text-right">{{ r.soldeAvant | number: '1.0-0' }} → {{ r.soldeEcrit | number: '1.0-0' }}</td>
                        <td>{{ r.etatAvant }} → {{ r.etatEcrit }}</td>
                        <td>{{ r.parNom }}</td>
                        <td class="text-sm">{{ r.motif }}<div *ngIf="r.erreur" class="text-xs text-red-600">{{ r.erreur }}</div><div *ngIf="r.annuleMotif" class="text-xs text-gray-500">Retour : {{ r.annuleMotif }}</div></td>
                        <td><button *ngIf="peutAnnulerRetablissement() && r.statut === 'RETABLI'" pButton icon="pi pi-undo" label="État initial" class="p-button-sm p-button-warning p-button-outlined" (click)="ouvrirRetour(r)"></button></td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage"><tr><td colspan="9" class="text-center text-gray-500 py-4">Aucun crédit n'a encore été rétabli depuis digi.</td></tr></ng-template>
            </p-table>
        </p-dialog>

        <p-dialog header="Remettre le crédit à son état initial" [(visible)]="dialogueRetour" [modal]="true" [style]="{ width: '34rem' }">
            @if (retourCible(); as r) {
            <p class="m-0 mb-3">
                Vous allez <strong>écrire dans la base de production SAF</strong> pour le crédit <strong>{{ r.numCredito }}</strong> ({{ r.nomCliente }}) :
                solde {{ r.soldeEcrit | number: '1.0-0' }} → <strong>{{ r.soldeAvant | number: '1.0-0' }} GNF</strong>, état {{ r.etatEcrit }} → <strong>{{ r.etatAvant }}</strong>.
            </p>
            <p class="text-sm text-gray-600 m-0 mb-3">Le retour est refusé si le crédit, son échéancier ou ses reçus ont changé depuis le rétablissement.</p>
            <div class="field mb-3">
                <label class="block mb-1 font-medium">Motif (obligatoire, 10 caractères au moins)</label>
                <textarea pTextarea [(ngModel)]="motifRetour" rows="3" class="w-full" maxlength="500"></textarea>
            </div>
            <div class="field mb-3">
                <label class="block mb-1 font-medium">Retapez le numéro du crédit pour confirmer</label>
                <input pInputText type="text" inputmode="numeric" [(ngModel)]="numeroRetour" class="w-full" autocomplete="off" />
            </div>
            <div class="flex justify-content-end gap-2">
                <button pButton label="Annuler" class="p-button-text" (click)="dialogueRetour = false" [disabled]="envoiRetour()"></button>
                <button pButton icon="pi pi-undo" label="Écrire dans SAF" class="p-button-danger" [loading]="envoiRetour()" [disabled]="motifRetour.trim().length < 10 || numeroRetour.trim() !== '' + r.numCredito" (click)="confirmerRetour()"></button>
            </div>
            }
        </p-dialog>

        <p-dialog header="Rétablir le crédit dans SAF" [(visible)]="dialogueRetablissement" [modal]="true" [style]="{ width: '34rem' }">
            @if (dossier(); as d) {
            @if (retablissement(); as s) {
            <p class="m-0 mb-3">
                Vous allez <strong>écrire dans la base de production SAF</strong> pour le crédit <strong>{{ d.numCredito }}</strong> ({{ d.nomCliente }}) :
                solde {{ s.soldeAvant | number: '1.0-0' }} → <strong>{{ s.soldeApres | number: '1.0-0' }} GNF</strong>, état {{ s.etatAvant }} → <strong>{{ s.etatApres }}</strong>.
            </p>
            <p *ngIf="s.interetsSeuls" class="text-sm text-orange-700 m-0 mb-3">Il ne reste que des intérêts : seul l'état change, le solde reste nul.</p>
            <div class="field mb-3">
                <label class="block mb-1 font-medium">Motif (obligatoire, 10 caractères au moins)</label>
                <textarea pTextarea [(ngModel)]="motifRetablissement" rows="3" class="w-full" maxlength="500"></textarea>
            </div>
            <div class="field mb-3">
                <label class="block mb-1 font-medium">Retapez le numéro du crédit pour confirmer</label>
                <input pInputText type="text" inputmode="numeric" [(ngModel)]="numeroRetablissement" class="w-full" autocomplete="off" />
            </div>
            <div *ngIf="s.bloqueRefinancement" class="p-2 border-round bg-orange-100 mb-3 text-sm">
                <label class="flex align-items-start gap-2">
                    <input type="checkbox" [(ngModel)]="leverRefinancement" class="mt-1" />
                    <span>Un crédit suivant (n° {{ s.creditSuivant }}) existe pour ce membre. Je confirme avoir vérifié qu'il n'a pas repris cette dette et je lève le blocage.</span>
                </label>
            </div>
            <div class="flex justify-content-end gap-2">
                <button pButton label="Annuler" class="p-button-text" (click)="dialogueRetablissement = false" [disabled]="envoiRetablissement()"></button>
                <button pButton icon="pi pi-check" label="Écrire dans SAF" class="p-button-danger" [loading]="envoiRetablissement()" [disabled]="!retablissementPret(d.numCredito, s.bloqueRefinancement)" (click)="confirmerRetablissement()"></button>
            </div>
            }
            }
        </p-dialog>

        <p-dialog header="Ce que SAF dit maintenant" [(visible)]="dialogueDossier" [modal]="true" [style]="{ width: '60rem' }">
            <div *ngIf="chargementDossier()" class="text-center py-4"><i class="pi pi-spin pi-spinner text-2xl"></i></div>
            @if (dossier(); as d) {
            <div class="mb-3">
                <div class="font-semibold">Crédit {{ d.numCredito }} — {{ d.nomCliente || '(client inconnu)' }}</div>
                <div class="text-sm text-gray-500">
                    Membre {{ d.codCliente }} · {{ d.desAgencia || d.codAgencia }} · octroyé {{ d.monCredito | number: '1.0-0' }} GNF · état {{ d.indEstado }}
                    <span *ngIf="d.fecCancelacion"> · clôturé le {{ d.fecCancelacion | date: 'dd/MM/yyyy' }}</span>
                    <span *ngIf="d.codUsuario"> · saisi par {{ d.nomUsuario || d.codUsuario }}</span>
                    <span *ngIf="d.codOficial"> · agent {{ d.nomOficial || d.codOficial }}</span>
                </div>
                <div *ngIf="!sans && d.indEstado !== 'C'" class="text-green-700 text-sm font-semibold mt-1">Le crédit a été rouvert : il n'est plus clôturé.</div>
                <div *ngIf="sans && d.indEstado !== 'D'" class="text-green-700 text-sm font-semibold mt-1">Le crédit n'est plus à l'état vivant (état {{ d.indEstado }}).</div>
                <div *ngIf="!sans && d.creditSuivant" class="text-sm mt-1">Un autre crédit du client ({{ d.creditSuivant }}) a été ouvert à moins de 15 jours de la clôture : refinancement probable.</div>
            </div>

            <div class="grid grid-cols-1 md:grid-cols-3 gap-3 mb-3">
                <div class="border rounded p-3 border-red-300" *ngIf="sans">
                    <div class="text-xs text-gray-500 uppercase mb-1">Solde du crédit dans SAF</div>
                    <div class="text-lg font-bold text-red-600">{{ d.monSaldo | number: '1.0-0' }} GNF</div>
                    <div class="text-xs text-gray-500">
                        dont {{ (d.monSaldo || 0) - (d.capitalOuvertAgence || 0) | number: '1.0-0' }} qu'aucune échéance ouverte n'appelle
                        · capital des échéances ouvertes {{ d.capitalOuvertAgence | number: '1.0-0' }}
                    </div>
                    <div class="text-xs text-gray-500">
                        plan : {{ d.nbLignesPlan ?? 0 }} ligne(s) sur {{ d.nbEcheancesPrevues ?? '?' }} prévue(s), {{ d.nbEcheancesAgence ?? 0 }} ouverte(s)
                        <span *ngIf="d.derniereEcheance"> · dernière échéance le {{ d.derniereEcheance | date: 'dd/MM/yyyy' }}</span>
                    </div>
                    <div class="text-xs text-gray-500">capital payé d'après les reçus de l'agence : {{ d.capitalPayeAgence | number: '1.0-0' }} sur {{ d.monCredito | number: '1.0-0' }}</div>
                </div>
                <div class="border rounded p-3 border-red-300" *ngIf="capital">
                    <div class="text-xs text-gray-500 uppercase mb-1">Capital non encaissé</div>
                    <div class="text-lg font-bold text-red-600">{{ manque(d) | number: '1.0-0' }} GNF</div>
                    <div class="text-xs text-gray-500">
                        décaissé {{ d.monDecaisse | number: '1.0-0' }} · reçus {{ d.capitalPayeAgence | number: '1.0-0' }} · mouvements {{ d.capitalMouvementsAgence | number: '1.0-0' }}
                    </div>
                    <div class="text-xs text-gray-500">
                        le plus grand des deux totaux fait foi : aucun des deux historiques de SAF n'est complet
                    </div>
                    <div class="text-xs text-gray-500">
                        <span *ngIf="d.dernierRecuAgence">dernier reçu le {{ d.dernierRecuAgence | date: 'dd/MM/yyyy' }} (type {{ d.typeDernierRecuAgence }})</span>
                        <span *ngIf="!d.dernierRecuAgence">aucun reçu dans l'agence</span>
                        · plan : {{ d.nbLignesPlan ?? 0 }} ligne(s) sur {{ d.nbEcheancesPrevues ?? '?' }} prévue(s), capital resté sur des échéances fermées {{ d.capitalPlanFerme | number: '1.0-0' }}
                    </div>
                </div>
                <div class="border rounded p-3 border-red-300" *ngIf="cloture">
                    <div class="text-xs text-gray-500 uppercase mb-1">Reste dû</div>
                    <div class="text-lg font-bold text-red-600">{{ d.resteTotal | number: '1.0-0' }} GNF</div>
                    <div class="text-xs text-gray-500">
                        capital {{ d.resteCapital | number: '1.0-0' }} · intérêts {{ d.resteInterets | number: '1.0-0' }} · autres {{ d.resteAutres | number: '1.0-0' }}
                    </div>
                    <div class="text-xs text-gray-500">{{ d.nbEcheances }} échéance(s) ouverte(s) · capital payé {{ d.capitalPaye | number: '1.0-0' }} en {{ d.nbPaiements }} paiement(s)</div>
                </div>
                <div class="border rounded p-3" [class.border-green-300]="!d.creditSuivant && (d.soldeCompteRemb || 0) >= aCouvrir(d) && d.soldeCompteRemb !== null">
                    <div class="text-xs text-gray-500 uppercase mb-1">Compte de remboursement</div>
                    <div *ngIf="d.soldeCompteRemb === null" class="text-red-600 text-sm">{{ d.idCuenta || '(aucun)' }} — compte introuvable</div>
                    <div *ngIf="d.soldeCompteRemb !== null">
                        <span class="font-mono text-sm">{{ d.idCuenta }}</span>
                        <div class="text-lg font-bold" [class.text-green-700]="!d.creditSuivant && (d.soldeCompteRemb || 0) >= aCouvrir(d)">{{ d.soldeCompteRemb | number: '1.0-0' }} GNF</div>
                        <div class="text-xs text-gray-500">état {{ d.etatCompteRemb }} ·
                            {{ (d.soldeCompteRemb || 0) >= aCouvrir(d) ? 'couvre ' : 'ne couvre pas ' }}{{ capital ? 'le capital non encaissé' : 'le reste dû' }}</div>
                        <div *ngIf="d.creditSuivant" class="text-xs text-orange-600 mt-1">
                            Refinancement probable : ce solde peut venir du décaissement du crédit {{ d.creditSuivant }}. Ne pas prélever sans décision.
                        </div>
                    </div>
                </div>
                <div class="border rounded p-3">
                    <div class="text-xs text-gray-500 uppercase mb-1">{{ sans ? 'Dernière opération' : 'Comment il a été clôturé' }}</div>
                    <div class="text-sm" *ngIf="d.libelleDerniereOp">
                        Dernière opération : <b>{{ d.libelleDerniereOp }}</b> le {{ d.dateDerniereOp | date: 'dd/MM/yyyy' }}, {{ d.montantDerniereOp | number: '1.0-0' }} GNF
                        <span *ngIf="d.agenceDerniereOp"> (PS {{ d.agenceDerniereOp }})</span>
                    </div>
                    <div class="text-sm mt-1" *ngIf="d.prelevementExiste" [class.text-red-600]="(d.prelevementPaye || 0) < (d.prelevementDu || 0)">
                        Prélèvement automatique du {{ d.prelevementDate | date: 'dd/MM/yyyy' }} : dû {{ d.prelevementDu | number: '1.0-0' }}, prélevé {{ d.prelevementPaye | number: '1.0-0' }} GNF
                    </div>
                    <div class="text-sm text-gray-500 mt-1" *ngIf="!d.prelevementExiste">Aucun prélèvement automatique enregistré.</div>
                </div>
            </div>

            <div class="text-xs text-gray-500 uppercase mb-1">Échéances encore ouvertes</div>
            <p-table [value]="d.echeancesOuvertes" styleClass="p-datatable-sm" *ngIf="d.echeancesOuvertes.length" [scrollable]="true" scrollHeight="14rem">
                <ng-template pTemplate="header">
                    <tr><th>N°</th><th>Échéance</th><th class="text-right">Capital</th><th class="text-right">Intérêts</th><th class="text-right">Commission</th><th class="text-right">Assurance</th></tr>
                </ng-template>
                <ng-template pTemplate="body" let-e>
                    <tr>
                        <td>{{ e.numCuota }}</td>
                        <td>{{ e.fecCuota | date: 'dd/MM/yyyy' }}</td>
                        <td class="text-right">{{ e.salPrincipal | number: '1.0-0' }}</td>
                        <td class="text-right">{{ e.salInt | number: '1.0-0' }}</td>
                        <td class="text-right">{{ e.salComision | number: '1.0-0' }}</td>
                        <td class="text-right">{{ e.salPoliza | number: '1.0-0' }}</td>
                    </tr>
                </ng-template>
            </p-table>
            <p *ngIf="!d.echeancesOuvertes.length && cloture" class="text-green-700 text-sm">Plus aucune échéance ouverte : le plan est soldé.</p>
            <p *ngIf="!d.echeancesOuvertes.length && capital" class="text-red-600 text-sm">Plus aucune échéance ouverte : le plan est soldé, alors que le capital décaissé n'est pas encaissé en totalité.</p>
            <p *ngIf="!d.echeancesOuvertes.length && sans" class="text-red-600 text-sm">Plus aucune échéance ouverte, alors que le crédit porte encore un solde de {{ d.monSaldo | number: '1.0-0' }} GNF.</p>

            <div class="text-xs text-gray-500 uppercase mb-1 mt-3">Reçus du crédit ({{ d.recus.length }})</div>
            <p *ngIf="capital" class="text-xs text-gray-500 mb-1">Les reçus de SAF sont incomplets : un paiement peut n'apparaître que dans les mouvements, dont le total est donné plus haut.</p>
            <p-table [value]="d.recus" styleClass="p-datatable-sm" *ngIf="d.recus.length" [scrollable]="true" scrollHeight="14rem">
                <ng-template pTemplate="header">
                    <tr><th>Date</th><th>N°</th><th>Opération</th><th class="text-right">Capital</th><th class="text-right">Intérêts</th><th class="text-right">Total</th><th>État</th></tr>
                </ng-template>
                <ng-template pTemplate="body" let-r>
                    <tr>
                        <td>{{ r.date | date: 'dd/MM/yyyy' }}</td>
                        <td>{{ r.numero }}</td>
                        <td>{{ r.libelleOperation }}</td>
                        <td class="text-right">{{ r.monPrincipal | number: '1.0-0' }}</td>
                        <td class="text-right">{{ r.monInteres | number: '1.0-0' }}</td>
                        <td class="text-right">{{ r.monTotal | number: '1.0-0' }}</td>
                        <td>{{ r.indEstado }}</td>
                    </tr>
                </ng-template>
            </p-table>
            <p *ngIf="!d.recus.length" class="text-red-600 text-sm">{{ sans ? 'Aucun reçu enregistré pour ce crédit.' : 'Aucun reçu : le crédit a été clôturé sans paiement enregistré.' }}</p>

            @if (retablissement(); as s) {
            <div class="border-1 border-round p-3 mt-4" [ngClass]="s.eligible && !s.bloqueRefinancement ? 'border-teal-300 bg-teal-50' : 'border-orange-300 bg-orange-50'">
                <div class="flex flex-wrap align-items-center justify-content-between gap-2 mb-2">
                    <div class="font-semibold"><i class="pi pi-replay mr-2"></i>Rétablissement du crédit — ce qui serait écrit dans SAF</div>
                    <p-tag *ngIf="s.eligible && !s.bloqueRefinancement" value="Peut être rétabli" severity="success"></p-tag>
                    <p-tag *ngIf="s.eligible && s.bloqueRefinancement" value="Bloqué : refinancement probable" severity="warn"></p-tag>
                    <p-tag *ngIf="!s.eligible" value="Ne peut pas être rétabli" severity="danger"></p-tag>
                </div>
                <p *ngIf="s.motifRefus" class="text-sm m-0 mb-2" [ngClass]="s.eligible ? 'text-orange-700' : 'text-red-700'">{{ s.motifRefus }}</p>

                <table *ngIf="s.eligible" class="w-full text-sm mb-2" style="border-collapse: collapse">
                    <tr class="text-gray-500"><th class="text-left py-1">Champ de PR.PR_CREDITOS</th><th class="text-right">Avant</th><th class="text-right">Après</th></tr>
                    <tr><td class="py-1">MON_SALDO (solde)</td><td class="text-right">{{ s.soldeAvant | number: '1.0-0' }}</td><td class="text-right font-semibold">{{ s.soldeApres | number: '1.0-0' }}</td></tr>
                    <tr><td class="py-1">IND_ESTADO (état)</td><td class="text-right">{{ s.etatAvant }}</td><td class="text-right font-semibold">{{ s.etatApres }}</td></tr>
                </table>
                <p *ngIf="s.eligible" class="text-sm m-0 mb-2">
                    Solde remis = capital des {{ s.nbEcheances }} échéance(s) ouverte(s). Les intérêts ({{ s.interetsOuverts | number: '1.0-0' }} GNF) restent portés par l'échéancier.
                    <span *ngIf="s.interetsSeuls" class="font-semibold"> Il ne reste que des intérêts : seul l'état change, le solde reste nul.</span>
                    <span *ngIf="s.compteCouvreLeReste"> Le compte de remboursement couvre le reste dû : un prélèvement peut suivre le rétablissement.</span>
                </p>

                <div class="text-xs text-gray-500 uppercase mb-1">Contrôles, relus dans SAF à l'instant</div>
                <ul class="list-none p-0 m-0 text-sm">
                    <li *ngFor="let c of s.controles" class="mb-1">
                        <i class="pi mr-2" [ngClass]="c.passe ? 'pi-check-circle text-green-600' : 'pi-times-circle text-red-600'"></i>
                        <span class="font-medium">{{ c.libelle }}</span><span class="text-gray-600"> — {{ c.constat }}</span>
                    </li>
                </ul>

                @if (droits(); as dr) {
                <div *ngIf="dr.dernier as der" class="text-sm mt-2 p-2 border-round" [ngClass]="der.statut === 'RETABLI' ? 'bg-green-100' : 'bg-orange-100'">
                    <span class="font-semibold">Dernier rétablissement : {{ libelleStatutRetablissement(der.statut) }}</span>
                    le {{ der.createdAt | date: 'dd/MM/yyyy à HH:mm' }} par {{ der.parNom || '—' }}.
                    <span *ngIf="der.erreur"> {{ der.erreur }}</span>
                </div>
                <div *ngIf="dr.peutRetablir && s.eligible" class="mt-3">
                    <button pButton icon="pi pi-replay" label="Rétablir ce crédit dans SAF" class="p-button-sm" [ngClass]="s.bloqueRefinancement ? 'p-button-warning' : ''" (click)="ouvrirRetablissement()"></button>
                </div>
                }

                <p class="text-xs text-gray-600 mt-2 mb-0">
                    Rien n'est écrit dans SAF tant que le rétablissement n'est pas confirmé.
                    <span *ngIf="s.ecritureProductionPossible === true">Le compte SAF de digi a le droit de modifier PR.PR_CREDITOS.</span>
                    <span *ngIf="s.ecritureProductionPossible === false" class="text-red-700">Le compte SAF de digi n'a pas le droit de modifier PR.PR_CREDITOS : le droit est à demander à l'équipe SAF avant le rétablissement.</span>
                    <span *ngIf="s.ecritureProductionPossible === null">Le droit d'écriture du compte SAF de digi n'a pas pu être lu.</span>
                </p>
            </div>
            }

            <p class="text-xs text-gray-500 mt-3">
                Lecture directe de la base de production SAF, à l'instant. Les codes d'opération dont le sens n'est pas établi sont affichés tels quels.
                Digi n'écrit dans SAF que par le rétablissement confirmé d'un crédit, réservé à l'équipe opérationnelle de la DSIG et tracé.
            </p>
            }
        </p-dialog>

        <p-dialog header="Prendre en charge" [(visible)]="dialogue" [modal]="true" [style]="{ width: '34rem' }">
            <p class="text-sm text-gray-500 mb-3" *ngIf="choisie()">
                Crédit {{ choisie()!.numCredito }} — {{ choisie()!.nomCliente }}. Cette marque ne change rien dans SAF : elle indique seulement que vous vous
                en occupez, pour éviter que deux personnes travaillent le même crédit.
            </p>
            <textarea pTextarea [(ngModel)]="commentaire" rows="3" class="w-full" placeholder="Commentaire (facultatif)" maxlength="500"></textarea>
            <ng-template pTemplate="footer">
                <button pButton label="Annuler" class="p-button-text" (click)="dialogue = false"></button>
                <button pButton label="Prendre en charge" icon="pi pi-check" [loading]="envoiSuivi()" (click)="confirmerSuivi()"></button>
            </ng-template>
        </p-dialog>
    `
})
export class CreditsCloturesResteDuComponent implements OnInit {
    private readonly userService = inject(UserService);
    private readonly messageService = inject(MessageService);
    private readonly confirmationService = inject(ConfirmationService);
    private readonly destroyRef = inject(DestroyRef);
    private readonly route = inject(ActivatedRoute);

    /** Le volet de la route : CLOTURE par défaut, SANS_ECHEANCIER sous « credits-sans-echeancier ». */
    volet: VoletCloture = 'CLOTURE';
    /** Vrai pour le second volet. Champ et non getter : il est lu partout dans le gabarit. */
    sans = false;
    /** Vrai pour le troisième volet (V245) : crédits clos dont le capital n'est pas encaissé. */
    capital = false;
    /** Vrai pour le premier volet, le seul qui offre le rétablissement. */
    cloture = true;

    readonly d = signal<SituationCreditsClotures | null>(null);
    readonly loading = signal(false);
    readonly exportEnCours = signal(false);
    /** L'identifiant de la ligne en cours de vérification, pour n'animer que son bouton. */
    readonly verifieEnCours = signal<number | null>(null);
    readonly verifieToutEnCours = signal(false);
    readonly envoiSuivi = signal(false);
    readonly choisie = signal<LigneCreditCloture | null>(null);
    readonly dossier = signal<DossierCreditCloture | null>(null);
    /** Lot 1 du rétablissement : ce qui serait écrit dans SAF, jugé par le serveur sur le dossier lu à l'instant. */
    readonly retablissement = signal<SimulationRetablissement | null>(null);
    /** Lot 2 : la fonction est-elle activée, ce compte peut-il rétablir, et le dernier rétablissement du crédit. */
    readonly droits = signal<DroitsRetablissement | null>(null);
    readonly envoiRetablissement = signal(false);
    dialogueRetablissement = false;
    motifRetablissement = '';
    numeroRetablissement = '';
    leverRefinancement = false;
    private ligneDossier: LigneCreditCloture | null = null;

    /** Lot 3 : le journal des rétablissements et le retour à l'état initial. */
    readonly journalRetablissements = signal<RetablissementCredit[]>([]);
    readonly chargementJournal = signal(false);
    readonly peutAnnulerRetablissement = signal(false);
    readonly retourCible = signal<RetablissementCredit | null>(null);
    readonly envoiRetour = signal(false);
    dialogueJournal = false;
    dialogueRetour = false;
    motifRetour = '';
    numeroRetour = '';
    readonly chargementDossier = signal(false);

    famille: string | null = null;
    agence: string | null = null;
    saisiPar: string | null = null;
    recherche: string | null = null;
    recuperables = false;
    tout = false;
    dialogue = false;
    dialogueDossier = false;
    commentaire: string | null = null;

    /** Tableaux constants : jamais de getter qui recrée un tableau dans un binding. */
    private readonly famillesCloture = [
        { label: 'Clôturé sans paiement', value: 'CLOTURE_SANS_PAIEMENT' },
        { label: 'Capital non remboursé', value: 'CAPITAL_NON_REMBOURSE' },
        { label: 'Intérêts non encaissés', value: 'INTERETS_NON_ENCAISSES' },
        { label: 'Refinancement probable', value: 'REFINANCEMENT_PROBABLE' },
        { label: 'Plan non mis à jour', value: 'PLAN_NON_MIS_A_JOUR' }
    ];
    private readonly famillesSans = [
        { label: 'Échéances manquantes', value: 'PLAN_AMPUTE' },
        { label: 'Échéances fermées, capital dû', value: 'ECHEANCES_FERMEES' },
        { label: 'Échéances ouvertes à zéro', value: 'ECHEANCES_A_ZERO' },
        { label: 'Plan arrêté avant le terme', value: 'PLAN_EPUISE' },
        { label: 'Payé mais non soldé', value: 'PAYE_NON_SOLDE' }
    ];
    private readonly famillesCapital = [
        { label: 'Échéance non encaissée, clôture anticipée', value: 'ECHEANCE_NON_ENCAISSEE' },
        { label: 'Clos sans paiement', value: 'CLOS_SANS_PAIEMENT' },
        { label: 'Capital non encaissé, plan soldé', value: 'PLAN_SOLDE_CAPITAL_DU' },
        { label: 'Refinancement probable', value: 'REFINANCEMENT_PROBABLE' }
    ];
    /** La liste du volet, choisie une fois à l'ouverture : la référence ne change plus ensuite. */
    familleOptions = this.famillesCloture;

    ngOnInit(): void {
        const demande = this.route.snapshot.data['volet'];
        this.volet = demande === 'SANS_ECHEANCIER' || demande === 'CAPITAL_NON_ENCAISSE' ? demande : 'CLOTURE';
        this.sans = this.volet === 'SANS_ECHEANCIER';
        this.capital = this.volet === 'CAPITAL_NON_ENCAISSE';
        this.cloture = this.volet === 'CLOTURE';
        this.familleOptions = this.sans ? this.famillesSans : this.capital ? this.famillesCapital : this.famillesCloture;
        this.charger();
    }

    charger(): void {
        this.loading.set(true);
        this.userService
            .getCreditsCloturesResteDu$(this.filtres())
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.d.set(((r.data as any)?.situation as SituationCreditsClotures) || null);
                    this.loading.set(false);
                },
                error: (err) => {
                    this.loading.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Crédits clôturés', detail: err || 'Lecture impossible', life: 6000 });
                }
            });
    }

    filtrerPar(mode: string, ligne: CompteurCloture): void {
        if (mode === 'famille') {
            this.famille = this.famille === ligne.cle ? null : ligne.cle;
            // Les natures qui ne déclenchent pas de courriel ne sont visibles qu'avec « tout le stock ».
            if (this.famille === 'REFINANCEMENT_PROBABLE' || this.famille === 'PLAN_NON_MIS_A_JOUR' || this.famille === 'PAYE_NON_SOLDE') this.tout = true;
        } else if (mode === 'agence') {
            this.agence = this.agence === ligne.cle ? null : ligne.cle;
        } else {
            this.saisiPar = this.saisiPar === ligne.cle ? null : ligne.cle;
        }
        this.charger();
    }

    basculerRecuperables(): void {
        this.recuperables = !this.recuperables;
        this.charger();
    }

    effacer(): void {
        this.famille = null;
        this.agence = null;
        this.saisiPar = null;
        this.recherche = null;
        this.recuperables = false;
        this.tout = false;
        this.charger();
    }

    /**
     * Confronte un crédit à la base de production. S'il a été régularisé (plan soldé, crédit
     * rouvert), la ligne se referme ; sinon l'écran dit ce que SAF répond maintenant.
     */
    verifier(l: LigneCreditCloture): void {
        this.verifieEnCours.set(l.id);
        this.userService
            .verifierCreditCloture$(l.id)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.verifieEnCours.set(null);
                    const v = (r.data as any)?.verification;
                    this.messageService.add({
                        severity: v?.ferme ? 'success' : 'warn',
                        summary: v?.ferme ? 'Ligne refermée' : 'Toujours en anomalie',
                        detail: v?.explication || r.message || '',
                        life: 8000
                    });
                    this.charger();
                },
                error: (err) => {
                    this.verifieEnCours.set(null);
                    this.messageService.add({ severity: 'error', summary: 'Vérification impossible', detail: typeof err === 'string' ? err : (err as any)?.message || '', life: 8000 });
                }
            });
    }

    /** Les crédits pris en charge et encore ouverts, confrontés d'un coup. */
    verifierPrisesEnCharge(): void {
        this.verifieToutEnCours.set(true);
        this.userService
            .verifierPrisesEnChargeClotures$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.verifieToutEnCours.set(false);
                    const liste: any[] = (r.data as any)?.verifications || [];
                    const fermees = liste.filter((v) => v.ferme).length;
                    this.messageService.add({
                        severity: liste.length === 0 ? 'info' : fermees ? 'success' : 'warn',
                        summary: 'Vérification terminée',
                        detail: r.message || '',
                        life: 9000
                    });
                    this.charger();
                },
                error: (err) => {
                    this.verifieToutEnCours.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Vérification impossible', detail: typeof err === 'string' ? err : (err as any)?.message || '', life: 8000 });
                }
            });
    }

    libelleStatutRetablissement(statut: string): string {
        return { EN_COURS: 'en cours', RETABLI: 'crédit rétabli', ECHEC: 'échec, rien écrit', A_VERIFIER: 'à vérifier dans SAF', ANNULE: 'annulé' }[statut] || statut;
    }

    ouvrirJournalRetablissements(): void {
        this.dialogueJournal = true;
        this.chargementJournal.set(true);
        this.userService
            .getRetablissementsCredits$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.journalRetablissements.set(((r.data as any)?.retablissements as RetablissementCredit[]) || []);
                    this.peutAnnulerRetablissement.set(!!(r.data as any)?.peutRetablir);
                    this.chargementJournal.set(false);
                },
                error: (err) => {
                    this.chargementJournal.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Rétablissements', detail: err || 'Journal indisponible', life: 6000 });
                }
            });
    }

    ouvrirRetour(r: RetablissementCredit): void {
        this.retourCible.set(r);
        this.motifRetour = '';
        this.numeroRetour = '';
        this.dialogueRetour = true;
    }

    confirmerRetour(): void {
        const r = this.retourCible();
        if (!r || this.envoiRetour()) return;
        this.envoiRetour.set(true);
        this.userService
            .annulerRetablissementCredit$(r.id, this.motifRetour.trim(), Number(this.numeroRetour.trim()))
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (rep: IResponse) => {
                    this.envoiRetour.set(false);
                    this.dialogueRetour = false;
                    this.messageService.add({ severity: 'success', summary: 'État initial rétabli', detail: rep.message || 'Le crédit est revenu à son état initial dans SAF', life: 8000 });
                    this.ouvrirJournalRetablissements();
                },
                error: (err) => {
                    this.envoiRetour.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Retour refusé', detail: err || "SAF n'a pas répondu", life: 15000 });
                }
            });
    }

    exporterRetablissements(): void {
        this.userService
            .exportRetablissementsCredits$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (reponse) => {
                    const url = URL.createObjectURL(reponse.body as Blob);
                    const lien = document.createElement('a');
                    lien.href = url;
                    lien.download = 'Retablissements_credits.xlsx';
                    lien.click();
                    URL.revokeObjectURL(url);
                },
                error: () => this.messageService.add({ severity: 'error', summary: 'Export', detail: "L'export n'a pas pu être produit", life: 6000 })
            });
    }

    ouvrirRetablissement(): void {
        this.motifRetablissement = '';
        this.numeroRetablissement = '';
        this.leverRefinancement = false;
        this.dialogueRetablissement = true;
    }

    /** Le bouton d'écriture ne s'allume que motif saisi, numéro retapé à l'identique et blocage levé s'il y en a un. */
    retablissementPret(numCredito: number, bloque: boolean): boolean {
        return this.motifRetablissement.trim().length >= 10 && this.numeroRetablissement.trim() === String(numCredito) && (!bloque || this.leverRefinancement);
    }

    confirmerRetablissement(): void {
        const ligne = this.ligneDossier;
        if (!ligne || this.envoiRetablissement()) return;
        this.envoiRetablissement.set(true);
        this.userService
            .retablirCreditCloture$(ligne.id, this.motifRetablissement.trim(), Number(this.numeroRetablissement.trim()), this.leverRefinancement)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.envoiRetablissement.set(false);
                    this.dialogueRetablissement = false;
                    this.messageService.add({ severity: 'success', summary: 'Crédit rétabli', detail: r.message || 'Le crédit est de nouveau en cours dans SAF', life: 8000 });
                    this.ouvrirDossier(ligne);
                    this.charger();
                },
                error: (err) => {
                    this.envoiRetablissement.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Rétablissement refusé', detail: err || "SAF n'a pas répondu", life: 12000 });
                    this.ouvrirDossier(ligne);
                }
            });
    }

    ouvrirDossier(ligne: LigneCreditCloture): void {
        this.dossier.set(null);
        this.retablissement.set(null);
        this.droits.set(null);
        this.ligneDossier = ligne;
        this.dialogueDossier = true;
        this.chargementDossier.set(true);
        this.userService
            .getDossierCreditCloture$(ligne.id)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.dossier.set(((r.data as any)?.dossier as DossierCreditCloture) || null);
                    this.retablissement.set(((r.data as any)?.retablissement as SimulationRetablissement) || null);
                    this.droits.set(((r.data as any)?.droitsRetablissement as DroitsRetablissement) || null);
                    this.chargementDossier.set(false);
                },
                error: (err) => {
                    this.chargementDossier.set(false);
                    this.dialogueDossier = false;
                    this.messageService.add({ severity: 'error', summary: 'Dossier SAF', detail: err || "SAF n'a pas répondu", life: 6000 });
                }
            });
    }

    ouvrirSuivi(ligne: LigneCreditCloture): void {
        this.choisie.set(ligne);
        this.commentaire = null;
        this.dialogue = true;
    }

    confirmerSuivi(): void {
        const ligne = this.choisie();
        if (!ligne) return;
        this.envoiSuivi.set(true);
        this.userService
            .suiviCreditCloture$(ligne.id, true, this.commentaire)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r: IResponse) => {
                    this.envoiSuivi.set(false);
                    this.dialogue = false;
                    this.messageService.add({ severity: 'success', summary: 'Suivi', detail: r.message || 'Crédit pris en charge', life: 4000 });
                    this.charger();
                },
                error: (err) => {
                    this.envoiSuivi.set(false);
                    this.messageService.add({ severity: 'error', summary: 'Suivi', detail: err || 'Enregistrement impossible', life: 6000 });
                }
            });
    }

    rendreATraiter(ligne: LigneCreditCloture): void {
        this.confirmationService.confirm({
            header: 'Rendre à traiter',
            message: `Retirer la prise en charge du crédit ${ligne.numCredito} ?`,
            accept: () => {
                this.userService
                    .suiviCreditCloture$(ligne.id, false, null)
                    .pipe(takeUntilDestroyed(this.destroyRef))
                    .subscribe({
                        next: (r: IResponse) => {
                            this.messageService.add({ severity: 'success', summary: 'Suivi', detail: r.message || 'Prise en charge annulée', life: 4000 });
                            this.charger();
                        },
                        error: (err) => this.messageService.add({ severity: 'error', summary: 'Suivi', detail: err || 'Opération impossible', life: 6000 })
                    });
            }
        });
    }

    exporter(): void {
        this.exportEnCours.set(true);
        this.userService
            .exportCreditsClotures$(this.filtres())
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (reponse: HttpResponse<Blob>) => {
                    this.exportEnCours.set(false);
                    const disposition = reponse.headers.get('Content-Disposition') || '';
                    const nom = /filename="?([^";]+)"?/.exec(disposition)?.[1] || 'Credits_clotures_reste_du.xlsx';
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

    private filtres(): FiltresCreditsClotures {
        return {
            volet: this.volet,
            famille: this.famille,
            agence: this.agence,
            saisiPar: this.saisiPar,
            recherche: this.recherche,
            recuperables: this.recuperables,
            inclureCorriges: false,
            tout: this.tout
        };
    }

    severite(famille: string): 'danger' | 'warn' | 'info' | 'secondary' {
        if (famille === 'CLOTURE_SANS_PAIEMENT' || famille === 'CAPITAL_NON_REMBOURSE') return 'danger';
        if (famille === 'INTERETS_NON_ENCAISSES') return 'warn';
        if (famille === 'REFINANCEMENT_PROBABLE') return 'info';
        // Second volet : du capital sans échéance d'abord, le plan arrêté ensuite, le crédit payé en dernier.
        if (famille === 'PLAN_AMPUTE' || famille === 'ECHEANCES_FERMEES' || famille === 'ECHEANCES_A_ZERO') return 'danger';
        if (famille === 'PLAN_EPUISE') return 'warn';
        if (famille === 'PAYE_NON_SOLDE') return 'info';
        // Troisième volet : le refinancement probable est déjà rendu « info » plus haut.
        if (famille === 'ECHEANCE_NON_ENCAISSEE' || famille === 'CLOS_SANS_PAIEMENT') return 'danger';
        if (famille === 'PLAN_SOLDE_CAPITAL_DU') return 'warn';
        return 'secondary';
    }

    /**
     * Troisième volet : le capital décaissé que ni les reçus ni les mouvements de l'agence ne
     * montrent encaissé. Même calcul que la règle du serveur ; rend un nombre, jamais un tableau.
     */
    manque(d: DossierCreditCloture): number {
        const encaisse = Math.max(d.capitalPayeAgence || 0, d.capitalMouvementsAgence || 0);
        return Math.max(0, (d.monDecaisse || 0) - encaisse);
    }

    /** Ce que le compte de remboursement aurait à couvrir, selon le volet. */
    aCouvrir(d: DossierCreditCloture): number {
        return this.capital ? this.manque(d) : d.resteTotal || 0;
    }
}
