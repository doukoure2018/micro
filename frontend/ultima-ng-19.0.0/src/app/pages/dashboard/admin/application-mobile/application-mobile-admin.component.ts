import { LigneDuParc, ParcMobile, VersionMobile } from '@/interface/application-mobile';
import { ApplicationMobileService } from '@/service/application-mobile.service';
import { CommonModule } from '@angular/common';
import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ConfirmationService, MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { CheckboxModule } from 'primeng/checkbox';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { DialogModule } from 'primeng/dialog';
import { ProgressBarModule } from 'primeng/progressbar';
import { TableModule } from 'primeng/table';
import { TagModule } from 'primeng/tag';
import { TextareaModule } from 'primeng/textarea';
import { ToastModule } from 'primeng/toast';
import { TooltipModule } from 'primeng/tooltip';
import { Observable } from 'rxjs';
import { IResponse } from '@/interface/response';

/**
 * Diffusion de l'application mobile (V246) : déposer un APK, le mettre en ligne.
 *
 * Trois choses à savoir en lisant cet écran. **Rien n'est saisi sur la version** : le numéro,
 * le code et le paquet sont lus par le serveur dans le fichier, et un APK qui n'est pas
 * Digi-CRG est refusé. **Déposer n'est pas publier** : une version déposée reste hors de la
 * page publique tant qu'on ne l'a pas mise en ligne, ce qui laisse le temps de l'essayer.
 * **Une seule version est en ligne** : en mettre une autre la remplace, et remettre la
 * précédente est le retour en arrière.
 */
