package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.portefeuille.CreditClotureResteDuDto;
import io.digiservices.clients.portefeuille.CreditClotureResteDuRegle;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository.Destinataire;
import io.digiservices.ecreditservice.repository.AlerteJournalRepository;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository.Ouverte;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** La surveillance des credits clotures avec reste du : ce qui s'ouvre, se ferme, part par courriel. */
class CreditClotureResteDuServiceTest {

    private EbankingPortefeuilleClient client;
    private CreditClotureResteDuRepository repository;
    private AlerteDestinatairesRepository destinataires;
    private AlerteJournalRepository journal;
    private ApplicationEventPublisher publisher;
    private DonneesSafService donneesSaf;
    private CreditClotureResteDuService service;

    @BeforeEach
    void preparer() {
        client = mock(EbankingPortefeuilleClient.class);
        repository = mock(CreditClotureResteDuRepository.class);
        destinataires = mock(AlerteDestinatairesRepository.class);
        journal = mock(AlerteJournalRepository.class);
        publisher = mock(ApplicationEventPublisher.class);
        donneesSaf = mock(DonneesSafService.class);
        service = new CreditClotureResteDuService(client, repository, destinataires, journal, publisher,
                mock(HabilitationService.class), mock(UserClient.class), mock(ClotureSaf.class), donneesSaf);
        ReflectionTestUtils.setField(service, "actif", true);
        ReflectionTestUtils.setField(service, "dateDebut", "2026-01-01");
        ReflectionTestUtils.setField(service, "seuilReste", new BigDecimal("1000"));
        ReflectionTestUtils.setField(service, "seuilAlerteInterets", new BigDecimal("100000"));
        ReflectionTestUtils.setField(service, "famillesAlerte",
                "CLOTURE_SANS_PAIEMENT,CAPITAL_NON_REMBOURSE,INTERETS_NON_ENCAISSES");
        ReflectionTestUtils.setField(service, "rubriqueAlerte", "CREDITS_NEGATIFS");
        when(destinataires.porteursParRoleOuDepartement("CREDITS_NEGATIFS")).thenReturn(List.of(
                new Destinataire("dsig@crg.gn", "DSIG", List.of(), 7L, null),
                new Destinataire("de@crg.gn", "DE", List.of(), 8L, null)));
    }

    /** Un credit tel qu'ebanking le rend : montants, puis famille et indicateurs par la regle. */
    private static CreditClotureResteDuDto credit(String agence, long numero, Long suivant, int paiements,
                                                  String capital, String interets) {
        return CreditClotureResteDuRegle.completer(CreditClotureResteDuDto.builder()
                .codAgencia(agence).desAgencia("PS " + agence).numCredito(numero)
                .codCliente(agence + "00001234").nomCliente("CLIENT " + numero)
                .monCredito(new BigDecimal("3000000")).fecCancelacion(LocalDate.of(2026, 12, 10))
                .nbEcheances(3).resteCapital(new BigDecimal(capital)).resteInterets(new BigDecimal(interets))
                .resteAutres(BigDecimal.ZERO)
                .capitalPaye(paiements == 0 ? BigDecimal.ZERO : new BigDecimal("1000000"))
                .nbPaiements(paiements).creditSuivant(suivant)
                .build());
    }

    // ==================== Filtre « a alerter » ====================

    @Test
    @DisplayName("filtre a alerter : sans paiement et capital toujours, interets au-dela du seuil, le reste jamais")
    void filtreAAlerter() {
        assertTrue(service.aAlerter(credit("352", 545449, null, 0, "3000000", "90000")), "cloture sans paiement");
        assertTrue(service.aAlerter(credit("351", 502515, null, 4, "1200000", "0")), "capital non rembourse");
        assertTrue(service.aAlerter(credit("322", 499975, null, 9, "0", "7015166.67")),
                "interets au-dela du seuil d'alerte");
        assertFalse(service.aAlerter(credit("322", 400001, null, 9, "0", "100000")),
                "interets EGAUX au seuil d'alerte : pas de courriel");
        assertFalse(service.aAlerter(credit("322", 400002, null, 9, "0", "45000")), "petits interets");
        assertFalse(service.aAlerter(credit("322", 400003, 600001L, 9, "900000", "0")), "refinancement probable");
        CreditClotureResteDuDto planNonAJour = credit("322", 400004, null, 9, "900000", "0");
        planNonAJour.setCapitalPaye(new BigDecimal("3000000"));
        CreditClotureResteDuRegle.completer(planNonAJour);
        assertEquals(CreditClotureResteDuDto.PLAN_NON_MIS_A_JOUR, planNonAJour.getFamille());
        assertFalse(service.aAlerter(planNonAJour), "plan non mis a jour");
    }

