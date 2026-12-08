package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.portefeuille.MembreAnomalieDto;
import io.digiservices.clients.portefeuille.MembresAnomalieReleveDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository;
import io.digiservices.ecreditservice.repository.MembreAnomalieRepository.OuverteAgence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Le bouton « Vérifier dans SAF » : ce qui se ferme, ce qui reste, ce qui est refusé. */
class MembreAnomalieVerificationServiceTest {

    private EbankingPortefeuilleClient client;
    private MembreAnomalieRepository repository;
    private MembreAnomalieSuiviService suivi;
    private HabilitationService habilitations;
    private DonneesSafService donneesSaf;
    private MembreAnomalieVerificationService service;

    @BeforeEach
    void preparer() {
        client = mock(EbankingPortefeuilleClient.class);
        repository = mock(MembreAnomalieRepository.class);
        suivi = mock(MembreAnomalieSuiviService.class);
        habilitations = mock(HabilitationService.class);
        donneesSaf = mock(DonneesSafService.class);
        MembreAnomalieService releve = new MembreAnomalieService(client, repository, null, null, null,
                habilitations, mock(UserClient.class));
        ReflectionTestUtils.setField(releve, "criteres", MembreAnomalieVerdict.CRITERES_PAR_DEFAUT);
        ReflectionTestUtils.setField(releve, "ageMax", 93);
        service = new MembreAnomalieVerificationService(client, repository, releve, suivi, habilitations,
                donneesSaf, mock(UserClient.class));
        when(habilitations.peutUneDe(eq("u"), anyString(), anyString())).thenReturn(true);
        when(suivi.portee("u")).thenReturn(new MembreAnomalieSuiviService.Portee(false, Set.of("102"), "votre agence"));
        when(repository.ouvertesAvecAgence()).thenReturn(List.of(
                new OuverteAgence(1L, "10200389971", "102"),
                new OuverteAgence(2L, "10200389973", "102"),
                new OuverteAgence(3L, "10200389975", "102"),
                new OuverteAgence(4L, "12900211418", "129")));
        when(repository.cloreApresVerification(any(), any(), anyString())).thenReturn(1);
    }

    /** {@code nbPieces} 0 = aucune pièce ; 1 avec une date = conforme. */
    private static MembreAnomalieDto membre(String code, int nbPieces) {
        return new MembreAnomalieDto(code, "NOM " + code, "102", "CAISSE DE COYAH",
                LocalDate.of(2026, 12, 4), "623169221", "105", "102", LocalDate.of(1990, 1, 1),
                nbPieces, 0, 0, "10201400000001", "U1", "AGENT U1",
                LocalDate.of(2026, 12, 4), 1, null, null);
    }

    @Test
    @DisplayName("conforme en production = fermée ; encore fautive = marquée ; absente = laissée ; hors périmètre = non lue")
    void verifierTout() {
        when(client.getMembresParCodesProduction(anyList())).thenReturn(new MembresAnomalieReleveDto(
                "2026-12-08T10:15:00", List.of(membre("10200389971", 1), membre("10200389973", 0))));

        var r = service.verifierTout("u");

        assertEquals(3, r.verifiees());
        assertEquals(1, r.corrigees());
        assertEquals(1, r.toujoursEnAnomalie());
        assertEquals(1, r.introuvables());
        verify(repository).cloreApresVerification(eq(1L), any(), anyString());
        verify(repository).marquerVerifiee(eq(2L), eq("PIECE"), anyString());
        verify(repository, never()).cloreApresVerification(eq(3L), any(), anyString());
        verify(client).getMembresParCodesProduction(List.of("10200389971", "10200389973", "10200389975"));
    }

    @Test
    @DisplayName("une fiche hors périmètre ne se vérifie pas à l'unité")
    void horsPerimetre() {
        assertThrows(ApiException.class, () -> service.verifierUne("u", 4L));
        verify(client, never()).getMembresParCodesProduction(anyList());
    }

    @Test
    @DisplayName("production fermée (clôture SAF) : refus, rien n'est modifié")
    void productionFermee() {
        when(donneesSaf.productionFermee()).thenReturn(true);
        assertThrows(ApiException.class, () -> service.verifierTout("u"));
        verify(repository, never()).cloreApresVerification(any(), any(), anyString());
    }

    @Test
    @DisplayName("l'Audit seul ne peut pas vérifier")
    void auditSeul() {
        when(habilitations.peutUneDe(eq("u"), anyString(), anyString())).thenReturn(false);
        assertThrows(ApiException.class, () -> service.verifierTout("u"));
    }
}