@Component({
    selector: 'app-application-mobile-admin',
    standalone: true,
    imports: [CommonModule, FormsModule, ButtonModule, CheckboxModule, ConfirmDialogModule, DialogModule, ProgressBarModule, TableModule, TagModule, TextareaModule, ToastModule, TooltipModule],
    providers: [MessageService, ConfirmationService],
    template: `
        <p-toast></p-toast>
        <p-confirmdialog></p-confirmdialog>

        <div class="card">
            <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                <h2 class="text-xl font-bold m-0">Application mobile — diffusion</h2>
                <div class="flex gap-2">
                    <button pButton icon="pi pi-refresh" class="p-button-text" (click)="charger()" [loading]="chargement()"></button>
                    <button pButton icon="pi pi-upload" label="Déposer une version" (click)="ouvrirDepot()"></button>
                </div>
            </div>
            <p class="text-sm text-gray-500 mb-4">
                Les agents téléchargent l'application sur la page publique
                <a [href]="pagePublique" target="_blank" rel="noopener" class="text-primary font-medium">{{ pagePublique }}</a
                >. Elle sert la version marquée « En ligne » ci-dessous, et aucune autre.
            </p>

            @if (enLigne(); as v) {
                <div class="border border-green-300 bg-green-50 dark:bg-green-900/20 rounded-lg p-3 mb-4 flex flex-wrap items-center gap-x-6 gap-y-1">
                    <span class="font-semibold">En ligne : version {{ v.versionNom }} (code {{ v.versionCode }})</span>
                    <span class="text-sm text-gray-600 dark:text-gray-300">{{ enMo(v.taille) }} Mo · depuis le {{ v.miseEnLigneAt | date: 'dd/MM/yyyy HH:mm' }} · {{ v.telechargements }} téléchargement(s)</span>
                    <span class="text-sm text-gray-600 dark:text-gray-300">
                        @if (v.annonceAt) {
                            Annoncée le {{ v.annonceAt | date: 'dd/MM/yyyy HH:mm' }} ({{ v.annonceNotifications ?? 0 }} notification(s), {{ v.annonceSms ?? 0 }} SMS)
                        } @else {
                            Pas encore annoncée aux agents
                        }
                    </span>
                    <button pButton icon="pi pi-megaphone" label="Annoncer aux agents" class="p-button-sm p-button-outlined ml-auto" (click)="ouvrirAnnonce(v)"></button>
                </div>
            } @else if (!chargement()) {
                <div class="border border-orange-300 bg-orange-50 dark:bg-orange-900/20 rounded-lg p-3 mb-4">
                    <span class="font-semibold">Aucune version en ligne.</span>
                    <span class="text-sm"> La page publique annonce que l'application n'est pas encore disponible.</span>
                </div>
            }

            <p-table [value]="versions()" [loading]="chargement()" dataKey="id" styleClass="p-datatable-sm">
                <ng-template pTemplate="header">
                    <tr>
                        <th>Version</th>
                        <th>État</th>
                        <th>Taille</th>
                        <th>Déposée</th>
                        <th>Notes pour les agents</th>
                        <th class="text-right">Téléchargements</th>
                        <th></th>
                    </tr>
                </ng-template>
                <ng-template pTemplate="body" let-v>
                    <tr>
                        <td>
                            <div class="font-semibold">{{ v.versionNom }}</div>
                            <div class="text-xs text-gray-500">code {{ v.versionCode }}</div>
                        </td>
                        <td>
                            <p-tag [value]="v.statut === 'EN_LIGNE' ? 'En ligne' : 'Déposée'" [severity]="v.statut === 'EN_LIGNE' ? 'success' : 'secondary'"></p-tag>
                            @if (v.obligatoire) {
                                <p-tag value="Obligatoire" severity="warn" class="ml-1"></p-tag>
                            }
                        </td>
                        <td>{{ enMo(v.taille) }} Mo</td>
                        <td>
                            <div>{{ v.deposeAt | date: 'dd/MM/yyyy HH:mm' }}</div>
                            <div class="text-xs text-gray-500">{{ v.deposePar }}</div>
                        </td>
                        <td class="max-w-[22rem]">
                            <div class="text-sm whitespace-pre-line">{{ v.notes || '—' }}</div>
                            <div class="text-xs text-gray-400 truncate" [pTooltip]="'Empreinte SHA-256 : ' + v.sha256" tooltipPosition="bottom">{{ v.nomFichier }}</div>
                            @if (v.certificatSha256) {
                                <div class="text-xs" [class.text-gray-400]="!cleDifferente(v)" [class.text-red-600]="cleDifferente(v)" [pTooltip]="'Certificat de signature (SHA-256) : ' + v.certificatSha256" tooltipPosition="bottom">
                                    clé de signature {{ v.certificatSha256.slice(0, 8) }}…{{ cleDifferente(v) ? ' — autre clé que la version en ligne' : '' }}
                                </div>
                            }
                        </td>
                        <td class="text-right">{{ v.telechargements }}</td>
                        <td class="text-right whitespace-nowrap">
                            @if (v.statut === 'EN_LIGNE') {
                                <button pButton icon="pi pi-eye-slash" class="p-button-text p-button-warn" pTooltip="Retirer de la page publique" tooltipPosition="left" (click)="retirer(v)"></button>
                            } @else {
                                <button pButton icon="pi pi-globe" label="Mettre en ligne" class="p-button-sm p-button-outlined" (click)="mettreEnLigne(v)"></button>
                            }
                            <button pButton icon="pi pi-pencil" class="p-button-text" pTooltip="Modifier les notes" tooltipPosition="left" (click)="ouvrirRetouche(v)"></button>
                            @if (v.statut !== 'EN_LIGNE') {
                                <button pButton icon="pi pi-trash" class="p-button-text p-button-danger" pTooltip="Supprimer le fichier" tooltipPosition="left" (click)="supprimer(v)"></button>
                            }
                        </td>
                    </tr>
                </ng-template>
                <ng-template pTemplate="emptymessage">
                    <tr>
                        <td colspan="7" class="text-center text-gray-500 py-6">Aucune version déposée. Commencez par « Déposer une version ».</td>
                    </tr>
                </ng-template>
            </p-table>
        </div>

        <!-- Le parc : qui a quelle version -->
        @if (parc(); as p) {
            <div class="card">
                <div class="flex flex-wrap justify-between items-center gap-3 mb-2">
                    <h2 class="text-xl font-bold m-0">Parc des téléphones</h2>
                    @if (p.codeMinimum !== null) {
                        <span class="text-sm text-gray-500">Version minimale exigée : code {{ p.codeMinimum }}. En dessous, l'application se bloque à l'ouverture.</span>
                    } @else {
                        <span class="text-sm text-gray-500">Aucune version n'est exigée : la mise à jour est seulement proposée.</span>
                    }
                </div>
                <p class="text-sm text-gray-500 mb-4">La version installée est déclarée par le téléphone à chaque ouverture. Une application sans code connu date d'avant ce suivi : elle est à mettre à jour, et ne peut pas encore être bloquée.</p>

                <div class="grid grid-cols-2 md:grid-cols-4 gap-3 mb-4">
                    <div class="border border-surface rounded-lg p-3 cursor-pointer" [class.border-green-400]="filtre() === 'A_JOUR'" (click)="filtrer('A_JOUR')">
                        <div class="text-2xl font-bold text-green-600">{{ p.aJour }}</div>
                        <div class="text-sm text-gray-500">À jour</div>
                    </div>
                    <div class="border border-surface rounded-lg p-3 cursor-pointer" [class.border-orange-400]="filtre() === 'A_METTRE_A_JOUR'" (click)="filtrer('A_METTRE_A_JOUR')">
                        <div class="text-2xl font-bold text-orange-500">{{ p.aMettreAJour }}</div>
                        <div class="text-sm text-gray-500">À mettre à jour</div>
                    </div>
                    <div class="border border-surface rounded-lg p-3 cursor-pointer" [class.border-red-400]="filtre() === 'BLOQUEE'" (click)="filtrer('BLOQUEE')">
                        <div class="text-2xl font-bold text-red-600">{{ p.bloquees }}</div>
                        <div class="text-sm text-gray-500">Bloquées, sous le minimum</div>
                    </div>
                    <div class="border border-surface rounded-lg p-3 cursor-pointer" [class.border-gray-400]="filtre() === 'NON_INSTALLEE'" (click)="filtrer('NON_INSTALLEE')">
                        <div class="text-2xl font-bold text-gray-600">{{ p.nonInstallees }}</div>
                        <div class="text-sm text-gray-500">Agents de crédit sans l'application</div>
                    </div>
                </div>

                <p-table [value]="lignesDuParc()" dataKey="userId" [paginator]="true" [rows]="25" styleClass="p-datatable-sm" sortField="nom" [sortOrder]="1">
                    <ng-template pTemplate="header">
                        <tr>
                            <th pSortableColumn="nom">Compte <p-sortIcon field="nom"></p-sortIcon></th>
                            <th pSortableColumn="pointVente">Point de service <p-sortIcon field="pointVente"></p-sortIcon></th>
                            <th>État</th>
                            <th pSortableColumn="versionCode">Version installée <p-sortIcon field="versionCode"></p-sortIcon></th>
                            <th>Téléphone</th>
                            <th pSortableColumn="dernierContactAt">Dernière ouverture <p-sortIcon field="dernierContactAt"></p-sortIcon></th>
                        </tr>
                    </ng-template>
                    <ng-template pTemplate="body" let-l>
                        <tr>
                            <td>
                                <div class="font-semibold">{{ l.nom }}</div>
                                <div class="text-xs text-gray-500">{{ l.role }}</div>
                            </td>
                            <td>{{ l.pointVente || '—' }}</td>
                            <td><p-tag [value]="libelleEtat[l.etat]" [severity]="severiteEtat[l.etat]"></p-tag></td>
                            <td>
                                @if (l.versionNom) {
                                    {{ l.versionNom }}
                                    <span class="text-xs text-gray-500">{{ l.versionCode !== null ? 'code ' + l.versionCode : 'code inconnu' }}</span>
                                    @if (l.contenuAt) {
                                        <div class="text-xs text-gray-500" pTooltip="Date du code en service : celle de l'APK, ou de la dernière mise à jour à chaud reçue." tooltipPosition="bottom">
                                            contenu du {{ l.contenuAt | date: 'dd/MM/yyyy HH:mm' }}
                                        </div>
                                    }
                                } @else {
                                    —
                                }
                            </td>
                            <td>{{ l.modele || '—' }}</td>
                            <td>{{ l.dernierContactAt ? (l.dernierContactAt | date: 'dd/MM/yyyy HH:mm') : '—' }}</td>
                        </tr>
                    </ng-template>
                    <ng-template pTemplate="emptymessage">
                        <tr>
                            <td colspan="6" class="text-center text-gray-500 py-6">Aucun compte dans cette catégorie.</td>
                        </tr>
                    </ng-template>
                </p-table>
            </div>
        }

        <!-- Annonce d'une version -->
        <p-dialog header="Annoncer la version aux agents" [(visible)]="annonceOuverte" [modal]="true" [style]="{ width: '34rem' }">
            @if (parc(); as p) {
                <div class="flex flex-col gap-4">
                    <p class="m-0">
                        Une notification part dans l'application des <strong>{{ p.aMettreAJour + p.bloquees }}</strong> compte(s) qui ne sont pas à jour. Elle reste lisible dans leur centre de notifications.
                    </p>
                    <div class="flex items-start gap-2">
                        <p-checkbox [(ngModel)]="annonceSms" [binary]="true" inputId="annonceSms"></p-checkbox>
                        <label for="annonceSms">
                            Envoyer aussi un SMS aux agents de crédit qui ne sont pas à jour ou n'ont pas l'application
                            <span class="block text-xs text-gray-500">Jusqu'à {{ smsPossibles() }} SMS facturés par l'opérateur. Utile pour une première installation.</span>
                        </label>
                    </div>
                    @if (annoncee()?.annonceAt) {
                        <div class="text-sm text-orange-600">Cette version a déjà été annoncée le {{ annoncee()?.annonceAt | date: 'dd/MM/yyyy HH:mm' }} : les mêmes personnes seront prévenues une seconde fois.</div>
                    }
                </div>
            }
            <ng-template pTemplate="footer">
                <button pButton label="Annuler" class="p-button-text" (click)="annonceOuverte = false"></button>
                <button pButton label="Annoncer" icon="pi pi-megaphone" (click)="annoncer()"></button>
            </ng-template>
        </p-dialog>

        <!-- Dépôt d'un APK -->
        <p-dialog header="Déposer une version" [(visible)]="depotOuvert" [modal]="true" [style]="{ width: '34rem' }" [closable]="!envoi()" [closeOnEscape]="!envoi()">
            <div class="flex flex-col gap-4">
                <div>
                    <label class="block font-medium mb-1">Fichier APK</label>
                    <input type="file" accept=".apk,application/vnd.android.package-archive" (change)="choisir($event)" [disabled]="envoi()" class="block w-full text-sm" />
                    @if (fichier(); as f) {
                        <div class="text-sm text-gray-500 mt-1">{{ f.name }} · {{ enMo(f.size) }} Mo</div>
                    }
                    <div class="text-xs text-gray-500 mt-1">Le numéro de version est lu dans le fichier : il n'y a rien à saisir.</div>
                </div>
                <div>
                    <label class="block font-medium mb-1">Notes pour les agents <span class="text-gray-400 font-normal">(facultatif)</span></label>
                    <textarea pTextarea [(ngModel)]="notes" rows="4" class="w-full" [disabled]="envoi()" placeholder="Ce qui change dans cette version, en quelques lignes."></textarea>
                </div>
                <div class="flex items-center gap-2">
                    <p-checkbox [(ngModel)]="obligatoire" [binary]="true" inputId="obligatoire" [disabled]="envoi()"></p-checkbox>
                    <label for="obligatoire">Mise à jour obligatoire</label>
                </div>
                <div class="text-xs text-gray-500 -mt-2">Simple mention pour l'instant : l'application ne l'imposera qu'à partir de la version qui saura lire ce réglage.</div>

                @if (envoi()) {
                    <div>
                        <p-progressbar [value]="avancement()"></p-progressbar>
                        <div class="text-sm text-gray-500 mt-1">Envoi en cours : gardez cette fenêtre ouverte.</div>
                    </div>
                }
            </div>
            <ng-template pTemplate="footer">
                <button pButton label="Annuler" class="p-button-text" (click)="depotOuvert = false" [disabled]="envoi()"></button>
                <button pButton label="Déposer" icon="pi pi-upload" (click)="deposer()" [disabled]="!fichier() || envoi()" [loading]="envoi()"></button>
            </ng-template>
        </p-dialog>

        <!-- Retouche des notes -->
        <p-dialog header="Notes de la version" [(visible)]="retoucheOuverte" [modal]="true" [style]="{ width: '34rem' }">
            <div class="flex flex-col gap-4">
                <textarea pTextarea [(ngModel)]="notes" rows="5" class="w-full"></textarea>
                <div class="flex items-center gap-2">
                    <p-checkbox [(ngModel)]="obligatoire" [binary]="true" inputId="obligatoireRetouche"></p-checkbox>
                    <label for="obligatoireRetouche">Mise à jour obligatoire</label>
                </div>
            </div>
            <ng-template pTemplate="footer">
                <button pButton label="Annuler" class="p-button-text" (click)="retoucheOuverte = false"></button>
                <button pButton label="Enregistrer" (click)="enregistrerRetouche()"></button>
            </ng-template>
        </p-dialog>
    `
})
export class ApplicationMobileAdminComponent implements OnInit {
    private readonly service = inject(ApplicationMobileService);
    private readonly messages = inject(MessageService);
    private readonly confirmation = inject(ConfirmationService);
    private readonly destroyRef = inject(DestroyRef);

