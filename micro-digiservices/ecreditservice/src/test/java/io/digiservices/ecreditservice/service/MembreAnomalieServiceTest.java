package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.portefeuille.MembreAnomalieDto;
import io.digiservices.clients.portefeuille.MembresAnomalieReleveDto;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository;
import io.digiservices.ecreditservice.repository.AlerteDestinatairesRepository.Destinataire;
import io.digiservices.ecreditservice.repository.AlerteJournalRepository;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.Ligne;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.Nouvelle;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.Ouverte;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.Releve;
import io.digiservices.ecreditservice.service.MembreAnomalieService.Bilan;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Le releve des membres en anomalie : ce qui s'ouvre, ce qui se ferme, ce qui part par courriel. */
class MembreAnomalieServiceTest {

    private static final LocalDateTime COPIE = LocalDateTime.of(2026, 12, 4, 17, 28);
    private static final LocalDate JOUR = LocalDate.of(2026, 12, 5);

    private EbankingPortefeuilleClient client;
    private MembreAnomalieRepository repository;
    private AlerteDestinatairesRepository destinataires;
    private AlerteJournalRepository journal;
    private ApplicationEventPublisher publisher;
    private MembreAnomalieService service;

    @BeforeEach
    void preparer() {
        client = mock(EbankingPortefeuilleClient.class);
        repository = mock(MembreAnomalieRepository.class);
        destinataires = mock(AlerteDestinatairesRepository.class);
        journal = mock(AlerteJournalRepository.class);
        publisher = mock(ApplicationEventPublisher.class);
        service = new MembreAnomalieService(client, repository, destinataires, journal, publisher,
                mock(HabilitationService.class), mock(UserClient.class));
        ReflectionTestUtils.setField(service, "depuis", "2026-12-04");
        ReflectionTestUtils.setField(service, "criteres", MembreAnomalieVerdict.CRITERES_PAR_DEFAUT);
        ReflectionTestUtils.setField(service, "ageMax", 93);
        when(destinataires.porteursParRoleOuDepartement("ANOMALIES_MEMBRES"))
                .thenReturn(List.of(new Destinataire("dsig@crg.gn", "DSIG", List.of(), 7L, null)));
    }

    private static MembreAnomalieDto membre(String code, int sansDate, String usager) {
        return new MembreAnomalieDto(code, "NOM " + code, "952", "CAISSE DE MATOTO",
                LocalDate.of(2026, 12, 4), "623169221", "105", "102", LocalDate.of(1990, 1, 1),
                1, sansDate, 0, "95201400000001", usager, usager == null ? null : "AGENT " + usager,
                LocalDate.of(2026, 12, 4), 1, null, null);
    }

    private static Ligne ligne(long id, String code, LocalDate detecte) {
        return new Ligne(id, code, "NOM " + code, "952", "CAISSE DE MATOTO", LocalDate.of(2026, 12, 4),
                "EXPIRATION", "CFANTA128", "FANTA CAMARA-128", "COMPTE", detecte);
    }

    @Test
    @DisplayName("V234 : un membre corrige en production apres la sauvegarde n'est pas rouvert par elle")
    void corrigeEnProductionNonRouvert() {
        when(repository.ouvertes()).thenReturn(List.of());
        when(repository.fermesParVerificationApres(COPIE)).thenReturn(java.util.Set.of("A"));
        when(repository.ouvrir(any(), eq(COPIE))).thenReturn(10L);

        service.enregistrer(List.of(membre("A", 1, "U1"), membre("B", 1, "U2")), COPIE);

        ArgumentCaptor<Nouvelle> ouverts = ArgumentCaptor.forClass(Nouvelle.class);
        verify(repository, times(1)).ouvrir(ouverts.capture(), eq(COPIE));
        assertEquals("B", ouverts.getValue().codCliente());
    }

