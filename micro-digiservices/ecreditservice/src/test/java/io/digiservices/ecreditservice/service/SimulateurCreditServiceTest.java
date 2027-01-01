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
        ReflectionTestUtils.setField(catalogue, "typesCredit", "2,58,33,28");
        ReflectionTestUtils.setField(catalogue, "typesAgricoles", "2,10");
        ReflectionTestUtils.setField(catalogue, "cacheHeures", 12L);
        service = new SimulateurCreditService(userClient, catalogue);
        ReflectionTestUtils.setField(service, "palierMontant", new BigDecimal("1000"));

        when(ebankingClient.getTypeCredito(anyString(), eq(2L))).thenReturn(type("CAS", 36L, 2L, "1", 8_000_000L, 360L));
        when(ebankingClient.getTypeCredito(anyString(), eq(58L))).thenReturn(type("CREDIT 58", 18L, 1L, "1", null, null));
        when(ebankingClient.getTypeCredito(anyString(), eq(33L))).thenReturn(type("CREDIT 33", 18L, 2L, "7", null, null));
        when(ebankingClient.getTypeCredito(anyString(), eq(28L))).thenReturn(type("CREDIT 28", 24L, 2L, "1", null, null));
        when(userClient.getUserByUuid("agent")).thenReturn(user("AGENT_CREDIT", null));
        when(userClient.getUserByUuid("de")).thenReturn(user("MANAGER", "DE"));
        when(userClient.getUserByUuid("rh")).thenReturn(user("MANAGER", "DRH"));
    }

    @Test
    void profilsAdmisEtRefuses() {
        assertTrue((Boolean) service.referentiel("agent").get("catalogueDisponible"));
        assertEquals(4, ((java.util.List<?>) service.referentiel("de").get("produits")).size());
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
        // Ni le plafond ni la durée maximale du catalogue ne donnent d'alerte : SAF ne les fait pas respecter
        assertEquals(2, s.getAlertes().size());   // taux, base
        assertTrue(s.getAlertes().stream().noneMatch(a -> a.startsWith("Montant") || a.startsWith("Durée")));
        assertEquals("CAS", s.getLibelleProduit());
        assertFalse(s.getLignes().isEmpty());
    }

    @Test
    void typeEcheanceDuCatalogue_etAlerteDuDiffere() {
        // Un produit dont le catalogue SAF porte le type d'échéance 2 s'ouvre en échéance constante
        when(ebankingClient.getTypeCredito(anyString(), eq(28L))).thenReturn(type("CREDIT 28", 18L, 1L, "2", null, null));
        SimulationCreditRequest r = requete(28L, "15000000", 12);
        r.setMiseEnPlace(LocalDate.of(2026, 12, 11));
        SimulationCreditDto s = service.simuler("agent", r);
        assertEquals("ANNUITE", s.getMode());
        assertEquals(new BigDecimal("1375059.58"), s.getLignes().get(0).getMontant());   // plan SAF 558/551746
        assertTrue(s.getAlertes().isEmpty());

        // Avec un différé, la règle n'est pas confirmée par un plan réel : l'écran le dit
        SimulationCreditRequest differe = requete(28L, "15000000", 14);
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

    @Test
    void fraisRetenusALOuverture() {
        // Barème commun : 3,5 + 1,5 + 0,5 + 0,5 = 6 % du montant, retenus sur le crédit
        SimulationCreditDto s = service.simuler("agent", requete(2L, "10000000", 12));
        assertEquals(4, s.getFrais().size());
        assertEquals(new BigDecimal("600000.00"), s.getTotalFrais());
        assertEquals(new BigDecimal("9400000.00"), s.getMontantNet());
        assertEquals(s.getTotalInterets().add(new BigDecimal("600000.00")), s.getCoutTotal());

        // Microcrédit kiosque : deux fois 5 000 GNF, quel que soit le montant
        SimulationCreditDto kiosque = service.simuler("agent", requete(33L, "1000000", 4));
        assertEquals(new BigDecimal("10000.00"), kiosque.getTotalFrais());
        assertEquals(new BigDecimal("990000.00"), kiosque.getMontantNet());

        // Prêt social pension : fonds de solidarité seul, 0,5 + 1 = 1,5 %
        SimulationCreditDto pension = service.simuler("agent", requete(58L, "4000000", 12));
        assertEquals(new BigDecimal("60000.00"), pension.getTotalFrais());
        assertTrue(pension.getFrais().stream().allMatch(f -> "SOLIDARITE".equals(f.getCategorie())));

        // Chaque frais a son plafond : 2,1 % de 100 M = 2,1 M, ramené à 1 M (et 0,9 M à 1 M non atteint)
        SimulationCreditDto gros = service.simuler("agent", requete(28L, "100000000", 12));
        assertEquals(new BigDecimal("1900000.00"), gros.getTotalFrais());
    }

    @Test
    void pretSocialPensionToujoursDegressif() {
        // Le catalogue de SAF dit linéaire (7) ; l'Opérationnel a tranché le 01/01/2027 : dégressif
        when(ebankingClient.getTypeCredito(anyString(), eq(58L))).thenReturn(type("CREDIT 58", 18L, 1L, "7", null, null));
        SimulationCreditRequest r = requete(58L, "4000000", 12);
        r.setMiseEnPlace(LocalDate.of(2026, 12, 24));
        SimulationCreditDto s = service.simuler("agent", r);
        assertEquals("DEGRESSIF", s.getMode());
        assertEquals(new BigDecimal("61150.68"), s.getLignes().get(0).getInteret());   // plan SAF 552750
        assertTrue(s.getAlertes().isEmpty());
    }

    @Test
    void pagePublique_neufProduitsSansSaf() {
        Map<String, Object> ref = service.referentielPublic();
        java.util.List<?> produits = (java.util.List<?>) ref.get("produits");
        assertEquals(9, produits.size());
        io.digiservices.ecreditservice.dto.ProduitPublicDto commercial =
                (io.digiservices.ecreditservice.dto.ProduitPublicDto) produits.get(0);
        assertEquals(3L, commercial.getCode());
        assertEquals(0, new BigDecimal("3").compareTo(commercial.getTauxMensuel()));
        assertEquals("6 % du montant", commercial.getFrais());
        assertEquals("10 000 GNF", ((io.digiservices.ecreditservice.dto.ProduitPublicDto) produits.get(1)).getFrais());
        assertEquals("1,5 % du montant", ((io.digiservices.ecreditservice.dto.ProduitPublicDto) produits.get(6)).getFrais());
        org.mockito.Mockito.verifyNoInteractions(ebankingClient, userClient);
    }

    @Test
    void pagePublique_calculEtFrais() {
        // L'exemple de la proposition : 10 000 000 en crédit commercial sur 12 mois
        SimulationCreditDto s = service.simulerPublic(publique(3L, "10000000", 12, null));
        assertEquals(new BigDecimal("1950000.00"), s.getTotalInterets());
        assertEquals(new BigDecimal("1133333.33"), s.getLignes().get(0).getMontant());
        assertEquals(new BigDecimal("600000.00"), s.getTotalFrais());
        assertEquals(new BigDecimal("9400000.00"), s.getMontantNet());
        assertEquals(new BigDecimal("2550000.00"), s.getCoutTotal());
        assertEquals("Crédit commerciale solidaire", s.getLibelleProduit());
        assertEquals(null, s.getReperesSaf());
        assertTrue(s.getAlertes().isEmpty());

        // Prêt social pension : dégressif, jours réels, jusqu'à 15 mois
        SimulationCreditDto pension = service.simulerPublic(publique(58L, "5000000", 15, null));
        assertEquals("DEGRESSIF", pension.getMode());
        assertEquals("REEL_365", pension.getBase());
        assertEquals(new BigDecimal("75000.00"), pension.getTotalFrais());

        // Crédit agricole avec différé : même règle de dates que le simulateur du personnel
        SimulationCreditDto agricole = service.simulerPublic(publique(2L, "2000000", 9, 7));
        assertTrue(agricole.isRegleAgricole());
        assertEquals(new BigDecimal("1480000.00"), agricole.getEcheanceMax());

        // Tous les trois mois
        io.digiservices.ecreditservice.dto.SimulationPubliqueRequest tr = publique(6L, "20000000", 24, null);
        tr.setRythme("TR");
        assertEquals(8, service.simulerPublic(tr).getNombreEcheances());
        org.mockito.Mockito.verifyNoInteractions(ebankingClient, userClient);
    }

    @Test
    void pagePublique_refusEnClair() {
        assertThrows(ApiException.class, () -> service.simulerPublic(null));
        assertThrows(ApiException.class, () -> service.simulerPublic(publique(null, "1000000", 6, null)));
        assertThrows(ApiException.class, () -> service.simulerPublic(publique(99L, "1000000", 6, null)));     // type non proposé
        assertThrows(ApiException.class, () -> service.simulerPublic(publique(3L, null, 6, null)));            // montant
        assertThrows(ApiException.class, () -> service.simulerPublic(publique(3L, "0", 6, null)));
        assertThrows(ApiException.class, () -> service.simulerPublic(publique(3L, "1000000", 13, null)));      // durée du produit
        assertThrows(ApiException.class, () -> service.simulerPublic(publique(3L, "1000000", 6, 6)));          // différé
        io.digiservices.ecreditservice.dto.SimulationPubliqueRequest annuel = publique(6L, "1000000", 24, null);
        annuel.setRythme("AN");                                                                                 // rythme non proposé
        assertThrows(ApiException.class, () -> service.simulerPublic(annuel));
        io.digiservices.ecreditservice.dto.SimulationPubliqueRequest bancal = publique(3L, "1000000", 10, null);
        bancal.setRythme("TR");                                                                                 // 10 mois par trimestre
        assertThrows(ApiException.class, () -> service.simulerPublic(bancal));
        io.digiservices.ecreditservice.dto.SimulationPubliqueRequest passe = publique(3L, "1000000", 6, null);
        passe.setMiseEnPlace(LocalDate.now().minusMonths(2));
        assertThrows(ApiException.class, () -> service.simulerPublic(passe));
        // Pas de plafond de montant : un très gros crédit se simule
        assertFalse(service.simulerPublic(publique(8L, "500000000", 12, null)).getLignes().isEmpty());
    }

    private static io.digiservices.ecreditservice.dto.SimulationPubliqueRequest publique(Long type, String montant,
                                                                                       int duree, Integer differe) {
        io.digiservices.ecreditservice.dto.SimulationPubliqueRequest r =
                new io.digiservices.ecreditservice.dto.SimulationPubliqueRequest();
        r.setTypeCredit(type);
        r.setMontant(montant == null ? null : new BigDecimal(montant));
        r.setDureeMois(duree);
        r.setDiffereMois(differe);
        return r;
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
