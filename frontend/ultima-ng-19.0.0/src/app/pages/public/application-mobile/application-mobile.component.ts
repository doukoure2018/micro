import { VersionMobilePublique } from '@/interface/application-mobile';
import { ApplicationMobileService } from '@/service/application-mobile.service';
import { CommonModule } from '@angular/common';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterModule } from '@angular/router';
import * as QRCode from 'qrcode';

/**
 * Page PUBLIQUE (sans connexion) : télécharger l'application mobile des agents de crédit.
 *
 * C'est le canal de diffusion de l'APK. Un agent y arrive par un lien reçu ou par le QR code
 * affiché ici même sur un poste de l'agence : il touche le bouton, le navigateur de son
 * téléphone télécharge le fichier, la notice le guide pour l'installer.
 *
 * Le bouton est un lien direct vers le fichier, pas un appel du client HTTP : c'est le
 * navigateur du téléphone qui gère le téléchargement, sa reprise après une coupure et
 * l'ouverture de l'installateur.
 */
@Component({
    selector: 'app-application-mobile',
    standalone: true,
    imports: [CommonModule, RouterModule],
    styles: `
        .page {
            font-family: Figtree, Lato, 'Helvetica Neue', sans-serif;
            -webkit-font-smoothing: antialiased;
        }
        .page h1,
        .page h2,
        .page h3 {
            font-family: Archivo, Lato, 'Helvetica Neue', sans-serif;
        }
        .eyebrow {
            font-size: 0.75rem;
            font-weight: 600;
            letter-spacing: 0.14em;
            text-transform: uppercase;
            color: #176b3a;
        }
        @media print {
            .hors-impression {
                display: none !important;
            }
        }
    `,
    template: `
        <div class="page min-h-screen bg-white text-[#11211A] text-[17px] leading-relaxed">
            <header class="border-b border-[#E2E7E1]">
                <div class="max-w-[1100px] mx-auto px-5 sm:px-6 lg:px-10 min-h-[76px] flex items-center gap-5">
                    <a [routerLink]="['/']" class="flex items-center shrink-0">
                        <img src="/layout/images/logo/digi-credit.png" alt="Digi-Crédit — Crédit Rural de Guinée" class="h-[34px] w-auto block" />
                    </a>
                    <a [routerLink]="['/']" class="hors-impression ml-auto text-[15px] font-medium text-[#51625A] hover:text-[#176B3A]">Retour à l'accueil</a>
                </div>
            </header>

            <main class="max-w-[1100px] mx-auto px-5 sm:px-6 lg:px-10 py-10 lg:py-16">
                <div class="grid grid-cols-1 lg:grid-cols-[1.15fr_0.85fr] gap-10 lg:gap-16 items-start">
                    <!-- Le téléchargement -->
                    <section>
                        <p class="eyebrow mb-4">Application mobile · Android</p>
                        <h1 class="text-[2rem] lg:text-[2.6rem] font-semibold leading-[1.12] tracking-[-0.015em] mb-5">Installer Digi-CRG sur son téléphone</h1>
                        <p class="text-[#51625A] mb-8 max-w-[540px]">L'application des agents de crédit : le portefeuille à suivre, les visites de recouvrement et les alertes, même sans réseau. Elle s'utilise avec votre compte Digi-CRG habituel.</p>

                        @if (chargement()) {
                            <p class="text-[#51625A]">Recherche de la version disponible…</p>
                        } @else {
                        @if (version(); as v) {
                            <a [href]="lienApk" class="hors-impression inline-flex items-center gap-3 text-[17px] font-semibold text-white bg-[#176B3A] hover:bg-[#0F4F2A] rounded-md px-7 py-4 no-underline">
                                <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">
                                    <path d="M12 4v11"></path>
                                    <path d="M7 11l5 5 5-5"></path>
                                    <path d="M5 20h14"></path>
                                </svg>
                                Télécharger l'application
                            </a>
                            <p class="mt-4 text-[15px] text-[#51625A]">
                                Version <strong class="text-[#11211A] font-semibold">{{ v.versionNom }}</strong> · {{ enMo(v.taille) }} Mo · mise en ligne le {{ v.miseEnLigneAt | date: 'dd/MM/yyyy' }}
                            </p>
                            @if (v.notes) {
                                <div class="mt-6 border-l-2 border-[#176B3A] pl-4 max-w-[540px]">
                                    <h2 class="text-[15px] font-semibold mb-1">Dans cette version</h2>
                                    <p class="text-[15px] text-[#51625A] whitespace-pre-line m-0">{{ v.notes }}</p>
                                </div>
                            }
                        } @else {
                            <div class="border border-[#E2E7E1] rounded-xl bg-[#F6F8F5] p-6 max-w-[540px]">
                                <h2 class="text-[17px] font-semibold mb-1">Aucune version n'est en ligne pour le moment</h2>
                                <p class="text-[15px] text-[#51625A] m-0">{{ erreur() || "L'application sera proposée ici dès sa mise en ligne. Revenez un peu plus tard, ou rapprochez-vous de la DSIG." }}</p>
                            </div>
                        }
                        }
                    </section>

                    <!-- Le QR code : pour passer d'un poste de l'agence au téléphone -->
                    <aside class="border border-[#CFE1D5] rounded-xl bg-[#F2F7F3] p-6 lg:p-7 text-center">
                        @if (qr(); as image) {
                            <img [src]="image" alt="QR code de cette page" class="mx-auto w-[210px] h-[210px] rounded-lg bg-white p-2 border border-[#CFE1D5]" />
                        }
                        <h2 class="text-[17px] font-semibold mt-5 mb-1">Vous êtes sur un ordinateur ?</h2>
                        <p class="text-[15px] text-[#51625A] m-0">Ouvrez l'appareil photo du téléphone et visez ce code : il mène à cette page.</p>
                        <p class="mt-3 text-[14px] text-[#176B3A] font-semibold break-all m-0">{{ adresse }}</p>
                        <button type="button" class="hors-impression mt-4 text-[14px] font-medium text-[#51625A] underline hover:text-[#176B3A]" (click)="imprimer()">Imprimer pour l'afficher en agence</button>
                    </aside>
                </div>

                <!-- La notice -->
                <section class="mt-14 lg:mt-20">
                    <h2 class="text-[1.5rem] lg:text-[1.9rem] font-semibold tracking-[-0.01em] mb-8">L'installation en trois étapes</h2>
                    <ol class="grid grid-cols-1 md:grid-cols-3 gap-8 list-none p-0 m-0">
                        <li class="border-t-2 border-[#176B3A] pt-4">
                            <div class="text-[13px] font-semibold text-[#176B3A] mb-1">Étape 1</div>
                            <h3 class="text-[17px] font-semibold mb-2">Télécharger</h3>
                            <p class="text-[15px] text-[#51625A] m-0">Touchez « Télécharger l'application ». Si le navigateur prévient que ce type de fichier peut être dangereux, choisissez « Télécharger quand même » : le fichier vient de la plateforme du Crédit Rural.</p>
                        </li>
                        <li class="border-t-2 border-[#176B3A] pt-4">
                            <div class="text-[13px] font-semibold text-[#176B3A] mb-1">Étape 2</div>
                            <h3 class="text-[17px] font-semibold mb-2">Autoriser l'installation</h3>
                            <p class="text-[15px] text-[#51625A] m-0">Ouvrez le fichier téléchargé. La première fois, le téléphone demande d'autoriser le navigateur à installer des applications : touchez « Paramètres », activez « Autoriser cette source », puis revenez en arrière.</p>
                        </li>
                        <li class="border-t-2 border-[#176B3A] pt-4">
                            <div class="text-[13px] font-semibold text-[#176B3A] mb-1">Étape 3</div>
                            <h3 class="text-[17px] font-semibold mb-2">Installer et se connecter</h3>
                            <p class="text-[15px] text-[#51625A] m-0">Touchez « Installer », puis ouvrez Digi-CRG. Connectez-vous avec votre adresse et votre mot de passe habituels, puis choisissez votre code PIN.</p>
                        </li>
                    </ol>

                    <div class="mt-10 grid grid-cols-1 md:grid-cols-2 gap-6">
                        <div class="border border-[#E2E7E1] rounded-xl p-5">
                            <h3 class="text-[16px] font-semibold mb-1">Pour une mise à jour</h3>
                            <p class="text-[15px] text-[#51625A] m-0">Téléchargez la nouvelle version et installez-la par-dessus l'ancienne. Ne désinstallez pas l'application : vous perdriez les visites saisies qui ne sont pas encore synchronisées.</p>
                        </div>
                        <div class="border border-[#E2E7E1] rounded-xl p-5">
                            <h3 class="text-[16px] font-semibold mb-1">En cas de difficulté</h3>
                            <p class="text-[15px] text-[#51625A] m-0">Vérifiez qu'il reste de la place sur le téléphone et que la connexion tient jusqu'au bout du téléchargement. L'application fonctionne sur les téléphones Android ; elle n'est pas encore proposée sur iPhone.</p>
                        </div>
                    </div>
                </section>
            </main>
        </div>
    `
})
export class ApplicationMobileComponent implements OnInit {
    private readonly service = inject(ApplicationMobileService);
    private readonly destroyRef = inject(DestroyRef);