    @Test
    @DisplayName("un nouveau s'ouvre, un connu se rafraichit, un corrige et un disparu se ferment avec leur motif")
    void rapprochement() {
        when(repository.ouvertes()).thenReturn(List.of(
                new Ouverte(1L, "A"), new Ouverte(2L, "B"), new Ouverte(3L, "C")));
        when(repository.ouvrir(any(), eq(COPIE))).thenReturn(10L);
        when(repository.ligne(2L)).thenReturn(Optional.of(ligne(2, "B", JOUR.minusDays(3))));
        when(repository.ligne(3L)).thenReturn(Optional.of(ligne(3, "C", JOUR.minusDays(1))));
        when(repository.clore(any(), anyString(), any())).thenReturn(1);
        when(repository.lignesOuvertes()).thenReturn(List.of(
                ligne(1, "A", JOUR.minusDays(2)), ligne(10, "N", JOUR)));

        Bilan b = service.enregistrer(List.of(
                membre("A", 1, "CFANTA128"),     // connu, toujours en anomalie
                membre("B", 0, "CFANTA128"),     // connu, fiche devenue conforme
                membre("N", 1, "CFANTA128"),     // nouveau
                membre("N", 1, "CFANTA128"),     // le meme deux fois : ignore
                membre("X", 0, "CFANTA128")),    // conforme, jamais signale
                COPIE);

        verify(repository).rafraichir(eq(1L), any());
        verify(repository, times(1)).ouvrir(any(), eq(COPIE));
        verify(repository).clore(2L, "CORRIGE", COPIE);
        verify(repository).clore(3L, "DISPARU", COPIE);
        assertEquals(4, b.lus());
        assertEquals(List.of("N"), b.nouveaux().stream().map(Ligne::codCliente).toList());
        assertEquals(List.of("A"), b.anciens().stream().map(Ligne::codCliente).toList());
        assertEquals(2, b.corriges().size());
    }

    @Test
    @DisplayName("le createur ecrit au journal est celui du compte ; sans compte, la ligne n'invente personne")
    void createurAuJournal() {
        when(repository.ouvertes()).thenReturn(List.of());
        when(repository.ouvrir(any(), any())).thenReturn(1L, 2L);
        when(repository.lignesOuvertes()).thenReturn(List.of());
        service.enregistrer(List.of(membre("A", 1, "CFANTA128"), membre("B", 1, null)), COPIE);

        ArgumentCaptor<Nouvelle> n = ArgumentCaptor.forClass(Nouvelle.class);
        verify(repository, times(2)).ouvrir(n.capture(), eq(COPIE));
        assertEquals("CFANTA128", n.getAllValues().get(0).creePar());
        assertEquals("COMPTE", n.getAllValues().get(0).sourceCreateur());
        assertEquals("95201400000001", n.getAllValues().get(0).numCuenta());
        assertNull(n.getAllValues().get(1).creePar());
        assertNull(n.getAllValues().get(1).numCuenta());
    }

    @Test
    @DisplayName("la meme sauvegarde que la veille : pas de lecture, pas de liste, un seul avertissement")
    void sauvegardeNonRenouvelee() {
        when(client.getDateCopieSauvegarde()).thenReturn(Map.of("dateCopie", COPIE.toString()));
        when(repository.dernierReleve()).thenReturn(Optional.of(
                new Releve(LocalDateTime.now().minusDays(1), COPIE)));

        // Avant l'heure d'avertissement : on attend la restauration, en silence.
        String tot = service.relever(false);
        assertTrue(tot.contains("déjà relevée"), tot);
        verify(publisher, never()).publishEvent(any(Object.class));

        // A la derniere tentative : un avertissement, et la trace qui empeche le suivant.
        String tard = service.relever(true);
        assertTrue(tard.contains("non renouvelée"), tard);
        verify(repository).releve(eq("NON_RENOUVELEE"), eq(COPIE), any(), any(), any(), any(), eq(1));
        verify(client, never()).getMembresAnomalie(anyString());

        when(repository.avertiAujourdhui()).thenReturn(true);
        service.relever(true);
        verify(publisher, times(1)).publishEvent(any(Object.class));
    }

    @Test
    @DisplayName("une sauvegarde plus recente : le releve se fait, le courriel part, le releve est trace")
    void releveNormal() {
        when(client.getDateCopieSauvegarde()).thenReturn(Map.of("dateCopie", COPIE.toString()));
        when(repository.dernierReleve()).thenReturn(Optional.of(
                new Releve(LocalDateTime.now().minusDays(1), COPIE.minusDays(1))));
        when(client.getMembresAnomalie("2026-12-04")).thenReturn(
                new MembresAnomalieReleveDto(COPIE.toString(), List.of(membre("N", 1, "CFANTA128"))));
        when(repository.ouvertes()).thenReturn(List.of());
        when(repository.ouvrir(any(), eq(COPIE))).thenReturn(10L);
        when(repository.lignesOuvertes()).thenReturn(List.of(ligne(10, "N", LocalDate.now())));

        String r = service.relever(false);

        assertTrue(r.contains("1 en anomalie dont 1 nouveau"), r);
        verify(publisher, times(1)).publishEvent(any(Object.class));
        verify(repository).releve("FAIT", COPIE, 1, 1, 1, 0, 1);
    }

