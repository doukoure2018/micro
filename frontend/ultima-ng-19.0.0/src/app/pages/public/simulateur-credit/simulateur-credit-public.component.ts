import { SaisiePublique, SimulateurPublicService } from '@/service/simulateur-public.service';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterModule } from '@angular/router';

interface ProduitPublic {
    code: number;
    libelle: string;
    tauxMensuel: number;
    mode: string;
    dureeMaxMois: number;
    frais: string;
}

interface Rythme {
    code: string;
    mois: number;
    libelle: string;
}

interface LigneVue {
    numero: number;
    date: string;
    capital: string;
    interet: string;
    montant: string;
    reste: string;
}

/** Le résultat tel qu'il s'affiche : tout est déjà mis en forme, le gabarit ne calcule rien. */
interface Vue {
    produit: string;
    echeance: string;
    echeanceSous: string;
    montant: string;
    frais: string;
    fraisDetail: string;
    net: string;
    interets: string;
    total: string;
    cout: string;
    phrase: string;
    lignes: LigneVue[];
    duree: string;
    /** « 12 échéances, du 01/02/2027 au 01/01/2028 ». */
    planResume: string;
}

const RYTHMES: Record<number, string> = { 1: 'chaque mois', 2: 'tous les 2 mois', 3: 'tous les 3 mois', 6: 'tous les 6 mois' };

const MODES: Record<string, string> = {
    DEGRESSIF: 'Le capital est le même à chaque échéance et les intérêts baissent : vos échéances diminuent.',
    LINEAIRE: 'Les intérêts sont calculés sur le montant de départ : hors différé, vous payez le même montant à chaque échéance.'
};

/**
 * Le simulateur de crédit ouvert au public : quatre saisies, un résultat. Il sert deux fois,
 * dans une section de la page de garde et seul à l'adresse /simulateur.
 *
 * Le visiteur ne choisit ni taux, ni mode, ni base : le serveur les tire du produit. Aucune
 * donnée personnelle n'est demandée, rien n'est enregistré.
 */
