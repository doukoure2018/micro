package io.digiservices.ecreditservice.service;

import io.digiservices.clients.EbankingClient;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.TypeCreditDto;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.dto.SimulationCreditDto;
import io.digiservices.ecreditservice.dto.SimulationCreditRequest;
import io.digiservices.ecreditservice.exception.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Profils admis, valeurs reprises du catalogue SAF, alertes et export du simulateur de crédit. */
class SimulateurCreditServiceTest {

    private UserClient userClient;
    private EbankingClient ebankingClient;
    private SimulateurCreditService service;

    @BeforeEach
    void preparer() {
        userClient = mock(UserClient.class);
        ebankingClient = mock(EbankingClient.class);
        SimulateurCatalogue catalogue = new SimulateurCatalogue(ebankingClient);
        ReflectionTestUtils.setField(catalogue, "typesCredit", "2,58,33");
        ReflectionTestUtils.setField(catalogue, "typesAgricoles", "2,10");
        ReflectionTestUtils.setField(catalogue, "cacheHeures", 12L);
        service = new SimulateurCreditService(userClient, catalogue);
        ReflectionTestUtils.setField(service, "palierMontant", new BigDecimal("1000"));

        when(ebankingClient.getTypeCredito(anyString(), eq(2L))).thenReturn(type("CAS", 36L, 2L, "1", 8_000_000L, 360L));
        when(ebankingClient.getTypeCredito(anyString(), eq(58L))).thenReturn(type("CREDIT 58", 18L, 1L, "1", null, null));
        when(ebankingClient.getTypeCredito(anyString(), eq(33L))).thenReturn(type("CREDIT 33", 18L, 2L, "7", null, null));
        when(userClient.getUserByUuid("agent")).thenReturn(user("AGENT_CREDIT", null));
        when(userClient.getUserByUuid("de")).thenReturn(user("MANAGER", "DE"));
        when(userClient.getUserByUuid("rh")).thenReturn(user("MANAGER", "DRH"));
    }

    @Test
    void profilsAdmisEtRefuses() {
        assertTrue((Boolean) service.referentiel("agent").get("catalogueDisponible"));
        assertEquals(3, ((java.util.List<?>) service.referentiel("de").get("produits")).size());
        assertThrows(ApiException.class, () -> service.referentiel("rh"));
        assertThrows(ApiException.class, () -> service.referentiel("inconnu"));
    }

    @Test
    void leProduitApporteTauxBaseEtMode() {
        // Type 58 : calendrier 1 -> jours réels / 365 ; plan SAF 552750 : 61 150,68 d'intérêts
        SimulationCreditRequest r = requete(58L, "4000000", 12);
        r.setMiseEnPlace(LocalDate.of(2026, 12, 24));
        SimulationCreditDto s = service.simuler("agent", r);
        assertEquals("REEL_365", s.getBase());
        assertEquals(new BigDecimal("61150.68"), s.getLignes().get(0).getInteret());
        assertTrue(s.getAlertes().isEmpty());

        // Type 33 : type d'échéance 7 -> linéaire ; plan SAF : 265 000 par échéance
        SimulationCreditDto lineaire = service.simuler("agent", requete(33L, "1000000", 4));
        assertEquals("LINEAIRE", lineaire.getMode());
        assertEquals(new BigDecimal("265000.00"), lineaire.getEcheanceMax());
    }

    @Test
    void alertesSansBlocage() {
        SimulationCreditRequest r = requete(2L, "10000000", 18);
        r.setTauxAnnuel(new BigDecimal("30"));
        r.setBase("REEL_365");
        SimulationCreditDto s = service.simuler("agent", r);
        assertEquals(4, s.getAlertes().size());   // montant, durée, taux, base
        assertEquals("CAS", s.getLibelleProduit());
        assertFalse(s.getLignes().isEmpty());
    }

