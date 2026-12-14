package io.digiservices.ecreditservice.mobile.service;

import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.mobile.dto.MobileDtos.CorrectionsDuPointDeService;
import io.digiservices.ecreditservice.mobile.dto.MobileDtos.Indicateurs;
import io.digiservices.ecreditservice.mobile.dto.MobileDtos.MembresDuPortefeuille;
import io.digiservices.ecreditservice.mobile.repository.MobileIndicateursRepository;
import io.digiservices.ecreditservice.repository.CorrectionLotRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class MobileIndicateursServiceTest {

    private final UserClient userClient = mock(UserClient.class);
    private final MobileIndicateursRepository repository = mock(MobileIndicateursRepository.class);
    private final CorrectionLotRepository corrections = mock(CorrectionLotRepository.class);
    private final MobileIndicateursService service = new MobileIndicateursService(userClient, repository, corrections);

    private User agent() {
        User u = new User();
        u.setUserId(7L);
        u.setRole("AGENT_CREDIT");
        u.setPointventeId(3L);
        return u;
    }

    private static Map<String, Object> fiche(String cod, String etat, Object dateFin, Long saisiPar) {
        Map<String, Object> f = new HashMap<>();
        f.put("codCliente", cod);
        f.put("nomMembre", "Membre " + cod);
        f.put("etat", etat);
        f.put("dateFin", dateFin);
        f.put("dateImport", Timestamp.valueOf(LocalDateTime.now().minusDays(12)));
        f.put("saisiParUserId", saisiPar);
        f.put("anomalies", "EXPIRATION");
        return f;
    }

    @Test
    void uneClassePerdueSeLitDeAVersE() {
        assertThat(MobileIndicateursService.aPerduUneClasse("B", "D")).isTrue();
        assertThat(MobileIndicateursService.aPerduUneClasse("D", "B")).isFalse();
        assertThat(MobileIndicateursService.aPerduUneClasse("C", "C")).isFalse();
        assertThat(MobileIndicateursService.aPerduUneClasse("N", "E")).isFalse();
        assertThat(MobileIndicateursService.aPerduUneClasse(null, "E")).isFalse();
    }

    @Test
    void lesCorrectionsDuPointDeServiceSontCompteesParEtat() {
        when(userClient.getUserByUuid("u")).thenReturn(agent());
        when(corrections.codeDuPointDeService(3L)).thenReturn("952");
        when(corrections.fiches(any(), eq("952"), eq(true))).thenReturn(List.of(
                fiche("1", "VALIDEE", Timestamp.valueOf(LocalDateTime.now().minusDays(2)), null),
                fiche("2", "VALIDEE", Timestamp.valueOf(LocalDateTime.now().minusDays(10)), null),
                fiche("3", "ECARTEE", null, null),
                fiche("4", "A_VALIDER", null, 7L),
                fiche("5", "A_CORRIGER", null, null),
                fiche("6", "REJETEE", null, 9L)));
        when(repository.semainePrecedente(7L)).thenReturn(Optional.empty());
        when(repository.classesDesMembres(7L)).thenReturn(List.of());

        CorrectionsDuPointDeService c = service.indicateurs("u").societariat().corrections();

        assertThat(c.total()).isEqualTo(6);
        assertThat(c.terminees()).isEqualTo(3);
        assertThat(c.aValider()).isEqualTo(1);
        assertThat(c.aCorriger()).isEqualTo(1);
        assertThat(c.rejetees()).isEqualTo(1);
        assertThat(c.valideesSemaine()).isEqualTo(1);
        assertThat(c.jours()).isEqualTo(12);
        // Les rejetees d'abord, puis a corriger, puis a valider ; « saisie par moi » repere la regle des deux personnes.
        assertThat(c.aReprendre()).extracting("etat").containsExactly("REJETEE", "A_CORRIGER", "A_VALIDER");
        assertThat(c.aReprendre().get(2).saisieParMoi()).isTrue();
        assertThat(c.aReprendre().get(0).saisieParMoi()).isFalse();
    }

    @Test
    void lesMembresSontRangesParClasseEtUnBlocIllisibleNEmporteRien() {
        when(userClient.getUserByUuid("u")).thenReturn(agent());
        when(corrections.codeDuPointDeService(3L)).thenThrow(new RuntimeException("base muette"));
        when(repository.semainePrecedente(7L)).thenReturn(Optional.of(Map.of(
                "date", java.sql.Date.valueOf(LocalDate.now().minusDays(7)), "nbCredits", 85L,
                "encours", new BigDecimal("3400"), "nbEnRetard", 59L)));
        Map<String, Object> m1 = new HashMap<>(Map.of("membre", "M1", "classe", "D", "classeAvant", "B"));
        Map<String, Object> m2 = new HashMap<>(Map.of("membre", "M2", "classe", "A"));
        Map<String, Object> m3 = new HashMap<>();
        m3.put("membre", "M3");
        when(repository.classesDesMembres(7L)).thenReturn(List.of(m1, m2, m3));

        Indicateurs i = service.indicateurs("u");
        MembresDuPortefeuille m = i.societariat().membres();

        assertThat(i.societariat().corrections()).isNull();
        assertThat(i.semainePrecedente().nbCredits()).isEqualTo(85);
        assertThat(i.semainePrecedente().encoursRetard()).isNull();
        assertThat(m.nombre()).isEqualTo(3);
        assertThat(m.parClasse()).containsEntry("A", 1).containsEntry("D", 1).containsEntry("N", 1);
        assertThat(m.degrades()).isEqualTo(1);
    }

    @Test
    void unDirecteurDAgenceRecoitDesBlocsVides() {
        User da = agent();
        da.setRole("DA");
        when(userClient.getUserByUuid("u")).thenReturn(da);
        Indicateurs i = service.indicateurs("u");
        assertThat(i.semainePrecedente()).isNull();
        assertThat(i.societariat().corrections()).isNull();
    }
}
