package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.portefeuille.PlanCreditSafDto;
import io.digiservices.ecreditservice.dto.ReconstitutionPlanDto;
import io.digiservices.ecreditservice.exception.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** L'apercu de la reconstitution : qui y a droit, et ce que l'ecran lit quand SAF ne repond pas comme attendu. */
class ReconstitutionPlanServiceTest {

    private static final String OPERATIONNEL = "uuid-operationnel";
    private static final String AUTRE = "uuid-autre";

    private EbankingPortefeuilleClient client;
    private HabilitationService habilitations;
    private ReconstitutionPlanService service;

    @BeforeEach
    void preparer() {
        client = mock(EbankingPortefeuilleClient.class);
        habilitations = mock(HabilitationService.class);
        when(habilitations.estOperationnelDsig(OPERATIONNEL)).thenReturn(true);
        when(habilitations.estOperationnelDsig(AUTRE)).thenReturn(false);
        service = new ReconstitutionPlanService(client, habilitations);
    }

    private static PlanCreditSafDto credit() {
        return PlanCreditSafDto.builder().nbCredits(1).codEmpresa("00000").codAgencia("612").numCredito(900020L)
                .tipCredito("7").indEstado("D").monCredito(new BigDecimal("12000000")).monSaldo(new BigDecimal("12000000"))
                .tasaInteres(new BigDecimal("36")).cantCuotas(12).perCuota("ME").tipCuota("1").tipCalendario("2")
                .plazoCredito(360).fecApertura(LocalDate.now().minusDays(10)).fecVencimiento(LocalDate.now().minusDays(10).plusMonths(12))
                .colonnes(List.of("NUM_CUOTA", "FEC_CUOTA", "MON_PRINCIPAL")).typesColonnes(Map.of("NUM_CUOTA", "N", "FEC_CUOTA", "D", "MON_PRINCIPAL", "N"))
                .lignes(new ArrayList<>()).mouvements(new ArrayList<>()).nbDeclencheurs(0).nbColonnesAuto(0).build();
    }

    @Test
    @DisplayName("hors de l'equipe operationnelle de la DSIG : refus, et SAF n'est pas lu")
    void reserveALOperationnel() {
        assertThatThrownBy(() -> service.apercu(AUTRE, "612", 900020L, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("réservée");
        assertThatThrownBy(() -> service.exporter(AUTRE, "612", 900020L, null)).isInstanceOf(ApiException.class);
        verify(client, never()).getPlanCredit(anyString(), anyLong());
        assertThat(service.droits(AUTRE)).containsEntry("peutVoir", false).containsEntry("ecriture", false);
        assertThat(service.droits(OPERATIONNEL)).containsEntry("peutVoir", true).containsEntry("ecriture", false);
    }

    @Test
    @DisplayName("une saisie qui n'est pas un numero est refusee avant toute lecture de SAF")
    void saisieControlee() {
        assertThatThrownBy(() -> service.apercu(OPERATIONNEL, "61 2", 900020L, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.apercu(OPERATIONNEL, "", 900020L, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.apercu(OPERATIONNEL, "612", 0L, null)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.apercu(OPERATIONNEL, "612", null, null)).isInstanceOf(ApiException.class);
        verify(client, never()).getPlanCredit(any(), any());
    }

    @Test
    @DisplayName("credit introuvable, en double, ou SAF muet : un message clair, jamais un plan")
    void safNeRepondPasCommeAttendu() {
        when(client.getPlanCredit("612", 1L)).thenReturn(PlanCreditSafDto.builder().nbCredits(0).build());
        assertThatThrownBy(() -> service.apercu(OPERATIONNEL, "612", 1L, null)).hasMessageContaining("introuvable");

        when(client.getPlanCredit("612", 2L)).thenReturn(PlanCreditSafDto.builder().nbCredits(2).build());
        assertThatThrownBy(() -> service.apercu(OPERATIONNEL, "612", 2L, null)).hasMessageContaining("exactement un");

        when(client.getPlanCredit("612", 3L)).thenThrow(new IllegalStateException("VPN"));
        assertThatThrownBy(() -> service.apercu(OPERATIONNEL, "612", 3L, null))
                .isInstanceOf(ApiException.class).hasMessageContaining("SAF n'a pas répondu");
    }

    @Test
    @DisplayName("l'apercu suit CANT_CUOTAS par defaut, la duree du contrat sur demande, et s'exporte")
    void apercuEtExport() {
        when(client.getPlanCredit("612", 900020L)).thenReturn(credit());

        ReconstitutionPlanDto parDefaut = service.apercu(OPERATIONNEL, " 612 ", 900020L, null);
        assertThat(parDefaut.getSource()).isEqualTo(ReconstitutionPlanDto.Source.CANT_CUOTAS);
        assertThat(parDefaut.getPlanReconstitue()).hasSize(13);

        assertThat(service.apercu(OPERATIONNEL, "612", 900020L, "duree").getSource()).isEqualTo(ReconstitutionPlanDto.Source.DUREE);
        assertThat(service.apercu(OPERATIONNEL, "612", 900020L, "n'importe quoi").getSource())
                .isEqualTo(ReconstitutionPlanDto.Source.CANT_CUOTAS);

        assertThat(service.exporter(OPERATIONNEL, "612", 900020L, null)).hasSizeGreaterThan(2000);
    }
}
