import { VerificationMembre, verificationBloquante } from '@/interface/membre-saf';
import { CHAMPS_IDENTITE_FIGES, CHAMPS_REPRIS_MODIFIABLES, ChampSaf, CreditSyntheseMembre, DossierPreSaisie, DoublonPreSaisie, OrigineChamp, ProfilRenouvellement, ReferencePreSaisie } from '@/interface/pre-saisie';
import { VoletSafComponent } from './volet-saf/volet-saf.component';
import { Agence } from '@/interface/agence';
import { Delegation } from '@/interface/delegation';
import { DemandeFonctionnaire, DemandeIndividuel, GarantiePropose, NATURE_CREDIT_FONCTIONNAIRE, TYPE_CONTRAT_OPTIONS_FONCTIONNAIRE, demandeFonctionnaireVide, quotiteCessibleFonctionnaire } from '@/interface/demande-individuel.interface';
import { PointVente } from '@/interface/point.vente';
import { RepriseSimulation, etatNavigation, libellePeriodiciteDemande } from '@/interface/simulation-credit';
import { TypeCreditDto } from '@/interface/typeCredit.model';
import { Activite, CreditActiviteData, SousActivite, SousSousActivite, TypeCredit } from '@/service/credit-activite.model';
import { UserService } from '@/service/user.service';
import { CommonModule, registerLocaleData } from '@angular/common';
import localeFr from '@angular/common/locales/fr';
import { Component, DestroyRef, inject, OnInit, signal } from '@angular/core';

registerLocaleData(localeFr, 'fr-FR');

