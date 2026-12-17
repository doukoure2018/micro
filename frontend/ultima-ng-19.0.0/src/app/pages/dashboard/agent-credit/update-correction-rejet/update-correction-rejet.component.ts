import { Component, computed, DestroyRef, inject, signal, OnInit } from '@angular/core';
import { IUser } from '@/interface/user';
import { UserService } from '@/service/user.service';
import { ActivatedRoute, Router } from '@angular/router';
import { MessageService } from 'primeng/api';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { CommonModule } from '@angular/common';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { CardModule } from 'primeng/card';
import { ToastModule } from 'primeng/toast';
import { ProgressSpinnerModule } from 'primeng/progressspinner';
import { DividerModule } from 'primeng/divider';
import { TagModule } from 'primeng/tag';
import { CalendarModule } from 'primeng/calendar';
import { DropdownModule } from 'primeng/dropdown';
import { InputNumberModule } from 'primeng/inputnumber';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { PersonnePhysique } from '@/interface/personnePhysique';
import { ReferenceData } from '@/interface/reference-data.interface';
import { TextareaModule } from 'primeng/textarea';
import { MotifCorrection } from '@/interface/MotifCorrection';
import { activiteAutorisee, messageRegleMembre, naissancePlausible, telephoneMembre } from '@/service/fiche-membre.validators';

@Component({
    selector: 'app-update-correction-rejet',
    imports: [CommonModule, ReactiveFormsModule, ButtonModule, InputTextModule, TextareaModule, CardModule, ToastModule, ProgressSpinnerModule, DividerModule, TagModule, CalendarModule, DropdownModule, InputNumberModule],
    templateUrl: './update-correction-rejet.component.html',
    styleUrl: './update-correction-rejet.component.scss',
    providers: [MessageService]
})
export class UpdateCorrectionRejetComponent implements OnInit {
    state = signal<{
        user?: IUser;
        personnePhysique?: PersonnePhysique;
        motif?: MotifCorrection;
        loading: boolean;
        updating: boolean;
        message: string | undefined;
        error: string | any;
        codCliente?: string;
    }>({
        loading: false,
        updating: false,
        message: undefined,
        error: undefined
    });

    // Computed signals
    isLoading = computed(() => this.state().loading);
    isUpdating = computed(() => this.state().updating);
    hasError = computed(() => !!this.state().error);
    personneData = computed(() => this.state().personnePhysique);
    motifData = computed(() => this.state().motif);

    // Form
    personneForm!: FormGroup;

    // Options for dropdowns
    sexeOptions = [
        { label: 'Masculin', value: 'M' },
        { label: 'Féminin', value: 'F' }
    ];