    @Test
    @DisplayName("rien en anomalie et rien de corrige : aucun courriel, mais le releve est trace")
    void rienASignaler() {
        when(client.getDateCopieSauvegarde()).thenReturn(Map.of());
        when(repository.dernierReleve()).thenReturn(Optional.empty());
        when(client.getMembresAnomalie("2026-12-04")).thenReturn(
                new MembresAnomalieReleveDto(null, List.of(membre("X", 0, "CFANTA128"))));
        when(repository.ouvertes()).thenReturn(List.of());
        when(repository.lignesOuvertes()).thenReturn(List.of());

        service.relever(false);

        verify(publisher, never()).publishEvent(any(Object.class));
        verify(repository).releve("FAIT", null, 1, 0, 0, 0, 0);
    }

    @Test
    @DisplayName("le courriel nomme le membre, l'anomalie en clair, l'usager et l'anciennete ; jamais de telephone")
    void courriel() {
        Bilan b = new Bilan(48, List.of(ligne(10, "95200389001", JOUR)),
                List.of(ligne(1, "95200388001", JOUR.minusDays(4))),
                List.of(ligne(2, "95200387001", JOUR.minusDays(2))));
        String c = MembreAnomalieService.corps(b, COPIE, LocalDate.of(2026, 12, 4), JOUR, false);

        assertTrue(c.contains("2 membre(s) en anomalie"));
        assertTrue(c.contains("données du <b>04/12/2026 à 17h28</b>"));
        assertTrue(c.contains("95200389001"));
        assertTrue(c.contains("date d'expiration de la pièce d'identité"));
        assertTrue(c.contains("CFANTA128 — FANTA CAMARA-128"));
        assertTrue(c.contains("usager du point de service 128"), "l'usager n'est pas du point de service du membre");
        assertTrue(c.contains("4 j"));
        assertTrue(c.contains("le plus ancien depuis 4 jour(s)"));
        assertTrue(c.contains("95200387001"), "les corriges sont nommes");
        assertFalse(c.contains("623169221"), "aucun telephone dans le courriel");
        assertFalse(c.contains("Essai"));
    }

    @Test
    @DisplayName("un membre sans compte est dit sans createur, et un nom venu de SAF ne casse pas le HTML")
    void courrielCasLimites() {
        Ligne sansCompte = new Ligne(1L, "95200389002", "A <B> & C", "952", "CAISSE DE MATOTO",
                LocalDate.of(2026, 12, 4), "PIECE", null, null, null, JOUR);
        Ligne parPiece = new Ligne(2L, "95200389003", "NOM", "952", "CAISSE DE MATOTO",
                LocalDate.of(2026, 12, 4), "EXPIRATION", "OTRAORE952", "OUMAR TRAORE-952", "PIECE", JOUR);
        String t = MembreAnomalieService.tableau(List.of(sansCompte, parPiece), JOUR, 150);
        assertTrue(t.contains("inconnu : aucun compte"));
        assertTrue(t.contains("A &lt;B&gt; &amp; C"));
        assertTrue(t.contains("saisie de la pièce"));
        assertFalse(t.contains("usager du point de service"), "952 est bien le point de service du membre");
        assertTrue(MembreAnomalieService.tableau(List.of(sansCompte, parPiece), JOUR, 1)
                .contains("1 autre(s) ligne(s) non affichée(s)"));
    }

    @Test
    @DisplayName("le point de service de l'usager se lit dans les trois derniers chiffres de son code")
    void agenceDeLUsager() {
        assertEquals("128", MembreAnomalieService.agenceDeLUsager("CFANTA128"));
        assertNull(MembreAnomalieService.agenceDeLUsager("CRGE30QM"));
        assertNull(MembreAnomalieService.agenceDeLUsager(null));
    }

