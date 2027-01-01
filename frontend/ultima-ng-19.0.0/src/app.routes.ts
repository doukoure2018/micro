import { Routes } from '@angular/router';
import { AppLayout } from '@/layout/components/app.layout';
import { AuthGuard } from '@/service/auth.guard';
import { ContactsObligatoiresGuard } from '@/service/contacts-obligatoires.guard';

export const appRoutes: Routes = [
    {
        path: '',
        pathMatch: 'full',
        loadComponent: () => import('@/pages/home/home.component').then((c) => c.HomeComponent)
    },
    {
        path: '',
        component: AppLayout,
        canActivate: [AuthGuard], // Add AuthGuard to protect these routes
        children: [
            {
                path: '',
                redirectTo: '/dashboards',
                pathMatch: 'full'
            },
            {
                path: 'dashboards',
                data: { breadcrumb: 'Dashboard' },
                // Contacts en echec : l'utilisateur est conduit a « Mon profil » et n'en sort
                // qu'une fois son adresse et son numero verifies (V174).
                canActivate: [ContactsObligatoiresGuard],
                loadChildren: () => import('@/pages/dashboard/dashboard.routes')
            },
            {
                path: 'uikit',
                data: { breadcrumb: 'UI Kit' },
                loadChildren: () => import('@/pages/uikit/uikit.routes')
            },
            {
                path: 'documentation',
                data: { breadcrumb: 'Documentation' },
                loadComponent: () => import('@/pages/documentation/documentation').then((c) => c.Documentation)
            },
            {
                path: 'pages',
                data: { breadcrumb: 'Pages' },
                loadChildren: () => import('@/pages/pages.routes')
            },
            {
                path: 'apps',
                data: { breadcrumb: 'Apps' },
                loadChildren: () => import('./app/apps/apps.routes')
            },
            {
                path: 'ecommerce',
                data: { breadcrumb: 'E-Commerce' },
                loadChildren: () => import('@/pages/ecommerce/ecommerce.routes')
            },
            {
                path: 'blocks',
                data: { breadcrumb: 'Prime Blocks' },
                loadChildren: () => import('@/pages/blocks/blocks.routes')
            },
            {
                path: 'profile',
                data: { breadcrumb: 'User Management' },
                loadChildren: () => import('@/pages/usermanagement/usermanagement.routes')
            }
        ]
    },
    { path: '', loadComponent: () => import('@/pages/home/home.component').then((c) => c.HomeComponent) },
    { path: 'auth', loadChildren: () => import('@/pages/auth/auth.routes') },
    // En production, tout chargement direct sous /auth va au serveur d'autorisation : la page de
    // connexion a donc besoin d'une adresse hors de /auth pour ouvrir « Mot de passe oublié ».
    { path: 'mot-de-passe-oublie', loadComponent: () => import('@/pages/auth/forgotpassword/forgotpassword.component').then((c) => c.ForgotpasswordComponent) },
    {
        path: 'remontee-arrete-caisse',
        loadComponent: () => import('@/pages/public/remontee-arrete-caisse/remontee-arrete-caisse.component').then((c) => c.RemonteeArreteCaisseComponent)
    },
    {
        path: 'remontee-carte-prepaid',
        loadComponent: () => import('@/pages/public/remontee-carte-prepaid/remontee-carte-prepaid.component').then((c) => c.RemonteeCartePrepaidComponent)
    },
    {
        path: 'digi-map',
        loadComponent: () => import('@/pages/public/digi-map/digi-map.component').then((c) => c.DigiMapComponent)
    },
    {
        path: 'ajout-point',
        loadComponent: () => import('@/pages/public/ajout-point/ajout-point.component').then((c) => c.AjoutPointComponent)
    },
    {
        // Page publique : téléchargement de l'application mobile des agents (V246)
        path: 'application-mobile',
        loadComponent: () => import('@/pages/public/application-mobile/application-mobile.component').then((c) => c.ApplicationMobileComponent)
    },
    {
        // Page publique : le simulateur de crédit seul (il est aussi dans la page de garde)
        path: 'simulateur',
        loadComponent: () => import('@/pages/public/simulateur-credit/simulateur-credit-page.component').then((c) => c.SimulateurCreditPageComponent)
    },
    {
        path: 'landing',
        loadComponent: () => import('@/pages/landing/landing').then((c) => c.Landing)
    },
    {
        path: 'notfound',
        loadComponent: () => import('@/pages/notfound/notfound').then((c) => c.Notfound)
    },
    { path: '**', redirectTo: '/notfound' }
];