    etatCivilOptions = [
        { label: 'Célibataire', value: 'S' },
        { label: 'Marié(e)', value: 'C' },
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

    typePieceOptions = ReferenceData.ID_TYPES.map((item) => ({
        label: item.label,
        value: item.code
    }));

    provinceOptions = ReferenceData.PROVINCES.map((item) => ({
        label: item.label,
        value: item.code
    }));

    sectorOptions = ReferenceData.SECTORS.map((item) => ({
        label: item.label,
        value: item.code
    }));

    activityOptions = ReferenceData.ACTIVITIES.map((item) => ({
        label: item.label,
        value: item.code
    }));

    professionOptions = ReferenceData.PROFESSIONS.map((item) => ({
        label: item.label,
        value: item.code
    }));

    cantonOptions: any[] = [];
    districtOptions: any[] = [];

    // Services
    private userService = inject(UserService);
    private destroyRef = inject(DestroyRef);
    private messageService = inject(MessageService);
    private fb = inject(FormBuilder);
    private route = inject(ActivatedRoute);

    /** Ouvert depuis « Corrections à faire » : ce que la BI reproche à la fiche, et où revenir. */
    aCorriger: string | null = null;
    retour: string | null = null;
    /** Vrai pour une fiche déjà corrigée qu'on reprend (elle n'a pas été rejetée) : pas de motif de rejet à montrer. */
    reprise = false;
    private router = inject(Router);

    /**
     * SAF porte le nom et le prénom de l'associé en majuscules : la saisie est mise en majuscules
     * au fil de la frappe (le serveur le refait de toute façon avant l'envoi vers SAF).
     */
    enMajuscules(champ: string, event: Event): void {
        const saisie = event.target as HTMLInputElement;
        const majuscules = saisie.value.toLocaleUpperCase('fr-FR');
        if (majuscules === saisie.value) return;
        const debut = saisie.selectionStart;
        const fin = saisie.selectionEnd;
        saisie.value = majuscules;
        saisie.setSelectionRange(debut, fin);
        this.personneForm.get(champ)?.setValue(majuscules, { emitEvent: false });
    }

    ngOnInit(): void {
        this.chargerSecteursSaf();
        this.chargerActivitesSaf();
        this.initializeForm();

        // Watch for province changes
        this.personneForm
            .get('codProvincia')
            ?.valueChanges.pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe((provinceCode) => {
                if (provinceCode) {
                    this.loadCantons(provinceCode);
                    this.personneForm.patchValue({
                        codCanton: '',
                        district: ''
                    });
                } else {
                    this.cantonOptions = [];
                    this.districtOptions = [];
                }
            });

        // Watch for canton changes
        this.personneForm
            .get('codCanton')
            ?.valueChanges.pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe((cantonCode) => {
                const provinceCode = this.personneForm.get('codProvincia')?.value;
                if (provinceCode && cantonCode) {
                    this.loadDistricts(provinceCode, cantonCode);
                } else {
                    this.districtOptions = [];
                }
            });

        // Get code client from route params
        const q = this.route.snapshot.queryParamMap;
        this.aCorriger = q.get('aCorriger');
        this.retour = q.get('retour');
        this.reprise = q.get('reprise') === '1';

        this.route.params.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => {
            if (params['codCliente']) {
                const codCliente = params['codCliente'];
                this.state.update((s) => ({ ...s, codCliente }));

                // Load user and personne physique data
                this.loadUser();
                this.loadPersonnePhysique(codCliente);
            }
        });
    }

    initializeForm(): void {
        this.personneForm = this.fb.group({
            // Identification
            codCliente: ['', [Validators.required, Validators.pattern(/^\d{9,11}$/)]],
            numId: ['', Validators.required],
            typePiece: ['', Validators.required],

            // Informations personnelles
            nomCliente: ['', Validators.required],
            nomClient: ['', Validators.required],
            prenomClient: ['', Validators.required],

            // Contacts
            telPrincipal: ['', [Validators.required, telephoneMembre]],
            telOtro: [''],

            // Dates
            fecVencim: [null, Validators.required],
            fechNacimiento: [null, [Validators.required, naissancePlausible]],
            dateAttente: [null],

            // Lieu et nationalité
            lieuxNaiss: ['', Validators.required],
            nationalite: ['Guinéenne', Validators.required],
            pays: ['GN', Validators.required],

            // Bénéficiaire
            nomBeneficiario: ['', [Validators.maxLength(15)]],
            relacBeneficiario: ['', [Validators.maxLength(20)]],

            // Adresse
            detDireccion: [''],
            // Province, district et secteur = clés étrangères SAF : vide → validation finale refusée
            codProvincia: ['', Validators.required],
            codCanton: [''], // AJOUTÉ
            district: ['', Validators.required],
            agence: [''],
            codeAgence: [''],

            // Professionnel
            // Mêmes règles que le formulaire de correction (fiche-membre.validators) : alignées sur la BI.
            codActividad: ['', [Validators.required, activiteAutorisee]],
            codProfesion: ['', Validators.required],
            codSector: ['', Validators.required],
            typeEntre: [''],
            nbrAnnee2: [null],

            // Personnel et familial
            indSexo: ['', Validators.required],
            estCivil: [''],
            conjoint: ['', [Validators.maxLength(15)]],
            nbrEnfant: [0],

            // Logement
            typeHabit: [''],
            nbrAnnee: [null],

            // Administratif
            statutClt: ['A'],
            nature: ['PP'],
            provServDestino: ['']
        });
    }

