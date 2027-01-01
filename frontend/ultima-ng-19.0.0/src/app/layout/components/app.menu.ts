import { Component, DestroyRef, ElementRef, inject, Input, SimpleChanges, ViewChild } from '@angular/core';
import { CommonModule } from '@angular/common';
import { RouterModule } from '@angular/router';
import { MenuItem } from 'primeng/api';
import { AppMenuitem } from './app.menuitem';
import { IUser } from '@/interface/user';
import { UserService } from '@/service/user.service';
import { DrhService } from '@/service/drh.service';
import { HabilitationService } from '@/service/habilitation.service';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

@Component({
    selector: 'app-menu, [app-menu]',
    standalone: true,
    imports: [CommonModule, AppMenuitem, RouterModule],
    template: ` <ul class="layout-menu" #menuContainer>
        <ng-container *ngFor="let item of model; let i = index">
            <li app-menuitem *ngIf="!item.separator" [item]="item" [index]="i" [root]="true"></li>
            <li *ngIf="item.separator" class="menu-separator"></li>
        </ng-container>
    </ul>`
})
export class AppMenu {
    @Input() user?: IUser;
    el: ElementRef = inject(ElementRef);
    private userService = inject(UserService);
    private drhService = inject(DrhService);
    private habilitations = inject(HabilitationService);
    private destroyRef = inject(DestroyRef);

    @ViewChild('menuContainer') menuContainer!: ElementRef;

    model: MenuItem[] = [];

    /** Fonction ACCUEIL activee par le DA pour un AGENT_CREDIT (menu accueil en plus). */
    private fonctionAccueil = false;
    private fonctionsChargees = false;

    /** Contexte DRH (congés) : responsable de département / habilitation DRH -> menus supplémentaires. */
    private estResponsableDrh = false;
    private estHabiliteDrh = false;
    /** V154 : fonctions déléguées (VALIDATION_CONGES, PRESENCES…) et habilitation DGA. */
    private fonctionsDrh: string[] = [];
    /** Fonctions consultables sans droit d'écriture : la DSIG sur les présences et mouvements. */
    private fonctionsLectureDrh: string[] = [];
    private estDgaDrh = false;
    private contexteDrhCharge = false;

    /** V159 lot 3 : crédits sans responsable sur le périmètre du DA, affiché dans le libellé du menu. */
    private aTraiterAffectation = 0;
    private compteurAffectationCharge = false;

    /** V178 : porte-clés d'habilitations, demandé une fois puis gardé en mémoire. */
    private habilitationsChargees = false;

    ngOnInit() {
        this.initializeMenu();
        this.chargerHabilitations();
        this.chargerFonctions();
        this.chargerContexteDrh();
        this.chargerCompteurAffectation();
    }

