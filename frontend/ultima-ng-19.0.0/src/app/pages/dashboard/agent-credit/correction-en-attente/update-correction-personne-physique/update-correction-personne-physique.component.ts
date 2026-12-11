import { Component, OnInit, inject, signal, computed, DestroyRef } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { CommonModule } from '@angular/common';
import { FormsModule } from '@angular/forms';
import { UserService } from '@/service/user.service';
import { ConfirmationService, MessageService } from 'primeng/api';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';

// PrimeNG Imports
import { CardModule } from 'primeng/card';
import { ButtonModule } from 'primeng/button';
import { ProgressSpinnerModule } from 'primeng/progressspinner';
import { ToastModule } from 'primeng/toast';
import { DividerModule } from 'primeng/divider';
import { TabViewModule } from 'primeng/tabview';
import { TagModule } from 'primeng/tag';
import { PanelModule } from 'primeng/panel';
import { MessagesModule } from 'primeng/messages';

import { TooltipModule } from 'primeng/tooltip';
import { ReferenceData } from '@/interface/reference-data.interface';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { Textarea, TextareaModule } from 'primeng/textarea';
import { SelectModule } from 'primeng/select';
import { InputNumberModule } from 'primeng/inputnumber';

interface StateType {
    codCliente: string;
    correctionAvant: any | null; // Data from SAF SQL Server
    correctionApres: any | null; // Data from PostgreSQL
    loadingAvant: boolean;
    loadingApres: boolean;
    errorAvant: string | null;
    errorApres: string | null;
    activeTab: number;
    comparisons: ComparisonItem[];
    showRejectionDialog: boolean;
    rejectionMotif: string;
    submittingRejection: boolean;
}

interface ComparisonItem {
    field: string;
    label: string;
    avant: any;
    apres: any;
    isDifferent: boolean;
}

/** V238 : un champ retouche par le valideur avant validation. */
export interface ChampRetouche {
    champ: string;
    libelle: string;
    valeurAgent: string;
    valeurValideur: string;
}

export interface Message {
    severity?: string;
    summary?: string;
    detail?: string;
}

@Component({
    selector: 'app-update-correction-personne-physique',
    standalone: true,
    imports: [
        CommonModule,
        FormsModule,
        CardModule,
        ButtonModule,
        ProgressSpinnerModule,
        ToastModule,
        DividerModule,
        TabViewModule,
        TagModule,
        PanelModule,
        MessagesModule,
        TooltipModule,
        ConfirmDialogModule,
        DialogModule,
        InputTextModule,
        TextareaModule,
        SelectModule,
        InputNumberModule
    ],
    templateUrl: './update-correction-personne-physique.component.html',
    styleUrl: './update-correction-personne-physique.component.scss',
    providers: [MessageService, ConfirmationService]
})
export class UpdateCorrectionPersonnePhysiqueComponent implements OnInit {
    private route = inject(ActivatedRoute);
    private router = inject(Router);
    private userService = inject(UserService);
    private messageService = inject(MessageService);
    private confirmationService = inject(ConfirmationService);
    private destroyRef = inject(DestroyRef);

    state = signal<StateType>({
        codCliente: '',
        correctionAvant: null,
        correctionApres: null,
        loadingAvant: false,
        loadingApres: false,
        errorAvant: null,
        errorApres: null,
        activeTab: 0,
        comparisons: [],
        showRejectionDialog: false,
        rejectionMotif: '',
        submittingRejection: false
    });

    // Computed properties
    isLoading = computed(() => this.state().loadingAvant || this.state().loadingApres);
    hasData = computed(() => this.state().correctionAvant || this.state().correctionApres);
    hasBothData = computed(() => this.state().correctionAvant && this.state().correctionApres);
    differenceCount = computed(() => this.state().comparisons.filter((c) => c.isDifferent).length);

    // New computed properties for rejection status
    isRejected = computed(() => this.state().correctionApres?.correctionStatut === 'REJETE');
    isValidated = computed(() => this.state().correctionApres?.correctionStatut === 'VALIDE');
    canPerformActions = computed(() => {
        const status = this.state().correctionApres?.correctionStatut;
        return status !== 'REJETE' && status !== 'VALIDE';
    });

    messages: Message[] = [];