    readonly lienApk = this.service.lienApk;
    /** L'adresse de cette page, celle que porte le QR code. */
    readonly adresse = `${window.location.origin}/application-mobile`;

    chargement = signal(true);
    version = signal<VersionMobilePublique | null>(null);
    erreur = signal<string | null>(null);
    qr = signal<string | null>(null);

    ngOnInit(): void {
        QRCode.toDataURL(this.adresse, { width: 420, margin: 1, errorCorrectionLevel: 'M', color: { dark: '#11211A', light: '#FFFFFF' } })
            .then((image) => this.qr.set(image))
            .catch(() => this.qr.set(null));

        this.service
            .versionEnLigne()
            .pipe(takeUntilDestroyed(this.destroyRef))
            .subscribe({
                next: (reponse) => {
                    const donnees = reponse.data as any;
                    this.version.set(donnees?.disponible ? (donnees.version as VersionMobilePublique) : null);
                    this.chargement.set(false);
                },
                error: () => {
                    this.erreur.set('La plateforme ne répond pas pour le moment. Réessayez dans quelques minutes.');
                    this.chargement.set(false);
                }
            });
    }

    enMo(octets: number): string {
        return (octets / (1024 * 1024)).toFixed(0);
    }

    imprimer(): void {
        window.print();
    }
}