@Component({
    selector: 'app-simulateur-credit-public',
    standalone: true,
    imports: [RouterModule],
    styles: `
        :host {
            display: block;
            font-family: Figtree, Lato, 'Helvetica Neue', sans-serif;
            color: #11211a;
        }
        .titre {
            font-family: Archivo, Lato, 'Helvetica Neue', sans-serif;
        }
        .champ {
            box-sizing: border-box;
            width: 100%;
            height: 48px;
            padding: 0 14px;
            font: inherit;
            font-size: 18px;
            font-weight: 600;
            color: #11211a;
            background: #fff;
            border: 1px solid #a9b6ae;
            border-radius: 8px;
        }
        select.champ {
            font-size: 16px;
            font-weight: 500;
            padding: 0 12px;
        }
        .champ.petit {
            height: 44px;
            font-size: 15px;
            font-weight: 500;
            padding: 0 10px;
        }
        .champ:focus-visible,
        button:focus-visible,
        a:focus-visible {
            outline: 3px solid #f3c969;
            outline-offset: 2px;
        }
        table {
            border-collapse: separate;
            border-spacing: 0;
        }
        tbody tr:last-child > * {
            border-bottom: 0;
        }
    `,
    template: `
        <div class="flex flex-col gap-6">
        <div class="flex flex-wrap items-stretch gap-6">
            <!-- ============ LA SAISIE ============ -->
            <form class="flex-[1_1_340px] min-w-0 bg-white border border-[#E2E7E1] rounded-[14px] p-6 flex flex-col gap-[18px] m-0" (submit)="$event.preventDefault(); calculer()" novalidate>
                <div class="flex flex-col gap-1.5">
                    <label for="sim-type" class="text-[15px] font-semibold">1. Type de crédit</label>
                    <select id="sim-type" class="champ" (change)="changerProduit($any($event.target).value)" [disabled]="produits().length === 0">
                        @for (p of produits(); track p.code) {
                            <option [value]="p.code" [selected]="p.code === typeCredit()">{{ p.libelle }}</option>
                        }
                    </select>
                    @if (produit(); as p) {
                        <p class="m-0 text-[13px] font-semibold leading-normal text-[#176B3A] bg-[#E8F2EB] rounded-lg px-3 py-2">{{ conditions() }}</p>
                    }
                </div>

                <div class="flex flex-col gap-1.5">
                    <label for="sim-montant" class="text-[15px] font-semibold">2. Montant (GNF)</label>
                    <input id="sim-montant" class="champ" type="text" inputmode="numeric" autocomplete="off" maxlength="17" [value]="montantTexte()" (input)="saisirMontant($any($event.target))" />
                    <p class="m-0 text-[13px] text-[#51625A]">Le montant accordé dépend de l'étude de votre dossier.</p>
                </div>

                <div class="grid grid-cols-2 gap-3">
                    <div class="flex flex-col justify-end gap-1.5">
                        <label for="sim-duree" class="text-[15px] font-semibold">3. Durée totale (mois)</label>
                        <input id="sim-duree" class="champ" type="text" inputmode="numeric" autocomplete="off" maxlength="2" [value]="duree()" (input)="saisirEntier($any($event.target), 'duree')" />
                    </div>
                    <div class="flex flex-col justify-end gap-1.5">
                        <label for="sim-differe" class="text-[15px] font-semibold">4. dont différé (mois)</label>
                        <input id="sim-differe" class="champ" type="text" inputmode="numeric" autocomplete="off" maxlength="2" placeholder="facultatif" [value]="differe()" (input)="saisirEntier($any($event.target), 'differe')" />
                    </div>
                </div>

                <button type="button" class="self-start min-h-[44px] p-0 text-[15px] font-semibold text-[#176B3A] bg-transparent border-0 cursor-pointer flex items-center gap-2" (click)="affiner.set(!affiner())" [attr.aria-expanded]="affiner()">
                    <svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                        <path d="M4 7h10M18 7h2M4 17h2M10 17h10"></path>
                        <circle cx="16" cy="7" r="2"></circle>
                        <circle cx="8" cy="17" r="2"></circle>
                    </svg>
                    {{ affiner() ? 'Masquer les réglages' : 'Affiner : rythme et date de mise en place' }}
                </button>

                @if (affiner()) {
                    <div class="grid grid-cols-1 sm:grid-cols-2 gap-3 bg-[#F6F8F4] rounded-[10px] p-3.5">
                        <div class="flex flex-col gap-1.5">
                            <label for="sim-rythme" class="text-sm font-semibold">Je rembourse</label>
                            <select id="sim-rythme" class="champ petit" (change)="rythme.set($any($event.target).value); modifie()">
                                @for (r of rythmes(); track r.code) {
                                    <option [value]="r.code" [selected]="r.code === rythme()">{{ r.libelle }}</option>
                                }
                            </select>
                        </div>
                        <div class="flex flex-col gap-1.5">
                            <label for="sim-date" class="text-sm font-semibold">Date de mise en place</label>
                            <input id="sim-date" class="champ petit" type="date" [value]="date()" [min]="dateMin" [max]="dateMax" (change)="date.set($any($event.target).value); modifie()" />
                        </div>
                    </div>
                }

                <div class="mt-auto flex flex-col gap-[18px]">
                <button type="submit" class="min-h-[52px] px-6 text-[17px] font-semibold text-white bg-[#176B3A] hover:bg-[#0F4F2A] border-0 rounded-lg cursor-pointer disabled:opacity-60 disabled:cursor-default" [disabled]="calcul() || produits().length === 0">
                    {{ calcul() ? 'Calcul en cours…' : 'Calculer ma simulation' }}
                </button>

                @if (perime() && !erreur()) {
                    <p class="m-0 text-sm text-[#7A4A12] bg-[#FBEFCF] rounded-lg px-3 py-2.5">Vous avez modifié la saisie : appuyez sur « Calculer ma simulation ».</p>
                }
                @if (erreur(); as e) {
                    <p role="alert" class="m-0 text-[15px] leading-normal text-[#8F2416] bg-[#FDF0EC] border border-[#F1C4BA] rounded-lg px-3 py-2.5">{{ e }}</p>
                }
                </div>
            </form>

            <!-- ============ LE RESULTAT ============ -->
            <section aria-live="polite" class="flex-[1.5_1_420px] min-w-0 bg-white border border-[#E2E7E1] rounded-[14px] overflow-hidden flex flex-col">
                @if (vue(); as v) {
                    <div class="bg-[#0C2E1E] px-7 py-[26px] flex flex-col gap-1.5" [class.opacity-60]="perime() || calcul()">
                        <p class="m-0 text-[13px] font-semibold tracking-[0.06em] uppercase text-[#F3C969]">Votre échéance</p>
                        <p class="titre m-0 text-[26px] sm:text-[34px] font-bold leading-[1.15] tracking-[-0.01em] text-white">{{ v.echeance }}</p>
                        <p class="m-0 text-base text-[#D5E4DA]">{{ v.echeanceSous }}</p>
                    </div>
                    <div class="flex-1 px-5 sm:px-7 pt-6 pb-7 flex flex-col gap-5" [class.opacity-60]="perime() || calcul()">
                        <div class="grid grid-cols-1 sm:grid-cols-2 gap-x-5 gap-y-[18px]">
                            <div class="border-t-[3px] border-[#F3C969] pt-2.5">
                                <p class="m-0 text-[13px] text-[#51625A]">Montant emprunté</p>
                                <p class="titre m-0 mt-0.5 text-[19px] font-bold">{{ v.montant }} GNF</p>
                            </div>
                            <div class="border-t-[3px] border-[#F3C969] pt-2.5">
                                <p class="m-0 text-[13px] text-[#51625A]">Frais retenus à l'ouverture</p>
                                <p class="titre m-0 mt-0.5 text-[19px] font-bold">{{ v.frais }} GNF</p>
                                <p class="m-0 mt-0.5 text-[13px] leading-[1.45] text-[#51625A]">{{ v.fraisDetail }}</p>
                            </div>
                            <div class="border-t-[3px] border-[#176B3A] pt-2.5">
                                <p class="m-0 text-[13px] text-[#51625A]">Vous recevez</p>
                                <p class="titre m-0 mt-0.5 text-[19px] font-bold">{{ v.net }} GNF</p>
                            </div>
                            <div class="border-t-[3px] border-[#176B3A] pt-2.5">
                                <p class="m-0 text-[13px] text-[#51625A]">Total des intérêts</p>
                                <p class="titre m-0 mt-0.5 text-[19px] font-bold">{{ v.interets }} GNF</p>
                            </div>
                            <div class="border-t-[3px] border-[#0C2E1E] pt-2.5">
                                <p class="m-0 text-[13px] text-[#51625A]">Total à rembourser</p>
                                <p class="titre m-0 mt-0.5 text-[19px] font-bold">{{ v.total }} GNF</p>
                            </div>
                            <div class="border-t-[3px] border-[#0C2E1E] pt-2.5">
                                <p class="m-0 text-[13px] text-[#51625A]">Coût du crédit (intérêts + frais)</p>
                                <p class="titre m-0 mt-0.5 text-[19px] font-bold">{{ v.cout }} GNF</p>
                            </div>
                        </div>

                        <p class="m-0 mt-auto text-[15px] leading-[1.55] border-t border-[#E2E7E1] pt-4">{{ v.phrase }}</p>
                    </div>
                } @else {
                    <div class="px-7 py-10 flex flex-col gap-2">
                        <h3 class="titre m-0 text-xl font-bold">{{ indisponible() ? 'Le simulateur est momentanément indisponible' : 'Votre simulation apparaîtra ici' }}</h3>
                        <p class="m-0 text-[15px] leading-[1.6] text-[#51625A]">
                            @if (indisponible()) {
                                Réessayez dans quelques instants, ou adressez-vous à un point de service.
                            } @else if (erreur()) {
                                Corrigez la saisie indiquée en rouge, puis relancez le calcul.
                            } @else {
                                Choisissez un crédit, un montant et une durée, puis appuyez sur « Calculer ma simulation ».
                            }
                        </p>
                        @if (indisponible()) {
                            <button type="button" class="self-start mt-2 min-h-[44px] px-4 text-[15px] font-semibold text-[#176B3A] bg-white border border-[#176B3A] rounded-lg cursor-pointer" (click)="charger()">Réessayer</button>
                        }
                    </div>
                }
            </section>
        </div>

        <!-- ============ L'ECHEANCIER, SUR TOUTE LA LARGEUR ============ -->
        @if (vue(); as v) {
            <section class="bg-white border border-[#E2E7E1] rounded-[14px] px-5 sm:px-7 py-6 flex flex-col gap-5" [class.opacity-60]="perime() || calcul()">
                <div class="flex flex-wrap items-center justify-between gap-x-6 gap-y-4">
                    <div class="flex flex-col gap-1 min-w-0">
                        <h3 class="titre m-0 text-xl font-bold">Échéancier détaillé</h3>
                        <p class="m-0 text-[15px] text-[#51625A]">{{ v.planResume }}</p>
                    </div>
                    <div class="flex flex-wrap gap-3">
                        <button type="button" class="min-h-[48px] px-5 text-base font-semibold text-[#176B3A] bg-white border border-[#176B3A] hover:bg-[#E8F2EB] rounded-lg cursor-pointer" (click)="plan.set(!plan())" [attr.aria-expanded]="plan()">
                            {{ plan() ? "Masquer l'échéancier" : "Voir l'échéancier" }}
                        </button>
                        <button type="button" class="min-h-[48px] px-5 inline-flex items-center gap-2 text-base font-semibold text-[#11211A] bg-white border border-[#A9B6AE] rounded-lg cursor-pointer" (click)="imprimer()">
                            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                                <path d="M7 8V3h10v5M7 17H4v-7h16v7h-3"></path>
                                <rect x="7" y="14" width="10" height="7"></rect>
                            </svg>
                            Imprimer
                        </button>
                        <a [routerLink]="['/digi-map']" class="min-h-[48px] px-5 inline-flex items-center gap-2 text-base font-semibold text-[#3D2609] bg-[#F3C969] hover:bg-[#EDBB4A] rounded-lg no-underline">
                            <svg width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                                <path d="M12 21s-7-6.2-7-11a7 7 0 0 1 14 0c0 4.8-7 11-7 11z"></path>
                                <circle cx="12" cy="10" r="2.5"></circle>
                            </svg>
                            Trouver un point de service
                        </a>
                    </div>
                </div>

                @if (plan()) {
                    <div class="overflow-x-auto border border-[#E2E7E1] rounded-[10px]">
                        <table class="w-full min-w-[520px] text-[15px]">
                            <thead>
                                <tr class="text-[#51625A] bg-[#F6F8F4]">
                                    <th scope="col" class="text-left px-4 py-2.5 font-semibold border-b border-[#E2E7E1]">N°</th>
                                    <th scope="col" class="text-left px-4 py-2.5 font-semibold border-b border-[#E2E7E1]">Date</th>
                                    <th scope="col" class="text-right px-4 py-2.5 font-semibold border-b border-[#E2E7E1]">Capital</th>
                                    <th scope="col" class="text-right px-4 py-2.5 font-semibold border-b border-[#E2E7E1]">Intérêts</th>
                                    <th scope="col" class="text-right px-4 py-2.5 font-semibold border-b border-[#E2E7E1]">À payer</th>
                                    <th scope="col" class="text-right px-4 py-2.5 font-semibold border-b border-[#E2E7E1]">Reste dû</th>
                                </tr>
                            </thead>
                            <tbody>
                                @for (l of v.lignes; track l.numero) {
                                    <tr>
                                        <th scope="row" class="text-left px-4 py-[9px] font-medium border-b border-[#EEF1EC]">{{ l.numero }}</th>
                                        <td class="px-4 py-[9px] border-b border-[#EEF1EC]">{{ l.date }}</td>
                                        <td class="text-right px-4 py-[9px] border-b border-[#EEF1EC]">{{ l.capital }}</td>
                                        <td class="text-right px-4 py-[9px] border-b border-[#EEF1EC]">{{ l.interet }}</td>
                                        <td class="text-right px-4 py-[9px] font-semibold border-b border-[#EEF1EC]">{{ l.montant }}</td>
                                        <td class="text-right px-4 py-[9px] text-[#51625A] border-b border-[#EEF1EC]">{{ l.reste }}</td>
                                    </tr>
                                }
                            </tbody>
                            <tfoot>
                                <tr class="bg-[#F6F8F4] font-bold">
                                    <th scope="row" class="text-left px-4 py-2.5 border-t border-[#E2E7E1]">Total</th>
                                    <td class="px-4 py-2.5 border-t border-[#E2E7E1]"></td>
                                    <td class="text-right px-4 py-2.5 border-t border-[#E2E7E1]">{{ v.montant }}</td>
                                    <td class="text-right px-4 py-2.5 border-t border-[#E2E7E1]">{{ v.interets }}</td>
                                    <td class="text-right px-4 py-2.5 border-t border-[#E2E7E1]">{{ v.total }}</td>
                                    <td class="px-4 py-2.5 border-t border-[#E2E7E1]"></td>
                                </tr>
                            </tfoot>
                        </table>
                    </div>
                }

                <p class="m-0 text-[13px] leading-[1.55] text-[#51625A]">
                    Simulation indicative, sans valeur d'engagement. Le montant, la durée et le taux définitifs sont fixés par votre agence après étude du dossier.
                </p>
            </section>
        }
        </div>
    `
})
export class SimulateurCreditPublicComponent implements OnInit {
    private readonly service = inject(SimulateurPublicService);
    private readonly destroyRef = inject(DestroyRef);

