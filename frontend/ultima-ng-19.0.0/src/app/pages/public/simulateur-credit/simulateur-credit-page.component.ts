import { Component } from '@angular/core';
import { RouterModule } from '@angular/router';
import { SimulateurCreditPublicComponent } from './simulateur-credit-public.component';

/**
 * Page PUBLIQUE (sans connexion) : le simulateur de crédit seul, à l'adresse /simulateur.
 * C'est l'adresse à donner sur une affiche, dans un SMS ou par un agent au guichet.
 */
@Component({
    selector: 'app-simulateur-credit-page',
    standalone: true,
    imports: [RouterModule, SimulateurCreditPublicComponent],
    styles: `
        .page {
            font-family: Figtree, Lato, 'Helvetica Neue', sans-serif;
            -webkit-font-smoothing: antialiased;
        }
        .page h1 {
            font-family: Archivo, Lato, 'Helvetica Neue', sans-serif;
        }
    `,
    template: `
        <div class="page min-h-screen bg-[#F6F8F4] text-[#11211A] text-[17px] leading-relaxed">
            <header class="bg-white border-b border-[#E2E7E1]">
                <div class="max-w-[1200px] mx-auto px-5 sm:px-6 lg:px-10 min-h-[72px] flex items-center gap-5">
                    <a [routerLink]="['/']" class="flex items-center shrink-0">
                        <img src="/layout/images/logo/digi-credit.png" alt="Digi-Crédit — Crédit Rural de Guinée" class="h-[34px] w-auto block" [attr.draggable]="false" />
                    </a>
                    <a [routerLink]="['/']" class="ml-auto text-[15px] font-semibold text-[#176B3A] hover:text-[#0F4F2A] py-2.5 no-underline">Retour à l'accueil</a>
                </div>
            </header>
            <main class="max-w-[1200px] mx-auto px-5 sm:px-6 lg:px-10 py-10 lg:py-14 flex flex-col gap-8">
                <div class="flex flex-col gap-3 max-w-[720px]">
                    <p class="m-0 text-[13px] font-semibold tracking-[0.1em] uppercase text-[#176B3A]">Crédit Rural de Guinée</p>
                    <h1 class="m-0 text-[1.75rem] lg:text-[2.25rem] font-bold leading-[1.15] tracking-[-0.02em]">Simulez votre crédit en quatre saisies</h1>
                    <p class="m-0 text-[17px] leading-[1.6] text-[#51625A]">Choisissez un crédit, un montant et une durée : vous voyez ce que vous rembourserez, ce que vous recevrez, et à quelles dates. Sans compte et sans engagement.</p>
                </div>
                <app-simulateur-credit-public></app-simulateur-credit-public>
            </main>
        </div>
    `
})
export class SimulateurCreditPageComponent {}
