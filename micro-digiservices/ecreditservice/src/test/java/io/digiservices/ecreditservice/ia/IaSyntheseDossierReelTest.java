package io.digiservices.ecreditservice.ia;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import io.digiservices.clients.UserClient;
import io.digiservices.clients.domain.User;
import io.digiservices.ecreditservice.dto.AnalyseSyntheseDto;
import io.digiservices.ecreditservice.service.AnalyseFinanciereService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Appel REEL a l'API avec un dossier FICTIF (le TEST-001 du prompt). Ne tourne que si une cle est fournie :
 * {@code ANTHROPIC_API_KEY=... ../mvnw test -Dtest=IaSyntheseDossierReelTest}. Coute environ 0,05 USD.
 * La base et le service utilisateur sont simules : seul le trajet vers le modele est reel.
 */
@EnabledIfEnvironmentVariable(named = "ANTHROPIC_API_KEY", matches = ".+")
class IaSyntheseDossierReelTest {

    @Test
    void laSyntheseDuDossierFictifRevientStructureeEtReleveLeR1() throws Exception {
        IaSyntheseDossierRepository repository = mock(IaSyntheseDossierRepository.class);
        AnalyseFinanciereService analyses = mock(AnalyseFinanciereService.class);
        UserClient userClient = mock(UserClient.class);
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

        User da = new User();
        da.setRole("DA");
        da.setUsername("da.test");
        when(userClient.getUserByUuid("uuid-da")).thenReturn(da);
        when(analyses.getSyntheseByDemande(1L)).thenReturn(dossierFictif());
        when(repository.enCours(1L)).thenReturn(false);
        when(repository.ouvrir(eq(1L), anyString(), anyString(), anyString(), anyString(), anyString())).thenReturn(99L);
        when(repository.derniere(1L)).thenReturn(Optional.empty());
        when(repository.profil(1L)).thenReturn(Optional.of(Map.of(
                "genre", "Feminin", "age", 41, "type_activite", "Commerce",
                "description_activite", "Vente de riz et d'huile au marché", "nombre_annee_activite", 7,
                "statut_credit", "Renouvellement", "rang_credit", 3)));
        when(repository.garanties(1L)).thenReturn(List.of(
                Map.of("type_garantie", "Garantie Materielle", "description_garantie", "Moto",
                        "valeur_garantie", new BigDecimal("12000000"), "valeur_emprunte", new BigDecimal("9000000")),
                Map.of("type_garantie", "Garantie Materielle", "description_garantie", "Stock nanti",
                        "valeur_garantie", new BigDecimal("20000000"), "valeur_emprunte", new BigDecimal("15000000"))));
        when(repository.cautions(1L)).thenReturn(List.of(Map.of("activite", "Commerce", "age", 48)));

        IaSyntheseDossierService service = new IaSyntheseDossierService(repository, analyses, userClient, mapper,
                true, System.getenv("ANTHROPIC_API_KEY"), "claude-opus-5-5", "low",
                new BigDecimal("4"), new BigDecimal("20"));

        service.regenerer("uuid-da", 1L);

        ArgumentCaptor<String> contenu = ArgumentCaptor.forClass(String.class);
        verify(repository, timeout(180_000)).terminer(eq(99L), contenu.capture(), anyString(), anyLong(), anyLong(),
                any(BigDecimal.class), anyLong());
        verify(repository, never()).echouer(anyLong(), anyString(), any(), any(), anyLong());

        SyntheseDossierIa synthese = mapper.readValue(contenu.getValue(), SyntheseDossierIa.class);
        System.out.println(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(synthese));
        assertThat(synthese.resume()).isNotBlank();
        assertThat(synthese.pointsForts()).hasSizeBetween(1, 3);
        assertThat(synthese.vigilances()).hasSizeBetween(1, 5);
        assertThat(synthese.incoherences()).hasSizeLessThanOrEqualTo(5);
        assertThat(synthese.questions()).hasSizeBetween(1, 5);
        assertThat(String.join(" ", synthese.vigilances())).contains("R1");
    }

    private static AnalyseSyntheseDto dossierFictif() {
        return AnalyseSyntheseDto.builder()
                .demandeindividuelId(1L).cycleAffaires("Mensuelle").facteurCycle(1)
                .objectCredit("Achat de stock de riz avant la période de soudure")
                .montantDemande(new BigDecimal("30000000")).dureeDemande(12).nombreEcheance(12)
                .periodiciteRemboursement("Mensuelle").tauxInteret(new BigDecimal("2.5"))
                .echeance(new BigDecimal("3250000"))
                .propositionSaisie(true).montantPropose(new BigDecimal("25000000")).dureeProposee(12)
                .nombreEcheancePropose(12).periodiciteProposee("Mensuelle").tauxInteretPropose(new BigDecimal("2.5"))
                .echeanceProposee(new BigDecimal("2708333"))
                .stocksN1(new BigDecimal("18000000")).stocksN(new BigDecimal("22000000"))
                .tresorerieCaisseBanqueN1(new BigDecimal("3000000")).tresorerieCaisseBanqueN(new BigDecimal("2500000"))
                .creancesClientsN1(new BigDecimal("1000000")).creancesClientsN(new BigDecimal("4500000"))
                .materielTransportN1(BigDecimal.ZERO).materielTransportN(BigDecimal.ZERO)
                .empruntCourtTermeN1(new BigDecimal("5000000")).empruntCourtTermeN(new BigDecimal("9000000"))
                .capitauxPropresN1(new BigDecimal("17000000")).capitauxPropresN(new BigDecimal("20000000"))
                .chiffreAffairesN1(new BigDecimal("12000000")).chiffreAffairesN(new BigDecimal("13500000"))
                .chiffreAffairesNplus1(new BigDecimal("25000000"))
                .margeBruteN1(new BigDecimal("2400000")).margeBruteN(new BigDecimal("2700000"))
                .margeBruteNplus1(new BigDecimal("5000000"))
                .totalChargesExploitationN1(new BigDecimal("900000")).totalChargesExploitationN(new BigDecimal("950000"))
                .totalChargesExploitationNplus1(new BigDecimal("1000000"))
                .echeanceAutreCreditN1(BigDecimal.ZERO).echeanceAutreCreditN(new BigDecimal("1200000"))
                .echeanceAutreCreditNplus1(new BigDecimal("1200000"))
                .capaciteRemboursementN1(new BigDecimal("1500000")).capaciteRemboursementN(new BigDecimal("550000"))
                .capaciteRemboursementNplus1(new BigDecimal("2800000"))
                .calcR1Sollicite(new BigDecimal("0.17")).calcR1Propose(new BigDecimal("0.20"))
                .calcR2(new BigDecimal("0.55")).calcR3(new BigDecimal("1.10"))
                .calcR4Sollicite(new BigDecimal("0.63")).calcR4Propose(new BigDecimal("0.58"))
                .calcR5(new BigDecimal("0.30"))
                .calcR6Sollicite(new BigDecimal("1.40")).calcR6Propose(new BigDecimal("1.68"))
                .build();
    }
}
