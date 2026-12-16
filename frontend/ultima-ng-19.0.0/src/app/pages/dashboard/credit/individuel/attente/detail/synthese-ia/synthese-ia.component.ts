import { EtatSyntheseIa, IaSyntheseService, SyntheseIa } from '@/service/ia-synthese.service';
import { CommonModule } from '@angular/common';
import { Component, computed, DestroyRef, inject, Input, OnChanges, OnDestroy, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ButtonModule } from 'primeng/button';
import { TagModule } from 'primeng/tag';

/**
 * Encart « Synthèse IA » du dossier de crédit (V241), sur le résumé de l'analyse.
 * L'IA prépare la lecture : points forts, vigilances, incohérences, questions. Elle ne décide pas.
 * Absent tant que la fonction n'est pas activée côté serveur.
 */
@Component({
    selector: 'app-synthese-ia',
    standalone: true,
    imports: [CommonModule, ButtonModule, TagModule],
    template: `
        @if (etat()?.actif) {
            <div class="ia-carte mb-4">
                <div class="flex flex-wrap items-center justify-between gap-2 mb-3">
                    <div class="flex items-center gap-2">
                        <i class="pi pi-sparkles ia-icone"></i>
                        <span class="text-lg font-semibold text-900">Synthèse IA du dossier</span>
                        @if (synthese()?.statut === 'EN_COURS') {
                            <p-tag value="En préparation" severity="info"></p-tag>
                        }
                        @if (synthese()?.statut === 'ECHEC') {
                            <p-tag value="Indisponible" severity="warn"></p-tag>
                        }
                    </div>
                    @if (peutRegenerer) {
                        <p-button
                            [label]="synthese() ? 'Régénérer' : 'Préparer la synthèse'"
                            icon="pi pi-refresh"
                            size="small"
                            [outlined]="true"
                            [loading]="enAttente()"
                            [disabled]="enAttente()"
                            (onClick)="regenerer()"
                        ></p-button>
                    }
                </div>

                @if (erreurAction()) {
                    <p class="text-orange-700 m-0 mb-3">{{ erreurAction() }}</p>
                }

                @if (!synthese()) {
                    <p class="text-600 m-0">Aucune synthèse pour ce dossier. Elle se prépare automatiquement quand l'agent soumet son analyse.</p>
                }

                @if (synthese()?.statut === 'EN_COURS') {
                    <p class="text-600 m-0"><i class="pi pi-spin pi-spinner mr-2"></i>La synthèse se prépare, comptez une trentaine de secondes. Elle s'affichera ici sans recharger la page.</p>
                }

                @if (synthese()?.statut === 'ECHEC') {
                    <p class="text-600 m-0">La synthèse n'a pas pu être préparée : {{ synthese()?.erreur }}. Le dossier reste complet sans elle.</p>
                }

                @if (contenu(); as c) {
                    <p class="ia-resume m-0 mb-3">{{ c.resume }}</p>
                    <div class="grid">
                        <div class="col-12 md:col-6">
                            <div class="ia-titre ia-fort"><i class="pi pi-check-circle mr-2"></i>Points forts</div>
                            <ul class="ia-liste">
                                @for (p of c.pointsForts; track $index) {
                                    <li>{{ p }}</li>
                                }
                            </ul>
                            <div class="ia-titre ia-incoherence"><i class="pi pi-question-circle mr-2"></i>Incohérences et informations manquantes</div>
                            <ul class="ia-liste">
                                @for (p of c.incoherences; track $index) {
                                    <li>{{ p }}</li>
                                }
                            </ul>
                        </div>
                        <div class="col-12 md:col-6">
                            <div class="ia-titre ia-vigilance"><i class="pi pi-exclamation-triangle mr-2"></i>Points de vigilance</div>
                            <ul class="ia-liste">
                                @for (p of c.vigilances; track $index) {
                                    <li>{{ p }}</li>
                                }
                            </ul>
                            <div class="ia-titre ia-question"><i class="pi pi-comments mr-2"></i>Questions à poser avant de décider</div>
                            <ul class="ia-liste">
                                @for (q of c.questions; track $index) {
                                    <li>
                                        <span class="font-semibold">{{ q.destinataire === 'AGENT' ? "À l'agent" : 'Au membre' }} :</span>
                                        {{ q.texte }}
                                    </li>
                                }
                            </ul>
                        </div>
                    </div>
                }

                <div class="ia-pied">
                    Préparée par une IA à partir des données saisies dans digi, sans nom ni numéro de membre. Elle peut se tromper : vérifiez dans le dossier. La décision appartient au directeur d'agence et au comité.
                    @if (synthese()?.statut === 'PRETE') {
                        <span> Préparée le {{ synthese()?.termineeLe | date: 'dd/MM/yyyy à HH:mm' }}.</span>
                    }
                </div>
            </div>
        }
    `,
    styles: [
        `
            .ia-carte {
                border: 1px solid #99d5cf;
                border-left: 4px solid #0d9488;
                border-radius: 8px;
                background: #f0fdfa;
                padding: 1rem 1.25rem;
            }
            .ia-icone {
                color: #0d9488;
                font-size: 1.25rem;
            }
            .ia-resume {
                line-height: 1.55;
                color: #1f2937;
            }
            .ia-titre {
                font-weight: 600;
                margin: 0.5rem 0 0.25rem;
            }
            .ia-fort {
                color: #15803d;
            }
            .ia-vigilance {
                color: #b45309;
            }
            .ia-incoherence {
                color: #b91c1c;
            }
            .ia-question {
                color: #1d4ed8;
            }
            .ia-liste {
                margin: 0 0 0.75rem;
                padding-left: 1.25rem;
                line-height: 1.5;
                color: #374151;
            }
            .ia-liste li {
                margin-bottom: 0.3rem;
            }
            .ia-pied {
                border-top: 1px dashed #99d5cf;
                margin-top: 0.5rem;
                padding-top: 0.5rem;
                font-size: 0.8rem;
                color: #6b7280;
            }
        `
    ]
})
export class SyntheseIaComponent implements OnChanges, OnDestroy {
    /** Le dossier affiché. */
    @Input() demandeId: number | null = null;
    /** Le rôle peut redemander une synthèse (DA, RA, DR, DSIG) ; le serveur revérifie. */
    @Input() peutRegenerer = false;