    /**
     * Le porte-clés décide des entrées soumises à habilitation (V178). Tant qu'il n'est pas
     * arrivé, ces entrées restent masquées ; en cas d'échec, le menu reste tel quel plutôt que
     * d'afficher des écrans que le serveur refuserait.
     */
    private chargerHabilitations() {
        if (this.habilitationsChargees) {
            return;
        }
        this.habilitationsChargees = true;
        this.habilitations
            .charger$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: () => this.initializeMenu(),
                error: () => {}
            });
    }

    /** Vrai si le compte porte cette rubrique d'habilitation. */
    private peut(rubrique: string): boolean {
        return this.habilitations.peut(rubrique);
    }

    /** Une seule des rubriques suffit : un écran peut être ouvert par plusieurs clés (V194). */
    private peutUne(...rubriques: string[]): boolean {
        return rubriques.some((r) => this.habilitations.peut(r));
    }

    /** Le service Audit contrôle après coup : son groupe de menu est en lecture seule. */
    private get estAudit(): boolean {
        return this.estManager('Audit');
    }

    /** Le DA voit combien de crédits attendent une affectation (non affectés + à réaffecter). */
    private chargerCompteurAffectation() {
        if (this.user?.role !== 'DA' || this.compteurAffectationCharge) {
            return;
        }
        this.compteurAffectationCharge = true;
        this.userService
            .getCompteurAffectations$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    const c = (response.data as any)?.compteur;
                    const n = (c?.nbNonAffectes || 0) + (c?.nbAReaffecter || 0);
                    if (n > 0) {
                        this.aTraiterAffectation = n;
                        this.initializeMenu();
                    }
                },
                error: () => {}
            });
    }

    /** Tout agent peut être responsable de département (congés) : on interroge le backend une fois. */
    private chargerContexteDrh() {
        if (this.contexteDrhCharge) {
            return;
        }
        this.contexteDrhCharge = true;
        this.drhService
            .contexte$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    const contexte = (response.data as any)?.contexte;
                    this.fonctionsLectureDrh = contexte?.fonctionsLecture || [];
                    if (contexte?.estResponsable || contexte?.estDrh || contexte?.estDelegue || contexte?.estDga
                        || this.fonctionsLectureDrh.length) {
                        this.estResponsableDrh = !!contexte?.estResponsable;
                        this.estHabiliteDrh = !!contexte?.estDrh;
                        this.fonctionsDrh = contexte?.fonctions || [];
                        this.estDgaDrh = !!contexte?.estDga;
                        this.initializeMenu();
                    }
                },
                error: () => {}
            });
    }

    /** Un AGENT_CREDIT peut cumuler la fonction ACCUEIL : on interroge le backend une fois. */
    private chargerFonctions() {
        if (this.user?.role !== 'AGENT_CREDIT' || this.fonctionsChargees) {
            return;
        }
        this.fonctionsChargees = true;
        this.userService
            .getMesFonctions$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    const fonctions: string[] = response.data?.fonctions || [];
                    if (fonctions.includes('ACCUEIL')) {
                        this.fonctionAccueil = true;
                        this.initializeMenu();
                    }
                },
                error: () => {}
            });
    }

    /**
     * Menu organisé en groupes de premier niveau par métier, communs à tous les profils.
     * Chaque groupe ne contient que les entrées autorisées pour le profil connecté ;
     * un groupe vide n'apparaît pas. Une entrée = une seule définition (plus de doublons).
     */
    private initializeMenu() {
        this.model = [
            {
                label: 'Tableau de bord',
                icon: 'pi pi-home',
                items: [
                    {
                        label: 'Tableau de bord',
                        icon: 'pi pi-fw pi-chart-pie',
                        routerLink: ['/dashboards/']
                    }
                ]
            },
            this.groupe('Crédit', 'pi pi-credit-card', this.menuCredit()),
            this.groupe('Caisse & contrôle', 'pi pi-calculator', this.menuCaisse()),
            this.groupe('Clients & sociétariat', 'pi pi-users', this.menuClients()),
            this.groupe('Audit', 'pi pi-search', this.menuAudit()),
            this.groupe('Ressources humaines', 'pi pi-briefcase', this.menuRh()),
            this.groupe('Avances sur salaire', 'pi pi-wallet', this.menuAvances()),
            this.groupe('Administration & outils', 'pi pi-cog', this.menuAdmin()),
            {
                label: 'Aide',
                icon: 'pi pi-question-circle',
                items: [
                    {
                        label: "Guide d'utilisation — Circuit de crédit",
                        icon: 'pi pi-fw pi-book',
                        routerLink: ['/dashboards/guide-circuit-credit']
                    }
                ]
            }
        ].filter((g): g is MenuItem => g !== null);
    }

    private groupe(label: string, icon: string, items: MenuItem[]): MenuItem | null {
        return items.length > 0 ? { label, icon, items } : null;
    }

    private get role(): string | undefined {
        return this.user?.role;
    }

    private get service(): string | undefined {
        return this.user?.service;
    }

    private estManager(service: string): boolean {
        return this.role === 'MANAGER' && this.service === service;
    }

    // ==================== Audit ====================

    /**
     * Groupe du service Audit (V194) : cinq sous-menus qui suivent les missions d'un audit
     * interne, et non l'architecture de la plateforme. Tous les écrans listés existent déjà et
     * sont ouverts en LECTURE SEULE — le serveur refuse toute action à un compte du service,
     * quoi que le navigateur envoie. Chaque sous-menu est commandé par sa propre rubrique, donc
     * la responsable de l'audit peut n'en ouvrir qu'une partie à un auditeur.
     */
    private menuAudit(): MenuItem[] {
        const groupes: MenuItem[] = [];

        // Le journal unifie reunit les huit journaux : il est en tete, hors des cinq familles,
        // parce qu'il ne depend d'aucune et que l'une ou l'autre rubrique d'audit y donne acces.
        if (this.peutUne('AUDIT_CREDIT', 'AUDIT_ACCES')) {
            groupes.push({ label: 'Actions sensibles', icon: 'pi pi-fw pi-list-check', routerLink: ['/dashboards/audit/actions'] });
        }

        if (this.peut('AUDIT_CREDIT')) {
            groupes.push({
                label: 'Crédit',
                icon: 'pi pi-fw pi-credit-card',
                items: [
                    { label: 'Dossiers du réseau', icon: 'pi pi-fw pi-folder-open', routerLink: ['/dashboards/credits-valides-de'] },
                    { label: 'Journal des décisions', icon: 'pi pi-fw pi-history', routerLink: ['/dashboards/audit/decisions'] },
                    { label: 'Annulations et sorties', icon: 'pi pi-fw pi-ban', routerLink: ['/dashboards/audit/annulations'] },
                    { label: 'Corrections de numéro de membre', icon: 'pi pi-fw pi-pencil', routerLink: ['/dashboards/audit/numeros-membre'] },
                    { label: 'Délais et dérogations', icon: 'pi pi-fw pi-clock', routerLink: ['/dashboards/audit/delais'] },
                    { label: 'Indicateurs mensuels', icon: 'pi pi-fw pi-chart-bar', routerLink: ['/dashboards/rapport-mensuel'] }
                ]
            });
        }
        if (this.peut('AUDIT_CAISSE')) {
            groupes.push({
                label: 'Caisse & comptes',
                icon: 'pi pi-fw pi-calculator',
                items: [
                    { label: 'Audit rapprochement', icon: 'pi pi-fw pi-shield', routerLink: ['/dashboards/audit-rapprochement'] },
                    { label: 'Arrêtés de caisse', icon: 'pi pi-fw pi-money-bill', routerLink: ['/dashboards/suivi-arrete-caisse'] },
                    { label: 'Crédits négatifs', icon: 'pi pi-fw pi-exclamation-circle', routerLink: ['/dashboards/credits-negatifs'] },
                    { label: 'Comptes mal adossés', icon: 'pi pi-fw pi-link', routerLink: ['/dashboards/comptes-mal-adosses'] },
                    { label: 'Crédits clôturés avec reste dû', icon: 'pi pi-fw pi-lock', routerLink: ['/dashboards/credits-clotures-reste-du'] },
                    { label: 'Crédits vivants sans échéancier', icon: 'pi pi-fw pi-calendar-times', routerLink: ['/dashboards/credits-sans-echeancier'] },
                    { label: 'Crédits clos, capital non encaissé', icon: 'pi pi-fw pi-wallet', routerLink: ['/dashboards/credits-clos-capital-non-encaisse'] },
                    { label: 'Comptes hors agence', icon: 'pi pi-fw pi-building', routerLink: ['/dashboards/comptes-hors-agence'] },
                    { label: 'Évolution des écarts', icon: 'pi pi-fw pi-chart-line', routerLink: ['/dashboards/evolution-ecarts'] }
                ]
            });
        }
        if (this.peut('AUDIT_PORTEFEUILLE')) {
            groupes.push({
                label: 'Portefeuille',
                icon: 'pi pi-fw pi-wallet',
                items: [
                    { label: 'Portefeuille à risque', icon: 'pi pi-fw pi-exclamation-triangle', routerLink: ['/dashboards/portefeuille-risque'] },
                    { label: 'Classes de confiance', icon: 'pi pi-fw pi-shield', routerLink: ['/dashboards/score-confiance'] },
                    { label: 'Portefeuille crédits SAF', icon: 'pi pi-fw pi-wallet', routerLink: ['/dashboards/portefeuille-saf'] },
                    { label: 'Affectations par agent', icon: 'pi pi-fw pi-users', routerLink: ['/dashboards/portefeuille-affectation'] },
                    { label: 'Appréciation des agents', icon: 'pi pi-fw pi-star', routerLink: ['/dashboards/portefeuille-scores'] },
                    { label: 'Dossiers au contentieux', icon: 'pi pi-fw pi-flag', routerLink: ['/dashboards/portefeuille-contentieux'] }
                ]
            });
        }
        if (this.peut('AUDIT_CLIENTELE')) {
            groupes.push({
                label: 'Clientèle',
                icon: 'pi pi-fw pi-users',
                items: [
                    { label: 'Membres et SAF', icon: 'pi pi-fw pi-verified', routerLink: ['/dashboards/membres-saf'] },
                    { label: 'Fiche signalétique et rapprochement', icon: 'pi pi-fw pi-id-card', routerLink: ['/dashboards/verification-client'] },
                    { label: 'Changements de téléphone', icon: 'pi pi-fw pi-phone', routerLink: ['/dashboards/changement-telephone/inspection'] },
                    { label: 'Assainissement des fiches', icon: 'pi pi-fw pi-check-square', routerLink: ['/dashboards/assainissement'] },
                    { label: 'Membres en anomalie', icon: 'pi pi-fw pi-user-minus', routerLink: ['/dashboards/membres-anomalie'] }
                ]
            });
        }
        if (this.peut('AUDIT_ACCES')) {
            groupes.push({
                label: 'Accès & traces',
                icon: 'pi pi-fw pi-key',
                items: [
                    { label: 'Comptes et habilitations', icon: 'pi pi-fw pi-key', routerLink: ['/dashboards/audit/comptes'] },
                    { label: 'Usage de la plateforme', icon: 'pi pi-fw pi-chart-line', routerLink: ['/dashboards/usage-plateforme'] },
                    { label: 'Contacts des agents', icon: 'pi pi-fw pi-address-book', routerLink: ['/dashboards/contacts-equipe'] }
                ]
            });
        }
        return groupes;
    }

    // ==================== Crédit ====================

    /**
     * Cinq familles repliables, dans l'ordre du travail d'un responsable de crédit (12/12/2026) :
     * décider (dossiers), piloter (réseau), surveiller (portefeuille et risque), animer (agents),
     * corriger (contrôles SAF). Les conditions d'accès de chaque entrée sont inchangées ; une
     * famille vide n'apparaît pas. « Évolution des écarts » est partie dans Caisse & contrôle et
     * « Usage de la plateforme » dans Administration & outils, qui sont leurs métiers.
     */
    private menuCredit(): MenuItem[] {
        const role = this.role || '';
        const familles: MenuItem[] = [];
        const famille = (label: string, icon: string, entrees: MenuItem[]) => {
            if (entrees.length > 0) {
                familles.push({ label, icon, items: entrees });
            }
        };

        // ---- 1. Dossiers de crédit : réception, instruction, décision ----
        const dossiers: MenuItem[] = [];
        if (role === 'AGENT_ACCUEIL' || (role === 'AGENT_CREDIT' && this.fonctionAccueil)) {
            dossiers.push(
                { label: 'Réception · Particulier', icon: 'pi pi-fw pi-user', routerLink: ['/dashboards/accueil/reception-demande'] },
                { label: 'Réception · Groupe', icon: 'pi pi-fw pi-users', routerLink: ['/dashboards/agent-credit/demande-groupe'] },
                { label: 'Mes demandes réceptionnées', icon: 'pi pi-fw pi-list-check', routerLink: ['/dashboards/accueil/mes-receptions'] }
            );
        } else if (role === 'AGENT_CREDIT') {
            // V149 : un agent dont la fonction accueil a été retirée garde le suivi (et la correction)
            // de ses propres saisies renvoyées par le DA
            dossiers.push({ label: 'Mes demandes réceptionnées', icon: 'pi pi-fw pi-list-check', routerLink: ['/dashboards/accueil/mes-receptions'] });
        }
        if (role === 'AGENT_CREDIT') {
            dossiers.push({ label: 'Demandes affectées par mon DA', icon: 'pi pi-fw pi-inbox', routerLink: ['/dashboards/agent-credit/demandes-affectees'] });
        }
        if (role === 'DA') {
            dossiers.push({ label: 'Affectations & réorientation', icon: 'pi pi-fw pi-directions', routerLink: ['/dashboards/da/receptions-a-affecter'] });
        }
        if (role === 'AGENT_CREDIT' || role === 'DA') {
            // V148 : la liste « en cours » ne contient plus les dossiers approuvés / rejetés,
            // qui ont leur propre page (réservée DA et agents de crédit)
            dossiers.push(
                { label: 'Dossiers en cours', icon: 'pi pi-fw pi-folder-open', routerLink: ['/dashboards/credit/individuel/attente'] },
                { label: 'Dossiers clôturés', icon: 'pi pi-fw pi-verified', routerLink: ['/dashboards/credit/individuel/clotures'] }
            );
        }
        if (role === 'DG') {
            dossiers.push({ label: 'Crédits à valider (≥ 100 M)', icon: 'pi pi-fw pi-crown', routerLink: ['/dashboards/credits-a-valider-dg'] });
        }
        if (this.estManager('DE')) {
            // Une seule entrée : l'écran filtre lui-même par niveau de validation (cartes DA / DR / DE / DG).
            dossiers.push(
                { label: 'Rejets DG à confirmer', icon: 'pi pi-fw pi-exclamation-triangle', routerLink: ['/dashboards/rejets-dg-a-confirmer'] },
                { label: 'Crédits validés', icon: 'pi pi-fw pi-check-circle', routerLink: ['/dashboards/credits-valides-de'] }
            );
        }
        if (this.estManager('DI')) {
            dossiers.push({ label: 'Inspection des crédits validés DR', icon: 'pi pi-fw pi-search-plus', routerLink: ['/dashboards/inspection-credits'] });
        }
        // Simulateur de credit (30/12/2026) : ceux qui parlent de credit avec un membre ou decident
        // d'un dossier ; la DSIG pour l'assistance. Le serveur applique la meme liste.
        if (['AGENT_ACCUEIL', 'AGENT_CREDIT', 'DA', 'RA', 'DR', 'SUPER_ADMIN'].includes(role) || this.estManager('DE') || this.estManager('DSIG')) {
            dossiers.push({ label: 'Simulateur de crédit', icon: 'pi pi-fw pi-calculator', routerLink: ['/dashboards/simulateur-credit'] });
        }
        famille('Dossiers de crédit', 'pi pi-fw pi-folder', dossiers);

        // ---- 2. Pilotage du réseau : ce qui a été accordé, les suivis, les rapports ----
        const pilotage: MenuItem[] = [];
        if (role === 'DA') {
            pilotage.push({ label: 'Suivi crédits de mon agence', icon: 'pi pi-fw pi-chart-line', routerLink: ['/dashboards/suivi-credits-reseau'] });
        }
        if (role === 'DR') {
            pilotage.push({ label: 'Suivi crédits de ma délégation', icon: 'pi pi-fw pi-chart-line', routerLink: ['/dashboards/suivi-credits-reseau'] });
        }
        if (role === 'DG') {
            pilotage.push({ label: 'Suivi Direction Exploitation', icon: 'pi pi-fw pi-chart-line', routerLink: ['/dashboards/dg-vue-de'] });
        }
        // Credits octroyes (07/11/2026) : une seule entree, l'ecran s'adaptant au niveau que le profil peut voir.
        if (['DA', 'RA', 'DR', 'DG', 'SUPER_ADMIN'].includes(role)
            || this.estManager('DE') || this.estManager('DSIG') || this.estManager('DI')
            || this.estManager('DF') || this.estManager('Audit')) {
            pilotage.push({ label: 'Crédits octroyés', icon: 'pi pi-fw pi-verified', routerLink: ['/dashboards/credits-octroyes'] });
        }
        // Rapports du reseau (V167) et rapport d'activite du point de service (V168) : l'agent saisit
        // son PS si son DA l'a designe, le DA centralise, le DR verifie, la DE consolide.
        if (['AGENT_CREDIT', 'DA', 'DR', 'DG', 'SUPER_ADMIN'].includes(role) || this.estManager('DE')) {
            pilotage.push(
                { label: 'Indicateurs mensuels', icon: 'pi pi-fw pi-table', routerLink: ['/dashboards/rapport-mensuel'] },
                { label: 'Rapport annuel', icon: 'pi pi-fw pi-book', routerLink: ['/dashboards/rapport-activite'] }
            );
        }
        // Synthese hebdomadaire de direction (V198) : le courriel du lundi, relisible a l'ecran.
        if (this.peut('SYNTHESE_DIRECTION')) {
            pilotage.push({ label: 'Synthèse de direction', icon: 'pi pi-fw pi-chart-bar', routerLink: ['/dashboards/synthese-direction'] });
        }
        famille('Pilotage du réseau', 'pi pi-fw pi-chart-line', pilotage);

        // ---- 3. Portefeuille et risque ----
        const portefeuille: MenuItem[] = [];
        if (['AGENT_CREDIT', 'DA', 'DR', 'DG'].includes(role) || this.estManager('DE') || this.peut('AUDIT_PORTEFEUILLE')) {
            portefeuille.push({ label: 'Portefeuille crédits SAF', icon: 'pi pi-fw pi-wallet', routerLink: ['/dashboards/portefeuille-saf'] });
        }
        // Portefeuille a risque par agent et par produit (29/10/2026) et classes de confiance :
        // rubrique donnee par le role au reseau (V190) et par la matrice aux departements DSIG.
        if (this.peut('PORTEFEUILLE_RISQUE')) {
            portefeuille.push(
                { label: 'Portefeuille à risque', icon: 'pi pi-fw pi-exclamation-triangle', routerLink: ['/dashboards/portefeuille-risque'] },
                { label: 'Classes de confiance', icon: 'pi pi-fw pi-shield', routerLink: ['/dashboards/score-confiance'] }
            );
        }
        // Affectation des credits SAF aux agents (V159) : le DA affecte, l'agent voit son
        // portefeuille, DR / DE / DG consultent par point de service et par agent.
        if (role === 'DA') {
            portefeuille.push({
                label: this.aTraiterAffectation > 0 ? `Affectation du portefeuille (${this.aTraiterAffectation})` : 'Affectation du portefeuille',
                icon: 'pi pi-fw pi-users',
                routerLink: ['/dashboards/portefeuille-affectation']
            });
        } else if (role === 'AGENT_CREDIT') {
            portefeuille.push({ label: 'Mon portefeuille', icon: 'pi pi-fw pi-briefcase', routerLink: ['/dashboards/portefeuille-affectation'] });
        } else if (['DR', 'DG'].includes(role) || this.estManager('DE') || this.peut('AUDIT_PORTEFEUILLE')) {
            portefeuille.push({ label: 'Portefeuille par agent', icon: 'pi pi-fw pi-users', routerLink: ['/dashboards/portefeuille-affectation'] });
        }
        // Dossiers au contentieux (V166) : le DA les confie a ses agents de recouvrement, le DR consulte.
        if (['DA', 'DR'].includes(role) || this.peut('AUDIT_PORTEFEUILLE')) {
            portefeuille.push({ label: 'Dossiers au contentieux', icon: 'pi pi-fw pi-gavel', routerLink: ['/dashboards/portefeuille-contentieux'] });
        }
        famille(
            role === 'DA' && this.aTraiterAffectation > 0 ? `Portefeuille et risque (${this.aTraiterAffectation})` : 'Portefeuille et risque',
            'pi pi-fw pi-briefcase',
            portefeuille
        );

        // ---- 4. Agents de crédit : l'équipe ----
        const agents: MenuItem[] = [];
        if (role === 'DA') {
            agents.push(
                { label: 'Gestion des agents', icon: 'pi pi-fw pi-users', routerLink: ['/dashboards/da/gestion-agents'] },
                // Le directeur d'agence mute ses agents, y compris vers une autre agence.
                { label: 'Rotation des agents', icon: 'pi pi-fw pi-sync', routerLink: ['/dashboards/rotation-agents'] }
            );
        }
        // Rotation (lot 3) : dossiers en cours portes par un agent parti ou desactive. Pas de
        // « Rotation des agents » pour le DR : l'ecran liste les agents d'UNE agence.
        if (role === 'DA' || role === 'DR') {
            agents.push({ label: 'Dossiers à réattribuer', icon: 'pi pi-fw pi-user-edit', routerLink: ['/dashboards/dossiers-a-reattribuer'] });
        }
        // Appreciation des agents a partir de leur portefeuille (V164) : DE, DG, DR (sa delegation).
        if (['DR', 'DG', 'SUPER_ADMIN'].includes(role) || this.estManager('DE') || this.peut('AUDIT_PORTEFEUILLE')) {
            agents.push({ label: 'Appréciation des agents', icon: 'pi pi-fw pi-star', routerLink: ['/dashboards/portefeuille-scores'] });
        }
        // Contacts verifies des agents (V173) : la regle vit dans la matrice d'habilitations (V178).
        if (this.peut('CONTACTS_AGENTS')) {
            agents.push({ label: 'Contacts des agents', icon: 'pi pi-fw pi-id-card', routerLink: ['/dashboards/contacts-equipe'] });
        }
        famille('Agents de crédit', 'pi pi-fw pi-id-card', agents);

        // ---- 5. Contrôles SAF : anomalies à corriger ----
        const controles: MenuItem[] = [];
        // Membres et SAF (26/10/2026) : verifier un numero sans ouvrir une demande, et voir les
        // dossiers de son perimetre dont le numero est inconnu de SAF ; le serveur decide du perimetre.
        if (['AGENT_CREDIT', 'AGENT_ACCUEIL', 'DA', 'RA', 'DR', 'DG', 'SUPER_ADMIN'].includes(role)
            || this.estManager('DE') || this.estManager('DI') || this.peut('CREDITS_SUIVI') || this.peut('FICHE_RAPPROCHEMENT') || this.peut('AUDIT_CLIENTELE')) {
            controles.push({ label: 'Membres et SAF', icon: 'pi pi-fw pi-verified', routerLink: ['/dashboards/membres-saf'] });
        }
        // Credits a solde negatif (V177), comptes de remboursement mal adosses (V196) et comptes
        // ouverts hors de l'agence du client (V214) : meme rubrique, memes personnes en repondent.
        if (this.peut('CREDITS_NEGATIFS')) {
            controles.push(
                { label: 'Crédits négatifs', icon: 'pi pi-fw pi-exclamation-circle', routerLink: ['/dashboards/credits-negatifs'] },
                { label: 'Comptes mal adossés', icon: 'pi pi-fw pi-link', routerLink: ['/dashboards/comptes-mal-adosses'] },
                { label: 'Crédits clôturés avec reste dû', icon: 'pi pi-fw pi-lock', routerLink: ['/dashboards/credits-clotures-reste-du'] },
                { label: 'Crédits vivants sans échéancier', icon: 'pi pi-fw pi-calendar-times', routerLink: ['/dashboards/credits-sans-echeancier'] },
                { label: 'Crédits clos, capital non encaissé', icon: 'pi pi-fw pi-wallet', routerLink: ['/dashboards/credits-clos-capital-non-encaisse'] },
                { label: 'Comptes hors agence', icon: 'pi pi-fw pi-building', routerLink: ['/dashboards/comptes-hors-agence'] }
            );
        }
        // Reconstitution du plan d'un credit (lot 1, 01/01/2027) : reservee a l'equipe operationnelle
        // de la DSIG, comme le retablissement. C'est le rattachement du compte qui ouvre l'entree,
        // pas la matrice ; le serveur reverifie a chaque appel.
        const cles = this.habilitations.porteClesCourant;
        if ((cles?.service || '').toUpperCase() === 'DSIG' && cles?.departementCode === 'OPERATIONNEL') {
            controles.push({ label: 'Reconstitution du plan', icon: 'pi pi-fw pi-wrench', routerLink: ['/dashboards/reconstitution-plan'] });
        }
        famille('Contrôles SAF', 'pi pi-fw pi-check-square', controles);

        return familles;
    }

    // ==================== Caisse & contrôle ====================

    private menuCaisse(): MenuItem[] {
        const items: MenuItem[] = [];
        if (this.role === 'AGENT_CREDIT' || this.role === 'CAISSE') {
            items.push({
                label: 'Rapprochement caisse',
                icon: 'pi pi-fw pi-calculator',
                routerLink: ['/dashboards/rapprochement-caisse']
            });
        }
        if (this.role === 'RA') {
            items.push({
                label: 'Outil rapprochement caisse',
                icon: 'pi pi-fw pi-calculator',
                routerLink: ['/dashboards/rapprochement-caisse-ra']
            });
        }
        // V187 : le service Audit recoit la rubrique par son role, la matrice peut en ouvrir
        // l'ecran a un departement. Une seule regle : la rubrique.
        if (this.peut('RAPPROCHEMENT_CAISSE')) {
            items.push({
                label: 'Audit rapprochement',
                icon: 'pi pi-fw pi-shield',
                routerLink: ['/dashboards/audit-rapprochement']
            });
        }
        if (this.peut('ARRETE_CAISSE')) {
            items.push({
                label: 'Suivi des arrêtés de caisse',
                icon: 'pi pi-fw pi-money-bill',
                routerLink: ['/dashboards/suivi-arrete-caisse']
            });
        }
        if (this.estManager('DE')) {
            items.push({
                label: 'Situation stock',
                icon: 'pi pi-fw pi-box',
                routerLink: ['/dashboards/situation-stock']
            });
        }
        if (this.role === 'AGENT_CREDIT') {
            items.push({
                label: 'Gestion stock',
                icon: 'pi pi-fw pi-box',
                routerLink: ['/dashboards/stock']
            });
        }
        // Évolution des écarts de rapprochement (V217) : la courbe des écarts figés chaque matin
        // par l'outil de bureau. Sa rubrique est la sienne (V218) et non CREDITS_NEGATIFS : la DG
        // n'a pas cette dernière. EVOLUTION_ECARTS va à la DG, la DE, l'inspection (DI), l'Audit
        // et la DSIG ; AUDIT_CAISSE ouvre aussi l'écran. Rangée ici depuis le 12/12/2026 : c'est
        // un sujet de rapprochement comptable, pas de crédit.
        if (this.peutUne('EVOLUTION_ECARTS', 'AUDIT_CAISSE')) {
            items.push({
                label: 'Évolution des écarts',
                icon: 'pi pi-fw pi-chart-line',
                routerLink: ['/dashboards/evolution-ecarts']
            });
        }
        return items;
    }

    // ==================== Clients & sociétariat ====================

    private menuClients(): MenuItem[] {
        const items: MenuItem[] = [];
        // Suivi sociétariat : seul écran que porte encore la rubrique « Clients et sociétariat »
        // depuis que la vérification des documents a la sienne (V186). Le rôle ouvrait cet écran
        // en dur ; il passe par la matrice, qui le donne aux mêmes rôles (V188).
        if (this.peut('CLIENTS_SOCIETARIAT')) {
            items.push({
                label: 'Suivi sociétariat',
                icon: 'pi pi-fw pi-id-card',
                routerLink: ['/dashboards/suivi-societariat']
            });
        }
        // Assainissement des fiches : même écran pour les directions que pour le sociétariat
        if (this.peut('ASSAINISSEMENT')) {
            items.push({
                label: 'Assainissement',
                icon: 'pi pi-fw pi-check-square',
                routerLink: ['/dashboards/assainissement']
            });
        }
        // Lots de corrections (V230) : le DA importe, la hiérarchie suit, l'agent traite sa liste.
        if (this.peut('CORRECTIONS_IMPORT')) {
            items.push({ label: 'Import des corrections', icon: 'pi pi-fw pi-upload', routerLink: ['/dashboards/corrections-import'] });
        }
        if (this.peut('CORRECTIONS_SUIVI')) {
            items.push({ label: 'Suivi des corrections', icon: 'pi pi-fw pi-chart-bar', routerLink: ['/dashboards/suivi-corrections'] });
        }
        // Membres en anomalie (V233) : les nouvelles adhésions dont la fiche est incomplète, relevées
        // chaque matin. ANOMALIES_MEMBRES = la DSIG (réseau) ; ANOMALIES_MEMBRES_SUIVI = l'écran borné
        // au périmètre du compte (DA, RA, DR, directions).
        if (this.peutUne('ANOMALIES_MEMBRES', 'ANOMALIES_MEMBRES_SUIVI')) {
            items.push({ label: 'Membres en anomalie', icon: 'pi pi-fw pi-user-minus', routerLink: ['/dashboards/membres-anomalie'] });
        }
        if (this.role === 'AGENT_CREDIT' || this.role === 'AGENT_CORRECTEUR') {
            items.push({ label: 'Corrections à faire', icon: 'pi pi-fw pi-list-check', routerLink: ['/dashboards/corrections-a-faire'] });
        }
        if (this.role === 'AGENT_CREDIT') {
            if (this.user?.authorized) {
                items.push({
                    label: 'Correction P. Physique',
                    icon: 'pi pi-fw pi-user-edit',
                    routerLink: ['/dashboards/correction-physique']
                });
            }
            items.push(
                {
                    label: 'Correction en attente',
                    icon: 'pi pi-fw pi-hourglass',
                    routerLink: ['/dashboards/correction-en-attente']
                },
                {
                    label: 'Changement téléphone',
                    icon: 'pi pi-fw pi-phone',
                    routerLink: ['/dashboards/changement-telephone/agent'],
                    // l'onglet « Signalements reçus » de cette page porte les numéros signalés par la hiérarchie
                }
            );
        }
        if (this.role === 'AGENT_CORRECTEUR') {
            items.push({
                label: 'Correction P. Physique',
                icon: 'pi pi-fw pi-user-edit',
                routerLink: ['/dashboards/correction-physique']
            });
        }
        if (this.role === 'DA') {
            items.push({
                label: 'Validation changement téléphone',
                icon: 'pi pi-fw pi-phone',
                routerLink: ['/dashboards/changement-telephone/da']
            });
        }
        if (this.peut('STATS_TELEPHONE')) {
            items.push({
                label: 'Inspection changement téléphone',
                icon: 'pi pi-fw pi-phone',
                routerLink: ['/dashboards/changement-telephone/inspection']
            });
        }
        if (this.peut('VERIFICATION_DOCUMENTS')) {
            items.push({
                label: 'Vérification des documents',
                icon: 'pi pi-fw pi-folder',
                routerLink: ['/dashboards/document-verification']
            });
        }
        // Fiche signaletique et rapprochement Production / Middleware. L'ecran existait depuis
        // longtemps mais plus aucune entree de menu n'y conduisait : la case de la matrice etait
        // cochee sans rien ouvrir, et l'equipe y arrivait par l'adresse (DSIG, 28/10/2026).
        if (this.peut('FICHE_RAPPROCHEMENT')) {
            items.push({
                label: 'Fiche signalétique et rapprochement',
                icon: 'pi pi-fw pi-id-card',
                routerLink: ['/dashboards/verification-client']
            });
        }
        return items;
    }

    // ==================== Ressources humaines ====================

    private menuRh(): MenuItem[] {
        const items: MenuItem[] = [
            // Congés & permission sociale : tout le personnel, y compris la caisse
            {
                label: 'Mes congés',
                icon: 'pi pi-fw pi-calendar',
                items: [
                    {
                        label: 'Ma prévision',
                        icon: 'pi pi-fw pi-calendar-plus',
                        routerLink: ['/dashboards/drh/ma-prevision']
                    },
                    {
                        label: 'Mes demandes de congé',
                        icon: 'pi pi-fw pi-send',
                        routerLink: ['/dashboards/drh/mes-conges']
                    },
                    {
                        label: 'Permission sociale',
                        icon: 'pi pi-fw pi-heart',
                        routerLink: ['/dashboards/drh/mes-permissions']
                    }
                ]
            }
        ];
        if (this.estResponsableDrh || (this.estDgaDrh && !this.estHabiliteDrh)) {
            items.push({
                label: this.estResponsableDrh ? 'Mon département' : 'Demandes des responsables (DGA)',
                icon: 'pi pi-fw pi-users',
                items: [
                    {
                        label: 'Prévisions',
                        icon: 'pi pi-fw pi-calendar-plus',
                        routerLink: ['/dashboards/drh/departement-previsions']
                    },
                    {
                        label: 'Demandes de congé',
                        icon: 'pi pi-fw pi-send',
                        routerLink: ['/dashboards/drh/conges-departement']
                    },
                    {
                        label: 'Mouvements du personnel',
                        icon: 'pi pi-fw pi-arrow-right-arrow-left',
                        routerLink: ['/dashboards/drh/mouvements-departement']
                    }
                ]
            });
        }
        // V154 : profil « Administration DRH » (rôle DRH, responsable du département DRH, MANAGER du
        // service DRH) = tout le menu ; un délégué ne voit que les rubriques de ses fonctions ; le DGA
        // voit les validations, présences et mouvements.
        const admin = this.estHabiliteDrh || this.estManager('DRH');
        // `fonctionsLectureDrh` ouvre la rubrique sans ouvrir l'écriture : l'écran s'en charge.
        const a = (f: string) =>
            admin ||
            this.fonctionsDrh.includes(f) ||
            this.fonctionsLectureDrh.includes(f) ||
            (this.estDgaDrh && ['VALIDATION_CONGES', 'VALIDATION_PREVISIONS', 'PRESENCES', 'MOUVEMENTS'].includes(f));
        const rubriques: MenuItem[] = [];
        if (this.role === 'SUPER_ADMIN') {
            // Le SUPER_ADMIN ne fait que configurer l'organisation ; l'opérationnel reste à la DRH
            rubriques.push({ label: 'Organisation (départements)', icon: 'pi pi-fw pi-sitemap', routerLink: ['/dashboards/drh/organisation'] });
        } else {
            if (a('VALIDATION_PREVISIONS')) rubriques.push({ label: 'Validation des prévisions', icon: 'pi pi-fw pi-check-square', routerLink: ['/dashboards/drh/validation-previsions'] });
            if (a('VALIDATION_CONGES')) {
                rubriques.push(
                    { label: 'Validation des congés', icon: 'pi pi-fw pi-verified', routerLink: ['/dashboards/drh/validation-conges'] },
                    { label: 'Congés et permissions validés', icon: 'pi pi-fw pi-calendar-times', routerLink: ['/dashboards/drh/conges-valides'] },
                    { label: 'Synthèse des congés', icon: 'pi pi-fw pi-chart-bar', routerLink: ['/dashboards/drh/synthese-conges'] },
                    { label: 'Reports de congés', icon: 'pi pi-fw pi-forward', routerLink: ['/dashboards/drh/reports-conges'] }
                );
            }
            if (a('ORGANISATION')) rubriques.push({ label: 'Organisation (départements)', icon: 'pi pi-fw pi-sitemap', routerLink: ['/dashboards/drh/organisation'] });
            if (a('PRESENCES')) rubriques.push({ label: 'Gestion des présences', icon: 'pi pi-fw pi-clock', routerLink: ['/dashboards/drh/presences'] });
            if (a('MOUVEMENTS')) rubriques.push({ label: 'Gestion des mouvements', icon: 'pi pi-fw pi-arrow-right-arrow-left', routerLink: ['/dashboards/drh/mouvements'] });
            if (a('PERSONNEL')) rubriques.push({ label: 'Gestion du personnel', icon: 'pi pi-fw pi-address-book', routerLink: ['/dashboards/gestion-personnel'] });
            if (a('AVANCES')) rubriques.push({ label: 'Validation des avances sur salaire', icon: 'pi pi-fw pi-wallet', routerLink: ['/dashboards/drh/validation-avances'] });
            if (admin) rubriques.push({ label: 'Délégations de fonctions', icon: 'pi pi-fw pi-user-plus', routerLink: ['/dashboards/drh/delegations'] });
        }
        if (rubriques.length) {
            items.push({
                label: 'Administration DRH',
                icon: 'pi pi-fw pi-briefcase',
                items: rubriques
            });
        }
        return items;
    }

    // ==================== Avances sur salaire ====================

    private menuAvances(): MenuItem[] {
        const items: MenuItem[] = [];
        // Ouvert à tout le personnel, sauf la caisse (rapprochement + congés uniquement)
        if (this.role !== 'CAISSE') {
            items.push(
                {
                    label: 'Demander une avance',
                    icon: 'pi pi-fw pi-money-bill',
                    routerLink: ['/dashboards/demande-avance-salaire']
                },
                {
                    label: "Mes demandes d'avance",
                    icon: 'pi pi-fw pi-list',
                    routerLink: ['/dashboards/mes-demandes-salaire']
                }
            );
        }
        if (this.role === 'DF' || this.service === 'DF') {
            // La vue de confirmation DF est intégrée au tableau de bord d'accueil (DfComponent)
            items.push({
                label: 'Confirmation des avances (DF)',
                icon: 'pi pi-fw pi-building',
                routerLink: ['/dashboards/']
            });
        }
        return items;
    }

    // ==================== Administration & outils ====================

    private menuAdmin(): MenuItem[] {
        const items: MenuItem[] = [];
        if (this.role === 'SUPER_ADMIN') {
            items.push(
                {
                    label: 'Configuration réseau',
                    icon: 'pi pi-fw pi-cog',
                    routerLink: ['/dashboards/config']
                },
                {
                    label: 'Réseau — Géolocalisation',
                    icon: 'pi pi-fw pi-map-marker',
                    routerLink: ['/dashboards/reseau-geo']
                },
                {
                    label: 'Réseau — Carte',
                    icon: 'pi pi-fw pi-map',
                    routerLink: ['/dashboards/reseau-carte']
                },
                // Dépôt et mise en ligne de l'APK servi par la page publique /application-mobile (V246)
                {
                    label: 'Application mobile — diffusion',
                    icon: 'pi pi-fw pi-mobile',
                    routerLink: ['/dashboards/application-mobile']
                }
            );
        }
        // Les reclamations du terrain (V207/V211) : six directions les recoivent par courriel,
        // et c'est ici qu'elles se traitent. La rubrique decide des destinataires comme de
        // l'acces a cet ecran — jamais le role.
        if (this.peut('RECLAMATIONS')) {
            items.push({
                label: 'Réclamations du terrain',
                icon: 'pi pi-fw pi-megaphone',
                routerLink: ['/dashboards/reclamations']
            });
        }
        // Reglage des habilitations par departement (V179) : responsable de service et administrateur.
        if (this.habilitations.porteClesCourant?.peutReglerLaMatrice) {
            items.push({
                label: 'Habilitations par département',
                icon: 'pi pi-fw pi-key',
                routerLink: ['/dashboards/habilitations']
            });
        }
        if (this.peut('ADMIN_OUTILS')) {
            items.push(
                {
                    label: 'Campagnes SMS',
                    icon: 'pi pi-fw pi-send',
                    routerLink: ['/dashboards/campagnes-sms']
                },
                {
                    label: 'Répertoires SMS',
                    icon: 'pi pi-fw pi-database',
                    routerLink: ['/dashboards/repertoires-sms']
                },
                {
                    label: 'Désinscriptions SMS',
                    icon: 'pi pi-fw pi-ban',
                    routerLink: ['/dashboards/desinscriptions-sms']
                },
                {
                    label: 'Actualiser décodeur',
                    icon: 'pi pi-fw pi-sync',
                    routerLink: ['/dashboards/actualiser-decodeur']
                }
            );
        }
        // Barometre d'usage de la plateforme (V175) : reseau pour la direction, delegation pour
        // le DR ; perimetre decide par le serveur, entree de menu par la matrice (V178). Range ici
        // depuis le 12/12/2026 : c'est un outil de la plateforme, pas une information de credit.
        if (this.peut('USAGE_PLATEFORME')) {
            items.push({
                label: 'Usage de la plateforme',
                icon: 'pi pi-fw pi-chart-line',
                routerLink: ['/dashboards/usage-plateforme']
            });
        }
        return items;
    }

    ngOnChanges(changes: SimpleChanges) {
        // Re-initialize menu whenever user input changes
        if (changes['user']) {
            this.initializeMenu();
            this.chargerFonctions();
            this.chargerContexteDrh();
        }
    }
}