    readonly pagePublique = `${window.location.origin}/application-mobile`;

    chargement = signal(false);
    versions = signal<VersionMobile[]>([]);
    enLigne = computed(() => this.versions().find((v) => v.statut === 'EN_LIGNE') ?? null);

    depotOuvert = false;
    fichier = signal<File | null>(null);
    envoi = signal(false);
    avancement = signal(0);

    parc = signal<ParcMobile | null>(null);
    filtre = signal<LigneDuParc['etat'] | null>(null);
    // Une liste calculée, jamais fabriquée dans le gabarit : le tableau garde la même référence.
    lignesDuParc = computed(() => {
        const etat = this.filtre();
        const lignes = this.parc()?.lignes ?? [];
        return etat ? lignes.filter((l) => l.etat === etat) : lignes;
    });
    smsPossibles = computed(() => (this.parc()?.lignes ?? []).filter((l) => l.role === 'AGENT_CREDIT' && l.etat !== 'A_JOUR' && !!l.telephone).length);
    readonly libelleEtat: Record<string, string> = { A_JOUR: 'À jour', A_METTRE_A_JOUR: 'À mettre à jour', BLOQUEE: 'Bloquée', NON_INSTALLEE: 'Non installée' };
    readonly severiteEtat: Record<string, 'success' | 'warn' | 'danger' | 'secondary'> = { A_JOUR: 'success', A_METTRE_A_JOUR: 'warn', BLOQUEE: 'danger', NON_INSTALLEE: 'secondary' };

