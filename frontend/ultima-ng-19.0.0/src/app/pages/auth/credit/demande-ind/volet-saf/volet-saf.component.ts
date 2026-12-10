import { ChampSaf, CompteSaf, ComptesSaf, CreditSyntheseMembre, DossierPreSaisie, FicheSignaletiqueSaf, champsDepuisFiche } from '@/interface/pre-saisie';
import { DernieresTransactionsCompte } from '@/interface/TransactionCompte';
import { UserService } from '@/service/user.service';
import { EvaluationScore, composantes, conduiteScore, etiquetteScore, explicationsScore, libelleNiveau } from '@/utils/score-confiance';
import { CommonModule } from '@angular/common';
import { Component, DestroyRef, EventEmitter, Input, OnChanges, Output, SimpleChanges, inject } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ButtonModule } from 'primeng/button';
import { DrawerModule } from 'primeng/drawer';
import { TableModule } from 'primeng/table';
import { TooltipModule } from 'primeng/tooltip';

/**
 * « Ce que SAF sait du membre » : volet latéral du formulaire de demande (lot 2, V237).
 * Huit blocs repliables, chacun daté et sourcé (production à l'instant, copie SAF de la
 * veille, digi). Rien n'est copié dans le formulaire sans un geste de l'agent : chaque
 * champ a son bouton « Reprendre », et « Pré-remplir l'identité depuis SAF » les reprend
 * tous d'un coup pour un sociétaire sans dossier digi. Les soldes ne sont rendus qu'aux
 * rôles qui y ont droit, masqués par défaut ; chaque consultation est journalisée côté
 * serveur.
 */
@Component({
    selector: 'app-volet-saf',
    standalone: true,
    imports: [CommonModule, DrawerModule, ButtonModule, TableModule, TooltipModule],
    templateUrl: './volet-saf.component.html',
    styleUrls: ['./volet-saf.component.scss']
})
export class VoletSafComponent implements OnChanges {
    @Input() dossier: DossierPreSaisie | null = null;
    @Input() visible = false;
    @Output() visibleChange = new EventEmitter<boolean>();
    /** Champs que le formulaire a figés (identité reprise d'un dossier validé) : pas de reprise depuis SAF. */
    @Input() verrous: ReadonlySet<string> = new Set<string>();
    /** Vrai quand aucun dossier digi n'a été repris : le pré-remplissage global depuis SAF a un sens. */
    @Input() proposerPreremplissage = false;
    @Output() reprendre = new EventEmitter<ChampSaf>();
    @Output() preremplirTout = new EventEmitter<ChampSaf[]>();

    private readonly userService = inject(UserService);
    private readonly destroyRef = inject(DestroyRef);

    /** Dérivés du dossier, recalculés à chaque changement d'entrée (jamais dans un binding). */
    fiche: FicheSignaletiqueSaf | null = null;
    champs: ChampSaf[] = [];
    credits: CreditSyntheseMembre[] = [];
    comptes: CompteSaf[] = [];
    synthese: ComptesSaf | null = null;
    score: EvaluationScore | null = null;
    scoreComposantes: { libelle: string; note: number | null; max: number; aide: string }[] = [];
    scoreExplications: string[] = [];
    pieceExpiree = false;
    champsParCle: Record<string, ChampSaf> = {};

    ouverts: Record<string, boolean> = { identite: true, piece: false, adresse: false, activite: false, societariat: false, credits: true, score: true, comptes: false };
    soldesVisibles = false;
    transactions: Record<string, DernieresTransactionsCompte | null> = {};
    transactionsEnCours: Record<string, boolean> = {};

    ngOnChanges(changes: SimpleChanges): void {
        if (!changes['dossier']) return;
        const d = this.dossier;
        this.fiche = d?.fiche?.etat === 'OK' ? d.fiche.donnees : null;
        this.champs = champsDepuisFiche(this.fiche);
        this.champsParCle = {};
        for (const c of this.champs) this.champsParCle[c.champ] = c;
        this.credits = d?.credits?.etat === 'OK' ? d.credits.donnees?.credits || [] : [];
        this.score = d?.credits?.etat === 'OK' ? ((d.credits.donnees?.evaluationRisque as EvaluationScore | null) ?? null) : null;
        this.scoreComposantes = this.score ? composantes(this.score) : [];
        this.scoreExplications = this.score ? explicationsScore(this.score) : [];
        this.synthese = d?.comptes?.etat === 'OK' ? d.comptes.donnees : null;
        this.comptes = this.synthese?.comptes || [];
        this.pieceExpiree = !!this.fiche?.fecVencim && new Date(this.fiche.fecVencim).getTime() < Date.now();
        this.soldesVisibles = false;
        this.transactions = {};
        this.transactionsEnCours = {};
    }

    fermer(): void {
        this.visible = false;
        this.visibleChange.emit(false);
    }

    basculer(bloc: string): void {
        this.ouverts[bloc] = !this.ouverts[bloc];
    }

    champ(cle: string): ChampSaf | null {
        return this.champsParCle[cle] ?? null;
    }

    reprisePossible(cle: string): boolean {
        return !!this.champsParCle[cle] && !this.verrous.has(cle);
    }

    reprendreChamp(cle: string): void {
        const c = this.champsParCle[cle];
        if (c && !this.verrous.has(cle)) this.reprendre.emit(c);
    }

    preremplir(): void {
        this.preremplirTout.emit(this.champs.filter((c) => !this.verrous.has(c.champ)));
    }

    etiquetteScore(): string {
        return etiquetteScore(this.score);
    }

    conduiteScore(): string {
        return conduiteScore(this.score);
    }

    niveauScore(): string {
        return libelleNiveau(this.score);
    }

    sourceLibelle(bloc: { source?: string; dateDonnee?: string | null } | null | undefined): string {
        if (!bloc) return '';
        const date = bloc.dateDonnee ? new Date(bloc.dateDonnee) : null;
        const quand = date && !isNaN(date.getTime()) ? date.toLocaleDateString('fr-FR') : '';
        switch (bloc.source) {
            case 'PRODUCTION':
                return "SAF production, à l'instant";
            case 'SAUVEGARDE':
                return quand ? `copie SAF du ${quand}` : 'copie SAF de la veille';
            case 'DIGI':
                return 'digi';
            default:
                return '';
        }
    }

    chargerTransactions(compte: CompteSaf): void {
        const numero = compte.numCuenta;
        const cod = this.dossier?.numeroMembre;
        if (!cod || !numero || this.transactionsEnCours[numero]) return;
        if (this.transactions[numero]) {
            this.transactions = { ...this.transactions, [numero]: null };
            return;
        }
        this.transactionsEnCours = { ...this.transactionsEnCours, [numero]: true };
        this.userService
            .getDernieresTransactionsCompte$(cod, numero, 5)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (response) => {
                    this.transactionsEnCours = { ...this.transactionsEnCours, [numero]: false };
                    const tx = ((response.data as any)?.transactions ?? null) as DernieresTransactionsCompte | null;
                    this.transactions = { ...this.transactions, [numero]: tx };
                },
                error: () => {
                    this.transactionsEnCours = { ...this.transactionsEnCours, [numero]: false };
                }
            });
    }
}