    // ==================== Premier passage ====================

    @Test
    @DisplayName("premier passage : tout entre comme connu, UN etat des lieux par destinataire, aucune rafale")
    void premierPassageSansRafale() {
        when(repository.journalVide("CLOTURE")).thenReturn(true);
        when(repository.ouvertes("CLOTURE")).thenReturn(List.of());
        when(repository.ouvrir(any(), anyBoolean())).thenReturn(1L, 2L, 3L);
        List<CreditClotureResteDuDto> stock = List.of(
                credit("352", 545449, null, 0, "3000000", "90000"),
                credit("351", 502515, null, 4, "1200000", "0"),
                credit("322", 499975, null, 9, "0", "7015166.67"));

        var bilan = service.rapprocher("CLOTURE", stock);

        assertTrue(bilan.premierPassage());
        verify(repository, times(3)).ouvrir(any(), anyBoolean());
        // Deux destinataires, donc deux courriels : un etat des lieux chacun, pas un par credit.
        verify(publisher, times(2)).publishEvent(any(Object.class));
        verify(repository, never()).marquerSignalees(any());
        assertEquals(2, bilan.envoyes());
    }

    // ==================== Passages suivants ====================

    @Test
    @DisplayName("une ligne toujours en anomalie est rafraichie, jamais refermee ni re-signalee")
    void ligneToujoursEnAnomalie() {
        when(repository.journalVide("CLOTURE")).thenReturn(false);
        when(repository.ouvertes("CLOTURE")).thenReturn(List.of(
                new Ouverte(10L, "351-502515", CreditClotureResteDuDto.CAPITAL_NON_REMBOURSE, true)));

        service.rapprocher("CLOTURE", List.of(credit("351", 502515, null, 4, "1200000", "0")));

        verify(repository).rafraichir(any(), eq(true));
        verify(repository, never()).ouvrir(any(), anyBoolean());
        @SuppressWarnings("unchecked")
        ArgumentCaptor<Collection<String>> presents = ArgumentCaptor.forClass(Collection.class);
        verify(repository).cloreLesAbsents(eq("CLOTURE"), presents.capture());
        assertTrue(presents.getValue().contains("351-502515"),
                "la cle d'une ligne encore en anomalie doit etre transmise, sinon elle serait refermee a tort");
        verify(publisher, never()).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("un nouveau credit alertable est signale et marque, un nouveau non alertable seulement enregistre")
    void nouveauCredit() {
        when(repository.journalVide("CLOTURE")).thenReturn(false);
        when(repository.ouvertes("CLOTURE")).thenReturn(List.of());
        when(repository.ouvrir(any(), eq(true))).thenReturn(21L);
        when(repository.ouvrir(any(), eq(false))).thenReturn(22L);

        var bilan = service.rapprocher("CLOTURE", List.of(
                credit("352", 545449, null, 0, "3000000", "90000"),      // alertable
                credit("322", 400003, 600001L, 9, "900000", "0")));       // refinancement : ecran seul

        assertEquals(1, bilan.aSignaler());
        verify(repository).marquerSignalees(List.of(21L));
        verify(publisher, times(2)).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("le meme credit deux fois dans la liste n'est ouvert qu'une fois")
    void doublonIgnore() {
        when(repository.journalVide("CLOTURE")).thenReturn(false);
        when(repository.ouvertes("CLOTURE")).thenReturn(List.of());
        when(repository.ouvrir(any(), anyBoolean())).thenReturn(30L);
        var c = credit("352", 545449, null, 0, "3000000", "90000");

        service.rapprocher("CLOTURE", List.of(c, c));

        verify(repository, times(1)).ouvrir(any(), anyBoolean());
    }

    @Test
    @DisplayName("pendant la cloture SAF, le passage est IGNORE et SAF n'est pas interroge")
    void pendantLaClotureSaf() {
        when(donneesSaf.productionFermee()).thenReturn(true);

        service.surveiller();

        verify(client, never()).getCreditsCloturesResteDu(anyString(), any());
        verify(journal).execution(eq("CREDIT_CLOTURE_RESTE_DU"), eq("IGNORE"), eq(1), any(), any(), any(),
                any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("la date de depart fixe et le seuil sont transmis a ebanking tels que reglees")
    void dateFixeTransmise() {
        when(repository.journalVide("CLOTURE")).thenReturn(false);
        when(client.getCreditsCloturesResteDu("2026-01-01", new BigDecimal("1000"))).thenReturn(List.of());

        service.surveiller();

        verify(client).getCreditsCloturesResteDu("2026-01-01", new BigDecimal("1000"));
        verify(journal).execution(eq("CREDIT_CLOTURE_RESTE_DU"), eq("SUCCES"), eq(1), any(), eq(0), any(),
                any(), any(), any(), any(), any());
    }

    @Test
    @DisplayName("le courriel porte agence, numero, client, montant, restes, date de cloture et les deux indicateurs")
    void contenuDuCourriel() {
        var c = credit("322", 499975, null, 9, "0", "7015166.67");
        c.setPrelevementDu(new BigDecimal("12000000"));
        c.setPrelevementPaye(new BigDecimal("4984833.33"));
        c.setSoldeCompteRemb(new BigDecimal("8000000"));
        CreditClotureResteDuRegle.completer(c);

        // Le separateur de milliers francais est une espace insecable (fine selon le JDK) : on la
        // ramene a une espace ordinaire avant de chercher.
        String html = CreditClotureResteDuService.tableau(List.of(c))
                .replace(' ', ' ').replace(' ', ' ');

        for (String attendu : List.of("PS 322 (322)", "499975", "CLIENT 499975", "Montant du crédit",
                "3 000 000", "Reste capital", "Reste intérêts", "7 015 166", "10/12/2026",
                "Prélèvement partiel", "Récupérable sur le compte", "Oui — 8 000 000")) {
            assertTrue(html.contains(attendu), "le courriel doit contenir « " + attendu + " »");
        }
    }

    // ==================== Second volet : credits vivants sans echeancier (V244) ====================

    private static final String SANS = CreditClotureResteDuDto.VOLET_SANS_ECHEANCIER;

    /** Un credit vivant tel qu'ebanking le rend pour le second volet. */
    private static CreditClotureResteDuDto vivant(String agence, long numero, String famille, String sansEcheance) {
        return CreditClotureResteDuDto.builder()
                .volet(SANS).codAgencia(agence).desAgencia("PS " + agence).numCredito(numero)
                .codCliente(agence + "00001234").nomCliente("CLIENT " + numero).indEstado("D")
                .monCredito(new BigDecimal("24000000")).monSaldo(new BigDecimal("22400000"))
                .nbLignesPlan(1).nbEcheancesPrevues(13).nbEcheances(0).capitalOuvert(BigDecimal.ZERO)
                .derniereEcheance(LocalDate.of(2027, 1, 8)).famille(famille)
                .resteCapital(new BigDecimal(sansEcheance)).resteTotal(new BigDecimal(sansEcheance))
                .saisiPar("SKANDE558").nomSaisiPar("SAYON KANDE-558")
                .build();
    }

    private void activerSecondVolet() {
        ReflectionTestUtils.setField(service, "sansEcheancierActif", true);
        ReflectionTestUtils.setField(service, "seuilSolde", new BigDecimal("1000"));
        ReflectionTestUtils.setField(service, "famillesAlerteSans",
                "PLAN_AMPUTE,ECHEANCES_FERMEES,ECHEANCES_A_ZERO,PLAN_EPUISE");
    }

    @Test
    @DisplayName("second volet : le capital sans echeance part par courriel, le credit paye non solde reste sur la page")
    void filtreAAlerterSecondVolet() {
        activerSecondVolet();
        for (String famille : List.of("PLAN_AMPUTE", "ECHEANCES_FERMEES", "ECHEANCES_A_ZERO", "PLAN_EPUISE")) {
            assertTrue(service.aAlerter(vivant("558", 551319, famille, "22400000")), famille);
        }
        assertFalse(service.aAlerter(vivant("336", 541751, CreditClotureResteDuDto.PAYE_NON_SOLDE, "0")));
        // Une famille du second volet n'est jamais alertee par les reglages du premier, et inversement.
        var horsVolet = vivant("558", 551319, CreditClotureResteDuDto.PLAN_AMPUTE, "22400000");
        horsVolet.setVolet(CreditClotureResteDuDto.VOLET_CLOTURE);
        assertFalse(service.aAlerter(horsVolet));
    }

    @Test
    @DisplayName("second volet : son premier passage est un etat des lieux, meme si le premier volet tourne deja")
    void premierPassageDuSecondVolet() {
        activerSecondVolet();
        when(repository.journalVide(SANS)).thenReturn(true);
        when(repository.ouvertes(SANS)).thenReturn(List.of());
        when(repository.ouvrir(any(), anyBoolean())).thenReturn(1L, 2L);

        var bilan = service.rapprocher(SANS, List.of(
                vivant("558", 551319, CreditClotureResteDuDto.PLAN_AMPUTE, "22400000"),
                vivant("336", 541751, CreditClotureResteDuDto.PAYE_NON_SOLDE, "0")));

        assertTrue(bilan.premierPassage());
        verify(repository, times(2)).ouvrir(any(), anyBoolean());
        verify(repository, never()).marquerSignalees(any());
        // Un etat des lieux par destinataire, journalise sous le job du second volet.
        verify(publisher, times(2)).publishEvent(any(Object.class));
        verify(journal, times(2)).envoi(eq("CREDIT_SANS_ECHEANCIER"), any(), any(), any(), any(), any(), any(),
                any(Integer.class));
        // Le rapprochement n'a lu et referme que son volet.
        verify(repository).cloreLesAbsents(eq(SANS), any());
        verify(repository, never()).journalVide("CLOTURE");
        verify(repository, never()).ouvertes("CLOTURE");
        verify(repository, never()).cloreLesAbsents(eq("CLOTURE"), any());
    }

    @Test
    @DisplayName("second volet : un nouveau credit a capital sans echeance est signale, le courriel dit solde et plan")
    void nouveauCreditVivant() {
        activerSecondVolet();
        when(repository.journalVide(SANS)).thenReturn(false);
        when(repository.ouvertes(SANS)).thenReturn(List.of());
        when(repository.ouvrir(any(), eq(true))).thenReturn(41L);
        when(repository.ouvrir(any(), eq(false))).thenReturn(42L);

        var bilan = service.rapprocher(SANS, List.of(
                vivant("558", 551319, CreditClotureResteDuDto.PLAN_AMPUTE, "22400000"),
                vivant("336", 541751, CreditClotureResteDuDto.PAYE_NON_SOLDE, "0")));

        assertEquals(1, bilan.aSignaler());
        verify(repository).marquerSignalees(List.of(41L));

        String html = CreditClotureResteDuService.tableauSans(List.of(
                        vivant("558", 551319, CreditClotureResteDuDto.PLAN_AMPUTE, "22400000")))
                .replace('\u00a0', ' ').replace('\u202f', ' ');
        for (String attendu : List.of("PS 558 (558)", "551319", "Échéances manquantes", "Solde SAF",
                "22 400 000", "Capital sans échéance", "1 / 13", "08/01/2027", "Saisi par", "SAYON KANDE-558 (SKANDE558)")) {
            assertTrue(html.contains(attendu), "le courriel doit contenir « " + attendu + " »");
        }
    }

    @Test
    @DisplayName("les deux volets sont independants : SAF en echec pour l'un, l'autre passe et rien n'est referme a tort")
    void voletsIndependants() {
        activerSecondVolet();
        when(repository.journalVide(any())).thenReturn(false);
        when(client.getCreditsCloturesResteDu(anyString(), any())).thenThrow(new RuntimeException("SAF muet"));
        when(client.getCreditsSansEcheancier(any())).thenReturn(List.of());

        service.surveiller();

        verify(journal).execution(eq("CREDIT_CLOTURE_RESTE_DU"), eq("ECHEC"), eq(1), any(), any(), any(),
                any(), any(), any(), any(), any());
        verify(journal).execution(eq("CREDIT_SANS_ECHEANCIER"), eq("SUCCES"), eq(1), any(), eq(0), any(),
                any(), any(), any(), any(), any());
        // La lecture en echec ne referme rien dans son volet ; l'autre referme le sien seulement.
        verify(repository, never()).cloreLesAbsents(eq("CLOTURE"), any());
        verify(repository).cloreLesAbsents(eq(SANS), any());
        verify(client).getCreditsSansEcheancier(new BigDecimal("1000"));
    }

    // ==================== Troisieme volet : credits clos, capital non encaisse (V245) ====================

    private static final String CAPITAL = CreditClotureResteDuDto.VOLET_CAPITAL_NON_ENCAISSE;

    /** Un credit clos tel qu'ebanking le rend pour le troisieme volet : les montants de 102/522014 le 28/12/2026. */
    private static CreditClotureResteDuDto clos(String agence, long numero, String famille, String manque) {
        return CreditClotureResteDuDto.builder()
                .volet(CAPITAL).codAgencia(agence).desAgencia("PS " + agence).numCredito(numero)
                .codCliente(agence + "00001234").nomCliente("CLIENT " + numero).indEstado("C")
                .monCredito(new BigDecimal("25000000")).monDecaisse(new BigDecimal("25000000"))
                .capitalPaye(new BigDecimal("22916666.67")).capitalMouvements(new BigDecimal("22916666.67"))
                .fecCancelacion(LocalDate.of(2026, 11, 23)).dernierRecu(LocalDate.of(2026, 11, 23))
                .typeDernierRecu(40).famille(famille)
                .resteCapital(new BigDecimal(manque)).resteTotal(new BigDecimal(manque))
                .saisiPar("SKANDE558").nomSaisiPar("SAYON KANDE-558")
                .build();
    }

    private void activerTroisiemeVolet() {
        ReflectionTestUtils.setField(service, "capitalActif", true);
        ReflectionTestUtils.setField(service, "capitalDateDebut", "2026-01-01");
        ReflectionTestUtils.setField(service, "capitalOuvertureDebut", "2021-01-01");
        ReflectionTestUtils.setField(service, "seuilCapital", new BigDecimal("1000"));
        ReflectionTestUtils.setField(service, "famillesAlerteCapital",
                "ECHEANCE_NON_ENCAISSEE,CLOS_SANS_PAIEMENT,PLAN_SOLDE_CAPITAL_DU");
    }

    @Test
    @DisplayName("troisieme volet : les trois natures partent par courriel, le refinancement probable reste sur la page")
    void filtreAAlerterTroisiemeVolet() {
        activerTroisiemeVolet();
        for (String famille : List.of("ECHEANCE_NON_ENCAISSEE", "CLOS_SANS_PAIEMENT", "PLAN_SOLDE_CAPITAL_DU")) {
            assertTrue(service.aAlerter(clos("102", 522014, famille, "2083333.33")), famille);
        }
        // Le refinancement probable est alerte par le premier volet s'il y etait regle, jamais par celui-ci.
        assertFalse(service.aAlerter(clos("102", 522014, CreditClotureResteDuDto.REFINANCEMENT_PROBABLE, "2083333.33")));
        // Une nature du troisieme volet n'est jamais alertee par les reglages d'un autre.
        var horsVolet = clos("102", 522014, CreditClotureResteDuDto.ECHEANCE_NON_ENCAISSEE, "2083333.33");
        horsVolet.setVolet(CreditClotureResteDuDto.VOLET_CLOTURE);
        assertFalse(service.aAlerter(horsVolet));
    }

    @Test
    @DisplayName("troisieme volet : son premier passage est un etat des lieux qui ne touche pas les deux autres")
    void premierPassageDuTroisiemeVolet() {
        activerTroisiemeVolet();
        when(repository.journalVide(CAPITAL)).thenReturn(true);
        when(repository.ouvertes(CAPITAL)).thenReturn(List.of());
        when(repository.ouvrir(any(), anyBoolean())).thenReturn(1L, 2L);

        var bilan = service.rapprocher(CAPITAL, List.of(
                clos("102", 522014, CreditClotureResteDuDto.ECHEANCE_NON_ENCAISSEE, "2083333.33"),
                clos("513", 450475, CreditClotureResteDuDto.REFINANCEMENT_PROBABLE, "2083333.34")));

        assertTrue(bilan.premierPassage());
        verify(repository, times(2)).ouvrir(any(), anyBoolean());
        verify(repository, never()).marquerSignalees(any());
        verify(publisher, times(2)).publishEvent(any(Object.class));
        verify(journal, times(2)).envoi(eq("CREDIT_CAPITAL_NON_ENCAISSE"), any(), any(), any(), any(), any(), any(),
                any(Integer.class));
        verify(repository).cloreLesAbsents(eq(CAPITAL), any());
        verify(repository, never()).cloreLesAbsents(eq("CLOTURE"), any());
        verify(repository, never()).cloreLesAbsents(eq(SANS), any());
    }

    @Test
    @DisplayName("troisieme volet : un nouveau credit est signale, le courriel met les deux temoins en regard")
    void nouveauCreditClos() {
        activerTroisiemeVolet();
        when(repository.journalVide(CAPITAL)).thenReturn(false);
        when(repository.ouvertes(CAPITAL)).thenReturn(List.of());
        when(repository.ouvrir(any(), eq(true))).thenReturn(51L);
        when(repository.ouvrir(any(), eq(false))).thenReturn(52L);

        var bilan = service.rapprocher(CAPITAL, List.of(
                clos("102", 522014, CreditClotureResteDuDto.ECHEANCE_NON_ENCAISSEE, "2083333.33"),
                clos("513", 450475, CreditClotureResteDuDto.REFINANCEMENT_PROBABLE, "2083333.34")));

        assertEquals(1, bilan.aSignaler());
        verify(repository).marquerSignalees(List.of(51L));

        String html = CreditClotureResteDuService.tableauCapital(List.of(
                        clos("102", 522014, CreditClotureResteDuDto.ECHEANCE_NON_ENCAISSEE, "2083333.33")))
                .replace('\u00a0', ' ').replace('\u202f', ' ');
        for (String attendu : List.of("PS 102 (102)", "522014", "Échéance non encaissée, clôture anticipée",
                "Montant décaissé", "25 000 000", "Capital des reçus", "Capital des mouvements", "22 916 666",
                "Capital non encaissé", "2 083 333", "23/11/2026", "SAYON KANDE-558 (SKANDE558)")) {
            assertTrue(html.contains(attendu), "le courriel doit contenir « " + attendu + " »");
        }
    }

    @Test
    @DisplayName("troisieme volet : SAF est lu avec les deux dates et le seuil, sous son propre job")
    void lectureDuTroisiemeVolet() {
        ReflectionTestUtils.setField(service, "actif", false);
        activerTroisiemeVolet();
        when(repository.journalVide(CAPITAL)).thenReturn(false);
        when(client.getCreditsCapitalNonEncaisse(anyString(), anyString(), any())).thenReturn(List.of());

        service.surveiller();

        verify(client).getCreditsCapitalNonEncaisse("2026-01-01", "2021-01-01", new BigDecimal("1000"));
        verify(journal).execution(eq("CREDIT_CAPITAL_NON_ENCAISSE"), eq("SUCCES"), eq(1), any(), eq(0), any(),
                any(), any(), any(), any(), any());
        verify(repository).cloreLesAbsents(eq(CAPITAL), any());
        verify(client, never()).getCreditsCloturesResteDu(anyString(), any());
    }

    @Test
    @DisplayName("un volet inconnu demande par l'ecran est refuse, l'absence de volet vaut CLOTURE")
    void voletConnu() {
        assertEquals("CLOTURE", CreditClotureResteDuService.voletConnu(null));
        assertEquals(SANS, CreditClotureResteDuService.voletConnu("sans_echeancier"));
        assertEquals(CAPITAL, CreditClotureResteDuService.voletConnu("capital_non_encaisse"));
        org.junit.jupiter.api.Assertions.assertThrows(RuntimeException.class,
                () -> CreditClotureResteDuService.voletConnu("AUTRE"));
    }
}