    private service = inject(IaSyntheseService);
    private destroyRef = inject(DestroyRef);

    etat = signal<EtatSyntheseIa | null>(null);
    erreurAction = signal<string | null>(null);
    envoi = signal(false);

    synthese = computed<SyntheseIa | null>(() => this.etat()?.synthese ?? null);
    contenu = computed(() => (this.synthese()?.statut === 'PRETE' ? (this.synthese()?.contenu ?? null) : null));
    enAttente = computed(() => this.envoi() || this.synthese()?.statut === 'EN_COURS');

    private minuterie: ReturnType<typeof setTimeout> | null = null;
    private relances = 0;

    ngOnChanges(): void {
        this.arreterSuivi();
        this.etat.set(null);
        this.erreurAction.set(null);
        this.relances = 0;
        if (this.demandeId) this.charger();
    }

    ngOnDestroy(): void {
        this.arreterSuivi();
    }

    regenerer(): void {
        if (!this.demandeId || this.enAttente()) return;
        this.envoi.set(true);
        this.erreurAction.set(null);
        this.service
            .regenerer$(this.demandeId)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (etat) => {
                    this.envoi.set(false);
                    this.relances = 0;
                    this.recevoir(etat);
                },
                error: (e) => {
                    this.envoi.set(false);
                    this.erreurAction.set(e?.error?.message || 'La synthèse ne peut pas être préparée pour le moment.');
                }
            });
    }

    private charger(): void {
        if (!this.demandeId) return;
        this.service
            .derniere$(this.demandeId)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (etat) => this.recevoir(etat),
                // L'encart est un confort : en cas d'erreur il reste simplement absent.
                error: () => this.etat.set(null)
            });
    }

    /** Tant que la synthèse se prépare, on redemande son état toutes les 5 s, pendant 3 minutes au plus. */
    private recevoir(etat: EtatSyntheseIa): void {
        this.etat.set(etat);
        this.arreterSuivi();
        if (etat.synthese?.statut === 'EN_COURS' && this.relances < 36) {
            this.relances++;
            this.minuterie = setTimeout(() => this.charger(), 5000);
        }
    }

    private arreterSuivi(): void {
        if (this.minuterie) {
            clearTimeout(this.minuterie);
            this.minuterie = null;
        }
    }
}
