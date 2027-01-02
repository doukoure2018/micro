package io.digiservices.ebanking.controller;

import io.digiservices.clients.portefeuille.PlanCreditEcritureDto;
import io.digiservices.clients.portefeuille.PlanCreditEcritureResultat;
import io.digiservices.ebanking.repository.PlanCreditEcritureRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** L'adresse d'ecriture du plan : eteinte sans cle, fermee a une cle fausse, et liee au credit de l'adresse. */
class PlanCreditEcritureControllerTest {

    private PlanCreditEcritureRepository repository;
    private PlanCreditEcritureController controller;

    @BeforeEach
    void preparer() {
        repository = mock(PlanCreditEcritureRepository.class);
        controller = new PlanCreditEcritureController(repository);
    }

    private static PlanCreditEcritureDto demande() {
        return PlanCreditEcritureDto.builder().codAgencia("419").numCredito(900012L).build();
    }

    @Test
    @DisplayName("sans cle configuree la fonction est eteinte : 503, meme avec une cle presentee")
    void eteinte() {
        ReflectionTestUtils.setField(controller, "cle", "");
        assertThat(controller.ecrire("419", 900012L, demande(), "n'importe").getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        assertThat(controller.ecrire("419", 900012L, demande(), null).getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
        verify(repository, never()).ecrire(any());
        when(repository.droits()).thenReturn(Map.of("modification", true));
        assertThat(controller.capacite().getBody()).containsEntry("actif", false).containsEntry("modification", true);
    }

    @Test
    @DisplayName("cle absente ou fausse : 403, rien n'est ecrit")
    void cleFausse() {
        ReflectionTestUtils.setField(controller, "cle", "la-bonne");
        assertThat(controller.ecrire("419", 900012L, demande(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(controller.ecrire("419", 900012L, demande(), "la-mauvaise").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        verify(repository, never()).ecrire(any());
    }

    @Test
    @DisplayName("la demande doit porter sur le credit de l'adresse")
    void creditDeLAdresse() {
        ReflectionTestUtils.setField(controller, "cle", "la-bonne");
        Object corps = controller.ecrire("419", 900013L, demande(), "la-bonne").getBody();
        assertThat(corps).isInstanceOf(PlanCreditEcritureResultat.class);
        assertThat(((PlanCreditEcritureResultat) corps).isEcrit()).isFalse();
        verify(repository, never()).ecrire(any());

        when(repository.ecrire(any())).thenReturn(PlanCreditEcritureResultat.builder().ecrit(true).lignesAjoutees(8).build());
        Object fait = controller.ecrire("419", 900012L, demande(), "la-bonne").getBody();
        assertThat(((PlanCreditEcritureResultat) fait).isEcrit()).isTrue();
        assertThat(controller.capacite().getBody()).containsEntry("actif", true);
    }
}
