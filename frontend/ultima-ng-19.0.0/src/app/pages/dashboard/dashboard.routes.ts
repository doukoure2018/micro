import { HabilitationGuard } from '@/service/habilitation.guard';
import { Routes } from '@angular/router';
import { RapprochementCutoffGuard } from '@/service/rapprochement-cutoff.guard';
import { AgentCreditGuard } from '@/service/agent-credit.guard';
import { AgentAccueilGuard } from '@/service/agent-accueil.guard';
import { DaAgentCreditGuard } from '@/service/da-agent-credit.guard';

export default [
    {
        path: '',
        data: { breadcrumb: 'Home' },
        loadComponent: () => import('./home/home.component').then((c) => c.HomeComponent)
    },
    {
        path: 'home',
        redirectTo: '',
        pathMatch: 'full'
    },
    {
        path: 'mon-profil',
        data: { breadcrumb: 'Mon profil' },
        loadComponent: () => import('./profil/mon-profil.component').then((c) => c.MonProfilComponent)
    },
    {
        path: 'contacts-equipe',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Contacts des agents', rubriques: ['CONTACTS_AGENTS', 'AUDIT_ACCES'] },
        loadComponent: () => import('./profil/contacts-equipe.component').then((c) => c.ContactsEquipeComponent)
    },
    {
        path: 'admin',
        data: { breadcrumb: 'Administrateur ' },
        loadComponent: () => import('./admin/admin.component').then((c) => c.AdminComponent)
    },
    {
        path: 'stock',
        data: { breadcrumb: 'Gestion de Stock' },
        loadComponent: () => import('./agent-credit/stock-cmd/stock-cmd.component').then((c) => c.StockCmdComponent)
    },
    {
        path: 'rapprochement-caisse',
        data: { breadcrumb: 'Rapprochement Caisse' },
        canActivate: [RapprochementCutoffGuard],
        loadComponent: () => import('./agent-credit/rapprochement-caisse/rapprochement-caisse.component').then((c) => c.RapprochementCaisseComponent)
    },
    {
        path: 'correction-physique',
        data: { breadcrumb: 'Correction Physique' },
        loadComponent: () => import('./agent-credit/correction-physique/correction-physique.component').then((c) => c.CorrectionPhysiqueComponent)
    },
    {
        path: 'situation-stock',
        data: { breadcrumb: 'Situation Stock' },
        loadComponent: () => import('./admin/de/situation-stock/situation-stock.component').then((c) => c.SituationStockComponent)
    },
    {
        path: 'credits-valides-de',
        data: { breadcrumb: 'Crédits validés' },
        loadComponent: () => import('./admin/de/credits-valides-de/credits-valides-de.component').then((c) => c.CreditsValidesDeComponent)
    },
    {
        path: 'dg-vue-de',
        data: { breadcrumb: 'Suivi DE — Vue DG' },
        loadComponent: () => import('./admin/dg/vue-de/vue-de.component').then((c) => c.DgVueDeComponent)
    },
    {
        path: 'suivi-credits-reseau',
        data: { breadcrumb: 'Suivi des crédits de mon réseau' },
        loadComponent: () => import('./admin/reseau/suivi-credits-reseau/suivi-credits-reseau.component').then((c) => c.SuiviCreditsReseauComponent)
    },
    {
        // Les credits deja octroyes : synthese delegation -> agence -> point de service, puis
        // la situation de chaque dossier dans SAF. Le perimetre est impose par le serveur
        // depuis le compte connecte, pas par l'ecran.
        path: 'credits-octroyes',
        data: { breadcrumb: 'Crédits octroyés' },
        loadComponent: () => import('./reseau/credits-octroyes/credits-octroyes.component').then((c) => c.CreditsOctroyesComponent)
    },
    {
        // Simulateur de credit (lot 1) : simulation libre, sans dossier ni ecriture. Le serveur
        // refuse les profils autres que l'accueil, l'agent de credit, le DA, le DR et la DE.
        path: 'simulateur-credit',
        data: { breadcrumb: 'Simulateur de crédit' },
        loadComponent: () => import('./credit/simulateur-credit/simulateur-credit.component').then((c) => c.SimulateurCreditComponent)
    },
    {
        path: 'credits-a-valider-dg',
        data: { breadcrumb: 'Crédits à valider (DG)' },
        loadComponent: () => import('./admin/dg/credits-a-valider-dg/credits-a-valider-dg.component').then((c) => c.CreditsAValiderDgComponent)
    },
    {
        path: 'rejets-dg-a-confirmer',
        data: { breadcrumb: 'Rejets DG à confirmer' },
        loadComponent: () => import('./admin/de/rejets-dg-a-confirmer/rejets-dg-a-confirmer.component').then((c) => c.RejetsDgAConfirmerComponent)
    },
    {
        path: 'stock',
        data: { breadcrumb: 'Gestion de Stock' },
        loadComponent: () => import('./agent-credit/stock-cmd/stock-cmd.component').then((c) => c.StockCmdComponent)
    },
    {
        path: 'correction-en-attente',
        data: { breadcrumb: 'Verification Avant et Apres et Mise à jour' },
        loadComponent: () => import('./agent-credit/correction-en-attente/correction-en-attente.component').then((c) => c.CorrectionEnAttenteComponent)
    },
    {
        path: 'update-correction-rejet/:codCliente',
        data: { breadcrumb: 'Correction Rejet' },
        loadComponent: () => import('./agent-credit/update-correction-rejet/update-correction-rejet.component').then((c) => c.UpdateCorrectionRejetComponent)
    },
    {
        path: 'correction-en-attente/detail/:codCliente',
        data: { breadcrumb: 'Verification Avant et Apres et Mise à jour' },
        loadComponent: () => import('./agent-credit/correction-en-attente/update-correction-personne-physique/update-correction-personne-physique.component').then((c) => c.UpdateCorrectionPersonnePhysiqueComponent)
    },
    {
        path: 'portefeuille-saf',
        data: { breadcrumb: 'Portefeuille crédits SAF' },
        loadComponent: () => import('./portefeuille/portefeuille-saf.component').then((c) => c.PortefeuilleSafComponent)
    },
    {
        path: 'reclamations',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Réclamations du terrain', rubrique: 'RECLAMATIONS' },
        loadComponent: () => import('./reclamations/reclamations.component').then((c) => c.ReclamationsComponent)
    },
    {
        path: 'audit/decisions',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Journal des décisions', rubrique: 'AUDIT_CREDIT' },
        loadComponent: () => import('./audit/audit-decisions.component').then((c) => c.AuditDecisionsComponent)
    },
    {
        path: 'audit/annulations',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Annulations et sorties de dossiers', rubrique: 'AUDIT_CREDIT' },
        loadComponent: () => import('./audit/audit-annulations.component').then((c) => c.AuditAnnulationsComponent)
    },
    {
        path: 'audit/numeros-membre',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Corrections de numéro de membre', rubrique: 'AUDIT_CREDIT' },
        loadComponent: () => import('./audit/audit-numeros-membre.component').then((c) => c.AuditNumerosMembreComponent)
    },
    {
        path: 'audit/comptes',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Comptes et habilitations', rubrique: 'AUDIT_ACCES' },
        loadComponent: () => import('./audit/audit-comptes.component').then((c) => c.AuditComptesComponent)
    },
    {
        path: 'audit/actions',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Actions sensibles', rubriques: ['AUDIT_CREDIT', 'AUDIT_ACCES'] },
        loadComponent: () => import('./audit/audit-actions.component').then((c) => c.AuditActionsComponent)
    },
    {
        path: 'audit/delais',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Délais et dérogations', rubrique: 'AUDIT_CREDIT' },
        loadComponent: () => import('./audit/audit-delais.component').then((c) => c.AuditDelaisComponent)
    },
    {
        path: 'score-confiance',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Classes de confiance', rubriques: ['PORTEFEUILLE_RISQUE', 'AUDIT_PORTEFEUILLE'] },
        loadComponent: () => import('./portefeuille/score-confiance-portefeuille.component').then((c) => c.ScoreConfiancePortefeuilleComponent)
    },
    {
        path: 'portefeuille-risque',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Portefeuille à risque', rubriques: ['PORTEFEUILLE_RISQUE', 'AUDIT_PORTEFEUILLE'] },
        loadComponent: () => import('./portefeuille/portefeuille-risque.component').then((c) => c.PortefeuilleRisqueComponent)
    },
    {
        path: 'portefeuille-affectation',
        data: { breadcrumb: 'Portefeuille par agent' },
        loadComponent: () => import('./portefeuille/portefeuille-affectation.component').then((c) => c.PortefeuilleAffectationComponent)
    },
    {
        path: 'portefeuille-contentieux',
        data: { breadcrumb: 'Dossiers au contentieux' },
        loadComponent: () => import('./portefeuille/portefeuille-contentieux.component').then((c) => c.PortefeuilleContentieuxComponent)
    },
    {
        path: 'membres-saf',
        data: { breadcrumb: 'Membres et SAF' },
        loadComponent: () => import('./membres-saf/membres-saf.component').then((c) => c.MembresSafComponent)
    },
    {
        path: 'habilitations',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Habilitations par département', exigeReglage: true },
        loadComponent: () => import('./habilitations/habilitations.component').then((c) => c.HabilitationsComponent)
    },
    {
        path: 'credits-negatifs',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Crédits négatifs', rubriques: ['CREDITS_NEGATIFS', 'AUDIT_CAISSE'] },
        loadComponent: () => import('./credits-negatifs/credits-negatifs.component').then((c) => c.CreditsNegatifsComponent)
    },
    {
        path: 'comptes-mal-adosses',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Comptes mal adossés', rubriques: ['CREDITS_NEGATIFS', 'AUDIT_CAISSE'] },
        loadComponent: () => import('./comptes-mal-adosses/comptes-mal-adosses.component').then((c) => c.ComptesMalAdossesComponent)
    },
    {
        path: 'credits-clotures-reste-du',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Crédits clôturés avec reste dû', rubriques: ['CREDITS_NEGATIFS', 'AUDIT_CAISSE'] },
        loadComponent: () => import('./credits-clotures-reste-du/credits-clotures-reste-du.component').then((c) => c.CreditsCloturesResteDuComponent)
    },
    {
        // Second volet du même journal (V244) : le même écran, borné aux crédits vivants.
        path: 'credits-sans-echeancier',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Crédits vivants sans échéancier', rubriques: ['CREDITS_NEGATIFS', 'AUDIT_CAISSE'], volet: 'SANS_ECHEANCIER' },
        loadComponent: () => import('./credits-clotures-reste-du/credits-clotures-reste-du.component').then((c) => c.CreditsCloturesResteDuComponent)
    },
    {
        // Troisième volet du même journal (V245) : le même écran, borné aux crédits clos dont le capital n'est pas encaissé.
        path: 'credits-clos-capital-non-encaisse',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Crédits clos, capital non encaissé', rubriques: ['CREDITS_NEGATIFS', 'AUDIT_CAISSE'], volet: 'CAPITAL_NON_ENCAISSE' },
        loadComponent: () => import('./credits-clotures-reste-du/credits-clotures-reste-du.component').then((c) => c.CreditsCloturesResteDuComponent)
    },
    {
        // Reconstitution du plan d'un crédit de SAF (lot 1 : aperçu, aucune écriture). Pas de rubrique :
        // le serveur réserve l'écran à l'équipe opérationnelle de la DSIG, et la page le dit aux autres.
        path: 'reconstitution-plan',
        data: { breadcrumb: 'Reconstitution du plan' },
        loadComponent: () => import('./reconstitution-plan/reconstitution-plan.component').then((c) => c.ReconstitutionPlanComponent)
    },
    {
        path: 'comptes-hors-agence',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Comptes hors agence', rubriques: ['CREDITS_NEGATIFS', 'AUDIT_CAISSE'] },
        loadComponent: () => import('./comptes-hors-agence/comptes-hors-agence.component').then((c) => c.ComptesHorsAgenceComponent)
    },
    {
        path: 'membres-anomalie',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Membres en anomalie', rubriques: ['ANOMALIES_MEMBRES', 'ANOMALIES_MEMBRES_SUIVI', 'AUDIT_CLIENTELE'] },
        loadComponent: () => import('./membres-anomalie/membres-anomalie.component').then((c) => c.MembresAnomalieComponent)
    },
    {
        path: 'evolution-ecarts',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Évolution des écarts', rubriques: ['EVOLUTION_ECARTS', 'AUDIT_CAISSE'] },
        loadComponent: () => import('./evolution-ecarts/evolution-ecarts.component').then((c) => c.EvolutionEcartsComponent)
    },
    {
        path: 'synthese-direction',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Synthèse de direction', rubrique: 'SYNTHESE_DIRECTION' },
        loadComponent: () => import('./synthese-direction/synthese-direction.component').then((c) => c.SyntheseDirectionComponent)
    },
    {
        path: 'usage-plateforme',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Usage de la plateforme', rubriques: ['USAGE_PLATEFORME', 'AUDIT_ACCES'] },
        loadComponent: () => import('./usage/usage-plateforme.component').then((c) => c.UsagePlateformeComponent)
    },
    {
        path: 'portefeuille-scores',
        data: { breadcrumb: 'Appréciation des agents' },
        loadComponent: () => import('./portefeuille/portefeuille-scores.component').then((c) => c.PortefeuilleScoresComponent)
    },
    {
        path: 'rapport-mensuel',
        data: { breadcrumb: 'Indicateurs mensuels', module: 'MENSUEL' },
        loadComponent: () => import('./rapports/rapport-mensuel.component').then((c) => c.RapportMensuelComponent)
    },
    {
        path: 'rapport-activite',
        data: { breadcrumb: 'Rapport annuel', module: 'ACTIVITE' },
        loadComponent: () => import('./rapports/rapport-mensuel.component').then((c) => c.RapportMensuelComponent)
    },
    {
        path: 'verification-client',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Verification Client', rubriques: ['FICHE_RAPPROCHEMENT', 'AUDIT_CLIENTELE'] },
        loadComponent: () => import('./agent-credit/digital-verification/digital-verification.component').then((c) => c.DigitalVerificationComponent)
    },
    {
        path: 'document-verification',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Document Verification', rubrique: 'VERIFICATION_DOCUMENTS' },
        loadComponent: () => import('./agent-credit/digital-verification/document-verification/document-verification.component').then((c) => c.DocumentVerificationComponent)
    },
    {
        path: 'actualiser-decodeur',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Actualisation Décodeur Canal+', rubrique: 'ADMIN_OUTILS' },
        loadComponent: () => import('./agent-credit/digital-verification/actualiser-decodeur/actualiser-decodeur.component').then((c) => c.ActualiserDecodeurComponent)
    },
    {
        path: 'document-verification/documents/:id',
        canActivate: [HabilitationGuard],
        // Le detail d'un document suit la liste qui y mene : meme rubrique, sinon une equipe
        // qui recoit la verification des documents sans le suivi du societariat ouvre la liste
        // et se fait refuser chaque document.
        data: { breadcrumb: 'Document Verification', rubrique: 'VERIFICATION_DOCUMENTS' },
        loadComponent: () => import('./agent-credit/digital-verification/document-verification/document-detail/document-detail.component').then((c) => c.DocumentDetailComponent)
    },
    {
        path: 'agent-credit/verification/:numeroMembre',
        data: { breadcrumb: 'Verfication du Statut de Client' },
        loadComponent: () => import('./agent-credit/mise-en-place-credit/mise-en-place-credit.component').then((c) => c.MiseEnPlaceCreditComponent)
    },
    {
        path: 'agent-credit/detail-credit-ind/:referenceCredit/:numeroMembre',
        data: { breadcrumb: 'Information detaillée du credit' },
        loadComponent: () => import('./agent-credit/view-detail-credit/view-detail-credit.component').then((c) => c.ViewDetailCreditComponent)
    },
    {
        path: 'agent-credit/detail-credit-ind/form-credit/:referenceCredit/:numeroMembre/:userId',
        data: { breadcrumb: 'Mise en place de credit dans saf2000' },
        loadComponent: () => import('./agent-credit/view-detail-credit/form-place-credit/form-credit.component').then((c) => c.FormCreditComponent)
    },
    {
        path: 'fiche-signaletique/:numeroMembre',
        data: { breadcrumb: 'Fiche Signaletique Client' },
        loadComponent: () => import('./agent-credit/fiche-signaletique/fiche-signaletique.component').then((c) => c.FicheSignaletiqueComponent)
    },
    {
        path: 'agent-credit/start-credit/:numeroMembre',
        data: { breadcrumb: 'Mise en Place de Credit' },
        loadComponent: () => import('./agent-credit/start-credit/start-credit.component').then((c) => c.StartCreditComponent)
    },
    {
        path: 'agent-credit/process-credit/:numeroMembre',
        data: { breadcrumb: 'Nouvelle Mise en place de petit Credit' },
        loadComponent: () => import('./agent-credit/process-credit/process-credit.component').then((c) => c.ProcessCreditComponent)
    },
    {
        path: 'agent-credit/process-update-credit/:referenceCredit',
        data: { breadcrumb: 'Mise à Jour du Crédit' },
        loadComponent: () => import('./agent-credit/process-update-credit/process-update-credit.component').then((c) => c.ProcessUpdateCreditComponent)
    },
    {
        path: 'agent-credit/process-big-credit/:numeroMembre',
        data: { breadcrumb: 'Nouvelle Mise en place de Gros Credit' },
        loadComponent: () => import('./agent-credit/process-big-credit/process-big-credit.component').then((c) => c.ProcessBigCreditComponent)
    },
    {
        path: 'credit/individuel/detail/analyse-credit-agricole/:demandeindividuelId',
        data: { breadcrumb: 'Analyse Crédit Agricole Solidaire' },
        loadComponent: () => import('./credit/individuel/attente/detail/analyse-credit-agricole/analyse-credit-agricole.component').then((c) => c.AnalyseCreditAgricoleComponent)
    },
    {
        path: 'drh/presences',
        data: { breadcrumb: 'Gestion des présences' },
        loadComponent: () => import('./drh/presences/presences.component').then((c) => c.PresencesComponent)
    },
    {
        path: 'drh/mouvements',
        data: { breadcrumb: 'Gestion des mouvements' },
        loadComponent: () => import('./drh/mouvements/mouvements.component').then((c) => c.MouvementsComponent)
    },
    {
        path: 'drh/mouvements-departement',
        data: { breadcrumb: 'Mouvements de mon département', modeDepartement: true },
        loadComponent: () => import('./drh/mouvements/mouvements.component').then((c) => c.MouvementsComponent)
    },
    {
        path: 'drh/mes-permissions',
        data: { breadcrumb: 'Mes permissions sociales' },
        loadComponent: () => import('./drh/mes-permissions/mes-permissions.component').then((c) => c.MesPermissionsComponent)
    },
    {
        path: 'drh/mes-conges',
        data: { breadcrumb: 'Mes demandes de congé' },
        loadComponent: () => import('./drh/mes-conges/mes-conges.component').then((c) => c.MesCongesComponent)
    },
    {
        path: 'drh/conges-departement',
        data: { breadcrumb: 'Congés de mon département' },
        loadComponent: () => import('./drh/conges-departement/conges-departement.component').then((c) => c.CongesDepartementComponent)
    },
    {
        path: 'drh/reports-conges',
        loadComponent: () => import('./drh/reports-conges/reports-conges.component').then((c) => c.ReportsCongesComponent)
    },
    {
        path: 'drh/synthese-conges',
        loadComponent: () => import('./drh/synthese-conges/synthese-conges.component').then((c) => c.SyntheseCongesComponent)
    },
    {
        path: 'drh/delegations',
        loadComponent: () => import('./drh/delegations/delegations.component').then((c) => c.DelegationsComponent)
    },
    {
        path: 'drh/validation-avances',
        loadComponent: () => import('./drh/validation-avances/validation-avances.component').then((c) => c.ValidationAvancesComponent)
    },
    {
        path: 'drh/conges-valides',
        loadComponent: () => import('./drh/conges-valides/conges-valides.component').then((c) => c.CongesValidesComponent)
    },
    {
        path: 'drh/validation-conges',
        data: { breadcrumb: 'Validation DRH des congés' },
        loadComponent: () => import('./drh/validation-conges/validation-conges.component').then((c) => c.ValidationCongesComponent)
    },
    {
        path: 'drh/ma-prevision',
        data: { breadcrumb: 'Ma prévision de congés' },
        loadComponent: () => import('./drh/ma-prevision/ma-prevision.component').then((c) => c.MaPrevisionComponent)
    },
    {
        path: 'drh/departement-previsions',
        data: { breadcrumb: 'Prévisions de congés de mon département' },
        loadComponent: () => import('./drh/departement-previsions/departement-previsions.component').then((c) => c.DepartementPrevisionsComponent)
    },
    {
        path: 'drh/validation-previsions',
        data: { breadcrumb: 'Validation DRH des prévisions' },
        loadComponent: () => import('./drh/validation-previsions/validation-previsions.component').then((c) => c.ValidationPrevisionsComponent)
    },
    {
        path: 'drh/organisation',
        data: { breadcrumb: 'Organisation DRH' },
        loadComponent: () => import('./drh/organisation/organisation.component').then((c) => c.OrganisationComponent)
    },
    {
        path: 'agent-credit/demande-groupe',
        canActivate: [AgentCreditGuard],
        data: { breadcrumb: 'Nouvelle demande de crédit groupe' },
        loadComponent: () => import('./agent-credit/demande-groupe/demande-groupe.component').then((c) => c.DemandeGroupeComponent)
    },
    {
        path: 'agent-credit/demande-groupe/:demandeId',
        canActivate: [AgentCreditGuard],
        data: { breadcrumb: 'Correction demande de crédit groupe' },
        loadComponent: () => import('./agent-credit/demande-groupe/demande-groupe.component').then((c) => c.DemandeGroupeComponent)
    },
    {
        path: 'agent-credit/list-selection-ind',
        data: { breadcrumb: 'Liste des demandes de Credit Pour la selection' },
        loadComponent: () => import('./agent-credit/credit-selection/credit-selection.component').then((c) => c.CreditSelectionComponent)
    },
    {
        path: 'agent-credit/selection/:demandeIndividuelId',
        data: { breadcrumb: 'Televerser la fiche de Selection' },
        loadComponent: () => import('./agent-credit/credit-selection/import-selection/import-selection.component').then((c) => c.ImportSelectionComponent)
    },
    {
        path: 'resp-agent/demandes-affectees',
        data: { breadcrumb: 'Demandes Affectees' },
        loadComponent: () => import('./resp-agent/list-demandes-affectees/list-demandes-affectees.component').then((c) => c.ListDemandesAffecteesComponent)
    },
    {
        path: 'resp-agent/:referenceCredit/:numeroMembre/:userId',
        data: { breadcrumb: 'Mise en Place de Credit' },
        loadComponent: () => import('./resp-agent/view-instance-credit-ind/view-instance-credit-ind.component').then((c) => c.ViewInstanceCreditIndComponent)
    },
    {
        path: 'createUser',
        data: { breadcrumb: 'Creation de Compte ' },
        loadComponent: () => import('./admin/create-user/create-user.component').then((c) => c.CreateUserComponent)
    },
    {
        path: 'edit/:userId',
        data: { breadcrumb: 'Modifier Utilisateur' },
        loadComponent: () => import('./admin/edit-user/edit-user.component').then((c) => c.EditUserComponent)
    },
    {
        path: 'credit/analyse-credit',
        data: { breadcrumb: 'Analyse Credit' },
        loadComponent: () => import('./analyse-credit/analyse-credit.component').then((c) => c.AnalyseCreditComponent)
    },
    {
        path: 'credit/:userId/new-step',
        data: { breadcrumb: 'Nouvelle analyse de Credit' },
        loadComponent: () => import('./analyse-credit/step-credit/step-credit.component').then((c) => c.StepCreditComponent)
    },
    {
        path: 'credit/update-analyse-credit/:demandeId',
        data: { breadcrumb: 'Nouvelle analyse de Credit' },
        loadComponent: () => import('./analyse-credit/resume-credit/udpate-analyse-credit-complete/udpate-analyse-credit-complete.component').then((c) => c.UdpateAnalyseCreditCompleteComponent)
    },
    {
        path: 'credit/:userId/resume-credit/:demandeId',
        data: { breadcrumb: 'Nouvelle analyse de Credit' },
        loadComponent: () => import('./analyse-credit/resume-credit/resume-credit.component').then((c) => c.ResumeCreditComponent)
    },
    {
        path: 'credit/detail/:numberCredit',
        data: { breadcrumb: 'Details Credit' },
        loadComponent: () => import('./analyse-credit/detail-credit/detail-credit.component').then((c) => c.DetailCreditComponent)
    },
    {
        path: 'credit/individuel/attente',
        data: { breadcrumb: 'Dossiers de credit en cours', scope: 'EN_COURS' },
        loadComponent: () => import('./credit/individuel/attente/attente.component').then((c) => c.AttenteComponent)
    },
    {
        // V148 : dossiers approuves au niveau final ou rejetes, reserves DA / AGENT_CREDIT
        path: 'credit/individuel/clotures',
        canActivate: [DaAgentCreditGuard],
        data: { breadcrumb: 'Dossiers clotures (approuves / rejetes)', scope: 'CLOTURES' },
        loadComponent: () => import('./credit/individuel/attente/attente.component').then((c) => c.AttenteComponent)
    },
    {
        path: 'credit/individuel/attente/detail/:demandeindividuelId',
        data: { breadcrumb: 'Detail Credit Individuel' },
        loadComponent: () => import('./credit/individuel/attente/detail/detail.component').then((c) => c.DetailComponent)
    },
    {
        path: 'credit/individuel/detail/analyse-bilan-activite/:demandeindividuelId',
        data: { breadcrumb: 'Analyse Bilan Activité' },
        loadComponent: () => import('./credit/individuel/attente/detail/analyse-bilan-activite/analyse-bilan-activite.component').then((c) => c.AnalyseBilanActiviteComponent)
    },
    {
        path: 'credit/individuel/detail/resume-analyse/:demandeId',
        data: { breadcrumb: 'Résumé Analyse Financière' },
        loadComponent: () => import('./credit/individuel/attente/detail/resume-analyse-financiere/resume-analyse-financiere.component').then((c) => c.ResumeAnalyseFinanciereComponent)
    },
    {
        path: 'credit/individuel/detail/analyse-flux-tresorerie/:demandeindividuelId',
        data: { breadcrumb: 'Analyse Flux de Tresorerie' },
        loadComponent: () => import('./credit/individuel/attente/detail/analyse-flux-tresorerie/analyse-flux-tresorerie.component').then((c) => c.AnalyseFluxTresorerieComponent)
    },
    {
        path: 'credit/individuel/detail/analyse-charges-fonctionnaire/:demandeindividuelId',
        data: { breadcrumb: 'Analyse Charges & Quotité (Fonctionnaire)' },
        loadComponent: () => import('./credit/individuel/attente/detail/analyse-charges-fonctionnaire/analyse-charges-fonctionnaire.component').then((c) => c.AnalyseChargesFonctionnaireComponent)
    },
    {
        path: 'credit/individuel/detail/personne-caution/:demandeindividuelId',
        data: { breadcrumb: 'Personnes Caution' },
        loadComponent: () => import('./credit/individuel/attente/detail/personne-caution/personne-caution.component').then((c) => c.PersonneCautionComponent)
    },
    {
        path: 'config',
        data: { breadcrumb: 'Configuration des Points de vente' },
        loadComponent: () => import('./admin/config-reseau/config-reseau.component').then((c) => c.ConfigReseauComponent)
    },
    {
        path: 'reseau-geo',
        data: { breadcrumb: 'Réseau — Géolocalisation' },
        loadComponent: () => import('./admin/reseau-geo/reseau-geo.component').then((c) => c.ReseauGeoComponent)
    },
    {
        path: 'application-mobile',
        data: { breadcrumb: 'Application mobile — diffusion' },
        loadComponent: () => import('./admin/application-mobile/application-mobile-admin.component').then((c) => c.ApplicationMobileAdminComponent)
    },
    {
        path: 'reseau-carte',
        data: { breadcrumb: 'Réseau — Carte' },
        loadComponent: () => import('./admin/reseau-carte/reseau-carte.component').then((c) => c.ReseauCarteComponent)
    },
    {
        path: 'analytics',
        data: { breadcrumb: 'Analytics Dashboard' },
        loadComponent: () => import('./analytics/dashboardanalytics').then((c) => c.DashboardAnalytics)
    },

    {
        path: 'sales',
        data: { breadcrumb: 'Sales Dashboard' },
        loadComponent: () => import('./sales/dashboardsales').then((c) => c.DashboardSales)
    },
    {
        path: 'saas',
        data: { breadcrumb: 'Saas Dashboard' },
        loadComponent: () => import('./saas/dashboardsaas').then((c) => c.DashboardSaas)
    },
    // Lots de corrections importés par le DA (V230) : import, liste de l'agent, suivi de la hiérarchie.
    {
        path: 'corrections-import',
        canActivate: [HabilitationGuard],
        data: { rubriques: ['CORRECTIONS_IMPORT'], breadcrumb: 'Import des corrections' },
        loadComponent: () => import('./corrections-lots/corrections-import.component').then((c) => c.CorrectionsImportComponent)
    },
    {
        path: 'corrections-a-faire',
        data: { breadcrumb: 'Corrections à faire' },
        loadComponent: () => import('./corrections-lots/corrections-a-faire.component').then((c) => c.CorrectionsAFaireComponent)
    },
    {
        path: 'suivi-corrections',
        canActivate: [HabilitationGuard],
        data: { rubriques: ['CORRECTIONS_SUIVI'], breadcrumb: 'Suivi des corrections' },
        loadComponent: () => import('./corrections-lots/suivi-corrections.component').then((c) => c.SuiviCorrectionsComponent)
    },
    {
        path: 'assainissement',
        canActivate: [HabilitationGuard],
        data: { rubriques: ['ASSAINISSEMENT', 'AUDIT_CLIENTELE'], breadcrumb: 'Assainissement des fiches clients' },
        loadComponent: () => import('./agent-credit/societariat/societariat.component').then((c) => c.SocietariatComponent)
    },
    {
        path: 'agent-credit/societariat/detail-ps',
        data: { breadcrumb: 'Détails corrections par point de service' },
        loadComponent: () => import('./agent-credit/societariat/societariat-detail-ps/societariat-detail-ps.component').then((c) => c.SocietariatDetailPsComponent)
    },
    {
        path: 'suivi-societariat',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Suivi Societariat', rubrique: 'CLIENTS_SOCIETARIAT' },
        loadComponent: () => import('./admin/suivi-societariat/suivi-societariat.component').then((c) => c.SuiviSocietariatComponent)
    },
    {
        path: 'demande-avance-salaire',
        data: { breadcrumb: 'Demande Avance Salaire' },
        loadComponent: () => import('./admin/demande-avance-salaire/demande-avance-salaire.component').then((c) => c.DemandeAvanceSalaireComponent)
    },
    {
        path: 'mes-demandes-salaire',
        data: { breadcrumb: 'Demande Avance Salaire' },
        loadComponent: () => import('./admin/demande-avance-salaire/mes-demandes-salaire/mes-demandes-salaire.component').then((c) => c.MesDemandesSalaireComponent)
    },
    {
        path: 'gestion-personnel',
        data: { breadcrumb: 'Gestion Personnel' },
        loadComponent: () => import('./admin/gestion-personnel/gestion-personnel.component').then((c) => c.GestionPersonnelComponent)
    },
    {
        path: 'suivi-arrete-caisse',
        canActivate: [HabilitationGuard],
        data: { rubriques: ['ARRETE_CAISSE', 'AUDIT_CAISSE'], breadcrumb: 'Suivi des Arretes de Caisse' },
        loadComponent: () => import('./admin/de/suivi-arrete-caisse/suivi-arrete-caisse.component').then((c) => c.SuiviArreteCaisseComponent)
    },
    {
        path: 'resp-regional',
        data: { breadcrumb: 'Validation DR - Delegue Regional' },
        loadComponent: () => import('./resp-regional/resp-regional.component').then((c) => c.RespRegionalComponent)
    },
    {
        path: 'direction-exploitation',
        data: { breadcrumb: 'Validation DE - Direction Exploitation' },
        loadComponent: () => import('./direction-exploitation/direction-exploitation.component').then((c) => c.DirectionExploitationComponent)
    },
    {
        path: 'agent-credit/correction-demande/:demandeIndividuelId',
        data: { breadcrumb: 'Correction de la Demande' },
        loadComponent: () => import('./agent-credit/correction-demande/correction-demande.component').then((c) => c.CorrectionDemandeComponent)
    },
    {
        path: 'audit-rapprochement',
        canActivate: [HabilitationGuard],
        data: { rubriques: ['RAPPROCHEMENT_CAISSE', 'AUDIT_CAISSE'], breadcrumb: 'Audit Rapprochement de Caisse' },
        loadComponent: () => import('./admin/audit/audit.component').then((c) => c.AuditComponent)
    },
    {
        path: 'rapprochement-caisse-ra',
        data: { breadcrumb: 'Outil Rapprochement de Caisse' },
        canActivate: [RapprochementCutoffGuard],
        loadComponent: () => import('./admin/rapprochement-caisse-ra/rapprochement-caisse-ra.component').then((c) => c.RapprochementCaisseRaComponent)
    },
    {
        path: 'changement-telephone/agent',
        data: { breadcrumb: 'Changement Telephone (Agent)' },
        loadComponent: () => import('./changement-telephone/agent-changement-telephone.component').then((c) => c.AgentChangementTelephoneComponent)
    },
    {
        path: 'changement-telephone/da',
        data: { breadcrumb: 'Validation Changement Telephone (DA)' },
        loadComponent: () => import('./changement-telephone/da-validation-telephone.component').then((c) => c.DaValidationTelephoneComponent)
    },
    {
        path: 'changement-telephone/inspection',
        canActivate: [HabilitationGuard],
        data: { rubriques: ['STATS_TELEPHONE', 'AUDIT_CLIENTELE'], breadcrumb: 'Inspection Changement Telephone' },
        loadComponent: () => import('./changement-telephone/inspection-telephone.component').then((c) => c.InspectionTelephoneComponent)
    },
    {
        path: 'inspection-credits',
        data: { breadcrumb: 'Inspection - Credits valides DR' },
        loadComponent: () => import('./admin/di/inspection-credits/inspection-credits.component').then((c) => c.InspectionCreditsComponent)
    },
    {
        path: 'guide-circuit-credit',
        data: { breadcrumb: "Guide d'utilisation - Circuit de crédit" },
        loadComponent: () => import('./guide/guide-circuit-credit.component').then((c) => c.GuideCircuitCreditComponent)
    },
    {
        path: 'accueil/reception-demande',
        canActivate: [AgentAccueilGuard],
        data: { breadcrumb: 'Réception demande de crédit', mode: 'accueil' },
        loadComponent: () => import('../auth/credit/demande-ind/demande-ind.component').then((c) => c.DemandeIndComponent)
    },
    {
        path: 'accueil/mes-receptions',
        canActivate: [AgentAccueilGuard],
        data: { breadcrumb: 'Mes demandes réceptionnées' },
        loadComponent: () => import('./accueil/mes-receptions/mes-receptions.component').then((c) => c.MesReceptionsComponent)
    },
    {
        path: 'da/receptions-a-affecter',
        data: { breadcrumb: 'Affectations & réorientation' },
        loadComponent: () => import('./admin/da/receptions-a-affecter/receptions-a-affecter.component').then((c) => c.ReceptionsAAffecterComponent)
    },
    {
        path: 'dossiers-a-reattribuer',
        data: { breadcrumb: 'Dossiers à réattribuer' },
        loadComponent: () => import('./admin/da/dossiers-a-reattribuer/dossiers-a-reattribuer.component').then((c) => c.DossiersAReattribuerComponent)
    },
    {
        // L'écran de rotation n'était atteignable que par l'accueil du responsable d'agence.
        // Depuis que le directeur d'agence peut muter un agent vers une autre agence, il lui
        // faut une page à lui (DSIG, 03/11/2026).
        path: 'rotation-agents',
        data: { breadcrumb: 'Rotation des agents' },
        loadComponent: () => import('./agent-credit/rotation-agent/rotation-agent.component').then((c) => c.RotationAgentComponent)
    },
    {
        path: 'da/gestion-agents',
        data: { breadcrumb: 'Gestion des agents' },
        loadComponent: () => import('./admin/da/gestion-agents/gestion-agents.component').then((c) => c.GestionAgentsComponent)
    },
    {
        path: 'agent-credit/demandes-affectees',
        canActivate: [AgentCreditGuard],
        data: { breadcrumb: 'Demandes affectées par mon DA' },
        loadComponent: () => import('./agent-credit/demandes-affectees/demandes-affectees.component').then((c) => c.DemandesAffecteesComponent)
    },
    {
        path: 'campagnes-sms',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Campagnes SMS', rubrique: 'ADMIN_OUTILS' },
        loadComponent: () => import('./digital/campagnes-sms/campagnes-sms.component').then((c) => c.CampagnesSmsComponent)
    },
    {
        path: 'repertoires-sms',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Répertoires SMS', rubrique: 'ADMIN_OUTILS' },
        loadComponent: () => import('./digital/repertoires-sms/repertoires-sms.component').then((c) => c.RepertoiresSmsComponent)
    },
    {
        path: 'desinscriptions-sms',
        data: { breadcrumb: 'Désinscriptions SMS' },
        loadComponent: () => import('./digital/desinscriptions-sms/desinscriptions-sms.component').then((c) => c.DesinscriptionsSmsComponent)
    },
    {
        path: 'campagnes-sms/:campagneId',
        canActivate: [HabilitationGuard],
        data: { breadcrumb: 'Suivi campagne SMS', rubrique: 'ADMIN_OUTILS' },
        loadComponent: () => import('./digital/campagnes-sms/campagne-sms-detail.component').then((c) => c.CampagneSmsDetailComponent)
    }
] as Routes;
