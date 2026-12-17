import { Component, EventEmitter, Input, OnInit, Output, inject, signal } from '@angular/core';
import { CommonModule } from '@angular/common';
import { FormBuilder, FormGroup, ReactiveFormsModule, Validators } from '@angular/forms';
import { ButtonModule } from 'primeng/button';
import { InputTextModule } from 'primeng/inputtext';
import { CalendarModule } from 'primeng/calendar';
import { DropdownModule } from 'primeng/dropdown';
import { InputNumberModule } from 'primeng/inputnumber';
import { ToastModule } from 'primeng/toast';
import { DialogModule } from 'primeng/dialog';
import { Router } from '@angular/router';
import { MessageService } from 'primeng/api';
import { UserService } from '@/service/user.service';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { DestroyRef } from '@angular/core';
import { of } from 'rxjs';
import { catchError, debounceTime, distinctUntilChanged, filter, map, switchMap } from 'rxjs/operators';
import { ReferenceData } from '@/interface/reference-data.interface';
import { FicheSignaletique } from '@/interface/ficheSignaletique';
import { PersonnePhysique } from '@/interface/personnePhysique';
import { TextareaModule } from 'primeng/textarea';
import { activiteAutorisee, messageRegleMembre, naissancePlausible, telephoneMembre } from '@/service/fiche-membre.validators';

@Component({
    selector: 'app-add-personne-physique',
    standalone: true,
    imports: [CommonModule, ReactiveFormsModule, ButtonModule, InputTextModule, CalendarModule, DropdownModule, InputNumberModule, ToastModule, DialogModule, TextareaModule],
    templateUrl: './add-personne-physique.component.html',
    styleUrl: './add-personne-physique.component.scss',
    providers: [MessageService]
})
export class AddPersonnePhysiqueComponent implements OnInit {
    @Input() userId?: number;

    private _ficheData?: FicheSignaletique;
    @Input()
    set ficheData(value: FicheSignaletique | undefined) {
        this._ficheData = value;

        // Only populate if we have both data and form
        if (value && this.personneForm) {
            setTimeout(() => {
                this.populateFormFromFiche();
            }, 0);
        }
    }
    get ficheData(): FicheSignaletique | undefined {
        return this._ficheData;
    }

    /** Ce que la BI reproche à la fiche (« Corrections à faire ») : rappelé en tête du formulaire. */
    @Input() aCorriger?: string | null;

    @Output() onSave = new EventEmitter<PersonnePhysique>();
    @Output() onCancel = new EventEmitter<void>();

    personneForm!: FormGroup;
    loading = signal(false);
    /** Code du client refusé à la création car déjà existant (dialogue de bascule). */
    clientExistant = signal<string | null>(null);
    private readonly router = inject(Router);

    ouvrirModification(): void {
        const code = this.clientExistant();
        this.clientExistant.set(null);
        if (code) {
            // L'écran qui MODIFIE la correction existante (et la resoumet à validation), pas celui qui la valide.
            this.router.navigate(['/dashboards/update-correction-rejet', code], { queryParams: { aCorriger: this.aCorriger || null, reprise: 1 } });
        }
    }

    fermerDialogClientExistant(): void {
        this.clientExistant.set(null);
    }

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

    cantonOptions: any[] = [];
    districtOptions: any[] = [];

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

    private fb = inject(FormBuilder);
    private userService = inject(UserService);
    private messageService = inject(MessageService);
    private destroyRef = inject(DestroyRef);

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
        this.surveillerCodeClientExistant();

        // Try to populate if we already have data
        if (this.ficheData) {
            this.populateFormFromFiche();
        }

        // Watch for province changes
        this.personneForm.get('codProvincia')?.valueChanges.subscribe((provinceCode) => {
            if (provinceCode) {
                this.loadCantons(provinceCode);
                this.personneForm.get('codCanton')?.enable();
                // Reset canton and district when province changes
                this.personneForm.patchValue({
                    codCanton: '',
                    district: ''
                });
            } else {
                this.cantonOptions = [];
                this.districtOptions = [];
                this.personneForm.get('codCanton')?.disable();
                this.personneForm.get('district')?.disable();
            }
        });

