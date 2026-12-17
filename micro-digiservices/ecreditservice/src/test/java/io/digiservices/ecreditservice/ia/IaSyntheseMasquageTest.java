package io.digiservices.ecreditservice.ia;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.service.AnalyseFinanciereService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** La synthese IA est cachee aux directeurs d'agence pour le moment (17/12/2026). */
class IaSyntheseMasquageTest {

    private final IaSyntheseDossierRepository repository = mock(IaSyntheseDossierRepository.class);
    private final UserClient users = mock(UserClient.class);
    private IaSyntheseDossierService service;

    private void compte(String uuid, String role) {
        User u = new User();
        u.setRole(role);
        when(users.getUserByUuid(uuid)).thenReturn(u);
    }

    @BeforeEach
    void preparer() {
        service = new IaSyntheseDossierService(repository, mock(AnalyseFinanciereService.class), users,
                new ObjectMapper(), true, "cle-de-test", "claude-opus-5-5", "low",
                BigDecimal.valueOf(4), BigDecimal.valueOf(20));
        compte("da", "DA");
        compte("ra", "RA");
        compte("dr", "DR");
        when(repository.derniere(12L)).thenReturn(Optional.of(Map.of("statut", "PRETE")));
    }

    @Test
    void cachee_auDaEtAuRa_commeSiLaFonctionEtaitEteinte() {
        for (String uuid : new String[]{"da", "ra", "inconnu"}) {
            Map<String, Object> r = service.derniere(uuid, 12L);
            assertThat(r.get("actif")).isEqualTo(false);
            assertThat(r.get("synthese")).isNull();
        }
        verify(repository, never()).derniere(12L);
        assertThatThrownBy(() -> service.regenerer("da", 12L))
                .hasMessageContaining("pas ouverte à votre profil");
    }

    @Test
    void visible_pourLesAutresProfils_etPourTousSiLaListeEstVide() {
        assertThat(service.derniere("dr", 12L).get("synthese")).isNotNull();
        ReflectionTestUtils.setField(service, "rolesMasques", "");
        assertThat(service.derniere("da", 12L).get("actif")).isEqualTo(true);
        assertThat(service.derniere("da", 12L).get("synthese")).isNotNull();
    }
}
