package io.digiservices.ecreditservice.service;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.dto.VerificationMembreDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.CorrectionNumeroMembreRepository;
import io.digiservices.ecreditservice.repository.CorrectionNumeroMembreRepository.Dossier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** Correction du numéro de membre : le cas du numéro ressaisi à l'identique (dossier 10366, 08/12/2026). */
class CorrectionNumeroMembreServiceTest {

    private static final String NUMERO = "80800232725";

    private CorrectionNumeroMembreRepository repository;
    private MembreSafService membreSaf;
    private CorrectionNumeroMembreService service;

    @BeforeEach
    void preparer() {
        repository = mock(CorrectionNumeroMembreRepository.class);
        membreSaf = mock(MembreSafService.class);
        UserClient users = mock(UserClient.class);
        User agent = new User();
        agent.setUserId(7L);
        agent.setRole("AGENT_CREDIT");
        when(users.getUserByUuid("u")).thenReturn(agent);
        service = new CorrectionNumeroMembreService(repository, membreSaf, users);
    }

    private void dossier(boolean inconnu) {
        when(repository.dossier(10366L)).thenReturn(Optional.of(
                new Dossier(10366L, NUMERO, "GUILAVOGUI", "GUEVRO", "EN_ATTENTE", 1L, 1L, 7L, 7L, inconnu)));
    }

    private void saf(String etat) {
        when(membreSaf.verifier(NUMERO)).thenReturn(VerificationMembreDto.builder()
                .numero(NUMERO).etat(etat).nomClient("GUEVRO GUILAVOGUI").codAgencia("808").build());
    }

    @Test
    @DisplayName("même numéro, marqué inconnu, désormais trouvé dans SAF : reconfirmé et tracé")
    void reconfirmation() {
        dossier(true);
        saf(VerificationMembreDto.TROUVE);
        assertTrue(service.corriger("u", 10366L, NUMERO, null).trouve());
        verify(repository).corriger(10366L, NUMERO, "GUEVRO GUILAVOGUI", "808");
        verify(repository).tracer(eq(10366L), eq(NUMERO), eq(NUMERO), anyString(), anyString(),
                eq("Numéro reconfirmé : désormais connu de SAF"), eq(7L), anyString(), eq("AGENT_CREDIT"));
    }

    @Test
    @DisplayName("même numéro toujours inconnu de SAF : refusé, rien n'est écrit")
    void toujoursInconnu() {
        dossier(true);
        saf(VerificationMembreDto.INCONNU);
        assertThrows(ApiException.class, () -> service.corriger("u", 10366L, NUMERO, null));
        verify(repository, never()).corriger(any(), any(), any(), any());
    }

    @Test
    @DisplayName("même numéro sur un dossier déjà confirmé : refusé sans interroger SAF")
    void dejaConfirme() {
        dossier(false);
        assertThrows(ApiException.class, () -> service.corriger("u", 10366L, NUMERO, null));
        verify(membreSaf, never()).verifier(anyString());
    }
}