    @Test
    @DisplayName("chaque directeur d'agence ne recoit que les membres de son agence, et rien si elle n'en a pas")
    void envoiAuxDirecteursDAgence() {
        ReflectionTestUtils.setField(service, "envoiDa", true);
        when(client.getDateCopieSauvegarde()).thenReturn(Map.of("dateCopie", COPIE.toString()));
        when(repository.dernierReleve()).thenReturn(Optional.empty());
        when(client.getMembresAnomalie("2026-12-04")).thenReturn(
                new MembresAnomalieReleveDto(COPIE.toString(), List.of(membre("95200389001", 1, "CFANTA952"))));
        when(repository.ouvertes()).thenReturn(List.of());
        when(repository.ouvrir(any(Nouvelle.class), any())).thenReturn(1L);
        when(repository.lignesOuvertes()).thenReturn(List.of(new Ligne(1L, "95200389001", "NOM", "952",
                "CAISSE DE MATOTO", LocalDate.of(2026, 12, 4), "EXPIRATION", "CFANTA952", "AGENT", "COMPTE", JOUR)));
        when(destinataires.das()).thenReturn(List.of(
                new Destinataire("da.matoto@crg.gn", "DA MATOTO", List.of("952", "957"), 11L, 3L),
                new Destinataire("da.kindia@crg.gn", "DA KINDIA", List.of("121"), 12L, 4L),
                new Destinataire("dsig@crg.gn", "DA ET DSIG", List.of("952"), 7L, 3L)));

        String message = service.relever(false);

        assertTrue(message.contains("1 courriel(s) réseau, 1 courriel(s) aux directeurs d'agence"), message);
        verify(journal).envoi(eq("MEMBRE_ANOMALIE"), eq("EMAIL"), eq("da.matoto@crg.gn"), eq(11L), eq("DA"), eq(3L),
                anyString(), eq(1));
        verify(journal, never()).envoi(anyString(), anyString(), eq("da.kindia@crg.gn"), any(), any(), any(),
                anyString(), any());
        verify(journal, times(1)).envoi(anyString(), anyString(), eq("dsig@crg.gn"), any(), any(), any(),
                anyString(), any());
        verify(repository).releve("FAIT", COPIE, 1, 1, 1, 0, 2);
    }

    @Test
    @DisplayName("un envoi aux directeurs d'agence en echec n'empeche pas le releve de s'ecrire")
    void envoiDaEnEchec() {
        ReflectionTestUtils.setField(service, "envoiDa", true);
        when(client.getDateCopieSauvegarde()).thenReturn(Map.of("dateCopie", COPIE.toString()));
        when(repository.dernierReleve()).thenReturn(Optional.empty());
        when(client.getMembresAnomalie("2026-12-04")).thenReturn(
                new MembresAnomalieReleveDto(COPIE.toString(), List.of(membre("95200389001", 1, "CFANTA952"))));
        when(repository.ouvertes()).thenReturn(List.of());
        when(repository.ouvrir(any(Nouvelle.class), any())).thenReturn(1L);
        when(repository.lignesOuvertes()).thenReturn(List.of(new Ligne(1L, "95200389001", "NOM", "952",
                "CAISSE DE MATOTO", LocalDate.of(2026, 12, 4), "EXPIRATION", "CFANTA952", "AGENT", "COMPTE", JOUR)));
        when(destinataires.das()).thenThrow(new IllegalStateException("base indisponible"));

        service.relever(false);

        verify(repository).releve("FAIT", COPIE, 1, 1, 1, 0, 1);
    }

    @Test
    @DisplayName("le courriel du directeur d'agence dit qu'il ne porte que sur son agence")
    void courrielDuDirecteurDAgence() {
        Ligne matoto = new Ligne(1L, "95200389001", "NOM", "952", "CAISSE DE MATOTO",
                LocalDate.of(2026, 12, 4), "EXPIRATION", "CFANTA952", "AGENT", "COMPTE", JOUR);
        Ligne kindia = new Ligne(2L, "12100389002", "NOM", "121", "CAISSE DE KINDIA",
                LocalDate.of(2026, 12, 4), "EXPIRATION", "X121", "AGENT", "COMPTE", JOUR);
        Bilan reseau = new Bilan(2, List.of(matoto, kindia), List.of(), List.of(kindia));
        Bilan sien = MembreAnomalieService.pourAgence(reseau,
                List.of(membre("95200389001", 1, "CFANTA952"), membre("95200389009", 0, "CFANTA952")), List.of("952"));
        assertEquals(2, sien.lus(), "deux membres controles dans l'agence");
        assertEquals(1, sien.enAnomalie());
        assertTrue(sien.corriges().isEmpty(), "la correction de Kindia ne regarde pas Matoto");
        String c = MembreAnomalieService.corps(sien, COPIE, LocalDate.of(2026, 12, 4), JOUR, false,
                MembreAnomalieService.NOTE_DA);
        assertTrue(c.contains("votre agence"));
        assertTrue(c.contains("95200389001"));
        assertFalse(c.contains("12100389002"), "aucun membre d'une autre agence");
    }
}