    loadUser(): void {
        this.state.update((s) => ({ ...s, loading: true }));

        this.userService
            .getInstanceUser$()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    this.state.update((s) => ({
                        ...s,
                        user: response.data.user,
                        loading: false
                    }));
                },
                error: (error) => {
                    this.state.update((s) => ({
                        ...s,
                        error: error,
                        loading: false
                    }));
                    this.messageService.add({
                        severity: 'error',
                        summary: 'Erreur',
                        detail: 'Impossible de charger les informations utilisateur',
                        life: 5000
                    });
                }
            });
    }

    loadPersonnePhysique(codCliente: string): void {
        this.state.update((s) => ({ ...s, loading: true }));

        this.userService
            .getPersonnePhysique$(codCliente)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    if (response?.data?.personnePhysique) {
                        const personneData = response.data.personnePhysique as PersonnePhysique;
                        const motifData = response.data.motif;

                        this.state.update((s) => ({
                            ...s,
                            personnePhysique: personneData,
                            motif: motifData, // NOUVEAU
                            loading: false
                        }));

                        // Populate form with personne physique data
                        this.populateFormFromPersonne(personneData);

                        this.messageService.add({
                            severity: 'success',
                            summary: 'Succès',
                            detail: 'Données chargées avec succès',
                            life: 3000
                        });
                    }
                },
                error: (error) => {
                    this.state.update((s) => ({
                        ...s,
                        error: error,
                        loading: false
                    }));

                    this.messageService.add({
                        severity: 'error',
                        summary: 'Erreur',
                        detail: 'Impossible de charger les données du client',
                        life: 5000
                    });
                }
            });
    }

    private isPopulatingFromPersonne = false;

    loadCantons(provinceCode: string): void {
        const cantons = ReferenceData.getCantonsByProvince(provinceCode);
        this.cantonOptions = cantons.map((item) => ({
            label: item.label,
            value: item.code
        }));
    }

    loadDistricts(provinceCode: string, cantonCode?: string): void {
        this.districtOptions = ReferenceData.getDistrictsByProvince(provinceCode, cantonCode).map((item) => ({
            label: item.label,
            value: item.codDistrito
        }));

        const currentDistrict = this.personneForm.get('district')?.value;
        if (currentDistrict && !this.districtOptions.find((d) => d.value === currentDistrict)) {
            this.personneForm.patchValue({ district: '' });
        }
    }

    populateFormFromPersonne(personneData: PersonnePhysique): void {
        this.isPopulatingFromPersonne = true;

        const formData = {
            // Identification
            codCliente: personneData.codCliente || '',
            numId: personneData.numId || '',
            typePiece: personneData.typePiece || '',
            fecVencim: this.parseDate(personneData.fecVencim),

            // Personal info
            nomCliente: personneData.nomCliente || '',
            nomClient: personneData.nomClient || '',
            prenomClient: personneData.prenomClient || '',

            // Contact
            telPrincipal: personneData.telPrincipal || '',
            telOtro: personneData.telOtro || '',

            // Birth/Location
            fechNacimiento: this.parseDate(personneData.fechNacimiento),
            lieuxNaiss: personneData.lieuxNaiss || '',
            nationalite: personneData.nationalite || 'Guinéenne',
            pays: personneData.pays || 'GN',

            // Beneficiary
            nomBeneficiario: personneData.nomBeneficiario || '',
            relacBeneficiario: personneData.relacBeneficiario || '',

            // Address
            detDireccion: personneData.detDireccion || '',
            codProvincia: personneData.codProvincia || '',
            codCanton: personneData.codCanton || '', // AJOUTÉ
            district: personneData.district || '',
            agence: personneData.agence || '',
            codeAgence: personneData.codeAgence || '',

            // Professional
            codActividad: personneData.codActividad || '',
            codProfesion: personneData.codProfesion || '',
            codSector: personneData.codSector || '',
            typeEntre: personneData.typeEntre || '',
            nbrAnnee2: personneData.nbrAnnee2 || null,

            // Personal/Family
            indSexo: personneData.indSexo || '',
            estCivil: personneData.estCivil || '',
            conjoint: personneData.conjoint || '',
            nbrEnfant: personneData.nbrEnfant || 0,

            // Housing
            typeHabit: personneData.typeHabit || '',
            nbrAnnee: personneData.nbrAnnee || null,

            // Admin
            statutClt: personneData.statutClt || 'A',
            nature: personneData.nature || 'PP',
            provServDestino: personneData.provServDestino || ''
        };

        // Load cantons and districts if province is set
        if (formData.codProvincia) {
            this.loadCantons(formData.codProvincia);

            const { codCanton, district, ...formDataWithoutCantonDistrict } = formData;

            this.personneForm.patchValue(formDataWithoutCantonDistrict);

            if (codCanton) {
                setTimeout(() => {
                    this.personneForm.patchValue({ codCanton: codCanton });

                    this.loadDistricts(formData.codProvincia, codCanton);

                    if (district) {
                        setTimeout(() => {
                            this.personneForm.patchValue({ district: district });
                            this.isPopulatingFromPersonne = false;
                        }, 100);
                    } else {
                        this.isPopulatingFromPersonne = false;
                    }
                }, 100);
            } else {
                this.isPopulatingFromPersonne = false;
            }
        } else {
            this.personneForm.patchValue(formData);
            this.isPopulatingFromPersonne = false;
        }
    }

    // Convertir le format de date du backend [year, month, day] en objet Date
    parseDate(dateValue: any): Date | null {
        if (!dateValue) {
            return null;
        }

        if (dateValue instanceof Date) {
            return dateValue;
        }

        if (typeof dateValue === 'string') {
            return new Date(dateValue);
        }

        if (Array.isArray(dateValue) && dateValue.length >= 3) {
            return new Date(dateValue[0], dateValue[1] - 1, dateValue[2]);
        }

        return null;
    }

    onSubmit(): void {
        if (this.personneForm.invalid) {
            this.personneForm.markAllAsTouched();
            this.messageService.add({
                severity: 'warn',
                summary: 'Formulaire incomplet ou invalide',
                detail: this.messageChampsInvalides() || 'Veuillez remplir tous les champs obligatoires',
                life: 10000
            });
            return;
        }

        this.state.update((s) => ({ ...s, updating: true }));

        const formValue = this.personneForm.value;

        const personnePhysique: PersonnePhysique = {
            ...formValue,
            fecVencim: this.formatDate(formValue.fecVencim),
            fechNacimiento: this.formatDate(formValue.fechNacimiento),
            dateAttente: this.formatDate(formValue.dateAttente),
            correctionStatut: 'EN_ATTENTE'
        };

        this.userService
            .updatePersonnePhysique$(personnePhysique)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    this.state.update((s) => ({ ...s, updating: false }));

                    this.messageService.add({
                        severity: 'success',
                        summary: 'Succès',
                        detail: 'Correction mise à jour avec succès et resoumise pour validation',
                        life: 3000
                    });

                    setTimeout(() => {
                        this.router.navigate([this.retour === 'a-faire' ? '/dashboards/corrections-a-faire' : '/dashboards']);
                    }, 2000);
                },
                error: (error) => {
                    this.state.update((s) => ({ ...s, updating: false }));

                    const errorMessage = error.error?.message || 'Erreur lors de la mise à jour';
                    this.messageService.add({
                        severity: 'error',
                        summary: 'Erreur',
                        detail: errorMessage,
                        life: 5000
                    });
                }
            });
    }

    formatDate(date: any): string | undefined {
        if (!date) return undefined;
        if (date instanceof Date) {
            return date.toISOString().split('T')[0];
        }
        return date;
    }

    cancel(): void {
        this.router.navigate(['/dashboards']);
    }

    /** Libellés des champs pour le message de validation (listés quand le formulaire est refusé). */
    private readonly LIBELLES_CHAMPS: { [k: string]: string } = {
        codCliente: 'Code client', numId: 'Numéro de pièce', typePiece: 'Type de pièce', nomCliente: 'Nom complet',
        nomClient: 'Nom', prenomClient: 'Prénom', telPrincipal: 'Téléphone principal', telOtro: 'Autre téléphone',
        fechNacimiento: 'Date de naissance', fecVencim: "Date d'expiration de la pièce", lieuxNaiss: 'Lieu de naissance',
        nationalite: 'Nationalité', pays: 'Pays', codProvincia: 'Préfecture', codCanton: 'Sous-préfecture', district: 'District',
        codSector: 'Secteur', codActividad: 'Activité', codProfesion: 'Profession', indSexo: 'Sexe', estCivil: 'État civil',
        conjoint: 'Conjoint', nomBeneficiario: 'Nom du bénéficiaire', relacBeneficiario: 'Relation avec le bénéficiaire',
        detDireccion: 'Adresse', typeHabit: "Type d'habitation", typeEntre: "Type d'entreprise"
    };

    /** Message explicite : quels champs bloquent, et pourquoi (obligatoire, trop long, format). */
    private messageChampsInvalides(): string {
        const details: string[] = [];
        Object.keys(this.personneForm.controls).forEach((k) => {
            const c = this.personneForm.get(k);
            if (!c || !c.invalid) return;
            const libelle = this.LIBELLES_CHAMPS[k] || k;
            const regle = messageRegleMembre(c);
            if (regle) {
                details.push(`${libelle} : ${regle}`);
            } else if (c.errors?.['maxlength']) {
                details.push(`${libelle} : ${c.errors['maxlength'].actualLength} caractères, maximum ${c.errors['maxlength'].requiredLength} (limite de la fiche SAF)`);
            } else if (c.errors?.['required']) {
                details.push(`${libelle} : obligatoire`);
            } else if (c.errors?.['pattern']) {
                details.push(k === 'telPrincipal' ? `${libelle} : 9 chiffres attendus, sans indicatif` : `${libelle} : format invalide`);
            } else {
                details.push(`${libelle} : invalide`);
            }
        });
        return details.join(' — ');
    }

    /**
     * Activités économiques lues dans SAF ; la liste figée reste le repli si SAF est injoignable.
     * Constaté le 2026-10-20 : des fiches portent un code 198 que SAF refuse ; seule la liste SAF fait foi.
     */
    private chargerActivitesSaf(): void {
        this.userService.getActivitesSaf$().subscribe({
            next: (r) => {
                const activites = ((r.data as any)?.activites || []) as { code: string; libelle: string }[];
                if (activites.length > 0) {
                    this.activityOptions = activites.map((a) => ({ label: `${a.code} — ${a.libelle}`, value: a.code }));
                }
            },
            error: () => { /* repli : liste figée ReferenceData.ACTIVITIES */ }
        });
    }

    /** Secteurs économiques lus dans SAF ; la liste figée reste le repli si SAF est injoignable. */
    private chargerSecteursSaf(): void {
        this.userService.getSecteursSaf$().subscribe({
            next: (r) => {
                const secteurs = ((r.data as any)?.secteurs || []) as { code: string; libelle: string }[];
                if (secteurs.length > 0) {
                    this.sectorOptions = secteurs.map((s) => ({ label: `${s.code} — ${s.libelle}`, value: s.code }));
                }
            },
            error: () => { /* repli : liste figée ReferenceData.SECTORS */ }
        });
    }

    /**
     * Vrai quand le champ a atteint la longueur maximale acceptee par la fiche SAF.
     * L'attribut maxlength du navigateur empechant tout depassement, le validateur Angular
     * ne se declenchait jamais : ce qui se produit reellement est une coupure silencieuse.
     */
    limiteAtteinte(champ: string, max: number): boolean {
        return (this.f[champ]?.value?.length || 0) >= max;
    }

    get f() {
        return this.personneForm.controls;
    }

    getCorrectionStatusLabel(status: string): string {
        switch (status) {
            case 'REJETE':
                return 'Rejetée';
            case 'EN_ATTENTE':
                return 'En attente';
            case 'VALIDE':
                return 'Validée';
            default:
                return status;
        }
    }

    getCorrectionStatusSeverity(status: string): 'success' | 'secondary' | 'info' | 'warn' | 'danger' | 'contrast' | undefined {
        switch (status) {
            case 'VALIDE':
                return 'success';
            case 'REJETE':
                return 'danger';
            case 'EN_ATTENTE':
                return 'info';
            default:
                return 'secondary';
        }
    }

    // NOUVEAU: Formater la date pour l'affichage
    formatDisplayDate(dateString: string): string {
        if (!dateString) return '';
        const date = new Date(dateString);
        return date.toLocaleDateString('fr-FR', {
            day: '2-digit',
            month: '2-digit',
            year: 'numeric',
            hour: '2-digit',
            minute: '2-digit'
        });
    }
}