    readonly produits = signal<ProduitPublic[]>([]);
    readonly rythmes = signal<Rythme[]>([]);
    readonly produit = signal<ProduitPublic | null>(null);
    readonly conditions = signal('');

    readonly typeCredit = signal<number | null>(null);
    readonly montant = signal<number | null>(10_000_000);
    readonly montantTexte = signal(this.nombre(10_000_000));
    readonly duree = signal('12');
    readonly differe = signal('');
    readonly rythme = signal('ME');
    readonly date = signal(this.iso(new Date()));
    readonly dateMin = this.iso(new Date());
    readonly dateMax = this.iso(new Date(new Date().getFullYear() + 1, new Date().getMonth(), new Date().getDate()));

    readonly affiner = signal(false);
    readonly plan = signal(false);
    readonly calcul = signal(false);
    readonly perime = signal(false);
    readonly indisponible = signal(false);
    readonly erreur = signal<string | null>(null);
    readonly vue = signal<Vue | null>(null);

    ngOnInit() {
        this.charger();
    }

    charger() {
        this.indisponible.set(false);
        this.service
            .produits()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r) => {
                    const data = r.data as unknown as { produits?: ProduitPublic[]; rythmes?: { code: string; mois: number }[] };
                    this.produits.set(data.produits ?? []);
                    this.rythmes.set((data.rythmes ?? []).map((x) => ({ ...x, libelle: RYTHMES[x.mois] ?? `tous les ${x.mois} mois` })));
                    const premier = this.produits()[0];
                    if (!premier) {
                        this.indisponible.set(true);
                        return;
                    }
                    this.retenir(premier);
                    // Un premier résultat dès l'ouverture : le visiteur voit ce qu'il obtiendra
                    this.calculer();
                },
                error: () => this.indisponible.set(true)
            });
    }

    changerProduit(code: string) {
        const p = this.produits().find((x) => String(x.code) === String(code));
        if (!p) {
            return;
        }
        this.retenir(p);
        // La durée saisie ne doit pas dépasser celle du nouveau produit
        if ((parseInt(this.duree(), 10) || 0) > p.dureeMaxMois) {
            this.duree.set(String(p.dureeMaxMois));
        }
        this.modifie();
    }

    saisirMontant(champ: HTMLInputElement) {
        const chiffres = champ.value.replace(/\D/g, '').slice(0, 13);
        const valeur = chiffres ? parseInt(chiffres, 10) : null;
        this.montant.set(valeur);
        this.montantTexte.set(valeur == null ? '' : this.nombre(valeur));
        // Le champ est réécrit à la main : la valeur liée peut être inchangée alors que la saisie ne l'est pas
        champ.value = this.montantTexte();
        this.modifie();
    }

    saisirEntier(champ: HTMLInputElement, lequel: 'duree' | 'differe') {
        const chiffres = champ.value.replace(/\D/g, '').slice(0, 2);
        champ.value = chiffres;
        (lequel === 'duree' ? this.duree : this.differe).set(chiffres);
        this.modifie();
    }

    modifie() {
        this.erreur.set(null);
        if (this.vue()) {
            this.perime.set(true);
        }
    }

    calculer() {
        const p = this.produit();
        if (!p || this.calcul()) {
            return;
        }
        // Les refus évidents sont dits tout de suite ; le serveur refait tous les contrôles
        const montant = this.montant();
        const duree = parseInt(this.duree(), 10);
        const differe = this.differe() === '' ? 0 : parseInt(this.differe(), 10);
        if (!montant || montant < 1) {
            return this.refuser('Indiquez le montant que vous souhaitez emprunter.');
        }
        if (!duree || duree < 1 || duree > p.dureeMaxMois) {
            return this.refuser(`Pour ce crédit, la durée va de 1 à ${p.dureeMaxMois} mois.`);
        }
        if (differe >= duree) {
            return this.refuser('Le différé doit être plus court que la durée totale du crédit.');
        }
        const saisie: SaisiePublique = { typeCredit: p.code, montant, dureeMois: duree, differeMois: differe, rythme: this.rythme(), miseEnPlace: this.date() || this.dateMin };
        this.calcul.set(true);
        this.erreur.set(null);
        this.service
            .simuler(saisie)
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (r) => {
                    this.calcul.set(false);
                    this.perime.set(false);
                    this.vue.set(this.mettreEnForme((r.data as unknown as { simulation: any }).simulation, p));
                },
                error: (e: HttpErrorResponse) => {
                    this.calcul.set(false);
                    const message = e.status === 400 || e.status === 429 ? e.error?.message : null;
                    this.refuser(message || 'Le calcul n’a pas abouti. Réessayez dans quelques instants.');
                }
            });
    }

    imprimer() {
        const v = this.vue();
        if (!v) {
            return;
        }
        const h = (t: string) => (t ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
        const lignes = v.lignes.map((l) => `<tr><td>${l.numero}</td><td>${l.date}</td><td class="d">${l.capital}</td><td class="d">${l.interet}</td><td class="d"><b>${l.montant}</b></td><td class="d">${l.reste}</td></tr>`).join('');
        const html = `<!doctype html><html lang="fr"><head><meta charset="utf-8"><title>Simulation de crédit</title><style>
            body{font-family:Arial,Helvetica,sans-serif;font-size:12px;color:#111;margin:24px}
            h1{font-size:18px;margin:0 0 4px} .sous{color:#555;margin:0 0 16px}
            table{border-collapse:collapse;width:100%;margin-top:8px} th,td{border:1px solid #bbb;padding:4px 6px} th{background:#eee;text-align:left}
            .d{text-align:right} .cles td{border:none;padding:2px 12px 2px 0} .pied{margin-top:16px;color:#555;font-size:11px}
        </style></head><body>
            <h1>Crédit Rural de Guinée — simulation de crédit</h1>
            <p class="sous">Simulation indicative, sans valeur d'engagement — établie le ${this.jour(this.iso(new Date()))}</p>
            <table class="cles">
                <tr><td>Type de crédit</td><td><b>${h(v.produit)}</b></td><td>Durée</td><td>${h(v.duree)}</td></tr>
                <tr><td>Montant emprunté</td><td><b>${v.montant} GNF</b></td><td>Échéance</td><td><b>${h(v.echeance)}</b></td></tr>
                <tr><td>Frais retenus à l'ouverture</td><td>${v.frais} GNF</td><td>Vous recevez</td><td><b>${v.net} GNF</b></td></tr>
                <tr><td>Total des intérêts</td><td>${v.interets} GNF</td><td>Total à rembourser</td><td><b>${v.total} GNF</b></td></tr>
                <tr><td>Coût du crédit</td><td colspan="3">${v.cout} GNF (intérêts + frais : ${h(v.fraisDetail)})</td></tr>
            </table>
            <p>${h(v.phrase)}</p>
            <table><thead><tr><th>N°</th><th>Date</th><th class="d">Capital</th><th class="d">Intérêts</th><th class="d">À payer</th><th class="d">Reste dû</th></tr></thead><tbody>${lignes}</tbody></table>
            <p class="pied">Le montant, la durée et le taux définitifs sont fixés par votre agence après étude du dossier. Cette simulation ne vaut ni accord ni engagement du Crédit Rural de Guinée.</p>
        </body></html>`;
        const fenetre = window.open('', '_blank', 'width=900,height=700');
        if (!fenetre) {
            return;
        }
        fenetre.document.write(html);
        fenetre.document.close();
        fenetre.focus();
        fenetre.print();
    }

    // ------------------------------------------------------------------ interne

    private retenir(p: ProduitPublic) {
        this.produit.set(p);
        this.typeCredit.set(p.code);
        this.conditions.set(`${this.decimal(p.tauxMensuel)} % par mois · frais ${p.frais} · jusqu’à ${p.dureeMaxMois} mois`);
    }

    private refuser(message: string) {
        this.erreur.set(message);
        this.vue.set(null);
        this.perime.set(false);
    }

    private mettreEnForme(s: any, p: ProduitPublic): Vue {
        const lignes: any[] = s.lignes ?? [];
        const n = lignes.length;
        const premier = lignes[0]?.montant ?? 0;
        const dernier = lignes[n - 1]?.montant ?? 0;
        const rythme = RYTHMES[s.moisParPeriode] ?? `tous les ${s.moisParPeriode} mois`;
        let echeance: string;
        let sous: string;
        if (n === 1) {
            echeance = `${this.nombre(premier)} GNF`;
            sous = `en une seule fois, le ${this.jour(lignes[0].dateEcheance)}`;
        } else if (Math.abs(premier - dernier) <= n + 1) {
            echeance = `${this.nombre(premier)} GNF`;
            sous = `${rythme}, pendant ${n} échéances`;
        } else {
            echeance = `de ${this.nombre(premier)} à ${this.nombre(dernier)} GNF`;
            sous = s.numeroEcheanceMax === 1 ? `${rythme}, ${n} échéances : la première est la plus élevée` : `${rythme}, ${n} échéances : la plus élevée est de ${this.nombre(s.echeanceMax)} GNF`;
        }
        const parCategorie = (c: string) => ((s.frais ?? []) as any[]).filter((f) => f.categorie === c).reduce((t, f) => t + f.montant, 0);
        const gestion = parCategorie('GESTION');
        const solidarite = parCategorie('SOLIDARITE');
        const detail = [gestion ? `frais de gestion ${this.nombre(gestion)}` : '', solidarite ? `fonds de solidarité ${this.nombre(solidarite)}` : ''].filter(Boolean).join(' · ');
        const dates = n === 1 ? `Remboursement le ${this.jour(lignes[0].dateEcheance)}.` : `Première échéance le ${this.jour(s.datePremiereEcheance)}, dernière le ${this.jour(s.dateDerniereEcheance)}.`;
        return {
            produit: s.libelleProduit ?? p.libelle,
            echeance,
            echeanceSous: sous,
            montant: this.nombre(s.montant),
            frais: this.nombre(s.totalFrais ?? 0),
            fraisDetail: detail,
            net: this.nombre(s.montantNet ?? s.montant),
            interets: this.nombre(s.totalInterets),
            total: this.nombre(s.totalARembourser),
            cout: this.nombre(s.coutTotal ?? s.totalInterets),
            phrase: `${MODES[s.mode] ?? ''} Taux appliqué : ${this.decimal(s.tauxMensuel)} % par mois. ${dates}`.trim(),
            duree: `${s.dureeMois} mois${s.differeMois > 0 ? `, dont ${s.differeMois} de différé` : ''}`,
            planResume: n === 1 ? `Une seule échéance, le ${this.jour(lignes[0].dateEcheance)}` : `${n} échéances, du ${this.jour(s.datePremiereEcheance)} au ${this.jour(s.dateDerniereEcheance)}`,
            lignes: lignes.map((l) => ({
                numero: l.numero,
                date: this.jour(l.dateEcheance),
                capital: this.nombre(l.capital),
                interet: this.nombre(l.interet),
                montant: this.nombre(l.montant),
                reste: this.nombre(l.capitalRestantApres)
            }))
        };
    }

    /** 1 133 333 : espaces ordinaires, pour que le champ de saisie se relise et se corrige sans surprise. */
    private nombre(v: number): string {
        return Math.round(v ?? 0)
            .toString()
            .replace(/\B(?=(\d{3})+(?!\d))/g, ' ');
    }

    private decimal(v: number): string {
        return String(Math.round((v ?? 0) * 100) / 100).replace('.', ',');
    }

    private iso(d: Date): string {
        return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, '0')}-${String(d.getDate()).padStart(2, '0')}`;
    }

    private jour(iso: string | null | undefined): string {
        const [a, m, j] = (iso ?? '').slice(0, 10).split('-');
        return a && m && j ? `${j}/${m}/${a}` : '';
    }
}