    annonceOuverte = false;
    annonceSms = false;
    annoncee = signal<VersionMobile | null>(null);

    retoucheOuverte = false;
    private retouchee: VersionMobile | null = null;
    notes = '';
    obligatoire = false;

    ngOnInit(): void {
        this.charger();
    }

    charger(): void {
        this.chargement.set(true);
        this.chargerParc();
        this.service
            .versions()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (reponse) => {
                    this.versions.set(((reponse.data as any)?.versions ?? []) as VersionMobile[]);
                    this.chargement.set(false);
                },
                error: (message) => {
                    this.chargement.set(false);
                    this.signalerErreur(message);
                }
            });
    }

    /** Le parc se recharge avec les versions : une mise en ligne change l'état de chaque compte. */
    private chargerParc(): void {
        this.service
            .parc()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (reponse) => this.parc.set(((reponse.data as any)?.parc ?? null) as ParcMobile | null),
                // Le parc est un complément : son absence ne doit pas masquer les versions.
                error: () => this.parc.set(null)
            });
    }

    filtrer(etat: LigneDuParc['etat']): void {
        this.filtre.set(this.filtre() === etat ? null : etat);
    }

    ouvrirAnnonce(version: VersionMobile): void {
        this.annoncee.set(version);
        this.annonceSms = false;
        this.annonceOuverte = true;
    }

    annoncer(): void {
        const version = this.annoncee();
        if (!version) {
            return;
        }
        this.annonceOuverte = false;
        this.service
            .annoncer(version.id, this.annonceSms)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (reponse) => {
                    const annonce = (reponse.data as any)?.annonce ?? { notifications: 0, sms: 0 };
                    this.messages.add({ severity: 'success', summary: 'Version annoncée', detail: `${annonce.notifications} notification(s), ${annonce.sms} SMS en cours d'envoi.`, life: 8000 });
                    this.charger();
                },
                error: (message) => this.signalerErreur(message)
            });
    }

    ouvrirDepot(): void {
        this.fichier.set(null);
        this.notes = '';
        this.obligatoire = false;
        this.avancement.set(0);
        this.depotOuvert = true;
    }

    choisir(evenement: Event): void {
        const champ = evenement.target as HTMLInputElement;
        this.fichier.set(champ.files?.[0] ?? null);
    }

    async deposer(): Promise<void> {
        const fichier = this.fichier();
        if (!fichier) {
            return;
        }
        this.envoi.set(true);
        this.avancement.set(0);
        try {
            const version = await this.service.deposer(fichier, this.notes.trim() || null, this.obligatoire, (part) => this.avancement.set(Math.round(part * 100)));
            this.depotOuvert = false;
            this.messages.add({
                severity: 'success',
                summary: `Version ${version.versionNom} déposée`,
                detail: 'Le fichier est vérifié. Il reste à le mettre en ligne pour que les agents le voient.',
                life: 8000
            });
            this.charger();
        } catch (message) {
            this.signalerErreur(message);
        } finally {
            this.envoi.set(false);
        }
    }

    mettreEnLigne(version: VersionMobile): void {
        const actuelle = this.enLigne();
        this.confirmation.confirm({
            header: 'Mettre en ligne',
            message: actuelle
                ? `La version ${version.versionNom} (code ${version.versionCode}) remplacera la version ${actuelle.versionNom} (code ${actuelle.versionCode}) sur la page publique.`
                : `La version ${version.versionNom} (code ${version.versionCode}) sera proposée aux agents sur la page publique.`,
            acceptLabel: 'Mettre en ligne',
            rejectLabel: 'Annuler',
            accept: () => this.executer(this.service.mettreEnLigne(version.id), `Version ${version.versionNom} en ligne`)
        });
    }

    retirer(version: VersionMobile): void {
        this.confirmation.confirm({
            header: 'Retirer de la page publique',
            message: `Plus aucune version ne sera proposée aux agents tant qu'une autre n'est pas mise en ligne.`,
            acceptLabel: 'Retirer',
            rejectLabel: 'Annuler',
            accept: () => this.executer(this.service.retirer(version.id), `Version ${version.versionNom} retirée`)
        });
    }

    supprimer(version: VersionMobile): void {
        this.confirmation.confirm({
            header: 'Supprimer la version',
            message: `Le fichier de la version ${version.versionNom} (code ${version.versionCode}) sera effacé du serveur. Il ne sera plus possible d'y revenir.`,
            acceptLabel: 'Supprimer',
            rejectLabel: 'Annuler',
            acceptButtonStyleClass: 'p-button-danger',
            accept: () => this.executer(this.service.supprimer(version.id), `Version ${version.versionNom} supprimée`)
        });
    }

    ouvrirRetouche(version: VersionMobile): void {
        this.retouchee = version;
        this.notes = version.notes ?? '';
        this.obligatoire = version.obligatoire;
        this.retoucheOuverte = true;
    }

    enregistrerRetouche(): void {
        if (!this.retouchee) {
            return;
        }
        this.retoucheOuverte = false;
        this.executer(this.service.retoucher(this.retouchee.id, this.notes.trim() || null, this.obligatoire), 'Notes enregistrées');
    }

    /** Signée par une autre clé que la version en ligne : elle ne s'installerait pas par-dessus. */
    cleDifferente(version: VersionMobile): boolean {
        const reference = this.enLigne()?.certificatSha256;
        return !!reference && !!version.certificatSha256 && version.certificatSha256 !== reference;
    }

    enMo(octets: number): string {
        return (octets / (1024 * 1024)).toFixed(0);
    }

    private executer(appel: Observable<IResponse>, succes: string): void {
        appel.pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
            next: () => {
                this.messages.add({ severity: 'success', summary: succes });
                this.charger();
            },
            error: (message) => this.signalerErreur(message)
        });
    }

    private signalerErreur(message: unknown): void {
        this.messages.add({ severity: 'error', summary: 'Erreur', detail: typeof message === 'string' ? message : 'Opération impossible', life: 8000 });
    }
}