        // Watch for canton changes
        this.personneForm.get('codCanton')?.valueChanges.subscribe((cantonCode) => {
            const provinceCode = this.personneForm.get('codProvincia')?.value;
            if (provinceCode && cantonCode) {
                this.loadDistricts(provinceCode, cantonCode);
                this.personneForm.get('district')?.enable();
                // Reset district when canton changes (unless it's being set from ficheData)
                if (!this.isPopulatingFromFiche) {
                    this.personneForm.patchValue({ district: '' });
                }
            } else {
                this.districtOptions = [];
                this.personneForm.get('district')?.disable();
            }
        });
    }

    private isPopulatingFromFiche = false;

    /**
     * Assainissement : vérifie dès la saisie du code client s'il existe déjà,
     * pour proposer la bascule vers la mise à jour AVANT que l'agent ne remplisse
     * toute la fiche (le contrôle à la soumission reste le filet de sécurité).
     */
    private surveillerCodeClientExistant(): void {
        this.personneForm
            .get('codCliente')
            ?.valueChanges.pipe(
                debounceTime(600),
                distinctUntilChanged(),
                filter((code: string) => /^\d{9,11}$/.test(code || '')),
                switchMap((code: string) =>
                    this.userService.getPersonnePhysique$(code).pipe(
                        map(() => code),
                        catchError(() => of(null)) // 404 = code libre, on laisse la création
                    )
                ),
                takeUntilDestroyed(this.destroyRef)
            )
            .subscribe((codeExistant) => {
                if (codeExistant) {
                    this.clientExistant.set(codeExistant);
                }
            });
    }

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
            value: item.codDistrito // Use codDistrito instead of code to be unique
        }));

        // Don't reset district if it's being set from ficheData
        const currentDistrict = this.personneForm.get('district')?.value;
        if (currentDistrict && !this.districtOptions.find((d) => d.value === currentDistrict)) {
            this.personneForm.patchValue({ district: '' });
        }
    }

    initializeForm(): void {
        this.personneForm = this.fb.group({
            // Identification - Note: backend expects codCliente not codClientes
            codCliente: ['', [Validators.required, Validators.pattern(/^\d{9,11}$/)]],
            numId: ['', Validators.required],
            typePiece: ['', Validators.required],

            // Informations personnelles
            nomCliente: ['', Validators.required],
            nomClient: ['', Validators.required],
            prenomClient: ['', Validators.required],

            // Contacts
            // 9 chiffres, comme le contrôle de la BI : un numéro à 10 chiffres resterait en anomalie.
            telPrincipal: ['', [Validators.required, telephoneMembre]],
            telOtro: [''],

            // Dates
            // Exigée par la BI : une pièce sans date d'expiration reste une anomalie.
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
            // Province, canton, district et secteur sont des clés étrangères SAF : une valeur vide
            // fait échouer la validation de la correction (FK PA_DISTRITOS / CL_SECTOR_ECONOMICO).
            codProvincia: ['', Validators.required],
            codCanton: [{ value: '', disabled: true }, Validators.required], // Disabled until province is selected
            district: [{ value: '', disabled: true }, Validators.required], // Disabled until canton is selected
            agence: [''],
            codeAgence: [''],

            // Professionnel
            // Activité et profession : vides (ou activité 199), la fiche reste en anomalie dans la BI.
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

    populateFormFromFiche(): void {

        if (!this.ficheData) {
            return;
        }

        if (!this.personneForm) {
            return;
        }

        this.isPopulatingFromFiche = true;


        // Map the data according to the actual response structure
        const formData = {
            // Identification
            codCliente: this.ficheData.codCliente || '',
            numId: this.ficheData.numId || '',
            typePiece: this.ficheData.codTipoId || '',
            fecVencim: this.ficheData.fecVencim ? new Date(this.ficheData.fecVencim) : null,

            // Personal info
            nomCliente: this.ficheData.nomCliente || '',
            nomClient: this.ficheData.primerApellido || '',
            prenomClient: this.ficheData.primerNombre || '',

            // Contact
            telPrincipal: this.ficheData.telPrincipal || '',
            telOtro: this.ficheData.telOtro || '',

            // Birth/Location
            fechNacimiento: this.ficheData.fechNacimiento ? new Date(this.ficheData.fechNacimiento) : null,
            lieuxNaiss: this.ficheData.lugarNacimiento || '',
            nationalite: this.ficheData.nacionalidad || 'Guinéenne',
            pays: this.ficheData.codPais || 'GN',

            // Beneficiary
            nomBeneficiario: this.ficheData.nomBeneficiario || '',
            relacBeneficiario: this.ficheData.relacBeneficiario || '',

            // Address
            detDireccion: this.ficheData.detDireccion || '',
            codProvincia: this.ficheData.codProvincia || '',
            codCanton: this.ficheData.codCanton || '', // Nouveau
            district: this.ficheData.codDistrito || '',
            codeAgence: this.ficheData.codAgencia || '',

            // Professional
            codActividad: this.ficheData.codActividad || '',
            codProfesion: this.ficheData.codProfesion || '',
            codSector: this.ficheData.codSector || '',

            // Personal/Family
            indSexo: this.ficheData.indSexo || '',
            estCivil: this.ficheData.estCivil || '',
            conjoint: this.ficheData.codCteConyugue || '',
            nbrEnfant: this.ficheData.numHijos || 0,

            // Housing - Note: PR for Propriétaire, not PO
            typeHabit: this.mapHousingType(this.ficheData.tenenciaVivienda),
            nbrAnnee: this.ficheData.antiguedadResidencia || null,

            // Business ownership - Note: PR for Propriétaire, not PO
            typeEntre: this.mapHousingType(this.ficheData.tenenciaPuesto),
            nbrAnnee2: this.ficheData.antiguedadPuesto || null,

            // Admin
            statutClt: this.ficheData.indEstado || 'A',
            nature: 'PP',
            provServDestino: this.ficheData.provServDestino || ''
        };


        // Load cantons and districts if province is set
        if (formData.codProvincia) {
            this.loadCantons(formData.codProvincia);
            this.personneForm.get('codCanton')?.enable();

            // Extract canton and district for later setting
            const { codCanton, district, ...formDataWithoutCantonDistrict } = formData;

            // First patch without canton and district
            this.personneForm.patchValue(formDataWithoutCantonDistrict);

            // Set canton after options are loaded
            if (codCanton) {
                setTimeout(() => {
                    this.personneForm.patchValue({ codCanton: codCanton });

                    // Load districts for the canton
                    this.loadDistricts(formData.codProvincia, codCanton);
                    this.personneForm.get('district')?.enable();

                    // Set district after district options are loaded
                    if (district) {
                        setTimeout(() => {
                            this.personneForm.patchValue({ district: district });
                            this.isPopulatingFromFiche = false;
                        }, 100);
                    } else {
                        this.isPopulatingFromFiche = false;
                    }
                }, 100);
            } else {
                this.isPopulatingFromFiche = false;
            }
        } else {
            this.personneForm.patchValue(formData);
            this.isPopulatingFromFiche = false;
        }

    }

    // Helper method to map PR to PO (since your data uses PR for Propriétaire)
    private mapHousingType(value: string | null | undefined): string {
        if (!value) return '';
        // If PR (Propriétaire) in data, map to PO for the form
        if (value === 'PR') return 'PO';
        // If AL (Locataire) keep as is
        if (value === 'AL') return 'AL';
        // For any other value, return as is
        return value;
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

        this.loading.set(true);

        // Use getRawValue() to include disabled fields
        const formValue = this.personneForm.getRawValue();

        // Format dates for backend
        const personnePhysique: PersonnePhysique = {
            ...formValue,
            fecVencim: this.formatDate(formValue.fecVencim),
            fechNacimiento: this.formatDate(formValue.fechNacimiento),
            dateAttente: this.formatDate(formValue.dateAttente),
            idUser: this.userId || undefined,
            idManagerAgent: null,
            correctionStatut: 'EN_ATTENTE'
        };


        this.userService
            .addPersonnePhysique$(personnePhysique)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    this.loading.set(false);
                    this.messageService.add({
                        severity: 'success',
                        summary: 'Succès',
                        detail: 'Correction enregistrée : elle attend maintenant la validation'
                    });
                    this.onSave.emit(response.data.personnePhysique as PersonnePhysique);
                },
                error: (error) => {
                    this.loading.set(false);
                    const data = error.error?.data;
                    // Client déjà existant (409) : proposer la bascule vers la mise à jour
                    if (error.status === 409 && data?.dejaExistant) {
                        this.clientExistant.set(data.codCliente || this.personneForm.value.codCliente);
                        return;
                    }
                    const errorMessage = data?.error || error.error?.message || 'Erreur lors de la création';
                    this.messageService.add({
                        severity: 'error',
                        summary: 'Erreur',
                        detail: errorMessage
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
        this.onCancel.emit();
    }

    /** Libellés des champs pour le message de validation (listés quand le formulaire est refusé). */
    private readonly LIBELLES_CHAMPS: { [k: string]: string } = {
        codCliente: 'Numéro de membre', numId: 'Numéro de pièce', typePiece: 'Type de pièce', nomCliente: 'Nom complet',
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
     *
     * <p>L'attribut maxlength du navigateur empeche de depasser la limite : le validateur
     * Angular ne se declenche donc jamais et le message d'erreur rouge restait invisible.
     * Ce qui se produit reellement, c'est une coupure silencieuse du nom saisi. On signale
     * donc l'atteinte de la limite, et non son depassement.</p>
     */
    limiteAtteinte(champ: string, max: number): boolean {
        return (this.f[champ]?.value?.length || 0) >= max;
    }

    get f() {
        return this.personneForm.controls;
    }
}
