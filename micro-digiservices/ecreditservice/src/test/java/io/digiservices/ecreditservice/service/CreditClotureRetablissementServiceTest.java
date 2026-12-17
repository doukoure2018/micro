package io.digiservices.ecreditservice.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.digiservices.clients.EbankingPortefeuilleClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.clients.portefeuille.DossierCreditClotureSafDto;
import io.digiservices.clients.portefeuille.DossierCreditClotureSafDto.EcheanceDto;
import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.repository.CreditClotureResteDuRepository;
import io.digiservices.ecreditservice.repository.CreditClotureRetablissementRepository;
import io.digiservices.ecreditservice.repository.CreditClotureRetablissementRepository.Ligne;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CreditClotureRetablissementServiceTest {

    private final CreditClotureResteDuRepository anomalies = mock(CreditClotureResteDuRepository.class);
    private final CreditClotureRetablissementRepository repository = mock(CreditClotureRetablissementRepository.class);
    private final EbankingPortefeuilleClient saf = mock(EbankingPortefeuilleClient.class);
    private final UserClient users = mock(UserClient.class);
    private final SlackNotifier slack = mock(SlackNotifier.class);
    private final HabilitationService habilitations = mock(HabilitationService.class);
    private CreditClotureRetablissementService service;

    private static DossierCreditClotureSafDto dossier(String etat, long solde) {
        return DossierCreditClotureSafDto.builder().codAgencia("913").numCredito(532224L).indEstado(etat)
                .monSaldo(BigDecimal.valueOf(solde)).monCredito(BigDecimal.valueOf(16_500_000))
                .echeancesOuvertes(List.of(
                        EcheanceDto.builder().numCuota(1).salPrincipal(BigDecimal.valueOf(8_250_000))
                                .salInt(BigDecimal.valueOf(1_485_000)).build(),
                        EcheanceDto.builder().numCuota(2).salPrincipal(BigDecimal.valueOf(8_250_000))
                                .salInt(BigDecimal.valueOf(247_500)).build()))
                .build();
    }

    @BeforeEach
    void preparer() {
        service = new CreditClotureRetablissementService(anomalies, repository, saf, users, slack,
                new ObjectMapper().registerModule(new JavaTimeModule()), habilitations);
        ReflectionTestUtils.setField(service, "cle", "cle-de-test");
        ReflectionTestUtils.setField(service, "plafondJour", 20);
        // Un MANAGER du departement operationnel de la DSIG : le seul profil qui ecrit dans SAF.
        User ope = new User();
        ope.setUserId(1L);
        ope.setRole("MANAGER");
        when(users.getUserByUuid("ope")).thenReturn(ope);
        when(habilitations.estOperationnelDsig("ope")).thenReturn(true);
        // L'administrateur n'est pas de l'equipe operationnelle : il est refuse comme les autres.
        User admin = new User();
        admin.setUserId(3L);
        admin.setRole("SUPER_ADMIN");
        when(users.getUserByUuid("admin")).thenReturn(admin);
        User da = new User();
        da.setUserId(2L);
        da.setRole("DA");
        when(users.getUserByUuid("da")).thenReturn(da);
        when(anomalies.cle(7L)).thenReturn(Optional.of(new String[]{"913", "532224"}));
        when(repository.ouvrir(any())).thenReturn(40L);
        when(repository.parId(40L)).thenReturn(Optional.of(mock(Ligne.class)));
    }

    @Test
    void retablit_photoAvantEcriture_puisRelecture() {
        when(saf.getDossierCreditCloture("913", 532224L))
                .thenReturn(dossier("C", 0), dossier("D", 16_500_000));
        when(saf.retablirCreditCloture(eq("913"), eq(532224L), any(), eq("cle-de-test")))
                .thenReturn(Map.of("lignes", 1));

        service.retablir("ope", 7L, "Clôture à tort, compte approvisionné", 532224L, false);

        var ordre = org.mockito.Mockito.inOrder(repository, saf);
        ordre.verify(repository).ouvrir(any());
        ordre.verify(saf).retablirCreditCloture(eq("913"), eq(532224L),
                org.mockito.ArgumentMatchers.argThat(c -> c.compareTo(BigDecimal.valueOf(16_500_000)) == 0),
                eq("cle-de-test"));
        verify(repository).terminer(eq(40L), eq("RETABLI"), eq("D"), any(), isNull());
        verify(repository).cloreAnomalie(eq(7L), any());
    }

    @Test
    void safRefuse_rienNEstAnnonceCommeFait() {
        when(saf.getDossierCreditCloture("913", 532224L)).thenReturn(dossier("C", 0), dossier("C", 0));
        when(saf.retablirCreditCloture(anyString(), anyLong(), any(), anyString()))
                .thenReturn(Map.of("lignes", 0));

        assertThatThrownBy(() -> service.retablir("ope", 7L, "Clôture à tort constatée", 532224L, false))
                .isInstanceOf(ApiException.class).hasMessageContaining("Rien n'a été modifié");
        verify(repository).terminer(eq(40L), eq("ECHEC"), eq("C"), any(), anyString());
        verify(repository, never()).cloreAnomalie(anyLong(), any());
    }

    @Test
    void appelPerduMaisEcritureFaite_laRelectureFaitFoi() {
        when(saf.getDossierCreditCloture("913", 532224L))
                .thenReturn(dossier("C", 0), dossier("D", 16_500_000));
        when(saf.retablirCreditCloture(anyString(), anyLong(), any(), anyString()))
                .thenThrow(new RuntimeException("Read timed out"));

        service.retablir("ope", 7L, "Clôture à tort constatée", 532224L, false);
        verify(repository).terminer(eq(40L), eq("RETABLI"), eq("D"), any(), isNull());
    }

    @Test
    void gardes_avantTouteEcriture() {
        when(saf.getDossierCreditCloture("913", 532224L)).thenReturn(dossier("C", 0));

        assertThatThrownBy(() -> service.retablir("da", 7L, "Clôture à tort constatée", 532224L, false))
                .hasMessageContaining("réservé à l'équipe opérationnelle");
        assertThatThrownBy(() -> service.retablir("admin", 7L, "Clôture à tort constatée", 532224L, false))
                .hasMessageContaining("réservé à l'équipe opérationnelle");
        assertThatThrownBy(() -> service.retablir("ope", 7L, "court", 532224L, false))
                .hasMessageContaining("motif est obligatoire");
        assertThatThrownBy(() -> service.retablir("ope", 7L, "Clôture à tort constatée", 532225L, false))
                .hasMessageContaining("ne correspond pas");
        when(repository.ecritsAujourdhui(1L)).thenReturn(20);
        assertThatThrownBy(() -> service.retablir("ope", 7L, "Clôture à tort constatée", 532224L, false))
                .hasMessageContaining("Plafond journalier");
        when(repository.ecritsAujourdhui(1L)).thenReturn(0);
        when(repository.vivant("913", 532224L)).thenReturn(true);
        assertThatThrownBy(() -> service.retablir("ope", 7L, "Clôture à tort constatée", 532224L, false))
                .hasMessageContaining("déjà un rétablissement");

        ReflectionTestUtils.setField(service, "cle", "");
        assertThatThrownBy(() -> service.retablir("ope", 7L, "Clôture à tort constatée", 532224L, false))
                .hasMessageContaining("pas activé");

        verify(saf, never()).retablirCreditCloture(anyString(), anyLong(), any(), anyString());
        verify(repository, never()).ouvrir(any());
    }

    @Test
    void refinancementProbable_bloqueTantQueNonLeve() {
        DossierCreditClotureSafDto refi = dossier("C", 0);
        refi.setCreditSuivant(540001L);
        when(saf.getDossierCreditCloture("913", 532224L)).thenReturn(refi);

        assertThatThrownBy(() -> service.retablir("ope", 7L, "Clôture à tort constatée", 532224L, false))
                .hasMessageContaining("blocage doit être levé");
        verify(saf, never()).retablirCreditCloture(anyString(), anyLong(), any(), anyString());
    }

    private static CreditClotureRetablissementRepository.PourRetour retabli() {
        return new CreditClotureRetablissementRepository.PourRetour(40L, 7L, "913", 532224L, "RETABLI",
                "C", BigDecimal.ZERO, "D", BigDecimal.valueOf(16_500_000), 2,
                BigDecimal.valueOf(16_500_000), BigDecimal.valueOf(18_232_500), 1);
    }

    private static DossierCreditClotureSafDto avecRecus(DossierCreditClotureSafDto d, int n) {
        d.setNbRecusTotal(n);
        return d;
    }

    @Test
    void retour_remetLEtatInitial_quandRienNABouge() {
        when(repository.pourRetour(40L)).thenReturn(Optional.of(retabli()));
        when(saf.getDossierCreditCloture("913", 532224L))
                .thenReturn(avecRecus(dossier("D", 16_500_000), 1), avecRecus(dossier("C", 0), 1));
        when(saf.annulerRetablissement(eq("913"), eq(532224L), eq("C"), any(), any(), eq(2), any(), any(),
                eq(1), eq("cle-de-test"))).thenReturn(Map.of("lignes", 1));

        service.annuler("ope", 40L, "Rétablissement fait par erreur", 532224L);

        verify(repository).annuler(eq(40L), eq(1L), anyString(), eq("Rétablissement fait par erreur"));
    }

    @Test
    void retour_refuse_quandUnPaiementEstArrive() {
        when(repository.pourRetour(40L)).thenReturn(Optional.of(retabli()));
        when(saf.getDossierCreditCloture("913", 532224L)).thenReturn(avecRecus(dossier("D", 16_500_000), 2));

        assertThatThrownBy(() -> service.annuler("ope", 40L, "Rétablissement fait par erreur", 532224L))
                .hasMessageContaining("un paiement a été enregistré");
        verify(saf, never()).annulerRetablissement(anyString(), anyLong(), anyString(), any(), any(),
                org.mockito.ArgumentMatchers.anyInt(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), anyString());
        verify(repository, never()).annuler(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void retour_refuse_quandLeCreditOuLEcheancierAChange() {
        when(repository.pourRetour(40L)).thenReturn(Optional.of(retabli()));
        when(saf.getDossierCreditCloture("913", 532224L)).thenReturn(avecRecus(dossier("D", 8_250_000), 1));
        assertThatThrownBy(() -> service.annuler("ope", 40L, "Rétablissement fait par erreur", 532224L))
                .hasMessageContaining("a été modifié depuis");

        DossierCreditClotureSafDto planChange = avecRecus(dossier("D", 16_500_000), 1);
        planChange.setEcheancesOuvertes(List.of(planChange.getEcheancesOuvertes().get(1)));
        when(saf.getDossierCreditCloture("913", 532224L)).thenReturn(planChange);
        assertThatThrownBy(() -> service.annuler("ope", 40L, "Rétablissement fait par erreur", 532224L))
                .hasMessageContaining("l'échéancier ouvert a changé");
        verify(repository, never()).annuler(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void retour_safRefuse_leStatutResteRetabli() {
        when(repository.pourRetour(40L)).thenReturn(Optional.of(retabli()));
        when(saf.getDossierCreditCloture("913", 532224L)).thenReturn(avecRecus(dossier("D", 16_500_000), 1));
        when(saf.annulerRetablissement(anyString(), anyLong(), anyString(), any(), any(),
                org.mockito.ArgumentMatchers.anyInt(), any(), any(), org.mockito.ArgumentMatchers.anyInt(), anyString()))
                .thenReturn(Map.of("lignes", 0));

        assertThatThrownBy(() -> service.annuler("ope", 40L, "Rétablissement fait par erreur", 532224L))
                .hasMessageContaining("Rien n'a été modifié");
        assertThatThrownBy(() -> service.annuler("da", 40L, "Rétablissement fait par erreur", 532224L))
                .hasMessageContaining("réservé à l'équipe opérationnelle");
        verify(repository, never()).annuler(anyLong(), anyLong(), anyString(), anyString());
    }

    @Test
    void creditDejaRouvert_refuseSansEcrire() {
        when(saf.getDossierCreditCloture("913", 532224L)).thenReturn(dossier("D", 16_500_000));

        assertThatThrownBy(() -> service.retablir("ope", 7L, "Clôture à tort constatée", 532224L, false))
                .hasMessageContaining("n'est plus clôturé");
        verify(repository, never()).ouvrir(any());
        assertThat(service.actif()).isTrue();
    }
}
