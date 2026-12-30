package io.digiservices.ecreditservice.mobile.diffusion;

import io.digiservices.ecreditservice.exception.ApiException;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.Annonce;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.InstallationDeclaree;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.Parc;
import io.digiservices.ecreditservice.mobile.diffusion.MobileVersionDtos.VersionVue;
import io.digiservices.ecreditservice.notification.NotificationMobile.APublier;
import io.digiservices.ecreditservice.notification.NotificationMobileService;
import io.digiservices.ecreditservice.service.SmsService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Le parc et l'annonce : l'état d'un compte se lit contre la version en ligne et le minimum
 * exigé, et l'annonce ne part qu'à ceux qui ne sont pas à jour.
 */
class MobileParcServiceTest {

    private MobileVersionRepository repository;
    private NotificationMobileService notifications;
    private SmsService sms;
    private MobileParcService service;

    @BeforeEach
    void preparer() {
        repository = mock(MobileVersionRepository.class);
        notifications = mock(NotificationMobileService.class);
        sms = mock(SmsService.class);
        service = new MobileParcService(repository, notifications, sms);
        ReflectionTestUtils.setField(service, "page", "exemple.test/application-mobile");
        when(sms.send(anyString(), anyString())).thenReturn(new SmsService.SendResult(true, "x", "ok"));
    }

    @Test
    void lEtatSeLitContreLaVersionEnLigneEtLeMinimum() {
        assertEquals("NON_INSTALLEE", MobileParcService.etat(false, null, 5, 3));
        assertEquals("A_METTRE_A_JOUR", MobileParcService.etat(true, null, 5, 3));
        assertEquals("BLOQUEE", MobileParcService.etat(true, 2, 5, 3));
        assertEquals("A_METTRE_A_JOUR", MobileParcService.etat(true, 3, 5, 3));
        assertEquals("A_METTRE_A_JOUR", MobileParcService.etat(true, 4, 5, null));
        assertEquals("A_JOUR", MobileParcService.etat(true, 5, 5, 3));
        // Aucune version en ligne : personne n'est en retard sur rien.
        assertEquals("A_JOUR", MobileParcService.etat(true, 1, null, null));
    }

    @Test
    void leParcCompteChaqueEtat() {
        enLigne(5, 3);

        Parc parc = service.parc();

        assertEquals(1, parc.aJour());
        assertEquals(2, parc.aMettreAJour());
        assertEquals(1, parc.bloquees());
        assertEquals(1, parc.nonInstallees());
        assertEquals(5, parc.lignes().size());
    }

    @Test
    void lAnnonceNeVaQuACeuxQuiNeSontPasAJour() {
        enLigne(5, 3);

        Annonce annonce = service.annoncer(9L, true, "Admin");

        ArgumentCaptor<List<APublier>> notifiees = ArgumentCaptor.forClass(List.class);
        verify(notifications).publier(notifiees.capture());
        // Les trois comptes qui ont l'application sans être à jour ; ni celui qui est à jour,
        // ni celui qui ne l'a pas installée (il n'a pas de centre de notifications).
        assertEquals(List.of(2L, 3L, 4L), notifiees.getValue().stream().map(APublier::userId).toList());
        assertTrue(notifiees.getValue().get(0).corps().contains("exemple.test/application-mobile"));
        assertTrue(notifiees.getValue().get(0).corps().length() <= 300);

        // SMS : les agents de crédit en retard ou sans application. Le directeur d'agence (4)
        // n'en reçoit pas, l'agent sans numéro non plus.
        assertEquals(2, annonce.sms());
        verify(sms, timeout(2000)).send(eq("620000002"), anyString());
        verify(sms, timeout(2000)).send(eq("620000005"), anyString());
        verify(repository).tracerAnnonce(eq(9L), eq("Admin"), any(Integer.class), eq(2));
    }

    @Test
    void sansLOptionAucunSmsNePart() {
        enLigne(5, 3);

        Annonce annonce = service.annoncer(9L, false, "Admin");

        assertEquals(0, annonce.sms());
        verify(sms, never()).send(anyString(), anyString());
    }

    @Test
    void seuleLaVersionEnLigneSAnnonce() {
        when(repository.trouver(9L)).thenReturn(Optional.of(version("DISPONIBLE", 5)));

        assertThrows(ApiException.class, () -> service.annoncer(9L, false, "Admin"));
        verify(notifications, never()).publier(anyList());
    }

    @Test
    void uneDeclarationSansCodeEstIgnoree() {
        service.declarer(1L, new InstallationDeclaree("1.0.0", null, "ANDROID", "A17", null));
        verify(repository, never()).declarerInstallation(any(), any());

        service.declarer(1L, new InstallationDeclaree("1.0.0", 4, "ANDROID", "A17", null));
        verify(repository).declarerInstallation(eq(1L), any());
    }

    // ------------------------------------------------------------------ l'outillage

    private void enLigne(int code, Integer minimum) {
        when(repository.trouver(9L)).thenReturn(Optional.of(version("EN_LIGNE", code)));
        when(repository.enLigne()).thenReturn(Optional.of(version("EN_LIGNE", code)));
        when(repository.codeMinimum()).thenReturn(Optional.ofNullable(minimum));
        when(repository.parc()).thenReturn(List.of(
                ligne(1L, "AGENT_CREDIT", "620000001", 5, true),      // à jour
                ligne(2L, "AGENT_CREDIT", "620000002", 4, true),      // à mettre à jour
                ligne(3L, "AGENT_CREDIT", null, null, true),          // application d'avant le suivi, sans numéro
                ligne(4L, "DA", "620000004", 2, true),                // bloquée
                ligne(5L, "AGENT_CREDIT", "620000005", null, false)));  // non installée
        when(notifications.publier(anyList())).thenAnswer(appel -> ((List<?>) appel.getArgument(0)).size());
    }

    private static Map<String, Object> ligne(Long id, String role, String telephone, Integer code, boolean installee) {
        Map<String, Object> l = new HashMap<>();
        l.put("user_id", id);
        l.put("nom", "Agent " + id);
        l.put("role", role);
        l.put("phone", telephone);
        l.put("version_code", code);
        l.put("version_nom", installee ? "1.0." + (code == null ? 0 : code) : null);
        l.put("installee", installee);
        return l;
    }

    private static VersionVue version(String statut, int code) {
        return new VersionVue(9L, statut, "1.0." + code, code, "com.digiservices.digicrg", null, false,
                "app.apk", 10, "abc", 0, "x", null, "x", null, null, null, null, null, null);
    }
}