/** Montant en GNF pour le bandeau de verdict (jamais dans un binding : texte construit une fois). */
const montantFr = (n: number | null | undefined): string => (n === null || n === undefined ? '—' : Math.round(n).toLocaleString('fr-FR'));
const dateFr = (s: string | Date | null | undefined): string => {
    if (!s) return '—';
    const d = new Date(s);
    return isNaN(d.getTime()) ? '—' : d.toLocaleDateString('fr-FR');
};
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule, NgForm } from '@angular/forms';
import { ActivatedRoute, Router } from '@angular/router';
import { MessageService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { CalendarModule } from 'primeng/calendar';
import { CardModule } from 'primeng/card';
import { CheckboxModule } from 'primeng/checkbox';
import { ChipModule } from 'primeng/chip';
import { DialogModule } from 'primeng/dialog';
import { DividerModule } from 'primeng/divider';
import { DropdownModule } from 'primeng/dropdown';
import { FileUploadModule } from 'primeng/fileupload';
import { InputGroupModule } from 'primeng/inputgroup';
import { InputNumberModule } from 'primeng/inputnumber';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { PanelModule } from 'primeng/panel';
import { PasswordModule } from 'primeng/password';
import { ProgressSpinnerModule } from 'primeng/progressspinner';
import { RadioButtonModule } from 'primeng/radiobutton';
import { RippleModule } from 'primeng/ripple';
import { TableModule } from 'primeng/table';
import { TextareaModule } from 'primeng/textarea';
import { ToastModule } from 'primeng/toast';
import { TooltipModule } from 'primeng/tooltip';

@Component({
    selector: 'app-demande-ind',
    standalone: true,
    imports: [
        CommonModule,
        FormsModule,
        InputTextModule,
        TextareaModule,
        FileUploadModule,
        ButtonModule,
        InputGroupModule,
        RippleModule,
        MessageModule,
        ProgressSpinnerModule,
        PasswordModule,
        DropdownModule,
        InputNumberModule,
        ToastModule,
        CalendarModule,
        RadioButtonModule,
        TableModule,
        DialogModule,
        DividerModule,
        CardModule,
        PanelModule,
        ChipModule,
        CheckboxModule,
        TooltipModule,
        VoletSafComponent
    ],
    templateUrl: './demande-ind.component.html',
    styleUrls: ['./demande-ind.component.scss'],
    providers: [MessageService]
})
export class DemandeIndComponent implements OnInit {
    // Propriétés existantes
    today: Date = new Date();
    currentUser: any = null;
    selectedAgence: Agence | null = null;

    // Propriétés pour les activités
    typesCredit: TypeCredit[] = CreditActiviteData.TYPES_CREDIT;
    activites: Activite[] = CreditActiviteData.ACTIVITES;
    sousActivites: SousActivite[] = [];
    sousSousActivites: SousSousActivite[] = [];

    // Sélections actuelles pour les dropdowns en cascade
    selectedActivite: Activite | null = null;
    selectedSousActivite: SousActivite | null = null;
    selectedSousSousActivite: SousSousActivite | null = null;
    selectedTypeCredit: TypeCredit | null = null;

    // FormData initialisé avec les valeurs par défaut
    formData: Partial<DemandeIndividuel> & {
        email?: string;
        dateAdhesion?: Date | null;
        sigle?: string;
        titreDirecteur?: string;
        numeroDemande?: string;
        numeroCredit?: string;
        prefectureActivite?: string;
        sousPrefectureActivite?: string;
        // Activités - utiliser number | undefined pour correspondre aux options dropdown
        selectedTypeActivite?: number;
        selectedSousActivite?: number;
        selectedSousSousActivite?: number;
    } = {
        // Informations de base
        nom: '',
        prenom: '',
        sernom: '',
        telephone: '',
        numeroMembre: '',

        // Localisation administrative - OBJETS pour les dropdowns
        delegation: undefined,
        agence: undefined,
        pos: undefined,
        prefecture: '',
        sousPrefecture: '',

        // Nature client
        natureClient: 'Demande credit Pour Particulier',
        nomPersonneMorale: '',
        sigle: '',
        titreDirecteur: '',

        // Informations personnelles
        typePiece: "Carte nationale d'identite",
        numId: '',
        dateNaissance: undefined,
        lieuxNaissance: '',
        genre: 'Masculin',
        situationMatrimoniale: 'Celebataire',
        nombrePersonneEnCharge: 0,
        nombrePersonneScolarise: 0,
        nomPere: '',
        nomMere: '',
        nomConjoint: '',
        addresseDomicileContact: '',
        typePropriete: '',
        nombreAnneeHabitation: 0,

        // Activité - codes numériques pour les dropdowns
        categorie: '',
        typeActivite: '',
        sousActivite: '',
        sousSousActivite: '',
        selectedTypeActivite: undefined,
        selectedSousActivite: undefined,
        selectedSousSousActivite: undefined,
        descriptionActivite: '',
        nombreAnneeActivite: 0,
        adresseLieuActivite: '',
        autreActivite: '',
        lieuActivite: '',
        natureActivite: '',
        currentActivite: '',
        profession: '',
        secteurActivite: '',
        prefectureActivite: '',
        sousPrefectureActivite: '',

        // Modalités de crédit
        montantDemande: 0,
        dureeDemande: 12,
        periodiciteRemboursement: 'Mensuelle',
        tauxInteret: 3,
        periodeDiffere: 0,
        nombreEcheance: 12,
        echeance: 0,
        objectCredit: 'Fond de roulement',
        detailObjectCredit: '',
        statutCredit: 'Nouveau',
        rangCredit: 1,
        tipCredito: undefined,

        // Système
        statutDemande: 'EN_ATTENTE',
        validationState: 'SELECTION',

        // Champs supplémentaires
        email: '',
        dateAdhesion: null,
        numeroDemande: '',
        numeroCredit: ''
    };

    // État du composant
    state = signal<{
        typeCreditos?: TypeCreditDto[];
        clientData?: any;
        allDelegations?: Delegation[];
        allAgences?: Agence[];
        allPointsVente?: PointVente[];
        filteredAgences?: Agence[];
        filteredPointsVente?: PointVente[];
        loading: boolean;
        submitting: boolean;
        message?: string;
        error?: any;
        garanties: GarantiePropose[];
        showGarantieDialog: boolean;
        currentGarantie: GarantiePropose;
        editingGarantieIndex?: number;
    }>({
        loading: false,
        submitting: false,
        message: undefined,
        error: undefined,
        allDelegations: [],
        allAgences: [],
        allPointsVente: [],
        filteredAgences: [],
        filteredPointsVente: [],
        garanties: [],
        showGarantieDialog: false,
        currentGarantie: this.createEmptyGarantie(),
        editingGarantieIndex: undefined
    });

    // Options pour nature client
    natureClientOptions = [
        { label: 'Demande crédit Pour Particulier', value: 'Demande credit Pour Particulier' },
        { label: 'Demande de Crédit Pour PME/PMI', value: 'Demande de Credit Pour PME/PMI' },
        { label: 'Demande de crédit Pour Professionnels', value: 'Demande de credit Pour Professionnels' },
        { label: 'Demande de crédit Pour Fonctionnaire', value: 'Demande de credit Pour Fonctionnaire' }
    ];

    // Extension fonctionnaire (nature « Fonctionnaire ») — hors formData pour ne pas polluer form.value
    fonctionnaire: DemandeFonctionnaire = this.getInitialFonctionnaire();

    // Pièces du dossier fonctionnaire, uploadées après création de la demande

    typeContratOptions = TYPE_CONTRAT_OPTIONS_FONCTIONNAIRE;

    // Options pour les dropdowns d'activités - value doit être number
    activiteOptions: { label: string; value: number; data: Activite }[] = [];
    sousActiviteOptions: { label: string; value: number; data: SousActivite }[] = [];
    sousSousActiviteOptions: { label: string; value: number; data: SousSousActivite }[] = [];
    typeCreditOptions: { label: string; value: number; data: TypeCredit }[] = [];

    typePieceOptions = [
        { label: "Carte nationale d'identité", value: "Carte nationale d'identite" },
        { label: "Carte d'identité Biométrique", value: "Carte d'identite Biometrique" },
        { label: "Possession d'état", value: "Possession d'état" },
        { label: "Carte d'identité personnelle", value: "Carte d'identite personnelle" },
        { label: 'Passeport', value: 'Passeport' }
    ];

    genreOptions = [
        { label: 'Masculin', value: 'Masculin' },
        { label: 'Féminin', value: 'Feminin' }
    ];

    situationMatrimonialeOptions = [
        { label: 'Célibataire', value: 'Celebataire' },
        { label: 'Marié(e)', value: 'Marie' },
        { label: 'Fiancé(e)', value: 'Fiance' },
        { label: 'Divorcé(e)', value: 'Divorce' },
        { label: 'Veuf(ve)', value: 'Veuf' }
    ];

    typeProprieteOptions = [
        { label: 'Propriétaire', value: 'Proprietaire' },
        { label: 'Locataire', value: 'Locataire' },
        { label: 'Hébergé', value: 'Heberge' }
    ];

    periodiciteOptions = [
        { label: 'Mensuelle', value: 'Mensuelle' },
        { label: 'Bimestrielle', value: 'Bimestrielle' },
        { label: 'Trimestrielle', value: 'Trimestrielle' },
        { label: 'Quatrimestrielle', value: 'Quatrimestrielle' },
        { label: 'Semestrielle', value: 'Semestrielle' },
        { label: 'Annuelle', value: 'Annuelle' }
    ];

    objectCreditOptions = [
        { label: 'Fond de roulement', value: 'Fond de roulement' },
        { label: 'Investissement', value: 'Investissement' },
        { label: 'Invest+Fond de Roulement', value: 'Invest+Fond de Roulement' },
        { label: 'Bon de Commande', value: 'Bon de Commande' }
    ];

    statutCreditOptions = [
        { label: 'Nouveau', value: 'Nouveau' },
        { label: 'Renouvellement', value: 'Renouvellement' }
    ];

    typeGarantieOptions = [
        { label: 'Caution Solidaire', value: 'Caution Solidaire' },
        { label: 'Garantie Financière', value: 'Garantie Financiere' },
        { label: 'Garantie Matérielle', value: 'Garantie Materielle' },
        { label: 'Autre Garantie', value: 'Autre Garantie' }
    ];

    // Services injectés
    public router = inject(Router);
    private destroyRef = inject(DestroyRef);
    private creditService = inject(UserService);
    private messageService = inject(MessageService);
    private activatedRoute = inject(ActivatedRoute);

    /** Mode reception : la demande est saisie par un agent d'accueil puis transmise au DA pour affectation. */
    isAccueilMode = false;

    ngOnInit(): void {
        this.isAccueilMode = this.activatedRoute.snapshot.data['mode'] === 'accueil';
        this.loadInitialData();
        this.initializeOptions();
        this.reprendreSimulation();
    }

    /** Modalités arrivées du simulateur de crédit (« Créer la demande ») : affichées dans un bandeau. */
    simulationReprise: RepriseSimulation | null = null;

    /**
     * Simulateur de crédit, lot 2 : les modalités simulées pré-remplissent la demande et restent
     * toutes modifiables. Le dossier porte un taux mensuel, le simulateur un taux annuel. Le type
     * de crédit n'est repris que s'il figure dans la liste du formulaire.
     */
    private reprendreSimulation(): void {
        const sim = etatNavigation<RepriseSimulation>('simulation');
        if (!sim || !sim.montant || !sim.dureeMois) {
            return;
        }
        this.simulationReprise = sim;
        this.formData.montantDemande = sim.montant;
        this.formData.dureeDemande = sim.dureeMois;
        this.formData.nombreEcheance = sim.nombreEcheances;
        this.formData.periodeDiffere = sim.differeMois || 0;
        this.formData.periodiciteRemboursement = libellePeriodiciteDemande(sim.periodicite) as typeof this.formData.periodiciteRemboursement;
        this.formData.tauxInteret = Math.round((sim.tauxAnnuel / 12) * 10000) / 10000;
        this.formData.echeance = Math.round(sim.echeanceMax);
        const type = sim.typeCredit != null ? this.typesCredit.find((tc) => tc.tip_CREDITO === sim.typeCredit) : undefined;
        if (type) {
            this.selectedTypeCredit = type;
            this.formData.tipCredito = type.tip_CREDITO;
        }
    }

    /**
     * Anti-doublon : demande vivante de moins de 30 jours pour le N° membre saisi (bloque la
     * soumission, comme le serveur). Une demande plus ancienne restée ouverte est signalée.
     */
    demandeEnCours: DoublonPreSaisie | null = null;
    doublonAncien: DoublonPreSaisie | null = null;

    /**
     * Vérification du membre dans SAF production (26/10/2026). Inconnu ou mal formé bloque la
     * saisie ; SAF indisponible laisse passer avec avertissement, le serveur marque le dossier.
     */
    membreSaf: VerificationMembre | null = null;

    // ======================== PRÉ-SAISIE / RENOUVELLEMENT (V236) ========================

    /** Le dossier de pré-saisie rendu par le serveur à la sortie du champ N° membre (un seul appel). */
    preSaisie: DossierPreSaisie | null = null;
    preSaisieEnCours = false;
    /** Verdict affiché sous l'en-tête ; construit une fois par chargement, jamais dans un binding. */
    bandeau: { severite: 'info' | 'success' | 'warn' | 'error'; titre: string; lignes: string[] } | null = null;
    /** SAF : statut et rang calculés par le serveur et verrouillés ; SAISIE : SAF muet, à renseigner. */
    profilSource: 'SAF' | 'SAISIE' = 'SAISIE';
    profil: ProfilRenouvellement | null = null;
    /** Dernier crédit soldé, rappelé à côté des caractéristiques du nouveau prêt. */
    dernierCredit: CreditSyntheseMembre | null = null;
    /** Demande de référence proposée à la reprise ; vrai une fois reprise. */
    reference: ReferencePreSaisie | null = null;
    referenceReprise = false;
    /** Origine de chaque champ pré-rempli (DOSSIER, SAF, SAISIE), envoyée avec la demande. */
    origine: Record<string, OrigineChamp> = {};
    private verrous = new Set<string>();
    identiteDeverrouillee = false;
    motifDeverrouillage = '';
    showDeverrouillageDialog = false;
    /** Garanties du dossier précédent, proposées une par une (la valeur est à ressaisir). */
    garantiesProposees: GarantiePropose[] = [];
    private garantiesReprises = new Set<number>();

    /** À chaque frappe dans le N° membre : tout ce qui dépendait de l'ancien numéro tombe. */
    reinitialiserPreSaisie(): void {
        this.preSaisie = null;
        this.bandeau = null;
        this.profil = null;
        this.dernierCredit = null;
        this.reference = null;
        this.referenceReprise = false;
        this.origine = {};
        this.verrous = new Set<string>();
        this.identiteDeverrouillee = false;
        this.motifDeverrouillage = '';
        this.garantiesProposees = [];
        this.garantiesReprises = new Set<number>();
        this.demandeEnCours = null;
        this.doublonAncien = null;
        this.membreSaf = null;
        this.profilSource = 'SAISIE';
    }

    /** Sortie du champ N° membre : un seul appel charge le dossier de pré-saisie. */
    verifierDemandeEnCours(): void {
        const numero = (this.formData.numeroMembre || '').trim();
        this.reinitialiserPreSaisie();
        if (!/^\d{11}$/.test(numero)) return;
        this.preSaisieEnCours = true;
        this.creditService
            .getPreSaisie$(numero)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    this.preSaisieEnCours = false;
                    const dossier = (response.data as any)?.dossier as DossierPreSaisie | undefined;
                    if (!dossier || (this.formData.numeroMembre || '').trim() !== numero) return;
                    this.appliquerDossier(dossier);
                },
                error: () => {
                    // Le serveur revérifie tout à la soumission (membre SAF, doublon, statut) : la saisie continue.
                    this.preSaisieEnCours = false;
                    this.messageService.add({
                        severity: 'warn',
                        summary: 'Pré-saisie indisponible',
                        detail: "Le dossier du membre n'a pas pu être lu : saisie sans reprise, le serveur revérifiera à la soumission.",
                        life: 7000
                    });
                }
            });
    }

    // ======================== VOLET « CE QUE SAF SAIT DU MEMBRE » (lot 2) ========================

    voletVisible = false;
    private static readonly AUCUN_VERROU: ReadonlySet<string> = new Set<string>();

    /** Les champs figés, vus du volet : aucun quand l'identité est déverrouillée. Renvoie toujours la même instance. */
    verrousActifs(): ReadonlySet<string> {
        return this.identiteDeverrouillee ? DemandeIndComponent.AUCUN_VERROU : this.verrous;
    }

    /** Un champ repris de la fiche SAF : copié, marqué « origine SAF », modifiable. */
    reprendreDepuisSaf(c: ChampSaf): void {
        if (this.verrouille(c.champ)) {
            this.messageService.add({ severity: 'warn', summary: 'Champ figé', detail: `${c.libelle} est repris du dossier précédent ; déverrouillez l'identité pour le modifier.`, life: 5000 });
            return;
        }
        (this.formData as any)[c.champ] = c.valeur instanceof Date ? new Date(c.valeur) : c.valeur;
        this.origine[c.champ] = 'SAF';
        this.messageService.add({ severity: 'info', summary: 'Repris de SAF', detail: `${c.libelle} : ${c.affichage}`, life: 3000 });
    }

    /** Sociétaire sans dossier digi : identité, pièce, adresse, téléphone et profession proposés d'un coup. */
    preremplirDepuisSaf(liste: ChampSaf[]): void {
        let n = 0;
        for (const c of liste) {
            if (this.verrouille(c.champ)) continue;
            (this.formData as any)[c.champ] = c.valeur instanceof Date ? new Date(c.valeur) : c.valeur;
            this.origine[c.champ] = 'SAF';
            n++;
        }
        this.messageService.add({ severity: 'info', summary: 'Identité pré-remplie depuis SAF', detail: `${n} champ(s) proposé(s) : chacun reste modifiable et porte la marque « origine SAF ». Vérifiez-les avec le client.`, life: 7000 });
    }

    /** Clé secondaire : l'agent n'a que le contrat du crédit précédent (agence SAF + n° de crédit). */
    rechercheParCredit = false;
    creditAgence = '';
    creditNumero: number | null = null;

    chercherParCredit(): void {
        const agence = (this.creditAgence || '').trim();
        const numero = this.creditNumero;
        if (!/^\d{1,5}$/.test(agence) || !numero || numero <= 0) {
            this.messageService.add({ severity: 'warn', summary: 'Recherche par crédit', detail: "Indiquez le code de l'agence SAF (chiffres) et le numéro du crédit.", life: 5000 });
            return;
        }
        this.preSaisieEnCours = true;
        this.creditService
            .getPreSaisieParCredit$(agence, numero)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    this.preSaisieEnCours = false;
                    const data = response.data as any;
                    const dossier = data?.dossier as DossierPreSaisie | undefined;
                    if (!dossier || !data?.numeroMembre) return;
                    this.formData.numeroMembre = data.numeroMembre;
                    this.reinitialiserPreSaisie();
                    this.appliquerDossier(dossier);
                    this.rechercheParCredit = false;
                },
                error: (error) => {
                    this.preSaisieEnCours = false;
                    this.messageService.add({ severity: 'error', summary: 'Crédit introuvable', detail: error?.message || error || `Aucun crédit n° ${numero} dans l'agence SAF ${agence}.`, life: 7000 });
                }
            });
    }

    private appliquerDossier(dossier: DossierPreSaisie): void {
        this.preSaisie = dossier;
        this.membreSaf = dossier.membre ?? null;
        if (this.membreSaf?.etat === 'TROUVE' && !this.formData.dateAdhesion && this.membreSaf.dateAdhesion) {
            this.formData.dateAdhesion = new Date(this.membreSaf.dateAdhesion);
            this.origine['dateAdhesion'] = 'SAF';
        }
        const doublon = dossier.doublon?.etat === 'OK' ? dossier.doublon.donnees : null;
        if (doublon?.enCours) {
            if (doublon.bloquante) this.demandeEnCours = doublon;
            else this.doublonAncien = doublon;
        }
        this.appliquerProfil(dossier);
        this.reference = dossier.reference?.etat === 'OK' ? dossier.reference.donnees : null;
        this.garantiesProposees = this.reference?.garanties ?? [];
        this.construireBandeau(dossier);
        if (this.membreSaf?.etat === 'INCONNU') {
            this.messageService.add({ severity: 'error', summary: 'Membre inconnu dans SAF', detail: this.membreSaf.message, life: 9000 });
        }
    }

    private appliquerProfil(dossier: DossierPreSaisie): void {
        const bloc = dossier.profil;
        if (bloc?.etat === 'OK' && bloc.donnees) {
            this.profil = bloc.donnees;
            this.profilSource = 'SAF';
            this.formData.statutCredit = bloc.donnees.statutCredit;
            this.formData.rangCredit = bloc.donnees.rangCredit;
            this.dernierCredit = bloc.donnees.dernierCreditSolde;
        } else {
            this.profil = null;
            this.profilSource = 'SAISIE';
            this.dernierCredit = null;
        }
    }

    private construireBandeau(d: DossierPreSaisie): void {
        const lignes: string[] = [];
        let severite: 'info' | 'success' | 'warn' | 'error' = 'info';
        let titre: string;
        const m = d.membre;
        if (m?.etat === 'INCONNU' || m?.etat === 'FORME_INVALIDE') {
            this.bandeau = { severite: 'error', titre: 'Numéro de membre refusé', lignes: [m.message] };
            return;
        }
        if (m?.etat === 'TROUVE') {
            titre = `${m.nomClient}${m.agence ? ' — ' + m.agence : ''}${m.dateAdhesion ? ' · membre depuis le ' + dateFr(m.dateAdhesion) : ''}`;
        } else {
            titre = 'Membre non vérifié';
            lignes.push(m?.message || 'SAF ne répond pas');
            severite = 'warn';
        }
        if (this.profil) {
            const p = this.profil;
            lignes.push(p.statutCredit === 'Renouvellement' ? `Renouvelant, rang ${p.rangCredit} — ${p.message}` : `Nouveau client — ${p.message}`);
            if (p.dernierCreditSolde) {
                const c = p.dernierCreditSolde;
                lignes.push(
                    `Dernier crédit soldé : n° ${c.numCredito}, ${montantFr(c.monCredito)} GNF${c.desTipCredito ? ', ' + c.desTipCredito : ''}` +
                        `${c.fecCancelacion ? ', soldé le ' + dateFr(c.fecCancelacion) : ''}${c.retardMaxJours ? ', retard maximal ' + c.retardMaxJours + ' j' : ', sans retard'}`
                );
            }
            if (p.creditEnCours) {
                severite = 'warn';
                const c = p.creditEnCours;
                lignes.push(
                    `Crédit SAF en cours : n° ${c.numCredito}, solde ${montantFr(c.monSaldo)} GNF, ${(c.situation || '').toLowerCase()}` +
                        `${p.creditEnCoursConfirmeProduction ? ' (confirmé en production)' : ' (copie de la veille)'} — la saisie reste possible, le dossier sera marqué`
                );
            }
            const score = d.credits?.donnees?.evaluationRisque;
            if (score && !score.nouveauMembre && score.classe) {
                lignes.push(`Score de confiance ${score.classe}${score.classeLibelle ? ' — ' + score.classeLibelle : ''}`);
            }
            if (d.credits?.dateDonnee) lignes.push(`Crédits lus dans la copie SAF du ${dateFr(d.credits.dateDonnee)}`);
        } else {
            severite = 'warn';
            lignes.push(d.profil?.message || 'Statut et rang non calculés : SAF indisponible, à renseigner');
        }
        if (this.reference) {
            const r = this.reference;
            lignes.push(
                r.validee
                    ? `Dossier précédent n° ${r.demande.demandeIndividuelId} du ${dateFr(r.demande.createdAt)} (validé)${r.figeable ? '' : ', de plus de 24 mois : rien ne sera figé'}`
                    : `Dernière demande n° ${r.demande.demandeIndividuelId} du ${dateFr(r.demande.createdAt)} (non validée : reprise seulement proposée, rien ne sera figé)`
            );
        } else if (d.reference?.etat === 'ABSENT') {
            lignes.push('Aucun dossier digi antérieur : saisie complète');
        }
        if (this.demandeEnCours) {
            severite = 'error';
            lignes.push(
                `Demande déjà en cours (n° ${this.demandeEnCours.demandeIndividuelId}, état ${this.demandeEnCours.validationState}, saisie il y a ${this.demandeEnCours.ageJours} jour(s)) — nouvelle saisie refusée ; si c'est un doublon, le DA peut l'annuler`
            );
        } else if (this.doublonAncien) {
            if (severite === 'info') severite = 'warn';
            lignes.push(
                `Ancienne demande restée ouverte (n° ${this.doublonAncien.demandeIndividuelId}, état ${this.doublonAncien.validationState}, il y a ${this.doublonAncien.ageJours} jours) — la saisie passera ; à finaliser ou annuler par le DA`
            );
        }
        if (severite === 'info' && this.profil?.statutCredit === 'Renouvellement') severite = 'success';
        this.bandeau = { severite, titre, lignes };
    }

    /**
     * Reprend du dossier précédent les champs stables. Identité et nature figées quand la
     * référence est validée et récente ; sinon tout est proposé et reste modifiable.
     * Le crédit demandé, la proposition et le circuit ne sont jamais repris.
     */
    reprendreReference(): void {
        const ref = this.reference;
        if (!ref || this.referenceReprise) return;
        const d: any = ref.demande;
        // Nature d'abord : son changement remet à zéro des champs remplis ensuite.
        if (d.natureClient && d.natureClient !== this.formData.natureClient) {
            this.onNatureClientChange({ value: d.natureClient });
        }
        const anneesEcoulees = d.createdAt ? Math.max(0, Math.floor((Date.now() - new Date(d.createdAt).getTime()) / (365.25 * 24 * 3600 * 1000))) : 0;
        const copier = (champ: string, valeur: any) => {
            if (valeur === null || valeur === undefined || valeur === '') return;
            (this.formData as any)[champ] = valeur;
            this.origine[champ] = 'DOSSIER';
        };
        for (const champ of CHAMPS_IDENTITE_FIGES) {
            if (champ === 'dateNaissance') {
                if (d.dateNaissance) copier(champ, new Date(d.dateNaissance));
            } else if (champ === 'natureClient') {
                if (d.natureClient) this.origine[champ] = 'DOSSIER';
            } else {
                copier(champ, d[champ]);
            }
        }
        for (const champ of CHAMPS_REPRIS_MODIFIABLES) {
            if (champ === 'nombreAnneeHabitation' || champ === 'nombreAnneeActivite') {
                // L'ancienneté a continué de courir depuis le dossier précédent.
                if (d[champ] !== null && d[champ] !== undefined) copier(champ, Number(d[champ]) + anneesEcoulees);
            } else {
                copier(champ, d[champ]);
            }
        }
        this.reprendreActivite(d);
        this.verrous = new Set<string>(ref.figeable ? [...CHAMPS_IDENTITE_FIGES] : []);
        this.identiteDeverrouillee = false;
        this.referenceReprise = true;
        this.messageService.add({
            severity: 'info',
            summary: ref.figeable ? 'Dossier repris, identité figée' : 'Dossier repris',
            detail: ref.figeable
                ? "Identité et nature verrouillées (« Corriger l'identité » pour les modifier avec motif). Adresse, activité et contact sont pré-remplis : vérifiez-les. Le crédit demandé est à saisir."
                : 'Champs proposés depuis une demande non validée ou ancienne : tout reste modifiable, vérifiez chaque valeur.',
            life: 8000
        });
    }

    /** La cascade activité → sous-activité → filière se rejoue depuis les codes enregistrés. */
    private reprendreActivite(d: any): void {
        const code = Number(d.typeActivite);
        if (!code || this.isParticulier() || this.isFonctionnaire()) return;
        this.onActiviteChange({ value: code });
        const sous = Number(d.sousActivite);
        if (sous) {
            this.onSousActiviteChange({ value: sous });
            const filiere = Number(d.sousSousActivite);
            if (filiere) this.onSousSousActiviteChange({ value: filiere });
        }
        this.origine['typeActivite'] = 'DOSSIER';
    }

    verrouille(champ: string): boolean {
        return this.verrous.has(champ) && !this.identiteDeverrouillee;
    }

    /** Classe CSS d'un champ : cadenas, ou pastille d'origine tant que l'agent ne l'a pas touché. */
    classeChamp(champ: string): string {
        if (this.verrouille(champ)) return 'champ-verrouille';
        const o = this.origine[champ];
        return o === 'DOSSIER' ? 'prefill-dossier' : o === 'SAF' ? 'prefill-saf' : '';
    }

    toucher(champ: string): void {
        if (this.origine[champ] && this.origine[champ] !== 'SAISIE') this.origine[champ] = 'SAISIE';
    }

    get identiteFigee(): boolean {
        return this.verrous.size > 0 && !this.identiteDeverrouillee;
    }

    demanderDeverrouillage(): void {
        this.motifDeverrouillage = '';
        this.showDeverrouillageDialog = true;
    }

    confirmerDeverrouillage(): void {
        if ((this.motifDeverrouillage || '').trim().length < 20) return;
        this.identiteDeverrouillee = true;
        this.showDeverrouillageDialog = false;
        this.messageService.add({ severity: 'warn', summary: 'Identité déverrouillée', detail: "Le motif sera enregistré avec la demande et visible par le Directeur d'Agence.", life: 6000 });
    }

    /** Une garantie du dossier précédent : type et description proposés, valeur à ressaisir. */
    reprendreGarantie(g: GarantiePropose, index: number): void {
        this.garantiesReprises.add(index);
        this.state.update((state) => ({
            ...state,
            showGarantieDialog: true,
            currentGarantie: {
                typeGarantie: this.convertTypeGarantie(g.typeGarantie || 'Autre Garantie') as GarantiePropose['typeGarantie'],
                descriptionGarantie: g.descriptionGarantie || '',
                valeurGarantie: 0
            },
            editingGarantieIndex: undefined
        }));
    }

    garantieReprise(index: number): boolean {
        return this.garantiesReprises.has(index);
    }

    /**
     * Empeche la saisie de tout caractere non numerique dans le N° Membre.
     * Le N° Membre doit etre un entier de 11 chiffres.
     */
    onlyDigits(event: KeyboardEvent): void {
        // Autoriser les touches de controle (backspace, tab, fleches, etc.)
        if (event.ctrlKey || event.metaKey || event.key.length > 1) {
            return;
        }
        if (!/^\d$/.test(event.key)) {
            event.preventDefault();
        }
    }

    // ======================== GESTION NATURE CLIENT ========================

    onNatureClientChange(event: any): void {
        const natureClient = event.value;

        if (natureClient !== 'Demande de Credit Pour PME/PMI') {
            this.formData.nomPersonneMorale = '';
            this.formData.sigle = '';
            this.formData.titreDirecteur = '';
        }

        // Reset champs Particulier si on quitte Particulier
        if (natureClient !== 'Demande credit Pour Particulier') {
            this.formData.profession = '';
            this.formData.secteurActivite = '';
        }

        // Reset champs activite cascade si on passe a Particulier ou Fonctionnaire
        if (natureClient === 'Demande credit Pour Particulier' || natureClient === 'Demande de credit Pour Fonctionnaire') {
            this.formData.natureActivite = '';
            this.formData.categorie = '';
            this.resetActiviteSelections();
        }

        // Fonctionnaire : periodicite obligatoirement mensuelle ; sinon reset de l'extension
        if (natureClient === 'Demande de credit Pour Fonctionnaire') {
            this.formData.periodiciteRemboursement = 'Mensuelle';
        } else {
            this.fonctionnaire = this.getInitialFonctionnaire();
        }

        this.formData.natureClient = natureClient;
    }

    isPME(): boolean {
        return this.formData.natureClient === 'Demande de Credit Pour PME/PMI';
    }

    isParticulier(): boolean {
        return this.formData.natureClient === 'Demande credit Pour Particulier';
    }

    isFonctionnaire(): boolean {
        return this.formData.natureClient === NATURE_CREDIT_FONCTIONNAIRE;
    }

    /** Quotité cessible = salaire net x 35 % : plafond de l'échéance mensuelle. */
    quotiteCessible(): number {
        return quotiteCessibleFonctionnaire(this.fonctionnaire.salaireNetMensuel);
    }

    /** Vrai si l'échéance saisie dépasse la quotité cessible (blocage de soumission). */
    echeanceDepasseQuotite(): boolean {
        return this.isFonctionnaire() && (this.formData.echeance || 0) > this.quotiteCessible();
    }

    private getInitialFonctionnaire(): DemandeFonctionnaire {
        return demandeFonctionnaireVide();
    }

    // ======================== INITIALISATION ========================

    private initializeOptions(): void {
        // Types de crédit
        this.typeCreditOptions = this.typesCredit.map((tc) => ({
            label: tc.des_TIP_CREDITO,
            value: tc.tip_CREDITO,
            data: tc
        }));

        // Activités - value est le code (number)
        this.activiteOptions = this.activites.map((a) => ({
            label: a.libelle,
            value: a.code,
            data: a
        }));

        console.log('Options initialisées:', {
            activites: this.activiteOptions,
            typesCredit: this.typeCreditOptions.length
        });
    }

    private loadInitialData(): void {
        this.state.update((state) => ({ ...state, loading: true }));

        this.creditService
            .startNewDemandeInd$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    if (response.data) {
                        const delegations = response.data.delegations || [];
                        const agences = response.data.agences || [];
                        const pointVentes = response.data.pointVentes || [];

                        console.log('Données chargées:', { delegations: delegations.length, agences: agences.length, pointVentes: pointVentes.length });

                        this.state.update((state) => ({
                            ...state,
                            loading: false,
                            allDelegations: delegations,
                            allAgences: agences,
                            allPointsVente: pointVentes,
                            typeCreditos: response.data.typeCreditos || []
                        }));
                    }
                },
                error: (error) => {
                    console.error('Error loading initial data:', error);
                    this.messageService.add({
                        severity: 'error',
                        summary: 'Erreur',
                        detail: 'Impossible de charger les données initiales',
                        life: 3000
                    });
                    this.state.update((state) => ({ ...state, loading: false }));
                }
            });
    }

    // ======================== CASCADE: DÉLÉGATION → AGENCE → POINT DE SERVICE ========================

    onDelegationChange(event: any): void {
        const delegation = event.value;
        console.log('=== Délégation sélectionnée ===', delegation);

        // Reset agence et point de vente
        this.formData.agence = undefined;
        this.formData.pos = undefined;
        this.selectedAgence = null;

        if (!delegation || !delegation.id) {
            this.state.update((state) => ({ ...state, filteredAgences: [], filteredPointsVente: [] }));
            return;
        }

        const allAgences = this.state().allAgences || [];
        const filteredAgences = allAgences.filter((agence: any) => {
            const agenceDelegationId = agence.delegation_id || agence.delegationId || agence.delegation?.id || agence.idDelegation;
            return agenceDelegationId === delegation.id;
        });

        console.log('Agences filtrées:', filteredAgences.length);
        this.state.update((state) => ({ ...state, filteredAgences, filteredPointsVente: [] }));
    }

    onAgenceChange(event: any): void {
        const agence = event.value;
        console.log('=== Agence sélectionnée ===', agence);

        this.formData.pos = undefined;

        if (!agence || !agence.id) {
            this.selectedAgence = null;
            this.state.update((state) => ({ ...state, filteredPointsVente: [] }));
            return;
        }

        this.selectedAgence = agence;
        const allPointsVente = this.state().allPointsVente || [];
        const filteredPointsVente = allPointsVente.filter((pv: any) => {
            const pvAgenceId = pv.agence_id || pv.agenceId || pv.agence?.id || pv.idAgence;
            return pvAgenceId === agence.id;
        });

        console.log('Points de vente filtrés:', filteredPointsVente.length);
        this.state.update((state) => ({ ...state, filteredPointsVente }));
    }

    // ======================== CASCADE: ACTIVITÉ → SOUS-ACTIVITÉ → FILIÈRE ========================

    /**
     * Gère le changement d'activité - charge les sous-activités correspondantes
     */
    onActiviteChange(event: any): void {
        const codeActivite = event.value as number;
        console.log('=== Activité sélectionnée ===', 'code:', codeActivite, 'type:', typeof codeActivite);

        // Reset sous-activité et filière
        this.formData.selectedSousActivite = undefined;
        this.formData.selectedSousSousActivite = undefined;
        this.formData.sousActivite = '';
        this.formData.sousSousActivite = '';
        this.selectedSousActivite = null;
        this.selectedSousSousActivite = null;
        this.sousActiviteOptions = [];
        this.sousSousActiviteOptions = [];
        this.sousActivites = [];
        this.sousSousActivites = [];

        if (!codeActivite) {
            this.selectedActivite = null;
            this.formData.selectedTypeActivite = undefined;
            this.formData.typeActivite = '';
            return;
        }

        // Stocker le code
        this.formData.selectedTypeActivite = codeActivite;
        this.formData.typeActivite = codeActivite.toString();

        // Trouver l'activité par son code
        this.selectedActivite = CreditActiviteData.getActiviteByCode(codeActivite) || null;
        console.log('Activité trouvée:', this.selectedActivite);

        if (this.selectedActivite) {
            // Charger les sous-activités
            this.sousActivites = CreditActiviteData.getSousActivitesByActivite(codeActivite);
            console.log('Sous-activités trouvées:', this.sousActivites);

            this.sousActiviteOptions = this.sousActivites.map((sa) => ({
                label: sa.libelle,
                value: sa.code,
                data: sa
            }));
            console.log('Options sous-activités:', this.sousActiviteOptions);
        }
    }

    /**
     * Gère le changement de sous-activité - charge les filières
     */
    onSousActiviteChange(event: any): void {
        const codeSousActivite = event.value as number;
        console.log('=== Sous-activité sélectionnée ===', 'code:', codeSousActivite);

        // Reset filière
        this.formData.selectedSousSousActivite = undefined;
        this.formData.sousSousActivite = '';
        this.selectedSousSousActivite = null;
        this.sousSousActiviteOptions = [];
        this.sousSousActivites = [];

        if (!codeSousActivite || !this.selectedActivite) {
            this.selectedSousActivite = null;
            this.formData.selectedSousActivite = undefined;
            this.formData.sousActivite = '';
            return;
        }

        // Stocker le code
        this.formData.selectedSousActivite = codeSousActivite;
        this.formData.sousActivite = codeSousActivite.toString();

        // Trouver la sous-activité
        this.selectedSousActivite = this.sousActivites.find((sa) => sa.code === codeSousActivite) || null;
        console.log('Sous-activité trouvée:', this.selectedSousActivite);

        if (this.selectedSousActivite && this.selectedActivite) {
            // Charger les filières (sous-sous-activités)
            this.sousSousActivites = CreditActiviteData.getSousSousActivites(this.selectedActivite.code, codeSousActivite);
            console.log('Filières trouvées:', this.sousSousActivites);

            this.sousSousActiviteOptions = this.sousSousActivites.map((ssa) => ({
                label: ssa.libelle,
                value: ssa.code,
                data: ssa
            }));
            console.log('Options filières:', this.sousSousActiviteOptions);
        }
    }

    /**
     * Gère le changement de filière
     */
    onSousSousActiviteChange(event: any): void {
        const codeSousSousActivite = event.value as number;
        console.log('=== Filière sélectionnée ===', 'code:', codeSousSousActivite);

        if (!codeSousSousActivite) {
            this.selectedSousSousActivite = null;
            this.formData.selectedSousSousActivite = undefined;
            this.formData.sousSousActivite = '';
            return;
        }

        this.formData.selectedSousSousActivite = codeSousSousActivite;
        this.formData.sousSousActivite = codeSousSousActivite.toString();
        this.selectedSousSousActivite = this.sousSousActivites.find((ssa) => ssa.code === codeSousSousActivite) || null;
    }

    // ======================== TYPE DE CRÉDIT ========================

    onTypeCreditChange(event: any): void {
        const tipCredito = event.value;

        if (!tipCredito) {
            this.selectedTypeCredit = null;
            this.formData.tipCredito = undefined;
            return;
        }

        this.selectedTypeCredit = this.typesCredit.find((tc) => tc.tip_CREDITO === tipCredito) || null;
        this.formData.tipCredito = tipCredito;
    }

    // ======================== GESTION DES GARANTIES ========================

    createEmptyGarantie(): GarantiePropose {
        return {
            typeGarantie: 'Caution Solidaire',
            descriptionGarantie: '',
            valeurGarantie: 0
        };
    }

    showAddGarantieDialog(): void {
        this.state.update((state) => ({
            ...state,
            showGarantieDialog: true,
            currentGarantie: this.createEmptyGarantie(),
            editingGarantieIndex: undefined
        }));
    }

    editGarantie(garantie: GarantiePropose, index: number): void {
        this.state.update((state) => ({
            ...state,
            showGarantieDialog: true,
            currentGarantie: { ...garantie },
            editingGarantieIndex: index
        }));
    }

    saveGarantie(): void {
        const currentState = this.state();
        const garantie = currentState.currentGarantie;

        if (!garantie.typeGarantie || !garantie.descriptionGarantie || garantie.valeurGarantie <= 0) {
            this.messageService.add({
                severity: 'error',
                summary: 'Erreur',
                detail: 'Veuillez remplir tous les champs de la garantie',
                life: 3000
            });
            return;
        }

        // Garantie Financiere et Autre Garantie => 100% retenu, sinon 75%
        const garantiesPleineValeur = ['Garantie Financiere', 'Autre Garantie'];
        garantie.valeurEmprunte = garantiesPleineValeur.includes(garantie.typeGarantie) ? garantie.valeurGarantie : garantie.valeurGarantie * 0.75;
        const garanties = [...currentState.garanties];

        if (currentState.editingGarantieIndex !== undefined) {
            garanties[currentState.editingGarantieIndex] = garantie;
        } else {
            garanties.push(garantie);
        }

        this.state.update((state) => ({
            ...state,
            garanties,
            showGarantieDialog: false,
            currentGarantie: this.createEmptyGarantie(),
            editingGarantieIndex: undefined
        }));
    }

    deleteGarantie(index: number): void {
        const garanties = this.state().garanties.filter((_, i) => i !== index);
        this.state.update((state) => ({ ...state, garanties }));
    }

    cancelGarantie(): void {
        this.state.update((state) => ({
            ...state,
            showGarantieDialog: false,
            currentGarantie: this.createEmptyGarantie(),
            editingGarantieIndex: undefined
        }));
    }

    calculateTotalGaranties(): number {
        return this.state().garanties.reduce((sum, g) => sum + (g.valeurGarantie || 0), 0);
    }

    calculateTotalEmpruntable(): number {
        return this.state().garanties.reduce((sum, g) => sum + (g.valeurEmprunte || 0), 0);
    }

    getGarantiesByType(...types: string[]): GarantiePropose[] {
        return this.state().garanties.filter((g) => types.includes(g.typeGarantie!));
    }

    deleteGarantieByRef(garantie: GarantiePropose): void {
        const index = this.state().garanties.indexOf(garantie);
        if (index > -1) {
            this.state.update((state) => ({
                ...state,
                garanties: state.garanties.filter((_, i) => i !== index)
            }));
            this.messageService.add({ severity: 'success', summary: 'Succès', detail: 'Garantie supprimée', life: 2000 });
        }
    }

    // ======================== SOUMISSION DU FORMULAIRE ========================

    createDemande(form: NgForm): void {
        if (form.invalid) {
            Object.keys(form.controls).forEach((key) => form.controls[key].markAsTouched());
            this.messageService.add({
                severity: 'error',
                summary: 'Erreur',
                detail: 'Veuillez remplir correctement tous les champs obligatoires',
                life: 5000
            });
            return;
        }

        // Membre inconnu de SAF ou numéro mal formé : le serveur refusera aussi, on évite une saisie perdue
        if (verificationBloquante(this.membreSaf)) {
            this.messageService.add({
                severity: 'error',
                summary: 'Numéro de membre refusé',
                detail: this.membreSaf!.message,
                life: 9000
            });
            return;
        }

        // Anti-doublon : le backend refusera de toute façon, mais on évite une saisie perdue
        if (this.demandeEnCours) {
            this.messageService.add({
                severity: 'error',
                summary: 'Demande déjà en cours',
                detail: `Le membre ${this.formData.numeroMembre} a déjà une demande en cours (n° ${this.demandeEnCours.demandeIndividuelId}, état ${this.demandeEnCours.validationState}). Faites-la aboutir ou rejeter avant d'en créer une nouvelle.`,
                life: 9000
            });
            return;
        }

        if (this.isPME() && (!this.formData.nomPersonneMorale || this.formData.nomPersonneMorale.trim() === '')) {
            this.messageService.add({
                severity: 'error',
                summary: 'Erreur',
                detail: "Le nom de l'entreprise est obligatoire pour une demande PME/PMI",
                life: 5000
            });
            return;
        }

        if (this.isFonctionnaire()) {
            const f = this.fonctionnaire;
            if (!f.serviceEmployeur?.trim() || !f.departementMinistere?.trim() || !f.typeContrat || !f.salaireNetMensuel || f.salaireNetMensuel <= 0) {
                this.messageService.add({
                    severity: 'error',
                    summary: 'Erreur',
                    detail: 'Service, département/ministère, type de contrat et salaire net sont obligatoires pour un crédit fonctionnaire',
                    life: 5000
                });
                return;
            }
            if (!f.domiciliationSalaire) {
                this.messageService.add({
                    severity: 'error',
                    summary: 'Erreur',
                    detail: 'La domiciliation du salaire au CRG est obligatoire pour un crédit fonctionnaire',
                    life: 5000
                });
                return;
            }
            if (!this.formData.echeance || this.formData.echeance <= 0) {
                this.messageService.add({
                    severity: 'error',
                    summary: 'Erreur',
                    detail: "L'échéance mensuelle est obligatoire pour un crédit fonctionnaire",
                    life: 5000
                });
                return;
            }
            if (this.echeanceDepasseQuotite()) {
                this.messageService.add({
                    severity: 'error',
                    summary: 'Quotité dépassée',
                    detail: `L'échéance (${this.formData.echeance.toLocaleString('fr-FR')} GNF) dépasse la quotité cessible : 35 % du salaire net = ${this.quotiteCessible().toLocaleString('fr-FR')} GNF`,
                    life: 7000
                });
                return;
            }
        }

        // Crédit fonctionnaire : pas de garanties classiques (la garantie est la domiciliation du salaire)
        if (!this.isFonctionnaire() && this.state().garanties.length === 0) {
            this.messageService.add({
                severity: 'warn',
                summary: 'Attention',
                detail: 'Veuillez ajouter au moins une garantie',
                life: 5000
            });
            return;
        }

        this.state.update((state) => ({ ...state, submitting: true }));

        const delegationValue = this.formData.delegation as any;
        const agenceValue = this.formData.agence as any;
        const posValue = this.formData.pos as any;

        const demandeData: DemandeIndividuel = {
            ...this.formData,
            ...form.value,
            delegation: delegationValue?.id || delegationValue,
            agence: agenceValue?.id || agenceValue,
            pos: posValue?.id || posValue,
            natureClient: this.formData.natureClient || 'Demande credit Pour Particulier',
            nomPersonneMorale: this.isPME() ? this.formData.nomPersonneMorale : '',
            sigle: this.isPME() ? this.formData.sigle : '',
            // Extension fonctionnaire : envoyée uniquement pour la nature Fonctionnaire.
            // Champs non affichés sur le formulaire allégé : échéances mensuelles = durée,
            // type de crédit 7 (CREDIT FONCTIONNAIRES EPARGNANTS), détail objet = objet du prêt.
            demandeFonctionnaire: this.isFonctionnaire() ? { ...this.fonctionnaire } : undefined,
            periodiciteRemboursement: this.isFonctionnaire() ? 'Mensuelle' : this.formData.periodiciteRemboursement!,
            nombreEcheance: this.isFonctionnaire() ? this.formData.dureeDemande || 1 : this.formData.nombreEcheance!,
            detailObjectCredit: this.formData.detailObjectCredit!,
            sernom: this.formData.sernom || '',
            // Champs activite: vides pour Particulier
            categorie: this.isParticulier() ? '' : this.formData.categorie || '',
            natureActivite: this.isParticulier() ? '' : this.formData.natureActivite || '',
            typeActivite: this.isParticulier() ? '' : this.formData.typeActivite || '',
            sousActivite: this.isParticulier() ? '' : this.formData.sousActivite || '',
            sousSousActivite: this.isParticulier() ? '' : this.formData.sousSousActivite || '',
            // Champs Particulier: vides pour PME/Professionnels
            profession: this.isParticulier() ? this.formData.profession || '' : '',
            secteurActivite: this.isParticulier() ? this.formData.secteurActivite || '' : '',
            nomPere: this.formData.nomPere || '',
            nomMere: this.formData.nomMere || '',
            nomConjoint: this.formData.nomConjoint || '',
            prefecture: this.formData.prefecture || '',
            sousPrefecture: this.formData.sousPrefecture || '',
            email: this.formData.email || '',
            // Fonctionnaire : type 7 (CREDIT FONCTIONNAIRES EPARGNANTS) imposé, même si un
            // autre type avait été choisi avant une bascule de nature (le champ est masqué)
            tipCredito: this.isFonctionnaire() ? 7 : this.formData.tipCredito,
            descriptionActivite: this.formData.descriptionActivite || '',
            // Fonctionnaire : aucune garantie classique — on écarte celles saisies avant une bascule de nature
            garanties: this.isFonctionnaire()
                ? []
                : this.state().garanties.map((g) => ({
                      ...g,
                      typeGarantie: this.convertTypeGarantie(g.typeGarantie!)
                  })),
            // Pré-saisie (V236) : origine des champs, dossier repris, motif de déverrouillage.
            // Statut et rang sont recalculés par le serveur depuis SAF ; la valeur saisie ne
            // compte que si SAF ne répond pas.
            demandeOrigineId: this.referenceReprise && this.reference ? this.reference.demande.demandeIndividuelId : null,
            originePrefill: Object.keys(this.origine).length ? { ...this.origine } : null,
            identiteDeverrouilleeMotif: this.identiteDeverrouillee ? this.motifDeverrouillage.trim() : null,
            statutCreditSource: this.profilSource,
            statutDemande: 'EN_ATTENTE',
            validationState: this.isAccueilMode ? 'EN_ATTENTE_DA' : 'NOUVEAU',
            currentActivite: this.getActiviteLibelle(),
            codUsuarios: ''
        } as DemandeIndividuel;

        console.log('Données de la demande:', demandeData);

        this.creditService
            .addDemandeIndWithGaranties$(demandeData)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    console.log('Réponse:', response);
                    const demandeId = response.data?.demandeId;
                    if (this.isAccueilMode && demandeId) {
                        this.creditService
                            .marquerReception$(+demandeId)
                            .pipe(takeUntilDestroyed(this.destroyRef))
                            .subscribe();
                    }
                    this.messageService.add({
                        severity: 'success',
                        summary: 'Succès',
                        detail: this.isAccueilMode
                            ? `Demande réceptionnée et transmise au Directeur d'Agence pour affectation. ID: ${demandeId || 'N/A'}`
                            : `Demande créée avec succès. ID: ${demandeId || 'N/A'}`,
                        life: 5000
                    });
                    this.state.update((state) => ({ ...state, submitting: false, garanties: [], filteredAgences: [], filteredPointsVente: [] }));
                    form.resetForm();
                    this.resetForm();
                    const target = this.isAccueilMode ? ['/dashboards/accueil/mes-receptions'] : ['/'];
                    setTimeout(() => this.router.navigate(target), 1500);
                },
                error: (error) => {
                    console.error('Erreur:', error);
                    this.messageService.add({
                        severity: 'error',
                        summary: 'Erreur',
                        detail: error.message || error || 'Échec de la soumission',
                        life: 7000
                    });
                    this.state.update((state) => ({ ...state, submitting: false }));
                }
            });
    }

    // ======================== MÉTHODES UTILITAIRES ========================

    private convertTypeGarantie(type: string): string {
        const conversions: { [key: string]: string } = {
            'Dépôt à terme': 'Garantie Financiere',
            'Depot a terme': 'Garantie Financiere',
            'Sûretés Réelles': 'Garantie Materielle',
            'Surete Reelles': 'Garantie Materielle'
        };
        return conversions[type] || type;
    }

    private getDescriptionActiviteComplete(): string {
        let description = '';
        if (this.selectedActivite) description = this.selectedActivite.libelle;
        if (this.selectedSousActivite) description += ' - ' + this.selectedSousActivite.libelle;
        if (this.selectedSousSousActivite) description += ' - ' + this.selectedSousSousActivite.libelle;
        return description;
    }

    private getActiviteLibelle(): string {
        return this.selectedActivite ? this.selectedActivite.libelle : '';
    }

    resetActiviteSelections(): void {
        this.selectedActivite = null;
        this.selectedSousActivite = null;
        this.selectedSousSousActivite = null;
        this.sousActivites = [];
        this.sousSousActivites = [];
        this.sousActiviteOptions = [];
        this.sousSousActiviteOptions = [];
        this.formData.typeActivite = '';
        this.formData.sousActivite = '';
        this.formData.sousSousActivite = '';
        this.formData.selectedTypeActivite = undefined;
        this.formData.selectedSousActivite = undefined;
        this.formData.selectedSousSousActivite = undefined;
    }

    private resetForm(): void {
        this.formData = this.getInitialFormData();
        // La simulation reprise ne vaut que pour une demande : la suivante repart d'un formulaire vide
        this.simulationReprise = null;
        this.fonctionnaire = this.getInitialFonctionnaire();
        this.resetActiviteSelections();
        this.selectedAgence = null;
        this.reinitialiserPreSaisie();
    }

    private getInitialFormData(): Partial<DemandeIndividuel> & {
        email?: string;
        dateAdhesion?: Date | null;
        sigle?: string;
        titreDirecteur?: string;
        selectedTypeActivite?: number;
        selectedSousActivite?: number;
        selectedSousSousActivite?: number;
    } {
        return {
            nom: '',
            prenom: '',
            sernom: '',
            telephone: '',
            numeroMembre: '',
            typePiece: "Carte nationale d'identite",
            numId: '',
            dateNaissance: undefined,
            lieuxNaissance: '',
            genre: 'Masculin',
            situationMatrimoniale: 'Celebataire',
            nombrePersonneEnCharge: 0,
            nombrePersonneScolarise: 0,
            nomPere: '',
            nomMere: '',
            nomConjoint: '',
            addresseDomicileContact: '',
            typePropriete: '',
            nombreAnneeHabitation: 0,
            natureClient: 'Demande credit Pour Particulier',
            nomPersonneMorale: '',
            sigle: '',
            titreDirecteur: '',
            categorie: '',
            delegation: undefined,
            agence: undefined,
            pos: undefined,
            prefecture: '',
            sousPrefecture: '',
            typeActivite: '',
            sousActivite: '',
            sousSousActivite: '',
            selectedTypeActivite: undefined,
            selectedSousActivite: undefined,
            selectedSousSousActivite: undefined,
            descriptionActivite: '',
            nombreAnneeActivite: 0,
            adresseLieuActivite: '',
            autreActivite: '',
            lieuActivite: '',
            natureActivite: '',
            currentActivite: '',
            profession: '',
            secteurActivite: '',
            montantDemande: 0,
            dureeDemande: 12,
            periodiciteRemboursement: 'Mensuelle',
            tauxInteret: 3,
            periodeDiffere: 0,
            nombreEcheance: 12,
            echeance: 0,
            objectCredit: 'Fond de roulement',
            detailObjectCredit: '',
            statutCredit: 'Nouveau',
            rangCredit: 1,
            tipCredito: undefined,
            statutDemande: 'EN_ATTENTE',
            validationState: 'SELECTION',
            email: '',
            dateAdhesion: null
        };
    }
}