    @Test
    void typeEcheanceDuCatalogue_etAlerteDuDiffere() {
        // Un produit dont le catalogue SAF porte le type d'échéance 2 s'ouvre en échéance constante
        when(ebankingClient.getTypeCredito(anyString(), eq(58L))).thenReturn(type("CREDIT 58", 18L, 1L, "2", null, null));
        SimulationCreditRequest r = requete(58L, "15000000", 12);
        r.setMiseEnPlace(LocalDate.of(2026, 12, 11));
        SimulationCreditDto s = service.simuler("agent", r);
        assertEquals("ANNUITE", s.getMode());
        assertEquals(new BigDecimal("1375059.58"), s.getLignes().get(0).getMontant());   // plan SAF 558/551746
        assertTrue(s.getAlertes().isEmpty());

        // Avec un différé, la règle n'est pas confirmée par un plan réel : l'écran le dit
        SimulationCreditRequest differe = requete(58L, "15000000", 14);
        differe.setDiffereMois(2);
        SimulationCreditDto d = service.simuler("agent", differe);
        assertEquals(1, d.getAlertes().size());
        assertTrue(d.getAlertes().get(0).contains("différé"));

        // Le mode choisi à l'écran l'emporte sur celui du produit, avec une alerte
        SimulationCreditRequest terme = requete(2L, "4000000", 12);
        terme.setMode("IN_FINE");
        SimulationCreditDto t = service.simuler("agent", terme);
        assertEquals(1, t.getLignes().size());
        assertEquals(new BigDecimal("5440000.00"), t.getEcheanceMax());
        assertTrue(t.getAlertes().stream().anyMatch(x -> x.startsWith("Mode de remboursement")));
    }

    @Test
    void capaciteEtExport() {
        SimulationCreditRequest r = requete(2L, null, 9);
        r.setDiffereMois(7);
        r.setEcheanceSupportable(new BigDecimal("1480000"));
        SimulationCreditDto s = service.capacite("agent", r);
        assertEquals(0, new BigDecimal("2000000").compareTo(s.getMontant()));   // l'exemple métier, à l'envers
        assertTrue(s.isRegleAgricole());

        byte[] classeur = service.exporter("agent", r);
        assertTrue(classeur.length > 2000);
        assertEquals('P', (char) classeur[0]);   // un .xlsx est une archive zip
    }

    @Test
    void erreursDeSaisieEnClair() {
        assertThrows(ApiException.class, () -> service.simuler("agent", requete(null, "1000000", 6)));   // produit obligatoire
        assertThrows(ApiException.class, () -> service.simuler("agent", requete(99L, "1000000", 6)));    // produit non ouvert
        SimulationCreditRequest incoherent = requete(58L, "1000000", 10);
        incoherent.setPeriodicite("TR");
        assertThrows(ApiException.class, () -> service.simuler("agent", incoherent));
    }

    @Test
    void catalogueIndisponible_saisieLibre() {
        when(ebankingClient.getTypeCredito(anyString(), anyLong())).thenThrow(new RuntimeException("SAF injoignable"));
        Map<String, Object> ref = service.referentiel("agent");
        assertFalse((Boolean) ref.get("catalogueDisponible"));

        SimulationCreditRequest r = requete(null, "25000000", 12);
        r.setTauxAnnuel(new BigDecimal("36"));
        SimulationCreditDto s = service.simuler("agent", r);
        assertEquals(new BigDecimal("750000.00"), s.getLignes().get(0).getInteret());
        assertEquals(1, s.getAlertes().size());
    }

    private static SimulationCreditRequest requete(Long type, String montant, int duree) {
        SimulationCreditRequest r = new SimulationCreditRequest();
        r.setTypeCredit(type);
        r.setMontant(montant == null ? null : new BigDecimal(montant));
        r.setDureeMois(duree);
        r.setMiseEnPlace(LocalDate.of(2026, 7, 10));
        return r;
    }

    private static TypeCreditDto type(String libelle, Long taux, Long calendrier, String cuota, Long max, Long plazoMax) {
        TypeCreditDto t = new TypeCreditDto();
        t.setDES_TIP_CREDITO(libelle);
        t.setTASA_INTERES(taux);
        t.setTIP_CALENDARIO(calendrier);
        t.setTIP_CUOTA(cuota);
        t.setMON_MAX(max);
        t.setPLAZO_MAX(plazoMax);
        return t;
    }

    private static User user(String role, String service) {
        User u = new User();
        u.setRole(role);
        u.setService(service);
        u.setFirstName("Test");
        u.setLastName("Agent");
        return u;
    }
}