    ngOnInit(): void {
        // Get codCliente from route params
        this.route.params.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => {
            const codCliente = params['codCliente'];
            if (codCliente) {
                this.state.update((s) => ({ ...s, codCliente }));
                this.loadData(codCliente);
            } else {
                this.messageService.add({
                    severity: 'error',
                    summary: 'Erreur',
                    detail: 'Code client non fourni'
                });
                this.router.navigate([this.cheminRetour()]);
            }
        });
    }

    // You can also add a method to get the status label
    getCorrectionStatusLabel(): string {
        const status = this.state().correctionApres?.correctionStatut;
        switch (status) {
            case 'REJETE':
                return 'Rejetée';
            case 'VALIDE':
                return 'Validée';
            case 'EN_COURS':
                return 'En cours';
            case 'EN_ATTENTE':
                return 'En attente';
            default:
                return status || 'Non défini';
        }
    }

    // And a method to get the status severity for p-tag
    getCorrectionStatusSeverity(): 'success' | 'secondary' | 'info' | 'warn' | 'danger' | 'contrast' | undefined {
        const statut = this.state().correctionApres?.correctionStatut;
        if (statut === 'VALIDATED') {
            return 'success';
        }
        if (statut === 'REJECTED') {
            return 'danger';
        }
        if (statut === 'PENDING') {
            return 'warn';
        }
        return 'info';
    }

    /**
     * Load data from both sources
     */
    loadData(codCliente: string): void {
        // Load Correction AVANT (SAF SQL Server)
        this.loadCorrectionAvant(codCliente);

        // Load Correction APRES (PostgreSQL)
        this.loadCorrectionApres(codCliente);
    }

    /**
     * Load data from SAF SQL Server (Correction AVANT)
     */
    loadCorrectionAvant(codCliente: string): void {
        this.state.update((s) => ({ ...s, loadingAvant: true, errorAvant: null }));

        this.userService
            .getFicheSignaletique$(codCliente)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    // The SAF data is nested in response.data.data
                    if (response.data && response.data.data) {
                        const safData = response.data.data;

                        // Process the SAF data to match the expected format
                        const processedData = {
                            codCliente: safData.codCliente,
                            nomCliente: safData.nomCliente,
                            nomClient: safData.primerApellido,
                            prenomClient: safData.primerNombre,
                            numId: safData.numId,
                            typePiece: safData.codTipoId,
                            telPrincipal: safData.telPrincipal,
                            telOtro: safData.telOtro,
                            fecVencim: safData.fecVencim,
                            fechNacimiento: safData.fechNacimiento,
                            lieuxNaiss: safData.lugarNacimiento,
                            nationalite: safData.nacionalidad,
                            pays: safData.codPais,
                            indSexo: safData.indSexo,
                            estCivil: safData.estCivil,
                            conjoint: safData.codCteConyugue || '',
                            nbrEnfant: safData.numHijos,
                            detDireccion: safData.detDireccion,
                            codProvincia: safData.codProvincia,
                            district: safData.codDistrito,
                            codeAgence: safData.codAgencia,
                            nomBeneficiario: safData.nomBeneficiario,
                            relacBeneficiario: safData.relacBeneficiario,
                            codActividad: safData.codActividad,
                            codProfesion: safData.codProfesion,
                            codSector: safData.codSector,
                            typeEntre: safData.tenenciaPuesto,
                            typeHabit: safData.tenenciaVivienda,
                            nbrAnnee: safData.antiguedadResidencia,
                            nbrAnnee2: safData.antiguedadPuesto,
                            statutClt: safData.indEstado,
                            provServDestino: safData.provServDestino,
                            metadata: response.data
                        };

                        this.state.update((s) => ({
                            ...s,
                            correctionAvant: processedData,
                            loadingAvant: false
                        }));
                        this.compareData();

                        this.messageService.add({
                            severity: 'success',
                            summary: 'Succès',
                            detail: 'Données SAF chargées (Correction AVANT)'
                        });
                    } else {
                        this.state.update((s) => ({
                            ...s,
                            errorAvant: 'Aucune donnée trouvée',
                            loadingAvant: false
                        }));
                    }
                },
                error: (error) => {
                    this.state.update((s) => ({
                        ...s,
                        errorAvant: error.message || 'Erreur lors du chargement',
                        loadingAvant: false
                    }));

                    this.messageService.add({
                        severity: 'error',
                        summary: 'Erreur',
                        detail: 'Impossible de charger les données SAF'
                    });
                }
            });
    }

    /**
     * Load data from PostgreSQL (Correction APRES)
     */
    loadCorrectionApres(codCliente: string): void {
        this.state.update((s) => ({ ...s, loadingApres: true, errorApres: null }));

        this.userService
            .getPersonnePhysique$(codCliente)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    if (response.data?.personnePhysique) {
                        const personnePhysique = response.data.personnePhysique;
                        // Process date arrays to strings
                        if (personnePhysique) {
                            this.processDateFields(personnePhysique);
                        }

                        this.retouche = (response.data as any)?.retouche ?? null;
                        this.state.update((s) => ({
                            ...s,
                            correctionApres: personnePhysique,
                            loadingApres: false
                        }));
                        this.compareData();

                        this.messageService.add({
                            severity: 'success',
                            summary: 'Succès',
                            detail: 'Données PostgreSQL chargées (Correction APRES)'
                        });
                    } else {
                        this.state.update((s) => ({
                            ...s,
                            errorApres: 'Aucune donnée trouvée dans PostgreSQL',
                            loadingApres: false
                        }));

                        // Show info message
                        this.messages = [{ severity: 'info', summary: 'Information', detail: "Cette personne n'a pas encore été corrigée" }];
                    }
                },
                error: (error) => {
                    this.state.update((s) => ({
                        ...s,
                        errorApres: error.message || 'Erreur lors du chargement',
                        loadingApres: false
                    }));

                    this.messageService.add({
                        severity: 'warn',
                        summary: 'Attention',
                        detail: 'Données non disponibles dans PostgreSQL'
                    });
                }
            });
    }
    /**
     * Process date fields from arrays to strings
     */
    processDateFields(data: any): void {
        if (data.fecVencim && Array.isArray(data.fecVencim)) {
            data.fecVencim = this.arrayToDateString(data.fecVencim);
        }
        if (data.fechNacimiento && Array.isArray(data.fechNacimiento)) {
            data.fechNacimiento = this.arrayToDateString(data.fechNacimiento);
        }
        if (data.createdAt && Array.isArray(data.createdAt)) {
            data.createdAt = this.arrayToDateTimeString(data.createdAt);
        }
        if (data.updatedAt && Array.isArray(data.updatedAt)) {
            data.updatedAt = this.arrayToDateTimeString(data.updatedAt);
        }
    }

    arrayToDateString(dateArray: number[]): string {
        if (!dateArray || dateArray.length < 3) return '';
        const [year, month, day] = dateArray;
        return `${String(day).padStart(2, '0')}/${String(month).padStart(2, '0')}/${year}`;
    }

    arrayToDateTimeString(dateArray: number[]): string {
        if (!dateArray || dateArray.length < 6) return '';
        const [year, month, day, hour, minute] = dateArray;
        return `${String(day).padStart(2, '0')}/${String(month).padStart(2, '0')}/${year} ${String(hour).padStart(2, '0')}:${String(minute).padStart(2, '0')}`;
    }

    /**
     * Compare data between AVANT and APRES
     */
    compareData(): void {
        if (!this.hasBothData()) return;

        const avant = this.state().correctionAvant;
        const apres = this.state().correctionApres;

        const fieldsToCompare = [
            { field: 'codCliente', label: 'Code Client' },
            { field: 'nomCliente', label: 'Nom Complet' },
            { field: 'nomClient', label: 'Nom' },
            { field: 'prenomClient', label: 'Prénom' },
            { field: 'numId', label: 'Numéro ID' },
            { field: 'typePiece', label: 'Type de Pièce' },
            { field: 'telPrincipal', label: 'Téléphone Principal' },
            { field: 'telOtro', label: 'Autre Téléphone' },
            { field: 'fecVencim', label: "Date d'Expiration" },
            { field: 'fechNacimiento', label: 'Date de Naissance' },
            { field: 'lieuxNaiss', label: 'Lieu de Naissance' },
            { field: 'nationalite', label: 'Nationalité' },
            { field: 'pays', label: 'Pays' },
            { field: 'indSexo', label: 'Sexe' },
            { field: 'estCivil', label: 'État Civil' },
            { field: 'conjoint', label: 'Conjoint' },
            { field: 'nbrEnfant', label: "Nombre d'Enfants" },
            { field: 'detDireccion', label: 'Adresse' },
            { field: 'codProvincia', label: 'Province' },
            { field: 'district', label: 'District' },
            { field: 'codeAgence', label: 'Code Agence' },
            { field: 'codActividad', label: 'Code Activité' },
            { field: 'codProfesion', label: 'Code Profession' },
            { field: 'codSector', label: 'Code Secteur' },
            { field: 'nomBeneficiario', label: 'Bénéficiaire' },
            { field: 'relacBeneficiario', label: 'Relation Bénéficiaire' },
            { field: 'typeEntre', label: 'Type Entreprise' },
            { field: 'typeHabit', label: 'Type Habitation' },
            { field: 'nbrAnnee', label: 'Ancienneté Résidence' },
            { field: 'nbrAnnee2', label: 'Ancienneté Poste' },
            { field: 'statutClt', label: 'Statut Client' },
            { field: 'provServDestino', label: 'Service Destination' }
        ];

        const comparisons: ComparisonItem[] = fieldsToCompare.map((item) => {
            const avantValue = this.getNestedValue(avant, item.field);
            const apresValue = this.getNestedValue(apres, item.field);

            return {
                field: item.field,
                label: item.label,
                avant: avantValue,
                apres: apresValue,
                isDifferent: this.areValuesDifferent(avantValue, apresValue)
            };
        });

        this.state.update((s) => ({ ...s, comparisons }));
    }

    /**
     * Get nested value from object
     */
    getNestedValue(obj: any, path: string): any {
        if (!obj) return null;

        const keys = path.split('.');
        let value = obj;

        for (const key of keys) {
            value = value?.[key];
            if (value === undefined) return null;
        }

        return value;
    }

    /**
     * Check if two values are different
     */
    areValuesDifferent(val1: any, val2: any): boolean {
        // Handle null/undefined
        if (val1 == null && val2 == null) return false;
        if (val1 == null || val2 == null) return true;

        // Convert to strings for comparison
        const str1 = String(val1).trim();
        const str2 = String(val2).trim();

        return str1 !== str2;
    }

    /**
     * Navigate back to list
     */
    /**
     * Où revenir : la liste d'où l'on vient. Ouvert depuis un lot de corrections (V230), l'écran
     * rend la main à l'import du DA ou à la liste « Corrections à faire » de l'agent.
     */
    private cheminRetour(): string {
        const retour = new URLSearchParams(window.location.search).get('retour');
        return retour === 'lot' ? '/dashboards/corrections-import' : retour === 'a-faire' ? '/dashboards/corrections-a-faire' : '/dashboards/correction-en-attente';
    }

    goBack(): void {
        this.router.navigate([this.cheminRetour()]);
    }

    /**
     * Reload all data
     */
    refresh(): void {
        const codCliente = this.state().codCliente;
        if (codCliente) {
            this.loadData(codCliente);
        }
    }

    /**
     * Get label for a reference code
     */
    getReferenceLabel(code: string, type: 'sector' | 'activity' | 'profession' | 'idType' | 'province' | 'district', provinceCode?: string): string {
        if (!code) return '-';

        let item: any;

        switch (type) {
            case 'sector':
                item = ReferenceData.SECTORS.find((s) => s.code === code);
                return item ? item.label : code;

            case 'activity':
                item = ReferenceData.ACTIVITIES.find((a) => a.code === code);
                return item ? item.label : code;

            case 'profession':
                item = ReferenceData.PROFESSIONS.find((p) => p.code === code);
                return item ? item.label : code;

            case 'idType':
                item = ReferenceData.ID_TYPES.find((i) => i.code === code);
                return item ? item.label : code;

            case 'province':
                item = ReferenceData.PROVINCES.find((p) => p.code === code);
                return item ? item.label : code;

            case 'district':
                if (provinceCode) {
                    const districts = ReferenceData.getDistrictsByProvince(provinceCode);
                    item = districts.find((d) => d.code === code);
                    return item ? item.label : code;
                }
                return code;

            default:
                return code;
        }
    }

    /**
     * Get formatted value for display
     */
    getDisplayValue(value: any): string {
        if (value == null || value === '') return '-';
        if (typeof value === 'boolean') return value ? 'Oui' : 'Non';
        return String(value);
    }

    /**
     * Get formatted display value with label lookup for specific fields
     */
    getFormattedDisplayValue(value: any, field: string, dataSource: 'avant' | 'apres'): string {
        if (value == null || value === '') return '-';

        // Determine if we need to look up a label
        switch (field) {
            case 'typePiece':
                return this.getReferenceLabel(value, 'idType');

            case 'codProvincia':
                return this.getReferenceLabel(value, 'province');

            case 'district':
                // Get province code from the data source
                const provinceCode = dataSource === 'avant' ? this.state().correctionAvant?.codProvincia : this.state().correctionApres?.codProvincia;
                return this.getReferenceLabel(value, 'district', provinceCode);

            case 'codActividad':
                return this.getReferenceLabel(value, 'activity');

            case 'codProfesion':
                return this.getReferenceLabel(value, 'profession');

            case 'codSector':
                return this.getReferenceLabel(value, 'sector');

            case 'indSexo':
                return value === 'M' ? 'Masculin' : value === 'F' ? 'Féminin' : value;

            case 'estCivil':
                return this.getEtatCivilLabel(value);

            case 'statutClt':
                return this.getStatutLabel(value);

            case 'typeEntre':
            case 'typeHabit':
                return this.getTypeHabitationLabel(value);

            default:
                return this.getDisplayValue(value);
        }
    }

    /**
     * Get état civil label
     */
    getEtatCivilLabel(code: string): string {
        const labels: { [key: string]: string } = {
            S: 'Célibataire',
            M: 'Marié(e)',
            D: 'Divorcé(e)',
            V: 'Veuf/Veuve',
            C: 'Concubinage',
            O: 'Autre'
        };
        return labels[code] || code;
    }

    /**
     * Get statut label
     */
    getStatutLabel(code: string): string {
        const labels: { [key: string]: string } = {
            A: 'Actif',
            S: 'Suspendu',
            V: 'Validé',
            R: 'Rejeté',
            I: 'Inactif'
        };
        return labels[code] || code;
    }

    /**
     * Get type habitation label
     */
    getTypeHabitationLabel(code: string): string {
        const labels: { [key: string]: string } = {
            PO: 'Propriétaire',
            AL: 'Locataire',
            PR: 'Propriétaire',
            LO: 'Locataire',
            HG: 'Hébergé',
            AU: 'Autre'
        };
        return labels[code] || code;
    }

    /**
     * Get severity for difference tag
     */
    getDifferenceSeverity(isDifferent: boolean): 'success' | 'secondary' | 'info' | 'warn' | 'danger' | 'contrast' | undefined {
        return isDifferent ? 'warn' : 'success';
    }

    /**
     * Open rejection dialog
     */
    rejetCorrection(): void {
        // Reset the motif and show dialog
        this.state.update((s) => ({
            ...s,
            rejectionMotif: '',
            showRejectionDialog: true
        }));
    }

    /**
     * Close rejection dialog
     */
    closeRejectionDialog(): void {
        this.state.update((s) => ({
            ...s,
            showRejectionDialog: false,
            rejectionMotif: ''
        }));
    }

    /**
     * Submit rejection with motif
     */
    /**
     * Submit rejection with motif
     */
    submitRejection(): void {
        const motif = this.state().rejectionMotif.trim();

        // Validation
        if (!motif) {
            this.messageService.add({
                severity: 'warn',
                summary: 'Validation',
                detail: 'Le motif de rejet est obligatoire'
            });
            return;
        }

        if (motif.length < 10) {
            this.messageService.add({
                severity: 'warn',
                summary: 'Validation',
                detail: 'Le motif doit contenir au moins 10 caractères'
            });
            return;
        }

        // Get user ID from correctionApres (PersonnePhysique data)
        const userId = this.state().correctionApres?.idUser;

        if (!userId) {
            this.messageService.add({
                severity: 'error',
                summary: 'Erreur',
                detail: 'ID utilisateur non trouvé dans les données de correction'
            });
            return;
        }

        // Prepare rejection data
        const rejectionData = {
            userId: userId,
            libele: motif,
            codCliente: this.state().codCliente,
            codAgence: this.state().correctionApres?.codeAgence || this.state().correctionAvant?.codeAgence,
            statut: 'REJETE',
            personnePhysiqueId: this.state().correctionApres?.id || null
        };

        console.log('Rejection data prepared:', rejectionData);

        // Show loading
        this.state.update((s) => ({ ...s, submittingRejection: true }));

        // Call rejection API
        this.userService
            .rejetCorrection$(rejectionData)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    this.state.update((s) => ({
                        ...s,
                        submittingRejection: false,
                        showRejectionDialog: false,
                        rejectionMotif: ''
                    }));

                    if (response.code === 200) {
                        this.messageService.add({
                            severity: 'success',
                            summary: 'Succès',
                            detail: 'La correction a été rejetée avec succès'
                        });

                        // Update the local state to show rejection
                        if (this.state().correctionApres) {
                            this.state.update((s) => ({
                                ...s,
                                correctionApres: {
                                    ...s.correctionApres,
                                    correctionStatut: 'REJETE'
                                }
                            }));
                        }

                        // Navigate back after a delay
                        setTimeout(() => {
                            this.router.navigate([this.cheminRetour()]);
                        }, 2000);
                    } else {
                        this.messageService.add({
                            severity: 'error',
                            summary: 'Erreur',
                            detail: response.message || 'Erreur lors du rejet'
                        });
                    }
                },
                error: (error) => {
                    this.state.update((s) => ({
                        ...s,
                        submittingRejection: false
                    }));

                    this.messageService.add({
                        severity: 'error',
                        summary: 'Erreur',
                        detail: 'Erreur lors du rejet: ' + (error.message || error)
                    });

                    console.error('Erreur de rejet:', error);
                }
            });
    }

    /**
     * Validate correction - Updates SAF SQL Server from PostgreSQL data
     */
    validateCorrection(): void {
        // Check if we have data from PostgreSQL (correction APRES)
        if (!this.state().correctionApres) {
            this.messageService.add({
                severity: 'warn',
                summary: 'Attention',
                detail: 'Aucune correction disponible à valider'
            });
            return;
        }

        // Prepare the differences summary for confirmation
        const differences = this.state().comparisons.filter((c) => c.isDifferent);
        const differencesList = differences.map((d) => `• ${d.label}: "${this.getFormattedDisplayValue(d.avant, d.field, 'avant')}" → "${this.getFormattedDisplayValue(d.apres, d.field, 'apres')}"`).join('<br>');
        const retouches = this.modeRetouche() ? this.retouches() : [];
        const retouchesList = retouches.map((r) => `• ${r.libelle}: "${r.valeurAgent}" → "${r.valeurValideur}"`).join('<br>');
        const blocRetouches = retouches.length
            ? `<br><br><strong>${retouches.length} retouche(s) de votre part, appliquées avant l'envoi à SAF :</strong><br>${retouchesList}`
            : this.modeRetouche()
              ? `<br><br>Vous n'avez retouché aucun champ : la saisie de l'agent part telle quelle.`
              : '';

        // Show confirmation dialog
        this.confirmationService.confirm({
            message: `Êtes-vous sûr de vouloir valider cette correction et mettre à jour la base SAF?<br><br>
                     <strong>Code Client:</strong> ${this.state().codCliente}<br><br>
                     <strong>${differences.length} modification(s) de l'agent :</strong><br>
                     ${differencesList}${blocRetouches}`,
            header: 'Confirmation de validation',
            icon: 'pi pi-exclamation-triangle',
            acceptLabel: 'Oui, valider',
            rejectLabel: 'Annuler',
            acceptButtonStyleClass: 'p-button-success',
            rejectButtonStyleClass: 'p-button-secondary',
            accept: () => {
                this.performValidation();
            },
            reject: () => {
                this.messageService.add({
                    severity: 'info',
                    summary: 'Annulé',
                    detail: 'Validation annulée'
                });
            }
        });
    }

    /**
     * Perform the actual validation after confirmation
     */
    private performValidation(): void {
        // Prepare data from PostgreSQL (correction APRES), ou du brouillon retouche par le valideur (V238)
        const retouches = this.modeRetouche() ? this.retouches() : [];
        const updateData = this.prepareUpdateData(retouches.length ? this.brouillon : undefined);

        if (!updateData) {
            this.messageService.add({
                severity: 'error',
                summary: 'Erreur',
                detail: 'Impossible de préparer les données pour la mise à jour'
            });
            return;
        }

        // Show loading state
        this.state.update((s) => ({ ...s, loadingAvant: true }));

        // Call the update API : avec retouches, le point d'entree V238 qui trace ce que le valideur a change
        const appel$ = retouches.length
            ? this.userService.retoucherEtValiderCorrection$(this.state().codCliente, { fiche: updateData, champs: retouches })
            : this.userService.updateFicheSignaletique$(updateData);
        appel$
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    this.state.update((s) => ({ ...s, loadingAvant: false }));

                    if (response.code === 200 || (response.data && response.code === 0)) {
                        const avertissements: string[] = (response.data as any)?.avertissements || [];
                        this.messageService.add({
                            severity: avertissements.length ? 'warn' : 'success',
                            summary: avertissements.length ? 'Validée avec réserve' : 'Succès',
                            detail: response.message || 'La fiche signalétique a été mise à jour avec succès dans SAF',
                            life: avertissements.length ? 15000 : 5000
                        });

                        // Update the correction status in PostgreSQL if needed
                        this.updateCorrectionStatus();
                        this.annulerRetouches();

                        // Reload the data to show updated information
                        setTimeout(() => {
                            this.loadData(this.state().codCliente);
                        }, 1500);
                    } else {
                        this.messageService.add({
                            severity: 'error',
                            summary: 'Erreur',
                            detail: response.message || 'Échec de la mise à jour'
                        });
                    }
                },
                error: (error) => {
                    this.state.update((s) => ({ ...s, loadingAvant: false }));

                    this.messageService.add({
                        severity: 'error',
                        summary: 'Erreur',
                        detail: 'Erreur lors de la mise à jour: ' + (error.message || error),
                        life: 12000
                    });
                    this.signalerChampEnErreur(error?.champ);

                    console.error('Erreur de validation:', error);
                }
            });
    }

    /**
     * Prepare update data from PostgreSQL data
     */
    private prepareUpdateData(source?: any): any {
        const apresData = source ?? this.state().correctionApres;

        if (!apresData) return null;

        // Convert date formats if needed
        const formatDate = (dateStr: string): string => {
            if (!dateStr) return '';
            // If date is in DD/MM/YYYY format, convert to YYYY-MM-DD
            const parts = dateStr.split('/');
            if (parts.length === 3) {
                return `${parts[2]}-${parts[1].padStart(2, '0')}-${parts[0].padStart(2, '0')}`;
            }
            return dateStr; // deja en AAAA-MM-JJ (brouillon de retouche)
        };

        return {
            telPrincipal: apresData.telPrincipal || '',
            codCliente: apresData.codCliente || this.state().codCliente,
            telOtro: apresData.telOtro || '',
            nomCliente: apresData.nomCliente || '',
            nomClient: apresData.nomClient || '',
            prenomClient: apresData.prenomClient || '',
            fecVencim: formatDate(apresData.fecVencim),
            fechNacimiento: formatDate(apresData.fechNacimiento),
            lieuxNaiss: apresData.lieuxNaiss || '',
            nationalite: apresData.nationalite || '',
            numId: apresData.numId || '',
            nomBeneficiario: apresData.nomBeneficiario || '',
            relacBeneficiario: apresData.relacBeneficiario || '',
            detDireccion: apresData.detDireccion || '',
            codProvincia: apresData.codProvincia || '',
            codActividad: apresData.codActividad || '',
            codProfesion: apresData.codProfesion || '',
            codSector: apresData.codSector || '',
            indSexo: apresData.indSexo || '',
            estCivil: apresData.estCivil || '',
            typeHabit: apresData.typeHabit || '',
            nbrAnnee: parseInt(apresData.nbrAnnee) || 0,
            typeEntre: apresData.typeEntre || '',
            nbrAnnee2: parseInt(apresData.nbrAnnee2) || 0,
            nbrEnfant: parseInt(apresData.nbrEnfant) || 0,
            district: apresData.district || '',
            agence: apresData.agence || '',
            pays: apresData.pays || 'GN',
            typePiece: apresData.typePiece || '',
            idUser: apresData.idUser || null,
            statutClt: apresData.statutClt || 'A',
            idManagerAgent: apresData.idManagerAgent || null,
            dateAttente: apresData.dateAttente ? formatDate(apresData.dateAttente) : null,
            nature: apresData.nature || 'PP',
            codeAgence: apresData.codeAgence || '',
            provServDestino: apresData.provServDestino || '',
            conjoint: apresData.conjoint || ''
        };
    }

    /**
     * Update correction status in PostgreSQL (optional)
     */
    private updateCorrectionStatus(): void {
        console.log('Mise à jour du statut de correction dans PostgreSQL');
    }

    // ------------------------------------------------------------------ V238 : retouche par le valideur

    /** Vrai quand le panneau « Correction apres » est en saisie. */
    modeRetouche = signal(false);
    /** Copie de la saisie de l'agent que le valideur retouche ; dates en AAAA-MM-JJ pour les champs date. */
    brouillon: any = null;
    /** Les champs que le valideur a changes, recalcules a chaque frappe (jamais dans un binding). */
    retouches = signal<ChampRetouche[]>([]);
    /** Le champ qu'un refus du serveur a nomme (V238 lot 2) : mis en evidence jusqu'a ce qu'il soit retouche. */
    champEnErreur = signal<string | null>(null);
    /** Lot 3 : la retouche que porte une fiche deja validee (qui, quand, champs), lue avec la fiche. */
    retouche: { retoucheParNom?: string; retoucheLe?: any; champs?: ChampRetouche[] } | null = null;

    dateRetouche(): string {
        const v = this.retouche?.retoucheLe;
        if (!v) return '';
        if (Array.isArray(v)) return this.arrayToDateTimeString(v);
        const d = typeof v === 'number' ? new Date(v) : new Date(String(v));
        return isNaN(d.getTime()) ? String(v) : d.toLocaleString('fr-FR');
    }
    private referentielsSafCharges = false;

    private static readonly CHAMPS_FIGES = ['codCliente', 'codeAgence', 'pays'];
    private static readonly CHAMPS_DATE = ['fecVencim', 'fechNacimiento'];
    private static readonly CHAMPS_NOMBRE = ['nbrEnfant', 'nbrAnnee', 'nbrAnnee2'];
    private static readonly CHAMPS_LISTE = ['typePiece', 'indSexo', 'estCivil', 'codProvincia', 'district', 'codSector', 'codActividad', 'codProfesion', 'typeEntre', 'typeHabit', 'statutClt'];
    /** Longueurs SAF (voir validation/LongueursSaf cote serveur). */
    private static readonly LONGUEURS: { [champ: string]: number } = { conjoint: 15, nomBeneficiario: 15, relacBeneficiario: 20 };

    sexeOptions = [
        { label: 'Masculin', value: 'M' },
        { label: 'Féminin', value: 'F' }
    ];
    etatCivilOptions = [
        { label: 'Célibataire', value: 'S' },
        { label: 'Marié(e)', value: 'C' },
        { label: 'Marié(e)', value: 'M' },
        { label: 'Divorcé(e)', value: 'D' },
        { label: 'Veuf(ve)', value: 'V' },
        { label: 'Autre', value: 'O' }
    ];
    typeHabitOptions = [
        { label: 'Propriétaire', value: 'PO' },
        { label: 'Locataire', value: 'AL' }
    ];
    typeEntreOptions = [
        { label: 'Propriétaire', value: 'PO' },
        { label: 'Locataire', value: 'AL' }
    ];
    statutOptions = [
        { label: 'Actif', value: 'A' },
        { label: 'Suspendu', value: 'S' },
        { label: 'Validé', value: 'V' },
        { label: 'Rejeté', value: 'R' },
        { label: 'Inactif', value: 'I' }
    ];
    typePieceOptions = ReferenceData.ID_TYPES.map((item) => ({ label: item.label, value: item.code }));
    provinceOptions = ReferenceData.PROVINCES.map((item) => ({ label: item.label, value: item.code }));
    sectorOptions = ReferenceData.SECTORS.map((item) => ({ label: item.label, value: item.code }));
    activityOptions = ReferenceData.ACTIVITIES.map((item) => ({ label: item.label, value: item.code }));
    professionOptions = ReferenceData.PROFESSIONS.map((item) => ({ label: item.label, value: item.code }));
    districtOptions: any[] = [];

    typeEditeur(champ: string): 'fige' | 'liste' | 'date' | 'nombre' | 'texte' {
        if (UpdateCorrectionPersonnePhysiqueComponent.CHAMPS_FIGES.includes(champ)) return 'fige';
        if (UpdateCorrectionPersonnePhysiqueComponent.CHAMPS_LISTE.includes(champ)) return 'liste';
        if (UpdateCorrectionPersonnePhysiqueComponent.CHAMPS_DATE.includes(champ)) return 'date';
        if (UpdateCorrectionPersonnePhysiqueComponent.CHAMPS_NOMBRE.includes(champ)) return 'nombre';
        return 'texte';
    }

    /** Toujours la meme instance de tableau par champ : un tableau neuf a chaque rendu figerait la page. */
    optionsDe(champ: string): any[] {
        switch (champ) {
            case 'typePiece': return this.typePieceOptions;
            case 'indSexo': return this.sexeOptions;
            case 'estCivil': return this.etatCivilOptions;
            case 'codProvincia': return this.provinceOptions;
            case 'district': return this.districtOptions;
            case 'codSector': return this.sectorOptions;
            case 'codActividad': return this.activityOptions;
            case 'codProfesion': return this.professionOptions;
            case 'typeEntre': return this.typeEntreOptions;
            case 'typeHabit': return this.typeHabitOptions;
            case 'statutClt': return this.statutOptions;
            default: return [];
        }
    }

    longueurMax(champ: string): number | null {
        return UpdateCorrectionPersonnePhysiqueComponent.LONGUEURS[champ] ?? null;
    }

    estRetouche(champ: string): boolean {
        return this.retouches().some((r) => r.champ === champ);
    }

    /** Ouvre la saisie sur une copie de la correction de l'agent ; rien n'est ecrit avant « Enregistrer et valider ». */
    commencerRetouche(): void {
        const apres = this.state().correctionApres;
        if (!apres) return;
        this.brouillon = { ...apres };
        for (const champ of UpdateCorrectionPersonnePhysiqueComponent.CHAMPS_DATE) {
            this.brouillon[champ] = this.versIso(apres[champ]);
        }
        this.chargerDistricts(this.brouillon.codProvincia);
        this.chargerReferentielsSaf();
        this.retouches.set([]);
        this.modeRetouche.set(true);
    }

    annulerRetouches(): void {
        this.brouillon = null;
        this.retouches.set([]);
        this.champEnErreur.set(null);
        this.modeRetouche.set(false);
    }

    libelleChampEnErreur(): string {
        const champ = this.champEnErreur();
        if (!champ) return '';
        return this.state().comparisons.find((c) => c.field === champ)?.label ?? champ;
    }

    /**
     * Un refus avant SAF qui nomme un champ ouvre la retouche sur ce champ : le valideur corrige
     * en place au lieu de rejeter. Sans champ connu, le message seul reste affiche.
     */
    private signalerChampEnErreur(champ: string | null | undefined): void {
        if (!champ || !this.state().correctionApres || !this.canPerformActions()) {
            return;
        }
        if (!this.modeRetouche()) {
            this.commencerRetouche();
        }
        this.champEnErreur.set(champ);
        setTimeout(() => document.getElementById('champ-' + champ)?.scrollIntoView({ behavior: 'smooth', block: 'center' }), 150);
    }

    surChangement(champ: string): void {
        if (champ === this.champEnErreur()) {
            this.champEnErreur.set(null);
        }
        if (champ === 'codProvincia') {
            this.chargerDistricts(this.brouillon.codProvincia);
            if (this.brouillon.district && !this.districtOptions.find((d) => d.value === this.brouillon.district)) {
                this.brouillon.district = '';
            }
        }
        this.retouches.set(this.calculerRetouches());
    }

    private calculerRetouches(): ChampRetouche[] {
        const apres = this.state().correctionApres;
        if (!apres || !this.brouillon) return [];
        const liste: ChampRetouche[] = [];
        for (const item of this.state().comparisons) {
            if (this.typeEditeur(item.field) === 'fige') continue;
            const avant = this.normaliser(apres[item.field], item.field);
            const nouveau = this.normaliser(this.brouillon[item.field], item.field);
            if (avant !== nouveau) {
                liste.push({
                    champ: item.field,
                    libelle: item.label,
                    valeurAgent: this.getFormattedDisplayValue(apres[item.field], item.field, 'apres'),
                    valeurValideur: this.getFormattedDisplayValue(this.brouillon[item.field], item.field, 'apres')
                });
            }
        }
        return liste;
    }

    private normaliser(valeur: any, champ: string): string {
        if (valeur == null) return '';
        if (UpdateCorrectionPersonnePhysiqueComponent.CHAMPS_DATE.includes(champ)) return this.versIso(valeur);
        return String(valeur).trim();
    }

    /** JJ/MM/AAAA (fiche chargee) ou AAAA-MM-JJ (champ date) → AAAA-MM-JJ. */
    private versIso(valeur: any): string {
        if (!valeur) return '';
        const texte = String(valeur);
        const parts = texte.split('/');
        if (parts.length === 3) {
            return `${parts[2]}-${parts[1].padStart(2, '0')}-${parts[0].padStart(2, '0')}`;
        }
        return texte.length > 10 ? texte.substring(0, 10) : texte;
    }

    private chargerDistricts(codProvincia: string): void {
        this.districtOptions = codProvincia
            ? ReferenceData.getDistrictsByProvince(codProvincia).map((item) => ({ label: item.label, value: item.codDistrito }))
            : [];
    }

    /** Secteurs et activites lus dans SAF (seule liste que SAF accepte) ; la liste figee reste le repli. */
    private chargerReferentielsSaf(): void {
        if (this.referentielsSafCharges) return;
        this.referentielsSafCharges = true;
        this.userService.getActivitesSaf$().subscribe({
            next: (r) => {
                const activites = ((r.data as any)?.activites || []) as { code: string; libelle: string }[];
                if (activites.length > 0) {
                    this.activityOptions = activites.map((a) => ({ label: `${a.code} — ${a.libelle}`, value: a.code }));
                }
            },
            error: () => { /* repli : liste figee */ }
        });
        this.userService.getSecteursSaf$().subscribe({
            next: (r) => {
                const secteurs = ((r.data as any)?.secteurs || []) as { code: string; libelle: string }[];
                if (secteurs.length > 0) {
                    this.sectorOptions = secteurs.map((s) => ({ label: `${s.code} — ${s.libelle}`, value: s.code }));
                }
            },
            error: () => { /* repli : liste figee */ }
        });
    }
}
